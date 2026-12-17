package app.lyra.music.data.jam

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.UUID

internal data class PersistedJamSession(
    val roomCode: String,
    val participantId: String,
    val role: String,
    val participantToken: String,
    val expiresAtMs: Long,
    val localHost: String? = null,
    val localPort: Int = 0,
    val localTlsPin: String? = null,
)

/**
 * Persists device identity and recoverable Jam session credentials across UI/Activity recreation
 * and OS process kills until explicit Leave, Room Close, Kick, or token expiration.
 */
internal class JamSessionStore(
    private val prefs: SharedPreferences,
    private val credentialCipher: JamCredentialCipher = AndroidKeystoreJamCredentialCipher(),
) {
    fun getOrCreateDeviceId(): String {
        prefs.getString(PREF_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val generated = "android_${UUID.randomUUID()}"
        prefs.edit().putString(PREF_DEVICE_ID, generated).apply()
        return generated
    }

    fun getDisplayName(): String = prefs.getString(PREF_DISPLAY_NAME, "").orEmpty()

    fun setDisplayName(name: String) {
        prefs.edit().putString(PREF_DISPLAY_NAME, name).apply()
    }

    fun getAudioOutputOffsetMs(): Long = prefs.getLong(PREF_AUDIO_OFFSET_MS, 0L).coerceIn(-250L, 250L)

    fun setAudioOutputOffsetMs(offsetMs: Long) {
        prefs.edit().putLong(PREF_AUDIO_OFFSET_MS, offsetMs.coerceIn(-250L, 250L)).apply()
    }

    fun saveSession(session: PersistedJamSession) {
        val encryptedToken = credentialCipher.encrypt(session.participantToken)
        prefs.edit()
            .putString(PREF_ROOM_CODE, session.roomCode)
            .putString(PREF_PARTICIPANT_ID, session.participantId)
            .putString(PREF_ROLE, session.role)
            .putString(PREF_PARTICIPANT_TOKEN, encryptedToken)
            .putLong(PREF_EXPIRES_AT_MS, session.expiresAtMs)
            .apply {
                if (!session.localHost.isNullOrBlank() && session.localPort in 1..65535 && !session.localTlsPin.isNullOrBlank()) {
                    putString(PREF_LOCAL_HOST, session.localHost)
                    putInt(PREF_LOCAL_PORT, session.localPort)
                    putString(PREF_LOCAL_PIN, session.localTlsPin)
                } else {
                    remove(PREF_LOCAL_HOST)
                    remove(PREF_LOCAL_PORT)
                    remove(PREF_LOCAL_PIN)
                }
            }
            .apply()
    }

    fun updateRole(role: String) {
        if (!prefs.contains(PREF_ROOM_CODE)) return
        prefs.edit().putString(PREF_ROLE, role).apply()
    }

    fun loadValidSession(nowMs: Long = System.currentTimeMillis()): PersistedJamSession? {
        val roomCode = prefs.getString(PREF_ROOM_CODE, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val participantId = prefs.getString(PREF_PARTICIPANT_ID, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val role = prefs.getString(PREF_ROLE, null)?.trim()?.takeIf { it.isNotEmpty() } ?: "participant"
        val storedToken = prefs.getString(PREF_PARTICIPANT_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val token = try {
            if (storedToken.startsWith(ENCRYPTED_PREFIX)) {
                credentialCipher.decrypt(storedToken)
            } else {
                // One-time migration for sessions written by earlier LYRA builds.
                credentialCipher.encrypt(storedToken).also { migrated ->
                    prefs.edit().putString(PREF_PARTICIPANT_TOKEN, migrated).apply()
                }
                storedToken
            }
        } catch (_: Exception) {
            clearSession()
            return null
        }
        val expiresAtMs = prefs.getLong(PREF_EXPIRES_AT_MS, 0L)
        if (expiresAtMs in 1L..nowMs) {
            clearSession()
            return null
        }
        val localHost = prefs.getString(PREF_LOCAL_HOST, null)?.trim()?.takeIf { it.isNotEmpty() }
        val localPort = prefs.getInt(PREF_LOCAL_PORT, 0)
        val localPin = prefs.getString(PREF_LOCAL_PIN, null)?.trim()?.takeIf { it.isNotEmpty() }
        return PersistedJamSession(
            roomCode = roomCode,
            participantId = participantId,
            role = role,
            participantToken = token,
            expiresAtMs = expiresAtMs,
            localHost = localHost,
            localPort = localPort,
            localTlsPin = localPin,
        )
    }

    fun clearSession() {
        prefs.edit()
            .remove(PREF_ROOM_CODE)
            .remove(PREF_PARTICIPANT_ID)
            .remove(PREF_ROLE)
            .remove(PREF_PARTICIPANT_TOKEN)
            .remove(PREF_EXPIRES_AT_MS)
            .remove(PREF_LOCAL_HOST)
            .remove(PREF_LOCAL_PORT)
            .remove(PREF_LOCAL_PIN)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "lyra_jam_identity"
        private const val PREF_DEVICE_ID = "device_id"
        private const val PREF_DISPLAY_NAME = "display_name"
        private const val PREF_AUDIO_OFFSET_MS = "audio_output_offset_ms"
        private const val PREF_ROOM_CODE = "active_room_code"
        private const val PREF_PARTICIPANT_ID = "active_participant_id"
        private const val PREF_ROLE = "active_role"
        private const val PREF_PARTICIPANT_TOKEN = "active_participant_token"
        private const val PREF_EXPIRES_AT_MS = "active_expires_at_ms"
        private const val PREF_LOCAL_HOST = "active_local_host"
        private const val PREF_LOCAL_PORT = "active_local_port"
        private const val PREF_LOCAL_PIN = "active_local_pin"
        private const val ENCRYPTED_PREFIX = "v1:"
    }
}

/** Encryption boundary permits deterministic tests without an Android Keystore. */
internal interface JamCredentialCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}

/** AES-256-GCM key is generated in Android Keystore and never leaves the device. */
internal class AndroidKeystoreJamCredentialCipher : JamCredentialCipher {
    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key())
        } catch (_: java.security.GeneralSecurityException) {
            synchronized(KEY_LOCK) {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(KEY_ALIAS) }
                cipher.init(Cipher.ENCRYPT_MODE, key())
            }
        }
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + encrypted
        return PREFIX + android.util.Base64.encodeToString(payload, android.util.Base64.NO_WRAP)
    }

    override fun decrypt(ciphertext: String): String {
        require(ciphertext.startsWith(PREFIX))
        val payload = android.util.Base64.decode(ciphertext.removePrefix(PREFIX), android.util.Base64.NO_WRAP)
        require(payload.size > IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, payload, 0, IV_BYTES))
        return cipher.doFinal(payload.copyOfRange(IV_BYTES, payload.size)).toString(Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        return synchronized(KEY_LOCK) {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build())
            }.generateKey()
        }
    }

    private companion object {
        const val KEY_ALIAS = "lyra_jam_session_aes_gcm_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val PREFIX = "v1:"
        val KEY_LOCK = Any()
    }
}
