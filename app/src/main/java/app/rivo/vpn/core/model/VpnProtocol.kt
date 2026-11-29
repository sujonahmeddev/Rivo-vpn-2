package app.rivo.vpn.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class VpnProtocol(
    val displayName: String,
    val shortCode: String,
) {
    DNSTT(
        displayName = "DNSTT + SSH",
        shortCode = "DN",
    );

    companion object {
        fun fromStored(raw: String?): VpnProtocol? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull {
                it.name.equals(raw, ignoreCase = true) ||
                    it.displayName.equals(raw, ignoreCase = true)
            }
        }
    }
}
