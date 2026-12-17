package app.lyra.music.update

import app.lyra.music.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** Normalized release lookup contract. Play Store channels can supply managed updates separately. */
internal interface UpdateSource {
    val configured: Boolean
    fun latest(): GitHubRelease?
    fun installedVersion(versionName: String): GitHubRelease?
}

/** GitHub Releases adapter; metadata authentication and APK verification remain shared in AppUpdater. */
internal class GitHubUpdateSource(
    private val repository: String,
    private val loadLatest: (String) -> GitHubRelease?,
    private val loadNotes: (String) -> GitHubRelease? = loadLatest,
) : UpdateSource {
    override val configured: Boolean get() = repository.isNotBlank()
    override fun latest(): GitHubRelease? = if (configured) loadLatest("https://api.github.com/repos/$repository/releases/latest") else null
    override fun installedVersion(versionName: String): GitHubRelease? =
        if (configured) loadNotes("https://api.github.com/repos/$repository/releases/tags/v$versionName") else null
}

internal data class GitHubRelease(
    val tag: String,
    val notes: String,
    val page: String,
    val apk: ReleaseApk?,
    val required: Boolean = false,
    val versionCode: Long = 0,
) {
    companion object {
        val REPOSITORY = BuildConfig.UPDATE_REPOSITORY
        val LATEST_PAGE = if (REPOSITORY.isBlank()) "" else "https://github.com/$REPOSITORY/releases/latest"
        val API = if (REPOSITORY.isBlank()) "" else "https://api.github.com/repos/$REPOSITORY/releases"

        fun candidate(json: String, repository: String = REPOSITORY): GitHubReleaseCandidate? {
            if (repository.isBlank() || !repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) return null
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
            if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
            val tag = root.optString("tag_name")
            val version = Version.parse(tag) ?: return null
            if (tag != "v$version") return null
            val apkName = "LYRA-v$version.apk"
            val manifestName = "LYRA-v$version.update.json"
            val page = root.optString("html_url").takeIf { isRepositoryUrl(it, "/releases/tag/", repository) }
                ?: "https://github.com/$repository/releases/latest"
            val assets = root.optJSONArray("assets") ?: return null
            val accepted = (0 until assets.length()).mapNotNull { index ->
                runCatching { assets.getJSONObject(index) }.getOrNull()?.takeIf {
                    it.optString("state", "uploaded") == "uploaded"
                }
            }
            val apk = accepted.singleOrNull { it.optString("name") == apkName } ?: return null
            val manifest = accepted.singleOrNull { it.optString("name") == manifestName } ?: return null
            val apkUrl = apk.optString("browser_download_url")
            val manifestUrl = manifest.optString("browser_download_url")
            if (!isRepositoryAssetUrl(apkUrl, repository, tag, apkName) ||
                !isRepositoryAssetUrl(manifestUrl, repository, tag, manifestName)) return null
            val apiSize = apk.optLong("size", -1)
            if (apiSize <= 0) return null
            return GitHubReleaseCandidate(tag, version.toString(), page, apkName, apkUrl, manifestUrl, apiSize)
        }

        private fun isRepositoryUrl(value: String, suffix: String, repository: String): Boolean {
            val url = value.toHttpUrlOrNull() ?: return false
            return url.scheme == "https" && url.host == "github.com" && url.port == 443 &&
                url.username.isEmpty() && url.password.isEmpty() && url.encodedPath.startsWith("/$repository$suffix", ignoreCase = true)
        }

        private fun isRepositoryAssetUrl(value: String, repository: String, tag: String, name: String): Boolean {
            val url = value.toHttpUrlOrNull() ?: return false
            return url.scheme == "https" && url.host == "github.com" && url.port == 443 &&
                url.username.isEmpty() && url.password.isEmpty() &&
                url.encodedPath.equals("/$repository/releases/download/$tag/$name", ignoreCase = true)
        }
    }
}

internal data class GitHubReleaseCandidate(
    val tag: String,
    val versionName: String,
    val page: String,
    val apkName: String,
    val apkUrl: String,
    val manifestUrl: String,
    val apiApkSize: Long,
)

internal data class ReleaseApk(val name: String, val url: String, val bytes: Long, val sha256: String?)

/** Numeric release tags only; prereleases are deliberately outside the stable channel. */
internal class Version private constructor(private val parts: List<Long>) : Comparable<Version> {
    override fun compareTo(other: Version): Int {
        for (index in 0 until maxOf(parts.size, other.parts.size)) {
            val comparison = (parts.getOrNull(index) ?: 0).compareTo(other.parts.getOrNull(index) ?: 0)
            if (comparison != 0) return comparison
        }
        return 0
    }

    override fun toString() = parts.joinToString(".")

    companion object {
        fun parse(value: String): Version? {
            val normalized = value.trim().removePrefix("v").removePrefix("V")
            if (!normalized.matches(Regex("[0-9]+(\\.[0-9]+)*"))) return null
            val parts = normalized.split('.').map { it.toLongOrNull() ?: return null }
            return Version(parts)
        }
    }
}
