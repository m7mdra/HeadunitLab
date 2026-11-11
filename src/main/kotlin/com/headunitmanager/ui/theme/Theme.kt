package com.headunitmanager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.headunitmanager.model.ThemeMode

// ------------------------------------------------------------------ palette

private object Palette {
    // Brand: electric blue with a cyan accent — "dashboard at night".
    val Blue50 = Color(0xFFEEF3FF)
    val Blue100 = Color(0xFFDCE6FF)
    val Blue300 = Color(0xFF8FB0FF)
    val Blue400 = Color(0xFF6E96FF)
    val Blue600 = Color(0xFF3A63F0)
    val Blue700 = Color(0xFF2B4FD1)
    val Blue900 = Color(0xFF14266B)
    val Cyan400 = Color(0xFF22D3EE)
    val Cyan600 = Color(0xFF0891B2)

    // Neutral slate ramp.
    val Slate0 = Color(0xFFFFFFFF)
    val Slate25 = Color(0xFFF7F8FB)
    val Slate50 = Color(0xFFF1F3F8)
    val Slate100 = Color(0xFFE6E9F0)
    val Slate200 = Color(0xFFD6DBE5)
    val Slate400 = Color(0xFF8B94A7)
    val Slate500 = Color(0xFF677085)
    val Slate700 = Color(0xFF353C4B)
    val Slate800 = Color(0xFF242A36)
    val Slate850 = Color(0xFF1C212B)
    val Slate900 = Color(0xFF161A22)
    val Slate950 = Color(0xFF0F1218)
    val Ink = Color(0xFF0B0D12)
}

private val LightColors: ColorScheme = lightColorScheme(
    primary = Palette.Blue600,
    onPrimary = Color.White,
    primaryContainer = Palette.Blue100,
    onPrimaryContainer = Palette.Blue900,
    secondary = Palette.Cyan600,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5F5FB),
    onSecondaryContainer = Color(0xFF053A47),
    tertiary = Color(0xFF7C4DFF),
    tertiaryContainer = Color(0xFFEAE2FF),
    onTertiaryContainer = Color(0xFF2A0F73),
    background = Palette.Slate25,
    onBackground = Palette.Ink,
    surface = Palette.Slate0,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.Slate50,
    onSurfaceVariant = Palette.Slate500,
    surfaceContainerLowest = Palette.Slate0,
    surfaceContainerLow = Palette.Slate25,
    surfaceContainer = Palette.Slate0,
    surfaceContainerHigh = Palette.Slate50,
    surfaceContainerHighest = Palette.Slate100,
    outline = Palette.Slate200,
    outlineVariant = Palette.Slate100,
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    inverseSurface = Palette.Slate900,
    inverseOnSurface = Palette.Slate50,
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Palette.Blue400,
    onPrimary = Color(0xFF071233),
    primaryContainer = Color(0xFF1D2E66),
    onPrimaryContainer = Palette.Blue50,
    secondary = Palette.Cyan400,
    onSecondary = Color(0xFF032830),
    secondaryContainer = Color(0xFF0D3640),
    onSecondaryContainer = Color(0xFFC8F4FC),
    tertiary = Color(0xFFB39DFF),
    tertiaryContainer = Color(0xFF2E2260),
    onTertiaryContainer = Color(0xFFEAE2FF),
    background = Palette.Slate950,
    onBackground = Color(0xFFE8EBF2),
    surface = Palette.Slate900,
    onSurface = Color(0xFFE8EBF2),
    surfaceVariant = Palette.Slate850,
    onSurfaceVariant = Palette.Slate400,
    surfaceContainerLowest = Palette.Ink,
    surfaceContainerLow = Palette.Slate950,
    surfaceContainer = Palette.Slate900,
    surfaceContainerHigh = Palette.Slate850,
    surfaceContainerHighest = Palette.Slate800,
    outline = Palette.Slate700,
    outlineVariant = Palette.Slate800,
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF3B1418),
    onErrorContainer = Color(0xFFFECACA),
    inverseSurface = Palette.Slate50,
    inverseOnSurface = Palette.Slate900,
)

// ------------------------------------------------------------------ semantic status colors

/** A status tone: [fg] for text/dots, [bg] for the tinted pill behind it. */
@Immutable
data class Tone(val fg: Color, val bg: Color)

@Immutable
data class StatusColors(
    val success: Tone,
    val warning: Tone,
    val danger: Tone,
    val neutral: Tone,
    val info: Tone,
    /** Terminal-style log pane, intentionally dark in both themes. */
    val terminalBg: Color,
    val terminalFg: Color,
    val terminalDim: Color,
    val terminalAccent: Color,
    val terminalError: Color,
)

private val LightStatus = StatusColors(
    success = Tone(Color(0xFF15803D), Color(0xFFDCFCE7)),
    warning = Tone(Color(0xFFB45309), Color(0xFFFEF3C7)),
    danger = Tone(Color(0xFFDC2626), Color(0xFFFEE2E2)),
    neutral = Tone(Palette.Slate500, Palette.Slate50),
    info = Tone(Palette.Blue600, Palette.Blue50),
    terminalBg = Color(0xFF0F1320),
    terminalFg = Color(0xFFD5DAE5),
    terminalDim = Color(0xFF6B7489),
    terminalAccent = Palette.Cyan400,
    terminalError = Color(0xFFFF7B7B),
)

private val DarkStatus = StatusColors(
    success = Tone(Color(0xFF4ADE80), Color(0xFF0E2A1A)),
    warning = Tone(Color(0xFFFBBF24), Color(0xFF2E230A)),
    danger = Tone(Color(0xFFF87171), Color(0xFF331518)),
    neutral = Tone(Palette.Slate400, Palette.Slate850),
    info = Tone(Palette.Blue300, Color(0xFF17224A)),
    terminalBg = Palette.Ink,
    terminalFg = Color(0xFFCDD3DF),
    terminalDim = Color(0xFF5B6478),
    terminalAccent = Palette.Cyan400,
    terminalError = Color(0xFFFF7B7B),
)

val LocalStatusColors = staticCompositionLocalOf { LightStatus }

/** Shortcut: `HeadunitTheme.status.success.fg` */
object HeadunitTheme {
    val status: StatusColors
        @Composable get() = LocalStatusColors.current
}

// ------------------------------------------------------------------ type & shape

private val AppTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        labelMedium = labelMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
        labelSmall = labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
    )
}

val MonoSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun HeadunitTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalStatusColors provides if (dark) DarkStatus else LightStatus) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
