package app.rivo.vpn

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Motion contract.
 *
 * The reported bug: "many places have no animation, so tapping feels broken."
 * The cause was not one missing animation but a missing *decision*: every screen
 * picked its own feedback (or none), and the Animations setting was read only by
 * Home's ring, so turning it off left the rest of the app moving anyway.
 *
 * The fix has two halves, and both are easy to undo by accident:
 *
 *  1. one setting governs motion app-wide (Settings -> General -> Animations);
 *  2. feedback that was suppressed on purpose (no ripple on glass cards, none on
 *     the bottom bar) is replaced by press feedback, not left with nothing.
 *
 * Robolectric cannot feel a tap or a transition, so these read the real sources.
 * They are written as contracts about *structure*, not about magic numbers, so
 * changing a duration does not break them.
 */
class MotionContractTest {

    private fun sourcesDir(): File {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("sources not found from ${File(".").absolutePath}")
    }

    private fun sourceFiles(): List<File> =
        File(sourcesDir(), "app/rivo/vpn")
            .walk()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.name }
            .toList()

    private fun read(name: String): String =
        sourceFiles().first { it.name == name }.readText()

    @Test
    fun `the shell provides one motion setting for the whole app`() {
        val shell = read("RivoNavHost.kt")
        assertTrue(
            "the shell must wrap every screen in ProvideMotion so Settings -> Animations means something",
            shell.contains("ProvideMotion(enabled = settings.animationsEnabled)"),
        )
        assertTrue(
            "navigation must animate, or every tap swaps the whole screen in one frame",
            shell.contains("enterTransition") && shell.contains("ExitTransition"),
        )
    }

    @Test
    fun `a tab switch and a push are not the same movement`() {
        // Peers cross-fade; a deeper screen slides in. Without the distinction a
        // tab tap looks like drilling into something.
        val shell = read("RivoNavHost.kt")
        assertTrue("tabs must cross-fade", shell.contains("tabEnter") && shell.contains("tabExit"))
        assertTrue("pushes must slide", shell.contains("slideInHorizontally"))
        assertTrue("pops must slide back", shell.contains("slideOutHorizontally"))
    }

    @Test
    fun `surfaces that suppress the ripple still acknowledge a press`() {
        // The design spec says glass cards and the bottom bar have NO ripple.
        // That is a visual decision, not permission to be silent: both must use
        // press feedback instead, or the tap lands with no response at all.
        val components = read("RivoComponents.kt")
        val suppressed = components.lines().count { it.contains("indication = null") }
        val pressed = components.lines().count { it.contains("pressFeedback(") }
        assertTrue(
            "RivoComponents suppresses the ripple $suppressed times but only presses back $pressed times",
            pressed >= suppressed,
        )
        assertTrue(
            "GlassCard must keep the no-ripple design decision",
            components.contains("indication = null"),
        )
    }

    @Test
    fun `raw Toasts are not used for in-app confirmations`() {
        // A Toast is drawn by the system: it ignores the app's colour and shape
        // and lands over the bottom bar. Confirmations go through LocalFeedback,
        // which the shell backs with the snackbar host. The only Toast left is
        // the deliberate fallback inside rememberSayer(), for a screen composed
        // with no shell around it (tests, previews).
        val screens = sourceFiles().filter { it.parentFile.name == "screens" }
        val offenders = screens.filter { file ->
            file.readLines().any { line ->
                val trimmed = line.trimStart()
                line.contains("Toast.makeText") && !trimmed.startsWith("//") && !trimmed.startsWith("*")
            }
        }.map { it.name }
        assertTrue(
            "these screens still confirm with a system Toast instead of the app's snackbar: " +
                offenders.joinToString(),
            offenders.isEmpty(),
        )
        assertTrue(
            "LocalFeedback must exist as the single confirmation surface",
            sourceFiles().any { it.name == "LocalFeedback.kt" },
        )
        val fallback = sourceFiles().first { it.name == "LocalFeedback.kt" }.readText()
        assertTrue(
            "the one remaining Toast must be the no-shell fallback",
            fallback.contains("rememberSayer"),
        )
    }

    @Test
    fun `every dialog takes the app's shape and colour`() {
        // Stock Material dialogs were square-cornered next to cards with 18-24dp
        // radii, which made a confirmation look like another app's window.
        val dialogSites = sourceFiles().flatMap { file ->
            file.readLines().withIndex()
                .filter { (_, line) -> line.contains("AlertDialog(") }
                .map { (index, _) -> file to index }
        }
        assertTrue("expected dialogs to exist", dialogSites.isNotEmpty())
        val offenders = dialogSites.mapNotNull { (file, index) ->
            // The shape may be set in the same call a few lines down.
            val window = file.readLines().drop(index).take(8).joinToString("\n")
            if (window.contains("shape = RoundedCornerShape(")) null else file.name
        }.distinct()
        assertTrue(
            "these dialogs do not set the app's shape: " + offenders.joinToString(),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `the animations switch reaches beyond Home`() {
        // The setting used to be read only by Home. Look for at least three
        // distinct surfaces that obey it now: navigation, the accordion, and
        // Home itself.
        val shell = read("RivoNavHost.kt")
        val settings = read("SettingsScreen.kt")
        val home = read("HomeScreen.kt")
        assertTrue("navigation must honour the switch", shell.contains("animationsEnabled"))
        assertTrue("the accordion must honour the switch", settings.contains("motionEnabled"))
        assertTrue("Home must honour the switch", home.contains("animationsEnabled"))
    }
}
