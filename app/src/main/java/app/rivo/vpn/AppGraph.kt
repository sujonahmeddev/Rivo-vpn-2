package app.rivo.vpn

import android.content.Context
import android.net.Uri
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.core.security.DeviceTokenCodec
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.prefs.SettingsDataStore
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.HistoryRepository
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.dnstt.DnsSshEngine
import app.rivo.vpn.net.tools.BestConfigFinder
import app.rivo.vpn.service.AutoConnectObserver
import app.rivo.vpn.service.ConnectionStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class AppGraph(val appContext: Context) {
    private val deviceSeed: ByteArray by lazy {
        CredentialCipher.loadOrCreateDeviceSeed(appContext)
    }

    val deviceAccessToken: String by lazy {
        DeviceTokenCodec.deriveToken(deviceSeed)
    }

    val credentialCipher: CredentialCipher by lazy {
        CredentialCipher(deviceSeed)
    }

    val database: RivoDatabase by lazy {
        RivoDatabase.build(appContext)
    }

    val settingsDataStore: SettingsDataStore by lazy {
        SettingsDataStore(appContext)
    }

    val logRepository: LogRepository by lazy {
        LogRepository(database.logDao())
    }

    val historyRepository: HistoryRepository by lazy {
        HistoryRepository(database.historyDao())
    }

    val configRepository: ConfigRepository by lazy {
        ConfigRepository(
            configDao = database.configDao(),
            collectionDao = database.collectionDao(),
            cipher = credentialCipher,
        )
    }

    val connectionStateHolder: ConnectionStateHolder by lazy {
        ConnectionStateHolder()
    }

    val bestConfigFinder: BestConfigFinder by lazy {
        BestConfigFinder()
    }

    val autoConnectObserver: AutoConnectObserver by lazy {
        AutoConnectObserver(
            context = appContext,
            settingsDataStore = settingsDataStore,
            configRepository = configRepository,
            stateHolder = connectionStateHolder,
            logRepository = logRepository,
        )
    }

    data class PendingQrShareData(
        val title: String,
        val bytes: ByteArray,
    )

    private val _pendingImportUris = MutableStateFlow<List<Uri>>(emptyList())
    val pendingImportUris: StateFlow<List<Uri>> = _pendingImportUris.asStateFlow()

    private val _pendingImportBytes = MutableStateFlow<List<ByteArray>>(emptyList())
    val pendingImportBytes: StateFlow<List<ByteArray>> = _pendingImportBytes.asStateFlow()

    @Volatile
    var pendingQrShare: PendingQrShareData? = null
        private set

    fun enqueueImportUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _pendingImportUris.update { it + uris }
    }

    fun consumeHeadImportUri() {
        _pendingImportUris.update { current ->
            if (current.isEmpty()) current else current.drop(1)
        }
    }

    fun enqueueImportBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        _pendingImportBytes.update { it + bytes }
    }

    fun consumeHeadImportBytes() {
        _pendingImportBytes.update { current ->
            if (current.isEmpty()) current else current.drop(1)
        }
    }

    fun setPendingQrShare(title: String, bytes: ByteArray) {
        pendingQrShare = PendingQrShareData(title = title, bytes = bytes)
    }

    fun createVpnEngine(): VpnEngine {
        return DnsSshEngine(appContext, logRepository)
    }

    companion object {
        fun from(context: Context): AppGraph {
            return (context.applicationContext as RivoApplication).appGraph
        }
    }
}
