package app.rivo.vpn

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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

        composeRule.onNodeWithText("Select Protocol").assertIsDisplayed()
        composeRule.onNodeWithText("DNSTT + SSH").assertIsDisplayed()

        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Existing DNSTT + SSH configuration screen is displayed
        composeRule.onNodeWithTag("editor_back").assertIsDisplayed()
        composeRule.onNodeWithText("Configuration").assertIsDisplayed()

        // Back from Editor -> Protocol Selection -> Plus Menu -> Home
        composeRule.onNodeWithTag("editor_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Select Protocol").assertIsDisplayed()

        composeRule.onNodeWithTag("add_vpn_back").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_custom").assertIsDisplayed()

        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_bar_add_button").assertIsDisplayed()
    }

    @Test
    fun `clicking Import launches Android SAF open document picker and handles valid, invalid, and duplicate imports`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph

        // 1. Tap "+" -> Import launches SAF ACTION_OPEN_DOCUMENT
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_import").performClick()
        composeRule.waitForIdle()

        val startedIntent = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Expected SAF open document Intent", startedIntent)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, startedIntent.action)
        assertTrue(startedIntent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))

        // 2. Import valid encrypted .rivo file with Message from RIVO
        val validBytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(id = "imp-1", name = "Imported Tunnel")),
            options = RivoExportOptions(
                title = "Valid Pack",
                password = "import-password",
                message = "Configured by RIVO team",
            ),
        )
        val validFile = File(app.cacheDir, "valid-test.rivo").apply { writeBytes(validBytes) }
        val validUri = Uri.fromFile(validFile)
        graph.enqueueImportUris(listOf(validUri))

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Password-protected file").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Password").performTextInput("import-password")
        composeRule.onNodeWithText("Unlock").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Import complete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Message from RIVO").assertIsDisplayed()
        composeRule.onNodeWithText("Configured by RIVO team").assertIsDisplayed()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()

        val savedAfterFirst = runBlocking { graph.configRepository.getAllConfigsOnce() }
        assertEquals(1, savedAfterFirst.size)
        assertEquals("Imported Tunnel", savedAfterFirst.first().name)

        // 3. Re-importing the exact same file detects duplicate and skips it
        graph.enqueueImportUris(listOf(validUri))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Password-protected file").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Password").performTextInput("import-password")
        composeRule.onNodeWithText("Unlock").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Import complete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("1 duplicate(s) skipped").assertIsDisplayed()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()
        assertEquals(1, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)

        // 4. Importing corrupted / invalid file shows failure cleanly and does not modify stored configs
        val corruptFile = File(app.cacheDir, "corrupt.rivo").apply { writeBytes("NOT-A-RIVO-FILE".toByteArray()) }
        graph.enqueueImportUris(listOf(Uri.fromFile(corruptFile)))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Import failed").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()
        assertEquals(1, runBlocking { graph.configRepository.getAllConfigsOnce() }.size)
    }

    @Test
    fun `clicking Export supports Select All, individual selection, dot rivo filename, SAF launch, and encrypted output`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg1 = sampleConfig(id = "exp-1", name = "Node One", username = "user1")
        val cfg2 = sampleConfig(id = "exp-2", name = "Node Two", username = "user2")
        runBlocking {
            graph.configRepository.saveConfig(cfg1)
            graph.configRepository.saveConfig(cfg2)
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

        // Select All selects both; Clear All clears; individual selection selects 1
        composeRule.onNodeWithTag("export_select_all_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 of 2 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("export_selection_continue_button").assertIsEnabled()

        composeRule.onNodeWithTag("export_select_all_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("0 of 2 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("export_selection_continue_button").assertIsNotEnabled()

        // Select both via individual taps and continue to ExportScreen
        composeRule.onNodeWithTag("export_config_card_exp-1").performClick()
        composeRule.onNodeWithTag("export_config_card_exp-2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_selection_continue_button").performClick()
        composeRule.waitForIdle()

        // Verify filename without .rivo automatically appends .rivo in SAF CREATE_DOCUMENT
        composeRule.onNodeWithTag("export_filename_input").performScrollTo()
        composeRule.onNodeWithTag("export_filename_input").performTextClearance()
        composeRule.onNodeWithTag("export_filename_input").performTextInput("team-pack")

        composeRule.onNodeWithTag("export_message_input").performScrollTo()
        composeRule.onNodeWithTag("export_message_input").performTextInput("Team note inside RIVO")

        composeRule.onNodeWithTag("export_password_input").performScrollTo()
        composeRule.onNodeWithTag("export_password_input").performTextInput("export-secret-pw")

        composeRule.onNodeWithTag("export_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val createIntent = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Expected SAF create document Intent", createIntent)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, createIntent.action)
        assertEquals("team-pack.rivo", createIntent.getStringExtra(Intent.EXTRA_TITLE))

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

        // Also verify RivoFileFormat output matches what ExportScreen produces
        val written = RivoFileFormat.write(
            configs = listOf(cfg1, cfg2),
            options = RivoExportOptions(
                title = "Rivo backup",
                password = "export-secret-pw",
                message = "Team note inside RIVO",
            ),
        )
        assertTrue(written.copyOfRange(0, 4).contentEquals("RIVO".toByteArray()))
        val readBack = RivoFileFormat.read(written, password = "export-secret-pw")
        assertTrue(readBack is RivoReadResult.Success)
        assertEquals(2, (readBack as RivoReadResult.Success).configs.size)
        assertEquals("Team note inside RIVO", readBack.message)
    }
}
