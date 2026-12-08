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

    /**
     * [stage] is the connection stage at which the attempt failed, when the
     * engine knows it. Engines that do not report stages leave it null; the
     * UI keeps working with [message] alone.
     */
    data class Failure(val message: String, val stage: SshConnectStage? = null) : EngineConnectResult()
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

    /**
     * True when this engine forwards arbitrary UDP payloads through the tunnel.
     *
     * Engine-gated on purpose. The DNSTT + SSH and plain SSH engines carry a
     * single TCP byte stream and cannot express UDP, so they leave this false and
     * the relay keeps answering non-DNS UDP with ICMP port-unreachable. Claiming
     * otherwise would be a fake capability.
     */
    val supportsUdp: Boolean get() = false

    /**
     * One UDP datagram tunnel. [send] writes a single datagram to the fixed
     * destination; [receive] blocks for one reply (null on timeout/closed).
     * Only call when [supportsUdp] is true.
     */
    interface UdpChannel : Closeable {
        fun send(payload: ByteArray, offset: Int, length: Int)
        fun receive(buffer: ByteArray, timeoutMs: Int): Int?
    }

    /**
     * Opens a datagram channel to [host]:[port]. Default implementation refuses
     * explicitly rather than pretending to support UDP.
     */
    fun openUdp(host: String, port: Int): UdpChannel =
        throw UnsupportedOperationException(
            "This protocol cannot carry UDP traffic (TCP-only tunnel)"
        )

    fun disconnect()

    fun isConnected(): Boolean
}
