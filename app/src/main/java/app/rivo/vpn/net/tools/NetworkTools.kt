package app.rivo.vpn.net.tools

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.util.ActiveNetworkCompat
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.cert.X509Certificate
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

data class IpLookupResult(
    val ip: String,
    val country: String? = null,
    val city: String? = null,
    val isp: String? = null,
)

data class PingAttempt(val latencyMs: Long?)

data class PingResult(
    val host: String,
    val port: Int,
    val attempts: List<PingAttempt>,
    val transmitted: Int,
    val received: Int,
    val minMs: Long?,
    val avgMs: Long?,
    val maxMs: Long?,
    val lossPercent: Int,
    val error: String? = null,
)

data class SpeedTestResult(
    val isDownload: Boolean,
    val mbps: Double,
    val megabytes: Double,
    val durationMs: Long,
)

data class HostCheckResult(
    val addresses: List<String>,
    val reverseDns: String?,
)

data class DnsRecord(
    val type: String,
    val ttl: Long,
    val value: String,
)

data class DnsLookupResult(
    val server: String,
    val rcode: Int,
    val rcodeLabel: String,
    val elapsedMs: Long,
    val records: List<DnsRecord>,
)

data class PortCheckItem(
    val port: Int,
    val open: Boolean,
    val latencyMs: Long?,
)

data class TlsInspectionResult(
    val protocol: String,
    val cipherSuite: String,
    val subject: String,
    val issuer: String,
    val validFrom: String,
    val validTo: String,
    val daysUntilExpiry: Long,
    val sans: List<String>,
)

data class TracerouteHop(
    val ttl: Int,
    val address: String?,
    val rttMs: Double?,
    val reachedDestination: Boolean,
)

data class NetworkInfoSnapshot(
    val transport: String,
    val metered: Boolean,
    val downstreamMbps: String,
    val upstreamMbps: String,
    val ipv4Addresses: List<String>,
)

data class DiagnosticCheckItem(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

object NetworkTools {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun lookupPublicIp(socketFactory: SocketFactory? = null): Result<IpLookupResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val client = if (socketFactory != null) {
                    httpClient.newBuilder().socketFactory(socketFactory).build()
                } else {
                    httpClient
                }
                val ipReq = Request.Builder().url("https://api.ipify.org").get().build()
                val ip = client.newCall(ipReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("api.ipify.org returned HTTP ${resp.code}")
                    resp.body?.string()?.trim()?.takeIf { it.isNotEmpty() }
                        ?: error("Empty response from api.ipify.org")
                }
                var country: String? = null
                var city: String? = null
                var isp: String? = null
                runCatching {
                    val geoReq = Request.Builder().url("https://ipwho.is/$ip").get().build()
                    client.newCall(geoReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            val obj = JSONObject(body)
                            if (obj.optBoolean("success", true)) {
                                country = obj.optString("country").takeIf { it.isNotBlank() }
                                city = obj.optString("city").takeIf { it.isNotBlank() }
                                val conn = obj.optJSONObject("connection")
                                isp = conn?.optString("isp")?.takeIf { it.isNotBlank() }
                                    ?: obj.optString("org").takeIf { it.isNotBlank() }
                            }
                        }
                    }
                }
                IpLookupResult(ip = ip, country = country, city = city, isp = isp)
            }
        }

    suspend fun lookupPublicIpOnly(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("https://api.ipify.org").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string()?.trim()?.takeIf { it.isNotEmpty() } else null
            }
        }.getOrNull() ?: runCatching {
            val req = Request.Builder().url("https://ipwho.is/").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    JSONObject(resp.body?.string().orEmpty()).optString("ip").takeIf { it.isNotBlank() }
                } else null
            }
        }.getOrNull()
    }

    suspend fun pingTcp(host: String, port: Int, count: Int = 4, timeoutMs: Int = 2000): PingResult =
        withContext(Dispatchers.IO) {
            val resolved = runCatching { InetAddress.getByName(host.trim()) }.getOrElse { e ->
                return@withContext PingResult(
                    host = host,
                    port = port,
                    attempts = emptyList(),
                    transmitted = 0,
                    received = 0,
                    minMs = null,
                    avgMs = null,
                    maxMs = null,
                    lossPercent = 100,
                    error = "Could not resolve '$host': ${e.message ?: "unknown host"}",
                )
            }
            val attempts = mutableListOf<PingAttempt>()
            repeat(count) {
                val rtt = runCatching {
                    val start = System.nanoTime()
                    Socket().use { s ->
                        s.connect(InetSocketAddress(resolved, port), timeoutMs)
                    }
                    ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                }.getOrNull()
                attempts += PingAttempt(rtt)
            }
            val successes = attempts.mapNotNull { it.latencyMs }
            val loss = (((count - successes.size) * 100.0) / count).toInt()
            PingResult(
                host = host,
                port = port,
                attempts = attempts,
                transmitted = count,
                received = successes.size,
                minMs = successes.minOrNull(),
                avgMs = if (successes.isNotEmpty()) successes.sum() / successes.size else null,
                maxMs = successes.maxOrNull(),
                lossPercent = loss,
            )
        }

    suspend fun speedTestDownload(): Result<SpeedTestResult> = withContext(Dispatchers.IO) {
        runCatching {
            val targetBytes = 10_000_000L
            val req = Request.Builder()
                .url("https://speed.cloudflare.com/__down?bytes=$targetBytes")
                .get()
                .build()
            val startNs = System.nanoTime()
            var totalRead = 0L
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} from speed.cloudflare.com")
                val stream = resp.body?.byteStream() ?: error("Empty response body")
                val buf = ByteArray(32 * 1024)
                val deadlineNs = startNs + 25_000_000_000L
                while (System.nanoTime() < deadlineNs) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    totalRead += n
                }
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val mbps = (totalRead * 8.0) / (elapsedMs / 1000.0) / 1_000_000.0
            SpeedTestResult(
                isDownload = true,
                mbps = mbps,
                megabytes = totalRead / 1_000_000.0,
                durationMs = elapsedMs,
            )
        }
    }

    suspend fun speedTestUpload(): Result<SpeedTestResult> = withContext(Dispatchers.IO) {
        runCatching {
            val uploadBytes = 5_000_000
            val payload = ByteArray(uploadBytes) { 0x52 }
            val body = payload.toRequestBody("application/octet-stream".toMediaType())
            val req = Request.Builder()
                .url("https://speed.cloudflare.com/__up")
                .post(body)
                .build()
            val startNs = System.nanoTime()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} from speed.cloudflare.com")
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val mbps = (uploadBytes * 8.0) / (elapsedMs / 1000.0) / 1_000_000.0
            SpeedTestResult(
                isDownload = false,
                mbps = mbps,
                megabytes = uploadBytes / 1_000_000.0,
                durationMs = elapsedMs,
            )
        }
    }

    suspend fun checkHost(query: String): Result<HostCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) error("Enter a hostname or IP address")
            val all = InetAddress.getAllByName(trimmed)
            val addresses = all.mapNotNull { it.hostAddress }.distinct()
            val first = all.firstOrNull()
            val reverse = first?.canonicalHostName?.takeIf { it != first.hostAddress }
            HostCheckResult(addresses = addresses, reverseDns = reverse)
        }
    }

    suspend fun dnsLookup(host: String, resolverIp: String, recordType: String): Result<DnsLookupResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanHost = host.trim().trimEnd('.')
                if (cleanHost.isEmpty()) error("Hostname must not be empty")
                val cleanResolver = resolverIp.trim().ifBlank { "1.1.1.1" }
                val typeCode = when (recordType.uppercase(Locale.US)) {
                    "A" -> 1
                    "NS" -> 2
                    "CNAME" -> 5
                    "MX" -> 15
                    "TXT" -> 16
                    "AAAA" -> 28
                    else -> error("Unsupported record type: $recordType")
                }

                val txId = Random.nextInt(1, 65535)
                val queryBytes = buildDnsQuery(txId, cleanHost, typeCode)
                val resolverAddr = InetAddress.getByName(cleanResolver)

                val startNs = System.nanoTime()
                val responseBytes = DatagramSocket().use { socket ->
                    socket.soTimeout = 4000
                    val outPkt = DatagramPacket(queryBytes, queryBytes.size, resolverAddr, 53)
                    socket.send(outPkt)
                    val respBuf = ByteArray(4096)
                    val inPkt = DatagramPacket(respBuf, respBuf.size)
                    socket.receive(inPkt)
                    respBuf.copyOf(inPkt.length)
                }
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                parseDnsResponse(responseBytes, cleanResolver, elapsedMs)
            }
        }

    private fun buildDnsQuery(txId: Int, domain: String, qType: Int): ByteArray {
        val buf = ByteBuffer.allocate(512)
        buf.putShort(txId.toShort())
        buf.putShort(0x0100.toShort()) // standard query, recursion desired
        buf.putShort(1) // QDCOUNT
        buf.putShort(0) // ANCOUNT
        buf.putShort(0) // NSCOUNT
        buf.putShort(0) // ARCOUNT
        for (label in domain.split('.')) {
            val bytes = label.toByteArray(Charsets.UTF_8)
            buf.put(bytes.size.toByte())
            buf.put(bytes)
        }
        buf.put(0.toByte())
        buf.putShort(qType.toShort())
        buf.putShort(1) // QCLASS IN
        return buf.array().copyOf(buf.position())
    }

    private fun parseDnsResponse(data: ByteArray, server: String, elapsedMs: Long): DnsLookupResult {
        if (data.size < 12) error("Truncated DNS response")
        val flags = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
        val rcode = flags and 0x0F
        val rcodeLabel = when (rcode) {
            0 -> "NOERROR"
            1 -> "FORMERR"
            2 -> "SERVFAIL"
            3 -> "NXDOMAIN"
            4 -> "NOTIMP"
            5 -> "REFUSED"
            else -> "RCODE($rcode)"
        }
        val qdCount = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
        val anCount = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)

        var offset = 12
        repeat(qdCount) {
            offset = skipDnsName(data, offset)
            offset += 4 // QTYPE + QCLASS
        }

        val records = mutableListOf<DnsRecord>()
        repeat(anCount) {
            if (offset >= data.size) return@repeat
            offset = skipDnsName(data, offset)
            if (offset + 10 > data.size) return@repeat
            val rType = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val ttl = (((data[offset + 4].toLong() and 0xFF) shl 24) or
                ((data[offset + 5].toLong() and 0xFF) shl 16) or
                ((data[offset + 6].toLong() and 0xFF) shl 8) or
                (data[offset + 7].toLong() and 0xFF))
            val rdLength = ((data[offset + 8].toInt() and 0xFF) shl 8) or (data[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLength > data.size) return@repeat

            val typeName = when (rType) {
                1 -> "A"
                2 -> "NS"
                5 -> "CNAME"
                15 -> "MX"
                16 -> "TXT"
                28 -> "AAAA"
                else -> "TYPE$rType"
            }

            val value = when (rType) {
                1 -> if (rdLength == 4) {
                    InetAddress.getByAddress(data.copyOfRange(offset, offset + 4)).hostAddress ?: ""
                } else ""
                28 -> if (rdLength == 16) {
                    InetAddress.getByAddress(data.copyOfRange(offset, offset + 16)).hostAddress ?: ""
                } else ""
                2, 5 -> readDnsName(data, offset).first
                15 -> {
                    if (rdLength >= 3) {
                        val pref = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
                        val exchange = readDnsName(data, offset + 2).first
                        "$pref $exchange"
                    } else ""
                }
                16 -> {
                    val sb = StringBuilder()
                    var p = offset
                    val end = offset + rdLength
                    while (p < end) {
                        val txtLen = data[p].toInt() and 0xFF
                        p++
                        if (p + txtLen <= end) {
                            sb.append(String(data, p, txtLen, Charsets.UTF_8))
                            p += txtLen
                        } else break
                    }
                    sb.toString()
                }
                else -> "${rdLength} bytes"
            }
            if (value.isNotEmpty()) {
                records += DnsRecord(type = typeName, ttl = ttl, value = value)
            }
            offset += rdLength
        }

        return DnsLookupResult(
            server = server,
            rcode = rcode,
            rcodeLabel = rcodeLabel,
            elapsedMs = elapsedMs,
            records = records,
        )
    }

    private fun skipDnsName(data: ByteArray, start: Int): Int {
        var idx = start
        while (idx < data.size) {
            val len = data[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) return idx + 2
            idx += 1 + len
        }
        return idx
    }

    private fun readDnsName(data: ByteArray, start: Int, depth: Int = 0): Pair<String, Int> {
        if (depth > 10) return "" to start
        val parts = mutableListOf<String>()
        var idx = start
        var endOffset = -1
        while (idx < data.size) {
            val len = data[idx].toInt() and 0xFF
            if (len == 0) {
                if (endOffset < 0) endOffset = idx + 1
                break
            }
            if ((len and 0xC0) == 0xC0) {
                if (idx + 1 >= data.size) break
                val ptr = ((len and 0x3F) shl 8) or (data[idx + 1].toInt() and 0xFF)
                if (endOffset < 0) endOffset = idx + 2
                val target = readDnsName(data, ptr, depth + 1).first
                if (target.isNotEmpty()) parts += target
                break
            }
            idx++
            if (idx + len > data.size) break
            parts += String(data, idx, len, Charsets.UTF_8)
            idx += len
        }
        return parts.joinToString(".") to (if (endOffset >= 0) endOffset else idx)
    }

    fun parsePorts(raw: String): List<Int> {
        return raw.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..65535 }
            .distinct()
            .take(32)
    }

    suspend fun checkPorts(host: String, ports: List<Int>): Result<List<PortCheckItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val addr = runCatching { InetAddress.getByName(host.trim()) }
                    .getOrElse { error("Host could not be resolved") }
                ports.map { port ->
                    val rtt = runCatching {
                        val start = System.nanoTime()
                        Socket().use { s ->
                            s.connect(InetSocketAddress(addr, port), 2000)
                        }
                        ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                    }.getOrNull()
                    PortCheckItem(port = port, open = rtt != null, latencyMs = rtt)
                }
            }
        }

    suspend fun inspectTls(host: String, port: Int, sniOverride: String?): Result<TlsInspectionResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanHost = host.trim()
                if (cleanHost.isEmpty()) error("Host must not be empty")
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val sslSocket = factory.createSocket() as SSLSocket
                sslSocket.use { sock ->
                    val sniHost = sniOverride?.trim()?.takeIf { it.isNotEmpty() } ?: cleanHost
                    // SNIHostName and SSLParameters.serverNames need API 24. On
                    // Android 6, javax.net.ssl also reads the standard
                    // jsse.enableSNIExtension system property, so the handshake
                    // still sends SNI; only the explicit override is skipped.
                    if (!Formatters.isIpv4Literal(sniHost) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        val params: SSLParameters = sock.sslParameters
                        params.serverNames = listOf(SNIHostName(sniHost))
                        sock.sslParameters = params
                    }
                    sock.soTimeout = 5000
                    sock.connect(InetSocketAddress(cleanHost, port), 5000)
                    sock.startHandshake()

                    val session = sock.session
                    val certs = session.peerCertificates
                    val leaf = certs.firstOrNull() as? X509Certificate
                        ?: error("Server presented no X.509 certificate")

                    val now = System.currentTimeMillis()
                    val daysRemaining = ((leaf.notAfter.time - now) / 86_400_000L)
                    val dateFmt = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
                    val sans = runCatching {
                        leaf.subjectAlternativeNames?.mapNotNull { entry ->
                            entry.getOrNull(1)?.toString()
                        }.orEmpty()
                    }.getOrDefault(emptyList())

                    TlsInspectionResult(
                        protocol = session.protocol ?: "Unknown",
                        cipherSuite = session.cipherSuite ?: "Unknown",
                        subject = leaf.subjectX500Principal?.name ?: "Unknown",
                        issuer = leaf.issuerX500Principal?.name ?: "Unknown",
                        validFrom = dateFmt.format(Date(leaf.notBefore.time)),
                        validTo = dateFmt.format(Date(leaf.notAfter.time)),
                        daysUntilExpiry = daysRemaining,
                        sans = sans.take(6),
                    )
                }
            }
        }

    suspend fun traceroute(host: String, maxHops: Int = 20): Result<List<TracerouteHop>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanHost = host.trim()
                if (cleanHost.isEmpty()) error("Host must not be empty")
                val targetAddr = InetAddress.getByName(cleanHost).hostAddress
                    ?: error("Could not resolve '$cleanHost'")
                val hops = mutableListOf<TracerouteHop>()
                val fromRegex = Regex("""From\s+([^\s:()]+)""", RegexOption.IGNORE_CASE)
                val parenIpRegex = Regex("""\(([0-9a-fA-F.:]+)\)""")
                val timeRegex = Regex("""time=([0-9.]+)\s*ms""", RegexOption.IGNORE_CASE)

                for (ttl in 1..maxHops) {
                    val startNs = System.nanoTime()
                    val proc = ProcessBuilder("/system/bin/ping", "-c", "1", "-t", ttl.toString(), "-W", "2", targetAddr)
                        .redirectErrorStream(true)
                        .start()
                    val output = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
                    val exitCode = proc.waitFor()
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

                    val reached = exitCode == 0
                    val hopAddr = if (reached) {
                        targetAddr
                    } else {
                        fromRegex.find(output)?.groupValues?.getOrNull(1)
                            ?: parenIpRegex.find(output)?.groupValues?.getOrNull(1)
                    }
                    val parsedRtt = timeRegex.find(output)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                        ?: if (hopAddr != null) elapsedMs else null

                    hops += TracerouteHop(
                        ttl = ttl,
                        address = hopAddr,
                        rttMs = parsedRtt,
                        reachedDestination = reached,
                    )
                    if (reached) break
                }
                hops
            }
        }

    fun getNetworkInfo(context: Context): NetworkInfoSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = ActiveNetworkCompat.get(cm)
        val caps = if (network != null) cm.getNetworkCapabilities(network) else null
        val linkProps = if (network != null) cm.getLinkProperties(network) else null

        val transport = when {
            caps == null -> "None"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }
        val metered = caps?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) } ?: false
        val downKbps = caps?.linkDownstreamBandwidthKbps ?: 0
        val upKbps = caps?.linkUpstreamBandwidthKbps ?: 0
        val downStr = if (downKbps > 0) String.format(Locale.US, "%.1f Mbps", downKbps / 1000.0) else "Unknown"
        val upStr = if (upKbps > 0) String.format(Locale.US, "%.1f Mbps", upKbps / 1000.0) else "Unknown"
        val ipv4 = linkProps?.linkAddresses
            ?.mapNotNull { it.address?.hostAddress }
            ?.filter { !it.contains(':') }
            .orEmpty()

        return NetworkInfoSnapshot(
            transport = transport,
            metered = metered,
            downstreamMbps = downStr,
            upstreamMbps = upStr,
            ipv4Addresses = ipv4,
        )
    }

    suspend fun runDiagnostics(
        context: Context,
        selectedConfig: VpnConfig?,
        engineFactory: () -> VpnEngine,
    ): List<DiagnosticCheckItem> = withContext(Dispatchers.IO) {
        val checks = mutableListOf<DiagnosticCheckItem>()

        // 1. Network connectivity
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ActiveNetworkCompat.get(cm)?.let { cm.getNetworkCapabilities(it) }
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        checks += DiagnosticCheckItem(
            name = "Network connectivity",
            passed = hasInternet,
            detail = if (hasInternet) "Active network reports internet capability" else "No active network with internet capability",
        )

        // 2. DNS resolution
        val dnsOk = runCatching { InetAddress.getAllByName("one.one.one.one").isNotEmpty() }.getOrDefault(false)
        checks += DiagnosticCheckItem(
            name = "DNS resolution",
            passed = dnsOk,
            detail = if (dnsOk) "System resolver answered for one.one.one.one" else "System resolver could not resolve one.one.one.one",
        )

        // 3. VPN permission
        val vpnGranted = runCatching { VpnService.prepare(context) == null }.getOrDefault(false)
        checks += DiagnosticCheckItem(
            name = "VPN permission",
            passed = vpnGranted,
            detail = if (vpnGranted) "Android VPN permission is granted" else "VPN permission not granted — connect once from Home to approve it",
        )

        // 4. Selected configuration
        if (selectedConfig == null) {
            checks += DiagnosticCheckItem(
                name = "Selected configuration",
                passed = false,
                detail = "No configuration selected on Home",
            )
            return@withContext checks
        }
        checks += DiagnosticCheckItem(
            name = "Selected configuration",
            passed = true,
            // For a locked file only its name may be shown; appending an empty
            // "()" would look broken, so the parenthetical is conditional.
            detail = if (selectedConfig.safeSummary.isBlank()) {
                selectedConfig.name
            } else {
                "${selectedConfig.name} (${selectedConfig.safeSummary})"
            },
        )

        // 5. Tunnel engine
        val engineCreated = runCatching { engineFactory() }.isSuccess
        // The check's *name* was already lock-aware and its detail was not, so a
        // locked file still read "DNSTT + SSH engine is available" right below a
        // row that said "Tunnel engine". A locked config gets no engine name.
        val engineLabel = if (selectedConfig.locked) {
            "Bundled engine"
        } else {
            when (selectedConfig.protocol.coreEngine) {
                app.rivo.vpn.core.model.VpnCoreEngine.DNSTT_SSH -> "DNSTT + SSH engine"
                app.rivo.vpn.core.model.VpnCoreEngine.SSH_ONLY -> "SSH engine"
                app.rivo.vpn.core.model.VpnCoreEngine.SING_BOX -> "sing-box core"
            }
        }
        checks += DiagnosticCheckItem(
            name = if (selectedConfig.locked) "Tunnel engine" else "Tunnel engine (${selectedConfig.protocol.displayName})",
            passed = engineCreated,
            detail = if (engineCreated) "$engineLabel is available" else "Engine could not be instantiated",
        )

        // 6. Configuration validity
        val validationErrors = ProtocolValidator.validate(selectedConfig)
        checks += DiagnosticCheckItem(
            name = "Configuration validity",
            passed = validationErrors.isEmpty(),
            detail = if (validationErrors.isEmpty()) {
                if (selectedConfig.locked) "All fields pass validation" else "All ${selectedConfig.protocol.displayName} fields pass validation"
            } else {
                validationErrors.joinToString("; ")
            },
        )

        // 7. Endpoint latency
        val (hostOnly, pingPort) = when (selectedConfig.protocol) {
            VpnProtocol.RAW_JSON, VpnProtocol.WIREGUARD ->
                SingBoxConfigBuilder.readinessDomain(selectedConfig) to SingBoxConfigBuilder.readinessPort(selectedConfig)
            VpnProtocol.SSH -> {
                val (h, p) = Formatters.parseHostAndOptionalPort(selectedConfig.host, selectedConfig.port)
                val explicit = selectedConfig.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()?.toIntOrNull()
                h to (explicit?.takeIf { it in 1..65535 } ?: p ?: selectedConfig.port)
            }
            else -> {
                val (h, p) = Formatters.parseHostAndOptionalPort(selectedConfig.host, selectedConfig.port)
                h to (p ?: selectedConfig.port)
            }
        }
        val pingRes = pingTcp(hostOnly, pingPort, count = 3, timeoutMs = 2000)
        checks += DiagnosticCheckItem(
            name = if (selectedConfig.locked) "Endpoint latency" else "Endpoint latency ($hostOnly)",
            passed = pingRes.avgMs != null,
            detail = if (pingRes.avgMs != null) {
                "Average TCP connect ${pingRes.avgMs} ms (${pingRes.received}/${pingRes.transmitted})"
            } else {
                val isUdp = selectedConfig.protocol == VpnProtocol.HYSTERIA2 ||
                    selectedConfig.protocol == VpnProtocol.TUIC ||
                    selectedConfig.protocol == VpnProtocol.WIREGUARD ||
                    (selectedConfig.protocol == VpnProtocol.DNSTT && selectedConfig.dnsTransport.equals("udp", ignoreCase = true))
                if (isUdp) {
                    if (selectedConfig.locked) {
                        "No TCP listener (expected for a UDP-based tunnel)"
                    } else {
                        "No TCP listener on $pingPort (expected for a UDP-based tunnel)"
                    }
                } else {
                    "Endpoint did not accept a TCP connection"
                }
            },
        )

        checks
    }
}
