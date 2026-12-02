package app.rivo.vpn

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
    fun `every switch in the app uses the shared readable style`() {
        // A bare Material3 Switch falls back to defaults that are invisible when
        // OFF on this background. Only RivoSwitch may be used by screens.
        val screens = File(sourcesDir(), "app/rivo/vpn/ui")
            .walk()
            .filter { it.isFile && it.extension == "kt" }
            // RivoComponents.kt is where the one styled Switch lives.
            .filter { it.name != "RivoComponents.kt" }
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
        assertTrue("snackbar must clear the navigation bar", nav.contains("navigationBarsPadding()"))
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
        assertTrue(
            "the report must read the already-redacted live log ring, never the raw DAO rows",
            report.contains("liveMemoryLogs"),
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
    fun `a locked file never offers password, recipients or expiry controls`() {
        val export = sourceFiles().first { it.name == "ExportScreen.kt" }.readText()
        val guardStart = export.indexOf("if (!expiryLockedBySender) {")
        val guardEnd = export.indexOf("if (expiryLockedBySender) {", guardStart)
        assertTrue("the three sender-owned controls must be behind one guard", guardStart > 0)
        assertTrue("the guard must have a read-only counterpart", guardEnd > guardStart)
        val guarded = export.substring(guardStart, guardEnd)
        // Checking the tags is what makes this a contract: a later edit that moves
        // a card out of the block fails here instead of shipping.
        listOf(
            "export_password_switch",
            "export_password_input",
            "export_recipient_input",
            "export_expiry_summary",
        ).forEach { tag ->
            assertTrue("\"$tag\" must live inside the !expiryLockedBySender guard", guarded.contains(tag))
        }
    }

    @Test
    fun `the sender's expiry is shown read-only instead`() {
        val export = sourceFiles().first { it.name == "ExportScreen.kt" }.readText()
        val guardStart = export.indexOf("if (expiryLockedBySender) {")
        assertTrue("a read-only card must exist", guardStart > 0)
        // A wide enough window to hold the whole card; a source contract that
        // breaks because a comment above it grew is a flaky test, not a bug.
        val block = export.substring(guardStart, (guardStart + 3000).coerceAtMost(export.length))
        assertTrue("it must say whose expiry it is", block.contains("Sender's expiry"))
        assertTrue("and that it cannot be changed", block.contains("cannot be changed"))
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
}
