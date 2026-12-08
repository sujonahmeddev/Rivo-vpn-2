package app.rivo.vpn

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.MessageDocument
import app.rivo.vpn.core.model.SavedMessage
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The sender's message has to arrive looking the way the preview promised.
 *
 * The pieces are unit-tested on their own (MessageLibraryAndLabelTest), but the
 * promise to the user is end-to-end: what Export draws, what the file carries,
 * and what Home shows must be one thing. This walks that path with the real
 * screens, because a preview that cannot be reached is a lie.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MessageRoundTripUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun config(linkLabel: String?) = VpnConfig(
        id = "round-trip",
        name = "Channel Node",
        protocol = VpnProtocol.VLESS,
        host = "edge.example.com",
        port = 443,
        username = "user",
        password = "secret",
        sourceMessage = "Premium access is here",
        sourceLink = "https://t.me/RivoDev",
        sourceLinkLabel = linkLabel,
        protocolData = mapOf(VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555"),
    )

    @Test
    fun `the label reaches Home and the URL is never printed`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg = config(linkLabel = "chanel")
        runBlocking {
            graph.configRepository.saveConfig(cfg)
            graph.settingsDataStore.setActiveConfigId(cfg.id)
        }
        graph.connectionStateHolder.setConnected(
            configId = cfg.id,
            configName = cfg.name,
            host = cfg.host,
            protocol = cfg.protocol,
            startedAt = System.currentTimeMillis(),
            initialPingMs = 30L,
        )
        composeRule.waitForIdle()

        // Home is one scrolling column: the notice sits under "Selected
        // configuration", so scroll to it rather than assume a screenful.
        composeRule.onNodeWithTag("home_export_message_bar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("sender_message_card").assertExists()
        // The sender's word, not the address.
        composeRule.onNodeWithText("chanel").assertIsDisplayed()
        assertTrue(
            "the raw link must not be rendered anywhere on Home",
            composeRule.onAllNodesWithText("https://t.me/RivoDev", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `a link with no label still gets a named button`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg = config(linkLabel = null)
        runBlocking {
            graph.configRepository.saveConfig(cfg)
            graph.settingsDataStore.setActiveConfigId(cfg.id)
        }
        graph.connectionStateHolder.setConnected(
            configId = cfg.id,
            configName = cfg.name,
            host = cfg.host,
            protocol = cfg.protocol,
            startedAt = System.currentTimeMillis(),
            initialPingMs = 30L,
        )
        composeRule.waitForIdle()

        // Files written before the label existed must still get a readable
        // button rather than a URL.
        composeRule.onNodeWithText("Join channel").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("https://t.me/RivoDev", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `a locked file shows the name its sender typed while it links`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg = config(linkLabel = "chanel").copy(locked = true)
        runBlocking {
            graph.configRepository.saveConfig(cfg)
            graph.settingsDataStore.setActiveConfigId(cfg.id)
        }
        graph.connectionStateHolder.setConnecting(
            configId = cfg.id,
            configName = cfg.name,
            host = cfg.host,
            protocol = cfg.protocol,
            locked = true,
        )
        composeRule.waitForIdle()

        // The card is the file's only visible identity while it connects, and it
        // is already on screen when the screen has no ring to draw.
        composeRule.onNodeWithTag("home_status_card").assertIsDisplayed()
        // The name appears twice — the status card and "Selected configuration" —
        // so assert on the set, not on a single node.
        assertTrue(
            "the sender's chosen file name is shown",
            composeRule.onAllNodesWithText(cfg.name).fetchSemanticsNodes().isNotEmpty(),
        )
        composeRule.onNodeWithText("Connecting…").assertExists()
        // The engine's stage words would name the protocol the lock hides.
        assertTrue(
            "a locked file must not name its protocol while connecting",
            composeRule.onAllNodesWithText("VLESS", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `the status card is gone once it works`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg = config(linkLabel = "chanel")
        runBlocking {
            graph.configRepository.saveConfig(cfg)
            graph.settingsDataStore.setActiveConfigId(cfg.id)
        }
        graph.connectionStateHolder.setConnected(
            configId = cfg.id,
            configName = cfg.name,
            host = cfg.host,
            protocol = cfg.protocol,
            startedAt = System.currentTimeMillis(),
            initialPingMs = 30L,
        )
        composeRule.waitForIdle()
        assertTrue(
            "a connected Home must not repeat itself in a status card",
            composeRule.onAllNodesWithTag("home_status_card").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `the saved-message library is offered and turning the setting off hides it`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        runBlocking {
            graph.savedMessageStore.snapshot().forEach { graph.savedMessageStore.delete(it.id) }
            graph.savedMessageStore.upsert(
                SavedMessage.create(
                    id = "p1",
                    title = "Premium access",
                    document = MessageDocument(text = "Premium access"),
                    now = System.currentTimeMillis(),
                ),
            )
            graph.settingsDataStore.setActiveMessagePresetId("p1")
            graph.settingsDataStore.setExportMessageEnabled(true)
        }
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_section_export_message")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_manage_saved_messages").assertExists()
        // Turning the section off hides it for new exports only.
        composeRule.onNodeWithTag("settings_export_message_enabled")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(
            "the saved-message manager must disappear when the setting is off",
            composeRule.onAllNodesWithTag("settings_manage_saved_messages",
                useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        val snapshot = runBlocking { graph.settingsDataStore.getSnapshot() }
        assertEquals(false, snapshot.exportMessageEnabled)
        // ...but the saved message itself is untouched.
        assertEquals(1, runBlocking { graph.savedMessageStore.snapshot().size })

        // Leave the app the way it was found: off is the default.
        runBlocking { graph.settingsDataStore.setExportMessageEnabled(false) }
    }

    @Test
    fun `an exported file carries the label back`() {
        // The whole promise in one assertion: write with a label, read it back.
        val cfg = config(linkLabel = "chanel").copy(sourceMessage = null, sourceLink = null)
        val file = RivoFileFormat.write(
            listOf(cfg),
            RivoExportOptions(
                title = "Pack",
                message = "Premium access",
                link = "https://t.me/RivoDev",
                linkLabel = "chanel",
            ),
        )
        val result = RivoFileFormat.read(file) as RivoReadResult.Success
        assertEquals("chanel", result.linkLabel)
        assertEquals("chanel", result.configs.single().sourceLinkLabel)
    }
}
