package app.rivo.vpn.net.tools

import app.rivo.vpn.core.model.ConnectionState
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

enum class StageStatus(val chipLabel: String) {
    PASS("PASS"),
    FAIL("FAIL"),
    WARNING("WARNING"),
    NOT_TESTED("NOT TESTED"),
    BLOCKED("BLOCKED"),
}

data class ConfigTestStage(
    val number: Int,
    val label: String,
    val status: StageStatus,
    val detail: String,
    val fixSuggestion: String? = null,
)

data class ConfigTestReport(
    val verdict: String,
    val stages: List<ConfigTestStage>,
)

object ConfigTester {
    /**
     * @param engineFactory builds the engine for this config's protocol
     *        (DNSTT + SSH engine by default, for backward compatibility).
     */
    suspend fun run(
        config: VpnConfig,
        connectionState: ConnectionState,
        engineFactory: () -> VpnEngine,
    ): ConfigTestReport = run(
        config = config,
        connectionState = connectionState,
        engineAvailable = null,
        engineLabel = null,
        engineFactory = engineFactory,
    )

    /**
     * Overload used by the Tools screen. The availability probe and label come
     * before the trailing engine factory so existing call sites and tests
     * (`ConfigTester.run(cfg, state) { engine }`) keep working unchanged.
     * @param engineAvailable reports whether the build can run this protocol
     *        (e.g. the sing-box core binary is packaged for this ABI).
     */
    suspend fun run(
        config: VpnConfig,
        connectionState: ConnectionState,
        engineAvailable: ((VpnProtocol) -> Boolean)?,
        engineLabel: String?,
        engineFactory: () -> VpnEngine,
    ): ConfigTestReport = withContext(Dispatchers.IO) {
        val available: (VpnProtocol) -> Boolean =
            engineAvailable ?: { it == VpnProtocol.DNSTT || it == VpnProtocol.SSH }
        val stages = mutableListOf<ConfigTestStage>()
        var earlierFailed = false

        fun notTestedBecauseEarlierFailed(num: Int, label: String): ConfigTestStage {
            return ConfigTestStage(
                number = num,
                label = label,
                status = StageStatus.NOT_TESTED,
                detail = "Not run — an earlier stage failed",
            )
        }

        // Stage 1: Syntax
        val syntaxOk = config.id.isNotBlank() && config.port in 1..65535
        if (!syntaxOk) {
            stages += ConfigTestStage(
                1, "Syntax", StageStatus.FAIL,
                "Stored configuration structure is malformed",
                "Delete and re-create or re-import the configuration",
            )
            earlierFailed = true
        } else {
            stages += ConfigTestStage(1, "Syntax", StageStatus.PASS, "Stored configuration parses structurally")
        }

        // Stage 2: Required fields
        if (earlierFailed) {
            stages += notTestedBecauseEarlierFailed(2, "Required fields")
        } else {
            val missing = requiredFieldsFor(config)
            if (missing.isNotEmpty()) {
                stages += ConfigTestStage(
                    2, "Required fields", StageStatus.FAIL,
                    "Missing required field(s): ${missing.joinToString(", ")}",
                    if (config.locked) {
                        "Fill in all required fields in the editor"
                    } else {
                        "Fill in all required fields in the ${config.protocol.displayName} editor"
                    },
                )
                earlierFailed = true
            } else {
                stages += ConfigTestStage(2, "Required fields", StageStatus.PASS, "All required fields are present")
            }
        }

        // Stage 3: Format
        val (hostOnly, parsedPort) = when (config.protocol) {
            VpnProtocol.WIREGUARD, VpnProtocol.RAW_JSON ->
                SingBoxConfigBuilder.readinessDomain(config) to SingBoxConfigBuilder.readinessPort(config)
            VpnProtocol.SSH -> {
                val (h, p) = Formatters.parseHostAndOptionalPort(config.host, config.port)
                val explicit = config.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()?.toIntOrNull()
                h to (explicit?.takeIf { it in 1..65535 } ?: p ?: config.port)
            }
            else -> Formatters.parseHostAndOptionalPort(config.host, config.port)
        }
        val rawHasTarget = config.protocol != VpnProtocol.RAW_JSON ||
            SingBoxConfigBuilder.readinessDomain(config) != "1.1.1.1" ||
            config.rawJson.contains("\"1.1.1.1\"")

        if (earlierFailed) {
            stages += notTestedBecauseEarlierFailed(3, "Format")
        } else {
            val formatErrors = mutableListOf<String>()
            if (config.protocol == VpnProtocol.RAW_JSON) {
                formatErrors += ProtocolValidator.rawErrors(config.rawJson)
            } else {
                if (!Formatters.isIpv4Literal(hostOnly) && !Formatters.isIpv6Literal(hostOnly) && !Formatters.isValidHost(hostOnly)) {
                    formatErrors += "Address is not a valid IPv4/IPv6 literal or hostname"
                }
                if (config.protocol == VpnProtocol.DNSTT || config.protocol == VpnProtocol.SSH) {
                    if (parsedPort == null || parsedPort !in 1..65535) {
                        formatErrors += if (config.protocol == VpnProtocol.DNSTT) "DNS port must be 1-65535" else "SSH port must be 1-65535"
                    }
                } else if ((parsedPort ?: config.port) !in 1..65535) {
                    formatErrors += "Port must be 1-65535"
                }
                if (config.protocol == VpnProtocol.DNSTT) {
                    if (!Formatters.isValidDomain(config.nameserver)) {
                        formatErrors += "Nameserver must be a valid domain"
                    }
                    if (!Formatters.isValidHex64(config.publicKey)) {
                        formatErrors += "Public key must be 64 hex digits"
                    }
                }
            }
            if (formatErrors.isNotEmpty()) {
                stages += ConfigTestStage(
                    3, "Format", StageStatus.FAIL,
                    formatErrors.joinToString("; "),
                    "Fix the invalid field format in the configuration",
                )
                earlierFailed = true
            } else {
                stages += ConfigTestStage(
                    3, "Format", StageStatus.PASS,
                    when (config.protocol) {
                        VpnProtocol.DNSTT -> "Host, domain, and 64-hex public key formats are valid"
                        VpnProtocol.RAW_JSON -> "RAW sing-box JSON document is valid"
                        else -> "Address, port and protocol field formats are valid"
                    },
                )
            }
        }

        // Stage 4: Cross-field
        if (earlierFailed) {
            stages += notTestedBecauseEarlierFailed(4, "Cross-field")
        } else {
            val errs = ProtocolValidator.validate(config)
            if (errs.isNotEmpty()) {
                stages += ConfigTestStage(
                    4, "Cross-field", StageStatus.FAIL,
                    errs.joinToString("; "),
                    "Resolve the validation errors before connecting",
                )
                earlierFailed = true
            } else {
                stages += ConfigTestStage(
                    4, "Cross-field", StageStatus.PASS,
                    if (config.locked) {
                        "All fields are mutually consistent"
                    } else {
                        "All ${config.protocol.displayName} fields are mutually consistent"
                    },
                )
            }
        }

        val anyVpnActive = connectionState.status == ConnectionStatus.CONNECTED ||
            connectionState.status == ConnectionStatus.CONNECTING ||
            connectionState.status == ConnectionStatus.RECONNECTING
        val thisConfigConnected = connectionState.status == ConnectionStatus.CONNECTED &&
            connectionState.activeConfigId == config.id

        // Stages 5..9: Network & Engine handshake
        if (earlierFailed) {
            stages += notTestedBecauseEarlierFailed(5, "DNS resolution")
            stages += notTestedBecauseEarlierFailed(6, "Server reachability")
            stages += notTestedBecauseEarlierFailed(7, "Engine initialisation")
            stages += notTestedBecauseEarlierFailed(8, "Handshake")
            stages += notTestedBecauseEarlierFailed(9, "Authentication")
        } else if (anyVpnActive) {
            val blockedDetail = if (thisConfigConnected) {
                "Already connected with this configuration — live network probes skipped to avoid interrupting the tunnel"
            } else {
                "Another VPN session is active — the tester never interrupts it"
            }
            val blockedFix = if (thisConfigConnected) {
                "Disconnect if you want to re-probe from scratch"
            } else {
                "Disconnect the current session, then run the full test"
            }
            stages += ConfigTestStage(5, "DNS resolution", StageStatus.BLOCKED, blockedDetail, blockedFix)
            stages += ConfigTestStage(6, "Server reachability", StageStatus.BLOCKED, blockedDetail, blockedFix)
            stages += ConfigTestStage(7, "Engine initialisation", StageStatus.BLOCKED, blockedDetail, blockedFix)
            stages += ConfigTestStage(8, "Handshake", StageStatus.BLOCKED, blockedDetail, blockedFix)
            stages += ConfigTestStage(9, "Authentication", StageStatus.BLOCKED, blockedDetail, blockedFix)
        } else {
            // Stage 5: DNS resolution
            val resolvedAddress = if (!rawHasTarget) {
                stages += ConfigTestStage(
                    5, "DNS resolution", StageStatus.PASS,
                    "No single direct server declared in RAW config — delegated to core routing",
                )
                hostOnly
            } else if (Formatters.isIpv4Literal(hostOnly) || Formatters.isIpv6Literal(hostOnly)) {
                stages += ConfigTestStage(
                    5, "DNS resolution", StageStatus.PASS,
                    "Host is an IP literal — no resolution needed",
                )
                hostOnly
            } else {
                val addrs = runCatching { InetAddress.getAllByName(hostOnly) }.getOrNull()
                if (addrs.isNullOrEmpty()) {
                    stages += ConfigTestStage(
                        5, "DNS resolution", StageStatus.FAIL,
                        if (config.locked) "Could not resolve host" else "Could not resolve '$hostOnly'",
                        "Check the hostname, or use the server's IP address",
                    )
                    earlierFailed = true
                    null
                } else {
                    val firstIp = addrs.first().hostAddress
                    stages += ConfigTestStage(
                        5, "DNS resolution", StageStatus.PASS,
                        if (config.locked) "DNS resolution succeeded" else "Resolved '$hostOnly' to $firstIp",
                    )
                    firstIp ?: hostOnly
                }
            }

            // Stage 6: Server reachability
            if (earlierFailed || resolvedAddress == null) {
                stages += notTestedBecauseEarlierFailed(6, "Server reachability")
            } else if (!rawHasTarget) {
                stages += ConfigTestStage(
                    6, "Server reachability", StageStatus.WARNING,
                    "RAW config has no single outbound/endpoint target — verifying via engine handshake",
                )
            } else {
                val targetPort = parsedPort ?: config.port
                val isUdpProtocol = config.protocol == VpnProtocol.HYSTERIA2 ||
                    config.protocol == VpnProtocol.TUIC ||
                    config.protocol == VpnProtocol.WIREGUARD ||
                    (config.protocol == VpnProtocol.DNSTT && config.dnsTransport.equals("udp", ignoreCase = true))
                val tcpRtt = runCatching {
                    val start = System.nanoTime()
                    Socket().use { s ->
                        s.connect(InetSocketAddress(resolvedAddress, targetPort), 3_000)
                    }
                    ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                }.getOrNull()
                if (tcpRtt != null) {
                    stages += ConfigTestStage(
                        6, "Server reachability", StageStatus.PASS,
                        "TCP connect succeeded in $tcpRtt ms",
                    )
                } else if (isUdpProtocol) {
                    stages += ConfigTestStage(
                        6, "Server reachability", StageStatus.WARNING,
                        if (config.locked) {
                            "UDP-based transport does not require TCP connect — verifying via engine handshake"
                        } else {
                            "UDP-based ${config.protocol.displayName} does not require TCP connect — verifying via engine handshake"
                        },
                    )
                } else {
                    stages += ConfigTestStage(
                        6, "Server reachability", StageStatus.FAIL,
                        if (config.locked) {
                            "TCP connect timed out or was refused"
                        } else {
                            "TCP connect to $resolvedAddress:$targetPort timed out or was refused"
                        },
                        if (config.locked) {
                            "Confirm the server is online and no firewall blocks it"
                        } else {
                            "Confirm the server is online, port $targetPort is open, and no firewall blocks it"
                        },
                    )
                    earlierFailed = true
                }
            }

            // Stage 7: Engine initialisation
            val engine: VpnEngine? = if (earlierFailed) {
                stages += notTestedBecauseEarlierFailed(7, "Engine initialisation")
                null
            } else if (!available(config.protocol)) {
                stages += ConfigTestStage(
                    7, "Engine initialisation", StageStatus.FAIL,
                    if (config.locked) {
                        "No engine is bundled in this build for this configuration"
                    } else {
                        "No engine for ${config.protocol.displayName} is bundled in this build"
                    },
                    "Use a protocol with a bundled engine (see About → Supported protocols)",
                )
                earlierFailed = true
                null
            } else {
                val e = runCatching { engineFactory() }.getOrNull()
                // A locked file gets no engine name either: "DNSTT + SSH engine"
                // and "sing-box core" both say what the lock exists to hide.
                val label = engineLabel ?: if (config.locked) {
                    "Bundled engine"
                } else {
                    when (config.protocol.coreEngine) {
                        app.rivo.vpn.core.model.VpnCoreEngine.DNSTT_SSH -> "DNSTT + SSH engine"
                        app.rivo.vpn.core.model.VpnCoreEngine.SSH_ONLY -> "SSH engine"
                        app.rivo.vpn.core.model.VpnCoreEngine.SING_BOX -> "sing-box core"
                    }
                }
                if (e == null) {
                    stages += ConfigTestStage(
                        7, "Engine initialisation", StageStatus.FAIL,
                        if (config.locked) {
                        "No engine is bundled in this build for this configuration"
                    } else {
                        "No engine for ${config.protocol.displayName} is bundled in this build"
                    },
                        "Use a protocol with a bundled engine (see About → Supported protocols)",
                    )
                    earlierFailed = true
                    null
                } else {
                    stages += ConfigTestStage(
                        7, "Engine initialisation", StageStatus.PASS,
                        "$label initialized",
                    )
                    e
                }
            }

            // Stage 8 & 9: Handshake & Authentication
            if (earlierFailed || engine == null) {
                stages += notTestedBecauseEarlierFailed(8, "Handshake")
                stages += notTestedBecauseEarlierFailed(9, "Authentication")
            } else {
                val connectResult = try {
                    engine.connect(config, timeoutOverrideMs = 12_000)
                } finally {
                    engine.disconnect()
                }
                when (connectResult) {
                    is EngineConnectResult.Success -> {
                        stages += ConfigTestStage(
                            8, "Handshake", StageStatus.PASS,
                            "Engine handshake completed in ${connectResult.handshakeMs} ms",
                        )
                        stages += ConfigTestStage(
                            9, "Authentication", StageStatus.PASS,
                            when (config.protocol) {
                                VpnProtocol.DNSTT, VpnProtocol.SSH ->
                                    "SSH session authenticated successfully"
                                VpnProtocol.WIREGUARD ->
                                    "WireGuard handshake completed (peer accepted the key)"
                                else ->
                                    if (config.locked) {
                                        "Session established through the core"
                                    } else {
                                        "${config.protocol.displayName} session established through the core"
                                    }
                            },
                        )
                    }
                    is EngineConnectResult.Failure -> {
                        val safeFailure = if (config.locked) {
                            Redactor.redactForLocked(
                                connectResult.message,
                                config,
                                listOfNotNull(resolvedAddress),
                            )
                        } else {
                            connectResult.message
                        }
                        stages += ConfigTestStage(
                            8, "Handshake", StageStatus.FAIL,
                            safeFailure,
                            "Check configuration or server availability",
                        )
                        stages += ConfigTestStage(
                            9, "Authentication", StageStatus.NOT_TESTED,
                            "Not reached — the handshake failed first",
                        )
                        earlierFailed = true
                    }
                }
            }
        }

        // Stage 10: Tunnel establishment
        if (earlierFailed) {
            stages += notTestedBecauseEarlierFailed(10, "Tunnel establishment")
        } else if (thisConfigConnected) {
            stages += ConfigTestStage(
                10, "Tunnel establishment", StageStatus.PASS,
                "This configuration is connected right now",
            )
        } else {
            stages += ConfigTestStage(
                10, "Tunnel establishment", StageStatus.NOT_TESTED,
                "The tester does not take over the device VPN slot",
                "Connect from the Home screen — a successful connect proves this stage",
            )
        }

        // Stage 11: Traffic forwarding
        if (earlierFailed) {
            stages += notTestedBecauseEarlierFailed(11, "Traffic forwarding")
        } else if (thisConfigConnected) {
            val totalBytes = connectionState.bytesDown + connectionState.bytesUp
            if (totalBytes > 0L) {
                stages += ConfigTestStage(
                    11, "Traffic forwarding", StageStatus.PASS,
                    "Live session counters show $totalBytes bytes transferred through the tunnel",
                )
            } else {
                stages += ConfigTestStage(
                    11, "Traffic forwarding", StageStatus.WARNING,
                    "Tunnel is up but no traffic has been counted yet",
                    "Open an app or web page, then re-run",
                )
            }
        } else {
            stages += ConfigTestStage(
                11, "Traffic forwarding", StageStatus.NOT_TESTED,
                "Requires an active tunnel with live counters",
                "Connect, generate some traffic, then re-run while connected",
            )
        }

        val verdict = computeVerdict(stages)
        ConfigTestReport(verdict = verdict, stages = stages)
    }

    /** Required fields per protocol, used by the "Required fields" stage. */
    fun requiredFieldsFor(config: VpnConfig): List<String> {
        val missing = mutableListOf<String>()
        if (config.name.isBlank()) missing += "Remarks"
        if (config.protocol != VpnProtocol.RAW_JSON) {
            val hasEndpoint = config.protocol == VpnProtocol.WIREGUARD && config.endpoint.isNotBlank()
            if (config.host.isBlank() && !hasEndpoint) {
                missing += if (config.protocol == VpnProtocol.DNSTT) "DNS address" else "Address"
            }
        }
        when (config.protocol) {
            VpnProtocol.DNSTT -> {
                if (config.nameserver.isBlank()) missing += "Nameserver"
                if (config.publicKey.isBlank()) missing += "Public key"
                if (config.username.isBlank()) missing += "Username"
                if (config.password.isBlank() && config.privateKey.isBlank()) {
                    missing += "Password or private key"
                }
            }
            VpnProtocol.SSH -> {
                if (config.username.isBlank()) missing += "Username"
                if (config.password.isBlank() && config.privateKey.isBlank()) {
                    missing += "Password or private key"
                }
            }
            else -> missing += ProtocolValidator.validateSingBoxProtocol(config)
                .map { it.substringBefore(" must") }
        }
        return missing
    }

    fun computeVerdict(stages: List<ConfigTestStage>): String {
        val firstFail = stages.firstOrNull { it.status == StageStatus.FAIL }
        if (firstFail != null) {
            return "FAIL — ${firstFail.label}: ${firstFail.detail}"
        }
        val unrunCount = stages.count {
            it.status == StageStatus.NOT_TESTED || it.status == StageStatus.BLOCKED
        }
        val warnCount = stages.count { it.status == StageStatus.WARNING }
        return when {
            unrunCount > 0 -> {
                val warnSuffix = if (warnCount > 0) " and $warnCount warning(s)" else ""
                "PARTIAL — $unrunCount stage(s) not fully verified (not tested or blocked)$warnSuffix"
            }
            warnCount > 0 -> "PASS with $warnCount warning(s)"
            else -> "PASS — all stages executed successfully"
        }
    }
}
