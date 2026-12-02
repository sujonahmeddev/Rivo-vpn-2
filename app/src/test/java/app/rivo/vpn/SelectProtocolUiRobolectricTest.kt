package app.rivo.vpn

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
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
        composeRule.onNodeWithTag("editor_help").assertIsDisplayed()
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
        // "VLESS" also appears in the Select Protocol back-stack screen and in the
        // info card inside the same header box, so assert the title node itself.
        composeRule.onNodeWithTag("editor_header_title")
            .assertTextEquals(VpnProtocol.VLESS.displayName)
            .assertIsDisplayed()
        // Every editor has the same round "?" as DNSTT; its content is per protocol.
        composeRule.onNodeWithTag("editor_help").assertIsDisplayed()
    }

    @Test
    fun `editor top row is not covered by the info card`() {
        // Regression: the shared header stacked the top row (back / title / "?")
        // and the opaque white info card directly inside one Box. The card was
        // drawn last and spanned the full width, so it painted over the entire
        // row and the back arrow and help button became invisible - and unclickable -
        // on every protocol except DNSTT. Bounds are checked here because a
        // hit-test that lands on the card would still "pass" a plain assertIsDisplayed.
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_vless").performScrollTo().performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val back = composeRule.onNodeWithTag("editor_back").fetchSemanticsNode().boundsInRoot
        val help = composeRule.onNodeWithTag("editor_help").fetchSemanticsNode().boundsInRoot
        val title = composeRule.onNodeWithTag("editor_header_title").fetchSemanticsNode().boundsInRoot
        val card = composeRule.onNodeWithTag("editor_info_card").fetchSemanticsNode().boundsInRoot

        // The top row must sit above the info card, not underneath it.
        assert(back.bottom <= card.top) { "back arrow overlaps the info card: $back vs $card" }
        assert(help.bottom <= card.top) { "help button overlaps the info card: $help vs $card" }
        assert(title.bottom <= card.top) { "title overlaps the info card: $title vs $card" }
        // And it must be inside the visible viewport, not clipped away.
        assert(back.top >= 0f && back.width > 0f && back.height > 0f) { "back arrow offscreen: $back" }
        assert(help.top >= 0f && help.width > 0f && help.height > 0f) { "help button offscreen: $help" }
    }

    @Test
    fun `each editor help explains that protocol, not DNS`() {
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_vless").performScrollTo().performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("editor_help").performClick()
        composeRule.waitForIdle()
        // Assertions are scoped to the dialog body. "VLESS" also appears in the
        // header title behind the dialog and in the info card, so a bare
        // onNodeWithText would either match several nodes or the wrong one.
        val dialog = composeRule.onNodeWithTag("protocol_help_dialog", useUnmergedTree = true)
        dialog.assertExists()
        val body = dialog.fetchSemanticsNode()
            .children
            .joinToString(" ") { it.config.toString() }
        assert("UUID" in body) { "VLESS help must explain UUID, got: $body" }
        // ...and must not show the DNSTT/DNS instructions.
        assert("recursive DNS resolver" !in body) { "DNS help must not appear in VLESS help: $body" }
    }

    @Test
    fun `dnstt editor top row layout is unchanged`() {
        // The reference editor: back / title / "?" above the info card. Guards the
        // fix above from being "fixed" by moving DNSTT instead.
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_dnstt").performScrollTo().performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val back = composeRule.onNodeWithTag("editor_back").fetchSemanticsNode().boundsInRoot
        val card = composeRule.onNodeWithTag("editor_info_card").fetchSemanticsNode().boundsInRoot
        assert(back.bottom <= card.top) { "DNSTT back arrow overlaps the info card: $back vs $card" }
        composeRule.onNodeWithTag("editor_help").assertIsDisplayed()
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
