package app.lyra.music.data.jam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalJamQrCodecTest {

    private val validPin = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun encodeDecodeRoundTripPreservesTargetSecretAndHostName() {
        val original = LocalJamTarget(
            host = "192.168.43.1",
            port = 51432,
            roomCode = "ab12cd",
            tlsPin = validPin,
            joinSecret = "a".repeat(64),
            hostName = "Kshitij's Pixel",
        )
        val encoded = LocalJamQrCodec.encode(original)
        assertTrue(encoded.startsWith("lyrajam://v2?"))
        val decoded = LocalJamQrCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals("192.168.43.1", decoded!!.host)
        assertEquals(51432, decoded.port)
        assertEquals("AB12CD", decoded.roomCode)
        assertEquals(LocalJamTls.shortPin(validPin), decoded.tlsPin)
        assertEquals("a".repeat(64), decoded.joinSecret)
        assertEquals("Kshitij's Pixel", decoded.hostName)
    }

    @Test
    fun openRoomIsExplicitAndProtectedRoomsRequireValidSecret() {
        val open = LocalJamTarget("192.168.43.1", 51432, "ab12cd", validPin, openRoom = true)
        assertTrue(LocalJamQrCodec.decode(LocalJamQrCodec.encode(open))!!.openRoom)
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=192.168.43.1&p=51432&c=AB12CD&pin=$validPin"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=192.168.43.1&p=51432&c=AB12CD&pin=$validPin&secret=short"))
    }

    @Test
    fun decodeRejectsInvalidSchemesHostsPortsAndPins() {
        val valid = LocalJamQrCodec.encode(
            LocalJamTarget(
                host = "10.0.0.5",
                port = 8443,
                roomCode = "XYZ789",
                tlsPin = validPin,
                joinSecret = "a".repeat(64),
            ),
        )
        assertNotNull(LocalJamQrCodec.decode(valid))

        assertNull(LocalJamQrCodec.decode("https://10.0.0.5:8443/jam"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v1?h=10.0.0.5&p=8443&c=XYZ789&pin=0123456789abcdef"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=..%2Fevil&p=8443&c=XYZ789&pin=0123456789abcdef"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=10.0.0.5&p=0&c=XYZ789&pin=0123456789abcdef"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=10.0.0.5&p=70000&c=XYZ789&pin=0123456789abcdef"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=10.0.0.5&p=8443&c=A!&pin=0123456789abcdef"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=10.0.0.5&p=8443&c=XYZ789&pin=tooshort"))
        assertNull(LocalJamQrCodec.decode("lyrajam://v2?h=10.0.0.5&p=8443&c=XYZ789&pin=zzzzzzzzzzzzzzzz"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun encodeRejectsBlankHost() {
        LocalJamQrCodec.encode(LocalJamTarget(host = "   ", port = 8443, roomCode = "ABC123", tlsPin = validPin))
    }

    @Test(expected = IllegalArgumentException::class)
    fun encodeRejectsShortPin() {
        LocalJamQrCodec.encode(LocalJamTarget(host = "192.168.1.10", port = 8443, roomCode = "ABC123", tlsPin = "abcd"))
    }
}
