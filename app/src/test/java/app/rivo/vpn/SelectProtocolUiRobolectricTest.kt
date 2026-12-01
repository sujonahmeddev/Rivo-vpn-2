package app.rivo.vpn

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Select Protocol screen keeps its design and gains one card per protocol
 * (11 total). Selecting a non-DNSTT card opens that protocol's editor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SelectProtocolUiRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    /**
     * Home -> "+" -> Custom -> Select Protocol. The plus button lives in the
     * bottom bar, which only exists on the tabbed destination, so the menu has
     * to be opened first (same path as PlusFlowRobolectricTest).
     */
    private fun openSelectProtocol() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_bar_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("plus_option_custom").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("select_protocol_title").assertIsDisplayed()
    }

    @Test
    fun `select protocol shows all eleven cards`() {
        openSelectProtocol()
        val cards = listOf(
            "dnstt", "ssh", "vless", "vmess", "trojan", "shadowsocks",
            "hysteria2", "tuic", "wireguard", "proxy", "raw_json",
        )
        // The card list scrolls inside the page, so each card is scrolled into
        // view twice: once inside the LazyColumn, once inside the page column.
        for (card in cards) {
            composeRule.onNodeWithTag("protocol_card_$card")
                .performScrollTo()
                .performScrollTo()
                .assertIsDisplayed()
        }
        listOf(
            "DNSTT + SSH", "SSH", "VLESS", "VMess", "Trojan", "Shadowsocks",
            "Hysteria2", "TUIC", "WireGuard", "Proxy", "RAW config",
        ).forEach { label ->
            composeRule.onNodeWithText(label, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `selecting vless and pressing next opens the vless editor`() {
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_vless").performScrollTo().performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        // Assert on the editor's own controls: the Select Protocol list is still
        // in the back stack and also contains the text "VLESS", and this test
        // must not depend on which copy is on top.
        composeRule.onNodeWithTag("editor_paste_link").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_save_button").performScrollTo().assertIsDisplayed()
        // The protocol-specific fields live below the fold on a phone, so they
        // are scrolled into view before being asserted as displayed.
        composeRule.onNodeWithTag("field_${VpnConfig.KEY_UUID}").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `every protocol editor shows the shared header band`() {
        // The DNSTT editor always had a gradient header band with the protocol name;
        // the other editors were built later without it. This pins the fix: the band
        // exists and is labelled with that protocol's own name, not "DNSTT + SSH".
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_vless").performScrollTo().performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("editor_header").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_back").assertIsDisplayed()
        // "VLESS" also appears in the Select Protocol list that is still in the back
        // stack, so assert the copy *inside* the header rather than any copy on screen.
        composeRule.onNode(
            hasText(VpnProtocol.VLESS.displayName) and hasAnyAncestor(hasTestTag("editor_header")),
        ).assertIsDisplayed()
        // DNSTT's DNS-only help must not leak into other protocols (option "k": no "?").
        composeRule.onNodeWithTag("editor_help").assertDoesNotExist()
    }

    @Test
    fun `dnstt plus ssh keeps the original editor`() {
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_dnstt").performScrollTo().performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        // The DNSTT editor's own fields are unchanged.
        composeRule.onNodeWithTag("field_nameserver").assertIsDisplayed()
        composeRule.onNodeWithTag("field_public_key").assertIsDisplayed()
        composeRule.onNodeWithTag("field_dns_address").assertIsDisplayed()
    }
}
