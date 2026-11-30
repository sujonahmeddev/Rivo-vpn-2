package app.rivo.vpn.ui.navigation

import android.net.Uri
import androidx.navigation.NavHostController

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
    const val LOGS = "logs"
    const val HISTORY = "history"
    const val ABOUT = "about"
    const val DEVICE_ACCESS = "device-access"

    val TAB_ROUTES = setOf(HOME, CONFIGS, TOOLS, SETTINGS)

    fun dnsttSshEdit(configId: String): String = "dnstt-ssh/${Uri.encode(configId)}"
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
