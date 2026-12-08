package app.rivo.vpn.engine.dnstt

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.ssh.transport.SshDialer
import app.rivo.vpn.engine.ssh.transport.SshTransportSettings
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UIKeyboardInteractive
import app.rivo.vpn.engine.SshConnectStage
import com.jcraft.jsch.UserInfo
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.Locale
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class SshTunnelEngine(
    private val hostKeyStore: SshHostKeyStore? = null,
) {
    @Volatile
    private var session: Session? = null

    @Volatile
    private var socksForwarder: LocalSocksForwarder? = null

    private val fallbackHostKeys = ConcurrentHashMap<String, ByteArray>()

    fun connect(
        localHost: String,
        localPort: Int,
        config: VpnConfig,
        timeoutMs: Int,
        protector: ((Socket) -> Boolean)?,
        onStageChanged: ((SshConnectStage) -> Unit)? = null,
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

        val serverId = SshHostKeyStore.serverIdentityKey(config)
        val pinned = config.hostKeyFingerprint.trim()
        var pendingFirstUseKey: ByteArray? = null

        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String, key: ByteArray): Int {
                onStageChanged?.invoke(SshConnectStage.VERIFYING_HOST_KEY)
                if (hostKeyStore != null) {
                    return when (hostKeyStore.check(serverId, key, pinned)) {
                        SshHostKeyStore.CheckOutcome.MATCHED -> HostKeyRepository.OK
                        SshHostKeyStore.CheckOutcome.FIRST_USE -> {
                            pendingFirstUseKey = key.copyOf()
                            HostKeyRepository.OK
                        }
                        SshHostKeyStore.CheckOutcome.MISMATCH -> HostKeyRepository.CHANGED
                    }
                } else {
                    if (pinned.isNotEmpty() && !SshHostKeyStore.matchesPinnedFingerprint(key, pinned)) {
                        return HostKeyRepository.CHANGED
                    }
                    val existing = fallbackHostKeys[serverId]
                    return if (existing != null) {
                        if (existing.contentEquals(key)) HostKeyRepository.OK else HostKeyRepository.CHANGED
                    } else {
                        pendingFirstUseKey = key.copyOf()
                        HostKeyRepository.OK
                    }
                }
            }

            override fun add(hostkey: HostKey?, ui: UserInfo?) {}
            override fun remove(host: String?, type: String?) {}
            override fun remove(host: String?, type: String?, key: ByteArray?) {}
            override fun getKnownHostsRepositoryID(): String = "rivo-tofu"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }

        val sshSession = jsch.getSession(config.username.trim(), localHost, localPort)
        if (privateKeyPem.isEmpty() && password.isNotEmpty()) {
            sshSession.setPassword(password)
        }
        sshSession.userInfo = object : UserInfo, UIKeyboardInteractive {
            override fun getPassphrase(): String? = if (privateKeyPem.isNotEmpty()) password else null
            override fun getPassword(): String? = if (privateKeyPem.isEmpty()) password else null
            override fun promptPassword(message: String?): Boolean {
                onStageChanged?.invoke(SshConnectStage.AUTHENTICATING)
                return privateKeyPem.isEmpty() && password.isNotEmpty()
            }
            override fun promptPassphrase(message: String?): Boolean {
                onStageChanged?.invoke(SshConnectStage.AUTHENTICATING)
                return privateKeyPem.isNotEmpty() && password.isNotEmpty()
            }
            override fun promptYesNo(message: String?): Boolean = false
            override fun showMessage(message: String?) {}
            override fun promptKeyboardInteractive(
                destination: String?,
                name: String?,
                instruction: String?,
                prompt: Array<out String>?,
                echo: BooleanArray?,
            ): Array<String>? {
                onStageChanged?.invoke(SshConnectStage.AUTHENTICATING)
                if (prompt == null || prompt.isEmpty() || password.isEmpty()) return null
                return Array(prompt.size) { password }
            }
        }

        val props = Properties().apply {
            put("StrictHostKeyChecking", "yes")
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

        // The whole transport stack (TLS, proxy, payload) lives behind one
        // JSch SocketFactory: JSch asks for a socket, we hand it a stream that
        // is already a tunnel to the SSH server. Everything above this line —
        // host-key checking, auth, keepalive, forwarding — is untouched.
        val dialer = SshDialer(
            settings = SshTransportSettings.from(config),
            sshHost = localHost,
            sshPort = localPort,
            timeoutMs = timeoutMs,
            protector = protector,
            onStage = onStageChanged,
        )
        sshSession.setSocketFactory(object : SocketFactory {
            override fun createSocket(host: String, port: Int): Socket = dialer.dial()

            override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
            override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
        })

        try {
            onStageChanged?.invoke(SshConnectStage.SSH_HANDSHAKE)
            sshSession.connect(timeoutMs)
            onStageChanged?.invoke(SshConnectStage.AUTHENTICATING)
            pendingFirstUseKey?.let { trustedKey ->
                if (hostKeyStore != null) {
                    hostKeyStore.recordOnSuccess(serverId, trustedKey)
                } else {
                    fallbackHostKeys[serverId] = trustedKey
                }
            }

            val forwarder = LocalSocksForwarder(sshSession)
            forwarder.startAndVerify()

            session = sshSession
            socksForwarder = forwarder
            // The tunnel is fully up: host key verified, auth done, forwarder
            // bound and probe passed.
            onStageChanged?.invoke(SshConnectStage.ESTABLISHED)
        } catch (e: Exception) {
            runCatching { socksForwarder?.stop() }
            socksForwarder = null
            runCatching { sshSession.disconnect() }
            if (e is SshConnectException) throw e
            // A transport failure buried in the chain knows the layer it
            // broke in (TCP, TLS, proxy negotiation, payload) — surface it so
            // the failure chip can name it instead of "unknown".
            val stage = generateSequence(e as Throwable?) { it.cause }
                .filterIsInstance<SshDialer.DialException>()
                .firstOrNull()
                ?.stage
            throw SshConnectException(mapSshError(e, timeoutMs), stage)
        }
    }

    fun getSocksPort(): Int? = socksForwarder?.takeIf { it.isListening() }?.port

    fun openStream(host: String, port: Int): TunnelStream {
        val activeSession = session ?: throw IllegalStateException("SSH session is not connected")
        val forwarder = socksForwarder
        if (!activeSession.isConnected || forwarder == null || !forwarder.isListening()) {
            throw IllegalStateException("SSH SOCKS forwarder is disconnected")
        }
        return openViaSocks5(forwarder.port, host, port)
    }

    fun isConnected(): Boolean {
        return session?.isConnected == true && socksForwarder?.isListening() == true
    }

    fun disconnect() {
        val fwd = socksForwarder
        socksForwarder = null
        if (fwd != null) {
            runCatching { fwd.stop() }
        }
        val active = session
        session = null
        if (active != null) {
            runCatching { active.disconnect() }
        }
    }

    private fun openViaSocks5(socksPort: Int, targetHost: String, targetPort: Int): TunnelStream {
        val sock = Socket()
        try {
            sock.soTimeout = 15_000
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress("127.0.0.1", socksPort), 5_000)

            val out = sock.getOutputStream()
            val dis = DataInputStream(sock.getInputStream())

            // Greeting: VER=5, NMETHODS=1, NO AUTH=0
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()

            val ver = dis.readUnsignedByte()
            val method = dis.readUnsignedByte()
            if (ver != 0x05 || method != 0x00) {
                throw IOException("SOCKS5 greeting rejected (ver=$ver, method=$method)")
            }

            // CONNECT request
            val parsedIp = runCatching {
                val clean = targetHost.trim().removePrefix("[").removeSuffix("]")
                if (app.rivo.vpn.core.model.Formatters.isIpv4Literal(clean) ||
                    app.rivo.vpn.core.model.Formatters.isIpv6Literal(clean)
                ) {
                    InetAddress.getByName(clean)
                } else {
                    null
                }
            }.getOrNull()

            val req: ByteArray = if (parsedIp != null) {
                val addrBytes = parsedIp.address
                val atyp = if (addrBytes.size == 4) 0x01.toByte() else 0x04.toByte()
                ByteArray(6 + addrBytes.size).apply {
                    this[0] = 0x05
                    this[1] = 0x01 // CONNECT
                    this[2] = 0x00
                    this[3] = atyp
                    System.arraycopy(addrBytes, 0, this, 4, addrBytes.size)
                    this[4 + addrBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
                    this[5 + addrBytes.size] = (targetPort and 0xFF).toByte()
                }
            } else {
                val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
                require(hostBytes.size in 1..255) { "Invalid target host length" }
                ByteArray(7 + hostBytes.size).apply {
                    this[0] = 0x05
                    this[1] = 0x01 // CONNECT
                    this[2] = 0x00
                    this[3] = 0x03 // DOMAINNAME
                    this[4] = hostBytes.size.toByte()
                    System.arraycopy(hostBytes, 0, this, 5, hostBytes.size)
                    this[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
                    this[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
                }
            }

            out.write(req)
            out.flush()

            val repVer = dis.readUnsignedByte()
            val repCode = dis.readUnsignedByte()
            dis.readUnsignedByte() // RSV
            val repAtyp = dis.readUnsignedByte()
            when (repAtyp) {
                0x01 -> dis.readFully(ByteArray(4))
                0x04 -> dis.readFully(ByteArray(16))
                0x03 -> {
                    val len = dis.readUnsignedByte()
                    dis.readFully(ByteArray(len))
                }
                else -> throw IOException("Unsupported SOCKS5 reply address type $repAtyp")
            }
            dis.readFully(ByteArray(2)) // BND.PORT

            if (repVer != 0x05 || repCode != 0x00) {
                throw IOException("SOCKS5 connect failed (reply=$repCode)")
            }

            sock.soTimeout = 0
            return TunnelStream(
                input = sock.getInputStream(),
                output = out,
                closeable = Closeable { runCatching { sock.close() } },
            )
        } catch (e: Exception) {
            runCatching { sock.close() }
            throw e
        }
    }

    private fun mapSshError(e: Exception, timeoutMs: Int): String {
        // A transport failure already knows exactly what went wrong — the proxy
        // rejected the login, the certificate did not match, the CONNECT answer
        // was a 407. Passing those through matters: "Connection failed" tells
        // the user nothing and hides which layer broke.
        generateSequence(e as Throwable?) { it.cause }
            .filterIsInstance<SshDialer.DialException>()
            .firstOrNull()
            ?.let { return it.message ?: "Transport setup failed" }

        val msg = e.message.orEmpty()
        val causeMsg = e.cause?.message.orEmpty()
        val combined = "$msg $causeMsg".lowercase(Locale.US)
        return when {
            combined.contains("auth fail") || combined.contains("auth cancel") ->
                "SSH authentication failed — check username, password, or private key"
            combined.contains("hostkey") || combined.contains("reject hostkey") || combined.contains("unknownhostkey") ->
                "SSH host key mismatch — server key changed or does not match trusted key"
            e is SocketTimeoutException || combined.contains("timeout") || combined.contains("timed out") ->
                "SSH handshake timed out after ${timeoutMs / 1000}s"
            combined.contains("connection refused") ->
                "The SSH server refused the connection"
            combined.contains("end of io stream") || combined.contains("connection reset") || combined.contains("broken pipe") ->
                "The connection closed during the SSH handshake — " +
                    "the server may not be speaking SSH on that port"
            else -> "SSH connection failed: ${msg.ifBlank { e::class.java.simpleName }}"
        }
    }

    private class LocalSocksForwarder(
        private val session: Session,
    ) {
        private val serverSocket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        val port: Int = serverSocket.localPort
        private val running = AtomicBoolean(true)
        private val activeSockets = Collections.synchronizedSet(HashSet<Socket>())
        private val activeChannels = Collections.synchronizedSet(HashSet<ChannelDirectTCPIP>())
        private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
            Thread(r, "rivo-socks5").apply { isDaemon = true }
        }
        private var acceptThread: Thread? = null

        fun startAndVerify() {
            acceptThread = Thread({
                while (running.get() && !serverSocket.isClosed && session.isConnected) {
                    val client = try {
                        serverSocket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    if (!running.get()) {
                        runCatching { client.close() }
                        break
                    }
                    activeSockets += client
                    executor.execute { handleSocksClient(client) }
                }
            }, "rivo-socks5-accept").apply {
                isDaemon = true
                start()
            }

            // Probe listener with a minimal SOCKS5 greeting to prove the forwarder is accepting.
            val probeOk = runCatching {
                Socket().use { probe ->
                    probe.soTimeout = 2_000
                    probe.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    val out = probe.getOutputStream()
                    out.write(byteArrayOf(0x05, 0x01, 0x00))
                    out.flush()
                    val inp = probe.getInputStream()
                    inp.read() == 0x05 && inp.read() == 0x00
                }
            }.getOrDefault(false)

            if (!probeOk) {
                stop()
                throw SshConnectException(
                    "SSH dynamic SOCKS forwarder failed to start on 127.0.0.1:$port",
                    SshConnectStage.STARTING_FORWARDER,
                )
            }
        }

        fun isListening(): Boolean = running.get() && !serverSocket.isClosed && session.isConnected

        fun stop() {
            if (!running.compareAndSet(true, false)) return
            runCatching { serverSocket.close() }
            synchronized(activeChannels) {
                activeChannels.toList().forEach { ch -> runCatching { ch.disconnect() } }
                activeChannels.clear()
            }
            synchronized(activeSockets) {
                activeSockets.toList().forEach { s -> runCatching { s.close() } }
                activeSockets.clear()
            }
            runCatching { executor.shutdownNow() }
        }

        private fun handleSocksClient(client: Socket) {
            var channel: ChannelDirectTCPIP? = null
            try {
                client.soTimeout = 15_000
                client.tcpNoDelay = true
                val dis = DataInputStream(client.getInputStream())
                val clientOut = client.getOutputStream()

                val ver = dis.readUnsignedByte()
                if (ver != 0x05) return
                val nMethods = dis.readUnsignedByte()
                val methods = ByteArray(nMethods)
                dis.readFully(methods)
                if (!methods.any { it.toInt() == 0x00 }) {
                    clientOut.write(byteArrayOf(0x05, 0xFF.toByte()))
                    clientOut.flush()
                    return
                }
                clientOut.write(byteArrayOf(0x05, 0x00))
                clientOut.flush()

                // Probe-only client closes cleanly right after greeting
                val reqVer = try {
                    dis.read()
                } catch (_: IOException) {
                    return
                }
                if (reqVer < 0 || reqVer != 0x05) return

                val cmd = dis.readUnsignedByte()
                dis.readUnsignedByte() // RSV
                val atyp = dis.readUnsignedByte()
                val targetHost = when (atyp) {
                    0x01 -> {
                        val b = ByteArray(4)
                        dis.readFully(b)
                        InetAddress.getByAddress(b).hostAddress ?: return
                    }
                    0x03 -> {
                        val len = dis.readUnsignedByte()
                        val b = ByteArray(len)
                        dis.readFully(b)
                        String(b, Charsets.UTF_8)
                    }
                    0x04 -> {
                        val b = ByteArray(16)
                        dis.readFully(b)
                        InetAddress.getByAddress(b).hostAddress ?: return
                    }
                    else -> {
                        sendSocksError(clientOut, 0x08) // Address type not supported
                        return
                    }
                }
                val targetPort = dis.readUnsignedShort()

                if (cmd != 0x01) {
                    sendSocksError(clientOut, 0x07) // Command not supported (TCP CONNECT only)
                    return
                }

                if (!session.isConnected) {
                    sendSocksError(clientOut, 0x01)
                    return
                }

                val ch = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
                ch.setHost(targetHost)
                ch.setPort(targetPort)
                val chIn = ch.inputStream
                val chOut = ch.outputStream
                activeChannels += ch
                channel = ch
                try {
                    ch.connect(20_000)
                } catch (_: Exception) {
                    sendSocksError(clientOut, 0x05) // Connection refused / unreachable
                    return
                }

                // Reply success: VER=5, REP=0, RSV=0, ATYP=1, 0.0.0.0:0
                clientOut.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                clientOut.flush()
                client.soTimeout = 0

                val upstreamDone = executor.submit {
                    pump(client.getInputStream(), chOut)
                    runCatching { chOut.close() }
                }
                pump(chIn, clientOut)
                runCatching { clientOut.flush() }
                runCatching { upstreamDone.cancel(false) }
            } catch (_: Exception) {
                // Closed or EOF
            } finally {
                channel?.let { ch ->
                    activeChannels.remove(ch)
                    runCatching { ch.disconnect() }
                }
                activeSockets.remove(client)
                runCatching { client.close() }
            }
        }

        private fun sendSocksError(out: OutputStream, repCode: Int) {
            runCatching {
                out.write(byteArrayOf(0x05, repCode.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                out.flush()
            }
        }

        private fun pump(input: InputStream, output: OutputStream) {
            val buf = ByteArray(8192)
            try {
                while (running.get() && session.isConnected) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        output.write(buf, 0, n)
                        output.flush()
                    }
                }
            } catch (_: Exception) {
                // Stream closed
            }
        }
    }
}

class SshConnectException(
    message: String,
    val stage: SshConnectStage? = null,
) : Exception(message)
