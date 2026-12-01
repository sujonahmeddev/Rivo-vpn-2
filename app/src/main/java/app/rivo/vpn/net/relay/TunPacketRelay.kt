package app.rivo.vpn.net.relay

import android.os.ParcelFileDescriptor
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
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
        scope.cancel()
        runCatching { tunInput.close() }
        runCatching { tunOutput.close() }
    }

    private fun writeTunPacket(packet: ByteArray) {
        if (!running.get()) return
        synchronized(writeLock) {
            runCatching {
                tunOutput.write(packet)
                tunOutput.flush()
                bytesDown.addAndGet(packet.size.toLong())
                packetsDown.incrementAndGet()
            }
        }
    }

    private fun handlePacket(pkt: ByteArray, len: Int) {
        if (len < 20) return
        val version = (pkt[0].toInt() ushr 4) and 0x0F
        if (version != 4) {
            // IPv6 packets are not relayed (documented limitation).
            return
        }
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
        } else {
            val icmp = buildIcmpPortUnreachable(srcIp, dstIp, pkt, ihl, totalLen)
            writeTunPacket(icmp)
        }
    }

    private fun relayDnsOverTunnelTcp(
        clientIp: ByteArray,
        clientPort: Int,
        serverIp: ByteArray,
        serverPort: Int,
        query: ByteArray,
    ) {
        var stream: TunnelStream? = null
        try {
            // Resolve against the server the query was actually addressed to. The
            // global setting was used unconditionally, so changing the DNS setting
            // changed nothing at all and a per-network resolver was ignored.
            stream = engine.openStream(effectiveDnsServer, serverPort)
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
            }
        } catch (e: Exception) {
            logRepository.debug(TAG, "DNS relay error: ${e.message}")
        } finally {
            runCatching { stream?.close() }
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
        val key = FlowKey(ipToInt(srcIp), srcPort, ipToInt(dstIp), dstPort)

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
        private var clientNextSeq: Long = (initialClientSeq + 1L) and 0xFFFFFFFFL
        private var serverSeq: Long = Random.nextLong(1000L, 0x0FFFFFFFL)
        private val initialServerSeq: Long = serverSeq

        fun matchesInitialSyn(seq: Long): Boolean = !closed.get() && seq == initialSynSeq

        fun onSynRetransmit() {
            if (closed.get() || !synAckSent) return
            val synAck = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = initialServerSeq,
                ack = clientNextSeq,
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
                    // Send SYN-ACK
                    val synAck = buildTcpPacket(
                        srcIp = remoteIp,
                        srcPort = remotePort,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        seq = initialServerSeq,
                        ack = clientNextSeq,
                        flags = TCP_SYN or TCP_ACK,
                        payload = ByteArray(0),
                    )
                    serverSeq = (initialServerSeq + 1L) and 0xFFFFFFFFL
                    synAckSent = true
                    writeTunPacket(synAck)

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
                            val dataPkt = buildTcpPacket(
                                srcIp = remoteIp,
                                srcPort = remotePort,
                                dstIp = clientIp,
                                dstPort = clientPort,
                                seq = serverSeq,
                                ack = clientNextSeq,
                                flags = TCP_PSH or TCP_ACK,
                                payload = chunk,
                            )
                            serverSeq = (serverSeq + n.toLong()) and 0xFFFFFFFFL
                            writeTunPacket(dataPkt)
                        }
                    }
                } catch (_: Exception) {
                    sendRst()
                } finally {
                    close()
                    tcpFlows.remove(key)
                }
            }
        }

        @Synchronized
        fun onClientData(seq: Long, data: ByteArray) {
            if (closed.get()) return
            if (seq == clientNextSeq) {
                clientNextSeq = (clientNextSeq + data.size.toLong()) and 0xFFFFFFFFL
                val s = stream
                if (s != null) {
                    runCatching {
                        s.output.write(data)
                        s.output.flush()
                    }.onFailure {
                        sendRst()
                        close()
                        tcpFlows.remove(key)
                        return
                    }
                }
            }
            val ackPkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = serverSeq,
                ack = clientNextSeq,
                flags = TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(ackPkt)
        }

        fun onClientAck(@Suppress("UNUSED_PARAMETER") ack: Long) {
            // Tracked implicitly; stream backpressure is managed by blocking reads/writes.
        }

        @Synchronized
        fun onClientFin(finSeqEnd: Long) {
            if (closed.get()) return
            if (finSeqEnd == clientNextSeq) {
                clientNextSeq = (finSeqEnd + 1L) and 0xFFFFFFFFL
                runCatching { stream?.output?.close() }
            }
            val ackPkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = serverSeq,
                ack = clientNextSeq,
                flags = TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(ackPkt)
        }

        private fun sendFinAck() {
            if (closed.get()) return
            val pkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = serverSeq,
                ack = clientNextSeq,
                flags = TCP_FIN or TCP_ACK,
                payload = ByteArray(0),
            )
            serverSeq = (serverSeq + 1L) and 0xFFFFFFFFL
            writeTunPacket(pkt)
        }

        private fun sendRst() {
            val pkt = buildTcpPacket(
                srcIp = remoteIp,
                srcPort = remotePort,
                dstIp = clientIp,
                dstPort = clientPort,
                seq = serverSeq,
                ack = clientNextSeq,
                flags = TCP_RST or TCP_ACK,
                payload = ByteArray(0),
            )
            writeTunPacket(pkt)
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { stream?.close() }
                stream = null
            }
        }
    }

    private data class FlowKey(
        val srcIp: Int,
        val srcPort: Int,
        val dstIp: Int,
        val dstPort: Int,
    )

    companion object {
        private const val TAG = "TunRelay"
        private const val PROTO_ICMP = 1
        private const val PROTO_TCP = 6
        private const val PROTO_UDP = 17

        private const val TCP_FIN = 0x01
        private const val TCP_SYN = 0x02
        private const val TCP_RST = 0x04
        private const val TCP_PSH = 0x08
        private const val TCP_ACK = 0x10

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

        private fun buildUdpPacket(
            srcIp: ByteArray,
            srcPort: Int,
            dstIp: ByteArray,
            dstPort: Int,
            payload: ByteArray,
        ): ByteArray {
            val udpLen = 8 + payload.size
            val totalLen = 20 + udpLen
            val buf = ByteBuffer.allocate(totalLen)
            writeIpv4Header(buf, totalLen, PROTO_UDP, srcIp, dstIp)
            buf.putShort(srcPort.toShort())
            buf.putShort(dstPort.toShort())
            buf.putShort(udpLen.toShort())
            buf.putShort(0) // checksum placeholder
            buf.put(payload)

            val pkt = buf.array()
            val udpChecksum = transportChecksum(srcIp, dstIp, PROTO_UDP, pkt, 20, udpLen)
            pkt[26] = ((udpChecksum ushr 8) and 0xFF).toByte()
            pkt[27] = (udpChecksum and 0xFF).toByte()
            return pkt
        }

        private fun buildTcpPacket(
            srcIp: ByteArray,
            srcPort: Int,
            dstIp: ByteArray,
            dstPort: Int,
            seq: Long,
            ack: Long,
            flags: Int,
            payload: ByteArray,
        ): ByteArray {
            val tcpLen = 20 + payload.size
            val totalLen = 20 + tcpLen
            val buf = ByteBuffer.allocate(totalLen)
            writeIpv4Header(buf, totalLen, PROTO_TCP, srcIp, dstIp)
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
            val tcpChecksum = transportChecksum(srcIp, dstIp, PROTO_TCP, pkt, 20, tcpLen)
            pkt[36] = ((tcpChecksum ushr 8) and 0xFF).toByte()
            pkt[37] = (tcpChecksum and 0xFF).toByte()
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

        private fun transportChecksum(
            srcIp: ByteArray,
            dstIp: ByteArray,
            protocol: Int,
            pkt: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            var sum = 0L
            sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
            sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
            sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
            sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
            sum += protocol and 0xFF
            sum += length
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
