package app.lyra.music.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GitHubReleaseTest {
    @Test fun comparesVersionsNumericallyAndPadsMissingComponents() {
        assertTrue(Version.parse("v1.10.0")!! > Version.parse("1.9.9")!!)
        assertTrue(Version.parse("v2")!! > Version.parse("1.99.99")!!)
        assertEquals(0, Version.parse("1.2.0")!!.compareTo(Version.parse("1.2")!!))
        listOf("", "v", "1.2-beta", "1..2", "-1.2", "1.2.999999999999999999999999").forEach {
            assertNull(it, Version.parse(it))
        }
    }

    @Test fun requiresAUniqueAuthenticatedManifestAndTheNamedUniversalApk() {
        val candidate = candidate(release(asset("LYRA-v1.3.0.apk"), asset("LYRA-v1.3.0.update.json")))!!
        assertEquals("LYRA-v1.3.0.apk", candidate.apkName)
        assertEquals("https://github.com/lyra-org/lyra/releases/download/v1.3.0/LYRA-v1.3.0.update.json", candidate.manifestUrl)
        assertNull(candidate(release(asset("LYRA-v1.3.0.apk")))) // no unsigned fallback
        assertNull(candidate(release(asset("LYRA-v1.3.0.apk"), asset("LYRA-v1.3.0.update.json"), asset("LYRA-v1.3.0.update.json"))))
        assertNull(candidate(release(asset("LYRA-v1.3.0.update.json"), asset("arm64.apk"))))
    }

    @Test fun excludesDraftsPrereleasesAndInvalidVersions() {
        assertNull(candidate(release(asset("LYRA-v1.3.0.apk"), asset("LYRA-v1.3.0.update.json")).put("draft", true)))
        assertNull(candidate(release(asset("LYRA-v1.3.0.apk"), asset("LYRA-v1.3.0.update.json")).put("prerelease", true)))
        assertNull(candidate(release(asset("LYRA-v1.3.0.apk"), asset("LYRA-v1.3.0.update.json")).put("tag_name", "v1.3.0-rc1")))
    }

    @Test fun rejectsUnexpectedRepositoryUrlAndUnconfiguredRepository() {
        val release = release(asset("LYRA-v1.3.0.apk"), asset("LYRA-v1.3.0.update.json"))
        release.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "http://github.com/lyra-org/lyra/releases/download/v1.3.0/LYRA-v1.3.0.apk")
        assertNull(candidate(release))
        assertNull(GitHubRelease.candidate(release.toString(), ""))
    }

    @Test fun defaultTestBuildLeavesUpdateRepositoryUnconfigured() {
        assertTrue(GitHubRelease.REPOSITORY.isBlank())
        assertEquals("", GitHubRelease.LATEST_PAGE)
        assertEquals("", GitHubRelease.API)
    }

    private fun candidate(json: JSONObject) = GitHubRelease.candidate(json.toString(), "lyra-org/lyra")

    private fun release(vararg assets: JSONObject) = JSONObject().put("tag_name", "v1.3.0")
        .put("draft", false).put("prerelease", false)
        .put("html_url", "https://github.com/lyra-org/lyra/releases/tag/v1.3.0")
        .put("assets", JSONArray(assets.toList()))

    private fun asset(name: String) = JSONObject().put("name", name).put("size", 12345)
        .put("state", "uploaded")
        .put("browser_download_url", "https://github.com/lyra-org/lyra/releases/download/v1.3.0/$name")
}
