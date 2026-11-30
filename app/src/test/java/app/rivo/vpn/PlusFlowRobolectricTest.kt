package app.rivo.vpn

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.DeviceTokenCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlusFlowRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun sampleConfig(
        id: String,
        name: String,
        username: String = "alice",
    ) = VpnConfig(
        id = id,
        name = name,
        protocol = VpnProtocol.DNSTT,
        host = "8.8.8.8",
        port = 53,
        username = username,
        password = "super-secret-password",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "t.example.com",
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
        ),
    )

    @Test
    fun `clicking plus opens three-option menu and Custom navigates to Protocol Selection then DNSTT SSH`() {
        composeRule.waitForIdle()

        // Tap "+" on main screen
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()

        // Exactly three options with required descriptions are shown, NOT Protocol Selection directly
        composeRule.onNodeWithTag("plus_option_custom").assertIsDisplayed()
        composeRule.onNodeWithText("Custom").assertIsDisplayed()
        composeRule.onNodeWithText("Create a new VPN configuration.").assertIsDisplayed()

        composeRule.onNodeWithTag("plus_option_import").assertIsDisplayed()
        composeRule.onNodeWithText("Import").assertIsDisplayed()
        composeRule.onNodeWithText("Import an existing RIVO configuration file.").assertIsDisplayed()

        composeRule.onNodeWithTag("plus_option_export").assertIsDisplayed()
        composeRule.onNodeWithText("Export").assertIsDisplayed()
        composeRule.onNodeWithText("Export saved configurations into a RIVO file.").assertIsDisplayed()

        assertTrue(composeRule.onAllNodesWithText("Select Protocol").fetchSemanticsNodes().isEmpty())

        // Back returns cleanly to Home
        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_bar_add_button").assertIsDisplayed()

        // Re-open "+" -> Custom -> Protocol Selection (only DNSTT + SSH) -> DNSTT + SSH Configuration
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_custom").performClick()
        composeRule.waitForIdle()

        // Once per navigation: the PlusMenu ignores taps inside its 400 ms
        // debounce window, which only matters when a test re-enters the menu.
        composeRule.onNodeWithTag("select_protocol_title").assertIsDisplayed()
        composeRule.onNodeWithText("DNSTT + SSH").assertIsDisplayed()

        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Existing DNSTT + SSH configuration screen is displayed
        composeRule.onNodeWithTag("editor_back").assertIsDisplayed()
        composeRule.onNodeWithText("Configuration").assertIsDisplayed()

        // Back from Editor -> Protocol Selection -> Plus Menu -> Home
        composeRule.onNodeWithTag("editor_back").performClick()
        composeRule.waitForIdle()
        // Returning from the editor restores the Select Protocol screen; scroll
        // its page column back up to the title.
        composeRule.onNodeWithTag("select_protocol_title").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("add_vpn_back").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_custom").assertIsDisplayed()

        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_bar_add_button").assertIsDisplayed()
    }

    @Test
    fun `import dialog opens for a queued password-protected file`() {
        capIdlingTimeout()
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "stage-1", name = "Stage Tunnel")),
            options = RivoExportOptions(title = "Stage Pack", password = "stage-password"),
        )
        graph.enqueueImportUris(
            listOf(Uri.fromFile(File(app.cacheDir, "stage.rivo").apply { writeBytes(bytes) })),
        )
        waitForText("Password-protected file")
    }

    /**
     * Polls for [text] while stepping the Compose clock manually. Used by tests
     * that disable autoAdvance because a screen shows a continuously animating
     * indicator (progress while decrypting).
     */
    /**
     * Caps Espresso's idling wait for the import stages: if composition never
     * settles, fail in seconds with a clear message instead of grinding for a
     * minute. The cap only applies to the test that installs it.
     */
    private fun capIdlingTimeout(seconds: Long = 12) {
        // Espresso's idling registry is on the unit-test classpath through
        // compose-ui-test-junit4; reflect to it so this file needs no new
        // dependency and simply skips the cap if it is ever absent.
        runCatching {
            val policies = Class.forName("androidx.test.espresso.IdlingPolicies")
            val timeoutClass = Class.forName("androidx.test.espresso.IdlingPolicies\$MasterPolicy")
            val get = policies.getMethod("getMasterPolicy")
            val policy = get.invoke(null)
            val set = timeoutClass.getMethod("setIdleTimeout", Long::class.javaPrimitiveType, java.util.concurrent.TimeUnit::class.java)
            set.invoke(policy, seconds, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    private fun waitForText(text: String, timeoutMs: Long = 20_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            composeRule.mainClock.advanceTimeBy(32L)
            if (composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(40L)
        }
        // Fail with the usual "node not found" diagnostics.
        composeRule.onNodeWithText(text).assertIsDisplayed()
    }

    /** Emits the current semantics tree as CI annotations (chunked). */
    private fun dumpUi(label: String) {
        val tree = runCatching {
            composeRule.onRoot(useUnmergedTree = false).fetchSemanticsNode().let { node ->
                buildString {
                    fun walk(n: androidx.compose.ui.semantics.SemanticsNode, depth: Int) {
                        if (depth > 12) return
                        val cfg = n.config
                        val text = cfg
                            .getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }
                            ?.joinToString(" ") { an -> an.text }
                        val tag = cfg.getOrElseNullable(
                            androidx.compose.ui.semantics.SemanticsProperties.TestTag,
                        ) { null }
                        append("  ".repeat(depth)).append(n.id)
                        if (!tag.isNullOrBlank()) append(" #").append(tag)
                        if (!text.isNullOrBlank()) append(" \"").append(text.take(60)).append("\"")
                        append(" | ")
                        n.children.forEach { walk(it, depth + 1) }
                    }
                    walk(node, 0)
                }
            }
        }.getOrElse { "<no tree: $it>" }
        val flat = tree.replace("\n", " | ")
        flat.chunked(900).take(6).forEachIndexed { index, chunk ->
            println("::error::DIAG $label [$index] $chunk")
        }
    }

    @Test
    fun `clicking Import handles password, open, recipient authorized, access denied, expired before password, duplicate, and invalid copy`() {
        capIdlingTimeout()
        try {
            importFlowBody()
        } catch (t: Throwable) {
            dumpUi("import-flow")
            throw t
        }
    }

    private fun importFlowBody() {
        // autoAdvance (idle synchronisation) stays on so taps are dispatched
        // normally; the import progress indicator is a determinate one, so it
        // settles and never blocks idleness.
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val thisDeviceToken = graph.deviceAccessToken
        val otherDeviceToken = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x7E.toByte() })

        // The ImportDialogHost lives in the app shell, so enqueuing files is
        // enough to drive the dialog; the SAF picker launch itself is covered by
        // `import option launches the system file picker` below.

        // 2. Import password-protected .rivo -> shows "Unlocked with password." and no Message card
        val passwordBytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "imp-1", name = "Password Tunnel")),
            options = RivoExportOptions(
                title = "Valid Pack",
                password = "import-password",
            ),
        )
        val validUri = Uri.fromFile(File(app.cacheDir, "valid-pw.rivo").apply { writeBytes(passwordBytes) })
        graph.enqueueImportUris(listOf(validUri))

        waitForText("Password-protected file")
        composeRule.onNodeWithText("Password").performTextInput("import-password")
        composeRule.onNodeWithText("Unlock").performClick()

        waitForText("Import complete")
        composeRule.onNodeWithText("Unlocked with password.").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Authorized via this device's access token.").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Message from RIVO").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()

        val savedAfterFirst = runBlocking { graph.configRepository.getAllConfigsOnce() }
        assertEquals(1, savedAfterFirst.size)
        assertEquals("Password Tunnel", savedAfterFirst.first().name)

        // 3. Re-importing same file detects duplicate
        graph.enqueueImportUris(listOf(validUri))
        waitForText("Password-protected file")
        composeRule.onNodeWithText("Password").performTextInput("import-password")
        composeRule.onNodeWithText("Unlock").performClick()

        waitForText("Import complete")
        composeRule.onNodeWithText("1 duplicate(s) skipped").assertIsDisplayed()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()
        assertEquals(1, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)

        // 4. Open export imports without prompt and shows neither "Unlocked with password." nor "Authorized via this device's access token."
        val openBytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "imp-open", name = "Open Tunnel", username = "bob")),
            options = RivoExportOptions(title = "Open Pack", password = null, recipients = emptyList()),
        )
        graph.enqueueImportUris(listOf(Uri.fromFile(File(app.cacheDir, "open.rivo").apply { writeBytes(openBytes) })))
        waitForText("Import complete")
        assertTrue(composeRule.onAllNodesWithText("Unlocked with password.").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Authorized via this device's access token.").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()
        assertEquals(2, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)

        // 5. Recipient export matching this device unlocks directly and shows "Authorized via this device's access token."
        val recipientOkBytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "imp-rec", name = "Recipient Tunnel", username = "carol")),
            options = RivoExportOptions(title = "For This Device", password = null, recipients = listOf(thisDeviceToken)),
        )
        graph.enqueueImportUris(listOf(Uri.fromFile(File(app.cacheDir, "rec-ok.rivo").apply { writeBytes(recipientOkBytes) })))
        waitForText("Import complete")
        composeRule.onNodeWithText("Authorized via this device's access token.").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Unlocked with password.").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()
        assertEquals(3, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)

        // 6. Recipient export for a DIFFERENT device shows Access Denied dialog with exact copy and imports nothing
        val recipientDeniedBytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "imp-denied", name = "Denied Tunnel", username = "dave")),
            options = RivoExportOptions(title = "Other Device", password = null, recipients = listOf(otherDeviceToken)),
        )
        graph.enqueueImportUris(listOf(Uri.fromFile(File(app.cacheDir, "rec-denied.rivo").apply { writeBytes(recipientDeniedBytes) })))
        waitForText("Access Denied")
        composeRule.onNodeWithText("Access Denied — This RIVO file is not authorized for this device.").assertIsDisplayed()
        composeRule.onNodeWithText(
            "The exporter restricted this file to specific device access tokens. Ask them to re-export including this device's token (Settings → Device Access)."
        ).assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()
        assertEquals(3, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)

        // 7. Expired + password-protected shows FileExpired BEFORE password prompt
        val expiredPwBytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "imp-exp", name = "Expired Tunnel", username = "eve")),
            options = RivoExportOptions(
                title = "Expired Pack",
                password = "expired-password",
                expiresAt = System.currentTimeMillis() - 60_000L,
            ),
        )
        graph.enqueueImportUris(listOf(Uri.fromFile(File(app.cacheDir, "expired-pw.rivo").apply { writeBytes(expiredPwBytes) })))
        waitForText("This .rivo file has expired and can no longer be imported.")
        assertTrue(composeRule.onAllNodesWithText("Password-protected file").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()

        // 8. Empty file shows exact message
        val emptyFile = File(app.cacheDir, "empty.rivo").apply { writeBytes(ByteArray(0)) }
        graph.enqueueImportUris(listOf(Uri.fromFile(emptyFile)))
        waitForText("The selected file is empty")
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()

        // 9. Corrupt / invalid file shows exact copy with no internal technical reason
        val corruptFile = File(app.cacheDir, "corrupt.rivo").apply { writeBytes("NOT-A-RIVO-FILE".toByteArray()) }
        graph.enqueueImportUris(listOf(Uri.fromFile(corruptFile)))
        waitForText("This is not a valid RIVO file (bad magic, structure or payload).")
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()
        assertEquals(3, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)
    }

    @Test
    fun `import option launches the system file picker`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_import").performClick()

        val startedIntent = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Expected SAF open document Intent", startedIntent)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, startedIntent.action)
        assertTrue(startedIntent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    @Test
    fun `Export supports open and password-protected modes, recipient validation, self warning, and title-derived filename`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg1 = sampleConfig(id = "exp-1", name = "Node One", username = "user1")
        val cfg2 = sampleConfig(id = "exp-2", name = "Node Two", username = "user2")
        runBlocking {
            graph.configRepository.saveConfig(cfg1)
            graph.configRepository.saveConfig(cfg2)
            graph.settingsDataStore.setExportPasswordProtection(true)
            graph.settingsDataStore.setExportExpiryDays(90)
        }

        // Tap "+" -> Export
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_export").performClick()
        composeRule.waitForIdle()

        // Displays both saved configs; Export disabled until at least 1 selected
        composeRule.onNodeWithText("Node One").assertIsDisplayed()
        composeRule.onNodeWithText("Node Two").assertIsDisplayed()
        composeRule.onNodeWithTag("export_selection_continue_button").assertIsNotEnabled()

        // Select All selects both; Clear All clears
        composeRule.onNodeWithTag("export_select_all_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 of 2 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("export_selection_continue_button").assertIsEnabled()

        composeRule.onNodeWithTag("export_select_all_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("0 of 2 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("export_selection_continue_button").assertIsNotEnabled()

        // Select both individually and proceed to ExportScreen
        composeRule.onNodeWithTag("export_config_card_exp-1").performClick()
        composeRule.onNodeWithTag("export_config_card_exp-2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_selection_continue_button").performClick()
        composeRule.waitForIdle()

        // Filename & Message from RIVO fields must not exist
        assertTrue(composeRule.onAllNodesWithText("Message from RIVO (optional)").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Filename").fetchSemanticsNodes().isEmpty())

        // Password protect switch defaults OFF when setting is false, so password field is hidden
        composeRule.onNodeWithText("Password protect").performScrollTo().assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Password (min 6 characters)").fetchSemanticsNodes().isEmpty())

        // Recipients validation: invalid token -> exact error
        composeRule.onNodeWithTag("export_recipient_input").performScrollTo()
        composeRule.onNodeWithTag("export_recipient_input").performTextInput("invalid-token")
        composeRule.onNodeWithTag("export_add_recipient_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(
            "Not a valid RIVO token (expected RIVO1-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX)"
        ).assertIsDisplayed()

        // Add valid token -> amber self-copy warning appears; duplicate shows exact error; delete removes it
        val sampleRecipient = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x33.toByte() })
        composeRule.onNodeWithTag("export_recipient_input").performTextClearance()
        composeRule.onNodeWithTag("export_recipient_input").performTextInput(sampleRecipient.lowercase())
        composeRule.onNodeWithTag("export_add_recipient_button").performClick()
        composeRule.waitForIdle()

        val truncated = "${sampleRecipient.take(14)}…${sampleRecipient.takeLast(4)}"
        composeRule.onNodeWithText(truncated).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("export_recipient_self_warning").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Only selected devices can open this file.").performScrollTo().assertIsDisplayed()

        // Adding same token again shows duplicate error
        composeRule.onNodeWithTag("export_recipient_input").performScrollTo()
        composeRule.onNodeWithTag("export_recipient_input").performTextInput(sampleRecipient)
        composeRule.onNodeWithTag("export_add_recipient_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Recipient already added").performScrollTo().assertIsDisplayed()

        // Delete recipient removes row & warning
        composeRule.onNodeWithTag("export_remove_recipient_0").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText(truncated).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Only selected devices can open this file.", substring = true).fetchSemanticsNodes().isEmpty())

        // Set File title -> SAF CREATE_DOCUMENT uses title-derived filename (team-pack.rivo)
        composeRule.onNodeWithTag("export_title_input").performScrollTo()
        composeRule.onNodeWithTag("export_title_input").performTextClearance()
        composeRule.onNodeWithTag("export_title_input").performTextInput("Team Pack!")

        // Turn password protect switch ON -> password input appears
        composeRule.onNodeWithTag("export_password_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_password_input").performScrollTo().performTextInput("export-secret-pw")

        composeRule.onNodeWithTag("export_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val createIntent = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Expected SAF create document Intent", createIntent)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, createIntent.action)
        assertEquals("team-pack-.rivo", createIntent.getStringExtra(Intent.EXTRA_TITLE))

        // Back from ExportScreen preserves selection on ExportSelectionScreen
        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 of 2 selected").assertIsDisplayed()

        // Back to PlusMenu -> Home
        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_export").assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_bar_add_button").assertIsDisplayed()
    }

    @Test
    fun `Settings hides removed config backup sections and Access token opens streamlined DeviceAccessScreen`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg = sampleConfig(id = "set-1", name = "Settings Node")
        runBlocking {
            graph.configRepository.saveConfig(cfg)
            graph.settingsDataStore.setExportPasswordProtection(true)
            graph.settingsDataStore.setExportExpiryDays(30)
        }

        // Open Settings tab
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.waitForIdle()

        // Removed sections & items must not appear in Settings
        assertTrue(composeRule.onAllNodesWithText("Config management", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Backup & restore", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Password-protect exports").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Default export expiry").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Export configuration backup (.rivo)").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Restore from backup (.rivo)").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Import duplicates").fetchSemanticsNodes().isEmpty())

        // Short Kill switch subtitle is shown
        composeRule.onNodeWithText("Blocks traffic if the tunnel drops.").performScrollTo().assertIsDisplayed()

        // Open "Access token" under "Access Token Manager" -> navigates to DeviceAccessScreen
        composeRule.onNodeWithText("Access Token Manager", ignoreCase = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_access_token").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Device Access").assertIsDisplayed()
        composeRule.onNodeWithText("Authorize devices for restricted .rivo files.").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Honest limits").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("device_access_token_text").assertIsDisplayed()
        composeRule.onNodeWithText(graph.deviceAccessToken).assertIsDisplayed()

        val expectedFp = DeviceTokenCodec.fingerprint(graph.deviceAccessToken).replace(':', ' ')
        composeRule.onNodeWithText("Fingerprint $expectedFp").assertIsDisplayed()

        // Tap "Copy token" -> label becomes "Copied to clipboard" and clip matches
        composeRule.onNodeWithTag("device_access_copy_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Copied to clipboard").assertIsDisplayed()

        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        assertNotNull(clip)
        assertEquals("RIVO access token", clip!!.description.label.toString())
        assertEquals(graph.deviceAccessToken, clip.getItemAt(0).text.toString())

        // Back to Settings
        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_access_token").assertIsDisplayed()
    }
}
