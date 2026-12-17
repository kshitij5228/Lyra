package app.lyra.music.config

import app.lyra.music.BuildConfig
import java.net.URI

/**
 * Centralized backend, environment, and privacy configuration for the application.
 *
 * Reads build-time values injected by Gradle (`BuildConfig.LYRA_ENV`, `BuildConfig.LYRA_API_BASE_URL`,
 * `BuildConfig.LYRA_JAM_WS_URL`, `BuildConfig.LYRA_STATS_ENDPOINT`). Firebase Analytics and legacy
 * live-listener telemetry stay disabled everywhere.
 */
object BrandConfig {
    enum class Environment(val key: String) {
        DEV("dev"),
        PROD("prod");

        companion object {
            fun fromKey(raw: String): Environment = when (raw.trim().lowercase()) {
                "prod", "production" -> PROD
                "dev", "development" -> DEV
                else -> throw IllegalArgumentException("Unsupported environment: $raw")
            }
        }
    }

    data class BackendEndpoints(
        val environment: Environment,
        val apiBaseUrl: String,
        val jamWsBaseUrl: String,
    ) {
        val isJamConfigured: Boolean
            get() = apiBaseUrl.isNotEmpty() && jamWsBaseUrl.isNotEmpty()

        fun createJamRoomUrl(): String? =
            apiBaseUrl.takeIf { it.isNotEmpty() }?.let { "$it/api/jam/rooms" }

        fun joinJamRoomUrl(roomCode: String): String? =
            apiBaseUrl.takeIf { it.isNotEmpty() }?.let { "$it/api/jam/rooms/$roomCode/join" }

        fun jamRoomSnapshotUrl(roomCode: String): String? =
            apiBaseUrl.takeIf { it.isNotEmpty() }?.let { "$it/api/jam/rooms/$roomCode" }

        fun jamWsTicketUrl(roomCode: String): String? =
            apiBaseUrl.takeIf { it.isNotEmpty() }?.let { "$it/api/jam/rooms/$roomCode/ws-ticket" }

        fun leaveJamRoomUrl(roomCode: String): String? =
            apiBaseUrl.takeIf { it.isNotEmpty() }?.let { "$it/api/jam/rooms/$roomCode/leave" }

        fun jamRoomWsUrl(roomCode: String): String? =
            jamWsBaseUrl.takeIf { it.isNotEmpty() }?.let { "$it/rooms/$roomCode/ws" }
    }

    const val JAM_ROOM_CODE_LENGTH: Int = 6
    const val JAM_MAX_PARTICIPANTS: Int = 10
    const val JAM_MAX_QUEUE_ITEMS: Int = 200
    const val JAM_HOST_GRACE_PERIOD_MS: Long = 30_000L
    const val JAM_EMPTY_ROOM_CLEANUP_MS: Long = 60_000L

    /** Firebase Analytics is removed across all environments. */
    const val analyticsEnabled: Boolean = false

    /** Legacy listener-count telemetry is retired and disabled by default. */
    val legacyStatsEnabled: Boolean
        get() = BuildConfig.LYRA_STATS_ENDPOINT.isNotBlank()

    val current: BackendEndpoints by lazy {
        resolve(
            envKey = BuildConfig.LYRA_ENV,
            apiBaseUrl = BuildConfig.LYRA_API_BASE_URL,
            jamWsUrlOverride = BuildConfig.LYRA_JAM_WS_URL,
        )
    }

    val environment: Environment
        get() = current.environment

    val apiBaseUrl: String
        get() = current.apiBaseUrl

    val jamWsBaseUrl: String
        get() = current.jamWsBaseUrl

    val isJamConfigured: Boolean
        get() = current.isJamConfigured

    fun createJamRoomUrl(): String? = current.createJamRoomUrl()

    fun joinJamRoomUrl(roomCode: String): String? = current.joinJamRoomUrl(roomCode)

    fun jamRoomSnapshotUrl(roomCode: String): String? = current.jamRoomSnapshotUrl(roomCode)

    fun jamWsTicketUrl(roomCode: String): String? = current.jamWsTicketUrl(roomCode)

    fun leaveJamRoomUrl(roomCode: String): String? = current.leaveJamRoomUrl(roomCode)

    fun jamRoomWsUrl(roomCode: String): String? = current.jamRoomWsUrl(roomCode)

    internal fun resolve(
        envKey: String,
        apiBaseUrl: String,
        jamWsUrlOverride: String = "",
    ): BackendEndpoints {
        val env = Environment.fromKey(envKey)
        val cleanHttp = apiBaseUrl.trim().trimEnd('/')
        if (cleanHttp.isNotEmpty()) {
            val isHttps = cleanHttp.startsWith("https://")
            val isLocalDevHttp = env == Environment.DEV && isAllowedDevCleartextUrl(cleanHttp, "http")
            require(isHttps || isLocalDevHttp) {
                "apiBaseUrl must use HTTPS (or loopback/emulator/private LAN HTTP in dev)"
            }
        }

        val cleanWsOverride = jamWsUrlOverride.trim().trimEnd('/')
        val resolvedWs = when {
            cleanWsOverride.isNotEmpty() -> {
                val isWss = cleanWsOverride.startsWith("wss://")
                val isLocalDevWs = env == Environment.DEV && isAllowedDevCleartextUrl(cleanWsOverride, "ws")
                require(isWss || isLocalDevWs) {
                    "jamWsUrlOverride must use WSS (or loopback/emulator/private LAN WS in dev)"
                }
                cleanWsOverride
            }
            cleanHttp.isEmpty() -> ""
            cleanHttp.startsWith("https://") -> "wss://${cleanHttp.removePrefix("https://")}/api/jam"
            else -> "ws://${cleanHttp.removePrefix("http://")}/api/jam"
        }

        return BackendEndpoints(
            environment = env,
            apiBaseUrl = cleanHttp,
            jamWsBaseUrl = resolvedWs,
        )
    }

    private fun isAllowedDevCleartextUrl(rawUrl: String, expectedScheme: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals(expectedScheme, ignoreCase = true) || uri.userInfo != null) {
            return false
        }
        val host = uri.host?.lowercase()?.trimStart('[')?.trimEnd(']') ?: return false
        return isDevLoopbackOrLanHost(host)
    }

    private fun isDevLoopbackOrLanHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1") {
            return true
        }
        return isRfc1918PrivateIpv4(host)
    }

    private fun isRfc1918PrivateIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }
}
