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
    fun `every state that carries a stage also carries the locked flag`() {
        // The bug: setConnecting() built a fresh ConnectionState without
        // activeLocked, so Home treated a locked handshake as unlocked and
        // printed the engine's raw stage text plus the protocol badge.
        val holder = sourceFiles().first { it.name == "ConnectionStateHolder.kt" }.readText()
        for (fn in listOf("fun setConnecting(", "fun setReconnecting(", "fun setBlocked(")) {
            val start = holder.indexOf(fn)
            assertTrue("$fn disappeared", start >= 0)
            val body = holder.substring(start, holder.indexOf("\n    }", start))
            assertTrue("$fn does not accept a locked flag", body.contains("locked: Boolean"))
            assertTrue("$fn does not store activeLocked", body.contains("activeLocked"))
        }

        // The service must pass it, not rely on the default.
        val service = sourceFiles().first { it.name == "RivoVpnService.kt" }.readText()
        assertTrue(
            "the service connects without telling the holder the file is locked",
            service.contains("locked = config.locked"),
        )
        assertTrue(
            "the service reconnects without telling the holder the file is locked",
            service.contains("locked = cfg.locked"),
        )
        // And the stage text itself must be scrubbed on the way out.
        assertTrue(
            "stage text reaches the UI unscrubbed",
            service.contains("Redactor.scrubLockedStage"),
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
}
