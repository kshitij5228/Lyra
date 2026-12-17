package app.lyra.music.data.jam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalJamJoinAttemptLimiterTest {
    @Test fun `limits repeated invite failures and resets after success or expiry`() {
        var now = 1_000L
        val limiter = LocalJamJoinAttemptLimiter(nowMs = { now }, maxFailures = 2, windowMs = 60_000L)
        assertTrue(limiter.canAttempt("192.168.1.20"))
        limiter.recordFailure("192.168.1.20")
        assertTrue(limiter.canAttempt("192.168.1.20"))
        limiter.recordFailure("192.168.1.20")
        assertFalse(limiter.canAttempt("192.168.1.20"))
        assertTrue(limiter.canAttempt("192.168.1.21"))
        limiter.recordSuccess("192.168.1.20")
        assertTrue(limiter.canAttempt("192.168.1.20"))
        limiter.recordFailure("192.168.1.20")
        now += 60_000L
        assertTrue(limiter.canAttempt("192.168.1.20"))
    }
}
