package pk.safekarachi.app.core.designsystem

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

/** Brand palette. All text/background pairs meet WCAG AA contrast on navy. */
object SafeColors {
    val Navy = Color(0xFF0B1426)
    val NavySurface = Color(0xFF142039)
    val NavySurfaceHigh = Color(0xFF1C2B4A)
    val Outline = Color(0xFF3A4A6B)
    val SosRed = Color(0xFFE53935)
    val SosRedDark = Color(0xFFB71C1C)
    val OnSos = Color.White
    val TextPrimary = Color.White
    val TextSecondary = Color(0xFFC5CEE0)
    val Success = Color(0xFF43A047)
    val SuccessText = Color(0xFF81C784)
    val Warning = Color(0xFFFFB300)
    val WarningText = Color(0xFFFFD54F)
    val Info = Color(0xFF42A5F5)
    val InfoText = Color(0xFF90CAF9)
}

private val ColorScheme = darkColorScheme(
    primary = SafeColors.Info,
    onPrimary = SafeColors.Navy,
    secondary = SafeColors.Success,
    onSecondary = Color.White,
    error = SafeColors.SosRed,
    onError = Color.White,
    errorContainer = SafeColors.SosRedDark,
    onErrorContainer = Color.White,
    background = SafeColors.Navy,
    onBackground = SafeColors.TextPrimary,
    surface = SafeColors.Navy,
    onSurface = SafeColors.TextPrimary,
    surfaceVariant = SafeColors.NavySurface,
    onSurfaceVariant = SafeColors.TextSecondary,
    surfaceContainer = SafeColors.NavySurface,
    surfaceContainerHigh = SafeColors.NavySurfaceHigh,
    outline = SafeColors.Outline,
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun SafeKarachiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ColorScheme, typography = AppTypography, shapes = AppShapes) {
        // Without this, Text outside a Surface uses Material's default black
        // content colour, which is unreadable on the navy background.
        CompositionLocalProvider(LocalContentColor provides ColorScheme.onBackground, content = content)
    }
}
