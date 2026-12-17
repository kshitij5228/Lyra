package app.lyra.music.data.jam

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class JamSessionStoreTest {
    private val testCipher = object : JamCredentialCipher {
        override fun encrypt(plaintext: String) = "v1:enc:$plaintext"
        override fun decrypt(ciphertext: String): String {
            require(ciphertext.startsWith("v1:enc:"))
            return ciphertext.removePrefix("v1:enc:")
        }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }

    @Test
    fun `persists active session across recreation and clears cleanly on leave or expiration`() {
        val prefs = FakeSharedPreferences()
        val store = JamSessionStore(prefs, testCipher)

        val deviceId = store.getOrCreateDeviceId()
        store.setDisplayName("Kshitij")
        store.saveSession(
            PersistedJamSession(
                roomCode = "5Z9STN",
                participantId = "p_host123",
                role = "host",
                participantToken = "tok_abc",
                expiresAtMs = 200_000L,
            ),
        )

        // Simulate new store instance (app/activity recreation)
        val storedToken = prefs.getString("active_participant_token", null)
        assertEquals("v1:enc:tok_abc", storedToken)
        val restoredStore = JamSessionStore(prefs, testCipher)
        val restored = restoredStore.loadValidSession(nowMs = 100_000L)
        assertNotNull(restored)
        assertEquals("5Z9STN", restored?.roomCode)
        assertEquals("host", restored?.role)
        assertEquals("p_host123", restored?.participantId)
        assertEquals(deviceId, restoredStore.getOrCreateDeviceId())
        assertEquals("Kshitij", restoredStore.getDisplayName())

        restoredStore.updateRole("participant")
        assertEquals("participant", restoredStore.loadValidSession(nowMs = 100_000L)?.role)

        // Explicit leave preserves deviceId and displayName while removing room session
        restoredStore.clearSession()
        assertNull(restoredStore.loadValidSession(nowMs = 100_000L))
        assertEquals(deviceId, restoredStore.getOrCreateDeviceId())

        // Expired token is automatically purged
        restoredStore.saveSession(
            PersistedJamSession(
                roomCode = "ABC234",
                participantId = "p_1",
                role = "participant",
                participantToken = "tok_expired",
                expiresAtMs = 50_000L,
            ),
        )
        assertNull(restoredStore.loadValidSession(nowMs = 60_000L))
    }

    @Test
    fun `migrates legacy plaintext token and clears credentials when keystore decryption fails`() {
        val prefs = FakeSharedPreferences()
        val migrating = JamSessionStore(prefs, testCipher)
        prefs.edit()
            .putString("active_room_code", "ABC234")
            .putString("active_participant_id", "p_1")
            .putString("active_role", "participant")
            .putString("active_participant_token", "legacy-token")
            .putLong("active_expires_at_ms", 200_000L)
            .apply()

        assertEquals("legacy-token", migrating.loadValidSession(100_000L)?.participantToken)
        assertEquals("v1:enc:legacy-token", prefs.getString("active_participant_token", null))

        val brokenCipher = object : JamCredentialCipher {
            override fun encrypt(plaintext: String) = "v1:enc:$plaintext"
            override fun decrypt(ciphertext: String): String = error("keystore key unavailable")
        }
        assertNull(JamSessionStore(prefs, brokenCipher).loadValidSession(100_000L))
        assertNull(prefs.getString("active_participant_token", null))
    }
}
