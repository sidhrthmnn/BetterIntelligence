package com.betterintelligence.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val light = lightColorScheme(
    primary = BrandAccentBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6F4FE),
    onPrimaryContainer = Color(0xFF084C75),
    secondary = Color(0xFF52525B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAEAEE),
    onSecondaryContainer = Color(0xFF1E1E24),
    tertiary = BrandAccentBlueDark,
    background = SlateLightBg,
    onBackground = SlateLightTextPrimary,
    surface = SlateLightSurface,
    onSurface = SlateLightTextPrimary,
    surfaceVariant = Color(0xFFECECF1),
    onSurfaceVariant = SlateLightTextMuted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = SlateLightCard,
    surfaceContainer = SlateLightCardElevated,
    surfaceContainerHigh = Color(0xFFE4E4EC),
    surfaceContainerHighest = Color(0xFFDCDCE6),
    outline = SlateLightBorderDark,
    outlineVariant = SlateLightBorder,
    error = Color(0xFFC6284D),
    onError = Color.White,
    errorContainer = Color(0xFFFCE8ED),
    onErrorContainer = Color(0xFF6B1026),
)

private val amoled = darkColorScheme(
    primary = BrandAccentBlueLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0D283A),
    onPrimaryContainer = Color(0xFFC5EAFF),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF18181C),
    secondaryContainer = Color(0xFF222226),
    onSecondaryContainer = Color(0xFFE4E4E8),
    tertiary = BrandCyan,
    background = AmoledBg,
    onBackground = SlateDarkTextPrimary,
    surface = AmoledSurface,
    onSurface = SlateDarkTextPrimary,
    surfaceVariant = Color(0xFF202024),
    onSurfaceVariant = SlateDarkTextMuted,
    surfaceContainerLowest = AmoledBg,
    surfaceContainerLow = AmoledSurface,
    surfaceContainer = AmoledCard,
    surfaceContainerHigh = AmoledCardElevated,
    surfaceContainerHighest = Color(0xFF2C2C32),
    outline = SlateDarkBorderLight,
    outlineVariant = AmoledBorder,
    error = Color(0xFFFF7B94),
    onError = Color(0xFF490817),
    errorContainer = Color(0xFF3B1521),
    onErrorContainer = Color(0xFFFFD9E0),
)

@Composable
fun MyApplicationTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    val palette = if (darkTheme) amoled else light
    MaterialTheme(
        colorScheme = palette,
        typography = Typography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
