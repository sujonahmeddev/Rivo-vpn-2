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
            activeProtocol = protocol,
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
                activeProtocol = protocol,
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
            activeProtocol = protocol,
            activeLocked = locked,
            sessionStartedAt = startedAt,
            pingMs = initialPingMs,
        )
    }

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
            activeProtocol = protocol ?: if (configId != null) VpnProtocol.DNSTT else null,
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
                activeProtocol = prev.activeProtocol ?: VpnProtocol.DNSTT,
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
        _state.update { if (it.activeLocked == locked) it else it.copy(activeLocked = locked) }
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
