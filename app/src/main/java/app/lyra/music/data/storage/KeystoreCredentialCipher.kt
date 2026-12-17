package app.lyra.music.data.storage

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Authenticated credential cipher abstraction enabling deterministic unit tests without Android Keystore. */
internal interface CredentialCipher {
    fun encrypt(plaintext: ByteArray): String
    fun decrypt(encoded: String): ByteArray
    fun deleteKey()
}

/**
 * Android Keystore-backed AES-256-GCM cipher with per-encryption random IVs and prefix validation.
 * Keys never leave the device keystore; decryption failures throw [GeneralSecurityException] or
 * [IllegalArgumentException] so callers can safely purge unrecoverable entries without falling back to plaintext.
 */
internal class AndroidKeystoreCredentialCipher(
    private val keyAlias: String,
    private val encodedPrefix: String = "",
) : CredentialCipher {
    override fun encrypt(plaintext: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        } catch (_: GeneralSecurityException) {
            // Re-generate an invalidated Keystore key when writing fresh credentials.
            synchronized(KEY_LOCK) {
                runCatching { keyStore().deleteEntry(keyAlias) }
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            }
        }
        val iv = cipher.iv
        require(iv != null && iv.size == IV_BYTES) { "Unexpected GCM IV length" }
        val sealed = cipher.doFinal(plaintext)
        val payload = ByteArray(IV_BYTES + sealed.size)
        System.arraycopy(iv, 0, payload, 0, IV_BYTES)
        System.arraycopy(sealed, 0, payload, IV_BYTES, sealed.size)
        return encodedPrefix + Base64.getEncoder().encodeToString(payload)
    }

    override fun decrypt(encoded: String): ByteArray {
        require(encoded.startsWith(encodedPrefix)) { "Missing cipher version prefix" }
        val body = encoded.removePrefix(encodedPrefix)
        require(body.isNotEmpty()) { "Empty ciphertext" }
        val payload = Base64.getDecoder().decode(body)
        require(payload.size > IV_BYTES) { "Ciphertext truncated" }
        val key = synchronized(KEY_LOCK) {
            keyStore().getKey(keyAlias, null) as? SecretKey
        } ?: throw GeneralSecurityException("Keystore key unavailable for $keyAlias")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, payload, 0, IV_BYTES))
        return cipher.doFinal(payload, IV_BYTES, payload.size - IV_BYTES)
    }

    override fun deleteKey() {
        synchronized(KEY_LOCK) {
            runCatching { keyStore().deleteEntry(keyAlias) }
        }
    }

    private fun getOrCreateKey(): SecretKey = synchronized(KEY_LOCK) {
        val store = keyStore()
        (store.getKey(keyAlias, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER,
        ).apply {
            init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    private companion object {
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        val KEY_LOCK = Any()
    }
}

/**
 * Performs a synchronous [SharedPreferences.Editor.commit] for security/credential/migration state
 * where losing an in-flight async flush across process death would discard keys or migrations.
 */
@SuppressLint("ApplySharedPref")
internal inline fun SharedPreferences.commitSync(block: SharedPreferences.Editor.() -> Unit): Boolean =
    edit().apply(block).commit()
