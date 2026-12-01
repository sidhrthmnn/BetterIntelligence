package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.text.style.TextDecoration

sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val text: String, val level: Int = 1) : MarkdownBlock
    data class Code(val text: String) : MarkdownBlock
    data class Table(val rows: List<List<String>>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class ListEntry(val marker: String, val text: String) : MarkdownBlock
}

/** Bounded, text-only Markdown. HTML and model-authored URLs never execute. */
object ChatMarkdown {
    fun parse(text: String, collapseSoftLines: Boolean = true): List<MarkdownBlock> {
        val lines = text.take(100_000).lines(); val result = mutableListOf<MarkdownBlock>(); var index = 0
        while (index < lines.size) {
            val line = lines[index]
            when {
                line.startsWith("```") -> {
                    val code = StringBuilder(); index++
                    while (index < lines.size && !lines[index].startsWith("```")) { code.append(lines[index++]).append('\n') }
                    result += MarkdownBlock.Code(code.toString().trimEnd()); if (index < lines.size) index++
                }
                line.trimStart().startsWith("|") && index + 1 < lines.size && Regex("[| :\\-]+").matches(lines[index + 1].trim()) -> {
                    val rows = mutableListOf<List<String>>()
                    while (index < lines.size && lines[index].trimStart().startsWith("|")) {
                        val row = lines[index++].trim().trim('|').split('|').take(12).map { it.trim() }
                        if (!row.all { Regex(":?-+:?").matches(it) }) rows += row
                    }
                    result += MarkdownBlock.Table(rows)
                }
                Regex("^#{1,6} ").containsMatchIn(line) -> { result += MarkdownBlock.Heading(line.trimStart('#', ' '), line.takeWhile { it == '#' }.length); index++ }
                line.startsWith("> ") -> { result += MarkdownBlock.Quote(line.removePrefix("> ")); index++ }
                Regex("^\\s*(?:[-*+] |\\d+[.)] ).+").matches(line) -> {
                    val entry = Regex("^\\s*([-*+]|\\d+[.)]) (.*)").find(line)!!
                    result += MarkdownBlock.ListEntry(if (entry.groupValues[1] in listOf("-", "*", "+")) "•" else entry.groupValues[1], entry.groupValues[2]); index++
                }
                line.isBlank() -> index++
                else -> {
                    val paragraph = StringBuilder()
                    while (index < lines.size && lines[index].isNotBlank() && !lines[index].startsWith("> ") &&
                        !Regex("^\\s*(?:[-*+] |\\d+[.)] ).+").matches(lines[index]) && !lines[index].startsWith("```") && !Regex("^#{1,6} ").containsMatchIn(lines[index]) &&
                        !(lines[index].trimStart().startsWith("|") && index + 1 < lines.size && Regex("[| :\\-]+").matches(lines[index + 1].trim()))) {
                        paragraph.append(lines[index++]).append('\n')
                    }
                    if (paragraph.isNotBlank()) result += MarkdownBlock.Paragraph(paragraph.toString().trimEnd().let {
                        if (collapseSoftLines) it.replace(Regex("(?<!  )\\n"), " ") else it
                    })
                }
            }
        }
        return result
    }
    fun citations(text: String, ids: Set<Int>): AnnotatedString {
      val base = inline(text)
      return buildAnnotatedString {
        append(base)
        Regex("(?<![\\p{L}\\p{N}_])\\[(\\d+(?:,\\s*\\d+)*)]").findAll(base.text).forEach { group ->
            if (base.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && it.start <= group.range.first && it.end > group.range.last }) return@forEach
            Regex("\\d+").findAll(group.value).forEach { number ->
                val id = number.value.toIntOrNull()
                if (id in ids) addStringAnnotation("source", id.toString(), group.range.first + number.range.first, group.range.first + number.range.last + 1)
            }
        }
      }
    }
    fun inline(text: String): AnnotatedString = buildAnnotatedString {
        val pattern = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`|(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)")
        var start = 0
        pattern.findAll(text).forEach { match ->
            append(math(text.substring(start, match.range.first)))
            val style = when {
                match.groupValues[1].isNotEmpty() -> SpanStyle(fontWeight = FontWeight.SemiBold)
                match.groupValues[2].isNotEmpty() -> SpanStyle(fontFamily = FontFamily.Monospace)
                else -> SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            }
            withStyle(style) {
                append(match.groupValues[2].ifEmpty { math(match.groupValues[1].ifEmpty { match.groupValues[3] }) })
            }
            start = match.range.last + 1
        }
        append(math(text.substring(start)))
    }

    private fun math(text: String): String = Regex("\\\\\\(([^\\n]{1,220}?)\\\\\\)|\\\\\\[([^\\n]{1,220}?)\\\\\\]").replace(text) { match ->
        var value = match.groupValues[1].ifEmpty { match.groupValues[2] }
        for ((name, glyph) in mapOf("times" to "×", "div" to "÷", "pm" to "±", "leq" to "≤", "geq" to "≥",
            "neq" to "≠", "pi" to "π", "theta" to "θ", "infty" to "∞", "sum" to "∑", "sqrt" to "√")) {
            value = value.replace(Regex("\\\\${name}(?![A-Za-z])"), glyph)
        }
        Regex("\\\\frac\\{([^{}]+)}\\{([^{}]+)}").replace(value) { "(${it.groupValues[1]})/(${it.groupValues[2]})" }
    }
}

@Composable
fun MarkdownText(text: String, sourceIds: Set<Int> = emptySet(), collapseSoftLines: Boolean = true,
    textColor: Color = MaterialTheme.colorScheme.onSurface, accentColor: Color = MaterialTheme.colorScheme.primary,
    bulletColor: Color = textColor, onCitation: (Int) -> Unit = {}) {
    val blocks = remember(text, collapseSoftLines) { ChatMarkdown.parse(text, collapseSoftLines) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val linkColor = accentColor
    @Composable fun prose(value: String, level: Int = 0) {
        val base = remember(value, sourceIds) { ChatMarkdown.citations(value, sourceIds) }
        val annotated = remember(base, sourceIds, linkColor) { buildAnnotatedString {
            append(base)
            base.getStringAnnotations("source", 0, base.length).forEach { match ->
                addStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium, textDecoration = TextDecoration.Underline), match.start, match.end)
            }
        } }
        ClickableText(annotated, modifier = Modifier.fillMaxWidth(),
            style = (when (level) { 0 -> MaterialTheme.typography.bodyLarge; 1 -> MaterialTheme.typography.titleLarge; 2 -> MaterialTheme.typography.titleMedium; else -> MaterialTheme.typography.titleSmall }).copy(color = textColor),
            onClick = { offset -> annotated.getStringAnnotations("source", offset, offset).firstOrNull()?.item?.toIntOrNull()?.let(onCitation) })
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        blocks.forEach { block -> when (block) {
            is MarkdownBlock.Heading -> prose(block.text, block.level)
            is MarkdownBlock.Paragraph -> prose(block.text)
            is MarkdownBlock.Quote -> Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .heightIn(min = 20.dp)
                        .background(accentColor.copy(alpha = 0.55f), androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) { prose(block.text) }
            }
            is MarkdownBlock.ListEntry -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(block.marker, color = bulletColor, style = MaterialTheme.typography.bodyLarge)
                Box(Modifier.weight(1f)) { prose(block.text) }
            }
            is MarkdownBlock.Code -> Surface(
                Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Code",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                context.getSystemService(android.content.ClipboardManager::class.java)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("Code", block.text))
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("Copy code", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(
                        block.text,
                        Modifier.horizontalScroll(rememberScrollState()).padding(14.dp),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }
            }
            is MarkdownBlock.Table -> Surface(
                Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    block.rows.forEachIndexed { index, row ->
                        Row(Modifier.background(if (index == 0) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)) {
                            row.forEach { cell -> Box(Modifier.width(168.dp).padding(12.dp)) { prose(cell) } }
                        }
                        if (index < block.rows.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        } }
    }
}
