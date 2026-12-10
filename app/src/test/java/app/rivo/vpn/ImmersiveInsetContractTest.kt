package app.rivo.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Bottom inset contract.
 *
 * The reported bug: "the bar hides but the empty space below remains" — the
 * bottom bar and its centred FAB stopped short of the screen edge, leaving a
 * pale dead band along the bottom of every screen.
 *
 * Cause: the app hides the system navigation bar app-wide (see MainActivity:
 * edge-to-edge, transparent system bars, navigationBars hidden) and then half
 * the layout still reserved room for that bar: every screen called
 * `navigationBarsPadding()` and the shell asked the Scaffold for
 * `WindowInsets.systemBars`. When the system bar is hidden it reserves
 * nothing, so the padding added plain dead space instead of clearing anything.
 *
 * Fix: the system navigation bar is treated as absent everywhere. Screens do
 * not pad against it, the shell applies only the status-bar inset (the status
 * bar IS visible), and the snackbar keeps its own clearance above the app's
 * flush bottom bar instead of padding against the hidden system bar.
 *
 * These are source contracts on purpose: Robolectric cannot see a dead band.
 */
class ImmersiveInsetContractTest {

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

    private fun mentionsInCode(file: File, needle: String): Boolean =
        file.readLines().any { line ->
            val trimmed = line.trimStart()
            line.contains(needle) && !trimmed.startsWith("//") && !trimmed.startsWith("*")
        }

    @Test
    fun `nothing pads against the hidden system navigation bar`() {
        // The system navigation bar is hidden app-wide, so its inset is zero;
        // any navigationBarsPadding() adds dead space, which is exactly the
        // empty band the user sees under the bottom bar.
        val offenders = sourceFiles()
            .filter { mentionsInCode(it, "navigationBarsPadding(") }
            .map { it.name }
        assertTrue(
            "these files reserve room for the hidden navigation bar: ${offenders.joinToString()}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `the shell asks for the status bar inset only`() {
        val nav = sourceFiles().first { it.name == "RivoNavHost.kt" }.readText()
        assertTrue(
            "the shell must apply only the status-bar inset (the status bar stays visible)",
            nav.contains("contentWindowInsets = WindowInsets.statusBars"),
        )
        assertFalse(
            "WindowInsets.systemBars would reserve room for the hidden navigation bar",
            nav.contains("WindowInsets.systemBars"),
        )
    }
}
