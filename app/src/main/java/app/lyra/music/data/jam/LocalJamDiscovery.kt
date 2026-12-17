package app.lyra.music.data.jam

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredLocalJamRoom(
    val target: LocalJamTarget,
    val memberCount: Int = 1,
    val discoveredVia: String = "lan",
    val lastSeenAtMs: Long = 0L,
)

/**
 * Dual-channel local discovery combining Android NSD (mDNS `_lyrajam._tcp.`) and UDP subnet
 * beacons (`UDP 45871`) so discovery works across both standard Wi-Fi routers and OEM hotspots
 * that drop multicast DNS.
 *
 * Security note: neither NSD TXT records nor UDP beacons ever broadcast `joinSecret` or auth tokens.
 */
internal class LocalJamDiscovery(
    context: Context,
    private val clockNowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        runCatching { appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull()
    private val wifiManager: WifiManager? =
        runCatching { appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager }.getOrNull()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val discoveredMap = ConcurrentHashMap<String, DiscoveredLocalJamRoom>()

    private val mutableRooms = MutableStateFlow<List<DiscoveredLocalJamRoom>>(emptyList())
    val rooms: StateFlow<List<DiscoveredLocalJamRoom>> = mutableRooms.asStateFlow()

    private val mutableScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = mutableScanning.asStateFlow()

    // Client-side discovery jobs
    private var clientMulticastLock: WifiManager.MulticastLock? = null
    private var udpListenJob: Job? = null
    private var udpProbeSocket: DatagramSocket? = null
    private var stalePruneJob: Job? = null
    private var nsdDiscoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile private var resolvingNsd = false
    private val pendingResolveQueue = ArrayDeque<NsdServiceInfo>()

    // Host-side announcement state
    private var hostMulticastLock: WifiManager.MulticastLock? = null
    private var hostBeaconJob: Job? = null
    private var hostProbeReplySocket: DatagramSocket? = null
    private var nsdRegistrationListener: NsdManager.RegistrationListener? = null
    @Volatile private var currentAdvertisedTarget: LocalJamTarget? = null
    @Volatile private var currentAdvertisedMembers: Int = 1

    fun startScanning() {
        if (mutableScanning.value) {
            scope.launch { sendUdpProbe() }
            return
        }
        mutableScanning.value = true
        acquireClientMulticastLock()
        startUdpListenerAndProbes()
        startNsdDiscovery()
        startStalePruner()
    }

    fun triggerQuickScanBurst() {
        if (!mutableScanning.value) {
            startScanning()
        } else {
            scope.launch { sendUdpProbe() }
        }
    }

    fun stopScanning() {
        mutableScanning.value = false
        udpListenJob?.cancel()
        udpListenJob = null
        stalePruneJob?.cancel()
        stalePruneJob = null
        runCatching { udpProbeSocket?.close() }
        udpProbeSocket = null
        stopNsdDiscovery()
        releaseClientMulticastLock()
        discoveredMap.clear()
        mutableRooms.value = emptyList()
    }

    fun startAdvertising(target: LocalJamTarget, memberCount: Int = 1) {
        stopAdvertising()
        currentAdvertisedTarget = target
        currentAdvertisedMembers = memberCount
        acquireHostMulticastLock()
        startHostUdpBeacons()
        registerNsdService(target)
    }

    fun updateAdvertisedMembers(memberCount: Int) {
        currentAdvertisedMembers = memberCount.coerceAtLeast(1)
    }

    fun updateAdvertisedTarget(target: LocalJamTarget, memberCount: Int = currentAdvertisedMembers) {
        val previous = currentAdvertisedTarget
        currentAdvertisedTarget = target
        currentAdvertisedMembers = memberCount.coerceAtLeast(1)
        if (previous == null || hostBeaconJob?.isActive != true) {
            startAdvertising(target, currentAdvertisedMembers)
        } else if (previous.openRoom != target.openRoom || previous.port != target.port || previous.host != target.host) {
            registerNsdService(target)
        }
    }

    fun stopAdvertising() {
        currentAdvertisedTarget = null
        hostBeaconJob?.cancel()
        hostBeaconJob = null
        runCatching { hostProbeReplySocket?.close() }
        hostProbeReplySocket = null
        unregisterNsdService()
        releaseHostMulticastLock()
    }

    private fun startUdpListenerAndProbes() {
        udpListenJob?.cancel()
        udpListenJob = scope.launch {
            val socket = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DISCOVERY_UDP_PORT))
                    soTimeout = 2_000
                }
            }.getOrElse {
                runCatching {
                    DatagramSocket().apply {
                        broadcast = true
                        soTimeout = 2_000
                    }
                }.getOrNull()
            } ?: return@launch

            socket.broadcast = true
            udpProbeSocket = socket

            // Send immediate probe burst
            launch {
                repeat(3) { idx ->
                    if (!isActive) return@launch
                    sendUdpProbeOn(socket)
                    if (idx < 2) delay(350L)
                }
            }

            val buf = ByteArray(2048)
            while (isActive && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val senderIp = packet.address?.hostAddress?.takeIf { !it.isNullOrBlank() } ?: continue
                    val msg = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    parseBeaconJson(msg, senderIp)?.let { recordDiscovery(it) }
                } catch (_: java.net.SocketTimeoutException) {
                    if (isActive && mutableScanning.value) {
                        sendUdpProbeOn(socket)
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    private suspend fun sendUdpProbe() {
        val sock = udpProbeSocket ?: return
        sendUdpProbeOn(sock)
    }

    private fun sendUdpProbeOn(socket: DatagramSocket) {
        val probe = JSONObject().put("type", "LYRA_JAM_PROBE").put("v", 2).toString().toByteArray(StandardCharsets.UTF_8)
        for (dest in broadcastAddresses()) {
            runCatching {
                socket.send(DatagramPacket(probe, probe.size, dest, DISCOVERY_UDP_PORT))
            }
        }
    }

    private fun startHostUdpBeacons() {
        hostBeaconJob?.cancel()
        hostBeaconJob = scope.launch {
            val sock = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DISCOVERY_UDP_PORT))
                    broadcast = true
                    soTimeout = 1_500
                }
            }.getOrElse {
                runCatching {
                    DatagramSocket().apply {
                        broadcast = true
                        soTimeout = 1_500
                    }
                }.getOrNull()
            } ?: return@launch
            hostProbeReplySocket = sock

            // Periodic broadcaster coroutine
            val advertiser = launch {
                while (isActive && !sock.isClosed) {
                    currentAdvertisedTarget?.let { target ->
                        val refreshedHost = resolveBestLanIpv4() ?: target.host
                        if (refreshedHost != target.host) {
                            currentAdvertisedTarget = target.copy(host = refreshedHost)
                        }
                        val beaconBytes = buildBeaconBytes(currentAdvertisedTarget ?: target, currentAdvertisedMembers)
                        for (dest in broadcastAddresses()) {
                            runCatching { sock.send(DatagramPacket(beaconBytes, beaconBytes.size, dest, DISCOVERY_UDP_PORT)) }
                        }
                    }
                    delay(1_800L)
                }
            }

            // Probe responder loop
            val buf = ByteArray(1024)
            try {
                while (isActive && !sock.isClosed) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        val msg = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                        val json = runCatching { JSONObject(msg) }.getOrNull() ?: continue
                        if (json.optString("type") == "LYRA_JAM_PROBE") {
                            currentAdvertisedTarget?.let { target ->
                                val reply = buildBeaconBytes(target, currentAdvertisedMembers)
                                runCatching { sock.send(DatagramPacket(reply, reply.size, packet.address, packet.port)) }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // Continue loop
                    } catch (_: Exception) {
                        if (sock.isClosed) break
                    }
                }
            } finally {
                advertiser.cancel()
            }
        }
    }

    private fun buildBeaconBytes(target: LocalJamTarget, memberCount: Int): ByteArray =
        JSONObject()
            .put("type", "LYRA_JAM_BEACON")
            .put("v", 2)
            .put("c", target.roomCode)
            .put("p", target.port)
            .put("pin", LocalJamTls.shortPin(target.tlsPin))
            .put("h", target.host)
            .put("n", target.hostName.orEmpty())
            .put("m", memberCount.coerceAtLeast(1))
            .put("o", target.openRoom)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

    internal fun parseBeaconJson(raw: String, fallbackSenderIp: String): DiscoveredLocalJamRoom? =
        Companion.parseBeaconJson(raw, fallbackSenderIp, clockNowMs())

    private fun startNsdDiscovery() {
        val mgr = nsdManager ?: return
        stopNsdDiscovery()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { mgr.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { mgr.stopServiceDiscovery(this) }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("lyrajam", ignoreCase = true)) return
                enqueueNsdResolve(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostCode = serviceInfo.serviceName.removePrefix("LYRA-").trim().uppercase(Locale.ROOT)
                if (lostCode.isNotEmpty()) {
                    discoveredMap.keys.filter { it.startsWith("$lostCode|") }.forEach { discoveredMap.remove(it) }
                    publishRooms()
                }
            }
        }
        nsdDiscoveryListener = listener
        runCatching {
            mgr.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    @Synchronized
    private fun enqueueNsdResolve(info: NsdServiceInfo) {
        pendingResolveQueue.addLast(info)
        if (!resolvingNsd) drainNextNsdResolve()
    }

    @Synchronized
    private fun drainNextNsdResolve() {
        val mgr = nsdManager
        if (mgr == null || !mutableScanning.value || pendingResolveQueue.isEmpty()) {
            resolvingNsd = false
            return
        }
        resolvingNsd = true
        val next = pendingResolveQueue.removeFirst()
        runCatching {
            @Suppress("DEPRECATION")
            mgr.resolveService(
                next,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        drainNextNsdResolve()
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        handleNsdResolved(resolved)
                        drainNextNsdResolve()
                    }
                },
            )
        }.onFailure {
            drainNextNsdResolve()
        }
    }

    private fun handleNsdResolved(info: NsdServiceInfo) {
        val attrs = info.attributes
        val code = attrs["c"]?.decodeToString()?.trim()?.uppercase(Locale.ROOT)
            ?: info.serviceName.removePrefix("LYRA-").trim().uppercase(Locale.ROOT)
        val pin = attrs["p"]?.decodeToString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val hostName = attrs["n"]?.decodeToString()?.trim()?.takeIf { it.isNotEmpty() }
        val hostAddr = resolveHostAddress(info)?.takeIf { isSiteLocalIpv4(it) } ?: return
        val port = info.port
        if (code.length !in 4..12 || port !in 1..65535 || pin.length < 16) return
        recordDiscovery(
            DiscoveredLocalJamRoom(
                target = LocalJamTarget(
                    host = hostAddr,
                    port = port,
                    roomCode = code,
                    tlsPin = pin,
                    joinSecret = null,
                    hostName = hostName,
                    openRoom = attrs["o"]?.decodeToString() == "1",
                ),
                memberCount = attrs["m"]?.decodeToString()?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                discoveredVia = "nsd",
                lastSeenAtMs = clockNowMs(),
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveHostAddress(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress?.let { return it }
        }
        return info.host?.hostAddress
    }

    private fun stopNsdDiscovery() {
        val mgr = nsdManager ?: return
        val listener = nsdDiscoveryListener ?: return
        nsdDiscoveryListener = null
        runCatching { mgr.stopServiceDiscovery(listener) }
        synchronized(this) {
            pendingResolveQueue.clear()
            resolvingNsd = false
        }
    }

    private fun registerNsdService(target: LocalJamTarget) {
        val mgr = nsdManager ?: return
        unregisterNsdService()
        val info = NsdServiceInfo().apply {
            serviceName = "LYRA-${target.roomCode}"
            serviceType = NSD_SERVICE_TYPE
            port = target.port
            setAttribute("c", target.roomCode)
            setAttribute("p", LocalJamTls.shortPin(target.tlsPin))
            if (target.openRoom) setAttribute("o", "1")
            target.hostName?.takeIf { it.isNotBlank() }?.let { setAttribute("n", it.take(32)) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsdRegistrationListener = listener
        runCatching {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterNsdService() {
        val mgr = nsdManager ?: return
        val listener = nsdRegistrationListener ?: return
        nsdRegistrationListener = null
        runCatching { mgr.unregisterService(listener) }
    }

    private fun startStalePruner() {
        stalePruneJob?.cancel()
        stalePruneJob = scope.launch {
            while (isActive && mutableScanning.value) {
                delay(3_000L)
                val now = clockNowMs()
                var changed = false
                discoveredMap.entries.removeIf { (_, room) ->
                    val expired = now - room.lastSeenAtMs > DISCOVERY_TTL_MS
                    if (expired) changed = true
                    expired
                }
                if (changed) publishRooms()
            }
        }
    }

    private fun recordDiscovery(room: DiscoveredLocalJamRoom) {
        val key = "${room.target.roomCode}|${room.target.host}|${room.target.port}"
        discoveredMap[key] = room
        publishRooms()
    }

    private fun publishRooms() {
        mutableRooms.update {
            discoveredMap.values
                .sortedByDescending { it.lastSeenAtMs }
                .distinctBy { it.target.roomCode }
                .sortedBy { it.target.roomCode }
        }
    }

    private fun acquireClientMulticastLock() {
        if (clientMulticastLock?.isHeld == true) return
        runCatching {
            clientMulticastLock = wifiManager?.createMulticastLock("LyraJamDiscoveryClient")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseClientMulticastLock() {
        runCatching { if (clientMulticastLock?.isHeld == true) clientMulticastLock?.release() }
        clientMulticastLock = null
    }

    private fun acquireHostMulticastLock() {
        if (hostMulticastLock?.isHeld == true) return
        runCatching {
            hostMulticastLock = wifiManager?.createMulticastLock("LyraJamDiscoveryHost")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseHostMulticastLock() {
        runCatching { if (hostMulticastLock?.isHeld == true) hostMulticastLock?.release() }
        hostMulticastLock = null
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase(Locale.ROOT)
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) continue
                iface.interfaceAddresses.forEach { ia ->
                    if (ia.address is Inet4Address && ia.broadcast != null) {
                        out.add(ia.broadcast)
                    }
                }
            }
        }
        runCatching { out.add(InetAddress.getByName("255.255.255.255")) }
        return out.toList()
    }

    companion object {
        const val NSD_SERVICE_TYPE = "_lyrajam._tcp."
        const val DISCOVERY_UDP_PORT = 45871
        private const val DISCOVERY_TTL_MS = 12_000L

        /** Selects the best local LAN / Hotspot IPv4 address on this Android device. */
        fun resolveBestLanIpv4(): String? = runCatching {
            val candidates = ArrayList<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase(Locale.ROOT)
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) continue
                val priority = when {
                    name.startsWith("ap") || name.startsWith("swlan") -> 110
                    name.startsWith("wlan") -> 100
                    name.startsWith("eth") || name.startsWith("rndis") -> 80
                    else -> 40
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidates += priority to addr.hostAddress.orEmpty()
                    }
                }
            }
            candidates.maxByOrNull { it.first }?.second?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun isSiteLocalIpv4(host: String): Boolean =
            runCatching {
                val addr = InetAddress.getByName(host)
                addr is Inet4Address && addr.isSiteLocalAddress
            }.getOrDefault(false)

        internal fun parseBeaconJson(
            raw: String,
            fallbackSenderIp: String,
            nowMs: Long,
        ): DiscoveredLocalJamRoom? {
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            if (obj.optString("type") != "LYRA_JAM_BEACON" || obj.optInt("v", 0) != 2) return null
            val code = obj.optString("c").trim().uppercase(Locale.ROOT)
            val port = obj.optInt("p", 0)
            val pin = obj.optString("pin").trim().lowercase(Locale.ROOT)
            val host = obj.optString("h").trim().takeIf { it.isNotEmpty() && isSiteLocalIpv4(it) } ?: fallbackSenderIp
            if (code.length !in 4..12 || port !in 1..65535 || pin.length < 16) return null
            if (!isSiteLocalIpv4(host) && host != "127.0.0.1") return null
            return DiscoveredLocalJamRoom(
                target = LocalJamTarget(
                    host = host,
                    port = port,
                    roomCode = code,
                    tlsPin = pin,
                    joinSecret = null,
                    hostName = obj.optString("n").trim().takeIf { it.isNotEmpty() },
                    openRoom = obj.optBoolean("o", false),
                ),
                memberCount = obj.optInt("m", 1).coerceAtLeast(1),
                discoveredVia = "udp",
                lastSeenAtMs = nowMs,
            )
        }
    }
}
