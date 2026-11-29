package app.rivo.vpn.engine.dnstt

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.engine.TunnelStream
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Locale
import java.util.Properties

class SshTunnelEngine {
    @Volatile
    private var session: Session? = null

    fun connect(
        localHost: String,
        localPort: Int,
        config: VpnConfig,
        timeoutMs: Int,
        protector: ((Socket) -> Boolean)?,
    ) {
        disconnect()
        val jsch = JSch()

        val privateKeyPem = config.privateKey.trim()
        val password = config.password
        if (privateKeyPem.isNotEmpty()) {
            val passphrase = password.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
            jsch.addIdentity(
                "rivo-identity",
                privateKeyPem.toByteArray(Charsets.UTF_8),
                null,
                passphrase,
            )
        }

        val pinned = config.hostKeyFingerprint.trim()
        if (pinned.isNotEmpty()) {
            jsch.hostKeyRepository = PinningHostKeyRepository(pinned)
        }

        val sshSession = jsch.getSession(config.username.trim(), localHost, localPort)
        if (privateKeyPem.isEmpty() && password.isNotEmpty()) {
            sshSession.setPassword(password)
        }

        val props = Properties().apply {
            put("StrictHostKeyChecking", if (pinned.isNotEmpty()) "yes" else "no")
            put(
                "PreferredAuthentications",
                if (privateKeyPem.isNotEmpty()) "publickey,password,keyboard-interactive"
                else "password,keyboard-interactive"
            )
        }
        sshSession.setConfig(props)

        val keepAliveSec = (config.keepAlive.toIntOrNull() ?: 30).coerceAtLeast(0)
        if (keepAliveSec > 0) {
            sshSession.serverAliveInterval = keepAliveSec * 1000
            sshSession.serverAliveCountMax = 3
        }

        if (protector != null) {
            sshSession.setSocketFactory(object : SocketFactory {
                override fun createSocket(host: String, port: Int): Socket {
                    val s = Socket()
                    protector(s)
                    s.connect(InetSocketAddress(host, port), timeoutMs)
                    return s
                }

                override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
                override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
            })
        }

        try {
            sshSession.connect(timeoutMs)
            session = sshSession
        } catch (e: Exception) {
            runCatching { sshSession.disconnect() }
            throw SshConnectException(mapSshError(e, timeoutMs))
        }
    }

    fun openStream(host: String, port: Int): TunnelStream {
        val active = session ?: throw IllegalStateException("SSH session is not connected")
        if (!active.isConnected) {
            throw IllegalStateException("SSH session is disconnected")
        }
        val channel = active.openChannel("direct-tcpip") as ChannelDirectTCPIP
        channel.setHost(host)
        channel.setPort(port)
        val input = channel.inputStream
        val output = channel.outputStream
        channel.connect(10_000)
        return TunnelStream(
            input = input,
            output = output,
            closeable = Closeable { runCatching { channel.disconnect() } },
        )
    }

    fun isConnected(): Boolean = session?.isConnected == true

    fun disconnect() {
        val active = session
        session = null
        if (active != null) {
            runCatching { active.disconnect() }
        }
    }

    private fun mapSshError(e: Exception, timeoutMs: Int): String {
        val msg = e.message.orEmpty()
        val causeMsg = e.cause?.message.orEmpty()
        val combined = "$msg $causeMsg".lowercase(Locale.US)
        return when {
            combined.contains("auth fail") || combined.contains("auth cancel") ->
                "SSH authentication failed — check username, password, or private key"
            combined.contains("hostkey") || combined.contains("reject hostkey") || combined.contains("unknownhostkey") ->
                "SSH host key fingerprint mismatch — connection aborted"
            e is SocketTimeoutException || combined.contains("timeout") || combined.contains("timed out") ->
                "SSH handshake timed out after ${timeoutMs / 1000}s"
            combined.contains("connection refused") ->
                "SSH server refused the connection through the dnstt tunnel"
            else -> "SSH connection failed: ${msg.ifBlank { e::class.java.simpleName }}"
        }
    }

    private class PinningHostKeyRepository(
        private val expectedFingerprint: String,
    ) : HostKeyRepository {
        override fun check(host: String, key: ByteArray): Int {
            val digest = MessageDigest.getInstance("SHA-256").digest(key)
            val b64 = android.util.Base64.encodeToString(digest, android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
            val hex = digest.joinToString(":") { "%02x".format(Locale.US, it) }
            val hexCompact = digest.joinToString("") { "%02x".format(Locale.US, it) }

            val normExpected = expectedFingerprint.trim()
                .removePrefix("SHA256:")
                .removePrefix("sha256:")
                .trim()
            val normHex = normExpected.replace(":", "").replace(" ", "").lowercase(Locale.US)

            val matched = normExpected == b64 ||
                normExpected.equals("SHA256:$b64", ignoreCase = true) ||
                normHex == hexCompact ||
                normExpected.equals(hex, ignoreCase = true)

            return if (matched) HostKeyRepository.OK else HostKeyRepository.CHANGED
        }

        override fun add(hostkey: HostKey?, ui: UserInfo?) {}
        override fun remove(host: String?, type: String?) {}
        override fun remove(host: String?, type: String?, key: ByteArray?) {}
        override fun getKnownHostsRepositoryID(): String = "rivo-pin"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }
}

class SshConnectException(message: String) : Exception(message)
