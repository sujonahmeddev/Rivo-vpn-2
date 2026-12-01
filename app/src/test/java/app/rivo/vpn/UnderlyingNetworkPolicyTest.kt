package app.rivo.vpn

import app.rivo.vpn.service.UnderlyingNetworkPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the permanent "RELINKING" loop.
 *
 * Establishing the tunnel makes the phone's default network become Rivo's own
 * VPN network. The old observer treated that as a network change, tore the fresh
 * tunnel down and reconnected, endlessly. These tests pin the rule that decides
 * which changes are real.
 */
class UnderlyingNetworkPolicyTest {

    @Test
    fun `vpn transport is treated as a tunnel, not as the underlying network`() {
        assertTrue(
            UnderlyingNetworkPolicy.isTunnelNetwork(
                hasVpnTransport = true,
                hasNotVpnCapability = true,
            )
        )
    }

    @Test
    fun `network without NOT_VPN capability is treated as a tunnel`() {
        // Some VPN implementations report no TRANSPORT_VPN but drop NOT_VPN.
        assertTrue(
            UnderlyingNetworkPolicy.isTunnelNetwork(
                hasVpnTransport = false,
                hasNotVpnCapability = false,
            )
        )
    }

    @Test
    fun `a plain wifi or mobile network is not a tunnel`() {
        assertFalse(
            UnderlyingNetworkPolicy.isTunnelNetwork(
                hasVpnTransport = false,
                hasNotVpnCapability = true,
            )
        )
    }

    @Test
    fun `our own vpn appearing never counts as the underlying network changing`() {
        // The exact regression: previous = wifi, next = our own tun.
        assertFalse(
            UnderlyingNetworkPolicy.isRealUnderlyingNetworkChange(
                previous = "wifi",
                next = "tun0",
                nextIsTunnel = true,
            )
        )
    }

    @Test
    fun `handover between wifi and mobile does count as a change`() {
        assertTrue(
            UnderlyingNetworkPolicy.isRealUnderlyingNetworkChange(
                previous = "wifi",
                next = "cell",
                nextIsTunnel = false,
            )
        )
    }

    @Test
    fun `first observation is not a change worth tearing the tunnel down for`() {
        assertFalse(
            UnderlyingNetworkPolicy.isRealUnderlyingNetworkChange(
                previous = null,
                next = "wifi",
                nextIsTunnel = false,
            )
        )
    }

    @Test
    fun `the same network re-appearing is not a change`() {
        assertFalse(
            UnderlyingNetworkPolicy.isRealUnderlyingNetworkChange(
                previous = "wifi",
                next = "wifi",
                nextIsTunnel = false,
            )
        )
    }
}
