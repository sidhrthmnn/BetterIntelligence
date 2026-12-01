package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val white = Color(0xFFFAFAFA)
private val charcoal = Color(0xFF161616)
private val light = lightColorScheme(
    primary = Color(0xFF202020), onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E6E6), onPrimaryContainer = Color(0xFF171717),
    secondary = Color(0xFF515151), secondaryContainer = Color(0xFFE8E8E8), onSecondaryContainer = Color(0xFF242424),
    background = white, onBackground = charcoal, surface = white, onSurface = charcoal,
    surfaceVariant = Color(0xFFEDEDED), onSurfaceVariant = Color(0xFF535353),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFF1F1F1), surfaceContainerHigh = Color(0xFFEDEDED),
    surfaceContainerHighest = Color(0xFFE4E4E4), outline = Color(0xFF777777), outlineVariant = Color(0xFFD5D5D5)
)
private val dark = darkColorScheme(
    primary = Color(0xFFE9E9E9), onPrimary = Color(0xFF1A1A1A),
    primaryContainer = Color(0xFF353535), onPrimaryContainer = Color(0xFFF5F5F5),
    secondary = Color(0xFFC9C9C9), secondaryContainer = Color(0xFF353535), onSecondaryContainer = Color(0xFFF4F4F4),
    background = Color(0xFF141414), onBackground = white, surface = Color(0xFF1B1B1B), onSurface = white,
    surfaceVariant = Color(0xFF292929), onSurfaceVariant = Color(0xFFB8B8B8),
    surfaceContainerLowest = Color(0xFF111111), surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF202020), surfaceContainerHigh = Color(0xFF282828),
    surfaceContainerHighest = Color(0xFF303030), outline = Color(0xFF8E8E8E), outlineVariant = Color(0xFF3D3D3D)
)

@Composable
fun MyApplicationTheme(darkTheme: Boolean = true, amoled: Boolean = false, content: @Composable () -> Unit) {
    val palette = when {
        !darkTheme -> light
        amoled -> dark.copy(background = Color.Black, surface = Color(0xFF101010), surfaceContainerLowest = Color.Black)
        else -> dark
    }
    MaterialTheme(colorScheme = palette, typography = Typography,
        shapes = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(11.dp),
            medium = RoundedCornerShape(15.dp), large = RoundedCornerShape(21.dp), extraLarge = RoundedCornerShape(27.dp)),
        content = content)
}
