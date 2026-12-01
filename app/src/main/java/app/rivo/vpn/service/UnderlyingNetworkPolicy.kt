package app.rivo.vpn.service

/**
 * Decides whether a connectivity change is something the service should react
 * to.
 *
 * This exists because of a real bug: establishing the tunnel makes the phone's
 * default network become Rivo's own VPN network. The old observer saw that as
 * "the network changed", tore down the tunnel it had just built, reconnected,
 * and repeated forever — the UI sat on "Reconnecting… / RELINKING" and never
 * reached CONNECTED.
 *
 * The rule is deliberately tiny and pure so it can be unit-tested on the JVM
 * (no ConnectivityManager, no device): a VPN transport, or the absence of
 * NET_CAPABILITY_NOT_VPN, means "this is a tunnel, ignore it".
 */
object UnderlyingNetworkPolicy {

    /**
     * @param hasVpnTransport `NetworkCapabilities.hasTransport(TRANSPORT_VPN)`
     * @param hasNotVpnCapability `NetworkCapabilities.hasCapability(NET_CAPABILITY_NOT_VPN)`
     */
    fun isTunnelNetwork(hasVpnTransport: Boolean, hasNotVpnCapability: Boolean): Boolean =
        hasVpnTransport || !hasNotVpnCapability

    /**
     * Whether [onAvailable] should be treated as the user's real network
     * changing underneath the tunnel.
     *
     * @param previous the underlying network recorded before this event
     * @param next the network that just became available
     * @param nextIsTunnel result of [isTunnelNetwork] for `next`
     */
    fun isRealUnderlyingNetworkChange(previous: Any?, next: Any, nextIsTunnel: Boolean): Boolean {
        if (nextIsTunnel) return false
        if (previous == null) return false
        return previous != next
    }
}
