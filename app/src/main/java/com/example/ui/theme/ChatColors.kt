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
    background = SlateLightBg,
    text = SlateLightTextPrimary,
    secondary = SlateLightTextMuted,
    accent = BrandIndigo,
    questionStart = Color(0xFFEEEAFC),
    questionEnd = Color(0xFFE7E0FA),
    answer = SlateLightSurface,
    answerInnerCard = SlateLightCard,
    citationBg = Color(0xFFEEEAFC),
    citationText = BrandIndigoDark,
    divider = SlateLightBorder,
    outline = SlateLightBorder,
    control = SlateLightSurface,
    plus = SlateLightCard,
    sendStart = BrandIndigo,
    sendEnd = BrandIndigoDark,
    sendTint = Color.White,
)

private val dark = ChatColors(
    background = SlateDarkBg,
    text = SlateDarkTextPrimary,
    secondary = SlateDarkTextMuted,
    accent = BrandIndigoLight,
    questionStart = Color(0xFF231D3A),
    questionEnd = Color(0xFF292145),
    answer = SlateDarkSurface,
    answerInnerCard = SlateDarkCard,
    citationBg = Color(0xFF282047),
    citationText = BrandIndigoLight,
    divider = SlateDarkBorder,
    outline = SlateDarkBorder,
    control = SlateDarkSurface,
    plus = SlateDarkCard,
    sendStart = BrandIndigoLight,
    sendEnd = Color(0xFF8C6AEF),
    sendTint = Color(0xFF180E38),
)

@Composable
internal fun chatColors(): ChatColors {
    val background = MaterialTheme.colorScheme.background
    return when {
        background.luminance() > .5f -> light
        background == Color.Black -> dark.copy(
            background = Color.Black,
            answer = AmoledSurface,
            answerInnerCard = AmoledCard,
            citationBg = Color(0xFF20193B),
            divider = AmoledBorder,
            control = AmoledSurface,
            plus = AmoledCard,
            outline = AmoledBorder,
        )
        else -> dark
    }
}
