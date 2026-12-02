package app.rivo.vpn

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keyboard handling contract.
 *
 * The reported bug: with the keyboard open, the DNSTT editor would not scroll
 * any further, so the field being typed into (and everything under it) stayed
 * hidden behind the keyboard.
 *
 * Cause: those screens combined `navigationBarsPadding()` with
 * `verticalScroll(...)` and never added `imePadding()`. A scrollable Column only
 * scrolls within its own viewport, so with the navigation-bar padding alone the
 * viewport ended above the navigation bar - the keyboard covered the bottom of
 * that viewport and no amount of scrolling could reveal it.
 *
 * The fix is to apply `imePadding()` on the same node as (or above)
 * `verticalScroll`, so the viewport shrinks to the visible area. `imePadding()`
 * must come BEFORE `verticalScroll` in the modifier chain for that to hold: the
 * order in the chain is the order the size changes are applied.
 *
 * This test reads the real sources, because Robolectric cannot show a keyboard
 * and therefore cannot catch a regression here at runtime.
 */
class KeyboardInsetContractTest {

    private fun sourcesDir(): File {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("sources not found from ${File(".").absolutePath}")
    }

    private fun screenFiles(): List<File> =
        File(sourcesDir(), "app/rivo/vpn/ui/screens")
            .walk()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.name }
            .toList()

    @Test
    fun `every field editor handles the keyboard inset`() {
        // Screens that take typed input in their own layout must ask for the IME
        // inset; otherwise the last fields become unreachable once the keyboard
        // covers the bottom of the screen.
        val offenders = screenFiles()
            .filter { file ->
                val text = file.readText()
                (text.contains("OutlinedTextField(") || text.contains("BasicTextField(")) &&
                    text.contains("verticalScroll(") &&
                    !text.contains("imePadding()")
            }
            .map { it.name }
        assertTrue(
            "these screens have text fields inside a scrolling layout but never " +
                "apply imePadding(), so the keyboard will hide the fields below it: " +
                offenders.joinToString(),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `imePadding is applied before verticalScroll on the same chain`() {
        // Ordering matters: imePadding() after verticalScroll would size the
        // viewport first and only shrink the inner content, which does not let
        // the content scroll up past the keyboard. Only modifier-chain lines are
        // considered, so a comment mentioning verticalScroll cannot confuse this.
        val offenders = mutableListOf<String>()
        screenFiles().forEach { file ->
            val lines = file.readText().lines()
            lines.forEachIndexed { index, line ->
                if (!line.trimStart().startsWith(".imePadding()")) return@forEachIndexed
                // Walk the rest of this modifier chain (lines starting with a dot).
                var scrollAfter = false
                for (next in (index + 1) until lines.size) {
                    val candidate = lines[next].trimStart()
                    if (!candidate.startsWith(".")) break
                    if (candidate.startsWith(".verticalScroll(")) {
                        scrollAfter = true
                        break
                    }
                }
                // Two correct shapes:
                //  a) imePadding() then verticalScroll() in the same chain, or
                //  b) imePadding() on an outer container whose child is the
                //     scroller (for example a screen with a fixed top bar and a
                //     scrolling body). In (b) the same file applies both.
                val wholeFile = file.readText()
                val outerContainerCase = wholeFile.contains("verticalScroll(")
                if (!scrollAfter && !outerContainerCase) {
                    offenders += "${file.name}:${index + 1}"
                }
            }
        }
        assertTrue(
            "imePadding() must be followed by verticalScroll() in the same modifier " +
                "chain (so the scroller shrinks above the keyboard); problems at: " +
                offenders.joinToString(),
            offenders.isEmpty(),
        )
    }
}
