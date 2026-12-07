package app.rivo.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import app.rivo.vpn.ui.components.RivoButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import app.rivo.vpn.ui.components.RivoFilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.net.tools.ConfigTestReport
import app.rivo.vpn.net.tools.ConfigTestStage
import app.rivo.vpn.net.tools.ConfigTester
import app.rivo.vpn.net.tools.DiagnosticCheckItem
import app.rivo.vpn.net.tools.DnsLookupResult
import app.rivo.vpn.net.tools.HostCheckResult
import app.rivo.vpn.net.tools.IpLookupResult
import app.rivo.vpn.net.tools.JsonValidationResult
import app.rivo.vpn.net.tools.JsonValidator
import app.rivo.vpn.net.tools.NetworkTools
import app.rivo.vpn.net.tools.PingResult
import app.rivo.vpn.net.tools.PortCheckItem
import app.rivo.vpn.net.tools.SpeedTestResult
import app.rivo.vpn.net.tools.StageStatus
import app.rivo.vpn.net.tools.TlsInspectionResult
import app.rivo.vpn.net.tools.TracerouteHop
import app.rivo.vpn.ui.components.DetailRow
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun ToolDetailScreen(
    toolId: String,
    graph: AppGraph,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val descriptor = remember(toolId) {
        RIVO_TOOLS.firstOrNull { it.id == toolId } ?: RIVO_TOOLS.first()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            // Keyboard: the inner scroll column must end above the keyboard, not
            // above the navigation bar, or the last field can never be reached.
            .imePadding(),
    ) {
        RivoTopBar(
            title = descriptor.title,
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (toolId) {
                "ip" -> IpLookupTool()
                "ping" -> PingTool()
                "speed" -> SpeedTestTool()
                "host" -> HostCheckerTool()
                "dns" -> DnsLookupTool()
                "port" -> PortCheckerTool()
                "tls" -> TlsCheckerTool()
                "traceroute" -> TracerouteTool()
                "netinfo" -> NetworkInfoTool()
                "diagnostics" -> DiagnosticsTool(graph)
                "tester" -> ConfigTesterTool(graph)
                "json" -> JsonValidatorTool()
                else -> IpLookupTool()
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ToolActionButton(
    text: String,
    running: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RivoButton(
        onClick = onClick,
        enabled = !running,
        colors = ButtonDefaults.buttonColors(
            containerColor = RivoColors.PrimaryPurple,
            disabledContainerColor = RivoColors.PrimaryPurple.copy(alpha = 0.65f),
        ),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(vertical = 13.dp, horizontal = 18.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        if (running) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text = text, color = Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ToolErrorLine(message: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Error,
            contentDescription = "Error",
            tint = RivoColors.Error,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = message,
            color = RivoColors.Error,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun IpLookupTool() {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<IpLookupResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Public IP visible on this connection.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    ToolActionButton(
        text = "Look up public IP",
        running = running,
        onClick = {
            running = true
            error = null
            scope.launch {
                NetworkTools.lookupPublicIp().fold(
                    onSuccess = { result = it },
                    onFailure = { error = it.message ?: "Lookup failed" },
                )
                running = false
            }
        },
    )

    result?.let { r ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = r.ip,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = RivoColors.PrimaryPurpleDark,
            )
            if (!r.country.isNullOrBlank() || !r.city.isNullOrBlank() || !r.isp.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                r.country?.let {
                    HorizontalDivider(color = RivoColors.Hairline)
                    DetailRow("Country", it)
                }
                r.city?.let {
                    HorizontalDivider(color = RivoColors.Hairline)
                    DetailRow("City", it)
                }
                r.isp?.let {
                    HorizontalDivider(color = RivoColors.Hairline)
                    DetailRow("ISP", it)
                }
            }
        }
    }

    error?.let {
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(it)
        }
    }
}

@Composable
private fun PingTool() {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("1.1.1.1") }
    var portText by remember { mutableStateOf("443") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PingResult?>(null) }

    Text(
        text = "Measures TCP connect latency.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = host,
        onValueChange = { host = it },
        label = { Text("Host") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = portText,
        onValueChange = { portText = it.filter { c -> c.isDigit() } },
        label = { Text("Port") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    ToolActionButton(
        text = "Ping 4 times",
        running = running,
        onClick = {
            val port = (portText.toIntOrNull() ?: 443).coerceIn(1, 65535)
            running = true
            scope.launch {
                result = NetworkTools.pingTcp(host, port, count = 4, timeoutMs = 2000)
                running = false
            }
        },
    )

    result?.let { r ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            if (r.error != null) {
                ToolErrorLine(r.error)
            } else {
                DetailRow("Transmitted / received", "${r.transmitted} / ${r.received}")
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow("Min latency", r.minMs?.let { "$it ms" } ?: "—")
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow("Avg latency", r.avgMs?.let { "$it ms" } ?: "—", valueColor = RivoColors.PrimaryPurpleDark)
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow("Max latency", r.maxMs?.let { "$it ms" } ?: "—")
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow(
                    "Loss",
                    "${r.lossPercent}%",
                    valueColor = if (r.lossPercent > 0) RivoColors.Error else RivoColors.Success,
                )
                HorizontalDivider(color = RivoColors.Hairline)
                Spacer(modifier = Modifier.height(8.dp))
                val attemptLine = r.attempts.joinToString(", ") { att ->
                    att.latencyMs?.let { "$it ms" } ?: "timeout"
                }
                Text(
                    text = "Attempts: $attemptLine",
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                )
            }
        }
    }
}

@Composable
private fun SpeedTestTool() {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Measures throughput via Cloudflare.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RivoButton(
            onClick = {
                running = true
                error = null
                scope.launch {
                    NetworkTools.speedTestDownload().fold(
                        onSuccess = { r -> resultText = formatSpeedResult(r) },
                        onFailure = { error = it.message ?: "Download test failed" },
                    )
                    running = false
                }
            },
            enabled = !running,
            colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text("Test download", color = Color.White, fontWeight = FontWeight.Bold)
        }
        RivoButton(
            onClick = {
                running = true
                error = null
                scope.launch {
                    NetworkTools.speedTestUpload().fold(
                        onSuccess = { r -> resultText = formatSpeedResult(r) },
                        onFailure = { error = it.message ?: "Upload test failed" },
                    )
                    running = false
                }
            },
            enabled = !running,
            colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text("Test upload", color = Color.White, fontWeight = FontWeight.Bold)
        }
    }

    if (running) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = RivoColors.PrimaryPurple)
            Text("Measuring — this can take up to 25 seconds…", fontSize = 13.sp, color = RivoColors.SecondaryText)
        }
    }

    resultText?.let { line ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            Text(text = line, fontWeight = FontWeight.Bold, color = RivoColors.PrimaryPurpleDark, fontSize = 15.sp)
        }
    }
    error?.let { err ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(err)
        }
    }
}

private fun formatSpeedResult(r: SpeedTestResult): String {
    val label = if (r.isDownload) "Download" else "Upload"
    return String.format(
        Locale.US,
        "%s: %.1f Mbps (%.1f MB in %d ms)",
        label,
        r.mbps,
        r.megabytes,
        r.durationMs,
    )
}

@Composable
private fun HostCheckerTool() {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<HostCheckResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Resolves hostname and reverse DNS.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text("Hostname or IP (e.g. example.com)") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    ToolActionButton(
        text = "Check host",
        running = running,
        onClick = {
            running = true
            error = null
            result = null
            scope.launch {
                NetworkTools.checkHost(query).fold(
                    onSuccess = { result = it },
                    onFailure = { error = it.message ?: "Resolution failed" },
                )
                running = false
            }
        },
    )

    result?.let { r ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            r.addresses.forEachIndexed { idx, addr ->
                if (idx > 0) HorizontalDivider(color = RivoColors.Hairline)
                DetailRow("Addresses", addr)
            }
            r.reverseDns?.let { rev ->
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow("Reverse DNS", rev)
            }
        }
    }
    error?.let {
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(it)
        }
    }
}

@Composable
private fun DnsLookupTool() {
    val scope = rememberCoroutineScope()
    var hostname by remember { mutableStateOf("") }
    var resolver by remember { mutableStateOf("1.1.1.1") }
    var recordType by remember { mutableStateOf("A") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<DnsLookupResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Queries a DNS resolver directly.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = hostname,
        onValueChange = { hostname = it },
        label = { Text("Hostname (e.g. example.com)") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = resolver,
        onValueChange = { resolver = it },
        label = { Text("Resolver (IP)") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf("A", "AAAA", "MX", "NS", "TXT", "CNAME").forEach { type ->
            RivoFilterChip(
                selected = recordType == type,
                onClick = { recordType = type },
                label = { Text(type, fontSize = 11.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = RivoColors.SoftPurple,
                    selectedLabelColor = RivoColors.PrimaryPurpleDark,
                ),
            )
        }
    }

    ToolActionButton(
        text = "Look up",
        running = running,
        onClick = {
            running = true
            error = null
            result = null
            scope.launch {
                NetworkTools.dnsLookup(hostname, resolver, recordType).fold(
                    onSuccess = { result = it },
                    onFailure = { error = it.message ?: "DNS lookup failed" },
                )
                running = false
            }
        },
    )

    result?.let { r ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            if (r.records.isEmpty()) {
                if (r.rcode == 0) {
                    Text(
                        text = "NOERROR — no records of this type (${r.rcodeLabel})",
                        fontSize = 13.sp,
                        color = RivoColors.SecondaryText,
                    )
                } else {
                    ToolErrorLine("DNS query returned ${r.rcodeLabel}")
                }
            } else {
                r.records.forEachIndexed { idx, rec ->
                    if (idx > 0) HorizontalDivider(color = RivoColors.Hairline)
                    DetailRow("${rec.type}  ·  TTL ${rec.ttl}s", rec.value)
                }
            }
            HorizontalDivider(color = RivoColors.Hairline)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Answered by ${r.server} in ${r.elapsedMs} ms",
                fontSize = 11.sp,
                color = RivoColors.SecondaryText,
            )
        }
    }

    error?.let {
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(it)
        }
    }
}

@Composable
private fun PortCheckerTool() {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var portsText by remember { mutableStateOf("22, 80, 443, 8080, 8443") }
    var running by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<PortCheckItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Tests TCP port reachability.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = host,
        onValueChange = { host = it },
        label = { Text("Host") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = portsText,
        onValueChange = { portsText = it },
        label = { Text("Ports (comma-separated)") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    ToolActionButton(
        text = "Check ports",
        running = running,
        onClick = {
            val ports = NetworkTools.parsePorts(portsText)
            if (ports.isEmpty()) {
                error = "Enter at least one valid port (1–65535)"
                return@ToolActionButton
            }
            running = true
            error = null
            results = null
            scope.launch {
                NetworkTools.checkPorts(host, ports).fold(
                    onSuccess = { results = it },
                    onFailure = { error = it.message ?: "Port check failed" },
                )
                running = false
            }
        },
    )

    results?.let { list ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            list.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = RivoColors.Hairline)
                DetailRow(
                    label = "Port ${item.port}",
                    value = if (item.open) "OPEN — ${item.latencyMs} ms" else "closed / filtered",
                    valueColor = if (item.open) RivoColors.Success else RivoColors.SecondaryText,
                )
            }
        }
    }
    error?.let {
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(it)
        }
    }
}

@Composable
private fun TlsCheckerTool() {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf("443") }
    var sni by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TlsInspectionResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Inspects TLS certificate chain.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = host,
        onValueChange = { host = it },
        label = { Text("Host") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = portText,
        onValueChange = { portText = it.filter { c -> c.isDigit() } },
        label = { Text("Port") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = sni,
        onValueChange = { sni = it },
        label = { Text("SNI override (optional)") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    ToolActionButton(
        text = "Inspect TLS",
        running = running,
        onClick = {
            val port = (portText.toIntOrNull() ?: 443).coerceIn(1, 65535)
            running = true
            error = null
            result = null
            scope.launch {
                NetworkTools.inspectTls(host, port, sni).fold(
                    onSuccess = { result = it },
                    onFailure = { error = it.message ?: "TLS inspection failed" },
                )
                running = false
            }
        },
    )

    result?.let { r ->
        val expiryWarning = r.daysUntilExpiry < 14
        val expiryColor = if (expiryWarning) RivoColors.Warning else RivoColors.PrimaryText
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            DetailRow("Protocol", r.protocol)
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow("Cipher suite", r.cipherSuite)
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow("Subject", r.subject)
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow("Issuer", r.issuer)
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow("Valid from", r.validFrom)
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow("Valid to", r.validTo, valueColor = expiryColor)
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow("Days until expiry", "${r.daysUntilExpiry} days", valueColor = expiryColor)
            if (r.sans.isNotEmpty()) {
                HorizontalDivider(color = RivoColors.Hairline)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Subject alt names (first 6):",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RivoColors.SecondaryText,
                )
                Spacer(modifier = Modifier.height(4.dp))
                r.sans.forEach { san ->
                    Text(text = "• $san", fontSize = 12.sp, color = RivoColors.PrimaryText)
                }
            }
        }
    }
    error?.let {
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(it)
        }
    }
}

@Composable
private fun TracerouteTool() {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var hops by remember { mutableStateOf<List<TracerouteHop>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Traces network hops to a host.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = host,
        onValueChange = { host = it },
        label = { Text("Host (e.g. 1.1.1.1 or example.com)") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    ToolActionButton(
        text = "Trace route",
        running = running,
        onClick = {
            running = true
            error = null
            hops = null
            scope.launch {
                NetworkTools.traceroute(host).fold(
                    onSuccess = { hops = it },
                    onFailure = { error = it.message ?: "Traceroute failed" },
                )
                running = false
            }
        },
    )

    hops?.let { list ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            list.forEachIndexed { idx, hop ->
                if (idx > 0) HorizontalDivider(color = RivoColors.Hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = String.format(Locale.US, "%2d", hop.ttl),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = RivoColors.SecondaryText,
                        modifier = Modifier.width(28.dp),
                    )
                    Text(
                        text = hop.address ?: "* * *  (timeout)",
                        fontSize = 13.sp,
                        fontWeight = if (hop.reachedDestination) FontWeight.Bold else FontWeight.Medium,
                        color = when {
                            hop.reachedDestination -> RivoColors.Success
                            hop.address == null -> RivoColors.SecondaryText
                            else -> RivoColors.PrimaryText
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (hop.rttMs != null) {
                        Text(
                            text = String.format(Locale.US, "%.1f ms", hop.rttMs),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hop.reachedDestination) RivoColors.Success else RivoColors.PrimaryText,
                        )
                    }
                }
            }
        }
    }
    error?.let {
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            ToolErrorLine(it)
        }
    }
}

@Composable
private fun NetworkInfoTool() {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(NetworkTools.getNetworkInfo(context)) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Active network link details.",
            style = MaterialTheme.typography.bodySmall,
            color = RivoColors.SecondaryText,
            modifier = Modifier.weight(1f),
        )
        RivoIconButton(onClick = { snapshot = NetworkTools.getNetworkInfo(context) }) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Refresh network info",
                tint = RivoColors.PrimaryPurple,
            )
        }
    }

    GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
        DetailRow("Transport", snapshot.transport)
        HorizontalDivider(color = RivoColors.Hairline)
        DetailRow("Metered", if (snapshot.metered) "Yes" else "No")
        HorizontalDivider(color = RivoColors.Hairline)
        DetailRow("Link downstream", snapshot.downstreamMbps)
        HorizontalDivider(color = RivoColors.Hairline)
        DetailRow("Link upstream", snapshot.upstreamMbps)
        HorizontalDivider(color = RivoColors.Hairline)
        DetailRow(
            "IPv4 addresses",
            if (snapshot.ipv4Addresses.isEmpty()) "None found" else snapshot.ipv4Addresses.joinToString(", "),
        )
    }
}

@Composable
private fun DiagnosticsTool(graph: AppGraph) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())

    val selected = remember(configs, settings.activeConfigId) {
        if (!settings.activeConfigId.isNullOrBlank()) {
            configs.firstOrNull { it.id == settings.activeConfigId }
        } else null
    } ?: configs.maxByOrNull { it.updatedAt }

    var running by remember { mutableStateOf(false) }
    var checks by remember { mutableStateOf<List<DiagnosticCheckItem>>(emptyList()) }

    Text(
        text = "Checks network, DNS, VPN & engine.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    ToolActionButton(
        text = if (running) "Probing…" else "Run diagnostics",
        running = running,
        onClick = {
            running = true
            scope.launch {
                val resolved = when (val r = selected?.let { graph.resolveSshProxyForConnect(it) }) {
                    is app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Resolved -> r.config
                    is app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Unresolvable -> {
                        checks = listOf(
                            app.rivo.vpn.net.tools.DiagnosticCheckItem(
                                name = "Upstream proxy",
                                passed = false,
                                detail = r.message,
                            ),
                        )
                        running = false
                        return@launch
                    }
                    else -> selected
                }
                checks = NetworkTools.runDiagnostics(context, resolved) { graph.createVpnEngine(resolved) }
                running = false
            }
        },
    )

    checks.forEach { check ->
        GlassCard(cornerRadius = 18.dp, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = if (check.passed) Icons.Filled.CheckCircle else Icons.Filled.Error,
                    contentDescription = null,
                    tint = if (check.passed) RivoColors.Success else RivoColors.Error,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = check.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = RivoColors.PrimaryText,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = check.detail,
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigTesterTool(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val configs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val connState by graph.connectionStateHolder.state.collectAsStateWithLifecycle()

    var selectedConfig by remember(configs) { mutableStateOf<VpnConfig?>(configs.firstOrNull()) }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<ConfigTestReport?>(null) }

    Text(
        text = "Runs 11 checks on a saved config.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    if (configs.isEmpty()) {
        GlassCard(cornerRadius = 18.dp, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "No saved configurations yet.",
                fontSize = 13.sp,
                color = RivoColors.SecondaryText,
            )
        }
        return
    }

    GlassCard(cornerRadius = 20.dp, contentPadding = PaddingValues(10.dp), modifier = Modifier.fillMaxWidth()) {
        configs.forEachIndexed { idx, cfg ->
            val isSelected = selectedConfig?.id == cfg.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) RivoColors.SoftPurple else Color.Transparent)
                    .clickable {
                        selectedConfig = cfg
                        report = null
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = cfg.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = RivoColors.PrimaryText,
                        )
                        if (cfg.locked) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Locked",
                                tint = RivoColors.SecondaryText,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Text(
                        // A locked config must not be labelled with its protocol.
                        text = if (cfg.locked) {
                            "Locked file"
                        } else {
                            "${cfg.protocol.displayName} · ${cfg.safeSummary}"
                        },
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Selected",
                        tint = RivoColors.PrimaryPurple,
                    )
                }
            }
            if (idx < configs.lastIndex) {
                HorizontalDivider(color = RivoColors.Hairline)
            }
        }
    }

    ToolActionButton(
        text = if (running) "Testing…" else "Run full test",
        running = running,
        onClick = {
            val target = selectedConfig ?: return@ToolActionButton
            running = true
            scope.launch {
                val resolution = graph.resolveSshProxyForConnect(target)
                if (resolution is app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Unresolvable) {
                    report = ConfigTestReport(
                        verdict = "Upstream proxy missing or invalid",
                        stages = listOf(
                            ConfigTestStage(
                                number = 1,
                                label = "Upstream proxy",
                                status = StageStatus.FAIL,
                                detail = resolution.message,
                                fixSuggestion = "Open the SSH configuration and select a proxy in the Proxy Manager",
                            ),
                        ),
                    )
                    running = false
                    return@launch
                }
                val effective = (resolution as? app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Resolved)?.config ?: target
                report = ConfigTester.run(
                    config = effective,
                    connectionState = connState,
                    engineAvailable = { protocol -> graph.hasEngineFor(protocol) },
                    engineLabel = null,
                    engineFactory = { graph.createVpnEngine(effective) },
                )
                running = false
            }
        },
    )

    report?.let { rep ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = rep.verdict,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = RivoColors.PrimaryText,
            )
            Spacer(modifier = Modifier.height(10.dp))
            rep.stages.forEachIndexed { idx, stage ->
                if (idx > 0) HorizontalDivider(color = RivoColors.Hairline)
                val chipColor = when (stage.status) {
                    StageStatus.PASS -> RivoColors.Success
                    StageStatus.FAIL -> RivoColors.Error
                    StageStatus.WARNING -> RivoColors.Warning
                    StageStatus.NOT_TESTED -> RivoColors.SecondaryText
                    StageStatus.BLOCKED -> RivoColors.PrimaryPurple
                }
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(chipColor.copy(alpha = 0.15f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = stage.status.chipLabel,
                                color = chipColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                            )
                        }
                        Text(
                            text = "${stage.number}. ${stage.label}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = RivoColors.PrimaryText,
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = stage.detail,
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                    if (!stage.fixSuggestion.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Fix: ${stage.fixSuggestion}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = RivoColors.PrimaryPurpleDark,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JsonValidatorTool() {
    var input by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<JsonValidationResult?>(null) }

    Text(
        text = "Validates JSON syntax and position.",
        style = MaterialTheme.typography.bodySmall,
        color = RivoColors.SecondaryText,
    )

    OutlinedTextField(
        value = input,
        onValueChange = {
            input = it
            result = null
        },
        label = { Text("JSON document") },
        minLines = 6,
        maxLines = 14,
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = RivoColors.PrimaryPurple,
            unfocusedBorderColor = RivoColors.Border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("json_validator_input"),
    )

    ToolActionButton(
        text = "Validate JSON",
        running = false,
        onClick = { result = JsonValidator.validate(input) },
        modifier = Modifier.testTag("json_validator_button"),
    )

    result?.let { res ->
        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            when (res) {
                is JsonValidationResult.Valid -> {
                    Text(
                        text = "Valid JSON — ${res.compactLength} chars when compact.\n\n${res.prettyPrinted}",
                        color = RivoColors.Success,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                }
                is JsonValidationResult.Invalid -> {
                    Text(
                        text = "Invalid JSON (line ${res.line}, column ${res.column}, offset ${res.offset})\n${res.message}",
                        color = RivoColors.Error,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}
