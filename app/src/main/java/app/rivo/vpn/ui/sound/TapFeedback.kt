package app.rivo.vpn.ui.sound

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * One tap, acknowledged the way the user asked for: a soft sound, a short
 * vibration, both, or - if they turned both off - only the visual press.
 *
 * The two are deliberately not tied together into a single switch. The Haptics
 * switch already exists and is independent of the new sound switches, so a user
 * who wants silence but a physical click (or the reverse) can have it. That is
 * also the accessibility case: someone who cannot hear still gets the haptic,
 * and someone who cannot feel it still gets the sound.
 *
 * The sound is only requested when it is audible (see [rememberTapSound]), so a
 * muted app does no audio work per tap.
 */
@Composable
fun rememberTapFeedback(): () -> Unit {
    val view = LocalView.current
    val host = LocalSound.current
    val playTap = rememberTapSound()
    val hapticsEnabled = host.hapticsEnabled
    return remember(view, playTap, hapticsEnabled) {
        {
            playTap()
            if (hapticsEnabled) {
                // A "click" that is felt as a tick rather than a buzz. The flag
                // keeps it independent of the system's touch-sound setting,
                // because the user already chose here; it needs API 23, and the
                // app still ships to 21, so the plain call covers the rest.
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        view.performHapticFeedback(
                            HapticFeedbackConstants.VIRTUAL_KEY,
                            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
                        )
                    } else {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    }
                }
            }
        }
    }
}
