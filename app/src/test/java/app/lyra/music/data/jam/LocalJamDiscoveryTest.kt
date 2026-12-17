package app.lyra.music.data.jam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalJamDiscoveryTest {

    private val shortPin = "0123456789abcdef01234567"

    @Test
    fun parseBeaconJsonAcceptsValidLanBeaconAndNormalizesFields() {
        val raw = JSONObject()
            .put("type", "LYRA_JAM_BEACON")
            .put("v", 2)
            .put("c", "qwer12")
            .put("p", 50123)
            .put("pin", shortPin.uppercase())
            .put("h", "192.168.43.1")
            .put("n", "Host Device")
            .put("m", 3)
            .toString()

        val room = LocalJamDiscovery.parseBeaconJson(raw, fallbackSenderIp = "192.168.43.88", nowMs = 9_999L)
        assertNotNull(room)
        assertEquals("QWER12", room!!.target.roomCode)
        assertEquals(50123, room.target.port)
        assertEquals("192.168.43.1", room.target.host)
        assertEquals(shortPin, room.target.tlsPin)
        assertEquals("Host Device", room.target.hostName)
        assertNull("Broadcast beacons must never carry joinSecret", room.target.joinSecret)
        assertEquals(3, room.memberCount)
        assertEquals("udp", room.discoveredVia)
        assertEquals(9_999L, room.lastSeenAtMs)
    }

    @Test
    fun parseBeaconJsonRejectsWrongVersionPublicIpAndInvalidPorts() {
        val publicHostBeacon = JSONObject()
            .put("type", "LYRA_JAM_BEACON")
            .put("v", 2)
            .put("c", "QWER12")
            .put("p", 50123)
            .put("pin", shortPin)
            .put("h", "8.8.8.8")
            .toString()
        // When payload specifies non-site-local host AND fallback sender is also public, reject.
        assertNull(LocalJamDiscovery.parseBeaconJson(publicHostBeacon, fallbackSenderIp = "1.1.1.1", nowMs = 1L))

        val wrongVersion = JSONObject()
            .put("type", "LYRA_JAM_BEACON")
            .put("v", 1)
            .put("c", "QWER12")
            .put("p", 50123)
            .put("pin", shortPin)
            .put("h", "192.168.1.25")
            .toString()
        assertNull(LocalJamDiscovery.parseBeaconJson(wrongVersion, fallbackSenderIp = "192.168.1.25", nowMs = 1L))

        val badPort = JSONObject()
            .put("type", "LYRA_JAM_BEACON")
            .put("v", 2)
            .put("c", "QWER12")
            .put("p", 0)
            .put("pin", shortPin)
            .put("h", "192.168.1.25")
            .toString()
        assertNull(LocalJamDiscovery.parseBeaconJson(badPort, fallbackSenderIp = "192.168.1.25", nowMs = 1L))
    }

    @Test
    fun isSiteLocalIpv4IdentifiesPrivateAddressesOnly() {
        assertTrue(LocalJamDiscovery.isSiteLocalIpv4("192.168.1.1"))
        assertTrue(LocalJamDiscovery.isSiteLocalIpv4("10.120.0.5"))
        assertTrue(LocalJamDiscovery.isSiteLocalIpv4("172.16.0.2"))
        assertFalse(LocalJamDiscovery.isSiteLocalIpv4("8.8.8.8"))
        assertFalse(LocalJamDiscovery.isSiteLocalIpv4("127.0.0.1"))
    }
}
