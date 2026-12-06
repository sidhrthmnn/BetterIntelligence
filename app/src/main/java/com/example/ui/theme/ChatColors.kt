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
    questionStart = Color(0xFFEEEAFE),
    questionEnd = Color(0xFFE8EEFF),
    answer = Color.White,
    answerInnerCard = SlateLightCard,
    citationBg = Color(0xFFF0ECFE),
    citationText = Color(0xFF361C94),
    divider = SlateLightBorder,
    outline = SlateLightBorderDark,
    control = Color.White,
    plus = SlateLightCard,
    sendStart = SendGradientStartLight,
    sendEnd = SendGradientEndLight,
    sendTint = Color.White,
)

private val amoled = ChatColors(
    background = AmoledBg,
    text = SlateDarkTextPrimary,
    secondary = SlateDarkTextMuted,
    accent = BrandIndigoLight,
    questionStart = Color(0xFF261F3E),
    questionEnd = Color(0xFF1E243D),
    answer = AmoledSurface,
    answerInnerCard = AmoledCard,
    citationBg = Color(0xFF1F1936),
    citationText = Color(0xFFE6DDFF),
    divider = AmoledBorder,
    outline = AmoledBorder,
    control = AmoledSurface,
    plus = AmoledCard,
    sendStart = SendGradientStartDark,
    sendEnd = SendGradientEndDark,
    sendTint = Color.White,
)

@Composable
internal fun chatColors(): ChatColors =
    if (MaterialTheme.colorScheme.background.luminance() > .5f) light else amoled
