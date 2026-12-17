package app.lyra.music.update

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TrustedUpdateRedirectPolicyTest {
    private val policy = TrustedUpdateRedirectPolicy(setOf("github.com", "release-assets.githubusercontent.com"), maximumRedirects = 2)

    @Test fun `allows only HTTPS redirects to expected update hosts`() {
        val start = policy.initial("https://github.com/lyra/release.apk")
        assertEquals("release-assets.githubusercontent.com", policy.resolve(start, "https://release-assets.githubusercontent.com/asset", 0, setOf(start.toString())).host)
        listOf(
            "http://github.com/asset",
            "https://evil.example/asset",
            "https://release-assets.githubusercontent.com.evil.example/asset",
            "https://user:password@github.com/asset",
            "https://github.com:444/asset",
        ).forEach { bad -> assertThrows(Exception::class.java) { policy.resolve(start, bad, 0, setOf(start.toString())) } }
    }

    @Test fun `rejects loops missing locations and redirect chains over the limit`() {
        val start = policy.initial("https://github.com/lyra/release.apk")
        assertThrows(Exception::class.java) { policy.resolve(start, null, 0, emptySet()) }
        assertThrows(Exception::class.java) { policy.resolve(start, start.toString(), 0, setOf(start.toString())) }
        assertThrows(Exception::class.java) {
            policy.resolve("https://release-assets.githubusercontent.com/one".toHttpUrl(), "https://github.com/two", 2, emptySet())
        }
    }
}
