package app.lyra.music.data.jam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import app.lyra.music.MainActivity
import app.lyra.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class LocalJamHostInfo(
    val target: LocalJamTarget,
    val session: JamAuthSession,
    val qrUri: String,
    val loopbackUrl: String,
    val loopbackWsUrl: String,
)

/**
 * In-process controller shared between [LocalJamHostService] and [JamViewModel] (both owned inside
 * the same application process) so hosting survives screen off, backgrounding, and Activity changes.
 */
internal object LocalJamHostRuntime {
    private val hostStartMutex = Mutex()
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableActiveHost = MutableStateFlow<LocalJamHostInfo?>(null)
    val activeHost: StateFlow<LocalJamHostInfo?> = mutableActiveHost.asStateFlow()

    @Volatile private var serviceScope: CoroutineScope? = null
    @Volatile private var engine: LocalJamRoomEngine? = null
    @Volatile private var server: LocalJamHttpServer? = null
    @Volatile private var discovery: LocalJamDiscovery? = null
    @Volatile private var stopListener: (() -> Unit)? = null

    suspend fun startHosting(
        context: Context,
        deviceId: String,
        displayName: String,
        openRoom: Boolean = false,
        lanIpResolver: () -> String? = LocalJamDiscovery::resolveBestLanIpv4,
        wallClockNowMs: () -> Long = System::currentTimeMillis,
        monotonicNowMs: () -> Long = SystemClock::elapsedRealtime,
    ): LocalJamHostInfo = hostStartMutex.withLock {
        mutableActiveHost.value?.let { return@withLock it }
        val appContext = context.applicationContext
        stopHostingLocked(appContext, stopAndroidService = false)
        val hostIp = lanIpResolver()
            ?: throw JamServiceException("Connect to a Wi-Fi network or Mobile Hotspot before starting a Local Jam.")

        val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var hostEngine: LocalJamRoomEngine? = null
        var hostServer: LocalJamHttpServer? = null
        var hostDiscovery: LocalJamDiscovery? = null
        try {
            val createdEngine = LocalJamRoomEngine(
                scope = hostScope,
                clockNowMs = wallClockNowMs,
                monotonicNowMs = monotonicNowMs,
                onOpenRoomChanged = { code, isOpen, secret ->
                    updateOpenRoomAccess(code, isOpen, secret)
                },
            )
            hostEngine = createdEngine
            val createdServer = LocalJamHttpServer(roomEngine = createdEngine)
            hostServer = createdServer
            val port = createdServer.start(host = "0.0.0.0", requestedPort = 0)
            val session = createdEngine.createRoom(deviceId = deviceId, displayName = displayName, openRoom = openRoom)

            val target = LocalJamTarget(
                host = hostIp,
                port = port,
                roomCode = session.roomCode,
                tlsPin = createdServer.tlsIdentity.fingerprintSha256Hex,
                joinSecret = createdEngine.currentJoinSecret,
                hostName = displayName.trim().take(32),
                openRoom = openRoom,
            )
            val qrUri = LocalJamQrCodec.encode(target)
            val createdDiscovery = LocalJamDiscovery(appContext, monotonicNowMs).apply {
                startAdvertising(target, memberCount = 1)
            }
            hostDiscovery = createdDiscovery

            serviceScope = hostScope
            engine = createdEngine
            server = createdServer
            discovery = createdDiscovery

            val info = LocalJamHostInfo(
                target = target,
                session = session.copy(
                    wsUrl = "wss://127.0.0.1:$port/api/jam/rooms/${session.roomCode}/ws",
                ),
                qrUri = qrUri,
                loopbackUrl = "https://127.0.0.1:$port",
                loopbackWsUrl = "wss://127.0.0.1:$port/api/jam",
            )
            mutableActiveHost.value = info

            runCatching {
                val svcIntent = Intent(appContext, LocalJamHostService::class.java)
                    .putExtra(LocalJamHostService.EXTRA_ROOM_CODE, session.roomCode)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(svcIntent)
                } else {
                    appContext.startService(svcIntent)
                }
            }
            info
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                discovery = null
                server = null
                engine = null
                serviceScope = null
                mutableActiveHost.value = null
                runCatching { hostDiscovery?.stopAdvertising() }
                withTimeoutOrNull(500L) { runCatching { hostEngine?.shutdown() } }
                withTimeoutOrNull(500L) { runCatching { hostServer?.stopAndJoin() } }
                runCatching { hostScope.cancel() }
            }
            throw t
        }
    }

    fun updateMemberCount(count: Int) {
        discovery?.updateAdvertisedMembers(count)
    }

    fun refreshLanEndpointIfChanged() {
        val current = mutableActiveHost.value ?: return
        val newIp = LocalJamDiscovery.resolveBestLanIpv4() ?: return
        if (newIp == current.target.host) return
        val updatedTarget = current.target.copy(host = newIp)
        val updatedQr = LocalJamQrCodec.encode(updatedTarget)
        mutableActiveHost.value = current.copy(target = updatedTarget, qrUri = updatedQr)
        discovery?.updateAdvertisedTarget(updatedTarget, current.session.snapshot.participants.size.coerceAtLeast(1))
    }

    internal fun updateOpenRoomAccess(roomCode: String, openRoom: Boolean, joinSecret: String) {
        val current = mutableActiveHost.value ?: return
        if (current.target.roomCode != roomCode) return
        val updatedTarget = current.target.copy(
            openRoom = openRoom,
            joinSecret = if (openRoom) null else joinSecret.takeIf { it.isNotBlank() },
        )
        val updatedQr = LocalJamQrCodec.encode(updatedTarget)
        mutableActiveHost.value = current.copy(target = updatedTarget, qrUri = updatedQr)
        discovery?.updateAdvertisedTarget(updatedTarget, current.session.snapshot.participants.size.coerceAtLeast(1))
    }

    fun setOnExternalStopListener(listener: (() -> Unit)?) {
        stopListener = listener
    }

    internal fun notifyExternalStopFromNotification() {
        stopListener?.invoke()
    }

    fun stopHosting(context: Context): Job {
        val appContext = context.applicationContext
        return runtimeScope.launch {
            stopHostingAndAwait(appContext)
        }
    }

    suspend fun stopHostingAndAwait(context: Context) {
        val appContext = context.applicationContext
        hostStartMutex.withLock {
            stopHostingLocked(appContext, stopAndroidService = true)
        }
    }

    internal fun stopHostingFromNotification(
        context: Context,
        onComplete: () -> Unit,
    ): Job {
        val appContext = context.applicationContext
        notifyExternalStopFromNotification()
        return runtimeScope.launch {
            try {
                hostStartMutex.withLock {
                    stopHostingLocked(appContext, stopAndroidService = false)
                }
            } finally {
                withContext(NonCancellable) {
                    runCatching { onComplete() }
                }
            }
        }
    }

    private suspend fun stopHostingLocked(appContext: Context, stopAndroidService: Boolean) {
        withContext(NonCancellable) {
            val oldDiscovery = discovery
            val oldServer = server
            val oldEngine = engine
            val oldScope = serviceScope

            discovery = null
            server = null
            engine = null
            serviceScope = null
            mutableActiveHost.value = null

            // Deliver ROOM_CLOSED and close frames to connected clients while the server is still up.
            withTimeoutOrNull(750L) {
                runCatching { oldEngine?.shutdown() }
            }
            runCatching { oldDiscovery?.stopAdvertising() }
            withTimeoutOrNull(1_000L) {
                runCatching { oldServer?.stopAndJoin() }
            }
            runCatching { oldScope?.cancel() }
            if (stopAndroidService) {
                runCatching { appContext.stopService(Intent(appContext, LocalJamHostService::class.java)) }
            }
        }
    }
}

/**
 * Foreground Android service keeping the Local Jam server, WakeLock, WifiLock, and LAN discovery
 * responsive when the Host turns off the screen or switches apps.
 */
class LocalJamHostService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_HOST) {
            LocalJamHostRuntime.stopHostingFromNotification(this) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        val roomCode = intent?.getStringExtra(EXTRA_ROOM_CODE)
            ?: LocalJamHostRuntime.activeHost.value?.target?.roomCode
            ?: "JAM"
        promoteToForeground(roomCode)
        acquireLocks()
        registerNetworkWatch()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterNetworkWatch()
        releaseLocks()
        super.onDestroy()
    }

    private fun promoteToForeground(roomCode: String) {
        ensureNotificationChannel()
        val notification = buildNotification(roomCode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                    )
                } else {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                }
            } catch (_: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.jam_host_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(roomCode: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, LocalJamHostService::class.java).setAction(ACTION_STOP_HOST)
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_lyra_preview)
            .setContentTitle(getString(R.string.jam_host_notification_title, roomCode))
            .setContentText(getString(R.string.jam_host_notification_body))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.jam_close_room), stopPending)
            .build()
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Lyra:LocalJamHost")?.apply {
                    setReferenceCounted(false)
                    acquire(6L * 3_600_000L)
                }
            }
        }
        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "LyraLocalJamWifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun registerNetworkWatch() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                LocalJamHostRuntime.refreshLanEndpointIfChanged()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                LocalJamHostRuntime.refreshLanEndpointIfChanged()
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun unregisterNetworkWatch() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    companion object {
        const val EXTRA_ROOM_CODE = "room_code"
        private const val ACTION_STOP_HOST = "app.lyra.music.jam.ACTION_STOP_HOST"
        private const val CHANNEL_ID = "lyra_local_jam_host"
        private const val NOTIFICATION_ID = 4208
    }
}
