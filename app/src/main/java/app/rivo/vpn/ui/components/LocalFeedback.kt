package app.rivo.vpn.ui.components

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Somewhere to put a one-line confirmation.
 *
 * The app had both: real snackbars for navigation-level events (`RivoAppShell`)
 * and 10 raw `Toast`s for everything a screen did itself ("Saved", "Logs
 * copied", "Public IP copied"). The two look nothing alike - a Toast is drawn by
 * the system, ignores the app's colours and shape, and appears at the bottom of
 * the *window* (over the bottom bar) with no motion - so the same kind of event
 * arrived two different ways depending on which screen you were on.
 *
 * This carries one function: "say this, briefly". The shell provides it, backed
 * by the snackbar host it already owns, so every screen confirms in the same
 * shape, in the app's purple, above the bottom bar, with the same slide-in.
 *
 * It is a CompositionLocal rather than a parameter threaded through 20 screens
 * because it is ambient, like density: nothing needs to decide *where* to say
 * something, only *what*.
 */
val LocalFeedback = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Says [message] on the app's own surface, or - when nothing is providing one,
 * as in a unit test or a preview - falls back to a system Toast.
 *
 * The fallback is the reason this exists as a helper: a message must never be
 * silently dropped just because a caller was composed outside the shell. A
 * missing confirmation looks like a broken button, which is exactly the bug
 * this whole channel was added to fix.
 */
@Composable
fun rememberSayer(context: Context = LocalContext.current): (String) -> Unit {
    val feedback = LocalFeedback.current
    return remember(feedback, context) {
        { message ->
            if (feedback === NoFeedback) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } else {
                feedback(message)
            }
        }
    }
}

/** The identity of the default, used to detect "nobody provided a channel". */
private val NoFeedback: (String) -> Unit = { {} }
