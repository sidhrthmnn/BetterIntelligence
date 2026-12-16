package com.betterintelligence.ui.theme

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
    accent = BrandAccentBlue,
    questionStart = Color(0xFFF0F1F5),
    questionEnd = Color(0xFFF0F1F5),
    answer = Color(0xFFFAFAFC),
    answerInnerCard = Color(0xFFF2F2F6),
    citationBg = Color(0xFFE6F4FE),
    citationText = Color(0xFF084C75),
    divider = Color(0xFFE7E7EE),
    outline = Color(0xFFE2E2EA),
    control = Color(0xFFF3F3F7),
    plus = Color(0xFFE8E8EF),
    sendStart = SendGradientStartLight,
    sendEnd = SendGradientEndLight,
    sendTint = Color.White,
)

private val amoled = ChatColors(
    background = AmoledBg,
    text = SlateDarkTextPrimary,
    secondary = SlateDarkTextMuted,
    accent = BrandAccentBlueLight,
    questionStart = Color(0xFF1D1D21),
    questionEnd = Color(0xFF1D1D21),
    answer = Color(0xFF0C0C0E),
    answerInnerCard = Color(0xFF161619),
    citationBg = Color(0xFF0F2536),
    citationText = Color(0xFF93DCFF),
    divider = Color(0xFF222227),
    outline = Color(0xFF2C2C32),
    control = Color(0xFF1C1C1F),
    plus = Color(0xFF26262B),
    sendStart = SendGradientStartDark,
    sendEnd = SendGradientEndDark,
    sendTint = Color.White,
)

@Composable
internal fun chatColors(): ChatColors =
    if (MaterialTheme.colorScheme.background.luminance() > .5f) light else amoled
