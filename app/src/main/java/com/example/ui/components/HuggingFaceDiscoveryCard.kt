package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.HuggingFaceCatalog
import com.example.engine.HuggingFaceGgufFile
import com.example.engine.HuggingFaceModelSearchResult
import com.example.ui.screens.ModelPresentation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HuggingFaceDiscoveryCard(
    searchQuery: String,
    searchResults: List<HuggingFaceModelSearchResult>,
    isSearching: Boolean,
    selectedRepoId: String?,
    repoGgufFiles: List<HuggingFaceGgufFile>,
    isLoadingFiles: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onSelectRepo: (String) -> Unit,
    onClearRepoSelection: () -> Unit,
    onDownloadGgufFile: (String, HuggingFaceGgufFile) -> Unit,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    availableRamMb: Long? = null,
    formatFilter: String = "ALL",
    sortBy: String = "downloads",
    onFormatFilterChange: (String) -> Unit = {},
    onSortByChange: (String) -> Unit = {},
    installedFilenames: Set<String> = emptySet()
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var lastSearch by remember { mutableStateOf<String?>(null) }
    var fitsOnly by remember { mutableStateOf(false) }
    val budgetMb = availableRamMb?.takeIf { it > 0L } ?: 4096L

    fun runSearch(value: String) {
        lastSearch = value
        onSearch(value)
    }

    Column(
        modifier.fillMaxWidth().testTag("hf_discovery_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!initiallyExpanded) {
            TextButton(onClick = { expanded = !expanded }) {
                Icon(Icons.Default.Public, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Browse Hugging Face Hub")
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
        }

        if (expanded) {
            ScreenCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = {
                                Text(
                                    "Search models or paste owner/repo",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchQueryChange(""); runSearch("") }) {
                                        Icon(Icons.Default.Close, "Clear", Modifier.size(18.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runSearch(searchQuery) }),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).testTag("hf_search_input")
                        )
                        FilledTonalButton(
                            onClick = { runSearch(searchQuery) },
                            enabled = !isSearching,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            modifier = Modifier.testTag("hf_search_submit_btn")
                        ) {
                            Text("Go")
                        }
                    }

                    // Quick search chips
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Qwen3", "Gemma 3", "Llama 3.2", "Phi-4", "Mistral", "DeepSeek").forEach { tag ->
                            AssistChip(
                                onClick = { onSearchQueryChange(tag); runSearch(tag) },
                                label = { Text(tag, style = MaterialTheme.typography.labelMedium) },
                                shape = RoundedCornerShape(999.dp)
                            )
                        }
                    }

                    // Format filter + Sort row
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("ALL" to "All formats", "GGUF" to "GGUF", "LITERT" to "LiteRT-LM").forEach { (key, label) ->
                            FilterChip(
                                selected = formatFilter == key,
                                onClick = { onFormatFilterChange(key) },
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.testTag("hf_format_$key")
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        listOf("downloads" to "Popular", "likes" to "Likes", "recent" to "Recent").forEach { (key, label) ->
                            FilterChip(
                                selected = sortBy == key,
                                onClick = { onSortByChange(key) },
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = if (sortBy == key) {
                                    { Icon(Icons.Default.Check, null, Modifier.size(14.dp)) }
                                } else null,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.testTag("hf_sort_$key")
                            )
                        }
                    }
                }
            }

            if (isSearching) {
                ScreenCard {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            if (searchQuery.isBlank()) "Loading trending on-device models…"
                            else "Searching Hugging Face for \"${searchQuery.trim()}\"…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (searchResults.isEmpty() && lastSearch != null) {
                ScreenCard {
                    Text("No compatible GGUF or LiteRT-LM packages found", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Try a broader name or enter an exact owner/repo such as bartowski/Llama-3.2-3B-Instruct-GGUF.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (searchResults.isNotEmpty() && searchQuery.isBlank()) {
                        SectionLabel("Trending mobile models")
                    }
                    searchResults.forEach { repo ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().testTag("hf_model_${repo.repoId}"),
                            onClick = { onSelectRepo(repo.repoId) }
                        ) {
                            Column(
                                Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            repo.modelName,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            repo.repoId,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        val tags = repo.formats.ifEmpty { setOf("GGUF") }
                                        tags.take(2).forEach { fmt ->
                                            StatusPill(fmt, StatusTone.PRIMARY)
                                        }
                                    }
                                }

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${formatCompactCount(repo.downloads)} downloads · ${formatCompactCount(repo.likes)} likes · ${repo.ggufFileCount} files",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    TextButton(
                                        onClick = { onSelectRepo(repo.repoId) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("hf_download_${repo.repoId}")
                                    ) {
                                        Text("Browse files", fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.width(4.dp))
                                        Icon(Icons.Default.ArrowForward, null, Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (selectedRepoId != null) {
        val recommended = remember(repoGgufFiles, budgetMb) {
            HuggingFaceCatalog.recommendBestFile(repoGgufFiles, budgetMb)
        }
        val visibleFiles = remember(repoGgufFiles, fitsOnly, budgetMb) {
            if (fitsOnly) repoGgufFiles.filter { it.recommendedRamMb <= budgetMb } else repoGgufFiles
        }
        ModalBottomSheet(onDismissRequest = onClearRepoSelection) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(selectedRepoId.substringAfter('/'), style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${selectedRepoId.substringBefore('/')} · Safe RAM budget ~${ModelPresentation.size(budgetMb)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/$selectedRepoId")))
                    }) {
                        Text("HF Page")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = fitsOnly,
                        onClick = { fitsOnly = !fitsOnly },
                        label = { Text("Fits my phone (≤ ${ModelPresentation.size(budgetMb)})") },
                        leadingIcon = if (fitsOnly) {
                            { Icon(Icons.Default.Check, null, Modifier.size(15.dp)) }
                        } else null
                    )
                }

                if (isLoadingFiles) {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (visibleFiles.isEmpty()) {
                    ScreenCard {
                        Text(
                            if (fitsOnly) "No quantizations in this repository fit within ${ModelPresentation.size(budgetMb)} safe RAM."
                            else "No downloadable GGUF or LiteRT-LM packages found in $selectedRepoId.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visibleFiles, key = { it.filename }) { file ->
                            val isRecommended = recommended?.filename == file.filename
                            val ramFits = file.recommendedRamMb <= budgetMb
                            val tightFit = ramFits && file.recommendedRamMb > (budgetMb * 0.85)
                            val expectedLocal = HuggingFaceCatalog.localFilename(selectedRepoId, file)
                            val alreadyInstalled = expectedLocal in installedFilenames

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isRecommended) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                                else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    width = if (isRecommended) 1.5.dp else 1.dp,
                                    color = if (isRecommended) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                file.quantization,
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            if (isRecommended) {
                                                StatusPill("Best fit", StatusTone.PRIMARY)
                                            } else if (!ramFits) {
                                                StatusPill("Exceeds RAM", StatusTone.ERROR)
                                            } else if (tightFit) {
                                                StatusPill("Tight fit", StatusTone.WARNING)
                                            } else {
                                                StatusPill("Fits easily", StatusTone.SUCCESS)
                                            }
                                        }
                                        Text(
                                            file.filename.substringAfterLast('/'),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            buildString {
                                                append("${ModelPresentation.size(file.sizeMb)} download · ~${ModelPresentation.size(file.recommendedRamMb.toLong())} RAM")
                                                if (!file.sha256Oid.isNullOrBlank()) append(" · SHA-256")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (alreadyInstalled) {
                                        StatusPill("Installed", StatusTone.SUCCESS)
                                    } else {
                                        FilledTonalButton(
                                            onClick = { onDownloadGgufFile(selectedRepoId, file) },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("hf_file_download_${file.filename}")
                                        ) {
                                            Text("Get")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatCompactCount(count: Int): String = when {
    count >= 1_000_000 -> "%.1fM".format(count / 1_000_000f)
    count >= 1_000 -> "%.1fK".format(count / 1_000f)
    else -> count.toString()
}
