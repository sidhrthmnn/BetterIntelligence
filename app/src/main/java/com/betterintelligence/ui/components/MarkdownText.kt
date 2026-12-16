package com.betterintelligence.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val text: String, val level: Int = 1) : MarkdownBlock
    data class Code(val text: String, val language: String = "") : MarkdownBlock
    data class Table(val rows: List<List<String>>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class ListEntry(val marker: String, val text: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

data class MarkdownSection(val heading: MarkdownBlock.Heading?, val blocks: List<MarkdownBlock>)

/** Bounded, text-only Markdown. HTML and model-authored URLs never execute. */
object ChatMarkdown {
    private val dividerLine = Regex("^\\s*(?:-{3,}|\\*{3,}|_{3,})\\s*$")
    private val headingLine = Regex("^#{1,6} ")
    private val listLine = Regex("^\\s*(?:[-*+] |\\d+[.)] ).+")
    private val citationGroup = Regex("(?<![\\p{L}\\p{N}_])\\[(\\d+(?:,\\s*\\d+)*)]")

    fun parse(text: String, collapseSoftLines: Boolean = true): List<MarkdownBlock> {
        val lines = text.take(100_000).lines()
        val result = mutableListOf<MarkdownBlock>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val trimmedFence = line.trimStart()
            when {
                trimmedFence.startsWith("```") -> {
                    val language = trimmedFence.removePrefix("```").trim().take(24)
                    val code = StringBuilder()
                    index++
                    while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
                        code.append(lines[index++]).append('\n')
                    }
                    result += MarkdownBlock.Code(code.toString().trimEnd(), language)
                    if (index < lines.size) index++
                }
                line.trimStart().startsWith("|") && index + 1 < lines.size && Regex("[| :\\-]+").matches(lines[index + 1].trim()) -> {
                    val rows = mutableListOf<List<String>>()
                    while (index < lines.size && lines[index].trimStart().startsWith("|")) {
                        val row = lines[index++].trim().trim('|').split('|').take(12).map { it.trim() }
                        if (!row.all { Regex(":?-+:?").matches(it) }) rows += row
                    }
                    result += MarkdownBlock.Table(rows)
                }
                headingLine.containsMatchIn(line) -> {
                    result += MarkdownBlock.Heading(line.trimStart('#', ' '), line.takeWhile { it == '#' }.length)
                    index++
                }
                dividerLine.matches(line) -> {
                    result += MarkdownBlock.Divider
                    index++
                }
                line.startsWith("> ") -> {
                    result += MarkdownBlock.Quote(line.removePrefix("> "))
                    index++
                }
                listLine.matches(line) -> {
                    val entry = Regex("^\\s*([-*+]|\\d+[.)]) (.*)").find(line)!!
                    val marker = if (entry.groupValues[1] in listOf("-", "*", "+")) "•" else entry.groupValues[1]
                    result += MarkdownBlock.ListEntry(marker, entry.groupValues[2])
                    index++
                }
                line.isBlank() -> index++
                else -> {
                    val paragraph = StringBuilder()
                    while (
                        index < lines.size &&
                        lines[index].isNotBlank() &&
                        !lines[index].startsWith("> ") &&
                        !listLine.matches(lines[index]) &&
                        !lines[index].trimStart().startsWith("```") &&
                        !headingLine.containsMatchIn(lines[index]) &&
                        !dividerLine.matches(lines[index]) &&
                        !(lines[index].trimStart().startsWith("|") && index + 1 < lines.size && Regex("[| :\\-]+").matches(lines[index + 1].trim()))
                    ) {
                        paragraph.append(lines[index++]).append('\n')
                    }
                    if (paragraph.isNotBlank()) {
                        result += MarkdownBlock.Paragraph(
                            paragraph.toString().trimEnd().let {
                                if (collapseSoftLines) it.replace(Regex("(?<!  )\\n"), " ") else it
                            }
                        )
                    }
                }
            }
        }
        return result
    }

    /** Closes any open code fence so partial streamed replies render cleanly as formatted cards. */
    fun parseStreaming(text: String, collapseSoftLines: Boolean = true): List<MarkdownBlock> {
        val trimmed = text.take(100_000)
        val fences = trimmed.lineSequence().count { it.trimStart().startsWith("```") }
        val balanced = if (fences % 2 == 1) "$trimmed\n```" else trimmed
        return parse(balanced, collapseSoftLines)
    }

    /** Groups headings and following content blocks into structured sections for card rendering. */
    fun sections(blocks: List<MarkdownBlock>): List<MarkdownSection> {
        if (blocks.isEmpty()) return emptyList()
        val result = mutableListOf<MarkdownSection>()
        var currentHeading: MarkdownBlock.Heading? = null
        var currentBlocks = mutableListOf<MarkdownBlock>()
        for (block in blocks) {
            if (block is MarkdownBlock.Heading) {
                if (currentHeading != null || currentBlocks.isNotEmpty()) {
                    result += MarkdownSection(currentHeading, currentBlocks.toList())
                }
                currentHeading = block
                currentBlocks = mutableListOf()
            } else {
                currentBlocks += block
            }
        }
        if (currentHeading != null || currentBlocks.isNotEmpty()) {
            result += MarkdownSection(currentHeading, currentBlocks.toList())
        }
        return result
    }

    /** Parses pipe-delimited structured metadata lines into metadata chips plus optional body prose. */
    fun parseStructuredPipeRow(text: String): Pair<List<Pair<String, String>>, String>? {
        if ("|" !in text) return null
        val segments = text.split(Regex("\\s*\\|\\s*")).map(String::trim).filter(String::isNotBlank)
        if (segments.size !in 2..6) return null
        val kv = Regex("^([A-Za-z][A-Za-z0-9 _/-]{1,26}):\\s+(.+)$")
        val parsed = segments.map { seg ->
            val match = kv.matchEntire(seg) ?: return null
            match.groupValues[1].trim() to match.groupValues[2].trim()
        }
        val chips = mutableListOf<Pair<String, String>>()
        var body = ""
        parsed.forEachIndexed { idx, (key, value) ->
            if (idx == parsed.lastIndex && value.length > 48) {
                body = value
            } else {
                chips += key to value
            }
        }
        if (chips.isEmpty()) return null
        return chips to body
    }

    fun citations(text: String, ids: Set<Int>): AnnotatedString {
        val base = inline(text)
        return buildAnnotatedString {
            append(base)
            citationGroup.findAll(base.text).forEach { group ->
                if (base.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && it.start <= group.range.first && it.end > group.range.last }) return@forEach
                Regex("\\d+").findAll(group.value).forEach { number ->
                    val id = number.value.toIntOrNull()
                    if (id in ids) addStringAnnotation("source", id.toString(), group.range.first + number.range.first, group.range.first + number.range.last + 1)
                }
            }
        }
    }

    internal fun inlineWithCitationPills(text: String, ids: Set<Int>): Pair<AnnotatedString, List<Int>> {
        val base = inline(text)
        if (ids.isEmpty()) return base to emptyList()
        val matches = citationGroup.findAll(base.text).filterNot { group ->
            base.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && it.start <= group.range.first && it.end > group.range.last }
        }.toList()
        if (matches.isEmpty()) return base to emptyList()
        val usedIds = linkedSetOf<Int>()
        val annotated = buildAnnotatedString {
            var cursor = 0
            for (group in matches) {
                val parsedIds = Regex("\\d+").findAll(group.value).mapNotNull { it.value.toIntOrNull() }.filter { it in ids }.toList()
                if (parsedIds.isEmpty()) continue
                append(base.subSequence(cursor, group.range.first))
                parsedIds.forEachIndexed { idx, id ->
                    if (idx > 0) append(" ")
                    appendInlineContent("cite_$id", "[$id]")
                    usedIds += id
                }
                cursor = group.range.last + 1
            }
            if (cursor < base.length) append(base.subSequence(cursor, base.length))
        }
        return annotated to usedIds.toList()
    }

    fun inline(text: String): AnnotatedString = buildAnnotatedString {
        val pattern = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`|(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)")
        var start = 0
        pattern.findAll(text).forEach { match ->
            append(math(text.substring(start, match.range.first)))
            val style = when {
                match.groupValues[1].isNotEmpty() -> SpanStyle(fontWeight = FontWeight.SemiBold)
                match.groupValues[2].isNotEmpty() -> SpanStyle(fontFamily = FontFamily.Monospace)
                else -> SpanStyle(fontStyle = FontStyle.Italic)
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

private sealed interface RenderRun {
    data class Single(val block: MarkdownBlock) : RenderRun
    data class ListGroup(val entries: List<MarkdownBlock.ListEntry>) : RenderRun
}

private fun groupListRuns(blocks: List<MarkdownBlock>): List<RenderRun> {
    val runs = mutableListOf<RenderRun>()
    val pendingList = mutableListOf<MarkdownBlock.ListEntry>()
    fun flushList() {
        if (pendingList.isNotEmpty()) {
            runs += RenderRun.ListGroup(pendingList.toList())
            pendingList.clear()
        }
    }
    for (block in blocks) {
        if (block is MarkdownBlock.ListEntry) {
            pendingList += block
        } else {
            flushList()
            runs += RenderRun.Single(block)
        }
    }
    flushList()
    return runs
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkdownText(
    text: String,
    sourceIds: Set<Int> = emptySet(),
    collapseSoftLines: Boolean = true,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    bulletColor: Color = textColor,
    onCitation: (Int) -> Unit = {},
    isStreaming: Boolean = false,
    highlightLead: Boolean = false,
    cardColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    citationBg: Color = MaterialTheme.colorScheme.primaryContainer,
    citationText: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    val blocks = remember(text, collapseSoftLines, isStreaming) {
        if (isStreaming) ChatMarkdown.parseStreaming(text, collapseSoftLines)
        else ChatMarkdown.parse(text, collapseSoftLines)
    }
    val sections = remember(blocks) { ChatMarkdown.sections(blocks) }
    val titledCount = remember(sections) { sections.count { it.heading != null && it.blocks.isNotEmpty() } }
    val useSectionCards = titledCount >= 2 || (titledCount == 1 && sections.first().heading == null && sections.first().blocks.isNotEmpty())

    @Composable
    fun Prose(value: String, level: Int = 0, styleOverride: TextStyle? = null) {
        val (annotated, pillIds) = remember(value, sourceIds) { ChatMarkdown.inlineWithCitationPills(value, sourceIds) }
        val inlineContent = remember(pillIds, citationBg, citationText) {
            pillIds.associate { id ->
                val digits = id.toString().length
                "cite_$id" to InlineTextContent(
                    Placeholder(
                        width = (15 + digits * 7).sp,
                        height = 20.sp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                    )
                ) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 1.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = citationBg,
                            border = BorderStroke(0.75.dp, citationText.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .semantics { contentDescription = "Source $id" }
                                .clickable { onCitation(id) },
                        ) {
                            Text(
                                text = id.toString(),
                                color = citationText,
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }
        val baseStyle = styleOverride ?: when (level) {
            0 -> MaterialTheme.typography.bodyLarge
            1 -> MaterialTheme.typography.titleLarge
            2 -> MaterialTheme.typography.titleMedium
            else -> MaterialTheme.typography.titleSmall
        }
        Text(
            text = annotated,
            modifier = Modifier.fillMaxWidth(),
            style = baseStyle.copy(color = textColor),
            inlineContent = inlineContent,
        )
    }

    @Composable
    fun ListEntryRow(entry: MarkdownBlock.ListEntry) {
        val isOrdered = entry.marker != "•"
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (isOrdered) {
                val number = entry.marker.trimEnd('.', ')')
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = citationBg,
                    modifier = Modifier.padding(top = 2.dp).defaultMinSize(minWidth = 22.dp, minHeight = 22.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                        Text(
                            text = number,
                            color = citationText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            } else {
                Box(
                    Modifier
                        .padding(top = 9.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(bulletColor)
                )
            }
            Box(Modifier.weight(1f)) { Prose(entry.text) }
        }
    }

    @Composable
    fun StructuredPipeBlock(chips: List<Pair<String, String>>, body: String, insideCard: Boolean) {
        @Composable
        fun Inner() {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    chips.forEach { (key, value) ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = citationBg.copy(alpha = 0.72f),
                        ) {
                            Text(
                                text = "$key: $value",
                                color = citationText,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                if (body.isNotBlank()) Prose(body)
            }
        }
        if (insideCard) {
            Column(Modifier.fillMaxWidth()) { Inner() }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = cardColor,
                border = BorderStroke(1.dp, borderColor),
            ) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) { Inner() }
            }
        }
    }

    @Composable
    fun CodeCard(block: MarkdownBlock.Code) {
        val context = LocalContext.current
        var copied by remember(block.text) { mutableStateOf(false) }
        LaunchedEffect(copied) {
            if (copied) {
                delay(1800)
                copied = false
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = cardColor,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, borderColor),
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(borderColor.copy(alpha = 0.35f))
                        .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = block.language.ifBlank { "Code" }.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = textColor.copy(alpha = 0.72f),
                    )
                    TextButton(
                        onClick = {
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("Code", block.text))
                            copied = true
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(if (copied) "Copied" else "Copy code", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Text(
                    text = block.text,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(14.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                )
            }
        }
    }

    @Composable
    fun RenderBlockList(sectionBlocks: List<MarkdownBlock>, insideCard: Boolean, applyLeadHighlight: Boolean) {
        val runs = remember(sectionBlocks) { groupListRuns(sectionBlocks) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            runs.forEachIndexed { runIdx, run ->
                when (run) {
                    is RenderRun.ListGroup -> {
                        if (!insideCard && run.entries.size >= 2) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = cardColor,
                                border = BorderStroke(1.dp, borderColor),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    run.entries.forEach { entry -> ListEntryRow(entry) }
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                run.entries.forEach { entry -> ListEntryRow(entry) }
                            }
                        }
                    }
                    is RenderRun.Single -> when (val block = run.block) {
                        is MarkdownBlock.Heading -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.width(3.dp).height(18.dp).background(accentColor, RoundedCornerShape(999.dp)))
                                Box(Modifier.weight(1f)) { Prose(block.text, block.level) }
                            }
                        }
                        is MarkdownBlock.Paragraph -> {
                            val structured = remember(block.text) { ChatMarkdown.parseStructuredPipeRow(block.text) }
                            val isLead = applyLeadHighlight && runIdx == 0 && runs.size > 1 &&
                                structured == null && block.text.length <= 280 && !block.text.trimEnd().endsWith(':')
                            when {
                                structured != null -> StructuredPipeBlock(structured.first, structured.second, insideCard)
                                isLead -> Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = accentColor.copy(alpha = 0.08f),
                                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.18f)),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Box(
                                            Modifier
                                                .padding(top = 3.dp)
                                                .width(3.dp)
                                                .heightIn(min = 18.dp)
                                                .background(accentColor, RoundedCornerShape(999.dp))
                                        )
                                        Box(Modifier.weight(1f)) {
                                            Prose(
                                                block.text,
                                                styleOverride = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                                            )
                                        }
                                    }
                                }
                                else -> Prose(block.text)
                            }
                        }
                        is MarkdownBlock.Quote -> Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = cardColor.copy(alpha = 0.7f),
                            border = BorderStroke(1.dp, borderColor),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier
                                        .width(3.dp)
                                        .heightIn(min = 20.dp)
                                        .background(accentColor.copy(alpha = 0.7f), RoundedCornerShape(999.dp))
                                )
                                Box(Modifier.weight(1f)) { Prose(block.text) }
                            }
                        }
                        is MarkdownBlock.Divider -> HorizontalDivider(color = borderColor.copy(alpha = 0.7f))
                        is MarkdownBlock.Code -> CodeCard(block)
                        is MarkdownBlock.Table -> Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, borderColor),
                        ) {
                            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                block.rows.forEachIndexed { index, row ->
                                    val rowBg = when {
                                        index == 0 -> cardColor
                                        index % 2 == 0 -> cardColor.copy(alpha = 0.35f)
                                        else -> Color.Transparent
                                    }
                                    Row(Modifier.background(rowBg)) {
                                        row.forEach { cell ->
                                            Box(Modifier.widthIn(min = 120.dp, max = 210.dp).padding(horizontal = 12.dp, vertical = 10.dp)) {
                                                Prose(
                                                    cell,
                                                    styleOverride = if (index == 0) MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                                    else MaterialTheme.typography.bodyMedium
                                                )
                                            }
                                        }
                                    }
                                    if (index < block.rows.lastIndex) HorizontalDivider(color = borderColor.copy(alpha = 0.75f))
                                }
                            }
                        }
                        is MarkdownBlock.ListEntry -> ListEntryRow(block)
                    }
                }
            }
        }
    }

    if (useSectionCards) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            sections.forEachIndexed { idx, section ->
                if (section.heading != null && section.blocks.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = cardColor,
                        border = BorderStroke(1.dp, borderColor),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.width(3.dp).height(18.dp).background(accentColor, RoundedCornerShape(999.dp)))
                                Box(Modifier.weight(1f)) { Prose(section.heading.text, section.heading.level) }
                            }
                            HorizontalDivider(color = borderColor.copy(alpha = 0.5f))
                            RenderBlockList(section.blocks, insideCard = true, applyLeadHighlight = false)
                        }
                    }
                } else {
                    val combined = listOfNotNull(section.heading) + section.blocks
                    RenderBlockList(combined, insideCard = false, applyLeadHighlight = highlightLead && idx == 0)
                }
            }
        }
    } else {
        RenderBlockList(blocks, insideCard = false, applyLeadHighlight = highlightLead)
    }
}
