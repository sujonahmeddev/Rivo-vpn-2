package app.rivo.vpn.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.MessagePreset
import app.rivo.vpn.core.model.MessagePresetCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.rivoSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rivo_settings"
)

class SettingsDataStore(private val context: Context) {
    private object Keys {
        val AUTO_CONNECT = booleanPreferencesKey("auto_connect")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val DNS = stringPreferencesKey("dns")
        val MTU = intPreferencesKey("mtu")
        val CONNECT_TIMEOUT = intPreferencesKey("connect_timeout_seconds")
        val LANGUAGE = stringPreferencesKey("language")
        val ANIMATIONS_ENABLED = booleanPreferencesKey("animations_enabled")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val SOUND_EFFECTS = booleanPreferencesKey("sound_effects_enabled")
        val SOUND_ON_CONNECT = booleanPreferencesKey("sound_on_connect")
        val SOUND_ON_ERROR = booleanPreferencesKey("sound_on_error")
        val NOTIFY_CONNECTION = booleanPreferencesKey("notify_connection")
        val NOTIFY_TRAFFIC = booleanPreferencesKey("notify_traffic")
        val NOTIFY_ERROR = booleanPreferencesKey("notify_error")
        val EXPORT_PASSWORD_PROTECTION = booleanPreferencesKey("export_password_protection")
        val EXPORT_EXPIRY_DAYS = intPreferencesKey("export_expiry_days")
        val ACTIVE_CONFIG_ID = stringPreferencesKey("active_config_id")
        val PER_APP_ENABLED = booleanPreferencesKey("per_app_enabled")
        val PER_APP_MODE = stringPreferencesKey("per_app_mode")
        val PER_APP_PACKAGES = stringSetPreferencesKey("per_app_packages")
        val KILL_SWITCH_ENABLED = booleanPreferencesKey("kill_switch_enabled")
        val AUTO_CONNECT_WIFI = booleanPreferencesKey("auto_connect_wifi")
        val AUTO_CONNECT_MOBILE = booleanPreferencesKey("auto_connect_mobile")
        val AUTO_CONNECT_SSIDS = stringSetPreferencesKey("auto_connect_ssids")
        val EXPORT_MESSAGE = stringPreferencesKey("export_message")
        val EXPORT_LINK = stringPreferencesKey("export_link")
        val EXPORT_LINK_LABEL = stringPreferencesKey("export_link_label")
        val EXPORT_MESSAGE_ENABLED = booleanPreferencesKey("export_message_enabled")
        val MESSAGE_PRESETS = stringPreferencesKey("message_presets")
        val ACTIVE_MESSAGE_PRESET = stringPreferencesKey("active_message_preset")
    }

    val settingsFlow: Flow<AppSettings> = context.rivoSettingsDataStore.data.map { prefs ->
        AppSettings(
            autoConnect = prefs[Keys.AUTO_CONNECT] ?: false,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            dns = prefs[Keys.DNS]?.takeIf { it.isNotBlank() } ?: "1.1.1.1",
            mtu = AppSettings.clampMtu(prefs[Keys.MTU] ?: 1500),
            connectTimeoutSeconds = AppSettings.clampConnectTimeout(prefs[Keys.CONNECT_TIMEOUT] ?: 10),
            language = prefs[Keys.LANGUAGE] ?: "en",
            animationsEnabled = prefs[Keys.ANIMATIONS_ENABLED] ?: true,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            soundEffectsEnabled = prefs[Keys.SOUND_EFFECTS] ?: true,
            soundOnConnect = prefs[Keys.SOUND_ON_CONNECT] ?: true,
            soundOnError = prefs[Keys.SOUND_ON_ERROR] ?: true,
            notifyConnection = prefs[Keys.NOTIFY_CONNECTION] ?: true,
            notifyTraffic = prefs[Keys.NOTIFY_TRAFFIC] ?: false,
            notifyError = prefs[Keys.NOTIFY_ERROR] ?: true,
            exportPasswordProtection = prefs[Keys.EXPORT_PASSWORD_PROTECTION] ?: false,
            exportExpiryDays = prefs[Keys.EXPORT_EXPIRY_DAYS] ?: 0,
            activeConfigId = prefs[Keys.ACTIVE_CONFIG_ID]?.takeIf { it.isNotBlank() },
            perAppEnabled = prefs[Keys.PER_APP_ENABLED] ?: false,
            perAppMode = prefs[Keys.PER_APP_MODE] ?: AppSettings.MODE_EXCLUDE,
            perAppPackages = prefs[Keys.PER_APP_PACKAGES] ?: emptySet(),
            killSwitchEnabled = prefs[Keys.KILL_SWITCH_ENABLED] ?: false,
            autoConnectWifi = prefs[Keys.AUTO_CONNECT_WIFI] ?: false,
            autoConnectMobile = prefs[Keys.AUTO_CONNECT_MOBILE] ?: false,
            autoConnectSsids = prefs[Keys.AUTO_CONNECT_SSIDS] ?: emptySet(),
            exportMessage = prefs[Keys.EXPORT_MESSAGE] ?: "",
            exportLink = prefs[Keys.EXPORT_LINK] ?: "",
            exportLinkLabel = prefs[Keys.EXPORT_LINK_LABEL] ?: "",
            exportMessageEnabled = prefs[Keys.EXPORT_MESSAGE_ENABLED] ?: false,
            messagePresets = MessagePresetCodec.decode(prefs[Keys.MESSAGE_PRESETS]),
            activeMessagePresetId = prefs[Keys.ACTIVE_MESSAGE_PRESET] ?: "",
        )
    }

    suspend fun getSnapshot(): AppSettings = settingsFlow.first()

    suspend fun setAutoConnect(enabled: Boolean) = edit { it[Keys.AUTO_CONNECT] = enabled }
    suspend fun setAutoReconnect(enabled: Boolean) = edit { it[Keys.AUTO_RECONNECT] = enabled }
    suspend fun setDns(dns: String) = edit {
        val clean = dns.trim()
        it[Keys.DNS] = clean.ifBlank { "1.1.1.1" }
    }

    suspend fun setMtu(mtu: Int) = edit { it[Keys.MTU] = AppSettings.clampMtu(mtu) }
    suspend fun setConnectTimeoutSeconds(seconds: Int) = edit {
        it[Keys.CONNECT_TIMEOUT] = AppSettings.clampConnectTimeout(seconds)
    }

    suspend fun setAnimationsEnabled(enabled: Boolean) = edit { it[Keys.ANIMATIONS_ENABLED] = enabled }
    suspend fun setHapticFeedback(enabled: Boolean) = edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    suspend fun setSoundEffectsEnabled(enabled: Boolean) = edit { it[Keys.SOUND_EFFECTS] = enabled }
    suspend fun setSoundOnConnect(enabled: Boolean) = edit { it[Keys.SOUND_ON_CONNECT] = enabled }
    suspend fun setSoundOnError(enabled: Boolean) = edit { it[Keys.SOUND_ON_ERROR] = enabled }
    suspend fun setNotifyConnection(enabled: Boolean) = edit { it[Keys.NOTIFY_CONNECTION] = enabled }
    suspend fun setNotifyTraffic(enabled: Boolean) = edit { it[Keys.NOTIFY_TRAFFIC] = enabled }
    suspend fun setNotifyError(enabled: Boolean) = edit { it[Keys.NOTIFY_ERROR] = enabled }
    suspend fun setExportPasswordProtection(enabled: Boolean) = edit {
        it[Keys.EXPORT_PASSWORD_PROTECTION] = enabled
    }

    suspend fun setExportExpiryDays(days: Int) = edit { it[Keys.EXPORT_EXPIRY_DAYS] = days.coerceAtLeast(0) }
    suspend fun setActiveConfigId(id: String?) = edit {
        val clean = id?.trim()
        if (clean.isNullOrEmpty()) it.remove(Keys.ACTIVE_CONFIG_ID) else it[Keys.ACTIVE_CONFIG_ID] = clean
    }

    suspend fun setPerAppEnabled(enabled: Boolean) = edit { it[Keys.PER_APP_ENABLED] = enabled }
    suspend fun setPerAppMode(mode: String) = edit {
        val normalized = if (mode.trim().equals(AppSettings.MODE_INCLUDE, ignoreCase = true)) {
            AppSettings.MODE_INCLUDE
        } else {
            AppSettings.MODE_EXCLUDE
        }
        it[Keys.PER_APP_MODE] = normalized
    }

    suspend fun setPerAppPackages(packages: Set<String>) = edit {
        it[Keys.PER_APP_PACKAGES] = packages.map { p -> p.trim() }.filter { p -> p.isNotEmpty() }.toSet()
    }

    suspend fun setKillSwitchEnabled(enabled: Boolean) = edit { it[Keys.KILL_SWITCH_ENABLED] = enabled }
    suspend fun setAutoConnectWifi(enabled: Boolean) = edit { it[Keys.AUTO_CONNECT_WIFI] = enabled }
    suspend fun setAutoConnectMobile(enabled: Boolean) = edit { it[Keys.AUTO_CONNECT_MOBILE] = enabled }
    suspend fun setAutoConnectSsids(ssids: Set<String>) = edit {
        it[Keys.AUTO_CONNECT_SSIDS] = ssids.map { s -> s.trim() }.filter { s -> s.isNotEmpty() }.toSet()
    }

    suspend fun setExportMessage(message: String) = edit {
        it[Keys.EXPORT_MESSAGE] = message
    }

    suspend fun setExportLink(link: String) = edit {
        it[Keys.EXPORT_LINK] = link
    }

    suspend fun setExportLinkLabel(label: String) = edit {
        it[Keys.EXPORT_LINK_LABEL] = label
    }

    /**
     * Off means "do not offer a message when I export". It deliberately does not
     * reach files already on someone else's phone: the sender's notice lives
     * inside the file, not in this setting.
     */
    suspend fun setExportMessageEnabled(enabled: Boolean) = edit {
        it[Keys.EXPORT_MESSAGE_ENABLED] = enabled
    }

    suspend fun setMessagePresets(presets: List<MessagePreset>) = edit {
        it[Keys.MESSAGE_PRESETS] = MessagePresetCodec.encode(presets)
    }

    suspend fun setActiveMessagePresetId(id: String) = edit {
        it[Keys.ACTIVE_MESSAGE_PRESET] = id
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.rivoSettingsDataStore.edit(block)
    }
}
