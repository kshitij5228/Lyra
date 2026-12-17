package app.lyra.music.ui.viewmodel

import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import androidx.mediarouter.media.MediaControlIntent
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import androidx.mediarouter.media.MediaRouterParams
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import app.lyra.music.R
import app.lyra.music.LyraModel
import app.lyra.music.data.Music
import app.lyra.music.data.isLocalTrack
import app.lyra.music.playback.LocalCastServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/** What the Cast device reports while it plays the queue. */
data class RemotePlayback(val isPlaying: Boolean, val positionMs: Long, val durationMs: Long, val index: Int)

internal data class CastConnectivitySnapshot(
    val wifiConnected: Boolean = false,
    val wifiRadioOn: Boolean = false,
    val wifiName: String? = null,
    val bluetoothEnabled: Boolean = false,
)

internal data class CastPlaybackSnapshot(
    val track: Music?,
    val queue: List<Music>,
    val positionMs: Int,
)

internal interface CastRemoteClientHandle {
    val isPlaying: Boolean
    val approximateStreamPosition: Long
    val streamDuration: Long
    val currentItemIndex: Int
    fun togglePlayback()
    fun queueNext()
    fun queuePrev()
    fun seek(positionMs: Long)
    fun detach()
}

internal interface CastSessionHandle {
    fun attachRemoteClient(
        queue: List<Music>,
        startIndex: Int,
        startPositionMs: Long,
        onRemoteStatusChanged: () -> Unit,
    ): CastRemoteClientHandle?
}

internal interface CastSessionEvents {
    fun onSessionStarting()
    fun onSessionStarted(session: CastSessionHandle)
    fun onSessionStartFailed()
    fun onSessionResuming()
    fun onSessionResumed(session: CastSessionHandle)
    fun onSessionResumeFailed()
    fun onSessionEnding()
    fun onSessionEnded()
}

internal interface CastLifecycleBackend {
    fun registerSessionListener(events: CastSessionEvents): Boolean
    fun unregisterSessionListener()
    fun startDiscovery(onRoutesChanged: () -> Unit): Boolean
    fun stopDiscovery()
    fun getMatchingRoutes(): List<MediaRouter.RouteInfo>
    fun getSelectedRoute(): MediaRouter.RouteInfo?
    fun unselectRoute()
    fun setSelectedRouteVolume(volume: Int)
    fun readConnectivity(): CastConnectivitySnapshot
}

private class AndroidCastLifecycleBackend(
    private val context: Context,
) : CastLifecycleBackend {

    private val router: MediaRouter by lazy {
        MediaRouter.getInstance(context).also {
            it.routerParams = MediaRouterParams.Builder().setMediaTransferReceiverEnabled(true).build()
        }
    }

    private val selector: MediaRouteSelector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .addControlCategory(MediaControlIntent.CATEGORY_LIVE_AUDIO)
            .addControlCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK)
            .build()
    }

    private var castContext: CastContext? = null
    private var registeredSessionListener: SessionManagerListener<CastSession>? = null
    private var registeredRouterCallback: MediaRouter.Callback? = null

    override fun registerSessionListener(events: CastSessionEvents): Boolean {
        if (registeredSessionListener != null) return true
        return runCatching {
            val listener = object : SessionManagerListener<CastSession> {
                override fun onSessionStarting(castSession: CastSession) = events.onSessionStarting()
                override fun onSessionStarted(castSession: CastSession, sessionId: String) =
                    events.onSessionStarted(AndroidCastSessionHandle(context, castSession))
                override fun onSessionStartFailed(castSession: CastSession, error: Int) = events.onSessionStartFailed()
                override fun onSessionResuming(castSession: CastSession, sessionId: String) = events.onSessionResuming()
                override fun onSessionResumed(castSession: CastSession, wasSuspended: Boolean) =
                    events.onSessionResumed(AndroidCastSessionHandle(context, castSession))
                override fun onSessionResumeFailed(castSession: CastSession, error: Int) = events.onSessionResumeFailed()
                override fun onSessionSuspended(castSession: CastSession, reason: Int) = Unit
                override fun onSessionEnding(castSession: CastSession) = events.onSessionEnding()
                override fun onSessionEnded(castSession: CastSession, error: Int) = events.onSessionEnded()
            }
            val instance = CastContext.getSharedInstance(context)
            instance.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
            castContext = instance
            registeredSessionListener = listener
            true
        }.getOrDefault(false)
    }

    override fun unregisterSessionListener() {
        val instance = castContext ?: return
        val listener = registeredSessionListener ?: return
        registeredSessionListener = null
        runCatching {
            instance.sessionManager.removeSessionManagerListener(listener, CastSession::class.java)
        }
    }

    override fun startDiscovery(onRoutesChanged: () -> Unit): Boolean {
        if (registeredRouterCallback != null) return true
        return runCatching {
            val callback = object : MediaRouter.Callback() {
                override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
                override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
                override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
                override fun onRouteVolumeChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
                override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = onRoutesChanged()
                override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = onRoutesChanged()
            }
            router.addCallback(
                selector,
                callback,
                MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN or MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY,
            )
            registeredRouterCallback = callback
            true
        }.getOrDefault(false)
    }

    override fun stopDiscovery() {
        val callback = registeredRouterCallback ?: return
        registeredRouterCallback = null
        runCatching { router.removeCallback(callback) }
    }

    override fun getMatchingRoutes(): List<MediaRouter.RouteInfo> =
        runCatching { router.routes.filter { it.matchesSelector(selector) && it.isEnabled } }
            .getOrDefault(emptyList())

    override fun getSelectedRoute(): MediaRouter.RouteInfo? =
        runCatching { router.selectedRoute }.getOrNull()

    override fun unselectRoute() {
        runCatching { router.unselect(MediaRouter.UNSELECT_REASON_STOPPED) }
    }

    override fun setSelectedRouteVolume(volume: Int) {
        runCatching { router.selectedRoute.requestSetVolume(volume) }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    override fun readConnectivity(): CastConnectivitySnapshot {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
        val wifiConnected = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val wifiRadioOn = runCatching {
            context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
        }.getOrDefault(false)
        val bluetoothEnabled = runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        }.getOrDefault(false)
        return CastConnectivitySnapshot(
            wifiConnected = wifiConnected,
            wifiRadioOn = wifiRadioOn,
            wifiName = null,
            bluetoothEnabled = bluetoothEnabled,
        )
    }
}

private class AndroidCastSessionHandle(
    private val context: Context,
    private val castSession: CastSession,
) : CastSessionHandle {
    override fun attachRemoteClient(
        queue: List<Music>,
        startIndex: Int,
        startPositionMs: Long,
        onRemoteStatusChanged: () -> Unit,
    ): CastRemoteClientHandle? {
        val device = castSession.castDevice ?: return null
        val address = localAddress() ?: return null
        val files = LocalCastServer(context, device.inetAddress, address)
        val items = try {
            queue.map { music ->
                val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                    putString(MediaMetadata.KEY_TITLE, music.title)
                    putString(MediaMetadata.KEY_ARTIST, music.subtitle)
                }
                val info = MediaInfo.Builder(files.publish(Uri.parse(music.mediaUri)))
                    .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                    .setContentType(context.contentResolver.getType(Uri.parse(music.mediaUri)) ?: "audio/mpeg")
                    .setMetadata(metadata)
                    .build()
                MediaQueueItem.Builder(info).setAutoplay(true).build()
            }.toTypedArray()
        } catch (t: Throwable) {
            runCatching { files.close() }
            return null
        }

        val remote = castSession.remoteMediaClient ?: run {
            runCatching { files.close() }
            return null
        }
        val mediaCallback = object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() = onRemoteStatusChanged()
            override fun onQueueStatusUpdated() = onRemoteStatusChanged()
        }
        val progress = RemoteMediaClient.ProgressListener { _, _ -> onRemoteStatusChanged() }
        remote.registerCallback(mediaCallback)
        remote.addProgressListener(progress, 1000L)
        remote.queueLoad(items, startIndex, MediaStatus.REPEAT_MODE_REPEAT_OFF, startPositionMs, null)

        return object : CastRemoteClientHandle {
            override val isPlaying: Boolean get() = remote.isPlaying
            override val approximateStreamPosition: Long get() = remote.approximateStreamPosition
            override val streamDuration: Long get() = remote.streamDuration
            override val currentItemIndex: Int
                get() {
                    val status = remote.mediaStatus ?: return 0
                    return status.getIndexById(status.currentItemId)
                }
            override fun togglePlayback() { remote.togglePlayback() }
            override fun queueNext() { remote.queueNext(null) }
            override fun queuePrev() { remote.queuePrev(null) }
            override fun seek(positionMs: Long) {
                remote.seek(MediaSeekOptions.Builder().setPosition(positionMs).build())
            }
            override fun detach() {
                runCatching { remote.removeProgressListener(progress) }
                runCatching { remote.unregisterCallback(mediaCallback) }
                runCatching { files.close() }
            }
        }
    }

    private fun localAddress(): java.net.InetAddress? = NetworkInterface.getNetworkInterfaces()?.toList()
        ?.filter { it.isUp && !it.isLoopback && it.name.startsWith("wlan") }
        ?.flatMap { it.inetAddresses.toList() }
        ?.firstOrNull { it is Inet4Address }
}

/**
 * Output devices for the cast panel. Bluetooth and system routes carry every track. Google Cast
 * receives local files only: a Spotify track stays on the phone, since sending it would mean taking
 * its audio out of the protected playback path.
 */
class CastController internal constructor(
    private val playbackSnapshotProvider: () -> CastPlaybackSnapshot,
    private val pauseLocalPlayback: () -> Unit,
    private val seekLocalPlayback: (Int) -> Unit,
    private val castLocalOnlyMessage: () -> String,
    private val backend: CastLifecycleBackend,
    private val toast: (String) -> Unit,
) {
    constructor(model: LyraModel, toast: (String) -> Unit) : this(
        playbackSnapshotProvider = {
            val state = model.player.state.value
            CastPlaybackSnapshot(track = state.track, queue = state.queue, positionMs = state.positionMs)
        },
        pauseLocalPlayback = { model.player.pause() },
        seekLocalPlayback = { model.player.seek(it) },
        castLocalOnlyMessage = {
            val appContext: Context = model.getApplication()
            appContext.getString(R.string.cast_local_only)
        },
        backend = AndroidCastLifecycleBackend(model.getApplication()),
        toast = toast,
    )

    private val mutableRoutes = MutableStateFlow<List<MediaRouter.RouteInfo>>(emptyList())
    val castRoutes: StateFlow<List<MediaRouter.RouteInfo>> = mutableRoutes.asStateFlow()
    private val mutableSelected = MutableStateFlow<MediaRouter.RouteInfo?>(null)
    val selectedRoute: StateFlow<MediaRouter.RouteInfo?> = mutableSelected.asStateFlow()
    private val mutableRefreshing = MutableStateFlow(false)
    val isRefreshingRoutes: StateFlow<Boolean> = mutableRefreshing.asStateFlow()
    private val mutableConnecting = MutableStateFlow(false)
    val isCastConnecting: StateFlow<Boolean> = mutableConnecting.asStateFlow()
    private val mutableRemoteActive = MutableStateFlow(false)
    val isRemotePlaybackActive: StateFlow<Boolean> = mutableRemoteActive.asStateFlow()
    private val mutableRemote = MutableStateFlow<RemotePlayback?>(null)
    val remotePlayback: StateFlow<RemotePlayback?> = mutableRemote.asStateFlow()
    private val mutableRouteVolume = MutableStateFlow(0)
    val routeVolume: StateFlow<Int> = mutableRouteVolume.asStateFlow()
    private val mutableWifiConnected = MutableStateFlow(false)
    val isWifiEnabled: StateFlow<Boolean> = mutableWifiConnected.asStateFlow()
    private val mutableWifiRadio = MutableStateFlow(false)
    val isWifiRadioOn: StateFlow<Boolean> = mutableWifiRadio.asStateFlow()
    private val mutableWifiName = MutableStateFlow<String?>(null)
    val wifiName: StateFlow<String?> = mutableWifiName.asStateFlow()
    private val mutableBluetoothOn = MutableStateFlow(false)
    val isBluetoothEnabled: StateFlow<Boolean> = mutableBluetoothOn.asStateFlow()
    private val mutableBluetoothName = MutableStateFlow<String?>(null)
    val bluetoothName: StateFlow<String?> = mutableBluetoothName.asStateFlow()
    private val mutableBluetoothDevices = MutableStateFlow<List<BluetoothAudioDeviceState>>(emptyList())
    val bluetoothAudioDeviceStates: StateFlow<List<BluetoothAudioDeviceState>> = mutableBluetoothDevices.asStateFlow()

    private var activeRemoteClient: CastRemoteClientHandle? = null
    private var isDiscoveryRegistered = false
    private var isSessionListenerRegistered = false

    internal val hasActiveDiscoveryForTest: Boolean
        get() = isDiscoveryRegistered

    internal val hasSessionListenerForTest: Boolean
        get() = isSessionListenerRegistered

    internal val hasAttachedRemoteClientForTest: Boolean
        get() = activeRemoteClient != null

    private val sessionEvents = object : CastSessionEvents {
        override fun onSessionStarting() { mutableConnecting.value = true }
        override fun onSessionStarted(session: CastSessionHandle) = begin(session)
        override fun onSessionStartFailed() { mutableConnecting.value = false }
        override fun onSessionResuming() { mutableConnecting.value = true }
        override fun onSessionResumed(session: CastSessionHandle) = begin(session)
        override fun onSessionResumeFailed() { mutableConnecting.value = false }
        override fun onSessionEnding() = end()
        override fun onSessionEnded() = end()
    }

    private fun ensureCastContext() {
        if (isSessionListenerRegistered) return
        if (backend.registerSessionListener(sessionEvents)) {
            isSessionListenerRegistered = true
        }
    }

    fun refreshCastRoutes() {
        ensureCastContext()
        mutableRefreshing.value = true
        try {
            if (!isDiscoveryRegistered) {
                isDiscoveryRegistered = backend.startDiscovery { publishRoutes() }
            }
            publishRoutes()
            refreshConnectivity()
        } finally {
            mutableRefreshing.value = false
        }
    }

    fun stopDiscovery() {
        if (!isDiscoveryRegistered) return
        isDiscoveryRegistered = false
        runCatching { backend.stopDiscovery() }
    }

    private fun publishRoutes() {
        mutableRoutes.value = backend.getMatchingRoutes()
        val selected = backend.getSelectedRoute()
        mutableSelected.value = selected
        mutableRouteVolume.value = selected?.volume ?: 0
        mutableBluetoothName.value = selected
            ?.takeIf { it.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH_A2DP }
            ?.name
    }

    fun refreshConnectivity() {
        val snapshot = backend.readConnectivity()
        mutableWifiConnected.value = snapshot.wifiConnected
        mutableWifiRadio.value = snapshot.wifiRadioOn
        mutableWifiName.value = snapshot.wifiName
        mutableBluetoothOn.value = snapshot.bluetoothEnabled
    }

    fun selectRoute(route: MediaRouter.RouteInfo) { route.select(); publishRoutes() }
    fun disconnect() { backend.unselectRoute(); publishRoutes() }
    fun setRouteVolume(volume: Int) {
        backend.setSelectedRouteVolume(volume)
        mutableRouteVolume.value = volume
    }

    private fun begin(castSession: CastSessionHandle) {
        detachActiveRemoteClient()
        mutableConnecting.value = false
        val state = playbackSnapshotProvider()
        val track = state.track
        val queue = state.queue.filter(Music::isLocalTrack)
        if (track == null || !track.isLocalTrack || queue.isEmpty()) {
            toast(castLocalOnlyMessage())
            return
        }
        val startIndex = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val remoteHandle = castSession.attachRemoteClient(
            queue = queue,
            startIndex = startIndex,
            startPositionMs = state.positionMs.toLong(),
            onRemoteStatusChanged = { publishRemote() },
        ) ?: return
        activeRemoteClient = remoteHandle
        pauseLocalPlayback()
        mutableRemoteActive.value = true
    }

    private fun detachActiveRemoteClient() {
        val current = activeRemoteClient ?: return
        activeRemoteClient = null
        runCatching { current.detach() }
    }

    private fun end() {
        val last = mutableRemote.value
        detachActiveRemoteClient()
        mutableConnecting.value = false
        if (mutableRemoteActive.value) {
            mutableRemoteActive.value = false
            mutableRemote.value = null
            // Playback comes back to the phone where the receiver stopped, paused.
            last?.let { seekLocalPlayback(it.positionMs.toInt()) }
        }
    }

    private fun publishRemote() {
        val remote = activeRemoteClient ?: return
        mutableRemote.value = RemotePlayback(
            isPlaying = remote.isPlaying,
            positionMs = remote.approximateStreamPosition,
            durationMs = remote.streamDuration,
            index = remote.currentItemIndex,
        )
    }

    fun togglePlayback() { activeRemoteClient?.togglePlayback() }
    fun next() { activeRemoteClient?.queueNext() }
    fun previous() { activeRemoteClient?.queuePrev() }
    fun seek(positionMs: Long) { activeRemoteClient?.seek(positionMs) }

    fun release() {
        stopDiscovery()
        detachActiveRemoteClient()
        if (isSessionListenerRegistered) {
            isSessionListenerRegistered = false
            runCatching { backend.unregisterSessionListener() }
        }
        mutableRefreshing.value = false
        mutableConnecting.value = false
        mutableRemoteActive.value = false
        mutableRemote.value = null
    }
}
