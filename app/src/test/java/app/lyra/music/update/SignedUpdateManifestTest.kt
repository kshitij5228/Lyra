package app.lyra.music.update

import org.erdtman.jcs.JsonCanonicalizer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class SignedUpdateManifestTest {
    private val now = 10_000L
    private val keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val publicKey = keyPair.public.encoded.takeLast(32).toByteArray()
    private val verifier = SignedUpdateManifestVerifier(mapOf("release-2026" to publicKey)) { now }

    @Test fun `accepts a valid signed manifest with the authenticated required flag`() {
        val verified = verifier.verify(signedManifest(), "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12)
        assertEquals(13L, verified.versionCode)
        assertTrue(verified.mandatory)
        assertEquals("LYRA release notes", verified.releaseNotes)
    }

    @Test fun `signature covers apk checksum mandatory flag version and download identity`() {
        listOf("apkSha256", "mandatory", "versionCode", "versionName", "apkDownloadUrl", "apkAssetName").forEach { field ->
            val changed = JSONObject(signedManifest()).put(field, when (field) {
                "apkSha256" -> "0".repeat(64)
                "mandatory" -> false
                "versionCode" -> 14
                "versionName" -> "1.4.0"
                "apkDownloadUrl" -> "https://github.com/lyra-org/lyra/releases/download/v1.3.0/evil.apk"
                else -> "evil.apk"
            })
            assertThrows(field, Exception::class.java) {
                verifier.verify(changed.toString(), "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12)
            }
        }
    }

    @Test fun `rejects wrong package channel unknown or revoked key expiry rollback and missing signature`() {
        assertThrows(Exception::class.java) { verifier.verify(signedManifest(), "other.package", "direct", "1.3.0", apkName, apkUrl, 12) }
        assertThrows(Exception::class.java) { verifier.verify(signedManifest(), "app.lyra.music", "play", "1.3.0", apkName, apkUrl, 12) }
        val expired = signedManifest(issuedAt = 8_000L, expiresAt = 9_000L)
        assertThrows(Exception::class.java) { verifier.verify(expired, "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12) }
        assertThrows(Exception::class.java) { verifier.verify(signedManifest(), "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 14) }
        val unknown = JSONObject(signedManifest()).put("keyId", "revoked-key")
        assertThrows(Exception::class.java) { verifier.verify(unknown.toString(), "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12) }
        val noSignature = JSONObject(signedManifest()).also { it.remove("signature") }
        assertThrows(Exception::class.java) { verifier.verify(noSignature.toString(), "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12) }
    }

    @Test fun `metadata signed with removed key is rejected and new trusted key enables rotation`() {
        val rotated = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val rotatedPublic = rotated.public.encoded.takeLast(32).toByteArray()
        val manifest = sign(JSONObject(signedManifest()).put("keyId", "release-2027"), rotated)
        val withRotation = SignedUpdateManifestVerifier(mapOf("release-2027" to rotatedPublic)) { now }
        assertEquals("release-2027", withRotation.verify(manifest, "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12).keyId)
        assertThrows(Exception::class.java) {
            SignedUpdateManifestVerifier(emptyMap()) { now }.verify(manifest, "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12)
        }
    }

    @Test fun `rejects malformed and unsigned data without fallback`() {
        assertThrows(Exception::class.java) { verifier.verify("{", "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12) }
        assertThrows(Exception::class.java) { verifier.verify("{}", "app.lyra.music", "direct", "1.3.0", apkName, apkUrl, 12) }
        assertFalse(parseTrustedUpdateKeys("").containsKey("release-2026"))
    }

    private fun signedManifest(issuedAt: Long = 9_000L, expiresAt: Long = 11_000L): String {
        val payload = JSONObject()
            .put("formatVersion", 1)
            .put("product", "LYRA")
            .put("packageId", "app.lyra.music")
            .put("channel", "direct")
            .put("versionCode", 13)
            .put("versionName", "1.3.0")
            .put("apkAssetName", apkName)
            .put("apkDownloadUrl", apkUrl)
            .put("apkSha256", "a".repeat(64))
            .put("apkSize", 12345)
            .put("minimumVersionCode", 12)
            .put("mandatory", true)
            .put("releaseNotes", "LYRA release notes")
            .put("keyId", "release-2026")
            .put("issuedAt", issuedAt)
            .put("expiresAt", expiresAt)
        return sign(payload, keyPair)
    }

    private fun sign(payload: JSONObject, key: KeyPair): String {
        val fields = JSONObject(payload.toString()).apply { remove("signature") }
        val canonical = JsonCanonicalizer(fields.toString()).encodedString.toByteArray(Charsets.UTF_8)
        val signature = Signature.getInstance("Ed25519").apply {
            initSign(key.private)
            update(canonical)
        }.sign()
        return fields.put("signature", Base64.getEncoder().encodeToString(signature)).toString()
    }

    private val apkName = "LYRA-v1.3.0.apk"
    private val apkUrl = "https://github.com/lyra-org/lyra/releases/download/v1.3.0/LYRA-v1.3.0.apk"
}
