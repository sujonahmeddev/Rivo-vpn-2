package app.rivo.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import app.rivo.vpn.AppGraph
import app.rivo.vpn.MainActivity
import app.rivo.vpn.R
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.HistoryResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.net.relay.TunPacketRelay
import app.rivo.vpn.net.tools.NetworkTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class RivoVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var graph: AppGraph
    private var connectJob: Job? = null
    private var statsJob: Job? = null
    private var activeEngine: VpnEngine? = null
    private var activeRelay: TunPacketRelay? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var currentConfig: VpnConfig? = null
    private var sessionStartedAtMs: Long = 0L
    private var wasConnectedThisSession: Boolean = false
    private val userInitiatedStop = AtomicBoolean(false)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var registeredLegacyNetworks: Boolean = false
    @Volatile
    private var activeUnderlyingNetwork: Network? = null
    private val reconnectInProgress = AtomicBoolean(false)
    private val tunnelMutex = Mutex()

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph.from(applicationContext)
        ensureNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                handleUserDisconnect()
            }
            ACTION_CONNECT -> {
                val configId = intent.getStringExtra(EXTRA_CONFIG_ID)
                handleConnectRequest(configId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        super.onRevoke()
        graph.logRepository.warn(TAG, "VPN permission revoked by system")
        handleUserDisconnect()
    }

    override fun onDestroy() {
        unregisterNetworkObserver()
        cleanupTunnelResources()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleConnectRequest(requestedConfigId: String?) {
        userInitiatedStop.set(false)
        val previousJob = connectJob
        connectJob = serviceScope.launch {
            previousJob?.cancelAndJoin()
            val settings = graph.settingsDataStore.getSnapshot()
            val config = if (!requestedConfigId.isNullOrBlank()) {
                graph.configRepository.getConfigById(requestedConfigId)
            } else {
                graph.configRepository.getSelectedOrLatestConfig(settings.activeConfigId)
            }

            if (config == null) {
                val msg = "No configuration selected. Import a .rivo file or create one in Configs."
                graph.logRepository.error(TAG, msg)
                graph.connectionStateHolder.setFailed(msg)
                stopSelf()
                return@launch
            }

            currentConfig = config
            wasConnectedThisSession = false
            val safeHost = if (config.locked) "Locked configuration" else config.host
            Redactor.setActiveLockedConfig(config)
            graph.connectionStateHolder.setConnecting(config.id, config.name, safeHost, config.protocol)
            startForegroundWithNotification("Establishing tunnel…", settings)
            registerNetworkObserver()

            val ok = establishAndStartTunnel(config, settings, isReconnect = false)
            if (!ok && !userInitiatedStop.get()) {
                val error = graph.connectionStateHolder.state.value.errorMessage ?: "Connection failed"
                if (settings.notifyError) {
                    postErrorNotification(error)
                }
                if (graph.connectionStateHolder.state.value.status != ConnectionStatus.BLOCKED) {
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
    }

    private suspend fun establishAndStartTunnel(
        config: VpnConfig,
        settings: AppSettings,
        isReconnect: Boolean,
    ): Boolean {
        return tunnelMutex.withLock {
            cleanupTunnelResources()
            Redactor.setActiveLockedConfig(config)
            val safeHost = if (config.locked) "Locked configuration" else config.host

            val engine = graph.createVpnEngine(config)
            activeEngine = engine
            val connectResult = engine.connect(
                config = config,
                timeoutOverrideMs = settings.connectTimeoutSeconds * 1000,
                protector = { sock -> protect(sock) },
            )

            when (connectResult) {
                is EngineConnectResult.Success -> {
                    val tun = establishTun(settings, blockingOnly = false)
                    if (tun == null) {
                        cleanupTunnelResources()
                        val err = "Could not establish Android TUN interface — verify VPN permission"
                        if (!isReconnect) {
                            graph.logRepository.error(TAG, err)
                            graph.connectionStateHolder.setFailed(err, config.id, config.name, safeHost)
                            recordFailureHistory(config, err)
                        }
                        return@withLock false
                    }
                    tunInterface = tun

                    val startedAt = System.currentTimeMillis()
                    sessionStartedAtMs = startedAt
                    wasConnectedThisSession = true
                    val relay = TunPacketRelay(
                        tunFd = tun,
                        engine = engine,
                        dnsServer = settings.dns.ifBlank { "1.1.1.1" },
                        mtu = settings.mtu,
                        logRepository = graph.logRepository,
                        onUnexpectedDrop = { reason ->
                            if (!userInitiatedStop.get()) {
                                serviceScope.launch {
                                    handleUnexpectedTunnelDrop(reason)
                                }
                            }
                        },
                    )
                    activeRelay = relay
                    relay.start()

                    graph.configRepository.recordConnection(config.id, startedAt)
                    graph.connectionStateHolder.setConnected(
                        configId = config.id,
                        configName = config.name,
                        host = safeHost,
                        protocol = config.protocol,
                        startedAt = startedAt,
                        initialPingMs = connectResult.handshakeMs,
                    )
                    if (settings.notifyConnection) {
                        updateNotification("Connected · ${config.name}", settings)
                    }
                    startStatsTicker(config, relay, settings)
                    fetchPublicIpOnce()
                    true
                }

                is EngineConnectResult.Failure -> {
                    cleanupTunnelResources()
                    if (!isReconnect) {
                        val safeMsg = if (config.locked) {
                            Redactor.redactForLocked(connectResult.message, config)
                        } else {
                            connectResult.message
                        }
                        graph.logRepository.error(TAG, "Connect failed: $safeMsg")
                        graph.connectionStateHolder.setFailed(
                            safeMsg, config.id, config.name, safeHost, config.protocol,
                        )
                        recordFailureHistory(config, safeMsg)
                    }
                    false
                }
            }
        }
    }

    private fun startStatsTicker(config: VpnConfig, relay: TunPacketRelay, settings: AppSettings) {
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            var prevDown = relay.bytesDown.get()
            var prevUp = relay.bytesUp.get()
            var prevTickMs = System.currentTimeMillis()
            var lastPingMs = graph.connectionStateHolder.state.value.pingMs
            var pingCounter = 0

            val (hostOnly, portPart) = Formatters.parseHostAndOptionalPort(config.host, config.port)
            val pingPort = portPart ?: config.port

            while (isActive && !userInitiatedStop.get() &&
                graph.connectionStateHolder.state.value.status == ConnectionStatus.CONNECTED
            ) {
                delay(1000L)
                if (activeEngine?.isConnected() != true) {
                    if (!userInitiatedStop.get()) {
                        serviceScope.launch {
                            handleUnexpectedTunnelDrop("Tunnel process or SSH session disconnected")
                        }
                    }
                    break
                }
                val nowMs = System.currentTimeMillis()
                val deltaMs = (nowMs - prevTickMs).coerceAtLeast(1L)
                val curDown = relay.bytesDown.get()
                val curUp = relay.bytesUp.get()
                val downBps = Formatters.computeInstantSpeedBps(curDown - prevDown, deltaMs)
                val upBps = Formatters.computeInstantSpeedBps(curUp - prevUp, deltaMs)
                prevDown = curDown
                prevUp = curUp
                prevTickMs = nowMs

                if (pingCounter % 5 == 0) {
                    val measured = measureProtectedTcpPing(hostOnly, pingPort)
                    if (measured >= 0L) lastPingMs = measured
                }
                pingCounter++

                graph.connectionStateHolder.updateStats(
                    bytesDown = curDown,
                    bytesUp = curUp,
                    packetsDown = relay.packetsDown.get(),
                    packetsUp = relay.packetsUp.get(),
                    speedDownBps = downBps,
                    speedUpBps = upBps,
                    pingMs = lastPingMs,
                )

                val latestSettings = graph.settingsDataStore.getSnapshot()
                if (latestSettings.notifyConnection) {
                    val text = if (latestSettings.notifyTraffic) {
                        "Connected · ↓ ${Formatters.formatBytes(curDown)}  ↑ ${Formatters.formatBytes(curUp)}"
                    } else {
                        "Connected · ${config.name}"
                    }
                    updateNotification(text, latestSettings)
                }
            }
        }
    }

    private fun fetchPublicIpOnce() {
        serviceScope.launch {
            val ip = NetworkTools.lookupPublicIpOnly()
            if (graph.connectionStateHolder.state.value.status == ConnectionStatus.CONNECTED) {
                graph.connectionStateHolder.updatePublicIp(ip ?: "Unavailable")
            }
        }
    }

    private fun measureProtectedTcpPing(host: String, port: Int): Long {
        return runCatching {
            val start = System.nanoTime()
            Socket().use { sock ->
                protect(sock)
                sock.connect(InetSocketAddress(host, port), 2000)
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        }.getOrDefault(-1L)
    }

    private suspend fun handleUnexpectedTunnelDrop(reason: String) {
        if (userInitiatedStop.get()) return
        if (!reconnectInProgress.compareAndSet(false, true)) return
        try {
            val settings = graph.settingsDataStore.getSnapshot()
            val config = currentConfig ?: return
            val safeHost = if (config.locked) "Locked configuration" else config.host
            val safeReason = if (config.locked) Redactor.redactForLocked(reason, config) else reason
            statsJob?.cancel()

            if (settings.autoReconnect) {
                graph.connectionStateHolder.setReconnecting(config.id, config.name, safeHost, config.protocol)
                if (settings.notifyConnection) {
                    updateNotification("Reconnecting…", settings)
                }
                for (attempt in 1..3) {
                    if (userInitiatedStop.get()) return
                    graph.logRepository.warn(TAG, "Network change detected — reconnecting (attempt $attempt/3)")
                    delay(1200L * attempt)
                    if (establishAndStartTunnel(config, settings, isReconnect = true)) {
                        return
                    }
                }
                graph.logRepository.error(TAG, "Auto-reconnect gave up after 3 attempts")
            }

            if (settings.killSwitchEnabled) {
                activateKillSwitch(config, settings, safeReason)
            } else {
                cleanupTunnelResources()
                val err = "Tunnel dropped: $safeReason"
                graph.connectionStateHolder.setFailed(err, config.id, config.name, safeHost)
                recordFailureHistory(config, err)
                if (settings.notifyError) {
                    postErrorNotification(err)
                }
                stopForegroundCompat()
                stopSelf()
            }
        } finally {
            reconnectInProgress.set(false)
        }
    }

    private fun activateKillSwitch(config: VpnConfig, settings: AppSettings, reason: String) {
        cleanupTunnelResources()
        val safeHost = if (config.locked) "Locked configuration" else config.host
        val safeReason = if (config.locked) Redactor.redactForLocked(reason, config) else reason
        val blockingTun = establishTun(settings, blockingOnly = true)
        tunInterface = blockingTun
        val routingLabel = when {
            !settings.perAppEnabled -> "All apps blocked"
            settings.isIncludeMode -> "Selected apps (${settings.perAppPackages.size}) blocked"
            else -> "All except ${settings.perAppPackages.size} excluded app(s) blocked"
        }
        val msg = "Kill switch active ($routingLabel) after unexpected drop: $safeReason"
        graph.logRepository.warn(TAG, msg)
        graph.connectionStateHolder.setBlocked(
            message = msg,
            configId = config.id,
            configName = config.name,
            host = safeHost,
        )
        startForegroundWithNotification("Kill switch — traffic blocked ($routingLabel)", settings)
        if (settings.notifyError) {
            postErrorNotification("Kill switch engaged: traffic is blocked")
        }
    }

    private fun handleUserDisconnect() {
        userInitiatedStop.set(true)
        connectJob?.cancel()
        statsJob?.cancel()
        unregisterNetworkObserver()

        val prevState = graph.connectionStateHolder.state.value
        val cfg = currentConfig
        val wasConnected = wasConnectedThisSession || prevState.status == ConnectionStatus.CONNECTED
        val startedAt = if (sessionStartedAtMs > 0L) sessionStartedAtMs else System.currentTimeMillis()
        val durationSec = if (wasConnected) {
            ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
        } else 0L

        graph.connectionStateHolder.setDisconnecting()

        serviceScope.launch {
            cleanupTunnelResources()
            if (cfg != null && (wasConnected || prevState.status == ConnectionStatus.CONNECTING || prevState.status == ConnectionStatus.RECONNECTING)) {
                val result = if (wasConnected) HistoryResult.SUCCESS else HistoryResult.STOPPED
                graph.historyRepository.recordSession(
                    configId = cfg.id,
                    configName = cfg.name,
                    protocolLabel = cfg.protocol.displayName,
                    host = if (cfg.locked) "[locked]" else cfg.host,
                    startedAt = startedAt,
                    durationSeconds = durationSec,
                    bytesUp = prevState.bytesUp,
                    bytesDown = prevState.bytesDown,
                    result = result,
                )
            }
            graph.logRepository.info(TAG, "Tunnel disconnected by user")
            graph.connectionStateHolder.setDisconnected()
            stopForegroundCompat()
            stopSelf()
        }
    }

    private suspend fun recordFailureHistory(config: VpnConfig, reason: String) {
        val now = System.currentTimeMillis()
        val safeReason = if (config.locked) Redactor.redactForLocked(reason, config) else reason
        graph.historyRepository.recordSession(
            configId = config.id,
            configName = config.name,
            protocolLabel = config.protocol.displayName,
            host = if (config.locked) "[locked]" else config.host,
            startedAt = if (sessionStartedAtMs > 0L) sessionStartedAtMs else now,
            durationSeconds = 0L,
            bytesUp = 0L,
            bytesDown = 0L,
            result = HistoryResult.FAILED,
        )
        graph.logRepository.error(TAG, "Session failed (${config.name}): $safeReason")
    }

    private fun establishTun(settings: AppSettings, blockingOnly: Boolean): ParcelFileDescriptor? {
        return runCatching {
            val builder = Builder()
                .setSession(if (blockingOnly) "Rivo VPN (Kill Switch)" else "Rivo VPN")
                .addAddress("10.77.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .setMtu(settings.mtu)
                .addDnsServer(settings.dns.ifBlank { "1.1.1.1" })
                .setBlocking(true)

            if (settings.perAppEnabled && settings.perAppPackages.isNotEmpty()) {
                if (settings.isIncludeMode) {
                    var addedAllowed = false
                    for (pkg in settings.perAppPackages) {
                        if (pkg != packageName) {
                            if (runCatching { builder.addAllowedApplication(pkg) }.isSuccess) {
                                addedAllowed = true
                            }
                        }
                    }
                    if (!addedAllowed) {
                        runCatching { builder.addDisallowedApplication(packageName) }
                    }
                } else {
                    runCatching { builder.addDisallowedApplication(packageName) }
                    for (pkg in settings.perAppPackages) {
                        runCatching { builder.addDisallowedApplication(pkg) }
                    }
                }
            } else {
                runCatching { builder.addDisallowedApplication(packageName) }
            }

            builder.establish()
        }.getOrNull()
    }

    @Synchronized
    private fun cleanupTunnelResources() {
        runCatching { activeRelay?.stop() }
        activeRelay = null
        runCatching { activeEngine?.disconnect() }
        activeEngine = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        Redactor.clearActiveLockedSecrets()
    }

    private fun registerNetworkObserver() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        activeUnderlyingNetwork = cm.activeNetwork
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val prev = activeUnderlyingNetwork
                activeUnderlyingNetwork = network
                val status = graph.connectionStateHolder.state.value.status
                if (status == ConnectionStatus.BLOCKED && !userInitiatedStop.get()) {
                    val cfg = currentConfig ?: return
                    val safeHost = if (cfg.locked) "Locked configuration" else cfg.host
                    serviceScope.launch {
                        val settings = graph.settingsDataStore.getSnapshot()
                        graph.logRepository.info(TAG, "Network restored while kill switch active — attempting recovery")
                        graph.connectionStateHolder.setReconnecting(cfg.id, cfg.name, safeHost, cfg.protocol)
                        if (!establishAndStartTunnel(cfg, settings, isReconnect = true)) {
                            activateKillSwitch(cfg, settings, "Recovery reconnect failed")
                        }
                    }
                } else if (status == ConnectionStatus.CONNECTED && prev != null && prev != network && !userInitiatedStop.get()) {
                    serviceScope.launch {
                        handleUnexpectedTunnelDrop("Default network changed")
                    }
                }
            }

            override fun onLost(network: Network) {
                if (activeUnderlyingNetwork == network) {
                    activeUnderlyingNetwork = null
                    val status = graph.connectionStateHolder.state.value.status
                    if (status == ConnectionStatus.CONNECTED && !userInitiatedStop.get()) {
                        serviceScope.launch {
                            handleUnexpectedTunnelDrop("Default network lost")
                        }
                    }
                }
            }
        }
        val registered = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess
        } else {
            false
        }
        if (registered) {
            networkCallback = cb
        } else {
            // Android 6.0/6.0.1 has no default-network callback: observe the
            // networks that exist instead (same handlers, same state machine).
            val legacyCb = LegacyNetworkCallback(cb)
            registeredLegacyNetworks = runCatching {
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach { network ->
                    runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().build(), legacyCb) }
                }
                true
            }.getOrDefault(false)
            if (registeredLegacyNetworks) {
                networkCallback = legacyCb
            }
        }
    }

    /**
     * Adapts the pre-24 network callback API to the default-network callbacks
     * used above, so kill-switch recovery and drop detection behave the same on
     * Android 6 as on current releases.
     */
    private class LegacyNetworkCallback(
        private val delegate: ConnectivityManager.NetworkCallback,
    ) : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = delegate.onAvailable(network)
        override fun onLost(network: Network) = delegate.onLost(network)
    }

    private fun unregisterNetworkObserver() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        runCatching { cm.unregisterNetworkCallback(cb) }
        registeredLegacyNetworks = false
    }

    private fun ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val statusChannel = NotificationChannel(
                CHANNEL_STATUS,
                getString(R.string.vpn_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_notification_channel_description)
                setShowBadge(false)
            }
            val errorChannel = NotificationChannel(
                CHANNEL_ERRORS,
                "Rivo VPN alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            nm.createNotificationChannel(statusChannel)
            nm.createNotificationChannel(errorChannel)
        }
    }

    private fun startForegroundWithNotification(text: String, @Suppress("UNUSED_PARAMETER") settings: AppSettings) {
        val notification = buildStatusNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, @Suppress("UNUSED_PARAMETER") settings: AppSettings) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildStatusNotification(text))
    }

    private fun postErrorNotification(error: String) {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ERRORS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Rivo VPN")
            .setContentText(error)
            .setStyle(NotificationCompat.BigTextStyle().bigText(error))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(ERROR_NOTIFICATION_ID, notification)
    }

    private fun buildStatusNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RivoVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Rivo VPN")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Disconnect", disconnectIntent)
            .build()
    }

    private fun stopForegroundCompat() {
        // STOP_FOREGROUND_REMOVE is API 24+; on Android 6/7 remove the
        // notification explicitly and detach the service from the foreground.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        private const val TAG = "VpnService"
        private const val CHANNEL_STATUS = "rivo_vpn_connection"
        private const val CHANNEL_ERRORS = "rivo_vpn_errors"
        private const val NOTIFICATION_ID = 7701
        private const val ERROR_NOTIFICATION_ID = 7702

        const val ACTION_CONNECT = "app.rivo.vpn.action.CONNECT"
        const val ACTION_DISCONNECT = "app.rivo.vpn.action.DISCONNECT"
        const val EXTRA_CONFIG_ID = "extra_config_id"

        fun startConnect(context: Context, configId: String?) {
            val intent = Intent(context, RivoVpnService::class.java).apply {
                action = ACTION_CONNECT
                if (configId != null) putExtra(EXTRA_CONFIG_ID, configId)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                runCatching {
                    val graph = AppGraph.from(context)
                    graph.logRepository.warn(
                        TAG,
                        "System blocked starting VPN service from background (${e.message ?: e::class.java.simpleName})",
                    )
                }
            }
        }

        fun startDisconnect(context: Context) {
            val intent = Intent(context, RivoVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            runCatching { context.startService(intent) }
        }
    }
}
