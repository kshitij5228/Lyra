package app.lyra.music.data.storage

import android.content.SharedPreferences
import app.lyra.music.data.addons.AddonClient
import app.lyra.music.data.addons.AddonConfig
import app.lyra.music.data.addons.AddonManifest
import app.lyra.music.data.addons.AddonStore
import app.lyra.music.data.spotify.SessionVault
import app.lyra.music.data.spotify.StoredCredential
import app.lyra.music.data.youtube.YouTubeAccount
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.data.youtube.YouTubeCredential
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialProtectionTest {

    private class JvmAes256GcmCipher(
        private val prefix: String = "",
        var failEncrypt: Boolean = false,
        var failDecrypt: Boolean = false,
    ) : CredentialCipher {
        private var key: SecretKey? = generateKey()
        private val random = SecureRandom()
        var deleteCalls: Int = 0
            private set

        private fun generateKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun encrypt(plaintext: ByteArray): String {
            if (failEncrypt) throw GeneralSecurityException("Keystore unavailable")
            val activeKey = key ?: generateKey().also { key = it }
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, activeKey, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plaintext)
            return prefix + Base64.getEncoder().encodeToString(iv + encrypted)
        }

        override fun decrypt(encoded: String): ByteArray {
            if (failDecrypt) throw GeneralSecurityException("Key permanently invalidated")
            require(encoded.startsWith(prefix)) { "Missing prefix" }
            val payload = Base64.getDecoder().decode(encoded.removePrefix(prefix))
            require(payload.size > 12) { "Truncated payload" }
            val activeKey = key ?: throw GeneralSecurityException("Key missing")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, activeKey, GCMParameterSpec(128, payload, 0, 12))
            return cipher.doFinal(payload, 12, payload.size - 12)
        }

        override fun deleteKey() {
            deleteCalls++
            key = null
        }

        fun invalidateKey() {
            key = generateKey()
        }
    }

    @After
    fun tearDown() {
        YouTubeAccount.resetForTest()
    }

    @Test
    fun addonStoreEncryptsTokensAndRoundTripsCleanly() {
        val prefs = InMemorySharedPreferences()
        val cipher = JvmAes256GcmCipher(prefix = "v1:")
        val store = AddonStore(prefs, cipher)
        val secretUrl = "https://my-addon.example/user-secret-token-xyz"

        val added = store.add(secretUrl, AddonManifest(id = "a1", name = "Private Addon"))
        val rawStored = prefs.getString("addons", null)
        assertNotNull(rawStored)
        assertTrue(rawStored!!.startsWith("v1:"))
        assertFalse(rawStored.contains("user-secret-token-xyz"))

        val reloaded = AddonStore(prefs, cipher)
        assertEquals(1, reloaded.addons.value.size)
        assertEquals(added.id, reloaded.addons.value.first().id)
        assertEquals(secretUrl, reloaded.addons.value.first().url)
    }

    @Test
    fun addonStoreMigratesLegacyPlaintextAndPreservesDataWhenEncryptionFails() {
        val prefs = InMemorySharedPreferences()
        val legacy = listOf(AddonConfig(id = "old1", url = "https://legacy.example/tok123", name = "Legacy"))
        val legacyJson = AddonClient.JSON.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(AddonConfig.serializer()),
            legacy,
        )
        prefs.edit().putString("addons", legacyJson).commit()

        // Transient Keystore failure must preserve plaintext without wiping existing configuration.
        val failingCipher = JvmAes256GcmCipher(prefix = "v1:", failEncrypt = true)
        val interrupted = AddonStore(prefs, failingCipher)
        assertEquals(1, interrupted.addons.value.size)
        assertEquals("https://legacy.example/tok123", interrupted.addons.value.first().url)
        assertEquals(legacyJson, prefs.getString("addons", null))

        // Once healthy, migration completes idempotently on next initialization.
        failingCipher.failEncrypt = false
        val migrated = AddonStore(prefs, failingCipher)
        assertEquals(1, migrated.addons.value.size)
        assertEquals("https://legacy.example/tok123", migrated.addons.value.first().url)
        assertTrue(prefs.getString("addons", "")!!.startsWith("v1:"))

        // Re-loading already-encrypted store remains idempotent.
        val steady = AddonStore(prefs, failingCipher)
        assertEquals(migrated.addons.value, steady.addons.value)
    }

    @Test
    fun addonStoreRecoversFromCorruptedCiphertextWithoutCrashing() {
        val prefs = InMemorySharedPreferences()
        val cipher = JvmAes256GcmCipher(prefix = "v1:")
        prefs.edit().putString("addons", "v1:not-valid-ciphertext").commit()

        val recovered = AddonStore(prefs, cipher)
        assertTrue(recovered.addons.value.isEmpty())
        assertNull(prefs.getString("addons", null))
        assertEquals(1, cipher.deleteCalls)
    }

    @Test
    fun sessionVaultHandlesCorruptOrInvalidatedKeysAndClearsLegacyState() {
        val prefs = InMemorySharedPreferences()
        val cipher = JvmAes256GcmCipher()
        val vault = SessionVault(prefs, cipher)

        // saveTokens works even before save() has been called.
        vault.saveTokens(JSONObject().put("access", "tok").put("accessUntil", 999L))
        assertEquals("tok", vault.loadTokens()?.getString("access"))

        val cred = StoredCredential("alice", byteArrayOf(1, 2, 3, 4))
        vault.save(cred)
        prefs.edit().putString("refresh", "legacy-secret").commit()

        val loaded = vault.load()!!
        assertEquals("alice", loaded.username)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), loaded.bytes)

        // Simulated invalidated Keystore key degrades cleanly to null instead of throwing.
        cipher.invalidateKey()
        assertNull(vault.load())
        assertNull(prefs.getString("login5", null))
        assertNull(prefs.getString("tokens", null))
        assertEquals(1, cipher.deleteCalls)

        // Malformed JSON or tampered ciphertext also self-heals.
        vault.save(cred)
        prefs.edit().putString("tokens", "corrupted-blob").commit()
        assertNull(vault.loadTokens())
        assertNull(prefs.getString("tokens", null))

        // Explicit clear wipes login5, tokens, legacy refresh, and deletes key alias.
        prefs.edit().putString("refresh", "legacy-secret").commit()
        vault.clear()
        assertNull(prefs.getString("login5", null))
        assertNull(prefs.getString("tokens", null))
        assertNull(prefs.getString("refresh", null))
        assertTrue(cipher.deleteCalls >= 2)
    }

    @Test
    fun youtubeAccountRecoversFromInvalidatedKeyAndPreservesHealthySignInOutLifecycle() {
        val prefs = InMemorySharedPreferences()
        val cipher = JvmAes256GcmCipher()

        YouTubeAccount.initForTest(prefs, cipher)
        val info = YouTubeAccountInfo(name = "Listener", handle = "@listener")
        YouTubeAccount.save(YouTubeCredential("SAPISID=abc; SID=xyz", visitorData = "v1", dataSyncId = "p1||a1"), info)
        assertTrue(YouTubeAccount.signedIn)
        assertEquals(info, YouTubeAccount.info.value)

        // Healthy reload preserves session.
        YouTubeAccount.initForTest(prefs, cipher)
        assertTrue(YouTubeAccount.signedIn)
        assertEquals("SAPISID=abc; SID=xyz", YouTubeAccount.current()?.cookie)

        // Invalidated Keystore key clears unrecoverable blobs & alias without crashing.
        cipher.invalidateKey()
        YouTubeAccount.initForTest(prefs, cipher)
        assertFalse(YouTubeAccount.signedIn)
        assertNull(YouTubeAccount.info.value)
        assertNull(prefs.getString("credential", null))
        assertNull(prefs.getString("info", null))
        assertEquals(1, cipher.deleteCalls)

        // Explicit sign-out wipes credential, info, and key alias.
        YouTubeAccount.save(YouTubeCredential("SAPISID=new"), info)
        YouTubeAccount.clear()
        assertFalse(YouTubeAccount.signedIn)
        assertNull(prefs.getString("credential", null))
        assertNull(prefs.getString("info", null))
        assertEquals(2, cipher.deleteCalls)
    }

    @Test
    fun addonStorePreserveOnCommitFailureTest() {
        val backing = InMemorySharedPreferences()
        val failCommitPrefs = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val delegate = backing.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun commit(): Boolean = false
                }
            }
        }
        val legacyJson = """[{"id":"p1","url":"https://a.example/tok","name":"A"}]"""
        backing.edit().putString("addons", legacyJson).commit()

        val cipher = JvmAes256GcmCipher(prefix = "v1:")
        val store = AddonStore(failCommitPrefs, cipher)
        assertEquals(1, store.addons.value.size)
        // Even if commit reports false, backing plaintext remained intact before committed write.
        assertNotNull(backing.getString("addons", null))
    }
}
