package app.rivo.vpn

import android.content.Context
import android.net.Uri
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnCoreEngine
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.core.security.DeviceTokenCodec
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.prefs.SettingsDataStore
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.HistoryRepository
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.dnstt.DnsSshEngine
import app.rivo.vpn.engine.singbox.LibboxBinaryLocator
import app.rivo.vpn.engine.singbox.LibboxBinaryResult
import app.rivo.vpn.engine.singbox.SingBoxEngine
import app.rivo.vpn.engine.ssh.SshOnlyEngine
import app.rivo.vpn.net.tools.BestConfigFinder
import app.rivo.vpn.service.AutoConnectObserver
import app.rivo.vpn.service.ConnectionStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class AppGraph(val appContext: Context) {
    private val deviceSeed: ByteArray by lazy {
        CredentialCipher.loadOrCreateDeviceSeed(appContext)
    }

    val deviceAccessToken: String by lazy {
        DeviceTokenCodec.deriveToken(deviceSeed)
    }

    /**
     * The Keystore-wrapped half of the credential key. `null` when this device
     * cannot use the Keystore (API 21/22) or when its key was lost — in both
     * cases the legacy scheme keeps the user's data readable.
     */
    private val keystoreSecret: ByteArray? by lazy {
        CredentialCipher.loadOrCreateKeystoreSecret(appContext)
    }

    /** True when stored credentials are protected by the device's Keystore. */
    val isKeystoreBacked: Boolean by lazy {
        CredentialCipher.isKeystoreBacked(appContext)
    }

    val credentialCipher: CredentialCipher by lazy {
        CredentialCipher(deviceSeed, keystoreSecret)
    }

    /**
     * The locked configuration whose secrets must never appear in a log.
     *
     * Set as soon as a locked config is known to be in play — not only while an
     * engine is running — so process output produced before/after a connect is
     * scrubbed too. This is what stops the engine tag ("DNSTT+SSH") and the
     * tunnel transport from being readable in Logs for a locked file.
     */
    @Volatile
    var activeLockedConfig: VpnConfig? = null

    val database: RivoDatabase by lazy {
        RivoDatabase.build(appContext)
    }

    val settingsDataStore: SettingsDataStore by lazy {
        SettingsDataStore(appContext)
    }

    val logRepository: LogRepository by lazy {
        LogRepository(database.logDao())
    }

    /**
     * History rows are filtered against the *current* lock state of the files
     * they name, not only against the flag stored beside them. Rows written by
     * builds that predate the flag carry the protocol name, and a file can be
     * locked after a row about it already exists; in both cases the name must
     * stop being shown. ConfigRepository is constructed here (rather than lazily
     * inside HistoryRepository) so the two share one source of truth.
     */
    val historyRepository: HistoryRepository by lazy {
        HistoryRepository(
            historyDao = database.historyDao(),
            lockedConfigIds = configRepository.configsFlow.map { configs ->
                configs.filter { it.locked }.map { it.id }.toSet()
            },
        )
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

    /** Share links pasted into the Import flow (vless://, ss://, wg://, …). */
    private val _pendingImportLinks = MutableStateFlow<List<String>>(emptyList())
    val pendingImportLinks: StateFlow<List<String>> = _pendingImportLinks.asStateFlow()

    fun enqueueImportLink(link: String) {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) return
        _pendingImportLinks.update { it + trimmed }
    }

    fun consumeHeadImportLink() {
        _pendingImportLinks.update { current ->
            if (current.isEmpty()) current else current.drop(1)
        }
    }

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

    /** Engine for a specific configuration; falls back to the DNSTT engine. */
    fun createVpnEngine(config: VpnConfig? = null): VpnEngine {
        return when (config?.protocol?.coreEngine) {
            VpnCoreEngine.SSH_ONLY -> SshOnlyEngine(appContext, logRepository)
            VpnCoreEngine.SING_BOX -> SingBoxEngine(
                context = appContext,
                logRepository = logRepository,
                dnsServerProvider = { settingsDataStore.getSnapshot().dns },
            )
            else -> DnsSshEngine(appContext, logRepository)
        }
    }

    /** True when an engine exists for this protocol in this build. */
    fun hasEngineFor(protocol: VpnProtocol): Boolean = when (protocol.coreEngine) {
        VpnCoreEngine.DNSTT_SSH -> true
        VpnCoreEngine.SSH_ONLY -> true
        VpnCoreEngine.SING_BOX -> LibboxBinaryLocator.locate(appContext) is LibboxBinaryResult.Found
    }

    companion object {
        fun from(context: Context): AppGraph {
            return (context.applicationContext as RivoApplication).appGraph
        }
    }
}
