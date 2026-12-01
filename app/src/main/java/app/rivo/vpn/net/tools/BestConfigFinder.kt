package app.rivo.vpn.net.tools

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.random.Random

data class BestCandidateEvaluation(
    val config: VpnConfig,
    val passed: Boolean,
    val medianLatencyMs: Long?,
    val reason: String,
)

data class BestConfigReport(
    val evaluations: List<BestCandidateEvaluation>,
    val winner: BestCandidateEvaluation?,
    val evaluatedAtMs: Long,
    val fromCache: Boolean,
)

class BestConfigFinder {
    private var cachedReport: BestConfigReport? = null
    private var cachedFingerprint: String? = null

    fun invalidateCache() {
        cachedReport = null
        cachedFingerprint = null
    }

    suspend fun evaluate(
        configs: List<VpnConfig>,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): BestConfigReport = withContext(Dispatchers.IO) {
        val fingerprint = configs.joinToString("|") { "${it.id}:${it.updatedAt}:${it.expiresAt}:${it.locked}" }
        val existing = cachedReport
        if (!forceRefresh &&
            existing != null &&
            cachedFingerprint == fingerprint &&
            (nowMs - existing.evaluatedAtMs) < CACHE_TTL_MS
        ) {
            return@withContext existing.copy(fromCache = true)
        }

        val evaluations = mutableListOf<BestCandidateEvaluation>()
        for (cfg in configs) {
            val validationErrors = ProtocolValidator.validate(cfg)
            if (validationErrors.isNotEmpty()) {
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = false,
                    medianLatencyMs = null,
                    reason = "Invalid: ${validationErrors.first()}",
                )
                continue
            }
            if (cfg.isExpired(nowMs)) {
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = false,
                    medianLatencyMs = null,
                    reason = "Expired configuration",
                )
                continue
            }

            val (hostPart, probePort) = resolveTarget(cfg)
            if (cfg.protocol == VpnProtocol.RAW_JSON && hostPart == "1.1.1.1" && cfg.host.isBlank()) {
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = true,
                    medianLatencyMs = null,
                    reason = "Eligible · RAW sing-box configuration",
                )
                continue
            }

            if (cfg.protocol == VpnProtocol.WIREGUARD ||
                cfg.protocol == VpnProtocol.HYSTERIA2 ||
                cfg.protocol == VpnProtocol.TUIC
            ) {
                val resolveMs = probeDnsResolutionOnce(hostPart)
                if (resolveMs == null) {
                    evaluations += BestCandidateEvaluation(
                        config = cfg,
                        passed = false,
                        medianLatencyMs = null,
                        reason = if (cfg.locked) {
                            "Unreachable (host resolution failed)"
                        } else {
                            "Unreachable ($hostPart resolution failed)"
                        },
                    )
                } else {
                    evaluations += BestCandidateEvaluation(
                        config = cfg,
                        passed = true,
                        medianLatencyMs = resolveMs,
                        reason = "Eligible · UDP endpoint resolved ($resolveMs ms)",
                    )
                }
                continue
            }

            val rtts = mutableListOf<Long>()
            val isDnsttUdp = cfg.protocol == VpnProtocol.DNSTT && cfg.dnsTransport.equals("udp", ignoreCase = true)
            repeat(3) {
                val rtt = probeTcpOnce(hostPart, probePort, 2_000)
                    ?: if (isDnsttUdp) probeDnsUdpOnce(hostPart, probePort, 2_000) else null
                if (rtt != null) rtts += rtt
            }
            if (rtts.isEmpty()) {
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = false,
                    medianLatencyMs = null,
                    reason = if (cfg.locked) {
                        "Unreachable (connect probe failed)"
                    } else {
                        "Unreachable ($hostPart:$probePort connect probe failed)"
                    },
                )
            } else {
                rtts.sort()
                val median = rtts[rtts.size / 2]
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = true,
                    medianLatencyMs = median,
                    reason = "Eligible · median latency $median ms (${rtts.size}/3 probes)",
                )
            }
        }

        val sorted = evaluations.sortedWith(
            compareBy<BestCandidateEvaluation> { !it.passed }
                .thenBy { it.medianLatencyMs ?: Long.MAX_VALUE }
                .thenBy { it.config.name.lowercase() }
        )
        val winner = sorted.firstOrNull { it.passed }
        val report = BestConfigReport(
            evaluations = sorted,
            winner = winner,
            evaluatedAtMs = System.currentTimeMillis(),
            fromCache = false,
        )
        cachedReport = report
        cachedFingerprint = fingerprint
        report
    }

    private fun resolveTarget(cfg: VpnConfig): Pair<String, Int> {
        return when (cfg.protocol) {
            VpnProtocol.WIREGUARD, VpnProtocol.RAW_JSON ->
                SingBoxConfigBuilder.readinessDomain(cfg) to SingBoxConfigBuilder.readinessPort(cfg)
            VpnProtocol.SSH -> {
                val (h, p) = Formatters.parseHostAndOptionalPort(cfg.host, cfg.port)
                val explicit = cfg.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()?.toIntOrNull()
                h to (explicit?.takeIf { it in 1..65535 } ?: p ?: cfg.port)
            }
            else -> {
                val (h, p) = Formatters.parseHostAndOptionalPort(cfg.host, cfg.port)
                h to (p ?: cfg.port)
            }
        }
    }

    private fun probeDnsResolutionOnce(host: String): Long? {
        if (Formatters.isIpv4Literal(host) || Formatters.isIpv6Literal(host)) return 1L
        return runCatching {
            val start = System.nanoTime()
            val resolved = InetAddress.getAllByName(host)
            if (resolved.isEmpty()) return null
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        }.getOrNull()
    }

    private fun probeDnsUdpOnce(host: String, port: Int, timeoutMs: Int): Long? {
        return runCatching {
            val addr = InetAddress.getByName(host)
            val txId = Random.nextInt(1, 65535)
            val query = ByteBuffer.allocate(32).apply {
                putShort(txId.toShort())
                putShort(0x0100.toShort())
                putShort(1)
                putShort(0)
                putShort(0)
                putShort(0)
                for (label in listOf("one", "one", "one", "one")) {
                    val b = label.toByteArray(Charsets.UTF_8)
                    put(b.size.toByte())
                    put(b)
                }
                put(0.toByte())
                putShort(1)
                putShort(1)
            }.let { it.array().copyOf(it.position()) }
            val start = System.nanoTime()
            DatagramSocket().use { sock ->
                sock.soTimeout = timeoutMs
                sock.send(DatagramPacket(query, query.size, addr, port))
                val buf = ByteArray(512)
                sock.receive(DatagramPacket(buf, buf.size))
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        }.getOrNull()
    }

    private fun probeTcpOnce(host: String, port: Int, timeoutMs: Int): Long? {
        return runCatching {
            val start = System.nanoTime()
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        }.getOrNull()
    }

    companion object {
        const val CACHE_TTL_MS: Long = 10 * 60 * 1000L
    }
}
