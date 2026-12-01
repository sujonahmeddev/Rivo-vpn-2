package app.rivo.vpn.net.relay

import android.os.ParcelFileDescriptor
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

class TunPacketRelay(
    private val tunFd: ParcelFileDescriptor,
    private val engine: VpnEngine,
    private val dnsServer: String,
    private val mtu: Int,
    private val logRepository: LogRepository,
    private val onUnexpectedDrop: (String) -> Unit,
) {
    val bytesUp = AtomicLong(0L)
    val bytesDown = AtomicLong(0L)
    val packetsUp = AtomicLong(0L)
    val packetsDown = AtomicLong(0L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val writeLock = Any()
    private val tcpFlows = ConcurrentHashMap<FlowKey, TcpFlow>()
    private val udpFlows = ConcurrentHashMap<FlowKey, UdpFlow>()

    /** UDP datagrams dropped because the tunnel is TCP-only (reported to the user). */
    val unsupportedUdpPackets = AtomicLong(0L)

    /** UDP flows that failed to open or broke mid-flight. */
    val failedUdpFlows = AtomicLong(0L)

    private val effectiveDnsServer = dnsServer.trim().ifBlank { "1.1.1.1" }
    private val tunInput = FileInputStream(tunFd.fileDescriptor)
    private val tunOutput = FileOutputStream(tunFd.fileDescriptor)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            val buffer = ByteArray(mtu.coerceAtLeast(1500) + 64)
            try {
                while (isActive && running.get()) {
                    val len = tunInput.read(buffer)
                    if (len < 0) {
                        if (running.get()) {
                            logRepository.warn(TAG, "TUN interface reached EOF")
                            onUnexpectedDrop("TUN interface closed")
                        }
                        break
                    }
                    if (len == 0) continue
                    bytesUp.addAndGet(len.toLong())
                    packetsUp.incrementAndGet()
                    handlePacket(buffer, len)
                }
            } catch (e: Exception) {
                if (running.get()) {
                    val reason = e.message ?: "TUN read terminated"
                    logRepository.warn(TAG, "TUN relay stopped: $reason")
                    onUnexpectedDrop(reason)
                }
            }
        }
    }

    fun stop() {
        running.set(false)
        tcpFlows.values.forEach { it.close() }
        tcpFlows.clear()
        // UDP channels hold a control socket plus a datagram socket each: close
        // them explicitly or the association leaks after disconnect.
        udpFlows.values.forEach { flow -> runCatching { flow.channel?.close() } }
        udpFlows.clear()
        scope.cancel()
        runCatching { tunInput.close() }
        runCatching { tunOutput.close() }
    }

    private fun writeTunPacket(packet: ByteArray) {
        if (!running.get() || packet.isEmpty()) return
        val maxMtu = mtu.coerceAtLeast(576)
        val version = (packet[0].toInt() ushr 4) and 0x0F
        val frames = if (version == 4 && packet.size > maxMtu) {
            fragmentIpv4IfNeeded(packet, maxMtu)
        } else {
            listOf(packet)
        }
        synchronized(writeLock) {
            runCatching {
                for (frame in frames) {
                    tunOutput.write(frame)
                    bytesDown.addAndGet(frame.size.toLong())
                    packetsDown.incrementAndGet()
                }
                tunOutput.flush()
            }
        }
    }

    private fun handlePacket(pkt: ByteArray, len: Int) {
        if (len < 20) return
        when ((pkt[0].toInt() ushr 4) and 0x0F) {
            4 -> handleIpv4(pkt, len)
            6 -> handleIpv6(pkt, len)
        }
    }

    private fun handleIpv4(pkt: ByteArray, len: Int) {
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl) return
        val totalLen = ((pkt[2].toInt() and 0xFF) shl 8) or (pkt[3].toInt() and 0xFF)
        if (totalLen > len || totalLen < ihl) return
        val proto = pkt[9].toInt() and 0xFF
        val srcIp = pkt.copyOfRange(12, 16)
        val dstIp = pkt.copyOfRange(16, 20)

        when (proto) {
            PROTO_UDP -> handleUdp(pkt, ihl, totalLen, srcIp, dstIp)
            PROTO_TCP -> handleTcp(pkt, ihl, totalLen, srcIp, dstIp)
        }
    }

    private fun handleIpv6(pkt: ByteArray, len: Int) {
        if (len < 40) return
        val payloadLen = readU16(pkt, 4)
        val totalLen = 40 + payloadLen
        if (payloadLen <= 0 || totalLen > len) return
        val nextHeader = pkt[6].toInt() and 0xFF
        val srcIp = pkt.copyOfRange(8, 24)
        val dstIp = pkt.copyOfRange(24, 40)

        when (nextHeader) {
            PROTO_UDP -> handleUdp(pkt, 40, totalLen, srcIp, dstIp)
            PROTO_TCP -> handleTcp(pkt, 40, totalLen, srcIp, dstIp)
        }
    }

    private fun handleUdp(pkt: ByteArray, ihl: Int, totalLen: Int, srcIp: ByteArray, dstIp: ByteArray) {
        if (totalLen < ihl + 8) return
        val srcPort = readU16(pkt, ihl)
        val dstPort = readU16(pkt, ihl + 2)
        val udpLen = readU16(pkt, ihl + 4)
        val payloadOffset = ihl + 8
        val payloadLen = (udpLen - 8).coerceAtMost(totalLen - payloadOffset)
        if (payloadLen <= 0) return

        // DNS-over-TLS (RFC 7858) is TCP, so it belongs to the TCP relay. Sending
        // it through the UDP DNS path corrupted it: the first bytes of a TLS
        // ClientHello were read as a 2-byte DNS message length.
        if (dstPort == 53 || dstPort == 853) {
            val query = pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            scope.launch {
                relayDnsOverTunnelTcp(srcIp, srcPort, dstIp, dstPort, query)
            }
        } else if (engine.supportsUdp) {
            // Real datagram forwarding: only engines that can express UDP get
            // here. A TCP-only tunnel must answer ICMP instead of pretending.
            val payload = pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            scope.launch {
                relayUdpDatagram(srcIp, srcPort, dstIp, dstPort, payload)
            }
        } else {
            val icmp = if (srcIp.size == 16) {
                buildIcmpv6PortUnreachable(srcIp, dstIp, pkt, totalLen)
            } else {
                buildIcmpPortUnreachable(srcIp, dstIp, pkt, ihl, totalLen)
            }
            writeTunPacket(icmp)
            unsupportedUdpPackets.incrementAndGet()
        }
    }

    /**
     * Forwards one UDP datagram through the engine and writes the reply back to
     * the TUN. A per-destination channel is reused for the flow's lifetime so
     * that NAT-style replies land on the right socket.
     */
    /** Builds the UDP header + payload an ICMP error quotes back to the sender. */
    private fun udpHeaderPlus(clientPort: Int, serverPort: Int, payload: ByteArray): ByteArray {
        val datagram = ByteArray(8 + payload.size)
        datagram[0] = ((clientPort ushr 8) and 0xFF).toByte()
        datagram[1] = (clientPort and 0xFF).toByte()
        datagram[2] = ((serverPort ushr 8) and 0xFF).toByte()
        datagram[3] = (serverPort and 0xFF).toByte()
        datagram[4] = (((8 + payload.size) ushr 8) and 0xFF).toByte()
        datagram[5] = ((8 + payload.size) and 0xFF).toByte()
        System.arraycopy(payload, 0, datagram, 8, payload.size)
        return datagram
    }

    /** IPv4-only variant; IPv6 callers use [buildIcmpv6PortUnreachable]. */
    private fun buildIcmpPortUnreachableForIpv4(
        origSrcIp: ByteArray,
        origDstIp: ByteArray,
        udpDatagram: ByteArray,
    ): ByteArray {
        val quotedLen = minOf(udpDatagram.size, 8)
        val icmpLen = 8 + quotedLen
        val buf = ByteBuffer.allocate(20 + icmpLen)
        writeIpv4Header(buf, 20 + icmpLen, PROTO_ICMP, origDstIp, origSrcIp)
        buf.put(3.toByte()) // Destination Unreachable
        buf.put(3.toByte()) // Port Unreachable
        buf.putShort(0) // checksum placeholder
        buf.putInt(0)
        buf.put(udpDatagram, 0, quotedLen)
        val pkt = buf.array()
        val csum = internetChecksum(pkt, 20, icmpLen)
        pkt[22] = ((csum ushr 8) and 0xFF).toByte()
        pkt[23] = (csum and 0xFF).toByte()
        return pkt
    }

    private fun relayUdpDatagram(
        clientIp: ByteArray,
        clientPort: Int,
        serverIp: ByteArray,
        serverPort: Int,
        payload: ByteArray,
    ) {
        val flowKey = FlowKey(IpKey(clientIp), clientPort, IpKey(serverIp), serverPort, PROTO_UDP)
        // ConcurrentHashMap.computeIfAbsent needs API 24; minSdk is 23, so the
        // put-if-absent pattern is used instead.
        val fresh = UdpFlow()
        val existing = udpFlows.putIfAbsent(flowKey, fresh)
        val flow = existing ?: fresh
        flow.lastUsedAt = System.currentTimeMillis()
        val channel = flow.channel ?: try {
            engine.openUdp(hostOf(serverIp), serverPort).also { flow.channel = it }
        } catch (e: Exception) {
            logRepository.debug(TAG, "UDP channel unavailable for ${hostOf(serverIp)}:$serverPort: ${e.message}")
            failedUdpFlows.incrementAndGet()
            udpFlows.remove(flowKey)
            val quote = udpHeaderPlus(clientPort, serverPort, payload)
            val icmp = if (clientIp.size == 16) {
                // buildIcmpv6PortUnreachable quotes a raw packet, so hand it the
                // synthesised UDP datagram (header + payload) it expects.
                buildIcmpv6PortUnreachable(clientIp, serverIp, quote, quote.size)
            } else {
                buildIcmpPortUnreachableForIpv4(clientIp, serverIp, quote)
            }
            writeTunPacket(icmp)
            return
        }

        try {
            channel.send(payload, 0, payload.size)
            val buffer = ByteArray(MAX_UDP_REPLY)
            val read = channel.receive(buffer, UDP_FLOW_TIMEOUT_MS) ?: return
            if (read <= 0) return
            val reply = buildUdpPacket(serverIp, serverPort, clientIp, clientPort, buffer.copyOf(read))
            writeTunPacket(reply)
            bytesDown.addAndGet(read.toLong())
            packetsDown.incrementAndGet()
        } catch (e: Exception) {
            logRepository.debug(TAG, "UDP relay error: ${e.message}")
            failedUdpFlows.incrementAndGet()
            runCatching { flow.channel?.close() }
            udpFlows.remove(flowKey)
        }
    }

    /** Numeric host string for a 4- or 16-byte address, without a reverse lookup. */
    private fun hostOf(address: ByteArray): String =
        runCatching { java.net.InetAddress.getByAddress(address).hostAddress ?: "" }
            .getOrDefault("")

    private fun relayDnsOverTunnelTcp(
        clientIp: ByteArray,
        clientPort: Int,
        serverIp: ByteArray,
        serverPort: Int,
        query: ByteArray,
    ) {
        // Try the configured resolver first, then a public fallback. Kept from
        // main's DNS failover, but the stream now uses the port the query was
        // actually addressed to rather than assuming 53, so DoT (853) is not
        // silently downgraded.
        // The fallback to 1.1.1.1 made remote DNS impossible to honour, and the
        // user's own resolver was silently overridden whenever it failed. A remote
        // resolution request now goes only to the configured server.
        val candidates = if (effectiveDnsServer == "1.1.1.1") {
            listOf("1.1.1.1")
        } else {
            listOf(effectiveDnsServer)
        }
        for (targetDns in candidates) {
            var stream: TunnelStream? = null
            try {
                stream = engine.openStream(targetDns, serverPort)
                val lenPrefix = byteArrayOf(
                    ((query.size ushr 8) and 0xFF).toByte(),
                    (query.size and 0xFF).toByte(),
                )
                stream.output.write(lenPrefix)
                stream.output.write(query)
                stream.output.flush()

                val dis = DataInputStream(stream.input)
                val respLen = dis.readUnsignedShort()
                if (respLen in 1..4096) {
                    val resp = ByteArray(respLen)
                    dis.readFully(resp)
                    val udpReply = buildUdpPacket(serverIp, serverPort, clientIp, clientPort, resp)
                    writeTunPacket(udpReply)
                    return
                }
            } catch (e: Exception) {
                logRepository.debug(TAG, "DNS relay error via $targetDns: ${e.message}")
            } finally {
                runCatching { stream?.close() }
            }
        }
    }

    private fun handleTcp(pkt: ByteArray, ihl: Int, totalLen: Int, srcIp: ByteArray, dstIp: ByteArray) {
        if (totalLen < ihl + 20) return
        val srcPort = readU16(pkt, ihl)
        val dstPort = readU16(pkt, ihl + 2)
        val seq = readU32(pkt, ihl + 4)
        val ack = readU32(pkt, ihl + 8)
        val dataOffset = ((pkt[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffset < 20 || totalLen < ihl + dataOffset) return
        val flags = pkt[ihl + 13].toInt() and 0xFF

        val syn = (flags and TCP_SYN) != 0
        val ackFlag = (flags and TCP_ACK) != 0
        val fin = (flags and TCP_FIN) != 0
        val rst = (flags and TCP_RST) != 0

        val payloadOffset = ihl + dataOffset
        val payloadLen = totalLen - payloadOffset
        val key = FlowKey(IpKey(srcIp), srcPort, IpKey(dstIp), dstPort)

        if (rst) {
            tcpFlows.remove(key)?.close()
            return
        }

        if (syn && !ackFlag) {
            val existing = tcpFlows[key]
            if (existing != null && existing.matchesInitialSyn(seq)) {
                existing.onSynRetransmit()
                return
            }
            tcpFlows.remove(key)?.close()
            val dstHost = InetAddress.getByAddress(dstIp).hostAddress ?: return
            val flow = TcpFlow(
                key = key,
                clientIp = srcIp,
                clientPort = srcPort,
                remoteIp = dstIp,
                remotePort = dstPort,
                remoteHost = dstHost,
                initialClientSeq = seq,
            )
            tcpFlows[key] = flow
            flow.open()
            return
        }

        val flow = tcpFlows[key] ?: return
        if (payloadLen > 0) {
            val data = pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            flow.onClientData(seq, data)
        }
        if (ackFlag) {
            flow.onClientAck(ack)
        }
        if (fin) {
            flow.onClientFin(seq + payloadLen)
        }
    }

    private sealed class OutboundOp {
        class Data(val bytes: ByteArray) : OutboundOp()
        data object Fin : OutboundOp()
    }

    private inner class TcpFlow(
        val key: FlowKey,
        val clientIp: ByteArray,
        val clientPort: Int,
        val remoteIp: ByteArray,
        val remotePort: Int,
        val remoteHost: String,
        initialClientSeq: Long,
    ) {
        private val closed = AtomicBoolean(false)
        @Volatile
        private var stream: TunnelStream? = null
        @Volatile
        private var synAckSent = false
        private val initialSynSeq: Long = initialClientSeq
        @Volatile
        private var clientNextSeq: Long = (initialClientSeq + 1L) and 0xFFFFFFFFL
        @Volatile
        private var serverSeq: Long = Random.nextLong(1000L, 0x0FFFFFFFL)
        private val initialServerSeq: Long = serverSeq
        private val seqLock = Any()
        private val writeQueue = Channel<OutboundOp>(capacity = 512)

        fun matchesInitialSyn(seq: Long): Boolean = !closed.get() && seq == initialSynSeq

        fun onSynRetransmit() {
            if (closed.get() || !synAckSent) return
            val ackNow = synchronized(seqLock) { clientNextSeq }
            val synAck = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = initialServerSeq,
                ack = ackNow,
                flags = TCP_SYN or TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(synAck)
        }

        fun open() {
            scope.launch {
                try {
                    val s = engine.openStream(remoteHost, remotePort)
                    if (closed.get()) {
                        s.close()
                        return@launch
                    }
                    stream = s
                    val (synSeq, ackNow) = synchronized(seqLock) {
                        val seq = initialServerSeq
                        serverSeq = (initialServerSeq + 1L) and 0xFFFFFFFFL
                        seq to clientNextSeq
                    }
                    // Send SYN-ACK
                    val synAck = buildTcpPacket(
                        srcIp = remoteIp,
                        srcPort = remotePort,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        seq = synSeq,
                        ack = ackNow,
                        flags = TCP_SYN or TCP_ACK,
                        payload = ByteArray(0),
                    )
                    synAckSent = true
                    writeTunPacket(synAck)

                    // Drain queued client writes on a separate coroutine so one stalled
                    // upstream channel can never freeze the single TUN packet reader loop.
                    val writerJob = scope.launch {
                        try {
                            for (op in writeQueue) {
                                if (closed.get() || !running.get()) break
                                when (op) {
                                    is OutboundOp.Data -> {
                                        s.output.write(op.bytes)
                                        s.output.flush()
                                    }
                                    OutboundOp.Fin -> {
                                        runCatching { s.output.close() }
                                        break
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            sendRst()
                            close()
                            tcpFlows.remove(key)
                        }
                    }

                    val maxChunk = (mtu - 60).coerceIn(512, 1400)
                    val readBuf = ByteArray(maxChunk)
                    while (isActive && !closed.get() && running.get()) {
                        val n = s.input.read(readBuf)
                        if (n < 0) {
                            sendFinAck()
                            break
                        }
                        if (n > 0) {
                            val chunk = readBuf.copyOfRange(0, n)
                            val (pktSeq, pktAck) = synchronized(seqLock) {
                                val cur = serverSeq
                                serverSeq = (cur + n.toLong()) and 0xFFFFFFFFL
                                cur to clientNextSeq
                            }
                            val dataPkt = buildTcpPacket(
                                srcIp = remoteIp,
                                srcPort = remotePort,
                                dstIp = clientIp,
                                dstPort = clientPort,
                                seq = pktSeq,
                                ack = pktAck,
                                flags = TCP_PSH or TCP_ACK,
                                payload = chunk,
                            )
                            writeTunPacket(dataPkt)
                        }
                    }
                    writerJob.cancel()
                } catch (_: Exception) {
                    sendRst()
                } finally {
                    close()
                    tcpFlows.remove(key)
                }
            }
        }

        fun onClientData(seq: Long, data: ByteArray) {
            if (closed.get()) return
            val (srvSeq, ackNow) = synchronized(seqLock) {
                if (seq == clientNextSeq) {
                    val sent = writeQueue.trySend(OutboundOp.Data(data))
                    if (sent.isSuccess) {
                        clientNextSeq = (clientNextSeq + data.size.toLong()) and 0xFFFFFFFFL
                    }
                }
                serverSeq to clientNextSeq
            }
            val ackPkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = srvSeq,
                ack = ackNow,
                flags = TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(ackPkt)
        }

        fun onClientAck(@Suppress("UNUSED_PARAMETER") ack: Long) {
            // Tracked implicitly; stream backpressure is managed by queued writes and reads.
        }

        fun onClientFin(finSeqEnd: Long) {
            if (closed.get()) return
            val (srvSeq, ackNow) = synchronized(seqLock) {
                if (finSeqEnd == clientNextSeq) {
                    clientNextSeq = (finSeqEnd + 1L) and 0xFFFFFFFFL
                    writeQueue.trySend(OutboundOp.Fin)
                }
                serverSeq to clientNextSeq
            }
            val ackPkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = srvSeq,
                ack = ackNow,
                flags = TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(ackPkt)
        }

        private fun sendFinAck() {
            if (closed.get()) return
            val (pktSeq, pktAck) = synchronized(seqLock) {
                val cur = serverSeq
                serverSeq = (cur + 1L) and 0xFFFFFFFFL
                cur to clientNextSeq
            }
            val pkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = pktSeq,
                ack = pktAck,
                flags = TCP_FIN or TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(pkt)
        }

        private fun sendRst() {
            val (pktSeq, pktAck) = synchronized(seqLock) { serverSeq to clientNextSeq }
            val pkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = pktSeq,
                ack = pktAck,
                flags = TCP_RST or TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(pkt)
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                writeQueue.close()
                runCatching { stream?.close() }
                stream = null
            }
        }
    }

    private class IpKey(val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean = other is IpKey && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
    }

    private data class FlowKey(
        val srcIp: IpKey,
        val srcPort: Int,
        val dstIp: IpKey,
        val dstPort: Int,
        val proto: Int = PROTO_TCP,
    )

    /** One tunneled UDP destination, reused while it stays busy. */
    private class UdpFlow {
        @Volatile var channel: VpnEngine.UdpChannel? = null
        @Volatile var lastUsedAt: Long = System.currentTimeMillis()
    }

    companion object {
        private const val TAG = "TunRelay"
        private const val PROTO_ICMP = 1
        private const val PROTO_TCP = 6
        private const val PROTO_UDP = 17
        private const val PROTO_ICMPV6 = 58

        /** Idle lifetime of a tunneled UDP flow before its channel is dropped. */
        private const val UDP_FLOW_TIMEOUT_MS = 30_000

        /** Largest datagram reply written back to the TUN. */
        private const val MAX_UDP_REPLY = 65_507

        private const val TCP_FIN = 0x01
        private const val TCP_SYN = 0x02
        private const val TCP_RST = 0x04
        private const val TCP_PSH = 0x08
        private const val TCP_ACK = 0x10

        private val nextIpId = AtomicInteger(1)

        internal fun fragmentIpv4IfNeeded(packet: ByteArray, maxMtu: Int): List<ByteArray> {
            if (packet.size <= maxMtu || packet.size < 20) return listOf(packet)
            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (ihl < 20 || ihl >= packet.size) return listOf(packet)
            val maxPayload = (((maxMtu - ihl) / 8) * 8).coerceAtLeast(8)
            val totalPayload = packet.size - ihl
            val ipId = nextIpId.getAndIncrement() and 0xFFFF

            val fragments = mutableListOf<ByteArray>()
            var offset = 0
            while (offset < totalPayload) {
                val chunkLen = (totalPayload - offset).coerceAtMost(maxPayload)
                val moreFragments = offset + chunkLen < totalPayload
                val fragUnits = offset / 8
                val flagsAndOffset = (if (moreFragments) 0x2000 else 0x0000) or (fragUnits and 0x1FFF)
                val fragTotalLen = ihl + chunkLen

                val frag = ByteArray(fragTotalLen)
                System.arraycopy(packet, 0, frag, 0, ihl)
                frag[2] = ((fragTotalLen ushr 8) and 0xFF).toByte()
                frag[3] = (fragTotalLen and 0xFF).toByte()
                frag[4] = ((ipId ushr 8) and 0xFF).toByte()
                frag[5] = (ipId and 0xFF).toByte()
                frag[6] = ((flagsAndOffset ushr 8) and 0xFF).toByte()
                frag[7] = (flagsAndOffset and 0xFF).toByte()
                frag[10] = 0
                frag[11] = 0
                val hdrCsum = internetChecksum(frag, 0, ihl)
                frag[10] = ((hdrCsum ushr 8) and 0xFF).toByte()
                frag[11] = (hdrCsum and 0xFF).toByte()
                System.arraycopy(packet, ihl + offset, frag, ihl, chunkLen)
                fragments += frag
                offset += chunkLen
            }
            return fragments
        }

        private fun readU16(b: ByteArray, offset: Int): Int =
            ((b[offset].toInt() and 0xFF) shl 8) or (b[offset + 1].toInt() and 0xFF)

        private fun readU32(b: ByteArray, offset: Int): Long =
            ((b[offset].toLong() and 0xFF) shl 24) or
                ((b[offset + 1].toLong() and 0xFF) shl 16) or
                ((b[offset + 2].toLong() and 0xFF) shl 8) or
                (b[offset + 3].toLong() and 0xFF)

        private fun ipToInt(ip: ByteArray): Int =
            ((ip[0].toInt() and 0xFF) shl 24) or
                ((ip[1].toInt() and 0xFF) shl 16) or
                ((ip[2].toInt() and 0xFF) shl 8) or
                (ip[3].toInt() and 0xFF)

        internal fun buildUdpPacket(
            srcIp: ByteArray,
            srcPort: Int,
            dstIp: ByteArray,
            dstPort: Int,
            payload: ByteArray,
        ): ByteArray {
            val isIpv6 = srcIp.size == 16 && dstIp.size == 16
            val ipHdrLen = if (isIpv6) 40 else 20
            val udpLen = 8 + payload.size
            val totalLen = ipHdrLen + udpLen
            val buf = ByteBuffer.allocate(totalLen)
            if (isIpv6) {
                writeIpv6Header(buf, udpLen, PROTO_UDP, srcIp, dstIp)
            } else {
                writeIpv4Header(buf, totalLen, PROTO_UDP, srcIp, dstIp)
            }
            buf.putShort(srcPort.toShort())
            buf.putShort(dstPort.toShort())
            buf.putShort(udpLen.toShort())
            buf.putShort(0) // checksum placeholder
            buf.put(payload)

            val pkt = buf.array()
            var udpChecksum = transportChecksum(srcIp, dstIp, PROTO_UDP, pkt, ipHdrLen, udpLen)
            if (isIpv6 && udpChecksum == 0) udpChecksum = 0xFFFF
            pkt[ipHdrLen + 6] = ((udpChecksum ushr 8) and 0xFF).toByte()
            pkt[ipHdrLen + 7] = (udpChecksum and 0xFF).toByte()
            return pkt
        }

        internal fun buildTcpPacket(
            srcIp: ByteArray,
            srcPort: Int,
            dstIp: ByteArray,
            dstPort: Int,
            seq: Long,
            ack: Long,
            flags: Int,
            payload: ByteArray,
        ): ByteArray {
            val isIpv6 = srcIp.size == 16 && dstIp.size == 16
            val ipHdrLen = if (isIpv6) 40 else 20
            val tcpLen = 20 + payload.size
            val totalLen = ipHdrLen + tcpLen
            val buf = ByteBuffer.allocate(totalLen)
            if (isIpv6) {
                writeIpv6Header(buf, tcpLen, PROTO_TCP, srcIp, dstIp)
            } else {
                writeIpv4Header(buf, totalLen, PROTO_TCP, srcIp, dstIp)
            }
            buf.putShort(srcPort.toShort())
            buf.putShort(dstPort.toShort())
            buf.putInt(seq.toInt())
            buf.putInt(ack.toInt())
            buf.put(0x50.toByte()) // 20-byte header
            buf.put(flags.toByte())
            buf.putShort(32768.toShort()) // window
            buf.putShort(0) // checksum placeholder
            buf.putShort(0) // urgent pointer
            buf.put(payload)

            val pkt = buf.array()
            val tcpChecksum = transportChecksum(srcIp, dstIp, PROTO_TCP, pkt, ipHdrLen, tcpLen)
            pkt[ipHdrLen + 16] = ((tcpChecksum ushr 8) and 0xFF).toByte()
            pkt[ipHdrLen + 17] = (tcpChecksum and 0xFF).toByte()
            return pkt
        }

        private fun buildIcmpPortUnreachable(
            origSrcIp: ByteArray,
            origDstIp: ByteArray,
            origPkt: ByteArray,
            origIhl: Int,
            origTotalLen: Int,
        ): ByteArray {
            val quotedLen = (origIhl + 8).coerceAtMost(origTotalLen)
            val icmpLen = 8 + quotedLen
            val totalLen = 20 + icmpLen
            val buf = ByteBuffer.allocate(totalLen)
            writeIpv4Header(buf, totalLen, PROTO_ICMP, origDstIp, origSrcIp)
            buf.put(3.toByte()) // Type 3: Destination Unreachable
            buf.put(3.toByte()) // Code 3: Port Unreachable
            buf.putShort(0) // checksum placeholder
            buf.putInt(0) // unused
            buf.put(origPkt, 0, quotedLen)

            val pkt = buf.array()
            val csum = internetChecksum(pkt, 20, icmpLen)
            pkt[22] = ((csum ushr 8) and 0xFF).toByte()
            pkt[23] = (csum and 0xFF).toByte()
            return pkt
        }

        private fun buildIcmpv6PortUnreachable(
            origSrcIp: ByteArray,
            origDstIp: ByteArray,
            origPkt: ByteArray,
            origTotalLen: Int,
        ): ByteArray {
            // Keep total IPv6 ICMPv6 error packet well below minimum IPv6 MTU (1280 bytes).
            val quotedLen = origTotalLen.coerceAtMost(1200)
            val icmpLen = 8 + quotedLen
            val totalLen = 40 + icmpLen
            val buf = ByteBuffer.allocate(totalLen)
            writeIpv6Header(buf, icmpLen, PROTO_ICMPV6, origDstIp, origSrcIp)
            buf.put(1.toByte()) // Type 1: Destination Unreachable
            buf.put(4.toByte()) // Code 4: Port Unreachable
            buf.putShort(0) // checksum placeholder
            buf.putInt(0) // unused
            buf.put(origPkt, 0, quotedLen)

            val pkt = buf.array()
            var csum = transportChecksum(origDstIp, origSrcIp, PROTO_ICMPV6, pkt, 40, icmpLen)
            if (csum == 0) csum = 0xFFFF
            pkt[42] = ((csum ushr 8) and 0xFF).toByte()
            pkt[43] = (csum and 0xFF).toByte()
            return pkt
        }

        private fun writeIpv4Header(
            buf: ByteBuffer,
            totalLen: Int,
            protocol: Int,
            srcIp: ByteArray,
            dstIp: ByteArray,
        ) {
            val start = buf.position()
            buf.put(0x45.toByte())
            buf.put(0.toByte())
            buf.putShort(totalLen.toShort())
            buf.putShort(0)
            buf.putShort(0x4000.toShort()) // DF
            buf.put(64.toByte()) // TTL
            buf.put(protocol.toByte())
            buf.putShort(0) // header checksum placeholder
            buf.put(srcIp)
            buf.put(dstIp)

            val arr = buf.array()
            val csum = internetChecksum(arr, start, 20)
            arr[start + 10] = ((csum ushr 8) and 0xFF).toByte()
            arr[start + 11] = (csum and 0xFF).toByte()
        }

        private fun writeIpv6Header(
            buf: ByteBuffer,
            payloadLen: Int,
            nextHeader: Int,
            srcIp: ByteArray,
            dstIp: ByteArray,
        ) {
            buf.put(0x60.toByte())
            buf.put(0.toByte())
            buf.put(0.toByte())
            buf.put(0.toByte())
            buf.putShort(payloadLen.toShort())
            buf.put(nextHeader.toByte())
            buf.put(64.toByte()) // Hop Limit
            buf.put(srcIp)
            buf.put(dstIp)
        }

        internal fun transportChecksum(
            srcIp: ByteArray,
            dstIp: ByteArray,
            protocol: Int,
            pkt: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            var sum = 0L
            sum += sum16BitWords(srcIp, 0, srcIp.size)
            sum += sum16BitWords(dstIp, 0, dstIp.size)
            if (srcIp.size == 16) {
                sum += (length ushr 16) and 0xFFFF
                sum += length and 0xFFFF
                sum += protocol and 0xFF
            } else {
                sum += protocol and 0xFF
                sum += length
            }
            sum += sum16BitWords(pkt, offset, length)
            return foldChecksum(sum)
        }

        private fun internetChecksum(data: ByteArray, offset: Int, length: Int): Int {
            return foldChecksum(sum16BitWords(data, offset, length))
        }

        private fun sum16BitWords(data: ByteArray, offset: Int, length: Int): Long {
            var sum = 0L
            var i = 0
            while (i + 1 < length) {
                sum += ((data[offset + i].toInt() and 0xFF) shl 8) or (data[offset + i + 1].toInt() and 0xFF)
                i += 2
            }
            if (i < length) {
                sum += (data[offset + i].toInt() and 0xFF) shl 8
            }
            return sum
        }

        private fun foldChecksum(initial: Long): Int {
            var sum = initial
            while ((sum ushr 16) != 0L) {
                sum = (sum and 0xFFFFL) + (sum ushr 16)
            }
            return (sum.inv() and 0xFFFFL).toInt()
        }
    }
}
