package app.lyra.music.update

import org.erdtman.jcs.JsonCanonicalizer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class AuthenticatedReleaseLoaderTest {

    private val repo = "lyra-org/lyra"
    private val now = 10_000L
    private val trustedKeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val trustedPublicKey = trustedKeyPair.public.encoded.takeLast(32).toByteArray()
    private val untrustedKeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    private class MemoryRollbackStore(override var highestVerifiedVersionCode: Long = 0L) : UpdateRollbackStore

    @Test
    fun `installed version release notes remain accessible after newer release raises anti-rollback floor`() {
        val rollbackStore = MemoryRollbackStore()
        val installedVersionName = "1.3.0"
        val installedVersionCode = 13L

        val apiByUrl = mapOf(
            "https://api.github.com/repos/$repo/releases/latest" to releaseJson("1.4.0", size = 20_000L),
            "https://api.github.com/repos/$repo/releases/tags/v1.3.0" to releaseJson("1.3.0", size = 12_345L),
        )
        val manifestByUrl = mapOf(
            manifestUrl("1.4.0") to signedManifestJson(versionName = "1.4.0", versionCode = 14L, apkSize = 20_000L, releaseNotes = "New 1.4.0 notes"),
            manifestUrl("1.3.0") to signedManifestJson(versionName = "1.3.0", versionCode = 13L, apkSize = 12_345L, releaseNotes = "Installed 1.3.0 notes"),
        )

        val loader = createLoader(
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            rollbackStore = rollbackStore,
            apiByUrl = apiByUrl,
            manifestByUrl = manifestByUrl,
        )
        val source = GitHubUpdateSource(repo, loader::loadLatestCandidate, loader::loadInstalledReleaseNotes)

        // Newer release 1.4.0 succeeds and raises rollback floor to 14
        val latest = source.latest()
        assertNotNull(latest)
        assertEquals("v1.4.0", latest!!.tag)
        assertEquals(14L, latest.versionCode)
        assertNotNull(latest.apk)
        assertEquals(14L, rollbackStore.highestVerifiedVersionCode)

        // Installed version release notes (versionCode 13 < floor 14) remain accessible without APK or rollback floor mutation
        val notesRelease = source.installedVersion(installedVersionName)
        assertNotNull(notesRelease)
        assertEquals("v1.3.0", notesRelease!!.tag)
        assertEquals("Installed 1.3.0 notes", notesRelease.notes)
        assertNull("Release notes fetch must never expose an installable APK", notesRelease.apk)
        assertEquals(false, notesRelease.required)
        assertEquals(14L, rollbackStore.highestVerifiedVersionCode)
    }

    @Test
    fun `older update candidates remain rejected after higher anti-rollback floor is recorded`() {
        val rollbackStore = MemoryRollbackStore(highestVerifiedVersionCode = 14L)
        val loader = createLoader(
            installedVersionCode = 13L,
            installedVersionName = "1.3.0",
            rollbackStore = rollbackStore,
            apiByUrl = mapOf("https://api.github.com/repos/$repo/releases/latest" to releaseJson("1.3.0", size = 12_345L)),
            manifestByUrl = mapOf(manifestUrl("1.3.0") to signedManifestJson(versionName = "1.3.0", versionCode = 13L, apkSize = 12_345L)),
        )

        val source = GitHubUpdateSource(repo, loader::loadLatestCandidate, loader::loadInstalledReleaseNotes)
        assertThrows(IOException::class.java) {
            source.latest()
        }
        assertEquals(14L, rollbackStore.highestVerifiedVersionCode)
    }

    @Test
    fun `release notes still reject invalid signatures untrusted keys package channel version mismatches and malformed data`() {
        val rollbackStore = MemoryRollbackStore(highestVerifiedVersionCode = 20L)

        // 1. Invalid signature
        val badSigManifest = JSONObject(signedManifestJson("1.3.0", 13L, 12_345L))
            .put("releaseNotes", "Tampered notes")
            .toString()
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), badSigManifest)

        // 2. Untrusted key
        val untrustedManifest = signedManifestJson("1.3.0", 13L, 12_345L, key = untrustedKeyPair, keyId = "unknown-key")
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), untrustedManifest)

        // 3. Package mismatch
        val wrongPackageManifest = signedManifestJson("1.3.0", 13L, 12_345L, packageId = "com.evil.app")
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), wrongPackageManifest)

        // 4. Channel mismatch
        val wrongChannelManifest = signedManifestJson("1.3.0", 13L, 12_345L, channel = "play")
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), wrongChannelManifest)

        // 5. Tag/version substitution returning another version's signed release on the installed tag URL
        assertNotesRejected(
            rollbackStore = rollbackStore,
            apiJson = releaseJson("1.4.0", 20_000L),
            manifestJson = signedManifestJson("1.4.0", 14L, 20_000L),
            installedVersionName = "1.3.0",
        )

        // 6. Malformed or missing manifest / empty keys
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), "{not-json")
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), null)
        assertNotesRejected(rollbackStore, releaseJson("1.3.0", 12_345L), signedManifestJson("1.3.0", 13L, 12_345L), verifier = null)

        // 7. Missing release (404 -> null API body) fails cleanly with null
        val notFoundLoader = createLoader(
            installedVersionCode = 13L,
            installedVersionName = "1.3.0",
            rollbackStore = rollbackStore,
            apiByUrl = emptyMap(),
            manifestByUrl = emptyMap(),
        )
        assertNull(notFoundLoader.loadInstalledReleaseNotes("https://api.github.com/repos/$repo/releases/tags/v1.3.0"))
    }

    private fun assertNotesRejected(
        rollbackStore: UpdateRollbackStore,
        apiJson: String,
        manifestJson: String?,
        installedVersionName: String = "1.3.0",
        verifier: SignedUpdateManifestVerifier? = SignedUpdateManifestVerifier(mapOf("release-2026" to trustedPublicKey)) { now },
    ) {
        val url = "https://api.github.com/repos/$repo/releases/tags/v$installedVersionName"
        val candidateVersion = runCatching { JSONObject(apiJson).getString("tag_name").removePrefix("v") }.getOrDefault("1.3.0")
        val loader = AuthenticatedReleaseLoader(
            repository = repo,
            expectedPackage = "app.lyra.music",
            expectedChannel = "direct",
            installedVersionCode = 13L,
            installedVersionName = installedVersionName,
            verifier = verifier,
            rollbackStore = rollbackStore,
            fetchApiJson = { if (it == url) apiJson else null },
            fetchManifestJson = { if (it == manifestUrl(candidateVersion)) manifestJson else null },
        )
        assertThrows(IOException::class.java) {
            loader.loadInstalledReleaseNotes(url)
        }
    }

    private fun createLoader(
        installedVersionCode: Long,
        installedVersionName: String,
        rollbackStore: UpdateRollbackStore,
        apiByUrl: Map<String, String>,
        manifestByUrl: Map<String, String>,
    ): AuthenticatedReleaseLoader = AuthenticatedReleaseLoader(
        repository = repo,
        expectedPackage = "app.lyra.music",
        expectedChannel = "direct",
        installedVersionCode = installedVersionCode,
        installedVersionName = installedVersionName,
        verifier = SignedUpdateManifestVerifier(mapOf("release-2026" to trustedPublicKey)) { now },
        rollbackStore = rollbackStore,
        fetchApiJson = { apiByUrl[it] },
        fetchManifestJson = { manifestByUrl[it] },
    )

    private fun apkUrl(versionName: String) =
        "https://github.com/$repo/releases/download/v$versionName/LYRA-v$versionName.apk"

    private fun manifestUrl(versionName: String) =
        "https://github.com/$repo/releases/download/v$versionName/LYRA-v$versionName.update.json"

    private fun releaseJson(versionName: String, size: Long): String {
        val apkAsset = JSONObject()
            .put("name", "LYRA-v$versionName.apk")
            .put("size", size)
            .put("state", "uploaded")
            .put("browser_download_url", apkUrl(versionName))
        val manifestAsset = JSONObject()
            .put("name", "LYRA-v$versionName.update.json")
            .put("size", 512)
            .put("state", "uploaded")
            .put("browser_download_url", manifestUrl(versionName))
        return JSONObject()
            .put("tag_name", "v$versionName")
            .put("draft", false)
            .put("prerelease", false)
            .put("html_url", "https://github.com/$repo/releases/tag/v$versionName")
            .put("assets", JSONArray(listOf(apkAsset, manifestAsset)))
            .toString()
    }

    private fun signedManifestJson(
        versionName: String,
        versionCode: Long,
        apkSize: Long,
        releaseNotes: String = "Release notes for $versionName",
        packageId: String = "app.lyra.music",
        channel: String = "direct",
        key: KeyPair = trustedKeyPair,
        keyId: String = "release-2026",
    ): String {
        val payload = JSONObject()
            .put("formatVersion", 1)
            .put("product", "LYRA")
            .put("packageId", packageId)
            .put("channel", channel)
            .put("versionCode", versionCode)
            .put("versionName", versionName)
            .put("apkAssetName", "LYRA-v$versionName.apk")
            .put("apkDownloadUrl", apkUrl(versionName))
            .put("apkSha256", "a".repeat(64))
            .put("apkSize", apkSize)
            .put("minimumVersionCode", 1)
            .put("mandatory", false)
            .put("releaseNotes", releaseNotes)
            .put("keyId", keyId)
            .put("issuedAt", now - 1_000L)
            .put("expiresAt", now + 1_000L)
        val canonical = JsonCanonicalizer(payload.toString()).encodedString.toByteArray(Charsets.UTF_8)
        val signature = Signature.getInstance("Ed25519").apply {
            initSign(key.private)
            update(canonical)
        }.sign()
        return payload.put("signature", Base64.getEncoder().encodeToString(signature)).toString()
    }
}
