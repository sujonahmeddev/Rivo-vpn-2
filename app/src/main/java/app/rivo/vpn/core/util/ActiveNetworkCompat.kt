package app.rivo.vpn.core.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build

/**
 * The active network, on every Android version this app installs on.
 *
 * `ConnectivityManager.getActiveNetwork()` is API 23, but the app now installs
 * on API 21 (Android 5.0) so that an APK exists for every phone. Both arrays
 * below are API 21 on the framework, so this is a real fallback rather than an
 * annotation silencer:
 *
 *  * `activeNetworkInfo` (deprecated, but present from API 1) for 21 and 22;
 *  * `allNetworks` for the remaining 21/22 edge cases where no network is
 *    reported as active yet (for example right after Wi-Fi comes up).
 *
 * From API 23 up it is exactly `cm.activeNetwork`, so behaviour on modern
 * phones is unchanged.
 */
object ActiveNetworkCompat {

    fun get(cm: ConnectivityManager): Network? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) return cm.activeNetwork

        @Suppress("DEPRECATION")
        val info = cm.activeNetworkInfo
        if (info != null && info.isConnected) {
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks
            // Match by type: on 21/22 a Network carries no type of its own, but
            // the legacy info does, and that is enough to pick the right one.
            networks.firstOrNull { network ->
                @Suppress("DEPRECATION")
                val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
                when (info.type) {
                    ConnectivityManager.TYPE_WIFI ->
                        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    ConnectivityManager.TYPE_MOBILE ->
                        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                    ConnectivityManager.TYPE_ETHERNET ->
                        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                    else -> false
                }
            }?.let { return it }
        }

        // Nothing reported active: prefer a network that can reach the internet,
        // then any network at all. Returning null keeps the caller's own
        // "no network" path intact.
        @Suppress("DEPRECATION")
        val networks = cm.allNetworks
        return networks.firstOrNull { network ->
            @Suppress("DEPRECATION")
            val caps = cm.getNetworkCapabilities(network)
            caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } ?: networks.firstOrNull()
    }

    /** Convenience for the tools screens, which only need the capabilities. */
    fun capabilities(cm: ConnectivityManager): android.net.NetworkCapabilities? {
        val network = get(cm) ?: return null
        return runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
    }

    /** Convenience for callers that used `context` directly. */
    fun get(context: Context): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        return get(cm)
    }
}
