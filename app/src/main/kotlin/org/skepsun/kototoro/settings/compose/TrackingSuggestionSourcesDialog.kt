package org.skepsun.kototoro.settings.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.prefs.TrackingSuggestionSourcePolicy
import org.skepsun.kototoro.core.prefs.trackingSuggestionSourcePolicy
import org.skepsun.kototoro.details.ui.allowDetailsSuggestions
import org.skepsun.kototoro.parsers.model.ContentType

internal data class TrackingSuggestionSource(
    val key: String,
    val title: String,
    val origin: String?,
    val type: ContentType,
    val language: String,
) {
    val label get() = listOfNotNull(title, origin, language.takeIf(String::isNotEmpty)).joinToString(" · ")
}

internal fun filterTrackingSuggestionSources(
    sources: List<TrackingSuggestionSource>,
    name: String,
    type: ContentType?,
    language: String?,
): List<TrackingSuggestionSource> = sources.filter {
    it.title.contains(name.trim(), ignoreCase = true) && (type == null || it.type == type) &&
        (language == null || it.language == language)
}

internal fun selectedTrackingSuggestionSources(
    visible: List<TrackingSuggestionSource>,
    selected: Set<String>,
): Map<String, String> = visible.filter { it.key in selected }.associate { it.key to it.label }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackingSuggestionSourcesDialog(
    sources: List<TrackingSuggestionSource>?,
    excluded: Set<String>,
    included: Set<String>,
    masterEnabled: Boolean,
    imagesEnabled: Boolean,
    onChange: (Map<String, String>, TrackingSuggestionSourcePolicy) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf<ContentType?>(null) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember(query, type, language) { mutableStateOf(emptySet<String>()) }
    val visible = remember(sources, query, type, language) {
        filterTrackingSuggestionSources(sources.orEmpty(), query, type, language)
    }
    val targets = remember(visible, selected) { selectedTrackingSuggestionSources(visible, selected) }
    var pendingBatch by remember { mutableStateOf<Pair<TrackingSuggestionSourcePolicy, Set<String>>?>(null) }
    val types = remember(sources) { sources.orEmpty().map { it.type }.distinct().sorted() }
    val languages = remember(sources) { sources.orEmpty().map { it.language }.distinct().sorted() }
    val allLabel = stringResource(R.string.all)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize().imePadding(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tracking_manage_sources), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                }
                if (!masterEnabled) {
                    Text(stringResource(R.string.tracking_manage_master_off), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.tracking_manage_source_search)) },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val typeName = type?.let { stringResource(it.titleResId) } ?: allLabel
                    TrackingSourceMenu(stringResource(R.string.tracking_manage_type_filter, typeName)) {
                        DropdownMenuItem(text = { Text(allLabel) }, onClick = { it(); type = null })
                        types.forEach { option ->
                            DropdownMenuItem(text = { Text(stringResource(option.titleResId)) },
                                onClick = { it(); type = option })
                        }
                    }
                    val languageName = language?.let { languageLabel(it) } ?: allLabel
                    TrackingSourceMenu(stringResource(R.string.tracking_manage_language_filter, languageName)) {
                        DropdownMenuItem(text = { Text(allLabel) }, onClick = { it(); language = null })
                        languages.forEach { option ->
                            DropdownMenuItem(text = { Text(languageLabel(option)) }, onClick = { it(); language = option })
                        }
                    }
                }
                if (sources != null) {
                    Text(stringResource(R.string.tracking_manage_source_count, visible.size),
                        style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val allSelected = visible.isNotEmpty() && targets.size == visible.size
                    TextButton(enabled = visible.isNotEmpty(), onClick = {
                        selected = if (allSelected) emptySet() else visible.mapTo(mutableSetOf()) { it.key }
                    }) {
                        Text(stringResource(if (allSelected) R.string.deselect_all else R.string.tracking_manage_select_filtered))
                    }
                    TrackingSourceMenu(stringResource(R.string.tracking_manage_selected, targets.size),
                        enabled = targets.isNotEmpty()) { close ->
                        TrackingSuggestionSourcePolicy.entries.forEach { policy ->
                            DropdownMenuItem(text = { Text(stringResource(policy.batchResource(), targets.size)) },
                                onClick = {
                                    close()
                                    pendingBatch = policy to targets.keys.toSet()
                                })
                        }
                    }
                }
                if (visible.isEmpty()) {
                    Text(stringResource(if (sources == null) R.string.loading_ else R.string.tracking_manage_no_sources),
                        modifier = Modifier.padding(vertical = 12.dp))
                }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(visible, key = { it.key }) { source ->
                        val policy = trackingSuggestionSourcePolicy(source.key, excluded, included)
                        val onWhenMasterEnabled = allowDetailsSuggestions(true, excluded, source.key, source.type, imagesEnabled, included)
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = source.key in targets,
                                modifier = Modifier.semantics { contentDescription = source.label }, onCheckedChange = { checked ->
                                selected = if (checked) selected + source.key else selected - source.key
                            })
                            Column(Modifier.weight(1f)) {
                                Text(source.title, style = MaterialTheme.typography.bodyLarge)
                                Text(listOfNotNull(source.origin, stringResource(source.type.titleResId),
                                    languageLabel(source.language)).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TrackingSourceMenu(
                                stringResource(if (policy == TrackingSuggestionSourcePolicy.DEFAULT) {
                                    if (onWhenMasterEnabled) R.string.tracking_manage_default_on else R.string.tracking_manage_default_off
                                } else if (policy == TrackingSuggestionSourcePolicy.ENABLED) R.string.enabled else R.string.disabled),
                                modifier = Modifier.widthIn(max = 140.dp),
                            ) { close ->
                                TrackingSuggestionSourcePolicy.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(stringResource(option.labelResource())) },
                                        onClick = { close(); onChange(mapOf(source.key to source.label), option) })
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    pendingBatch?.let { (policy, keys) ->
        val stillVisibleTargets = selectedTrackingSuggestionSources(visible, keys)
        AlertDialog(
            onDismissRequest = { pendingBatch = null },
            title = { Text(stringResource(policy.batchResource(), stillVisibleTargets.size)) },
            text = { Text(stringResource(R.string.tracking_manage_batch_confirm)) },
            confirmButton = {
                TextButton(enabled = stillVisibleTargets.isNotEmpty(), onClick = {
                    onChange(stillVisibleTargets, policy)
                    pendingBatch = null
                    selected = emptySet()
                }) { Text(stringResource(R.string.tracking_manage_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatch = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun TrackingSourceMenu(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    options: @Composable ColumnScope.(() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(enabled = enabled, onClick = { expanded = true }) {
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options { expanded = false }
        }
    }
}

@Composable
private fun languageLabel(code: String): String = if (code.isEmpty()) {
    stringResource(R.string.tracking_manage_unknown_language)
} else Locale.forLanguageTag(code).displayName.ifBlank { code }

private fun TrackingSuggestionSourcePolicy.labelResource() = when (this) {
    TrackingSuggestionSourcePolicy.DEFAULT -> R.string.tracking_manage_default
    TrackingSuggestionSourcePolicy.ENABLED -> R.string.enable
    TrackingSuggestionSourcePolicy.DISABLED -> R.string.disable
}

private fun TrackingSuggestionSourcePolicy.batchResource() = when (this) {
    TrackingSuggestionSourcePolicy.DEFAULT -> R.string.tracking_manage_batch_default
    TrackingSuggestionSourcePolicy.ENABLED -> R.string.tracking_manage_batch_enable
    TrackingSuggestionSourcePolicy.DISABLED -> R.string.tracking_manage_batch_disable
}
