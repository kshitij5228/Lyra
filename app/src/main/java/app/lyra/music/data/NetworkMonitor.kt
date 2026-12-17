package app.lyra.music.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CopyOnWriteArraySet
import app.lyra.music.data.preferences.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** What every layer asks before spending time on a request that cannot succeed. */
internal object NetworkMonitor {
    private val mutable = MutableStateFlow(true)
    val online: StateFlow<Boolean> = mutable.asStateFlow()
    private val mutableLanAvailable = MutableStateFlow(false)
    /** True when Wi-Fi, Ethernet, AP hotspot, or another non-loopback local network interface is usable (even without internet). */
    val lanAvailable: StateFlow<Boolean> = mutableLanAvailable.asStateFlow()
    private val mutableMetered = MutableStateFlow(false)
    /** Whether the network in use is billed by the byte, such as mobile data; quality follows it. */
    val metered: StateFlow<Boolean> = mutableMetered.asStateFlow()
    private val changeListeners = CopyOnWriteArraySet<() -> Unit>()
    private var started = false
    @Volatile private var connected = false
    @Volatile private var wifiOrLanTransport = false
    @Volatile private var userOffline = false
    @Volatile private var testOffline = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun publish(invalidate: Boolean = false) {
        val previous = mutable.value
        mutable.value = connected && !userOffline && !testOffline && !app.lyra.music.BuildConfig.FORCE_OFFLINE
        mutableLanAvailable.value = (wifiOrLanTransport || hasLocalNetworkInterface()) && !testOffline
        if (invalidate || previous != mutable.value) changeListeners.forEach { it() }
    }

    fun hasLocalNetworkInterface(): Boolean = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            val name = iface.name.lowercase()
            if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    return true
                }
            }
        }
        false
    }.getOrDefault(false)

    @Synchronized fun start(context: Context) {
        if (started) return
        started = true
        userOffline = SettingsStore.get(context).settings.value.offlineMode
        scope.launch {
            SettingsStore.get(context).settings.collect { setting ->
                userOffline = setting.offlineMode
                publish()
            }
        }
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        val initialCaps = manager.getNetworkCapabilities(manager.activeNetwork)
        connected = initialCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        wifiOrLanTransport = initialCaps?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
        } == true
        mutableMetered.value = manager.isActiveNetworkMetered
        publish()
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = manager.activeNetwork
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val switched = current != network
                current = network
                connected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                wifiOrLanTransport = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                mutableMetered.value = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                    !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)
                // Sockets of the previous network would otherwise stall the first requests of the new one.
                publish(invalidate = switched)
            }
            override fun onLost(network: Network) {
                if (current != network) return
                current = null
                connected = false
                wifiOrLanTransport = false
                publish(invalidate = true)
            }
        })
        runCatching {
            val lanRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            manager.registerNetworkCallback(lanRequest, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wifiOrLanTransport = true
                    publish()
                }
                override fun onLost(network: Network) {
                    wifiOrLanTransport = false
                    publish()
                }
            })
        }
    }

    /** Instrumented tests only. */
    fun setOfflineForTest(offline: Boolean) { testOffline = offline; publish() }

    /** Called whenever open connections stop being usable. */
    fun onConnectionsInvalidated(listener: () -> Unit): AutoCloseable {
        changeListeners.add(listener)
        return AutoCloseable { changeListeners.remove(listener) }
    }
}
