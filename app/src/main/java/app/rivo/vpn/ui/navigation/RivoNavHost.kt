package app.rivo.vpn.ui.navigation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.ui.components.LocalFeedback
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
import app.rivo.vpn.ui.screens.PerAppRoutingScreen
import app.rivo.vpn.ui.screens.PlusMenuScreen
import app.rivo.vpn.ui.screens.ProtocolEditorScreen
import app.rivo.vpn.ui.screens.MessageEditorScreen
import app.rivo.vpn.ui.screens.SavedMessagesScreen
import app.rivo.vpn.ui.screens.ProxyConfigScreen
import app.rivo.vpn.ui.screens.QrScanScreen
import app.rivo.vpn.ui.screens.QrShareScreen
import app.rivo.vpn.ui.screens.SettingsScreen
import app.rivo.vpn.ui.screens.SplitTunnelingScreen
import app.rivo.vpn.ui.screens.ToolDetailScreen
import app.rivo.vpn.ui.screens.ToolsScreen
import app.rivo.vpn.ui.sound.LocalSound
import app.rivo.vpn.ui.sound.RivoSound
import app.rivo.vpn.ui.sound.RivoSoundEngine
import app.rivo.vpn.ui.sound.SoundHost
import app.rivo.vpn.ui.sound.SoundSettings
import app.rivo.vpn.ui.theme.LocalMotion
import app.rivo.vpn.ui.theme.ProvideMotion
import app.rivo.vpn.ui.theme.RivoColors
import app.rivo.vpn.ui.theme.RivoEasing
import kotlinx.coroutines.launch

/**
 * Single editor destination for every saved config. The route only carries the
 * id; the screen itself loads the row and renders the editor that matches its
 * protocol. Nothing is looked up asynchronously here, so tapping a config always
 * navigates immediately (no race with a background query, no navigation work
 * landing outside a frame).
 */
private val EDITOR_PATTERN = "editor/{configId}"

private fun editorRoute(configId: String): String = "editor/${Uri.encode(configId)}"

/**
 * Opens a saved config in the editor that matches its protocol. Navigation is
 * immediate and synchronous; the protocol lookup happens inside the destination
 * (see [EDITOR_PATTERN]) where Compose owns the coroutine, so a tap can never
 * race the NavHost's own composition.
 */
private fun openEditorForId(
    navController: androidx.navigation.NavHostController,
    id: String,
) {
    navController.navigate(editorRoute(id))
}

/**
 * The app shell: one setting decides whether anything in the app may move, and
 * this is where that decision is made.
 *
 * Kept as a thin wrapper so the whole of [RivoAppShellContent] - navigation,
 * snackbar, dialogs, every screen - reads the same [LocalMotion]. Previously
 * only Home consulted the setting, so turning animations off left every other
 * screen moving.
 */
@Composable
fun RivoAppShell(graph: AppGraph) {
    val settings by graph.settingsDataStore.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppSettings())

    // The engine owns a SoundPool, so it is created once for the whole app and
    // released with the composition, never per screen.
    val context = LocalContext.current
    val engine = remember(context) { RivoSoundEngine(context) }
    DisposableEffect(engine) {
        onDispose { engine.release() }
    }

    // The settings the engine may act on, as one comparable value: a
    // LaunchedEffect keyed on this restarts exactly when one switch changes,
    // and does nothing when an unrelated setting (DNS, MTU, presets) does.
    val soundSettings = remember(
        settings.soundEffectsEnabled,
        settings.soundOnConnect,
        settings.soundOnError,
    ) {
        SoundSettings(
            effectsEnabled = settings.soundEffectsEnabled,
            onConnect = settings.soundOnConnect,
            onError = settings.soundOnError,
        )
    }

    val connection by graph.connectionStateHolder.state.collectAsStateWithLifecycle()

    // One sound per state change, played from the state itself rather than from
    // each screen's button: a connection that succeeds after a reconnect (with
    // no button pressed at all) still announces itself, and a button that only
    // *asks* to connect cannot play a success sound for something that then
    // fails.
    LaunchedEffect(connection.status) {
        when (connection.status) {
            ConnectionStatus.CONNECTED -> engine.play(RivoSound.CONNECT, soundSettings)
            ConnectionStatus.FAILED, ConnectionStatus.BLOCKED ->
                engine.play(RivoSound.ERROR, soundSettings)
            else -> Unit
        }
    }
    // Turning sounds back on clears the debounce window, so the next event is
    // audible immediately instead of being swallowed by a stale timestamp.
    LaunchedEffect(settings.soundEffectsEnabled) {
        if (settings.soundEffectsEnabled) engine.resetDebounce()
    }

    ProvideMotion(enabled = settings.animationsEnabled) {
        // One confirmation surface for the whole app (see LocalFeedback): the
        // shell owns the snackbar host, so every screen reports through it
        // instead of each one deciding between a Toast and a snackbar.
        val feedbackScope = rememberCoroutineScope()
        val feedbackHost = remember { SnackbarHostState() }
        val soundHost = remember(engine, soundSettings, settings.hapticFeedback) {
            SoundHost(
                play = { sound -> engine.play(sound, soundSettings) },
                tapsAudible = soundSettings.effectsEnabled &&
                    (soundSettings.onConnect || soundSettings.onError),
                hapticsEnabled = settings.hapticFeedback,
            )
        }
        CompositionLocalProvider(
            LocalFeedback provides { message: String ->
                feedbackScope.launch { feedbackHost.showSnackbar(message) }
            },
            LocalSound provides soundHost,
        ) {
            RivoAppShellContent(graph = graph, snackbarHostState = feedbackHost)
        }
    }
}


/**
 * Gives one destination's contents their own arrival.
 *
 * Keyed on the route so it plays on every navigation into a screen, not once per
 * activity, and drawn *inside* the container transition so the two movements
 * combine: the container slides, its contents rise and fade a beat behind it.
 */
@Composable
private fun ArrivingScreen(route: String?, content: @Composable () -> Unit) {
    val motion = LocalMotion.current
    if (!motion.enabled) {
        content()
        return
    }
    var arrived by remember(route) { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (arrived) 1f else 0f,
        animationSpec = tween(240, easing = RivoEasing),
        label = "arrivingScreen",
    )
    LaunchedEffect(route) { arrived = true }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = progress
                translationY = (1f - progress) * 26f
            },
    ) {
        content()
    }
}

@Composable
private fun RivoAppShellContent(
    graph: AppGraph,
    /**
     * The same host the screens reach through [LocalFeedback]. Passed in rather
     * than created here so a screen's "Saved" and the shell's "Exported to …"
     * cannot end up in two different queues, one of which is invisible.
     */
    snackbarHostState: SnackbarHostState,
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.TAB_ROUTES

    // How screens replace each other.
    //
    // This is the part the user reported as broken - "I tap Configs and the
    // screen is simply there". It was: both sides of a tab switch were a pure
    // cross-fade between two screens with the same background colour, which reads
    // as nothing happening. A cross-fade also cannot say *where* you went, and
    // with no movement the eye has no thread to follow, so the change lands as a
    // jump cut.
    //
    // Three movements now, each stating something different:
    //   * a tab is a sideways peer -> the content slides a little in the
    //     direction you travelled (right when the tab index grows) and fades,
    //     so moving right feels like moving right;
    //   * going deeper is forward -> a full-width slide in from the right with
    //     the outgoing screen drifting back and dimming, the standard
    //     "a new page is on top" gesture;
    //   * coming back is undo -> the reverse, faster, so it reads as retracing.
    // All of it collapses to zero duration when the user turned animations off.
    val motion = LocalMotion.current
    val moment = if (motion.enabled) 1 else 0

    // Which way a tab move goes. Read from the destination itself, so the
    // animation matches the bottom bar's left-to-right order rather than being
    // the same slide in both directions.
    val tabOrder = listOf(Routes.HOME, Routes.CONFIGS, Routes.TOOLS, Routes.SETTINGS)
    val enteringTabIndex = tabOrder.indexOf(backStackEntry?.destination?.route ?: Routes.HOME)
    val previousTabIndex = remember { mutableIntStateOf(0) }
    // +1 when moving right, -1 when moving left. Read during composition, before
    // the transition lambdas run.
    val tabDirection = when {
        enteringTabIndex < 0 || previousTabIndex.intValue < 0 -> 1
        enteringTabIndex >= previousTabIndex.intValue -> 1
        else -> -1
    }
    LaunchedEffect(enteringTabIndex) {
        if (enteringTabIndex >= 0) previousTabIndex.intValue = enteringTabIndex
    }

    // A tab is a peer, not a child: a short sideways drift plus a fade. Full
    // width would imply a hierarchy change; a quarter of the width reads as a
    // step to the side.
    val tabEnter: EnterTransition = slideInHorizontally(
        animationSpec = tween(260 * moment, easing = RivoEasing),
        initialOffsetX = { full -> (full / 4) * tabDirection },
    ) + fadeIn(tween(220 * moment, easing = RivoEasing))
    val tabExit: ExitTransition = slideOutHorizontally(
        animationSpec = tween(200 * moment, easing = RivoEasing),
        targetOffsetX = { full -> (-full / 5) * tabDirection },
    ) + fadeOut(tween(170 * moment, easing = RivoEasing))

    // A new page on top: the incoming screen travels the whole width.
    val pushEnter: EnterTransition = slideInHorizontally(
        animationSpec = tween(320 * moment, easing = RivoEasing),
        initialOffsetX = { full -> full },
    ) + fadeIn(tween(180 * moment, easing = RivoEasing))
    // The screen underneath steps back instead of vanishing, which is what makes
    // the incoming page read as being above it.
    val pushExit: ExitTransition = slideOutHorizontally(
        animationSpec = tween(320 * moment, easing = RivoEasing),
        targetOffsetX = { full -> -full / 8 },
    ) + fadeOut(tween(320 * moment, easing = RivoEasing))

    val popEnter: EnterTransition = slideInHorizontally(
        animationSpec = tween(260 * moment, easing = RivoEasing),
        initialOffsetX = { full -> -full / 8 },
    ) + fadeIn(tween(200 * moment, easing = RivoEasing))
    val popExit: ExitTransition = slideOutHorizontally(
        animationSpec = tween(260 * moment, easing = RivoEasing),
        targetOffsetX = { full -> full },
    ) + fadeOut(tween(240 * moment, easing = RivoEasing))

    val pendingImports by graph.pendingImportUris.collectAsStateWithLifecycle()
    val pendingByteImports by graph.pendingImportBytes.collectAsStateWithLifecycle()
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
        if (!launchingImportPicker && pendingImports.isEmpty() && pendingByteImports.isEmpty()) {
            launchingImportPicker = true
            // launch() is called straight from a menu click, outside composition:
            // confine it to the main thread so it can never interleave with a
            // frame's measure/layout pass, and always release the guard so the
            // picker can be opened again after a cancel.
            scope.launch {
                runCatching {
                    importPickerLauncher.launch(arrayOf("*/*"))
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Unable to open file picker: ${err.message ?: "unavailable"}")
                }
                launchingImportPicker = false
            }
        }
    }

    fun navigateSingleTop(route: String) {
        if (navController.currentDestination?.route == route) return
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    // No key() on the transitions: motionEnabled is read during composition, so
    // a change re-runs this scope and the transition lambdas below already hold
    // the new duration by the time the next navigation starts.
    Scaffold(
        containerColor = RivoColors.Background,
        contentWindowInsets = WindowInsets.systemBars,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                // The snackbar used to be painted with PrimaryText (#211A31), a
                // near-black bar that read as an error on a light theme, and it
                // floated over the screen's own action buttons on screens with
                // no bottom bar. It now uses the app's purple, sits above the
                // bottom bar / navigation bar, and never covers a button.
                val screenHasBottomBar = showBottomBar
                Snackbar(
                    snackbarData = data,
                    containerColor = RivoColors.PrimaryPurple,
                    contentColor = Color.White,
                    actionColor = Color.White,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .padding(bottom = if (screenHasBottomBar) 8.dp else 24.dp)
                        .navigationBarsPadding()
                        .testTag("app_snackbar"),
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
            // The same three movements as the per-entry defaults above, applied
            // once here so all 23 destinations agree instead of each screen
            // getting whatever the Navigation library picked.
            enterTransition = { pushEnter },
            exitTransition = { pushExit },
            popEnterTransition = { popEnter },
            popExitTransition = { popExit },
        ) {
            composable(
                Routes.HOME,
                // A tab is a peer, not a child: it cross-fades.
                enterTransition = { tabEnter },
                exitTransition = { tabExit },
            ) {
                ArrivingScreen(route = Routes.HOME) {
                    HomeScreen(
                        graph = graph,
                        onOpenSettingsTab = { navigateToTab(navController, Routes.SETTINGS) },
                        onOpenConfigsTab = { navigateToTab(navController, Routes.CONFIGS) },
                        onOpenHistory = { navController.navigate(Routes.HISTORY) },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }

            composable(
                Routes.CONFIGS,
                // A tab is a peer, not a child: it cross-fades.
                enterTransition = { tabEnter },
                exitTransition = { tabExit },
            ) {
                ArrivingScreen(route = Routes.CONFIGS) {
                    ConfigsScreen(
                        graph = graph,
                        onOpenAddVpn = { navController.navigate(Routes.ADD_VPN) },
                        onOpenImportPicker = openImportPicker,
                        onOpenExport = { target -> navController.navigate(Routes.export(target)) },
                        onEditConfig = { id -> openEditorForId(navController, id) },
                        onOpenQrScanner = { navigateSingleTop(Routes.QR_SCAN) },
                        onImportLink = { link ->
                            graph.enqueueImportLink(link)
                            scope.launch {
                                snackbarHostState.showSnackbar("Reading share link…")
                            }
                        },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }

            composable(
                Routes.TOOLS,
                // A tab is a peer, not a child: it cross-fades.
                enterTransition = { tabEnter },
                exitTransition = { tabExit },
            ) {
                ArrivingScreen(route = Routes.TOOLS) {
                    ToolsScreen(
                        onOpenTool = { toolId -> navController.navigate(Routes.tool(toolId)) },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }

            composable(
                Routes.SETTINGS,
                // A tab is a peer, not a child: it cross-fades.
                enterTransition = { tabEnter },
                exitTransition = { tabExit },
            ) {
                ArrivingScreen(route = Routes.SETTINGS) {
                    SettingsScreen(
                        graph = graph,
                        onOpenPerApp = { navController.navigate(Routes.PER_APP) },
                        onOpenSplitTunneling = { navController.navigate(Routes.SPLIT_TUNNELING) },
                        onOpenDeviceAccess = { navigateSingleTop(Routes.DEVICE_ACCESS) },
                        onOpenAbout = { navController.navigate(Routes.ABOUT) },
                        onOpenProxy = { navigateSingleTop(Routes.PROXY_MANAGER) },
                        onOpenSavedMessages = { navigateSingleTop(Routes.SAVED_MESSAGES) },
                        onNewMessage = { navController.navigate(Routes.savedMessageEditor(Routes.MESSAGE_EDITOR_NEW)) },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }

            composable(Routes.PLUS_MENU) {
                PlusMenuScreen(
                    onBack = { navController.popBackStack() },
                    onCustomClick = { navigateSingleTop(Routes.ADD_VPN) },
                    onImportClick = openImportPicker,
                    onScanQrClick = { navigateSingleTop(Routes.QR_SCAN) },
                    onExportClick = { navigateSingleTop(Routes.EXPORT_SELECT) },
                )
            }

            composable(Routes.ADD_VPN) {
                AddVpnScreen(
                    onBack = { navController.popBackStack() },
                    onNext = { protocol ->
                        when (protocol) {
                            VpnProtocol.DNSTT -> navigateSingleTop(Routes.DNSTT_SSH)
                            else -> navigateSingleTop(Routes.protocolEditor(protocol))
                        }
                    },
                )
            }

            composable(
                route = Routes.PROTOCOL_EDITOR_PATTERN,
                arguments = listOf(navArgument("protocol") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("protocol").orEmpty()
                val protocol = VpnProtocol.fromStored(Uri.decode(raw)) ?: VpnProtocol.VLESS
                ProtocolEditorScreen(
                    graph = graph,
                    protocol = protocol,
                    onBack = { navController.popBackStack() },
                    onPickProxy = { proxyType -> navController.navigate(Routes.proxyManagerPick(proxyType)) },
                    onSaved = {
                        val popped = navController.popBackStack(Routes.CONFIGS, inclusive = false)
                        if (!popped) navController.popBackStack(Routes.HOME, inclusive = false)
                        scope.launch {
                            snackbarHostState.showSnackbar("${protocol.displayName} configuration saved")
                        }
                    },
                )
            }

            // One entry point for "edit this saved config": resolves the protocol
            // and shows the DNSTT + SSH editor or the protocol editor. The lookup
            // runs in a Composables-owned effect, so navigation is synchronous.
            composable(
                route = EDITOR_PATTERN,
                arguments = listOf(navArgument("configId") { type = NavType.StringType }),
            ) { entry ->
                val configId = Uri.decode(entry.arguments?.getString("configId").orEmpty())
                var resolved by remember(configId) { mutableStateOf<VpnConfig?>(null) }
                var loaded by remember(configId) { mutableStateOf(false) }
                LaunchedEffect(configId) {
                    resolved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        graph.configRepository.getConfigById(configId)
                    }
                    loaded = true
                }
                val config = resolved
                when {
                    !loaded -> Unit
                    // A locked file has no editor. The DNSTT editor prints
                    // "DNSTT + SSH" in its header unconditionally and its fields
                    // are the credentials the lock exists to hide, so this route
                    // must refuse before rendering either editor - not rely on
                    // the card menus never offering the option.
                    config != null && config.locked -> {
                        LaunchedEffect(configId) { navController.popBackStack() }
                    }
                    config == null -> {
                        // Row vanished (deleted elsewhere): fall back to the
                        // original DNSTT editor, which shows an empty form.
                        DnsttSshEditorScreen(
                            graph = graph,
                            configId = configId,
                            onBack = { navController.popBackStack() },
                            onSaved = { navController.popBackStack() },
                        )
                    }
                    config.protocol == VpnProtocol.DNSTT -> {
                        DnsttSshEditorScreen(
                            graph = graph,
                            configId = configId,
                            onBack = { navController.popBackStack() },
                            onSaved = {
                                navController.popBackStack(Routes.CONFIGS, inclusive = false)
                                scope.launch {
                                    snackbarHostState.showSnackbar("DNSTT + SSH configuration saved")
                                }
                            },
                        )
                    }
                    else -> {
                        ProtocolEditorScreen(
                            graph = graph,
                            protocol = config.protocol,
                            configId = configId,
                            onBack = { navController.popBackStack() },
                            onPickProxy = { proxyType -> navController.navigate(Routes.proxyManagerPick(proxyType)) },
                            onSaved = {
                                navController.popBackStack(Routes.CONFIGS, inclusive = false)
                                scope.launch {
                                    // `safeProtocolLabel` rather than the raw name: this
                                    // reads the same saved config the rest of the app does,
                                    // and a locked one must not be named even in passing.
                                    val label = config.safeProtocolLabel
                                        .ifBlank { "Configuration" }
                                    snackbarHostState.showSnackbar("$label saved")
                                }
                            },
                        )
                    }
                }
            }

            composable(
                route = Routes.PROTOCOL_EDIT_PATTERN,
                arguments = listOf(
                    navArgument("protocol") { type = NavType.StringType },
                    navArgument("configId") { type = NavType.StringType },
                ),
            ) { entry ->
                val rawProtocol = entry.arguments?.getString("protocol").orEmpty()
                val protocol = VpnProtocol.fromStored(Uri.decode(rawProtocol)) ?: VpnProtocol.VLESS
                val configId = Uri.decode(entry.arguments?.getString("configId").orEmpty())
                // Same rule as the editor above: a locked file is never opened
                // for editing, whatever route asked for it. The protocol here
                // comes from the route itself, so nothing in this branch can be
                // allowed to render for a locked config.
                var lockedTarget by remember(configId) { mutableStateOf(false) }
                LaunchedEffect(configId) {
                    lockedTarget = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        graph.configRepository.getConfigById(configId)?.locked == true
                    }
                }
                if (lockedTarget) {
                    LaunchedEffect(configId) { navController.popBackStack() }
                } else {
                    ProtocolEditorScreen(
                        graph = graph,
                        protocol = protocol,
                        configId = configId,
                        onBack = { navController.popBackStack() },
                        onPickProxy = { proxyType -> navController.navigate(Routes.proxyManagerPick(proxyType)) },
                        onSaved = {
                            navController.popBackStack()
                            scope.launch {
                                snackbarHostState.showSnackbar("${protocol.displayName} configuration saved")
                            }
                        },
                    )
                }
            }

            composable(Routes.PROXY_MANAGER) {
                ProxyConfigScreen(
                    graph = graph,
                    pickType = null,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.PROXY_MANAGER_PICK_PATTERN,
                arguments = listOf(navArgument("type") { type = NavType.StringType }),
            ) { entry ->
                val rawType = Uri.decode(entry.arguments?.getString("type").orEmpty())
                ProxyConfigScreen(
                    graph = graph,
                    pickType = rawType,
                    onBack = { navController.popBackStack() },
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

            composable(
                route = Routes.DNSTT_SSH_EDIT_PATTERN,
                arguments = listOf(navArgument("configId") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("configId").orEmpty()
                val configId = Uri.decode(raw)
                DnsttSshEditorScreen(
                    graph = graph,
                    configId = configId,
                    onBack = { navController.popBackStack() },
                    onSaved = {
                        navController.popBackStack()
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
                    onOpenQrShare = { navigateSingleTop(Routes.QR_SHARE) },
                )
            }

            composable(Routes.QR_SHARE) {
                QrShareScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.QR_SCAN) {
                QrScanScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onImportedReady = { navController.popBackStack() },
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

            composable(Routes.SAVED_MESSAGES) {
                SavedMessagesScreen(
                    graph = graph,
                    onBack = { navController.popBackStack() },
                    onNewMessage = { navController.navigate(Routes.savedMessageEditor(Routes.MESSAGE_EDITOR_NEW)) },
                    onEditMessage = { id -> navController.navigate(Routes.savedMessageEditor(id)) },
                )
            }

            composable(
                route = Routes.MESSAGE_EDITOR_PATTERN,
                arguments = listOf(navArgument("messageId") { type = NavType.StringType }),
            ) { entry ->
                val raw = entry.arguments?.getString("messageId").orEmpty()
                val messageId = Uri.decode(raw)
                MessageEditorScreen(
                    graph = graph,
                    messageId = messageId,
                    onBack = { navController.popBackStack() },
                    onSaved = { navController.popBackStack() },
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
