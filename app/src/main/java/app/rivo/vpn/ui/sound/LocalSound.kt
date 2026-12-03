package app.rivo.vpn.ui.sound

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What a screen may ask the app to play, without holding an engine.
 *
 * The engine needs a Context and a SoundPool; that belongs to the shell, not to
 * a screen. So the shell provides this one function, exactly like the snackbar
 * channel, and a screen only ever says *what* happened, never *how* to sound.
 */
@Immutable
data class SoundHost(
    val play: (RivoSound) -> Unit = {},
    /**
     * True when the user has sound effects on AND one of the two event sounds
     * is enabled. A tap that reported "sound happened" to a screen with sound
     * switched off would then stack a haptic on top of nothing.
     */
    val tapsAudible: Boolean = false,
    /** The existing Haptics switch, so one tap helper can honour both. */
    val hapticsEnabled: Boolean = true,
)

val LocalSound = staticCompositionLocalOf { SoundHost() }

/**
 * Plays UI feedback for a tap, only when that tap is actually allowed to make
 * a sound.
 *
 * Call sites use this instead of `LocalSound.current.play(RivoSound.TAP)` so
 * the "is the tap sound on at all" question is answered in one place: silently
 * computing a haptic is cheap, but a helper that *knows* it is muted can skip
 * the effect entirely.
 */
@Composable
fun rememberTapSound(): () -> Unit {
    val host = LocalSound.current
    return remember(host) {
        { if (host.tapsAudible) host.play(RivoSound.TAP) }
    }
}
