package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

@Immutable
internal data class ChatColors(val background: Color, val text: Color, val secondary: Color, val accent: Color,
    val questionStart: Color, val questionEnd: Color, val answer: Color, val outline: Color,
    val control: Color, val plus: Color, val sendStart: Color, val sendEnd: Color)

private val light = ChatColors(Color(0xFFFCFCFE), Color(0xFF181424), Color(0xFF5C566B), Color(0xFF7736DE),
    Color(0xFFEAE3F9), Color(0xFFE5DBF7), Color(0xFFF7F6FC), Color(0xFFE8E4F0),
    Color(0xFFF5F3FA), Color(0xFFECEAF4), Color(0xFF2C86F5), Color(0xFF963BEB))
private val dark = ChatColors(Color(0xFF08080B), Color(0xFFF4F0FA), Color(0xFFB9B2C8), Color(0xFFBC83FF),
    Color(0xFF281942), Color(0xFF2C1B49), Color(0xFF15131E), Color(0xFF2B2638),
    Color(0xFF191720), Color(0xFF292631), Color(0xFF387FF7), Color(0xFF9635EF))

@Composable
internal fun chatColors(): ChatColors {
    val background = MaterialTheme.colorScheme.background
    return when {
        background.luminance() > .5f -> light
        background == Color.Black -> dark.copy(background = Color.Black)
        else -> dark
    }
}
