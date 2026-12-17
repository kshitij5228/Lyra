package app.lyra.music.update

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/** HTTPS-only redirect validation shared by release-index, manifest and APK requests. */
internal class TrustedUpdateRedirectPolicy(
    private val allowedHosts: Set<String>,
    private val maximumRedirects: Int = 5,
) {
    fun initial(raw: String): HttpUrl = raw.toHttpUrlOrNull()?.takeIf(::trusted)
        ?: throw IOException("Untrusted update URL")

    fun resolve(current: HttpUrl, location: String?, followed: Int, visited: Set<String>): HttpUrl {
        if (followed >= maximumRedirects) throw IOException("Too many update redirects")
        val value = location ?: throw IOException("Redirect without location")
        val next = current.resolve(value)?.takeIf(::trusted) ?: throw IOException("Untrusted update redirect")
        if (next.toString() in visited) throw IOException("Update redirect loop")
        return next
    }

    private fun trusted(url: HttpUrl): Boolean = url.scheme == "https" && url.host in allowedHosts &&
        url.port == 443 && url.username.isEmpty() && url.password.isEmpty()
}
