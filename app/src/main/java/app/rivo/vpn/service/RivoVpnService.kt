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
import androidx.core.content.ContextCompat
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.util.ActiveNetworkCompat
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
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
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

    /** Reason for the most recent failed reconnect attempt, surfaced once retries stop. */
    @Volatile
    private var lastReconnectError: String? = null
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
            val safeHost = if (config.locked) "Protected" else config.host
            Redactor.setActiveLockedConfig(config)
            // Nothing about a locked session is recorded, for its whole life -
            // not just while the literal list happens to be armed.
            Redactor.setLockedSession(config.locked)
            graph.connectionStateHolder.setConnecting(
                configId = config.id,
                configName = config.name,
                host = safeHost,
                protocol = config.protocol,
                stage = "Validating configuration",
                locked = config.locked,
            )
            startForegroundWithNotification("Validating configuration", settings)
            graph.logRepository.info(TAG, "Starting VPN service")
            graph.connectionStateHolder.updateStage("Starting VPN service")
            registerNetworkObserver()

            val validationErrors = ProtocolValidator.validate(config)
            if (validationErrors.isNotEmpty()) {
                val rawErr = validationErrors.joinToString("; ")
                val safeErr = if (config.locked) Redactor.redactForLocked(rawErr, config) else rawErr
                graph.logRepository.error(TAG, "Connection failed: $safeErr")
                graph.connectionStateHolder.setFailed(safeErr, config.id, config.name, safeHost, config.protocol, config.locked)
                recordFailureHistory(config, safeErr)
                if (settings.notifyError) {
                    postErrorNotification(safeErr, settings.soundOnError)
                }
                stopForegroundCompat()
                stopSelf()
                return@launch
            }

            val ok = establishAndStartTunnel(config, settings, isReconnect = false)
            if (!ok && !userInitiatedStop.get()) {
                val error = graph.connectionStateHolder.state.value.errorMessage ?: "Connection failed"
                if (settings.notifyError) {
                    postErrorNotification(error, settings.soundOnError)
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
            // SSH configs store only a *reference* to their saved proxy; the
            // credentials live in the Proxy Manager's store. Resolve them here —
            // the in-memory copy is never persisted — and refuse the connection
            // with a specific message if the reference is broken.
            val resolved = when (val r = graph.resolveSshProxyForConnect(config)) {
                is app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Resolved -> r.config
                is app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Unresolvable -> {
                    val lockedInPlay = config.locked
                    val safeErr = if (lockedInPlay) {
                        app.rivo.vpn.core.security.Redactor.redactForLocked(r.message, config)
                    } else {
                        r.message
                    }
                    graph.logRepository.error(TAG, "Failed at ${app.rivo.vpn.engine.SshConnectStage.RESOLVE_UPSTREAM_PROXY.id}: $safeErr")
                    graph.connectionStateHolder.setFailed(safeErr, config.id, config.name, if (config.locked) "Protected" else config.host, config.protocol, config.locked)
                    recordFailureHistory(config, safeErr)
                    if (settings.notifyError) {
                        postErrorNotification(safeErr, settings.soundOnError)
                    }
                    if (!isReconnect) {
                        stopForegroundCompat()
                        stopSelf()
                    }
                    return@withLock false
                }
                app.rivo.vpn.engine.ssh.SshProxyResolver.Result.NoProxy -> config
            }
            Redactor.setActiveLockedConfig(resolved)
            // A locked config's host must never reach the UI or a log, so it is
            // pushed into the redactor's literal list in addition to being
            // replaced here. The placeholder stays neutral rather than saying
            // "Locked configuration", which would advertise the lock itself.
            graph.activeLockedConfig = if (config.locked) config else null
            val safeHost = if (config.locked) "Protected" else config.host

            val engine = graph.createVpnEngine(resolved)
            activeEngine = engine
            // The engine's stage text names the protocol ("Starting VLESS
            // tunnel", "Verifying SSH host key"). Home already scrubs it; the
            // notification used to print it verbatim, so a locked file announced
            // what the lock hides on the lock screen and in the shade. While a
            // locked config is in play the notification carries a neutral word
            // instead, and never the engine's own.
            val stageUpdater: (String) -> Unit = { stage ->
                graph.connectionStateHolder.updateStage(stage)
                updateNotification(
                    if (config.locked) {
                        Redactor.scrubLockedStage(stage)
                    } else {
                        stage
                    },
                    settings,
                )
            }
            val connectResult = engine.connect(
                config = resolved,
                timeoutOverrideMs = settings.connectTimeoutSeconds * 1000,
                protector = { sock -> protect(sock) },
                onStageChanged = stageUpdater,
            )

            when (connectResult) {
                is EngineConnectResult.Success -> {
                    stageUpdater("Initializing traffic forwarding")
                    graph.logRepository.info(TAG, "Initializing traffic forwarding")
                    val tun = establishTun(settings, blockingOnly = false)
                    if (tun == null) {
                        cleanupTunnelResources()
                        val err = "Could not establish Android TUN interface — verify VPN permission"
                        if (!isReconnect) {
                            graph.logRepository.error(TAG, "Connection failed: $err")
                            graph.connectionStateHolder.setFailed(err, config.id, config.name, safeHost, config.protocol, config.locked)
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
                    graph.logRepository.info(TAG, "Connected")
                    graph.connectionStateHolder.setConnected(
                        configId = config.id,
                        configName = config.name,
                        host = safeHost,
                        protocol = config.protocol,
                        startedAt = startedAt,
                        initialPingMs = connectResult.handshakeMs,
                        locked = config.locked,
                    )
                    if (settings.notifyConnection) {
                        updateNotification("Connected · ${config.name}", settings)
                    }

                    // Say it plainly, once, when the protocol genuinely cannot
                    // carry UDP: otherwise calls and games break with no reason
                    // shown and the user blames their network.
                    if (!engine.supportsUdp) {
                        // A locked session writes no log line at all (see
                        // LogRepository), and its protocol is not named here even
                        // so, in case that ever changes.
                        val who = if (config.locked) "This tunnel" else config.protocol.displayName
                        graph.logRepository.warn(
                            TAG,
                            "$who carries TCP only — UDP apps (voice/video calls, games, QUIC) cannot pass",
                        )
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
                        graph.logRepository.error(TAG, "Connection failed: $safeMsg")
                        graph.connectionStateHolder.setFailed(
                            safeMsg, config.id, config.name, safeHost, config.protocol, config.locked,
                        )
                        recordFailureHistory(config, safeMsg)
                    } else {
                        val safeMsg = if (config.locked) {
                            Redactor.redactForLocked(connectResult.message, config)
                        } else {
                            connectResult.message
                        }
                        graph.logRepository.error(TAG, "Reconnect attempt failed: $safeMsg")
                        lastReconnectError = safeMsg
                    }
                    false
                }
            }
        }
    }

    private fun startStatsTicker(config: VpnConfig, relay: TunPacketRelay, settings: AppSettings) {
        // Report dropped UDP once per session so the limitation is visible in the
        // log rather than looking like silent packet loss.
        var reportedUdpDrop = false
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            var prevDown = relay.bytesDown.get()
            var prevUp = relay.bytesUp.get()
            var prevTickMs = System.currentTimeMillis()
            var lastPingMs = graph.connectionStateHolder.state.value.pingMs
            var pingCounter = 0

            val (hostOnly, pingPort) = when (config.protocol) {
                VpnProtocol.RAW_JSON, VpnProtocol.WIREGUARD -> {
                    SingBoxConfigBuilder.readinessDomain(config) to SingBoxConfigBuilder.readinessPort(config)
                }
                VpnProtocol.SSH -> {
                    val (h, p) = Formatters.parseHostAndOptionalPort(config.host, config.port)
                    val explicit = config.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()?.toIntOrNull()
                    h to (explicit?.takeIf { it in 1..65535 } ?: p ?: config.port)
                }
                else -> {
                    val (h, p) = Formatters.parseHostAndOptionalPort(config.host, config.port)
                    h to (p ?: config.port)
                }
            }

            while (isActive && !userInitiatedStop.get() &&
                graph.connectionStateHolder.state.value.status == ConnectionStatus.CONNECTED
            ) {
                delay(1000L)

                if (!reportedUdpDrop && relay.unsupportedUdpPackets.get() > 0) {
                    reportedUdpDrop = true
                    val carries = if (config.locked) "tunnel" else config.protocol.displayName
                    graph.logRepository.warn(
                        TAG,
                        "Dropped UDP traffic (${relay.unsupportedUdpPackets.get()} datagrams): " +
                            "$carries forwards TCP only",
                    )
                }
                if (activeEngine?.isConnected() != true) {
                    // Only report a drop while the session claims to be up. During
                    // a reconnect/CONNECTING phase this ticker can still be alive
                    // and would otherwise schedule a second reconnect, stacking
                    // retry loops on top of each other.
                    val statusNow = graph.connectionStateHolder.state.value.status
                    if (!userInitiatedStop.get() &&
                        (statusNow == ConnectionStatus.CONNECTED || statusNow == ConnectionStatus.RECONNECTING)
                    ) {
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
            val safeHost = if (config.locked) "Protected" else config.host
            val safeReason = if (config.locked) Redactor.redactForLocked(reason, config) else reason
            statsJob?.cancel()

            val recovered = if (settings.autoReconnect) {
                graph.connectionStateHolder.setReconnecting(
                    config.id,
                    config.name,
                    safeHost,
                    config.protocol,
                    locked = config.locked,
                )
                if (settings.notifyConnection) {
                    updateNotification("Reconnecting…", settings)
                }
                var ok = false
                for (attempt in 1..3) {
                    if (userInitiatedStop.get()) return
                    graph.logRepository.warn(TAG, "Network change detected — reconnecting (attempt $attempt/3)")
                    delay(1200L * attempt)
                    if (establishAndStartTunnel(config, settings, isReconnect = true)) {
                        ok = true
                        break
                    }
                }
                ok
            } else {
                false
            }

            if (recovered) return

            // Retries are exhausted (or auto-reconnect is off): show why instead of
            // leaving the screen on "Reconnecting…" with no reason forever.
            val lastError = lastReconnectError
            val gaveUpReason = if (settings.autoReconnect) {
                if (lastError != null) {
                    "Auto-reconnect gave up after 3 attempts — last error: $lastError"
                } else {
                    "Auto-reconnect gave up after 3 attempts"
                }
            } else {
                safeReason
            }
            if (settings.autoReconnect) graph.logRepository.error(TAG, gaveUpReason)

            if (settings.killSwitchEnabled) {
                activateKillSwitch(config, settings, gaveUpReason)
            } else {
                cleanupTunnelResources()
                val err = if (settings.autoReconnect) {
                    "Tunnel dropped: $safeReason ($gaveUpReason)"
                } else {
                    "Tunnel dropped: $safeReason"
                }
                graph.connectionStateHolder.setFailed(err, config.id, config.name, safeHost, config.protocol, config.locked)
                recordFailureHistory(config, err)
                if (settings.notifyError) {
                    postErrorNotification(err, settings.soundOnError)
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
        val safeHost = if (config.locked) "Protected" else config.host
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
        // setBlocked rebuilds the state and has no `locked` parameter, so say it
        // again: a blocked locked file must not look ordinary on Home.
        graph.connectionStateHolder.markActiveLocked(config.locked)
        startForegroundWithNotification("Kill switch — traffic blocked ($routingLabel)", settings)
        if (settings.notifyError) {
            postErrorNotification("Kill switch engaged: traffic is blocked", settings.soundOnError)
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
                    // Locked sessions store no protocol at all (see the
                    // repository); the label here is for everyone else.
                    protocolLabel = cfg.safeProtocolLabel,
                    host = if (cfg.locked) "[locked]" else cfg.host,
                    startedAt = startedAt,
                    durationSeconds = durationSec,
                    bytesUp = prevState.bytesUp,
                    bytesDown = prevState.bytesDown,
                    result = result,
                    // The flag decides whether the label is stored at all, so it
                    // must not be the one thing taken on trust. A row written with
                    // locked=false still prints the protocol, and v1.1.21 wrote
                    // exactly that for a file its sender had locked.
                    locked = cfg.locked || cfg.badgeLabel == VpnConfig.LOCKED_BADGE,
                )
            }
            graph.logRepository.info(TAG, "Disconnected")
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
            protocolLabel = config.safeProtocolLabel,
            host = if (config.locked) "[locked]" else config.host,
            startedAt = if (sessionStartedAtMs > 0L) sessionStartedAtMs else now,
            durationSeconds = 0L,
            bytesUp = 0L,
            bytesDown = 0L,
            result = HistoryResult.FAILED,
            locked = config.locked || config.badgeLabel == VpnConfig.LOCKED_BADGE,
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

            // Capture IPv6 traffic in the TUN too so dual-stack LTE/5G or Wi-Fi
            // networks never leak IPv6 traffic around the VPN tunnel.
            runCatching {
                builder.addAddress("fd77::2", 128)
                builder.addRoute("::", 0)
            }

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
        graph.activeLockedConfig = null
        // The session is over, so recording may resume for whatever comes next.
        // (The Home screen re-arms the redactor if a locked config is still
        // selected, so clearing here only affects the disconnected state.)
        Redactor.setLockedSession(false)
        Redactor.clearActiveLockedSecrets()
    }

    /**
     * True when [network] is our own TUN (or any VPN). Establishing the tunnel
     * makes the phone's default network become Rivo's VPN network, so without
     * this filter the service reads its own interface as "the network changed",
     * tears the fresh tunnel down and reconnects — an endless
     * CONNECTED -> relink -> CONNECTED loop that never stays up.
     */
    private fun isVpnNetwork(cm: ConnectivityManager, network: Network): Boolean {
        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: return false
        return UnderlyingNetworkPolicy.isTunnelNetwork(
            hasVpnTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            hasNotVpnCapability = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
        )
    }

    /** The real internet connection underneath us, ignoring our own VPN. */
    private fun currentUnderlyingNetwork(cm: ConnectivityManager): Network? {
        val active = runCatching { ActiveNetworkCompat.get(cm) }.getOrNull()
        if (active != null && !isVpnNetwork(cm, active)) return active
        return runCatching {
            cm.allNetworks.firstOrNull { !isVpnNetwork(cm, it) }
        }.getOrNull()
    }

    private fun registerNetworkObserver() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        activeUnderlyingNetwork = currentUnderlyingNetwork(cm)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Our own VPN coming up is not a network change we should react
                // to; reacting to it caused the permanent RELINKING loop.
                if (isVpnNetwork(cm, network)) return
                val prev = activeUnderlyingNetwork
                activeUnderlyingNetwork = network
                val status = graph.connectionStateHolder.state.value.status
                if (status == ConnectionStatus.BLOCKED && !userInitiatedStop.get()) {
                    val cfg = currentConfig ?: return
                    val safeHost = if (cfg.locked) "Protected" else cfg.host
                    serviceScope.launch {
                        val settings = graph.settingsDataStore.getSnapshot()
                        graph.logRepository.info(TAG, "Network restored while kill switch active — attempting recovery")
                        graph.connectionStateHolder.setReconnecting(
                            cfg.id,
                            cfg.name,
                            safeHost,
                            cfg.protocol,
                            locked = cfg.locked,
                        )
                        if (!establishAndStartTunnel(cfg, settings, isReconnect = true)) {
                            activateKillSwitch(cfg, settings, "Recovery reconnect failed")
                        }
                    }
                } else if (status == ConnectionStatus.CONNECTED && !userInitiatedStop.get() &&
                    UnderlyingNetworkPolicy.isRealUnderlyingNetworkChange(prev, network, nextIsTunnel = false)
                ) {
                    serviceScope.launch {
                        handleUnexpectedTunnelDrop("Default network changed")
                    }
                }
            }

            override fun onLost(network: Network) {
                if (isVpnNetwork(cm, network)) return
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
            // Android 6.0/6.0.1 has no default-network callback: register a
            // single internet network request callback cleanly.
            val legacyCb = LegacyNetworkCallback(cb)
            registeredLegacyNetworks = runCatching {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, legacyCb)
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
            val nm = ContextCompat.getSystemService(this, NotificationManager::class.java)
                ?: return
            val statusChannel = NotificationChannel(
                CHANNEL_STATUS,
                getString(R.string.vpn_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_notification_channel_description)
                setShowBadge(false)
                // The status channel is updated on every traffic tick and on
                // every stage change. Any sound here would be a metronome.
                setSound(null, null)
                enableVibration(false)
            }
            val errorChannel = NotificationChannel(
                CHANNEL_ERRORS,
                "Rivo VPN alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "A connection failed or was blocked"
                setShowBadge(false)
                // An alert that appears silently is an alert that is found
                // hours later, so this one keeps its sound and adds a short
                // vibration. The user can silence it per channel in Android.
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 120)
            }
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
        val nm = ContextCompat.getSystemService(this, NotificationManager::class.java)
            ?: return
        nm.notify(NOTIFICATION_ID, buildStatusNotification(text))
    }

    /**
     * The text an error notification may carry.
     *
     * `redactForLocked` removes the host, port and credentials but deliberately
     * keeps the protocol name, so an engine error such as "sing-box core exited
     * (VLESS outbound rejected)" still read "VLESS" in the shade. Everything that
     * reaches the notification - the engine's words and our own wrapper text
     * alike - is scrubbed of protocol and engine names while a locked file is in
     * play. The reason stays: the user must still learn *why* it failed.
     */
    private fun notificationSafe(text: String, config: VpnConfig?): String {
        if (config?.locked != true && !Redactor.isLockedSession()) return text
        return Redactor.scrubLockedStage(text)
    }

    private fun postErrorNotification(error: String, withSound: Boolean) {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Scrubbed here rather than at the four call sites: a caller cannot be
        // asked to remember, and the expandable body is a second copy of the
        // same text that an individual fix tends to miss.
        val safeText = notificationSafe(error, currentConfig)
        val notification = NotificationCompat.Builder(this, CHANNEL_ERRORS)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Rivo VPN")
            .setContentText(safeText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(safeText))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            // The "Sound on failure" switch decides how this alert announces
            // itself. setSilent is a per-notification override, which is why the
            // channel above can keep its sound for users who want it.
            .setSilent(!withSound)
            .build()
        ContextCompat.getSystemService(this, NotificationManager::class.java)
            ?.notify(ERROR_NOTIFICATION_ID, notification)
    }

    private fun buildStatusNotification(text: String): Notification {
        // "Connected · <file name>" is fine; an engine stage or an error is not.
        // Nothing about a locked file belongs on a lock screen.
        val safeText = notificationSafe(text, currentConfig)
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
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Rivo VPN")
            .setContentText(safeText)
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
