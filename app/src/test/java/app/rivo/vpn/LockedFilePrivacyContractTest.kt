package app.rivo.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A locked `.rivo` file may show only the file name the sender typed.
 *
 * These are source-reading contracts on purpose: most of this behaviour is
 * "this string must NOT appear anywhere", and a UI test cannot prove a negative
 * across every screen, log line and diagnostic path.
 */
class LockedFilePrivacyContractTest {

    private fun sourcesDir(): File {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("sources not found from ${File(".").absolutePath}")
    }

    private fun sourceFiles(): List<File> =
        File(sourcesDir(), "app/rivo/vpn")
            .walk()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    @Test
    fun `no screen or engine ever prints the words Locked configuration at a user`() {
        // That phrase told anyone holding the phone that this is a locked file —
        // and, by contrast, that an unlocked file would show its address.
        val offenders = sourceFiles()
            .filter { it.name != "VpnConfig.kt" }
            .mapNotNull { file ->
                file.readLines()
                    .withIndex()
                    .filter { (_, line) ->
                        val trimmed = line.trimStart()
                        line.contains("\"Locked configuration\"") &&
                            !trimmed.startsWith("//") &&
                            !trimmed.startsWith("*")
                    }
                    .takeIf { hits -> hits.isNotEmpty() }
                    ?.let { hits -> "${file.name}:${hits.first().index + 1}" }
            }
        assertTrue(
            "these lines print \"Locked configuration\" to the user: ${offenders.joinToString()}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `a locked config never shows a protocol badge`() {
        val model = sourceFiles().first { it.name == "VpnConfig.kt" }.readText()
        assertTrue(
            "VpnConfig.badgeLabel must fall back to LOCKED_BADGE when locked",
            model.contains("LOCKED_BADGE"),
        )
        val lockedBadge = Regex(
            "val badgeLabel: String\\s*\\n\\s*get\\(\\) = if \\(locked\\)",
        )
        assertTrue("badgeLabel lost its locked branch", lockedBadge.containsMatchIn(model))
    }

    @Test
    fun `home hides the status card while disconnected`() {
        val home = sourceFiles().first { it.name == "HomeScreen.kt" }.readText()
        assertTrue(
            "HomeScreen must not render the status card in the DISCONNECTED state",
            home.contains("connState.status != ConnectionStatus.DISCONNECTED"),
        )
    }

    @Test
    fun `no screen prints a saved config's protocol without checking for a lock`() {
        // `.protocol.displayName` on a *saved* configuration is the leak: the
        // config knows whether it is locked, and the name must not be read
        // without asking. `protocol` on its own (a VpnProtocol parameter, a
        // picker tile, a newly typed-in candidate) has no lock to respect - that
        // is the editor telling you which protocol you are editing, not the app
        // telling you what a file you were handed speaks.
        val lockAware = listOf("safeProtocolLabel", "badgeLabel", "safeShortCode")
        val offenders = mutableListOf<String>()

        sourceFiles()
            .filter { it.name.endsWith("Screen.kt") || it.name.endsWith("Host.kt") }
            .forEach { file ->
                val lines = file.readLines()
                lines.forEachIndexed { i, line ->
                    val savedConfigProtocol = Regex(
                        "\\b(cfg|config|candidate|it)\\.protocol\\.(displayName|badgeLabel|shortCode)",
                    ).containsMatchIn(line)
                    val historyLabel = line.contains("protocolLabel")
                    if (!savedConfigProtocol && !historyLabel) return@forEachIndexed
                    if (lockAware.any { line.contains(it) }) return@forEachIndexed
                    if (line.contains("locked")) return@forEachIndexed
                    // ...or on one of the lines just above, which is how the
                    // multi-line `if (cfg.locked) { ... } else { ... }` reads.
                    val above = lines.subList(maxOf(0, i - 6), i).joinToString("\n")
                    if (above.contains("locked")) return@forEachIndexed
                    offenders += "${file.name}:${i + 1} -> ${line.trim()}"
                }
            }

        assertTrue(
            "these lines print a saved config's protocol without checking `locked`:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `a locked session never logs its protocol in the tag`() {
        // The message text was scrubbed from the start and the tag was not, so
        // "DNSTT+SSH" and "sing-box" reached the ring on every line. Redactor is
        // the gate, LogRepository must actually use it, and each engine must not
        // write a log line behind the repository's back.
        val logRepository = sourceFiles().first { it.name == "LogRepository.kt" }.readText()
        assertTrue(
            "LogRepository must route the tag through Redactor.safeTag",
            logRepository.contains("val safeTag = Redactor.safeTag(tag)"),
        )
        assertFalse(
            "and must never pass the raw tag through",
            logRepository.contains("val safeTag = tag"),
        )

        val redactor = sourceFiles().first { it.name == "Redactor.kt" }.readText()
        assertTrue(
            "Redactor.safeTag must consult the locked-session flag",
            Regex("fun safeTag\\(tag: String\\): String = if \\(isLockedSession\\(\\)\\)").containsMatchIn(redactor),
        )

        val engines = listOf("DnsSshEngine.kt", "SshOnlyEngine.kt", "SingBoxEngine.kt")
        engines.forEach { name ->
            val text = sourceFiles().first { it.name == name }.readText()
            // Nothing in an engine may touch android.util.Log with a protocol tag:
            // that path bypasses the repository entirely.
            assertFalse(
                "$name must not log straight to Logcat with its protocol tag",
                Regex("android\\.util\\.Log\\.[dwei]\\(\\s*TAG").containsMatchIn(text),
            )
        }
    }

    @Test
    fun `every switch in the app uses the shared readable style`() {
        // A bare Material3 Switch falls back to defaults that are invisible when
        // OFF on this background. Only RivoSwitch may be used by screens.
        val screens = File(sourcesDir(), "app/rivo/vpn/ui")
            .walk()
            .filter { it.isFile && it.extension == "kt" }
            // RivoComponents.kt is where the one styled Switch lives, and
            // RivoTappables.kt is where the raw one is wrapped to add the tick.
            .filter { it.name != "RivoComponents.kt" && it.name != "RivoTappables.kt" }
            .toList()
        val offenders = screens.filter { file ->
            file.readLines().any { line ->
                val trimmed = line.trimStart()
                trimmed.startsWith("Switch") && trimmed.contains("Switch(") &&
                    !trimmed.startsWith("RivoSwitch(")
            }
        }.map { it.name }
        assertTrue(
            "these files use a raw Material3 Switch instead of RivoSwitch: ${offenders.joinToString()}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `the snackbar is not painted with the dark text colour`() {
        val nav = sourceFiles().first { it.name == "RivoNavHost.kt" }.readText()
        assertFalse(
            "the snackbar container must not be PrimaryText (near-black reads as an error on a light theme)",
            nav.contains("containerColor = RivoColors.PrimaryText"),
        )
        // The system navigation bar is hidden app-wide (immersive; see
        // MainActivity), so it reserves nothing and the snackbar no longer
        // pads against it. It clears the app's own flush bottom bar instead:
        // the Scaffold places the snackbar host above the bottomBar slot and
        // the modifier adds its own clearance above that.
        assertTrue(
            "snackbar must keep the bottom-bar clearance branch",
            nav.contains("if (screenHasBottomBar) 8.dp else 24.dp"),
        )
    }

    @Test
    fun `the About screen has one source of truth for the telegram links`() {
        val about = sourceFiles().first { it.name == "AboutScreen.kt" }.readText()
        assertTrue(
            "the channel constant must point at the channel",
            about.contains("TELEGRAM_CHANNEL_URL = \"https://t.me/RivoDev\""),
        )
        assertTrue(
            "the developer constant must point at the developer",
            about.contains("TELEGRAM_DEVELOPER_URL = \"https://t.me/ItsRivo\""),
        )
        // Every t.me occurrence must be one of the two constants; nothing may be
        // typed inline at a call site again.
        val inlineTelegram = about.lines().filter { line ->
            line.contains("t.me/") && !line.contains("TELEGRAM_")
        }
        assertTrue(
            "AboutScreen hardcodes a t.me URL outside the constants: ${inlineTelegram.joinToString()}",
            inlineTelegram.isEmpty(),
        )
        assertFalse(
            "the Supported protocols card was removed on request",
            about.contains("Supported protocols"),
        )
    }

    @Test
    fun `the settings screen keeps non-working options at the bottom`() {
        val settings = sourceFiles().first { it.name == "SettingsScreen.kt" }.readText()
        assertTrue(
            "Settings must label the unfinished group honestly",
            settings.contains("Not working yet"),
        )
        assertTrue(
            "Settings sections must collapse",
            settings.contains("SettingsAccordion"),
        )
    }

    @Test
    fun `the diagnostic report never writes a credential`() {
        val report = sourceFiles().first { it.name == "DiagnosticReport.kt" }.readText()
        listOf(
            "config.password",
            "config.username",
            "config.host",
            "config.nameserver",
            "config.privateKey",
        ).forEach { forbidden ->
            assertFalse(
                "DiagnosticReport must not include $forbidden",
                report.contains(forbidden),
            )
        }
        assertFalse(
            "the report has no log section any more, so it must not read the ring",
            report.contains("liveMemoryLogs"),
        )
        assertFalse(
            "nor should the JSON carry a logs array",
            report.contains("\"logs\": ["),
        )
        assertTrue(
            "a locked config's protocol must be counted privately, never grouped by name",
            report.contains("kept private for locked configs"),
        )
        assertTrue(
            "the protocol grouping must skip locked configs",
            report.contains("filterNot { it.locked }"),
        )
    }

    // ---------------------------------------------------------------- v1.1.20

    @Test
    fun `home hides the status card once the tunnel is up`() {
        // The card used to sit under the ring saying "Protected connection", which
        // repeated what the green blob already says. It now earns its space only
        // where it carries something the user cannot get elsewhere.
        val home = sourceFiles().first { it.name == "HomeScreen.kt" }.readText()
        assertTrue(
            "HomeScreen must exclude CONNECTED from the status card",
            home.contains("connState.status != ConnectionStatus.CONNECTED"),
        )
        assertTrue(
            "and DISCONNECTED, so it is not shown on an idle screen either",
            home.contains("connState.status != ConnectionStatus.DISCONNECTED"),
        )
    }

    @Test
    fun `connecting a locked file shows its file name and nothing else`() {
        val home = sourceFiles().first { it.name == "HomeScreen.kt" }.readText()
        assertTrue(
            "a locked file mid-handshake must be keyed off lockedActive",
            home.contains("val lockedConnecting = lockedActive"),
        )
        assertTrue(
            "its subtitle must be a bare Connecting / Reconnecting, never a stage",
            home.contains("\"Reconnecting…\"") || home.contains("Reconnecting…"),
        )
        assertTrue(
            "engine stages are still scrubbed for locked files",
            home.contains("Redactor.scrubLockedStage"),
        )
    }

    @Test
    fun `a locked file is never offered for export anywhere`() {
        // The user's rule: a locked file is imported to be used, never passed on.
        // There used to be a guard here that hid the password/recipients/expiry
        // controls — it was the right idea in the wrong place, because the file
        // could still reach the composer (and did, whenever the sender had set no
        // expiry). The file now never gets that far.
        val selection = sourceFiles().first { it.name == "ExportSelectionScreen.kt" }.readText()
        assertTrue(
            "the selection list must filter locked files out",
            selection.contains("VpnConfig.exportable("),
        )
        val configs = sourceFiles().first { it.name == "ConfigsScreen.kt" }.readText()
        assertTrue(
            "the row menu must not offer Export for a locked file",
            configs.contains("if (config.canBeExported)"),
        )
        assertTrue(
            "bulk export must drop locked ids",
            configs.contains(".filter { it.id in selectedIds && it.canBeExported }"),
        )
        // Every target kind in the exporter, including a whole collection.
        val export = sourceFiles().first { it.name == "ExportScreen.kt" }.readText()
        // "all", "ids:", "collection:" and the final sanity pass over whatever
        // the target resolved to. Four, and each of them is load bearing.
        assertEquals(
            "every target kind and the final sanity pass must filter",
            4,
            Regex("VpnConfig\\.exportable\\(").findAll(export).count(),
        )
    }

    @Test
    fun `the file writer refuses a locked config outright`() {
        val format = File(sourcesDir(), "app/rivo/vpn/core/fileformat/RivoFileFormat.kt").readText()
        assertTrue(
            "RivoFileFormat.write must reject a locked config, so a caller that " +
                "forgets a filter cannot leak one",
            format.contains("require(configs.none { it.locked })"),
        )
    }

    @Test
    fun `a locked session records no log line, and there is no log viewer left`() {
        val repo = File(sourcesDir(), "app/rivo/vpn/data/repository/LogRepository.kt").readText()
        assertTrue(
            "LogRepository must drop every line while a locked session is in play",
            repo.contains("if (Redactor.isLockedSession()) return"),
        )
        val screens = File(sourcesDir(), "app/rivo/vpn/ui")
            .walk()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.name }
            .toSet()
        assertFalse("the Logs screen was removed", screens.contains("LogsScreen.kt"))
        val nav = sourceFiles().first { it.name == "RivoNavHost.kt" }.readText()
        assertFalse("no route may still point at a log viewer", nav.contains("Routes.LOGS"))
        val home = sourceFiles().first { it.name == "HomeScreen.kt" }.readText()
        assertFalse("Home must not link to a log viewer", home.contains("onOpenLogs"))
        val settings = sourceFiles().first { it.name == "SettingsScreen.kt" }.readText()
        assertFalse("Settings must not offer Debug logs", settings.contains("Debug logs"))
        assertFalse("nor a log viewer row", settings.contains("Open log viewer"))
    }

    @Test
    fun `a locked file shows its name and a padlock, never its protocol marker`() {
        val configs = sourceFiles().first { it.name == "ConfigsScreen.kt" }.readText()
        assertFalse(
            "the 'DN' / 'VL' marker names the protocol, so it must not be printed for a locked file",
            configs.contains("config.protocol.shortCode"),
        )
        assertTrue(
            "a padlock takes its place",
            configs.contains("if (config.locked) {") && configs.contains("Icons.Filled.Lock"),
        )
        val model = sourceFiles().first { it.name == "VpnConfig.kt" }.readText()
        assertTrue(
            "and the model offers a safe accessor for anything that must be printed",
            model.contains("val safeProtocolLabel: String") && model.contains("val safeShortCode: String"),
        )
    }

    @Test
    fun `the raw URL is never rendered on the recipient's surfaces`() {
        val card = sourceFiles().first { it.name == "SenderMessageCard.kt" }.readText()
        assertTrue("the button text must come from buttonLabel()", card.contains("buttonLabel()"))
        assertFalse("the link itself must never be the button's text", card.contains("text = rawLink"))
        val home = sourceFiles().first { it.name == "HomeScreen.kt" }.readText()
        assertFalse("Home must not print sourceLink directly", home.contains("text = activeLink"))
    }

    @Test
    fun `every recipient surface draws the same message card`() {
        listOf("ImportDialogHost.kt", "HomeScreen.kt", "ExportScreen.kt").forEach { name ->
            val source = sourceFiles().first { it.name == name }.readText()
            assertTrue(
                "$name must render the shared SenderMessageCard so the preview cannot drift",
                source.contains("SenderMessageCard("),
            )
        }
    }

    @Test
    fun `turning the message section off hides it without editing sent files`() {
        val export = sourceFiles().first { it.name == "ExportScreen.kt" }.readText()
        assertTrue(
            "the section is guarded by the setting",
            export.contains("if (messageSectionEnabled) {"),
        )
        val settings = sourceFiles().first { it.name == "SettingsScreen.kt" }.readText()
        assertTrue(
            "Settings must say plainly what turning it off does",
            settings.contains("Sent files keep theirs"),
        )
    }

    @Test
    fun `the message library ships empty`() {
        // A house example message would be sent by people who never wrote one,
        // advertising something the user never agreed to.
        val model = sourceFiles().first { it.name == "AppSettings.kt" }.readText()
        assertTrue(
            "messagePresets must default to an empty list",
            model.contains("val messagePresets: List<MessagePreset> = emptyList()"),
        )
    }

    @Test
    fun `the launch icon, splash and header all come from one geometry`() {
        val home = sourceFiles().first { it.name == "HomeScreen.kt" }.readText()
        assertTrue(
            "Home's header must use the generated splash asset",
            home.contains("R.drawable.ic_splash_logo"),
        )
        val themed = File(sourcesDir().parentFile, "res/mipmap-anydpi-v26/ic_launcher.xml")
        assertTrue("the adaptive icon must exist", themed.isFile)
        assertTrue(
            "and it must declare a monochrome layer for themed icons",
            themed.readText().contains("<monochrome android:drawable=\"@drawable/ic_launcher_monochrome\""),
        )
    }
    @Test
    fun `no engine or tool names the protocol of a locked config`() {
        // The screen scan covers screens. The protocol also reaches a screen from
        // the engines (failure and stage text are drawn on Home's status card)
        // and from the Config Tester in Tools. Both leaked.
        val offenders = mutableListOf<String>()
        sourceFiles()
            .filter {
                it.name.endsWith("Engine.kt") ||
                    it.name.endsWith("ConfigBuilder.kt") ||
                    it.name.endsWith("ConfigTester.kt") ||
                    it.name.endsWith("NetworkTools.kt")
            }
            .forEach { file ->
                val lines = file.readLines()
                lines.forEachIndexed { i, line ->
                    if (!line.contains(".protocol.displayName")) return@forEachIndexed
                    val window = lines.subList(maxOf(0, i - 6), i + 1).joinToString("\n")
                    if (window.contains("locked")) return@forEachIndexed
                    offenders += "${file.name}:${i + 1} -> ${line.trim()}"
                }
            }
        assertTrue(
            "these name a protocol without checking `locked`:\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `a locked config is never opened in an editor`() {
        // The DNSTT editor prints "DNSTT + SSH" in its header by construction and
        // its fields are the credentials the lock exists to hide, so the routes
        // must refuse before rendering either editor - not rely on the card menus
        // never offering the option.
        val nav = sourceFiles().first { it.name == "RivoNavHost.kt" }.readText()
        assertTrue(
            "the EDITOR_PATTERN destination must bail out for a locked config",
            nav.contains("config != null && config.locked"),
        )
        assertTrue(
            "the PROTOCOL_EDIT_PATTERN destination must bail out for a locked config",
            nav.contains("var lockedTarget by remember"),
        )
    }

    @Test
    fun `search never matches a field a locked file does not show`() {
        // Typing "dnstt", a host, or a username into the Configs search used to
        // return a locked file - revealing exactly what its card hides.
        val configs = sourceFiles().first { it.name == "ConfigsScreen.kt" }.readText()
        listOf(
            "cfg.host.lowercase()",
            "cfg.username.lowercase()",
            "cfg.protocol.displayName.lowercase()",
        ).forEach { field ->
            val idx = configs.indexOf(field)
            assertTrue("expected the search to mention $field", idx >= 0)
            val guarded = configs.substring(maxOf(0, idx - 400), idx).contains("!cfg.locked")
            assertTrue("$field must sit inside the `!cfg.locked` guard", guarded)
        }
    }

    @Test
    fun `the connection state never carries the protocol of a locked session`() {
        // Home's badge was guarded, but `activeProtocol` is a public field of a
        // data class: any consumer could print it. The holder withholds it.
        val holder = sourceFiles().first { it.name == "ConnectionStateHolder.kt" }.readText()
        val assignments = Regex("activeProtocol = ([^,\n]+)").findAll(holder).map { it.groupValues[1] }.toList()
        assertTrue("expected the holder to assign activeProtocol", assignments.isNotEmpty())
        assignments.forEach { value ->
            assertTrue(
                "every activeProtocol assignment must go through protocolFor(); found: $value",
                value.contains("protocolFor("),
            )
        }
        assertTrue(
            "markActiveLocked must withdraw an already-published protocol",
            holder.contains("activeProtocol = protocolFor(current.activeProtocol, locked)"),
        )
    }

    @Test
    fun `the notification never names a protocol`() {
        // The status notification was fed the engine's raw stage text, and the
        // error notification was fed redactForLocked() - which keeps the protocol
        // name on purpose. A locked file announced itself on the lock screen.
        val service = sourceFiles().first { it.name == "RivoVpnService.kt" }.readText()

        assertTrue(
            "both notification builders must pass their text through notificationSafe",
            service.contains("val safeText = notificationSafe(error, currentConfig)") &&
                service.contains("val safeText = notificationSafe(text, currentConfig)"),
        )
        assertTrue(
            "the engine's stage text must be scrubbed when the config is locked",
            service.contains("Redactor.scrubLockedStage(stage)"),
        )
        assertTrue(
            "in particular the stage must not reach updateNotification raw",
            !service.contains("updateNotification(stage, settings)"),
        )

        // And the scrubber itself must cover every protocol the app can carry.
        val redactor = sourceFiles().first { it.name == "Redactor.kt" }.readText()
        assertTrue(
            "the protocol scrubber must be derived from VpnProtocol, not a hand-written list",
            redactor.contains("for (protocol in VpnProtocol.entries) add(protocol.displayName)"),
        )
        listOf("Proxy", "RAW config").forEach { name ->
            assertFalse(
                "the old hard-written list missed $name; it must not come back",
                redactor.contains("dnstt|ssh|vless|vmess|trojan"),
            )
        }
    }

    @Test
    fun `the protocol badge cannot be drawn without being told what to say`() {
        // It defaulted to "DNSTT + SSH", so a call site that forgot the argument
        // printed a protocol name - the wrong one, and for locked files too.
        val components = sourceFiles().first { it.name == "RivoComponents.kt" }.readText()
        val signature = components.substringAfter("fun ProtocolBadge(").substringBefore(") {")
        assertFalse(
            "ProtocolBadge must not have a default text: $signature",
            signature.contains("text: String ="),
        )
        assertTrue(
            "and its text parameter must be declared: $signature",
            signature.contains("text: String,"),
        )
    }

}
