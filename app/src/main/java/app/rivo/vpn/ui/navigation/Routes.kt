package app.rivo.vpn.ui.navigation

import android.net.Uri
import androidx.navigation.NavHostController
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol

object Routes {
    const val HOME = "home"
    const val CONFIGS = "configs"
    const val TOOLS = "tools"
    const val SETTINGS = "settings"

    const val PLUS_MENU = "plus-menu"
    const val ADD_VPN = "add-vpn"
    const val DNSTT_SSH = "dnstt-ssh"
    const val DNSTT_SSH_EDIT_PATTERN = "dnstt-ssh/{configId}"
    const val EXPORT_SELECT = "export-select"
    const val EXPORT_PATTERN = "export/{target}"
    const val COLLECTION_PATTERN = "collection/{collectionId}"
    const val TOOL_PATTERN = "tool/{toolId}"
    const val QR_SHARE = "qr-share"
    const val QR_SCAN = "qr-scan"
    const val PER_APP = "per-app"
    const val SPLIT_TUNNELING = "split-tunneling"
    const val HISTORY = "history"
    const val ABOUT = "about"
    const val DEVICE_ACCESS = "device-access"

    /** New protocol editors: `protocol/{protocolName}` and its edit variant. */
    const val PROTOCOL_EDITOR_PATTERN = "protocol/{protocol}"
    const val PROTOCOL_EDIT_PATTERN = "protocol/{protocol}/{configId}"

    /** The Proxy Manager; the pick variant locks the list to one proxy type. */
    const val PROXY_MANAGER = "proxy-manager"
    const val PROXY_MANAGER_PICK_PATTERN = "proxy-manager/pick/{type}"

    /** Saved messages manager and the rich message editor. */
    const val SAVED_MESSAGES = "saved-messages"
    const val MESSAGE_EDITOR_PATTERN = "saved-message/{messageId}"

    fun savedMessageEditor(messageId: String): String = "saved-message/${Uri.encode(messageId)}"
    /** `messageId` is "new" for a fresh message, or a saved message id to edit. */
    const val MESSAGE_EDITOR_NEW = "new"

    fun proxyManager(): String = PROXY_MANAGER

    fun proxyManagerPick(type: String): String =
        "proxy-manager/pick/${Uri.encode(type.lowercase())}"

    val TAB_ROUTES = setOf(HOME, CONFIGS, TOOLS, SETTINGS)

    fun dnsttSshEdit(configId: String): String = "dnstt-ssh/${Uri.encode(configId)}"

    fun protocolEditor(protocol: VpnProtocol): String = "protocol/${protocol.name}"

    fun protocolEdit(protocol: VpnProtocol, configId: String): String =
        "protocol/${protocol.name}/${Uri.encode(configId)}"

    /** Editor route for a saved config, by protocol. */
    fun editorFor(config: VpnConfig): String = if (config.protocol == VpnProtocol.DNSTT) {
        dnsttSshEdit(config.id)
    } else {
        protocolEdit(config.protocol, config.id)
    }
    fun export(target: String): String = "export/${Uri.encode(target)}"
    fun collection(collectionId: String): String = "collection/${Uri.encode(collectionId)}"
    fun tool(toolId: String): String = "tool/${Uri.encode(toolId)}"
}

fun navigateToTab(navController: NavHostController, tabRoute: String) {
    val current = navController.currentDestination?.route
    if (current == tabRoute) return
    navController.navigate(tabRoute) {
        popUpTo(Routes.HOME) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}
