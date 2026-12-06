package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val light = lightColorScheme(
    primary = BrandIndigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF0ECFE),
    onPrimaryContainer = Color(0xFF361C94),
    secondary = Color(0xFF565166),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFECE9F5),
    onSecondaryContainer = Color(0xFF282338),
    tertiary = Color(0xFF6D28D9),
    background = SlateLightBg,
    onBackground = SlateLightTextPrimary,
    surface = SlateLightSurface,
    onSurface = SlateLightTextPrimary,
    surfaceVariant = Color(0xFFEDEAE3),
    onSurfaceVariant = SlateLightTextMuted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = SlateLightCard,
    surfaceContainer = SlateLightCardElevated,
    surfaceContainerHigh = Color(0xFFE9E5DE),
    surfaceContainerHighest = Color(0xFFE1DDD4),
    outline = SlateLightBorderDark,
    outlineVariant = SlateLightBorder,
    error = Color(0xFFC6284D),
    onError = Color.White,
    errorContainer = Color(0xFFFCE8ED),
    onErrorContainer = Color(0xFF6B1026),
)

private val dark = darkColorScheme(
    primary = BrandIndigoLight,
    onPrimary = Color(0xFF180E38),
    primaryContainer = Color(0xFF251E3D),
    onPrimaryContainer = Color(0xFFE6DDFF),
    secondary = Color(0xFFC5BFE0),
    onSecondary = Color(0xFF231F33),
    secondaryContainer = Color(0xFF272534),
    onSecondaryContainer = Color(0xFFE6E3F0),
    tertiary = BrandViolet,
    background = SlateDarkBg,
    onBackground = SlateDarkTextPrimary,
    surface = SlateDarkSurface,
    onSurface = SlateDarkTextPrimary,
    surfaceVariant = Color(0xFF22222C),
    onSurfaceVariant = SlateDarkTextMuted,
    surfaceContainerLowest = Color(0xFF0A0A0E),
    surfaceContainerLow = SlateDarkSurface,
    surfaceContainer = SlateDarkCard,
    surfaceContainerHigh = SlateDarkCardElevated,
    surfaceContainerHighest = Color(0xFF2C2C38),
    outline = SlateDarkBorderLight,
    outlineVariant = SlateDarkBorder,
    error = Color(0xFFFF7B94),
    onError = Color(0xFF490817),
    errorContainer = Color(0xFF3B1521),
    onErrorContainer = Color(0xFFFFD9E0),
)

@Composable
fun MyApplicationTheme(darkTheme: Boolean = true, amoled: Boolean = false, content: @Composable () -> Unit) {
    val palette = when {
        !darkTheme -> light
        amoled -> dark.copy(
            background = AmoledBg,
            surface = AmoledSurface,
            surfaceContainerLowest = AmoledBg,
            surfaceContainerLow = AmoledSurface,
            surfaceContainer = AmoledCard,
            surfaceContainerHigh = AmoledCardElevated,
            surfaceContainerHighest = Color(0xFF22222D),
            outlineVariant = AmoledBorder,
        )
        else -> dark
    }
    MaterialTheme(
        colorScheme = palette,
        typography = Typography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(6.dp),
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(14.dp),
            large = RoundedCornerShape(18.dp),
            extraLarge = RoundedCornerShape(26.dp),
        ),
        content = content,
    )
}
