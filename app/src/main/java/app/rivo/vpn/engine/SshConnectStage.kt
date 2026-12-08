package app.rivo.vpn.engine

/**
 * The explicit stages of an SSH connection attempt — including the transport
 * layers that sit *below* SSH (TCP → [TLS] → proxy → SSH).
 *
 * Engines and dialers report exactly these values, nothing else, so logs and
 * tests assert on a stable key instead of a sentence. [userText] is what the
 * UI and notifications show; [id] is the machine-stable identifier used in
 * logs and assertions.
 */
enum class SshConnectStage(val id: String, val userText: String) {
    /** Before any I/O: the config is checked. */
    VALIDATING("validating", "Validating configuration"),

    /** The proxy record an SSH config references is merged (in memory only). */
    RESOLVE_UPSTREAM_PROXY("resolve-upstream-proxy", "Resolving upstream proxy"),

    /** TCP connect to the proxy endpoint. */
    CONNECTING_TO_PROXY("connecting-to-proxy", "Connecting to proxy"),

    /** TCP connect to the SSH server (no proxy configured). */
    CONNECTING_TO_SERVER("connecting-to-server", "Connecting to SSH server"),

    /** TLS wraps the TCP stream (before the proxy exchange, if any). */
    TLS_HANDSHAKE("tls-handshake", "Starting TLS"),

    /** SOCKS4 / SOCKS4a negotiation with the proxy. */
    NEGOTIATING_SOCKS4("negotiating-socks4", "Negotiating SOCKS4"),

    /** SOCKS5 greeting + RFC 1929 auth with the proxy. */
    NEGOTIATING_SOCKS5("negotiating-socks5", "Negotiating SOCKS5"),

    /** The HTTP CONNECT request is written to the proxy. */
    SENDING_PAYLOAD("sending-payload", "Requesting tunnel from proxy"),

    /** The proxy's answer head is read and checked against Response Status. */
    READING_PROXY_RESPONSE("reading-proxy-response", "Reading proxy response"),

    /** JSch's key exchange. */
    SSH_HANDSHAKE("ssh-handshake", "Establishing SSH connection"),

    /** The server's host key is checked against the TOFU store / pin. */
    VERIFYING_HOST_KEY("verifying-host-key", "Verifying SSH host key"),

    /** Password / public-key / keyboard-interactive auth. */
    AUTHENTICATING("authenticating-ssh", "Authenticating SSH"),

    /** The local SOCKS forwarder is bound and probed. */
    STARTING_FORWARDER("starting-forwarder", "Starting local SOCKS forwarder"),

    /** The tunnel is up. */
    ESTABLISHED("established", "Connected"),
    ;

    companion object {
        fun byId(id: String): SshConnectStage? = values().firstOrNull { it.id == id }
    }
}
