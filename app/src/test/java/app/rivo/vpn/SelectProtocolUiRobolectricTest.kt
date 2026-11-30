package app.rivo.vpn

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

    private fun openSelectProtocol() {
        composeRule.onNodeWithTag("plus_option_custom").performClick()
        composeRule.onNodeWithText("Select Protocol").assertIsDisplayed()
    }

    @Test
    fun `select protocol shows all eleven cards`() {
        openSelectProtocol()
        val cards = listOf(
            "dnstt", "ssh", "vless", "vmess", "trojan", "shadowsocks",
            "hysteria2", "tuic", "wireguard", "proxy", "raw_json",
        )
        for (card in cards) {
            composeRule.onNodeWithTag("protocol_card_$card").performScrollTo().assertIsDisplayed()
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
        composeRule.onNodeWithTag("protocol_card_vless").performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        composeRule.onNodeWithText("VLESS").assertIsDisplayed()
        composeRule.onNodeWithTag("field_uuid").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_paste_link").assertIsDisplayed()
    }

    @Test
    fun `dnstt plus ssh keeps the original editor`() {
        openSelectProtocol()
        composeRule.onNodeWithTag("protocol_card_dnstt").performScrollTo().performClick()
        composeRule.onNodeWithTag("add_vpn_next_button").performScrollTo().performClick()
        // The DNSTT editor's own fields are unchanged.
        composeRule.onNodeWithTag("field_nameserver").assertIsDisplayed()
        composeRule.onNodeWithTag("field_public_key").assertIsDisplayed()
        composeRule.onNodeWithTag("field_dns_address").assertIsDisplayed()
    }
}
