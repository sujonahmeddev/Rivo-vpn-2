package app.rivo.vpn.core.model

import java.net.Inet6Address
import java.net.InetAddress
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

object Formatters {
    private val ipv4Regex = Regex(
        "^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)$"
    )
    private val domainLabelRegex = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val hex64Regex = Regex("^[0-9a-fA-F]{64}$")

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        return "${formatBytes(bytesPerSecond.coerceAtLeast(0L))}/s"
    }

    fun computeInstantSpeedBps(deltaBytes: Long, deltaMs: Long): Long {
        if (deltaBytes <= 0L || deltaMs <= 0L) return 0L
        return ((deltaBytes * 1000.0) / deltaMs.toDouble()).roundToLong().coerceAtLeast(0L)
    }

    fun formatPing(pingMs: Long): String {
        return if (pingMs < 0L) "—" else "$pingMs ms"
    }

    fun formatDuration(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val secs = safe % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, secs)
        }
    }

    fun formatDateTime(epochMs: Long): String {
        return DateFormat.getDateTimeInstance(
            DateFormat.MEDIUM,
            DateFormat.SHORT,
            Locale.getDefault(),
        ).format(Date(epochMs))
    }

    /** Date only, e.g. "7 Dec 2026" — used for "Expires on …". */
    fun formatDate(epochMs: Long): String {
        return SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(epochMs))
    }

    fun formatRelativeExpiry(expiresAt: Long?, nowMs: Long = System.currentTimeMillis()): String? {
        if (expiresAt == null) return null
        val diff = expiresAt - nowMs
        if (diff <= 0L) {
            val agoDays = (-diff) / 86_400_000L
            return if (agoDays >= 1L) "Expired ${agoDays}d ago" else "Expired"
        }
        return when {
            diff < 3_600_000L -> "Expires in ${max(1L, diff / 60_000L)}m"
            diff < 86_400_000L -> "Expires in ${diff / 3_600_000L}h"
            else -> "Expires in ${diff / 86_400_000L}d"
        }
    }

    fun sanitizeFileName(raw: String): String {
        val trimmed = raw.trim().ifBlank { "rivo-export" }
        val replaced = trimmed.replace(Regex("[^A-Za-z0-9._-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
            .lowercase(Locale.US)
        return replaced.ifBlank { "rivo-export" }
    }

    fun ensureRivoFileName(raw: String): String {
        val trimmed = raw.trim()
        val withoutExt = if (trimmed.endsWith(".rivo", ignoreCase = true)) {
            trimmed.dropLast(5)
        } else {
            trimmed
        }
        val base = sanitizeFileName(withoutExt).trimEnd('.')
        val safeBase = base.ifBlank { "rivo-export" }
        return "$safeBase.rivo"
    }

    fun isIpv4Literal(value: String): Boolean = ipv4Regex.matches(value.trim())

    fun isIpv6Literal(value: String): Boolean {
        val raw = value.trim().removePrefix("[").removeSuffix("]")
        if (raw.isEmpty() || !raw.contains(':')) return false
        if (raw.count { it == ':' } < 2) return false
        if (!raw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
            return false
        }
        return runCatching { InetAddress.getByName(raw) is Inet6Address }.getOrDefault(false)
    }

    fun isValidDomain(value: String): Boolean {
        val v = value.trim().trimEnd('.')
        if (v.isEmpty() || v.length > 253 || !v.contains('.')) return false
        val labels = v.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || !domainLabelRegex.matches(it) }) return false
        return !labels.last().all { it.isDigit() }
    }

    fun isValidHost(value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty() || v.length > 253) return false
        if (isIpv4Literal(v) || isIpv6Literal(v)) return true
        val noDot = v.trimEnd('.')
        if (noDot.contains('.')) return isValidDomain(noDot)
        return domainLabelRegex.matches(noDot)
    }

    fun isValidHex64(value: String): Boolean = hex64Regex.matches(value.trim())

    fun formatHostPort(host: String, port: Int): String {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        return if (isIpv6Literal(clean)) "[$clean]:$port" else "$clean:$port"
    }

    fun parseHostAndOptionalPort(raw: String, defaultPort: Int = 53): Pair<String, Int?> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx > 1) {
                val hostPart = trimmed.substring(1, closeIdx).trim()
                val rest = trimmed.substring(closeIdx + 1).trim()
                return when {
                    rest.isEmpty() -> hostPart to defaultPort
                    rest.startsWith(":") && rest.length > 1 -> {
                        hostPart to rest.substring(1).trim().toIntOrNull()
                    }
                    else -> hostPart to null
                }
            }
        }
        val colonCount = trimmed.count { it == ':' }
        if (colonCount > 1) {
            return trimmed to defaultPort
        }
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0 && colonIdx < trimmed.length - 1) {
            val hostPart = trimmed.substring(0, colonIdx).trim()
            val portPart = trimmed.substring(colonIdx + 1).trim().toIntOrNull()
            hostPart to portPart
        } else {
            trimmed to defaultPort
        }
    }
}
