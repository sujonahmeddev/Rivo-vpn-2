package app.rivo.vpn.ui.navigation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.rivo.vpn.AppGraph
import app.rivo.vpn.ui.components.RivoBottomBar
import app.rivo.vpn.ui.screens.AboutScreen
import app.rivo.vpn.ui.screens.AddVpnScreen
import app.rivo.vpn.ui.screens.CollectionDetailScreen
import app.rivo.vpn.ui.screens.ConfigsScreen
import app.rivo.vpn.ui.screens.DeviceAccessScreen
import app.rivo.vpn.ui.screens.DnsttSshEditorScreen
import app.rivo.vpn.ui.screens.ExportScreen
import app.rivo.vpn.ui.screens.ExportSelectionScreen
import app.rivo.vpn.ui.screens.HistoryScreen
import app.rivo.vpn.ui.screens.HomeScreen
import app.rivo.vpn.ui.screens.ImportDialogHost
import app.rivo.vpn.ui.screens.LogsScreen
import app.rivo.vpn.ui.screens.PerAppRoutingScreen
import app.rivo.vpn.ui.screens.PlusMenuScreen
import app.rivo.vpn.ui.screens.SettingsScreen
import app.rivo.vpn.ui.screens.SplitTunnelingScreen
import app.rivo.vpn.ui.screens.ToolDetailScreen
import app.rivo.vpn.ui.screens.ToolsScreen
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch

@Composable
fun RivoAppShell(graph: AppGraph) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.TAB_ROUTES

    val pendingImports by graph.pendingImportUris.collectAsStateWithLifecycle()
    var launchingImportPicker by remember { mutableStateOf(false) }

    val importPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        launchingImportPicker = false
        if (uris.isNotEmpty()) {
            if (uris.size > 1) {
                scope.launch {
                    snackbarHostState.showSnackbar("Importing ${uris.size} files…")
                }
            }
            graph.enqueueImportUris(uris)
        }
    }

    val openImportPicker: () -> Unit = {
        if (!launchingImportPicker && pendingImports.isEmpty()) {
            launchingImportPicker = true
            runCatching {
                importPickerLauncher.launch(arrayOf("*/*"))
            }.onFailure { err ->
                launchingImportPicker = false
                scope.launch {
                    snackbarHostState.showSnackbar("Unable to open file picker: ${err.message ?: "unavailable"}")
                }
            }
        }
    }

    fun navigateSingleTop(route: String) {
        if (navController.currentDestination?.route == route) return
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    Scaffold(
        containerColor = RivoColors.Background,
        contentWindowInsets = WindowInsets.systemBars,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = RivoColors.PrimaryText,
                    contentColor = Color.White,
                    actionColor = RivoColors.PrimaryPurpleLight,
                    shape = RoundedCornerShape(14.dp),
                )
            }
        },
        bottomBar = {
            if (showBottomBar) {
                RivoBottomBar(
                    currentTabRoute = currentRoute ?: Routes.HOME,
                    onSelectTab = { tab -> navigateToTab(navController, tab) },
                    onAddClick = { navigateSingleTop(Routes.PLUS_MENU) },
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    graph = graph,
                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                    onOpenSettingsTab = { navigateToTab(navController, Routes.SETTINGS) },
                    onOpenConfigsTab = { navigateToTab(navController, Routes.CONFIGS) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    modifier = Modifier.padding(innerPadding),
                )
            }

            composable(Routes.CONFIGS) {
                ConfigsScreen(
                    graph = graph,
                    onOpenAddVpn = { navController.navigate(Routes.ADD_VPN) },
                    onOpenImportPicker = openImportPicker,
                    onOpenExport = { target -> navController.navigate(Routes.export(target)) },
                    modifier = Modifier.padding(innerPadding),
                )
            }

            composable(Routes.TOOLS) {
                ToolsScreen(
                    onOpenTool = { toolId -> navController.navigate(Routes.tool(toolId)) },
                    modifier = Modifier.padding(innerPadding),
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    graph = graph,
                    onOpenPerApp = { navController.navigate(Routes.PER_APP) },
                    onOpenSplitTunneling = { navController.navigate(Routes.SPLIT_TUNNELING) },
                    onOpenExportAll = { navController.navigate(Routes.export("all")) },
                    onOpenRestorePicker = openImportPicker,
                    onOpenDeviceAccess = { navigateSingleTop(Routes.DEVICE_ACCESS) },
                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                    onOpenAbout = { navController.navigate(Routes.ABOUT) },
                    modifier = Modifier.padding(innerPadding),
                )
            }

            composable(Routes.PLUS_MENU) {
                PlusMenuScreen(
                    onBack = { navController.popBackStack() },
                    onCustomClick = { navigateSingleTop(Routes.ADD_VPN) },
                    onImportClick = openImportPicker,
                    onExportClick = { navigateSingleTop(Routes.EXPORT_SELECT) },
                )
            }

            composable(Routes.ADD_VPN) {
                AddVpnScreen(
                    onBack = { navController.popBackStack() },
                    onNextDnsttSsh = { navigateSingleTop(Routes.DNSTT_SSH) },
                )
            }

            composable(Routes.DNSTT_SSH) {
                DnsttSshEditorScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onSaved = {
                        val poppedConfigs = navController.popBackStack(Routes.CONFIGS, inclusive = false)
                        if (!poppedConfigs) {
                            navController.popBackStack(Routes.HOME, inclusive = false)
                        }
                        scope.launch {
                            snackbarHostState.showSnackbar("DNSTT + SSH configuration saved")
                        }
                    },
                )
            }

            composable(Routes.EXPORT_SELECT) {
                ExportSelectionScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onContinueExport = { target ->
                        navController.navigate(Routes.export(target)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenCustomSetup = { navigateSingleTop(Routes.ADD_VPN) },
                )
            }

            composable(
                route = Routes.EXPORT_PATTERN,
                arguments = listOf(navArgument("target") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("target").orEmpty()
                val target = Uri.decode(raw)
                ExportScreen(
                    target = target,
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onExportSuccessSnackbar = { filename ->
                        scope.launch {
                            snackbarHostState.showSnackbar("Exported to $filename")
                        }
                    },
                )
            }

            composable(
                route = Routes.COLLECTION_PATTERN,
                arguments = listOf(navArgument("collectionId") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("collectionId").orEmpty()
                val collectionId = Uri.decode(raw)
                CollectionDetailScreen(
                    collectionId = collectionId,
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onOpenExport = { target -> navController.navigate(Routes.export(target)) },
                )
            }

            composable(
                route = Routes.TOOL_PATTERN,
                arguments = listOf(navArgument("toolId") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("toolId").orEmpty()
                val toolId = Uri.decode(raw)
                ToolDetailScreen(
                    toolId = toolId,
                    graph = graph,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.PER_APP) {
                PerAppRoutingScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.SPLIT_TUNNELING) {
                SplitTunnelingScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onOpenPerApp = { navController.navigate(Routes.PER_APP) },
                )
            }

            composable(Routes.LOGS) {
                LogsScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.HISTORY) {
                HistoryScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.ABOUT) {
                AboutScreen(
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.DEVICE_ACCESS) {
                DeviceAccessScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }

    ImportDialogHost(graph = graph)
}
