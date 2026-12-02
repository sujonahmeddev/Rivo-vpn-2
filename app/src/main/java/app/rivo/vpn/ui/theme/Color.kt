package app.rivo.vpn.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object RivoColors {
    val Background = Color(0xFFF8F7FC)
    val Card = Color(0xFFFFFFFF)
    val PrimaryPurple = Color(0xFF7950E8)
    val SecondaryPurple = Color(0xFFA78BFA)
    val SoftPurple = Color(0xFFEEE8FF)
    val Border = Color(0xFFE9E2F7)
    val PrimaryText = Color(0xFF211A31)
    val SecondaryText = Color(0xFF817A91)
    val Success = Color(0xFF16A36A)
    val SuccessSecondary = Color(0xFF4ADE9A)
    val Error = Color(0xFFE5485D)
    val ErrorSecondary = Color(0xFFFF8A97)
    val Warning = Color(0xFFE8A33A)
    val WarningSecondary = Color(0xFFF5C575)
    val PrimaryPurpleDark = Color(0xFF5B32C9)
    val PrimaryPurpleLight = Color(0xFFB9A3FF)
    val GlassWhite = Color(0xCCFFFFFF)
    val GlassBorder = Color(0xE6FFFFFF)
    val SuccessTintBg = Color(0xFFE9FBF1)
    val ErrorTintBg = Color(0xFFFDE8EA)
    val WarningTintBg = Color(0xFFFFF6E5)
    val ProtocolBadgeBg = Color(0xFFFFF4E0)
    val ProtocolBadgeText = Color(0xFFB06C00)
    val MutedDot = Color(0xFF9E98AE)
    val MutedSecondary = Color(0xFFC4BED3)
    val Hairline = Color(0xFFEDE8F8)

    /**
     * Off state for switches. Material3's default off track/thumb
     * (surfaceContainerHighest / outline) is nearly invisible on this
     * background, so an OFF switch looked disabled or blank. These are
     * deliberately strong enough to read at a glance in both states.
     */
    val SwitchOffTrack = Color(0xFFD5CFE2)
    val SwitchOffThumb = Color(0xFFFFFFFF)
    val SwitchOffBorder = Color(0xFFB9B0CC)
    /** Disabled-but-checked: value is ON but the user cannot change it. */
    val SwitchLockedTrack = Color(0xFFB9A3FF)
    val SwitchLockedThumb = Color(0xFFFFFFFF)

    val PrimaryGradient = Brush.linearGradient(
        colors = listOf(PrimaryPurple, SecondaryPurple)
    )

    val CollectionColors = listOf(
        "#7950E8",
        "#A78BFA",
        "#2F5FD0",
        "#087E8B",
        "#16A36A",
        "#E8A33A",
        "#E5485D",
    )
}
