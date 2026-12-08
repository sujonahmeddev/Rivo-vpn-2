package app.rivo.vpn

import android.app.Application
import android.net.VpnService
import app.rivo.vpn.data.repository.CredentialMigration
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

        // Move stored credentials onto the Keystore-backed key before anything
        // else reads them. All-or-nothing: if it aborts, every row stays exactly
        // as it was and the legacy path keeps decrypting.
        // Move 1.1.26-style inline SSH proxy values onto proxy records.
        // Idempotent; any config that fails to migrate keeps its original
        // values and keeps connecting the old way.
        appScope.launch {
            runCatching { appGraph.migrateLegacyMessagePresets() }
                .onSuccess { count ->
                    if (count > 0) appGraph.logRepository.info("Messages", "Imported $count saved message(s) from the legacy library")
                }
                .onFailure { appGraph.logRepository.warn("Messages", "Legacy message import skipped — saved messages kept as they are") }
        }
        appScope.launch {
            runCatching { appGraph.migrateInlineSshProxies() }
                .onSuccess { count ->
                    if (count > 0) appGraph.logRepository.info("SSH", "Moved $count inline proxy configuration(s) to the Proxy Manager")
                }
                .onFailure { appGraph.logRepository.warn("SSH", "Inline proxy migration skipped — values kept as they are") }
        }

        appScope.launch {
            when (val migration = appGraph.configRepository.migrateCredentialsToKeystore()) {
                is CredentialMigration.Migrated ->
                    appGraph.logRepository.info("Security", "Credentials moved to Keystore (${migration.count})")
                CredentialMigration.Aborted ->
                    appGraph.logRepository.warn("Security", "Keystore migration skipped — stored data left unchanged")
                else -> Unit
            }
        }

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
