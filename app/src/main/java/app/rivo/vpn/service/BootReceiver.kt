package app.rivo.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import app.rivo.vpn.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val graph = AppGraph.from(appContext)
                val settings = graph.settingsDataStore.getSnapshot()
                if (settings.autoConnect && VpnService.prepare(appContext) == null) {
                    val config = graph.configRepository.getSelectedOrLatestConfig(settings.activeConfigId)
                    if (config != null) {
                        graph.logRepository.info("BootReceiver", "Auto-connect on boot starting ${config.name}")
                        RivoVpnService.startConnect(appContext, config.id)
                    }
                }
            } catch (e: Exception) {
                runCatching {
                    AppGraph.from(appContext).logRepository.warn(
                        "BootReceiver",
                        "Boot auto-connect failed (${e.message ?: e::class.java.simpleName})",
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }
}
