package app.rivo.vpn.engine

import app.rivo.vpn.core.model.VpnConfig
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

data class TunnelStream(
    val input: InputStream,
    val output: OutputStream,
    val closeable: Closeable,
) : Closeable {
    override fun close() {
        runCatching { input.close() }
        runCatching { output.close() }
        runCatching { closeable.close() }
    }
}

sealed class EngineConnectResult {
    data class Success(val handshakeMs: Long) : EngineConnectResult()
    data class Failure(val message: String) : EngineConnectResult()
}

interface VpnEngine {
    suspend fun connect(
        config: VpnConfig,
        timeoutOverrideMs: Int? = null,
        protector: ((Socket) -> Boolean)? = null,
    ): EngineConnectResult

    suspend fun connect(
        config: VpnConfig,
        timeoutOverrideMs: Int? = null,
        protector: ((Socket) -> Boolean)? = null,
        onStageChanged: ((String) -> Unit)? = null,
    ): EngineConnectResult = connect(config, timeoutOverrideMs, protector)

    fun openStream(host: String, port: Int): TunnelStream

    fun disconnect()

    fun isConnected(): Boolean
}
