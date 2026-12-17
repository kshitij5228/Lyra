package app.lyra.music.data.spotify

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.storage.AndroidKeystoreCredentialCipher
import app.lyra.music.data.storage.CredentialCipher
import app.lyra.music.data.storage.commitSync
import java.security.GeneralSecurityException
import org.json.JSONException
import org.json.JSONObject

internal class SessionVault internal constructor(
    private val prefs: SharedPreferences,
    private val cipher: CredentialCipher = AndroidKeystoreCredentialCipher(KEY),
) {
    constructor(context: Context) : this(
        prefs = (context.applicationContext ?: context).getSharedPreferences("spotify_accounts", Context.MODE_PRIVATE),
    )

    fun load(): StoredCredential? {
        val blob = prefs.getString(KEY_LOGIN5, null) ?: return null
        return try {
            val clear = cipher.decrypt(blob)
            try {
                val json = JSONObject(clear.decodeToString())
                val username = json.getString("username")
                val encodedCred = json.getString("credential")
                val credBytes = try {
                    java.util.Base64.getDecoder().decode(encodedCred)
                } catch (_: IllegalArgumentException) {
                    Base64.decode(encodedCred, Base64.NO_WRAP)
                }
                StoredCredential(username, credBytes)
            } finally {
                clear.fill(0)
            }
        } catch (_: GeneralSecurityException) {
            clearUnrecoverableCredential()
            null
        } catch (_: JSONException) {
            clearUnrecoverableCredential()
            null
        } catch (_: IllegalArgumentException) {
            clearUnrecoverableCredential()
            null
        }
    }

    fun save(credential: StoredCredential) {
        val credBase64 = java.util.Base64.getEncoder().encodeToString(credential.bytes)
        val clear = JSONObject()
            .put("username", credential.username)
            .put("credential", credBase64)
            .toString()
            .encodeToByteArray()
        try {
            val encoded = cipher.encrypt(clear)
            check(prefs.commitSync { putString(KEY_LOGIN5, encoded) }) { "Failed to persist Spotify session" }
        } finally {
            clear.fill(0)
        }
    }

    /** Short-lived tokens kept next to the account, under AES-256-GCM, so a start needs no request. */
    fun saveTokens(tokens: JSONObject): Boolean {
        val clear = tokens.toString().encodeToByteArray()
        return try {
            val encoded = cipher.encrypt(clear)
            prefs.commitSync { putString(KEY_TOKENS, encoded) }.also { committed ->
                if (!committed) {
                    runCatching {
                        DiagnosticLog.record("auth", "failed to commit Spotify session tokens", DiagnosticLog.Level.WARNING)
                    }
                }
            }
        } finally {
            clear.fill(0)
        }
    }

    fun loadTokens(): JSONObject? {
        val blob = prefs.getString(KEY_TOKENS, null) ?: return null
        return try {
            val clear = cipher.decrypt(blob)
            try {
                JSONObject(clear.decodeToString())
            } finally {
                clear.fill(0)
            }
        } catch (_: GeneralSecurityException) {
            prefs.commitSync { remove(KEY_TOKENS) }
            null
        } catch (_: JSONException) {
            prefs.commitSync { remove(KEY_TOKENS) }
            null
        } catch (_: IllegalArgumentException) {
            prefs.commitSync { remove(KEY_TOKENS) }
            null
        }
    }

    fun removeLegacySession() {
        prefs.commitSync { remove(KEY_LEGACY_REFRESH) }
    }

    fun clear() {
        prefs.commitSync {
            remove(KEY_LOGIN5)
            remove(KEY_TOKENS)
            remove(KEY_LEGACY_REFRESH)
        }
        cipher.deleteKey()
    }

    private fun clearUnrecoverableCredential() {
        prefs.commitSync {
            remove(KEY_LOGIN5)
            remove(KEY_TOKENS)
        }
        cipher.deleteKey()
    }

    private companion object {
        const val KEY = "spotify-login5-v1"
        const val KEY_LOGIN5 = "login5"
        const val KEY_TOKENS = "tokens"
        const val KEY_LEGACY_REFRESH = "refresh"
    }
}
