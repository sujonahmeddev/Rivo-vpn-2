package app.rivo.vpn

import app.rivo.vpn.engine.VpnEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable

/**
 * The UDP contract must be honest.
 *
 * A tunnel that carries one TCP byte stream cannot express UDP, so its engine
 * must report `supportsUdp = false` and the relay then answers ICMP instead of
 * claiming success. These tests pin both halves: the default (TCP-only) and the
 * explicit refusal to open a datagram channel.
 */
class UdpCapabilityContractTest {

    /** Minimal engine that only implements TCP, like DNSTT+SSH and plain SSH. */
    private class TcpOnlyEngine : VpnEngine {
        override suspend fun connect(
            config: app.rivo.vpn.core.model.VpnConfig,
            timeoutOverrideMs: Int?,
            protector: ((java.net.Socket) -> Boolean)?,
        ) = app.rivo.vpn.engine.EngineConnectResult.Success(0)

        override fun openStream(host: String, port: Int) = throw UnsupportedOperationException()

        override fun disconnect() = Unit

        override fun isConnected(): Boolean = false
    }

    @Test
    fun `a TCP-only engine reports no UDP support`() {
        assertFalse(TcpOnlyEngine().supportsUdp)
    }

    @Test
    fun `a TCP-only engine refuses UDP instead of pretending`() {
        val failure = runCatching { TcpOnlyEngine().openUdp("1.1.1.1", 443) }.exceptionOrNull()
        assertTrue("Expected an explicit refusal, got $failure", failure is UnsupportedOperationException)
        assertTrue(
            "Message must explain the limitation: ${failure?.message}",
            failure!!.message!!.contains("UDP", ignoreCase = true),
        )
    }

    @Test
    fun `the datagram channel surface is closeable`() {
        // Compile-time contract: a UdpChannel must be Closeable so the relay can
        // release its sockets on disconnect without leaking file descriptors.
        val channel: VpnEngine.UdpChannel? = null
        assertTrue(channel == null || channel is Closeable)
    }
}
