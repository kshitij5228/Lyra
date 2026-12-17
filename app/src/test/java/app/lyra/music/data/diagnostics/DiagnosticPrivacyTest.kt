package app.lyra.music.data.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticPrivacyTest {
    @Test fun `report sanitizer redacts credentials identifiers urls and private paths`() {
        val source = """
            accountId=user-9342 token=secret-token Authorization: Bearer abc.def.ghi
            trackTitle="Private Song" artistName="Private Artist" albumId=album-998 mediaId=media-123
            videoId=dQw4w9WgXcQ url=https://private.example/path?token=abc
            path=C:\Users\Person\Music\secret.flac participantId=participant-123 joinSecret=secret
        """.trimIndent()
        val safe = DiagnosticLog.sanitizeForReport(source)
        listOf("secret-token", "abc.def.ghi", "Private Song", "Private Artist", "album-998", "media-123", "dQw4w9WgXcQ", "private.example", "Person", "participant-123", "joinSecret=secret")
            .forEach { assertFalse("leaked $it in $safe", safe.contains(it, ignoreCase = true)) }
        assertTrue(safe.contains("<url>"))
        assertTrue(safe.contains("<redacted>"))
    }

    @Test fun `exception logging retains class and status but never exception message`() {
        DiagnosticLog.recordFailure("test", IllegalStateException("token=secret accountId=private"), 503)
        val last = DiagnosticLog.lines().last()
        assertTrue(last.contains("IllegalStateException"))
        assertTrue(last.contains("status=503"))
        assertFalse(last.contains("secret"))
        assertFalse(last.contains("private"))
    }

    @Test fun `redacts https wss ws and lyrajam deep links with query parameters`() {
        val raw = listOf(
            "https://lyra-live.example.workers.dev/api/jam/rooms/K7M9P2/join?ticket=sec-991",
            "wss://192.168.1.42:8443/api/jam/rooms/K7M9P2/ws?ticket=ws-tok-88&token=auth-2",
            "ws://10.0.2.2:8080/rooms/ABCD23/ws?secret=mysecret",
            "lyrajam://v2?h=192.168.1.42&p=45870&c=K7M9P2&pin=0123456789abcdef0123456789abcdef&s=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&n=HostPhone",
        ).joinToString(" | ")

        val safe = DiagnosticLog.sanitizeForReport(raw)
        listOf("lyra-live", "K7M9P2", "ABCD23", "192.168.1.42", "10.0.2.2", "45870", "8443", "sec-991", "ws-tok-88", "auth-2", "mysecret", "0123456789abcdef", "HostPhone")
            .forEach { assertFalse("leaked $it in $safe", safe.contains(it, ignoreCase = true)) }
        assertEquals("<url> | <url> | <url> | <url>", safe)
    }

    @Test fun `redacts ipv4 and ipv6 addresses with and without ports`() {
        val raw = "v4=192.168.43.1:45870 direct=10.0.2.15 v6p=[2001:db8::1]:8443 loop=[::1]:8443 zone=[fe80::1%wlan0]:45870 raw6=2001:0db8:85a3:0000:0000:8a2e:0370:7334"
        val safe = DiagnosticLog.sanitizeForReport(raw)
        listOf("192.168.43.1", "45870", "10.0.2.15", "2001:db8", "8443", "::1", "fe80", "wlan0", "85a3", "7334")
            .forEach { assertFalse("leaked $it in $safe", safe.contains(it, ignoreCase = true)) }
        assertTrue(safe.contains("v4=<ip>"))
        assertTrue(safe.contains("direct=<ip>"))
        assertTrue(safe.contains("v6p=<ip>"))
        assertTrue(safe.contains("loop=<ip>"))
        assertTrue(safe.contains("zone=<ip>"))
        assertTrue(safe.contains("raw6=<ip>"))
    }

    @Test fun `redacts supported jam room code formats and auth query values`() {
        val raw = """
            roomCode=K7M9P2 room_code: ABCD23 {"roomCode":"X9K2M4","wsTicket":"t-secret","pin":"deadbeef"}
            No Local Jam room "P3R8T5" found on hotspot; code=N4W6Y2 /rooms/H8J2K3/ws?ticket=tq1&s=sq2
        """.trimIndent()
        val safe = DiagnosticLog.sanitizeForReport(raw)
        listOf("K7M9P2", "ABCD23", "X9K2M4", "t-secret", "deadbeef", "P3R8T5", "N4W6Y2", "H8J2K3", "tq1", "sq2")
            .forEach { assertFalse("leaked $it in $safe", safe.contains(it, ignoreCase = true)) }
    }

    @Test fun `preserves harmless technical diagnostics stack traces and version strings`() {
        val raw = "2026-12-15 14:32:13Z WARNING jam failure=IllegalStateException->IOException status=503 code=404 SHA256 playback/Media3 at MainActivity.onCreate:42 room closed version=1.3.0 from wss://192.168.1.10:8443/rooms/K7M9P2/ws?ticket=tok"
        val safe = DiagnosticLog.sanitizeForReport(raw)

        assertFalse(safe.contains("192.168.1.10"))
        assertFalse(safe.contains("K7M9P2"))
        assertFalse(safe.contains("ticket=tok"))
        assertTrue(safe.contains("2026-12-15 14:32:13Z WARNING jam"))
        assertTrue(safe.contains("failure=IllegalStateException->IOException"))
        assertTrue(safe.contains("status=503"))
        assertTrue(safe.contains("code=404"))
        assertTrue(safe.contains("SHA256"))
        assertTrue(safe.contains("playback/Media3"))
        assertTrue(safe.contains("MainActivity.onCreate:42"))
        assertTrue(safe.contains("room closed"))
        assertTrue(safe.contains("version=1.3.0"))
        assertTrue(safe.contains("<url>"))
    }

    @Test fun `repeated sanitization is idempotent and leaves sanitized output unchanged`() {
        val mixed = "thread=main IllegalStateException at Sync.run:18 host=192.168.1.5:8443 ws=wss://192.168.1.5:8443/rooms/K7M9P2/ws?ticket=abc deep=lyrajam://v2?h=192.168.1.5&p=8443&c=K7M9P2&pin=0123456789abcdef&open=1 ipv6=[fe80::1]:8443 path=/data/user/0/app.lyra.music/files"
        val once = DiagnosticLog.sanitizeForReport(mixed)
        val twice = DiagnosticLog.sanitizeForReport(once)
        val thrice = DiagnosticLog.sanitizeForReport(twice)

        assertEquals(once, twice)
        assertEquals(once, thrice)

        val alreadySanitized = "2026-12-15 14:32:13Z INFO jam host=<ip> url=<url> roomCode=<redacted> token=<redacted> email=<email>"
        assertEquals(alreadySanitized, DiagnosticLog.sanitizeForReport(alreadySanitized))
    }
}
