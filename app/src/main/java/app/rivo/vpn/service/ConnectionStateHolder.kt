package app.rivo.vpn.service

import app.rivo.vpn.core.model.ConnectionState
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.VpnProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class ConnectionStateHolder {
    private val _state = MutableStateFlow(ConnectionState())
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _throughputSamples = MutableStateFlow<List<Long>>(emptyList())
    val throughputSamples: StateFlow<List<Long>> = _throughputSamples.asStateFlow()

    fun setConnecting(
        configId: String,
        configName: String,
        host: String,
        protocol: VpnProtocol,
        stage: String = "Validating configuration",
        // A locked file must be marked from the first frame of the handshake,
        // otherwise Home would print the engine's stage words — which name the
        // protocol the lock exists to hide.
        locked: Boolean = false,
    ) {
        _throughputSamples.value = emptyList()
        _state.value = ConnectionState(
            status = ConnectionStatus.CONNECTING,
            errorMessage = null,
            connectionStage = stage,
            activeConfigId = configId,
            activeConfigName = configName,
            activeHost = host,
            activeProtocol = protocolFor(protocol, locked),
            activeLocked = locked,
        )
    }

    fun setReconnecting(
        configId: String,
        configName: String,
        host: String,
        protocol: VpnProtocol,
        stage: String = "Reconnecting…",
        locked: Boolean = false,
    ) {
        _state.update {
            it.copy(
                status = ConnectionStatus.RECONNECTING,
                errorMessage = null,
                connectionStage = stage,
                activeConfigId = configId,
                activeConfigName = configName,
                activeHost = host,
                activeProtocol = protocolFor(protocol, locked),
                activeLocked = locked,
            )
        }
    }

    fun updateStage(stage: String) {
        _state.update { current ->
            if (current.status == ConnectionStatus.CONNECTING ||
                current.status == ConnectionStatus.RECONNECTING
            ) {
                current.copy(connectionStage = stage)
            } else {
                current
            }
        }
    }

    fun setConnected(
        configId: String,
        configName: String,
        host: String,
        protocol: VpnProtocol,
        startedAt: Long,
        initialPingMs: Long,
        locked: Boolean = false,
    ) {
        _throughputSamples.value = emptyList()
        _state.value = ConnectionState(
            status = ConnectionStatus.CONNECTED,
            errorMessage = null,
            activeConfigId = configId,
            activeConfigName = configName,
            activeHost = host,
            activeProtocol = protocolFor(protocol, locked),
            activeLocked = locked,
            sessionStartedAt = startedAt,
            pingMs = initialPingMs,
        )
    }

    /**
     * The protocol to publish, given whether the file may be named.
     *
     * A locked session's protocol used to travel into [ConnectionState] and was
     * only hidden by whichever screen remembered to check `activeLocked`. The
     * badge on Home is the obvious one, but `activeProtocol` is a public field
     * of a data class: anything reading it later - a new card, a log line, a
     * future screen - would print it by default. Withholding it here means the
     * value simply is not there to leak.
     */
    private fun protocolFor(protocol: VpnProtocol?, locked: Boolean): VpnProtocol? =
        if (locked) null else protocol

    fun setDisconnecting() {
        _state.update { it.copy(status = ConnectionStatus.DISCONNECTING) }
    }

    fun setDisconnected() {
        _throughputSamples.value = emptyList()
        _state.value = ConnectionState(status = ConnectionStatus.DISCONNECTED)
    }

    fun setFailed(
        message: String,
        configId: String? = null,
        configName: String? = null,
        host: String? = null,
        protocol: VpnProtocol? = null,
        locked: Boolean = false,
    ) {
        _throughputSamples.value = emptyList()
        _state.value = ConnectionState(
            status = ConnectionStatus.FAILED,
            errorMessage = message,
            activeConfigId = configId,
            activeConfigName = configName,
            activeHost = host,
            activeProtocol = protocolFor(
                protocol ?: if (configId != null) VpnProtocol.DNSTT else null,
                locked,
            ),
            activeLocked = locked,
        )
    }

    fun setBlocked(message: String? = null, configId: String? = null, configName: String? = null, host: String? = null) {
        _throughputSamples.value = emptyList()
        _state.update { prev ->
            ConnectionState(
                status = ConnectionStatus.BLOCKED,
                errorMessage = message,
                activeConfigId = configId ?: prev.activeConfigId,
                activeConfigName = configName ?: prev.activeConfigName,
                activeHost = host ?: prev.activeHost,
                // BLOCKED kept its predecessor's protocol and, failing that,
                // assumed DNSTT - which named a protocol for a locked file that
                // had never published one. `activeLocked` is carried through so
                // a blocked locked session stays silent.
                activeProtocol = protocolFor(
                    prev.activeProtocol ?: VpnProtocol.DNSTT,
                    prev.activeLocked,
                ),
                activeLocked = prev.activeLocked,
            )
        }
    }

    /**
     * Marks the configuration in play as locked *without* touching the status.
     *
     * Every setter used to carry its own `locked =` default of false, so any one
     * of them that forgot the flag (a failure path did) silently re-enabled the
     * protocol row on Home for a locked file. This is the repair that cannot be
     * forgotten, and it is idempotent.
     */
    fun markActiveLocked(locked: Boolean) {
        _state.update { current ->
            if (current.activeLocked == locked) {
                current
            } else {
                // Marking a session locked must also withdraw the protocol it is
                // already carrying. Otherwise a session that started before the
                // flag was set still has `activeProtocol` populated, and every
                // `activeProtocol.displayName` call site keeps printing it.
                current.copy(
                    activeLocked = locked,
                    activeProtocol = protocolFor(current.activeProtocol, locked),
                )
            }
        }
    }

    fun clearErrorToDisconnected() {
        _state.update {
            if (it.status == ConnectionStatus.FAILED) {
                ConnectionState(status = ConnectionStatus.DISCONNECTED)
            } else {
                it.copy(errorMessage = null)
            }
        }
    }

    fun updateStats(
        bytesDown: Long,
        bytesUp: Long,
        packetsDown: Long,
        packetsUp: Long,
        speedDownBps: Long,
        speedUpBps: Long,
        pingMs: Long,
    ) {
        _state.update {
            it.copy(
                bytesDown = bytesDown,
                bytesUp = bytesUp,
                packetsDown = packetsDown,
                packetsUp = packetsUp,
                speedDownBps = speedDownBps,
                speedUpBps = speedUpBps,
                pingMs = pingMs,
            )
        }
        if (_state.value.status == ConnectionStatus.CONNECTED) {
            val combined = (speedDownBps + speedUpBps).coerceAtLeast(0L)
            _throughputSamples.update { current ->
                (current + combined).takeLast(60)
            }
        }
    }

    fun updatePublicIp(publicIp: String) {
        _state.update { it.copy(publicIp = publicIp) }
    }
}
