package app.rivo.vpn.net.tools

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.engine.EngineValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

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
            val validationErrors = EngineValidator.validate(cfg)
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

            val (hostPart, portPart) = Formatters.parseHostAndOptionalPort(cfg.host, cfg.port)
            val probePort = portPart ?: cfg.port
            val rtts = mutableListOf<Long>()
            repeat(3) {
                val rtt = probeTcpOnce(hostPart, probePort, 2_000)
                if (rtt != null) rtts += rtt
            }
            if (rtts.isEmpty()) {
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = false,
                    medianLatencyMs = null,
                    reason = if (cfg.locked) {
                        "Unreachable (TCP connect failed)"
                    } else {
                        "Unreachable ($hostPart:$probePort TCP connect failed)"
                    },
                )
            } else {
                rtts.sort()
                val median = rtts[rtts.size / 2]
                evaluations += BestCandidateEvaluation(
                    config = cfg,
                    passed = true,
                    medianLatencyMs = median,
                    reason = "Eligible · median TCP latency $median ms (${rtts.size}/3 probes)",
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
