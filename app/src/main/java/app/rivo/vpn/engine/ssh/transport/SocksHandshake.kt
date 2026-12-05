package app.rivo.vpn.engine.ssh.transport

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress

/**
 * SOCKS4 and SOCKS5 client handshakes (RFC 1928 / RFC 1929, and the SOCKS4a
 * extension for hostnames).
 *
 * These run on the socket that will carry SSH afterwards, so every read is
 * bounded by a deadline and every failure is reported as a specific reason —
 * "SOCKS proxy refused the connection" and "wrong SOCKS password" are very
 * different problems for the user, and collapsing them into "connection
 * failed" is what the prompt forbids.
 */
object SocksHandshake {

    class SocksException(message: String) : IOException(message)

    /** SOCKS4 `CD` result codes (the second status byte of the reply). */
    private fun socks4Reason(code: Int): String = when (code) {
        90 -> "SOCKS4 request granted"
        91 -> "SOCKS4 proxy rejected the request (91): it could not reach the SSH server"
        92 -> "SOCKS4 proxy rejected the request (92): ident check failed"
        93 -> "SOCKS4 proxy rejected the request (93): invalid ident"
        else -> "SOCKS4 proxy returned unknown status $code"
    }

    /** SOCKS5 `REP` result codes. */
    private fun socks5Reason(code: Int): String = when (code) {
        0 -> "SOCKS5 request granted"
        1 -> "SOCKS5 proxy reported a general server failure"
        2 -> "SOCKS5 proxy rejected the connection (2): rule set blocks it"
        3 -> "SOCKS5 proxy could not reach the SSH server (network unreachable)"
        4 -> "SOCKS5 proxy could not reach the SSH server (host unreachable)"
        5 -> "SOCKS5 proxy refused the connection to the SSH server"
        6 -> "SOCKS5 proxy reported TTL expired"
        7 -> "SOCKS5 proxy does not support the CONNECT command"
        8 -> "SOCKS5 proxy does not support the requested address type"
        else -> "SOCKS5 proxy returned unknown status $code"
    }

    /**
     * SOCKS4 CONNECT.
     *
     * SOCKS4 is IPv4-only. A hostname is sent using the SOCKS4a convention
     * (0.0.0.1 as the address, then the name after the user id), which every
     * SOCKS4 server in practice understands and which avoids resolving the name
     * locally — important, because resolving it here would leak a DNS query
     * outside the tunnel.
     */
    fun connectSocks4(
        input: InputStream,
        output: OutputStream,
        targetHost: String,
        targetPort: Int,
        userId: String = "",
    ) {
        if (targetPort !in 1..65535) throw SocksException("SOCKS4 target port must be 1-65535")

        val literal = parseIpv4OrNull(targetHost)
        val request = java.io.ByteArrayOutputStream()
        request.write(0x04) // version
        request.write(0x01) // CONNECT
        request.write((targetPort shr 8) and 0xFF)
        request.write(targetPort and 0xFF)
        if (literal != null) {
            request.write(literal)
        } else {
            request.write(byteArrayOf(0, 0, 0, 1)) // SOCKS4a: "resolve this name"
        }
        request.write(userId.toByteArray(Charsets.ISO_8859_1))
        request.write(0x00)
        if (literal == null) {
            request.write(targetHost.toByteArray(Charsets.ISO_8859_1))
            request.write(0x00)
        }
        output.write(request.toByteArray())
        output.flush()

        val reply = ByteArray(8)
        readFully(input, reply, "SOCKS4 proxy did not answer")
        if (reply[0].toInt() and 0xFF != 0x00) {
            throw SocksException("Not a SOCKS4 reply (version ${reply[0]})")
        }
        val status = reply[1].toInt() and 0xFF
        if (status != 90) throw SocksException(socks4Reason(status))
    }

    /**
     * SOCKS5 CONNECT with optional username/password authentication.
     *
     * Offers `0x00` (none) and/or `0x02` (username/password) depending on what
     * the user configured, then requires the server to pick one of them — a
     * server that answers `0xFF` has rejected every method we offered.
     */
    fun connectSocks5(
        input: InputStream,
        output: OutputStream,
        targetHost: String,
        targetPort: Int,
        username: String,
        password: String,
    ) {
        if (targetPort !in 1..65535) throw SocksException("SOCKS5 target port must be 1-65535")

        val useAuth = username.isNotEmpty() || password.isNotEmpty()
        val methods = if (useAuth) byteArrayOf(0x00, 0x02) else byteArrayOf(0x00)
        output.write(byteArrayOf(0x05, methods.size.toByte()) + methods)
        output.flush()

        val greeting = ByteArray(2)
        readFully(input, greeting, "SOCKS5 proxy did not answer the greeting")
        if (greeting[0].toInt() and 0xFF != 0x05) {
            throw SocksException("Not a SOCKS5 reply (version ${greeting[0]})")
        }
        when (greeting[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> authenticate(input, output, username, password)
            0xFF -> throw SocksException(
                "SOCKS5 proxy rejected every offered authentication method" +
                    if (useAuth) "" else " (it requires a username and password)"
            )
            else -> throw SocksException(
                "SOCKS5 proxy chose an unsupported method (${greeting[1].toInt() and 0xFF})"
            )
        }

        // CONNECT request. Address type: IPv4 literal, IPv6 literal, or name.
        val request = java.io.ByteArrayOutputStream()
        request.write(0x05)
        request.write(0x01) // CONNECT
        request.write(0x00) // reserved
        val v4 = parseIpv4OrNull(targetHost)
        val v6 = if (v4 == null) parseIpv6OrNull(targetHost) else null
        when {
            v4 != null -> {
                request.write(0x01)
                request.write(v4)
            }
            v6 != null -> {
                request.write(0x04)
                request.write(v6)
            }
            else -> {
                val name = targetHost.toByteArray(Charsets.UTF_8)
                if (name.size > 255) throw SocksException("Hostname is too long for SOCKS5")
                request.write(0x03)
                request.write(name.size)
                request.write(name)
            }
        }
        request.write((targetPort shr 8) and 0xFF)
        request.write(targetPort and 0xFF)
        output.write(request.toByteArray())
        output.flush()

        val head = ByteArray(4)
        readFully(input, head, "SOCKS5 proxy did not answer the CONNECT request")
        if (head[0].toInt() and 0xFF != 0x05) {
            throw SocksException("Not a SOCKS5 reply (version ${head[0]})")
        }
        val rep = head[1].toInt() and 0xFF
        if (rep != 0) throw SocksException(socks5Reason(rep))

        // Consume the bound address so the stream is positioned at the first
        // byte of the SSH handshake.
        val discard = when (head[3].toInt() and 0xFF) {
            0x01 -> 4 + 2
            0x04 -> 16 + 2
            0x03 -> {
                val length = ByteArray(1)
                readFully(input, length, "SOCKS5 reply ended early")
                (length[0].toInt() and 0xFF) + 2
            }
            else -> throw SocksException("SOCKS5 reply used an unknown address type")
        }
        readFully(input, ByteArray(discard), "SOCKS5 reply ended early")
    }

    /** RFC 1929 username/password sub-negotiation. */
    private fun authenticate(
        input: InputStream,
        output: OutputStream,
        username: String,
        password: String,
    ) {
        val user = username.toByteArray(Charsets.UTF_8)
        val pass = password.toByteArray(Charsets.UTF_8)
        if (user.size > 255) throw SocksException("SOCKS5 username is longer than 255 bytes")
        if (pass.size > 255) throw SocksException("SOCKS5 password is longer than 255 bytes")
        if (user.isEmpty()) throw SocksException("SOCKS5 proxy requires a username")

        val packet = java.io.ByteArrayOutputStream()
        packet.write(0x01) // sub-negotiation version
        packet.write(user.size)
        packet.write(user)
        packet.write(pass.size)
        packet.write(pass)
        output.write(packet.toByteArray())
        output.flush()

        val reply = ByteArray(2)
        readFully(input, reply, "SOCKS5 proxy did not answer the login")
        if (reply[1].toInt() and 0xFF != 0x00) {
            throw SocksException("SOCKS5 proxy rejected the username or password")
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray, message: String) {
        val stream = if (input is DataInputStream) input else DataInputStream(input)
        try {
            stream.readFully(buffer)
        } catch (e: java.io.EOFException) {
            throw SocksException(message)
        }
    }

    private fun parseIpv4OrNull(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val value = parts[i].toIntOrNull() ?: return null
            if (value !in 0..255) return null
            bytes[i] = value.toByte()
        }
        return bytes
    }

    private fun parseIpv6OrNull(host: String): ByteArray? {
        val trimmed = host.removePrefix("[").removeSuffix("]")
        if (!trimmed.contains(':')) return null
        return runCatching { InetAddress.getByName(trimmed) }
            .getOrNull()
            ?.takeIf { it is java.net.Inet6Address }
            ?.address
    }

    /** Exposed for tests: is this a literal IPv4 address? */
    internal fun isIpv4Literal(host: String): Boolean = parseIpv4OrNull(host) != null

    /** Exposed for tests. */
    internal fun ipv4Bytes(host: String): ByteArray? = parseIpv4OrNull(host)

    /** Exposed for tests. */
    internal fun ipv6Bytes(host: String): ByteArray? = parseIpv6OrNull(host)
}
