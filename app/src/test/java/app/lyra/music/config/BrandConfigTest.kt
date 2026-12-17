package app.lyra.music.config

import app.lyra.music.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandConfigTest {
    @Test fun compiledDefaultsDisableTelemetryAndAnalytics() {
        assertFalse(BrandConfig.analyticsEnabled)
        assertEquals("", BuildConfig.LYRA_STATS_ENDPOINT)
        assertFalse(BrandConfig.legacyStatsEnabled)
        assertEquals("app.lyra.music", BuildConfig.APPLICATION_ID)
    }

    @Test fun resolvesProductionEndpointsOverHttpsAndWss() {
        val cfg = BrandConfig.resolve(
            envKey = "prod",
            apiBaseUrl = "https://api.lyra.example.com/",
            jamWsUrlOverride = "",
        )
        assertEquals(BrandConfig.Environment.PROD, cfg.environment)
        assertEquals("https://api.lyra.example.com", cfg.apiBaseUrl)
        assertEquals("wss://api.lyra.example.com/api/jam", cfg.jamWsBaseUrl)
        assertTrue(cfg.isJamConfigured)
        assertEquals("https://api.lyra.example.com/api/jam/rooms", cfg.createJamRoomUrl())
        assertEquals("https://api.lyra.example.com/api/jam/rooms/ABC234/join", cfg.joinJamRoomUrl("ABC234"))
        assertEquals("https://api.lyra.example.com/api/jam/rooms/ABC234", cfg.jamRoomSnapshotUrl("ABC234"))
        assertEquals("https://api.lyra.example.com/api/jam/rooms/ABC234/ws-ticket", cfg.jamWsTicketUrl("ABC234"))
        assertEquals("https://api.lyra.example.com/api/jam/rooms/ABC234/leave", cfg.leaveJamRoomUrl("ABC234"))
        assertEquals("wss://api.lyra.example.com/api/jam/rooms/ABC234/ws", cfg.jamRoomWsUrl("ABC234"))
    }

    @Test fun resolvesDevLoopbackHttpAndWsEndpoints() {
        val cfg = BrandConfig.resolve(
            envKey = "dev",
            apiBaseUrl = "http://10.0.2.2:8787",
            jamWsUrlOverride = "",
        )
        assertEquals(BrandConfig.Environment.DEV, cfg.environment)
        assertEquals("ws://10.0.2.2:8787/api/jam", cfg.jamWsBaseUrl)
        assertEquals("ws://10.0.2.2:8787/api/jam/rooms/XYZ789/ws", cfg.jamRoomWsUrl("XYZ789"))
    }

    @Test fun unconfiguredProdReturnsNullUrlsWithoutCrashing() {
        val cfg = BrandConfig.resolve(
            envKey = "prod",
            apiBaseUrl = "",
            jamWsUrlOverride = "",
        )
        assertFalse(cfg.isJamConfigured)
        assertNull(cfg.createJamRoomUrl())
        assertNull(cfg.jamRoomWsUrl("ABC234"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCleartextHttpInProduction() {
        BrandConfig.resolve(
            envKey = "prod",
            apiBaseUrl = "http://10.0.2.2:8787",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRemoteCleartextHttpEvenInDev() {
        BrandConfig.resolve(
            envKey = "dev",
            apiBaseUrl = "http://example.com",
        )
    }

    @Test fun resolvesDevPrivateLanHttpAndDerivedWsEndpoints() {
        listOf(
            "http://192.168.1.102:8787" to "ws://192.168.1.102:8787/api/jam",
            "http://10.0.0.15:8787" to "ws://10.0.0.15:8787/api/jam",
            "http://172.20.10.2:8787" to "ws://172.20.10.2:8787/api/jam",
        ).forEach { (httpUrl, expectedWsBase) ->
            val cfg = BrandConfig.resolve(
                envKey = "dev",
                apiBaseUrl = httpUrl,
                jamWsUrlOverride = "",
            )
            assertEquals(BrandConfig.Environment.DEV, cfg.environment)
            assertEquals(expectedWsBase, cfg.jamWsBaseUrl)
            assertEquals("$expectedWsBase/rooms/ABC234/ws", cfg.jamRoomWsUrl("ABC234"))
        }
    }

    @Test fun resolvesDevPrivateLanExplicitWsOverride() {
        val cfg = BrandConfig.resolve(
            envKey = "dev",
            apiBaseUrl = "http://192.168.1.102:8787",
            jamWsUrlOverride = "ws://192.168.1.102:8787/api/jam",
        )
        assertEquals("ws://192.168.1.102:8787/api/jam/rooms/XYZ789/ws", cfg.jamRoomWsUrl("XYZ789"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsLanHttpInProduction() {
        BrandConfig.resolve(
            envKey = "prod",
            apiBaseUrl = "http://192.168.1.102:8787",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSpoofedLoopbackPrefixInDev() {
        BrandConfig.resolve(
            envKey = "dev",
            apiBaseUrl = "http://localhost.evil.com:8787",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRange172SubnetInDev() {
        BrandConfig.resolve(
            envKey = "dev",
            apiBaseUrl = "http://172.32.0.1:8787",
        )
    }
}
