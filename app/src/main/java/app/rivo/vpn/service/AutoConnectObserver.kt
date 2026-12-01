package app.rivo.vpn.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.data.prefs.SettingsDataStore
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.LogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AutoConnectObserver(
    private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val configRepository: ConfigRepository,
    private val stateHolder: ConnectionStateHolder,
    private val logRepository: LogRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var registered = false

    /** Registered callback (default-network on 24+, per-network on Android 6). */
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (registered) return
        registered = true
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    evaluateNetworkRules(capabilities)
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    evaluateNetworkRules(capabilities)
                }
            }
        }
        val registeredDefault = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        } else {
            false
        }
        if (registeredDefault) {
            networkCallback = callback
        } else {
            // Android 6 has no default-network callback; allNetworks +
            // registerNetworkCallback reports the same capabilities changes.
            networkCallback = callback
            runCatching {
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach {
                    runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback) }
                }
            }
        }
    }

    private fun evaluateNetworkRules(capabilities: NetworkCapabilities) {
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
        val status = stateHolder.state.value.status
        if (status != ConnectionStatus.DISCONNECTED) return
        if (VpnService.prepare(context) != null) return

        scope.launch {
            val settings = settingsDataStore.getSnapshot()
            val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val isCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

            val ssid = if (isWifi) extractSsid(capabilities) else null
            val ssidMatches = ssid != null && settings.autoConnectSsids.any {
                it.equals(ssid, ignoreCase = true)
            }

            val shouldConnect = ssidMatches ||
                (settings.autoConnect && settings.autoConnectWifi && isWifi) ||
                (settings.autoConnect && settings.autoConnectMobile && isCellular)

            if (shouldConnect) {
                val cfg = configRepository.getSelectedOrLatestConfig(settings.activeConfigId)
                if (cfg != null) {
                    logRepository.info("AutoConnect", "Network rule matched — starting ${cfg.name}")
                    RivoVpnService.startConnect(context, cfg.id)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSsid(capabilities: NetworkCapabilities): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = capabilities.transportInfo as? WifiInfo
            val raw = info?.ssid?.trim()?.removeSurrounding("\"")
            if (!raw.isNullOrBlank() && raw != "<unknown ssid>") return raw
        }
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val raw = wm?.connectionInfo?.ssid?.trim()?.removeSurrounding("\"")
        return raw?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }
}
