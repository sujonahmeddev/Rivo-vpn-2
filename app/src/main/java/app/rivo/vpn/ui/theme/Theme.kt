package app.rivo.vpn.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val RivoLightColorScheme = lightColorScheme(
    primary = RivoColors.PrimaryPurple,
    onPrimary = Color.White,
    primaryContainer = RivoColors.SoftPurple,
    onPrimaryContainer = RivoColors.PrimaryPurpleDark,
    secondary = RivoColors.SecondaryPurple,
    onSecondary = Color.White,
    secondaryContainer = RivoColors.SoftPurple,
    onSecondaryContainer = RivoColors.PrimaryPurpleDark,
    tertiary = RivoColors.PrimaryPurpleLight,
    onTertiary = RivoColors.PrimaryText,
    background = RivoColors.Background,
    onBackground = RivoColors.PrimaryText,
    surface = RivoColors.Card,
    onSurface = RivoColors.PrimaryText,
    surfaceVariant = RivoColors.SoftPurple,
    onSurfaceVariant = RivoColors.SecondaryText,
    outline = RivoColors.Border,
    outlineVariant = RivoColors.Hairline,
    error = RivoColors.Error,
    onError = Color.White,
    errorContainer = RivoColors.ErrorTintBg,
    onErrorContainer = RivoColors.Error,
)

private val BaseTypography = Typography()

private val RivoTypography = BaseTypography.copy(
    headlineLarge = BaseTypography.headlineLarge.copy(
        fontWeight = FontWeight.Black,
        color = RivoColors.PrimaryText
    ),
    headlineMedium = BaseTypography.headlineMedium.copy(
        fontWeight = FontWeight.ExtraBold,
        color = RivoColors.PrimaryText
    ),
    headlineSmall = BaseTypography.headlineSmall.copy(
        fontWeight = FontWeight.ExtraBold,
        color = RivoColors.PrimaryText
    ),
    titleLarge = BaseTypography.titleLarge.copy(
        fontWeight = FontWeight.ExtraBold,
        color = RivoColors.PrimaryText
    ),
    titleMedium = BaseTypography.titleMedium.copy(
        fontWeight = FontWeight.Bold,
        color = RivoColors.PrimaryText
    ),
    titleSmall = BaseTypography.titleSmall.copy(
        fontWeight = FontWeight.SemiBold,
        color = RivoColors.PrimaryText
    ),
    bodyLarge = BaseTypography.bodyLarge.copy(
        color = RivoColors.PrimaryText
    ),
    bodyMedium = BaseTypography.bodyMedium.copy(
        color = RivoColors.PrimaryText
    ),
    bodySmall = BaseTypography.bodySmall.copy(
        color = RivoColors.SecondaryText
    ),
)

private val RivoShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun RivoVpnTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = RivoLightColorScheme,
        typography = RivoTypography,
        shapes = RivoShapes,
        content = content,
    )
}
