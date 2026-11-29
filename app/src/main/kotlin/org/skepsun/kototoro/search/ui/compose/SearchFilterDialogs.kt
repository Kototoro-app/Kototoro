package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.CompactFilterChip
import org.skepsun.kototoro.core.ui.compose.CompactFilterChipFlow
import org.skepsun.kototoro.core.ui.compose.FilterFacetChip
import org.skepsun.kototoro.core.ui.compose.FilterPanelGroup
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
import org.skepsun.kototoro.core.ui.model.titleRes
import org.skepsun.kototoro.core.ui.theme.popupMenuContainerColor
import org.skepsun.kototoro.filter.data.PersistableFilter.Companion.MAX_TITLE_LENGTH
import org.skepsun.kototoro.filter.ui.model.UiTagGroup
import org.skepsun.kototoro.filter.ui.model.tagGroupNeedsExpand
import org.skepsun.kototoro.filter.ui.model.tagGroupPreviewLimit
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.SortOrder
import java.util.Locale

@Composable
internal fun SaveFilterNameDialog(
    initialValue: String,
    existingNames: Set<String>,
    rejectExistingName: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    val trimmed = value.trim()
    val hasError = trimmed.isEmpty() || (rejectExistingName && trimmed in existingNames)

    SearchInputDialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.save_filter),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(MAX_TITLE_LENGTH) },
                    modifier = Modifier.fillMaxWidth().tvTextInputFocusEscape(),
                    singleLine = true,
                    label = { Text(text = stringResource(R.string.filter_name)) },
                    isError = hasError,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                    ),
                )
                if (hasError) {
                    Text(
                        text = stringResource(R.string.invalid_value_message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        actions = {
            TvTextButton(onClick = onDismiss) {
                Text(text = stringResource(android.R.string.cancel))
            }
            TvTextButton(
                enabled = !hasError,
                onClick = { onConfirm(trimmed) },
            ) {
                Text(stringResource(R.string.save))
            }
        },
    )
}

@Composable
internal fun TextInputTagDialog(
    title: String,
    initialValue: String,
    onConfirm: (String) -> Unit,
    onClear: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }

    SearchInputDialogSurface(
        onDismissRequest = onDismissRequest,
        title = title,
        content = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth().tvTextInputFocusEscape(),
                singleLine = true,
                label = { Text(text = title) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                ),
            )
        },
        actions = {
            TvTextButton(onClick = onClear) {
                Text(text = stringResource(R.string.clear))
            }
            TvTextButton(onClick = onDismissRequest) {
                Text(text = stringResource(android.R.string.cancel))
            }
            TvTextButton(onClick = { onConfirm(value) }) {
                Text(text = stringResource(android.R.string.ok))
            }
        },
    )
}

@Composable
internal fun SortOrderFilterSection(
    sourceName: String,
    sortOrders: List<SortOrder>,
    selectedSortOrder: SortOrder?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSortOrderChange: (SortOrder) -> Unit,
) {
    val selectedLabel = selectedSortOrder?.let { resolveSortOrderLabel(sourceName, it) }
        ?: stringResource(R.string.sort_order)
    Box {
        FilterFacetChip(
            label = selectedLabel,
            selected = selectedSortOrder != null,
            onClick = { onExpandedChange(!expanded) },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_sort),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            trailingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
        )

        DropdownMenu(
            containerColor = MaterialTheme.colorScheme.popupMenuContainerColor(),
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.widthIn(min = 180.dp, max = 280.dp),
        ) {
            sortOrders.forEach { item ->
                val selected = item == selectedSortOrder
                TvDropdownMenuItem(
                    text = { Text(resolveSortOrderLabel(sourceName, item)) },
                    onClick = {
                        onSortOrderChange(item)
                        onExpandedChange(false)
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                if (selected) R.drawable.ic_check else R.drawable.ic_sort,
                            ),
                            contentDescription = null,
                            tint = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
internal fun LocaleFilterSection(
    locales: List<Locale?>,
    selectedLocale: Locale?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onLocaleChange: (Locale?) -> Unit,
) {
    val selectedLabel = localeLabel(selectedLocale)
    Box {
        FilterFacetChip(
            label = selectedLabel,
            selected = selectedLocale != null,
            onClick = { onExpandedChange(!expanded) },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_language),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            trailingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
        )
        DropdownMenu(
            containerColor = MaterialTheme.colorScheme.popupMenuContainerColor(),
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.widthIn(min = 160.dp, max = 260.dp),
        ) {
            locales.forEach { locale ->
                val selected = locale == selectedLocale
                TvDropdownMenuItem(
                    text = { Text(localeLabel(locale)) },
                    onClick = {
                        onLocaleChange(locale)
                        onExpandedChange(false)
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                if (selected) R.drawable.ic_check else R.drawable.ic_language,
                            ),
                            contentDescription = null,
                            tint = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
internal fun FilterPanelSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIconRes: Int,
    modifier: Modifier = Modifier,
) {
    val fieldShape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .height(38.dp)
            .background(
                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f),
                fieldShape,
            )
            .border(
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                fieldShape,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(leadingIconRes),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f).tvTextInputFocusEscape(),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .clickable { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.clear),
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun localeLabel(locale: Locale?): String = if (locale == null) {
    stringResource(R.string.all)
} else {
    locale.getDisplayName(locale).ifBlank { locale.toLanguageTag() }
}

@Composable
private fun resolveSortOrderLabel(sourceName: String, order: SortOrder): String {
    return if (sourceName.startsWith("TRACKING_BANGUMI_")) {
        when (order) {
            SortOrder.RATING -> stringResource(R.string.sort_by_ranking)
            SortOrder.POPULARITY -> stringResource(R.string.sort_by_popularity_label)
            SortOrder.ADDED -> stringResource(R.string.sort_by_collection)
            SortOrder.NEWEST -> stringResource(R.string.sort_by_date_label)
            SortOrder.ALPHABETICAL -> stringResource(R.string.sort_by_name_label)
            else -> stringResource(order.titleRes)
        }
    } else {
        stringResource(order.titleRes)
    }
}

@Composable
internal fun TagGroupsSection(
    title: String,
    tagGroups: List<UiTagGroup>,
    excludeMode: Boolean,
    isTextInputTag: (ContentTag) -> Boolean,
    textInputValue: (ContentTag) -> String?,
    textInputLabel: (ContentTag) -> String,
    onToggleTag: (ContentTag, Boolean, Boolean) -> Unit,
    onTextInputTagClick: (ContentTag) -> Unit,
) {
    val visibleGroups = tagGroups.filter { it.tags.isNotEmpty() }
    if (visibleGroups.isEmpty()) return
    var query by rememberSaveable(title, excludeMode) { mutableStateOf("") }
    val singleGroup = visibleGroups.singleOrNull()
    val showSearch = tagGroupNeedsExpand(visibleGroups.sumOf { it.tags.size })
    val singleGroupAction = singleGroup?.takeIf { tagGroupNeedsExpand(it.tags.size) }

    FilterPanelGroup(
        title = title,
        card = false,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showSearch || singleGroupAction != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showSearch) {
                        FilterPanelSearchField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = stringResource(R.string.search),
                            leadingIconRes = R.drawable.ic_search,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    singleGroupAction?.let { group ->
                        TagGroupDropdown(
                            group = group,
                            excludeMode = excludeMode,
                            isTextInputTag = isTextInputTag,
                            textInputValue = textInputValue,
                            textInputLabel = textInputLabel,
                            onToggleTag = onToggleTag,
                            onTextInputTagClick = onTextInputTagClick,
                        )
                    }
                }
            }
            visibleGroups.forEach { group ->
                TagGroupContent(
                    group = group,
                    showTitle = singleGroup == null,
                    query = query,
                    excludeMode = excludeMode,
                    isTextInputTag = isTextInputTag,
                    textInputValue = textInputValue,
                    textInputLabel = textInputLabel,
                    onToggleTag = onToggleTag,
                    onTextInputTagClick = onTextInputTagClick,
                )
            }
        }
    }
}

@Composable
private fun TagGroupContent(
    group: UiTagGroup,
    showTitle: Boolean,
    query: String,
    excludeMode: Boolean,
    isTextInputTag: (ContentTag) -> Boolean,
    textInputValue: (ContentTag) -> String?,
    textInputLabel: (ContentTag) -> String,
    onToggleTag: (ContentTag, Boolean, Boolean) -> Unit,
    onTextInputTagClick: (ContentTag) -> Unit,
) {
    val orderedTags = remember(group, query) {
        (group.selected.toList() + group.tags.filterNot { it in group.selected }.sortedBy { it.title })
            .distinctBy { it.key }
            .filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }
    }
    val previewLimit = tagGroupPreviewLimit(total = group.tags.size, searching = query.isNotBlank())
    val visibleTags = remember(orderedTags, previewLimit) { orderedTags.take(previewLimit) }
    val canExpand = tagGroupNeedsExpand(group.tags.size)

    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showTitle && group.title.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (canExpand) {
                    TagGroupDropdown(
                        group = group,
                        excludeMode = excludeMode,
                        isTextInputTag = isTextInputTag,
                        textInputValue = textInputValue,
                        textInputLabel = textInputLabel,
                        onToggleTag = onToggleTag,
                        onTextInputTagClick = onTextInputTagClick,
                    )
                }
            }
        }

        CompactFilterChipFlow {
            visibleTags.forEach { tag ->
                val value = textInputValue(tag)
                val textInput = isTextInputTag(tag) || value != null
                val selected = if (textInput) {
                    !value.isNullOrBlank()
                } else {
                    tag in group.selected
                }
                val label = if (textInput && !value.isNullOrBlank()) {
                    "${textInputLabel(tag)}: $value"
                } else if (textInput) {
                    textInputLabel(tag)
                } else {
                    tag.title
                }
                CompactFilterChip(
                    selected = selected,
                    onClick = {
                        if (textInput) {
                            onTextInputTagClick(tag)
                        } else {
                            onToggleTag(tag, !selected, excludeMode)
                        }
                    },
                    label = label,
                    icon = searchPanelSelectionIcon(selected = selected, excludeMode = excludeMode),
                )
            }
        }
    }
}

internal fun searchPanelSelectionIcon(
    selected: Boolean,
    excludeMode: Boolean = false,
): (@Composable () -> Unit)? = if (!selected) {
    null
} else if (excludeMode) {
    {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
        )
    }
} else {
    {
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun TagGroupDropdown(
    group: UiTagGroup,
    excludeMode: Boolean,
    isTextInputTag: (ContentTag) -> Boolean,
    textInputValue: (ContentTag) -> String?,
    textInputLabel: (ContentTag) -> String,
    onToggleTag: (ContentTag, Boolean, Boolean) -> Unit,
    onTextInputTagClick: (ContentTag) -> Unit,
) {
    var expanded by rememberSaveable(group.title, excludeMode) { mutableStateOf(false) }
    val orderedTags = remember(group) {
        (group.selected.toList() + group.tags.filterNot { it in group.selected }.sortedBy { it.title })
            .distinctBy { it.key }
    }
    Box {
        IconButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.size(28.dp).tvIconButtonRing(),
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.show_more),
                modifier = Modifier.size(16.dp),
            )
        }
        DropdownMenu(
            containerColor = MaterialTheme.colorScheme.popupMenuContainerColor(),
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .widthIn(min = 220.dp, max = 320.dp)
                .heightIn(max = 360.dp),
        ) {
            orderedTags.forEach { tag ->
                val value = textInputValue(tag)
                val textInput = isTextInputTag(tag) || value != null
                val selected = if (textInput) !value.isNullOrBlank() else tag in group.selected
                TvDropdownMenuItem(
                    text = {
                        Text(
                            text = when {
                                textInput && !value.isNullOrBlank() -> "${textInputLabel(tag)}: $value"
                                textInput -> textInputLabel(tag)
                                else -> tag.title
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        if (textInput) {
                            expanded = false
                            onTextInputTagClick(tag)
                        } else {
                            onToggleTag(tag, !selected, excludeMode)
                        }
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                if (selected) R.drawable.ic_check else R.drawable.ic_tag,
                            ),
                            contentDescription = null,
                            tint = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                )
            }
        }
    }
}

internal fun ListMode.iconRes(): Int = when (this) {
    ListMode.LIST -> R.drawable.ic_list
    ListMode.DETAILED_LIST -> R.drawable.ic_list_detailed
    ListMode.GRID,
    ListMode.COMPACT_GRID -> R.drawable.ic_grid
    ListMode.MOVIE_GRID,
    ListMode.COMPACT_MOVIE_GRID -> R.drawable.ic_content_video
}
