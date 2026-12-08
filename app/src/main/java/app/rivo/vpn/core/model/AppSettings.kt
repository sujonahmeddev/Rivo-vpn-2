package app.rivo.vpn.core.model

data class AppSettings(
    val autoConnect: Boolean = false,
    val autoReconnect: Boolean = true,
    val dns: String = "1.1.1.1",
    val mtu: Int = 1500,
    val connectTimeoutSeconds: Int = 10,
    val language: String = "en",
    val animationsEnabled: Boolean = true,
    val hapticFeedback: Boolean = true,
    /** Master switch for the short UI and connection sounds. */
    val soundEffectsEnabled: Boolean = true,
    /** The rising chime when the tunnel comes up. */
    val soundOnConnect: Boolean = true,
    /** The falling pair of notes when it fails or is blocked. */
    val soundOnError: Boolean = true,
    val notifyConnection: Boolean = true,
    val notifyTraffic: Boolean = false,
    val notifyError: Boolean = true,
    val exportPasswordProtection: Boolean = false,
    val exportExpiryDays: Int = 0,
    val activeConfigId: String? = null,
    val perAppEnabled: Boolean = false,
    val perAppMode: String = MODE_EXCLUDE,
    val perAppPackages: Set<String> = emptySet(),
    val killSwitchEnabled: Boolean = false,
    val autoConnectWifi: Boolean = false,
    val autoConnectMobile: Boolean = false,
    val autoConnectSsids: Set<String> = emptySet(),
    val exportMessage: String = "",
    val exportLink: String = "",
    /** Label shown on the recipient's button instead of the raw URL. */
    val exportLinkLabel: String = "",
    /**
     * Master switch: when false the Export screen does not offer a message at
     * all. Defaults to off — an export carries a notice only when the sender
     * asked for one. Never deletes or modifies saved messages.
     */
    val exportMessageEnabled: Boolean = false,
    /** Saved message presets, one tap each on the Export screen. Ships empty. */
    val messagePresets: List<MessagePreset> = emptyList(),
    /** Which preset the Export screen should start on; blank means "none". */
    val activeMessagePresetId: String = "",
) {
    val isIncludeMode: Boolean
        get() = perAppMode.equals(MODE_INCLUDE, ignoreCase = true)

    companion object {
        const val MODE_EXCLUDE = "exclude"
        const val MODE_INCLUDE = "include"

        fun clampMtu(value: Int): Int = value.coerceIn(576, 9000)

        fun clampConnectTimeout(value: Int): Int = value.coerceIn(3, 120)
    }
}
