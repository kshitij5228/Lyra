package app.lyra.music.update

import com.google.crypto.tink.subtle.Ed25519Verify
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.erdtman.jcs.JsonCanonicalizer
import org.json.JSONObject
import java.time.Instant
import java.util.Base64

internal data class AuthenticatedUpdateMetadata(
    val packageId: String,
    val channel: String,
    val versionCode: Long,
    val versionName: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSha256: String,
    val apkSize: Long,
    val minimumVersionCode: Long,
    val mandatory: Boolean,
    val releaseNotes: String,
    val keyId: String,
    val issuedAt: Long,
    val expiresAt: Long,
)

/**
 * Verifies detached Ed25519 signatures over the RFC 8785 canonical JSON object with `signature`
 * omitted. Public keys are supplied by the app build; release metadata cannot add trust keys.
 */
internal class SignedUpdateManifestVerifier(
    private val trustedKeys: Map<String, ByteArray>,
    private val nowEpochSeconds: () -> Long = { Instant.now().epochSecond },
) {
    fun verify(
        raw: String,
        expectedPackage: String,
        expectedChannel: String,
        expectedVersionName: String,
        expectedAssetName: String,
        expectedAssetUrl: String,
        minimumAcceptedVersionCode: Long,
    ): AuthenticatedUpdateMetadata {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_MANIFEST_BYTES) { "Manifest too large" }
        val root = JSONObject(raw)
        require(root.getInt("formatVersion") == FORMAT_VERSION) { "Unsupported manifest format" }
        val signatureText = root.getString("signature")
        val keyId = root.getString("keyId")
        val publicKey = trustedKeys[keyId] ?: throw IllegalArgumentException("Unknown metadata key")
        require(publicKey.size == ED25519_PUBLIC_KEY_BYTES) { "Invalid configured public key" }
        val signature = Base64.getDecoder().decode(signatureText)
        require(signature.size == ED25519_SIGNATURE_BYTES) { "Malformed metadata signature" }

        val signedFields = JSONObject(raw)
        signedFields.remove("signature")
        val canonical = JsonCanonicalizer(signedFields.toString()).encodedString.toByteArray(Charsets.UTF_8)
        Ed25519Verify(publicKey).verify(signature, canonical)

        val packageId = root.getString("packageId")
        val channel = root.getString("channel")
        val versionName = root.getString("versionName")
        val assetName = root.getString("apkAssetName")
        val assetUrl = root.getString("apkDownloadUrl")
        val versionCode = root.getLong("versionCode")
        val apkSize = root.getLong("apkSize")
        val minimumVersionCode = root.getLong("minimumVersionCode")
        val digest = root.getString("apkSha256").lowercase()
        val issuedAt = root.getLong("issuedAt")
        val expiresAt = root.getLong("expiresAt")
        val now = nowEpochSeconds()
        require(root.getString("product") == "LYRA") { "Wrong product" }
        require(packageId == expectedPackage && packageId == "app.lyra.music") { "Wrong package" }
        require(channel == expectedChannel && channel == "direct") { "Wrong channel" }
        require(versionName == expectedVersionName && Version.parse(versionName) != null) { "Version mismatch" }
        require(versionCode > 0 && versionCode >= minimumAcceptedVersionCode) { "Rollback metadata" }
        require(minimumVersionCode > 0 && minimumVersionCode <= versionCode) { "Invalid minimum version" }
        require(assetName == expectedAssetName && assetName == "LYRA-v$versionName.apk") { "APK asset mismatch" }
        require(assetUrl == expectedAssetUrl && isTrustedAssetUrl(assetUrl)) { "APK URL mismatch" }
        require(digest.matches(Regex("[0-9a-f]{64}"))) { "Invalid APK checksum" }
        require(apkSize in 1..MAX_APK_BYTES) { "Invalid APK size" }
        val maxIssuedAt = if (now <= Long.MAX_VALUE - CLOCK_SKEW_SECONDS) now + CLOCK_SKEW_SECONDS else Long.MAX_VALUE
        require(issuedAt in 1L..maxIssuedAt) { "Invalid issue time" }
        require(expiresAt > now && expiresAt > issuedAt && expiresAt <= MAX_EXPIRES_AT_EPOCH_SECONDS) {
            "Expired or invalid expiry metadata"
        }
        val notes = root.getString("releaseNotes")
        require(notes.toByteArray(Charsets.UTF_8).size <= MAX_NOTES_BYTES) { "Release notes too large" }
        return AuthenticatedUpdateMetadata(
            packageId = packageId,
            channel = channel,
            versionCode = versionCode,
            versionName = versionName,
            apkAssetName = assetName,
            apkDownloadUrl = assetUrl,
            apkSha256 = digest,
            apkSize = apkSize,
            minimumVersionCode = minimumVersionCode,
            mandatory = root.getBoolean("mandatory"),
            releaseNotes = notes,
            keyId = keyId,
            issuedAt = issuedAt,
            expiresAt = expiresAt,
        )
    }

    private fun isTrustedAssetUrl(value: String): Boolean {
        val url = value.toHttpUrlOrNull() ?: return false
        return url.scheme == "https" && url.host == "github.com" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.encodedPath.contains("/releases/download/")
    }

    companion object {
        private const val FORMAT_VERSION = 1
        private const val ED25519_PUBLIC_KEY_BYTES = 32
        private const val ED25519_SIGNATURE_BYTES = 64
        private const val MAX_MANIFEST_BYTES = 64 * 1024
        private const val MAX_NOTES_BYTES = 32 * 1024
        private const val MAX_APK_BYTES = 512L * 1024 * 1024
        private const val CLOCK_SKEW_SECONDS = 300L
        private const val MAX_EXPIRES_AT_EPOCH_SECONDS = 253_402_300_799L // 9999-12-31 23:59:59 UTC
    }
}

internal fun parseTrustedUpdateKeys(encoded: String): Map<String, ByteArray> {
    if (encoded.isBlank()) return emptyMap()
    return encoded.split(',').associate { entry ->
        val separator = entry.indexOf('=')
        require(separator > 0) { "Malformed trusted update key configuration" }
        val id = entry.substring(0, separator).trim()
        require(id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) { "Invalid update key id" }
        id to Base64.getDecoder().decode(entry.substring(separator + 1).trim())
    }
}
