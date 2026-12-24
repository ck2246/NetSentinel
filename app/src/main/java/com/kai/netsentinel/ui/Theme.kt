package com.kai.netsentinel.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val BgTop = Color(0xFF081120)
    val BgBottom = Color(0xFF050A12)
    val Surface = Color(0xFF0E1828)
    val SurfaceRaised = Color(0xFF132036)
    val SurfaceHigh = Color(0xFF192A44)
    val CardBorder = Color(0xFF1D304B)
    val Mint = Color(0xFF2DE2C4)
    val MintSoft = Color(0xFF8FF5E4)
    val Blue = Color(0xFF5B9DFF)
    val BlueSoft = Color(0xFF9CC4FF)
    val Amber = Color(0xFFFFB454)
    val Violet = Color(0xFFB58CFF)
    val Red = Color(0xFFFF5D73)
    val RedSoft = Color(0xFFFFA6B1)
    val Green = Color(0xFF3DDC97)
    val TextPrimary = Color(0xFFEAF2FF)
    val TextSecondary = Color(0xFF9FB3D1)
    val TextMuted = Color(0xFF7389A8)
    val Divider = Color(0xFF1A2A42)
}

private val SentinelDarkColors = darkColorScheme(
    primary = Palette.Mint,
    onPrimary = Color(0xFF04231F),
    primaryContainer = Color(0xFF0D3A37),
    onPrimaryContainer = Color(0xFFB8FFF3),
    secondary = Palette.Blue,
    onSecondary = Color(0xFF05203E),
    secondaryContainer = Color(0xFF14304F),
    onSecondaryContainer = Color(0xFFD7E8FF),
    tertiary = Palette.Amber,
    onTertiary = Color(0xFF3B2200),
    tertiaryContainer = Color(0xFF493214),
    onTertiaryContainer = Color(0xFFFFE0B8),
    background = Palette.BgBottom,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
    surfaceVariant = Palette.SurfaceRaised,
    onSurfaceVariant = Palette.TextSecondary,
    surfaceContainerLowest = Color(0xFF070E19),
    surfaceContainerLow = Color(0xFF0B1525),
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceRaised,
    surfaceContainerHighest = Palette.SurfaceHigh,
    outline = Color(0xFF2A3F5E),
    outlineVariant = Palette.CardBorder,
    error = Palette.Red,
    onError = Color(0xFF3B0710),
    errorContainer = Color(0xFF4D1620),
    onErrorContainer = Color(0xFFFFD9DE),
    scrim = Color(0xCC02060D),
)

private val SentinelTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

private val SentinelShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SentinelTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SentinelDarkColors,
        typography = SentinelTypography,
        shapes = SentinelShapes,
        content = content,
    )
}
