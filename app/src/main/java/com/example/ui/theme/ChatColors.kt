package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

@Immutable
internal data class ChatColors(
    val background: Color,
    val text: Color,
    val secondary: Color,
    val accent: Color,
    val questionStart: Color,
    val questionEnd: Color,
    val answer: Color,
    val answerInnerCard: Color,
    val citationBg: Color,
    val citationText: Color,
    val divider: Color,
    val outline: Color,
    val control: Color,
    val plus: Color,
    val sendStart: Color,
    val sendEnd: Color,
    val sendTint: Color,
)

private val light = ChatColors(
    background = PorcelainBg,
    text = PorcelainOnBg,
    secondary = PorcelainOnSurfaceVariant,
    accent = BrandTeal,
    questionStart = Color(0xFFCCFBF1),
    questionEnd = Color(0xFFBAE6FD),
    answer = PorcelainSurface,
    answerInnerCard = PorcelainSurfaceLow,
    citationBg = TealPrimaryContainerLight,
    citationText = TealOnPrimaryContainerLight,
    divider = PorcelainOutlineVariant,
    outline = PorcelainOutline,
    control = PorcelainSurface,
    plus = PorcelainSurfaceLow,
    sendStart = BrandTeal,
    sendEnd = Color(0xFF0F766E),
    sendTint = Color.White,
)

private val dark = ChatColors(
    background = ObsidianBg,
    text = ObsidianOnBg,
    secondary = ObsidianOnSurfaceVariant,
    accent = BrandTealLight,
    questionStart = Color(0xFF0F3D3A),
    questionEnd = Color(0xFF0C3347),
    answer = ObsidianSurface,
    answerInnerCard = ObsidianSurfaceLow,
    citationBg = Color(0xFF0F3D3A),
    citationText = Color(0xFF99F6E4),
    divider = ObsidianOutlineVariant,
    outline = ObsidianOutline,
    control = ObsidianSurfaceLow,
    plus = ObsidianSurfaceContainer,
    sendStart = BrandTealLight,
    sendEnd = BrandCyan,
    sendTint = Color(0xFF042F2E),
)

@Composable
internal fun chatColors(): ChatColors {
    val background = MaterialTheme.colorScheme.background
    return when {
        background.luminance() > .5f -> light
        background == Color.Black -> dark.copy(
            background = Color.Black,
            answer = AmoledSurface,
            answerInnerCard = AmoledSurfaceLow,
            citationBg = Color(0xFF0B2E2B),
            divider = AmoledOutlineVariant,
            control = AmoledSurfaceLow,
            plus = AmoledSurfaceContainer,
            outline = AmoledOutlineVariant,
        )
        else -> dark
    }
}
