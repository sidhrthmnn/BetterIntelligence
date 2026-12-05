package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.chat.ChatActivity
import com.example.data.ChatMessageEntity
import com.example.grounding.GroundingResult
import com.example.ui.theme.chatColors
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Adaptive structured card for assistant responses, streaming or completed. */
@Composable
internal fun AnswerCard(
    message: ChatMessageEntity,
    live: ChatActivity?,
    latest: Boolean,
    web: Boolean,
    regenerate: () -> Unit,
    continueAnswer: () -> Unit,
    speak: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val shown = live?.text ?: message.content
    if (shown.isBlank()) return
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val colors = chatColors()
    val sources = remember(message.sourcesJson) { GroundingResult.sources(message.sourcesJson) }
    val fallbackLink = remember(message.sourcesJson) { GroundingResult.fallbackLink(message.sourcesJson) }
    val sourceIds = remember(sources) { sources.map { it.id }.toSet() }
    val image = remember(sources) { sources.firstOrNull { it.imageUrl.isNotBlank() } }
    val reportForm = remember { BuildConfig.AI_REPORT_FORM_URL.toHttpUrlOrNull()?.takeIf { it.isHttps } }
    var selected by remember { mutableStateOf<Int?>(null) }
    var showImage by rememberSaveable { mutableStateOf(false) }
    var showReport by rememberSaveable { mutableStateOf(false) }
    var actions by remember { mutableStateOf(false) }
    var copied by remember(shown) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    val (badgeLabel, badgeIcon, badgeTone) = when {
        live != null -> Triple(live.phase.ifBlank { "Generating…" }, Icons.Default.AutoAwesome, StatusTone.PRIMARY)
        message.groundingStatus in setOf("EVIDENCE_CITED", "SOURCE_EXCERPTS") ->
            Triple("Web verified", Icons.Default.Verified, StatusTone.SUCCESS)
        message.groundingStatus in setOf("PARTIALLY_SUPPORTED", "SOURCES_ONLY") ->
            Triple("Partial web", Icons.Default.Public, StatusTone.WARNING)
        message.groundingStatus in setOf("WEB_UNAVAILABLE", "LOCAL_UNVERIFIED") ->
            Triple("Search incomplete", Icons.Default.WarningAmber, StatusTone.NEUTRAL)
        message.groundingStatus == "IMPORTED_SOURCES" ->
            Triple("Imported", Icons.Default.Description, StatusTone.NEUTRAL)
        else -> Triple("On-device", Icons.Default.Memory, StatusTone.NEUTRAL)
    }
    val (badgeBg, badgeFg) = statusToneColors(badgeTone)

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("chat_answer_card"),
            shape = RoundedCornerShape(20.dp),
            color = colors.answer,
            border = BorderStroke(1.dp, colors.outline),
            tonalElevation = 1.dp,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BiAvatar(live != null, Modifier.size(26.dp))
                    Text(
                        text = "Better Intelligence",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = badgeBg,
                        modifier = Modifier.widthIn(max = 175.dp).testTag("answer_status_badge"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(badgeIcon, contentDescription = null, tint = badgeFg, modifier = Modifier.size(13.dp))
                            Text(
                                text = badgeLabel,
                                color = badgeFg,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                HorizontalDivider(color = colors.divider.copy(alpha = 0.65f))

                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (live != null) {
                        MarkdownText(
                            text = shown,
                            sourceIds = sourceIds,
                            onCitation = { selected = it },
                            textColor = colors.text,
                            accentColor = colors.accent,
                            bulletColor = colors.accent,
                            isStreaming = true,
                            highlightLead = false,
                            cardColor = colors.answerInnerCard,
                            borderColor = colors.divider,
                            citationBg = colors.citationBg,
                            citationText = colors.citationText,
                        )
                    } else {
                        SelectionContainer {
                            MarkdownText(
                                text = shown,
                                sourceIds = sourceIds,
                                onCitation = { selected = it },
                                textColor = colors.text,
                                accentColor = colors.accent,
                                bulletColor = colors.accent,
                                isStreaming = false,
                                highlightLead = sources.isNotEmpty(),
                                cardColor = colors.answerInnerCard,
                                borderColor = colors.divider,
                                citationBg = colors.citationBg,
                                citationText = colors.citationText,
                            )
                        }
                        if (fallbackLink != null && message.groundingStatus in
                            setOf("WEB_UNAVAILABLE", "LOCAL_UNVERIFIED", "PARTIALLY_SUPPORTED", "SOURCES_ONLY")) {
                            val host = fallbackLink.url.toHttpUrlOrNull()?.host.orEmpty()
                            OutlinedButton(
                                onClick = { runCatching { uri.openUri(fallbackLink.url) } },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("research_fallback_link"),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(if (fallbackLink.wasRead) "Open strongest source" else "Open best matching page",
                                        style = MaterialTheme.typography.labelLarge)
                                    Text(fallbackLink.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall)
                                    Text("$host · " + if (fallbackLink.wasRead) "Answer not fully verified" else "Page not verified",
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                            }
                        }
                        SourceReferences(
                            sources = sources,
                            selectedId = selected,
                            onDismiss = { selected = null },
                            cardColor = colors.answerInnerCard,
                            borderColor = colors.divider,
                            citationBg = colors.citationBg,
                            citationText = colors.citationText,
                        )
                        if (web && image != null) {
                            if (showImage) {
                                SourceImageCard(image, true) { runCatching { uri.openUri(image.url) } }
                            } else {
                                TextButton(onClick = { showImage = true }, contentPadding = PaddingValues(0.dp)) {
                                    Text("Show source image", color = colors.accent)
                                }
                            }
                        }
                        if (latest && message.messageState in setOf("STOPPED", "LENGTH_LIMIT") && message.groundingStatus == "LOCAL") {
                            TextButton(onClick = continueAnswer, contentPadding = PaddingValues(0.dp)) {
                                Text("Continue", color = colors.accent)
                            }
                        }
                    }
                }

                if (live == null) {
                    HorizontalDivider(color = colors.divider.copy(alpha = 0.65f))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val cleanModel = message.modelName.substringBefore(" · ").trim()
                        val attribution = when (message.groundingStatus) {
                            "IMPORTED_SOURCES" -> "Sources from Neuron export"
                            "EVIDENCE_CITED", "SOURCE_EXCERPTS" ->
                                listOfNotNull(cleanModel.takeIf(String::isNotBlank), "Web sources checked").joinToString(" · ")
                            "PARTIALLY_SUPPORTED", "SOURCES_ONLY" ->
                                listOfNotNull(cleanModel.takeIf(String::isNotBlank), "Limited web evidence").joinToString(" · ")
                            "WEB_UNAVAILABLE", "LOCAL_UNVERIFIED" -> "Web search incomplete"
                            "LOCAL" -> cleanModel.ifBlank { "On-device answer" }
                            else -> cleanModel
                        }
                        Text(
                            text = attribution,
                            color = colors.secondary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                copyAnswerToClipboard(context, shown)
                                copied = true
                            },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = if (copied) "Copied answer" else "Copy answer",
                                modifier = Modifier.size(16.dp),
                                tint = if (copied) colors.accent else colors.secondary,
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { actions = true },
                                modifier = Modifier.size(34.dp).testTag("answer_actions"),
                            ) {
                                Icon(Icons.Default.MoreHoriz, "Answer actions", Modifier.size(19.dp), tint = colors.secondary)
                            }
                            DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                                DropdownMenuItem(
                                    text = { Text("Copy answer") },
                                    onClick = { actions = false; copyAnswerToClipboard(context, shown); copied = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Share answer") },
                                    onClick = {
                                        actions = false
                                        context.startActivity(
                                            Intent.createChooser(
                                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shown),
                                                "Share answer",
                                            )
                                        )
                                    },
                                )
                                if (speak != null) {
                                    DropdownMenuItem(text = { Text("Read aloud") }, onClick = { actions = false; speak(shown) })
                                }
                                if (latest) {
                                    DropdownMenuItem(text = { Text("Regenerate") }, onClick = { actions = false; regenerate() })
                                }
                                if (reportForm != null && message.messageState != "ERROR") {
                                    DropdownMenuItem(text = { Text("Report response") }, onClick = { actions = false; showReport = true })
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showReport && reportForm != null) {
            ReportResponseForm(reportForm) { showReport = false }
        }
    }
}

private fun copyAnswerToClipboard(context: Context, value: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Better Intelligence", value))
}
