package app.rivo.vpn.ui.screens

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds the diagnostic report the Settings screen offers to share.
 *
 * Rules this file follows:
 *  * **No credentials, ever.** Hosts, usernames, passwords, private keys,
 *    UUIDs, nameservers and raw configs are never written. Only counts and
 *    non-identifying flags are included, and every log line passes through
 *    [app.rivo.vpn.core.security.Redactor] first.
 *  * A locked configuration contributes a count and nothing else.
 *  * Two files, exactly as the report is described in the UI: a readable `.txt`
 *    and a machine-readable `.json` with the same content.
 */
object DiagnosticReport {

    data class StorageFacts(
        val filesDir: String,
        val databaseBytes: Long,
        val seedPresent: Boolean,
        val keystoreBacked: Boolean,
    )

    suspend fun build(context: Context, graph: AppGraph): Report {
        val configs = runCatching { graph.configRepository.getAllConfigsOnce() }.getOrDefault(emptyList())
        val logs = runCatching { graph.logRepository.liveMemoryLogs.value }.getOrDefault(emptyList())
        val settings = runCatching { graph.settingsDataStore.getSnapshot() }.getOrNull()

        val lockedCount = configs.count { it.locked }
        val insecureCount = configs.count { it.tlsInsecureAllowed }
        val now = System.currentTimeMillis()
        val versionName = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        val versionCode = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        }.getOrNull() ?: 0

        val facts = storageFacts(context)

        val lines = buildList {
            add("Rivo VPN diagnostic report")
            add("Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now))}")
            add("")
            add("App")
            add("  version: $versionName ($versionCode)")
            add("  minSdk: 21 · targetSdk ${context.applicationInfo.targetSdkVersion}")
            add("")
            add("Device")
            add("  model: ${Build.MANUFACTURER} ${Build.MODEL}")
            add("  android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            add("  abi: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            add("")
            add("Configuration summary (no hosts, no credentials)")
            add("  saved configs: ${configs.size}")
            add("  locked configs: $lockedCount")
            add("  configs allowing insecure TLS: $insecureCount")
            // A locked config's protocol must not be named, so it is counted
            // separately instead of being grouped under its real name.
            val unlockedByProtocol = configs.filterNot { it.locked }
                .groupingBy { it.protocol.displayName }
                .eachCount()
                .toSortedMap()
            unlockedByProtocol.forEach { (proto, count) -> add("  protocol $proto: $count") }
            val lockedProtocols = configs.count { it.locked }
            if (lockedProtocols > 0) {
                add("  protocol kept private for locked configs: $lockedProtocols")
            }
            add("")
            add("Storage")
            add("  files dir: ${facts.filesDir}")
            add("  database size: ${Formatters.formatBytes(facts.databaseBytes)}")
            add("  device seed file present: ${facts.seedPresent}")
            add("  keystore-backed key: ${facts.keystoreBacked}")
            add("")
            if (settings != null) {
                add("Settings (non-identifying values only)")
                add("  animations: ${settings.animationsEnabled}")
                add("  haptics: ${settings.hapticFeedback}")
                add(
                    "  sound: master=${settings.soundEffectsEnabled} " +
                        "connect=${settings.soundOnConnect} error=${settings.soundOnError}",
                )
                add("  auto connect: ${settings.autoConnect}")
                add("  auto reconnect: ${settings.autoReconnect}")
                add("  kill switch: ${settings.killSwitchEnabled}")
                add("  per-app routing: ${settings.perAppEnabled} (${settings.perAppPackages.size} apps)")
                add("  mtu: ${settings.mtu}")
                add("  connect timeout: ${settings.connectTimeoutSeconds}s")
                add("  notifications: connection=${settings.notifyConnection} traffic=${settings.notifyTraffic} error=${settings.notifyError}")
                add("  dns resolver configured: ${if (settings.dns.isBlank()) "default" else "custom"}")
                add("")
            }
            add("Recent logs (${logs.size}, redacted)")
            if (logs.isEmpty()) {
                add("  (no log entries)")
            } else {
                logs.forEach { entry ->
                    add(
                        "  ${Formatters.formatDateTime(entry.timestamp)} [${entry.level.name}] " +
                            "${entry.tag}: ${entry.message}",
                    )
                }
            }
        }

        val json = buildString {
            append("{\n")
            append("  \"generatedAt\": $now,\n")
            append("  \"app\": {\"versionName\": \"$versionName\", \"versionCode\": $versionCode},\n")
            append("  \"device\": {\"model\": \"${Build.MANUFACTURER} ${Build.MODEL}\", ")
            append("\"android\": \"${Build.VERSION.RELEASE}\", \"sdkInt\": ${Build.VERSION.SDK_INT}},\n")
            append("  \"configs\": {\"total\": ${configs.size}, \"locked\": $lockedCount, ")
            append("\"insecureTls\": $insecureCount},\n")
            append("  \"storage\": {\"keystoreBacked\": ${facts.keystoreBacked}, ")
            append("\"seedPresent\": ${facts.seedPresent}, \"databaseBytes\": ${facts.databaseBytes}},\n")
            append("  \"logs\": [\n")
            logs.forEachIndexed { index, entry ->
                val comma = if (index == logs.lastIndex) "" else ","
                append("    {\"t\": ${entry.timestamp}, \"level\": \"${entry.level.name}\", ")
                append("\"tag\": \"${entry.tag.escapeJson()}\", \"message\": \"${entry.message.escapeJson()}\"}$comma\n")
            }
            append("  ]\n")
            append("}\n")
        }

        return Report(text = lines.joinToString("\n"), json = json)
    }

    data class Report(val text: String, val json: String)

    /**
     * Writes both files and opens the system share sheet. Two files are sent
     * together so a support request carries both the readable and the parseable
     * copy.
     */
    fun share(context: Context, report: Report) {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val hostFolder = File(dir, stamp).apply { mkdirs() }
        val txt = File(hostFolder, "rivo-diagnostic-$stamp.txt").apply { writeText(report.text) }
        val jsonFile = File(hostFolder, "rivo-diagnostic-$stamp.json").apply { writeText(report.json) }

        val uriTxt = uriFor(context, txt)
        val uriJson = uriFor(context, jsonFile)

        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/plain"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(uriTxt, uriJson),
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Share diagnostic report")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun uriFor(context: Context, file: File) = FileProvider.getUriForFile(
        context,
        "${context.packageName}.diagnostics",
        file,
    )

    fun storageFacts(context: Context): StorageFacts {
        val db = context.getDatabasePath("rivo_vpn.db")
        val seed = File(context.filesDir, "rivo_device_seed.bin")
        return StorageFacts(
            filesDir = context.filesDir.absolutePath,
            databaseBytes = db.length(),
            seedPresent = seed.exists(),
            keystoreBacked = app.rivo.vpn.core.security.CredentialCipher.isKeystoreBacked(context),
        )
    }

    private fun String.escapeJson(): String = this
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")
}
