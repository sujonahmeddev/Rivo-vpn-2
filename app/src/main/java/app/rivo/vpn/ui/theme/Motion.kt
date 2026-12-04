package app.rivo.vpn.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import app.rivo.vpn.ui.sound.rememberTapFeedback

/**
 * One place that decides how long anything in this app is allowed to move.
 *
 * Two reasons this exists rather than every screen picking its own numbers:
 *
 *  * **Settings -> General -> Animations** has to mean something. It used to be
 *    read only by Home's ring and blob, so a user who turned animations off
 *    still got every tab switch and every list change moving at whatever
 *    duration the screen happened to hardcode. Everything here reads
 *    [Motion.enabled], so the switch is off everywhere or on everywhere.
 *  * **Motion is a language, not decoration.** The durations are grouped by what
 *    they communicate: a tap must feel answered immediately ([press]), a change
 *    that rearranges the screen may take a beat ([enter]/[exit]), and a whole
 *    screen changing may take a little longer ([large]). Anything slower than
 *    [large] reads as the app being slow rather than smooth.
 *
 * "Off" collapses to zero duration rather than a very short one: a 1 ms fade
 * still costs a frame and still fires its listeners, and someone who asked for
 * no motion deserves no work rather than cheap work.
 */
@Immutable
data class Motion(val enabled: Boolean = true) {
    /** A tap's acknowledgement: how long the surface takes to shrink. */
    val press: Int get() = if (enabled) 90 else 0

    /** A surface arriving: status card, dialog content, an expanded section. */
    val enter: Int get() = if (enabled) 220 else 0

    /** The matching exit, faster than [enter] so dismissal feels immediate. */
    val exit: Int get() = if (enabled) 160 else 0

    /** A whole screen changing, or a section of a long list. */
    val large: Int get() = if (enabled) 300 else 0

    /** A number travelling to its next value (speed, ping, bytes). */
    val number: Int get() = if (enabled) 450 else 0

    /** How far a pressed surface shrinks. 1f means "no movement at all". */
    val pressScale: Float get() = if (enabled) 0.975f else 1f
}

/**
 * The app-wide motion setting. Defaults to enabled so a preview or a test that
 * never provides it still animates; the shell overrides it from the user's
 * preference and every helper below reads it from here.
 */
val LocalMotion = staticCompositionLocalOf { Motion() }

@Composable
fun ProvideMotion(enabled: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMotion provides Motion(enabled = enabled), content = content)
}

/** The current motion setting, for call sites that need the durations directly. */
@Composable
fun motion(): Motion = LocalMotion.current

/** Easing for anything that arrives, expands, or changes colour. */
val RivoEasing = FastOutSlowInEasing

/**
 * A tween that collapses to an instant jump when motion is off.
 *
 * The duration comes from [Motion] so every surface agrees; when motion is
 * disabled the duration is 0, which Compose treats as "set the target now"
 * without scheduling a frame.
 */
@Composable
fun <T> rivoTween(durationMillis: Int): TweenSpec<T> {
    val allowed = LocalMotion.current.enabled
    return tween(durationMillis = if (allowed) durationMillis else 0, easing = RivoEasing)
}

/**
 * Press feedback for anything tappable: the surface shrinks slightly while the
 * finger is down and springs back on release.
 *
 * This is deliberately separate from the ripple. Several of this app's surfaces
 * suppress the ripple on purpose (see GlassCard's design note), which left them
 * with no acknowledgement at all - a card that looked identical whether or not
 * the tap landed. Scale is not a ripple: it reads on a white card, on a glass
 * card, and even where a ripple would be visually wrong. It is driven only by
 * the press gesture, so it can never fake data the way an animated number could.
 */
fun Modifier.pressFeedback(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.975f,
): Modifier = composed {
    val settings = LocalMotion.current
    val pressed by interactionSource.collectIsPressedAsState()
    val target = if (!settings.enabled) 1f else if (pressed) pressedScale else 1f
    val scale by animateFloatAsState(
        targetValue = target,
        animationSpec = if (pressed) {
            tween(durationMillis = settings.press, easing = RivoEasing)
        } else {
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        },
        label = "pressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * A one-shot "pop" for something that appears because of a tap (a saved message
 * arriving in the list, a dialog settling in): scale from [from] to 1f once,
 * then stop.
 *
 * Expressed as an Animatable rather than an infinite transition so it can be
 * fired from a recomposition without leaving a running animation behind.
 */
suspend fun popIn(
    animatable: Animatable<Float, AnimationVector1D>,
    settings: Motion,
    from: Float = 0.92f,
) {
    if (!settings.enabled) {
        animatable.snapTo(1f)
        return
    }
    animatable.snapTo(from)
    animatable.animateTo(1f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy))
}

/**
 * A tap on a surface that already has its own `clickable`: adds the tick and the
 * press dip without changing the gesture or the ripple.
 *
 * Used by rows, cards and chips that draw themselves instead of using a Material
 * button. The tap sound is asked for here rather than at each call site, so the
 * "every tap answers" rule holds for hand-drawn surfaces too.
 */
fun Modifier.rivoTappable(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.98f,
): Modifier = this.pressFeedback(interactionSource, pressedScale)

/**
 * The rest of a tap for a hand-drawn surface: a tick, and a hint of movement.
 *
 * Call it from the `onClick` of a `.clickable` whose interaction source is the
 * one passed to [rivoTappable]; together they are the whole response.
 */
@Composable
fun rememberRivoTap(): () -> Unit = rememberTapFeedback()

/**
 * Lets a screen's own content arrive instead of appearing.
 *
 * A navigation transition only moves the *container*: when the incoming screen
 * has already drawn its final state, the eye sees the container slide and the
 * contents pop into place at the end of it, which is why transitions alone look
 * cheap. A short rise plus a fade, starting a beat after the container lands,
 * makes the contents look like they belong to the movement.
 *
 * One modifier, applied once per screen root, so a new screen gets it by
 * including the same call rather than by remembering a list of durations.
 */
@Composable
fun Modifier.screenEnter(): Modifier {
    val settings = LocalMotion.current
    if (!settings.enabled) return this
    var appeared by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(durationMillis = settings.enter + 80, easing = RivoEasing),
        label = "screenEnter",
    )
    LaunchedEffect(Unit) { appeared = true }
    return this.graphicsLayer {
        alpha = progress
        translationY = (1f - progress) * 28f
    }
}
