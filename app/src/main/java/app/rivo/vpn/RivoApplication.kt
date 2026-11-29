package app.rivo.vpn

import android.app.Application
import android.net.VpnService
import app.rivo.vpn.service.RivoVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RivoApplication : Application() {
    lateinit var appGraph: AppGraph
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appGraph = AppGraph(this)
        appGraph.autoConnectObserver.start()

        appScope.launch {
            val settings = appGraph.settingsDataStore.getSnapshot()
            if (settings.autoConnect && VpnService.prepare(this@RivoApplication) == null) {
                val cfg = appGraph.configRepository.getSelectedOrLatestConfig(settings.activeConfigId)
                if (cfg != null) {
                    appGraph.logRepository.info("RivoApplication", "Auto-connect on launch starting ${cfg.name}")
                    RivoVpnService.startConnect(this@RivoApplication, cfg.id)
                }
            }
        }
    }
}
