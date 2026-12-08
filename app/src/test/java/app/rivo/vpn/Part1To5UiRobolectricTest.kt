package app.rivo.vpn

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.ui.screens.QrShareScreen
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Part1To5UiRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun sampleUnlockedConfig(
        id: String = "ui-cfg-1",
        name: String = "Editable Node",
    ) = VpnConfig(
        id = id,
        name = name,
        protocol = VpnProtocol.DNSTT,
        host = "1.1.1.1:853",
        port = 853,
        username = "alice",
        password = "secret-password",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "ns.example.com",
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "2222",
            VpnConfig.EXTRA_DNS_TRANSPORT to "dot",
            VpnConfig.EXTRA_KEEP_ALIVE to "45",
            VpnConfig.EXTRA_TIMEOUT to "25",
        ),
    )

    @Test
    fun `Part 2 - DNSTT editor has 6 fields, hides advanced settings, and preserves stored extras on edit`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        runBlocking {
            graph.configRepository.saveConfig(sampleUnlockedConfig())
        }

        // Open Configs tab -> open unlocked config sheet -> Edit
        composeRule.onNodeWithTag("tab_configs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("config_card_ui-cfg-1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sheet_edit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("field_remarks").fetchSemanticsNodes().isNotEmpty()
        }

        // Exactly 6 primary fields and NO Advanced Settings section
        assertTrue(composeRule.onAllNodesWithText("Advanced Settings (Optional)").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("SSH port").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("field_remarks").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("field_dns_address").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("field_nameserver").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("field_public_key").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("field_username").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("field_password").performScrollTo().assertIsDisplayed()

        // Update Remarks & Save
        composeRule.onNodeWithTag("field_remarks").performScrollTo()
        composeRule.onNodeWithTag("field_remarks").performTextClearance()
        composeRule.onNodeWithTag("field_remarks").performTextInput("Updated Node")
        composeRule.onNodeWithTag("editor_save_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("editor_save_button").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForIdle()

        val updated = runBlocking { graph.configRepository.getConfigById("ui-cfg-1") }!!
        assertEquals("Updated Node", updated.name)
        assertEquals("2222", updated.sshPort)
        assertEquals("dot", updated.dnsTransport)
        assertEquals("45", updated.keepAlive)
        assertEquals("25", updated.timeout)
    }

    @Test
    fun `Part 3 - Locked config hides fields, host, Edit, Rename, and Duplicate in ConfigsScreen and HomeScreen`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val locked = sampleUnlockedConfig(id = "ui-locked-1", name = "Locked Pack Node").copy(
            host = "198.51.100.42:53",
            port = 53,
            username = "secret-lock-user",
            locked = true,
        )
        runBlocking {
            graph.configRepository.saveConfig(locked)
            graph.settingsDataStore.setActiveConfigId(locked.id)
        }

        // Verify HomeScreen masks locked endpoint
        composeRule.waitForIdle()
        graph.connectionStateHolder.setConnected(
            configId = locked.id,
            configName = locked.name,
            host = locked.host,
            protocol = locked.protocol,
            startedAt = System.currentTimeMillis(),
            initialPingMs = 42L,
            locked = true,
        )
        composeRule.waitForIdle()
        // A connected Home says it once — the blob — and no longer repeats itself
        // in a status card. What is left to check is that the locked file's row
        // shows its name and nothing else.
        assertTrue(
            "a connected Home must not draw the status card",
            composeRule.onAllNodesWithTag("home_status_card").fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithTag("home_selected_config_row").performScrollTo().assertIsDisplayed()
        assertTrue(
            "the sender's file name is the one thing a locked file may show",
            composeRule.onAllNodesWithText(locked.name, substring = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(composeRule.onAllNodesWithText("198.51.100.42", substring = true).fetchSemanticsNodes().isEmpty())
        // Neither the endpoint nor the words "Locked configuration" may appear:
        // the second told anyone holding the phone that this is a locked file.
        assertTrue(composeRule.onAllNodesWithText("Locked configuration").fetchSemanticsNodes().isEmpty())
        assertTrue(
            composeRule.onAllNodesWithText("DNSTT + SSH", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        graph.connectionStateHolder.setDisconnected()
        composeRule.waitForIdle()

        // Open ConfigsScreen -> verify lock badge & masked summary
        composeRule.onNodeWithTag("tab_configs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("config_lock_badge_ui-locked-1", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("198.51.100.42", substring = true).fetchSemanticsNodes().isEmpty())

        // Card overflow menu hides Edit & Rename
        composeRule.onNodeWithTag("config_menu_ui-locked-1").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Edit").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Rename").fetchSemanticsNodes().isEmpty())
        // Export is gone too now: a file its sender locked is used, never passed
        // on. The menu has no action for it at all, rather than a disabled one -
        // the old test asserted the opposite, which is the bug that shipped.
        assertTrue(
            "a locked file must have no Export action",
            composeRule.onAllNodesWithText("Export").fetchSemanticsNodes().isEmpty(),
        )

        // Dismiss menu, then open the detail sheet.
        composeRule.onNodeWithTag("config_menu_ui-locked-1").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("config_card_ui-locked-1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("locked_sheet_notice").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("sheet_edit_button").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("sheet_duplicate_button").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("secret-lock-user").fetchSemanticsNodes().isEmpty())
    }

    /**
     * Waits for the Settings screen's coroutine writes to reach DataStore.
     * `waitUntil` runs on the Compose test clock, so the launched edit() gets
     * a chance to complete before the snapshot is asserted.
     */
    private fun waitForSettings(
        graph: app.rivo.vpn.AppGraph,
        predicate: (app.rivo.vpn.core.model.AppSettings) -> Boolean,
    ): app.rivo.vpn.core.model.AppSettings {
        var latest: app.rivo.vpn.core.model.AppSettings? = null
        composeRule.waitUntil(timeoutMillis = 5_000) {
            latest = runBlocking { graph.settingsDataStore.getSnapshot() }
            predicate(latest!!)
        }
        composeRule.waitForIdle()
        return latest!!
    }

    @Test
    fun `Part 4 and Part 5 - Settings persists export message, Export prefills and opens QrShareScreen, Home shows message bar only when connected`() {
        val app = ApplicationProvider.getApplicationContext<RivoApplication>()
        val graph = app.appGraph
        val cfg = sampleUnlockedConfig(id = "msg-cfg-1", name = "Channel Node").copy(
            sourceMessage = "Subscribe for updates",
            sourceLink = "t.me/rivovpn",
        )
        runBlocking {
            graph.configRepository.saveConfig(cfg)
            graph.settingsDataStore.setActiveConfigId(cfg.id)
            // The message section can be switched off in Settings, and another
            // test does exactly that. Turn it on explicitly here instead of
            // depending on which class the runner happens to execute first.
            graph.settingsDataStore.setExportMessageEnabled(true)
            // Another test saves a saved-message preset and makes it active.
            // The composer prefers the active preset over the plain message, so
            // without clearing it this test would assert against a preset it
            // never created - the order the runner picks the classes in is not
            // this test's business.
            graph.settingsDataStore.setActiveMessagePresetId("")
            // This test exists to drive real flows end to end and scrolls
            // through long screens; with transitions on, a scroll issued while
            // the screen is still sliding in has no stable box to measure.
            // Motion is covered by MotionContractTest, and the user-facing
            // default (animations on) is unchanged - this is only the test's
            // environment.
            graph.settingsDataStore.setAnimationsEnabled(false)
        }
        composeRule.waitForIdle()

        // Disconnected Home must NOT show export message bar
        assertTrue(composeRule.onAllNodesWithTag("home_export_message_bar").fetchSemanticsNodes().isEmpty())

        // Connected Home MUST show export message bar and clickable link
        graph.connectionStateHolder.setConnected(
            configId = cfg.id,
            configName = cfg.name,
            host = cfg.host,
            protocol = cfg.protocol,
            startedAt = System.currentTimeMillis(),
            initialPingMs = 35L,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_export_message_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Subscribe for updates").assertIsDisplayed()
        // The recipient taps a labelled pill, not the URL: the address itself is
        // never rendered, which is what the sender's "Button label" is for.
        composeRule.onNodeWithTag("sender_message_link").performClick()
        composeRule.waitForIdle()

        val linkIntent = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull(linkIntent)
        assertEquals(Intent.ACTION_VIEW, linkIntent.action)
        assertEquals("https://t.me/rivovpn", linkIntent.dataString)
        graph.connectionStateHolder.setDisconnected()
        composeRule.waitForIdle()

        // PlusMenu displays Scan QR code
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_scan_qr").assertIsDisplayed()
        composeRule.onNodeWithText("Scan QR code").assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_back").performClick()
        composeRule.waitForIdle()

        // Saved messages: off by default, opt in, create through the rich
        // editor, and the library — not the old settings fields — holds them.
        runBlocking {
            graph.savedMessageStore.snapshot().forEach { graph.savedMessageStore.delete(it.id) }
            graph.settingsDataStore.setActiveMessagePresetId("")
            graph.settingsDataStore.setExportMessageEnabled(false)
        }
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.waitForIdle()
        // Settings opens with General expanded. Closing it first puts the
        // Messages section near the top of the list, so this test is about the
        // fields persisting rather than about how far Compose scrolls to reach
        // them.
        composeRule.onNodeWithTag("settings_section_general")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_section_export_message")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        // Off by default: the manager row is not offered until the switch flips.
        assertTrue(
            "the saved-message manager must not be offered while the setting is off",
            composeRule.onAllNodesWithTag("settings_new_message", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithTag("settings_export_message_enabled")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_new_message")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_editor_title")
            .performScrollTo()
            .performTextInput("Default Channel Note")
        composeRule.onNodeWithTag("message_editor_input")
            .performScrollTo()
            .performTextInput("Premium access for subscribers")
        composeRule.onNodeWithTag("message_editor_save")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        var savedList = emptyList<app.rivo.vpn.core.model.SavedMessage>()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            savedList = runBlocking { graph.savedMessageStore.snapshot() }
            savedList.size == 1 &&
                savedList.single().title == "Default Channel Note" &&
                savedList.single().document.text == "Premium access for subscribers"
        }
        composeRule.waitForIdle()
        assertEquals("Premium access for subscribers", savedList.single().document.text)
        // The composer opens on the saved message the user just kept, so it is
        // one tap to reuse on this very export. The settings write lands a
        // beat after the store's, so wait for it instead of racing it.
        var recordedId = ""
        composeRule.waitUntil(timeoutMillis = 5_000) {
            recordedId = runBlocking { graph.settingsDataStore.getSnapshot().activeMessagePresetId }
            recordedId == savedList.single().id
        }

        // Saving confirms through the app's own snackbar, which sits over the
        // bottom of the screen - in front of the export selection card's
        // Continue button. A tap there would land on the message instead of the
        // button, so let it expire first, as a person would.
        repeat(20) {
            if (composeRule.onAllNodesWithText("Message saved").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.mainClock.advanceTimeBy(500)
                composeRule.waitForIdle()
            }
        }
        assertTrue(
            "the save confirmation must not still cover the export button",
            composeRule.onAllNodesWithText("Message saved").fetchSemanticsNodes().isEmpty(),
        )

        // ExportScreen prefills message & link without mutating Settings, shows Lock switch, and opens QrShareScreen
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_export").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_config_card_msg-cfg-1").performClick()
        // Continue only enables after the selection recomposes; clicking it in
        // the same frame as the card does nothing at all, silently.
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_selection_continue_button").performClick()
        composeRule.waitForIdle()

        // The composer waits are keyed on the export composer itself: with a
        // saved message preselected the ad-hoc rich editor is hidden, so the
        // right "we are on the composer" witness is the lock switch, which the
        // composer always draws.
        val onComposer = runCatching {
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("export_lock_switch", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            true
        }.getOrDefault(false)
        if (!onComposer) {
            composeRule.onNodeWithTag("export_config_card_msg-cfg-1").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("export_selection_continue_button").performClick()
            composeRule.waitForIdle()
            val retry = runCatching {
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithTag("export_lock_switch", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
                true
            }.getOrDefault(false)
            if (!retry) {
                throw AssertionError("DIAG composer never appeared.")
            }
        }

        // The saved message created in Settings is offered and starts selected;
        // the ad-hoc editor is hidden while one is chosen.
        var savedId: String? = null
        composeRule.waitUntil(timeoutMillis = 5_000) {
            val items = runBlocking { graph.savedMessageStore.snapshot() }
            savedId = items.firstOrNull { it.title == "Default Channel Note" }?.id
            savedId != null &&
                composeRule.onAllNodesWithTag("export_saved_message_$savedId", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertTrue(
            "the saved message must start selected on the export composer",
            composeRule.onAllNodesWithTag("export_using_saved_message", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        // Deselect it and write a per-export override instead; the library must
        // not notice.
        composeRule.onNodeWithTag("export_clear_saved_selection")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_message_input")
            .performScrollTo()
            .performTextInput("Per-export override")
        assertEquals(1, runBlocking { graph.savedMessageStore.snapshot().size })
        assertEquals(
            "Default Channel Note",
            runBlocking { graph.savedMessageStore.snapshot().single().title },
        )

        composeRule.onNodeWithTag("export_share_qr_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("qr_share_image").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("qr_share_counter").assertIsDisplayed()
        composeRule.onNodeWithTag("qr_share_image").assertIsDisplayed()
    }
}
