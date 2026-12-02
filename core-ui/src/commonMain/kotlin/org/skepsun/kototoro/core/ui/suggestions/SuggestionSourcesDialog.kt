package org.skepsun.kototoro.core.ui.suggestions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.chips.CompactChoicePill
import org.skepsun.kototoro.core.ui.settings.PreferenceDialog
import org.skepsun.kototoro.core.ui.settings.PreferenceDialogContent
import org.skepsun.kototoro.core.ui.settings.SettingsSearchField
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.settings.compose.SettingsDialogActionButton
import org.skepsun.kototoro.settings.compose.SettingsMaterialIcons

data class SuggestionSourceOption<C, S>(
    val id: String,
    val title: String,
    val contentType: C,
    val sourceType: S,
    val isAdult: Boolean = false,
)

fun <C, S> filterSuggestionSourceOptions(
    options: List<SuggestionSourceOption<C, S>>,
    query: String,
    contentTypes: Set<C>,
    sourceTypes: Set<S>,
    adult: Boolean? = null,
): List<SuggestionSourceOption<C, S>> {
    val needle = query.trim()
    return options.filter {
        (contentTypes.isEmpty() || it.contentType in contentTypes) &&
            (sourceTypes.isEmpty() || it.sourceType in sourceTypes) &&
            (adult == null || it.isAdult == adult) &&
            (it.title.contains(needle, ignoreCase = true) || it.id.contains(needle, ignoreCase = true))
    }
}

internal fun Set<String>.withVisibleSources(visibleIds: Set<String>, checked: Boolean): Set<String> =
    if (checked) this + visibleIds else this - visibleIds

fun <C, S> suggestionSourceSummary(
    selectedIds: Set<String>,
    options: List<SuggestionSourceOption<C, S>>,
    empty: String,
): String {
    if (selectedIds.isEmpty()) return empty
    val titles = options.asSequence().filter { it.id in selectedIds }.take(3).map { it.title }.toList()
    val remaining = selectedIds.size - titles.size
    return when {
        titles.isEmpty() -> "+$remaining"
        remaining > 0 -> titles.joinToString() + " +$remaining"
        else -> titles.joinToString()
    }
}

@Composable
fun <C, S> SuggestionSourcesDialog(
    title: String,
    options: List<SuggestionSourceOption<C, S>>,
    selectedIds: Set<String>,
    contentTypes: List<C>,
    sourceTypes: List<S>,
    contentLabel: @Composable (C) -> String,
    sourceLabel: @Composable (S) -> String,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
    bodyTag: String = "suggestion-source-picker",
    optionTagPrefix: String = "suggestion-source",
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    var query by remember { mutableStateOf("") }
    var draft by remember(selectedIds) { mutableStateOf(selectedIds) }
    var contentFilter by remember { mutableStateOf(emptySet<C>()) }
    var sourceFilter by remember { mutableStateOf(emptySet<S>()) }
    var adultFilter by remember { mutableStateOf<Boolean?>(null) }
    val visible = remember(options, query, contentFilter, sourceFilter, adultFilter) {
        filterSuggestionSourceOptions(options, query, contentFilter, sourceFilter, adultFilter)
    }
    val visibleIds = remember(visible) { visible.mapTo(HashSet()) { it.id } }
    val selectedVisible = remember(visibleIds, draft) { visibleIds.count { it in draft } }
    val isFiltered = query.isNotEmpty() || contentFilter.isNotEmpty() || sourceFilter.isNotEmpty() || adultFilter != null
    renderDialog(
        PreferenceDialogContent(
            title = title,
            onDismiss = onDismiss,
            text = {
                Column(Modifier.fillMaxWidth().testTag(bodyTag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = uiString("search_sources"),
                        inputModifier = Modifier.testTag("$bodyTag-query"),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SourceFacet(
                            title = uiString("content_types"),
                            allLabel = uiString("all_content"),
                            options = contentTypes,
                            selected = contentFilter,
                            label = contentLabel,
                            onSelect = { contentFilter = it },
                            tag = "$bodyTag-content",
                        )
                        SourceFacet(
                            title = uiString("source_types"),
                            allLabel = uiString("all_sources"),
                            options = sourceTypes,
                            selected = sourceFilter,
                            label = sourceLabel,
                            onSelect = { sourceFilter = it },
                            tag = "$bodyTag-ecosystem",
                        )
                        SourceFacet(
                            title = uiString("nsfw_filter_title"),
                            allLabel = uiString("all"),
                            options = listOf(false, true),
                            selected = setOfNotNull(adultFilter),
                            label = { if (it) uiString("nsfw") else uiString("sfw") },
                            onSelect = { adultFilter = it.singleOrNull() },
                            tag = "$bodyTag-adult",
                            singleChoice = true,
                        )
                    }
                    Text(
                        uiString("suggestion_source_picker_count", visible.size, draft.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow {
                        SettingsDialogActionButton(
                            text = uiString("select_all"),
                            onClick = { draft = draft.withVisibleSources(visibleIds, checked = true) },
                            enabled = selectedVisible < visibleIds.size,
                            modifier = Modifier.testTag("$bodyTag-select-visible"),
                        )
                        SettingsDialogActionButton(
                            text = uiString("deselect_all"),
                            onClick = { draft = draft.withVisibleSources(visibleIds, checked = false) },
                            enabled = selectedVisible > 0,
                            modifier = Modifier.testTag("$bodyTag-deselect-visible"),
                        )
                        if (isFiltered) {
                            SettingsDialogActionButton(
                                text = uiString("suggestion_source_picker_reset_filters"),
                                onClick = {
                                    query = ""
                                    contentFilter = emptySet()
                                    sourceFilter = emptySet()
                                    adultFilter = null
                                },
                                modifier = Modifier.testTag("$bodyTag-reset-filters"),
                            )
                        }
                    }
                    HorizontalDivider()
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                        if (visible.isEmpty()) {
                            item {
                                Text(
                                    uiString("nothing_found"),
                                    modifier = Modifier.padding(vertical = 16.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        items(visible, key = { it.id }) { option ->
                            val checked = option.id in draft
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .tvFocusable(shape = RoundedCornerShape(10.dp), addFocusTarget = false)
                                    .toggleable(checked, role = Role.Checkbox) {
                                        draft = draft.withVisibleSources(setOf(option.id), it)
                                    }
                                    .padding(horizontal = 4.dp)
                                    .testTag("$optionTagPrefix:${option.id}"),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked, onCheckedChange = null, modifier = Modifier.size(24.dp))
                                Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
                                    Text(option.title, style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${contentLabel(option.contentType)} · ${sourceLabel(option.sourceType)}" +
                                            if (option.isAdult) " · ${uiString("nsfw")}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                SettingsDialogActionButton(uiString("ok"), { onConfirm(draft) },
                    modifier = Modifier.testTag("$bodyTag-confirm"))
            },
            dismissButton = {
                Row {
                    SettingsDialogActionButton(
                        uiString("suggestion_source_picker_clear_selection"),
                        onClick = { draft = emptySet() },
                        enabled = draft.isNotEmpty(),
                        modifier = Modifier.testTag("$bodyTag-clear"),
                    )
                    SettingsDialogActionButton(uiString("cancel"), onDismiss,
                        modifier = Modifier.testTag("$bodyTag-cancel"))
                }
            },
        ),
    )
}

@Composable
private fun <T> SourceFacet(
    title: String,
    allLabel: String,
    options: List<T>,
    selected: Set<T>,
    label: @Composable (T) -> String,
    onSelect: (Set<T>) -> Unit,
    tag: String,
    singleChoice: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val caption = when (selected.size) {
        0 -> title
        1 -> label(selected.first())
        else -> uiString("filter_group_selected_count", title, selected.size)
    }
    val description = if (selected.size == 1) {
        uiString("suggestion_source_picker_filter_value", title, caption)
    } else {
        caption
    }
    Box {
        CompactChoicePill(
            selected = selected.isNotEmpty(),
            onClick = { expanded = true },
            label = caption,
            enabled = options.isNotEmpty(),
            trailingIcon = { Icon(SettingsMaterialIcons.KeyboardArrowDown, null, Modifier.size(14.dp)) },
            modifier = Modifier.testTag(tag).semantics { contentDescription = description },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(allLabel) },
                trailingIcon = { Checkbox(selected.isEmpty(), onCheckedChange = null) },
                onClick = { onSelect(emptySet()); expanded = false },
                modifier = Modifier.testTag("$tag-all").semantics { this.selected = selected.isEmpty() },
            )
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon = { Checkbox(option in selected, onCheckedChange = null) },
                    onClick = {
                        onSelect(when {
                            singleChoice -> setOf(option)
                            option in selected -> selected - option
                            else -> selected + option
                        })
                        if (singleChoice) expanded = false
                    },
                    modifier = Modifier.testTag("$tag:$option").semantics { this.selected = option in selected },
                )
            }
        }
    }
}
