package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.CompactFilterChip
import org.skepsun.kototoro.core.ui.compose.CompactFilterChipFlow
import org.skepsun.kototoro.core.ui.compose.FilterPanelGroup
import org.skepsun.kototoro.core.ui.compose.FilterPresetChip
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
import org.skepsun.kototoro.core.ui.theme.popupMenuContainerColor
import org.skepsun.kototoro.core.util.AlphanumComparator
import org.skepsun.kototoro.filter.data.PersistableFilter
import org.skepsun.kototoro.filter.ui.model.FilterProperty
import org.skepsun.kototoro.filter.ui.model.UiTagGroup
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.settings.sources.blacklist.GlobalTagBlacklistStatus
import java.util.Locale
import java.util.TreeSet

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchFilterPanel(
    sourceName: String,
    sortOrders: List<SortOrder>,
    selectedSortOrder: SortOrder?,
    tagGroups: List<UiTagGroup>,
    excludedTagGroups: List<UiTagGroup>,
    contentTypes: List<ContentType>,
    selectedContentTypes: Set<ContentType>,
    states: List<ContentState>,
    selectedStates: Set<ContentState>,
    locales: List<Locale?>,
    selectedLocale: Locale?,
    authors: List<String>,
    selectedAuthor: String?,
    blacklistedTagCount: Int,
    onOpenGlobalTagBlacklist: () -> Unit,
    onRefreshFilters: () -> Unit,
    onSortOrderChange: (SortOrder) -> Unit,
    onToggleTag: (ContentTag, Boolean, Boolean) -> Unit,
    onToggleContentType: (ContentType, Boolean) -> Unit,
    onToggleState: (ContentState, Boolean) -> Unit,
    onLocaleChange: (Locale?) -> Unit,
    onAuthorChange: (String?) -> Unit,
    onReset: () -> Unit,
    isTextInputTag: (ContentTag) -> Boolean,
    textInputValue: (ContentTag) -> String?,
    textInputLabel: (ContentTag) -> String,
    onSetTextInputValue: (ContentTag, String) -> Unit,
    modifier: Modifier = Modifier,
    fillAvailableHeight: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
    savedFilters: FilterProperty<PersistableFilter> = FilterProperty.EMPTY,
    isSaveEnabled: Boolean = false,
    onToggleSavedFilter: (PersistableFilter) -> Unit = {},
    onSaveFilter: (String) -> Unit = {},
    onRenameSavedFilter: (Int, String) -> Unit = { _, _ -> },
    onDeleteSavedFilter: (Int) -> Unit = {},
    onSetSavedFilterAutoEnabled: (Int, Boolean) -> Unit = { _, _ -> },
    /** Shows the "hide titles already in library" switch; off for local sources. */
    showHideInLibrary: Boolean = false,
    hideInLibrary: Boolean = false,
    onHideInLibraryChange: (Boolean) -> Unit = {},
    /** Shows a close button in the header (the tablet drawer). */
    onClose: (() -> Unit)? = null,
) {
    val scrollState = rememberScrollState()
    var sortExpanded by rememberSaveable { mutableStateOf(false) }
    var localeExpanded by rememberSaveable { mutableStateOf(false) }
    var textInputDialog by remember { mutableStateOf<ContentTag?>(null) }
    var pendingSaveName by remember { mutableStateOf<String?>(null) }
    var pendingOverwriteName by remember { mutableStateOf<String?>(null) }
    var pendingRenameFilter by remember { mutableStateOf<PersistableFilter?>(null) }
    var savedFilterMenuPreset by remember { mutableStateOf<PersistableFilter?>(null) }
    var headerMenuExpanded by remember { mutableStateOf(false) }
    val selectedFilterCount = remember(
        tagGroups,
        excludedTagGroups,
        selectedContentTypes,
        selectedStates,
        selectedLocale,
        selectedAuthor,
    ) {
        tagGroups.flatMapTo(mutableSetOf()) { it.selected }.size +
            excludedTagGroups.flatMapTo(mutableSetOf()) { it.selected }.size +
            selectedContentTypes.size +
            selectedStates.size +
            (if (selectedLocale != null) 1 else 0) +
            (if (!selectedAuthor.isNullOrBlank()) 1 else 0)
    }

    val hasLeadingSections = sortOrders.isNotEmpty() ||
        locales.isNotEmpty() ||
        contentTypes.isNotEmpty() ||
        states.isNotEmpty() ||
        authors.isNotEmpty()
    val hasTagSections = tagGroups.any { it.tags.isNotEmpty() } ||
        excludedTagGroups.any { it.tags.isNotEmpty() }

    Column(
        modifier = modifier
            .then(if (fillAvailableHeight) Modifier.fillMaxHeight() else Modifier)
            .verticalScroll(scrollState)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.filter),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selectedFilterCount > 0) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    ) {
                        Text(
                            text = stringResource(R.string.selected_count, selectedFilterCount),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                        )
                    }
                }
            }
            // Clear stays one tap away; the rarer actions share one menu so the header reads plainly.
            TvTextButton(
                onClick = onReset,
                enabled = selectedFilterCount > 0,
            ) {
                Text(stringResource(R.string.clear), maxLines = 1)
            }
            Box {
                IconButton(
                    onClick = { headerMenuExpanded = true },
                    modifier = Modifier.size(32.dp).tvIconButtonRing(),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.more),
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(
                    expanded = headerMenuExpanded,
                    onDismissRequest = { headerMenuExpanded = false },
                    containerColor = MaterialTheme.colorScheme.popupMenuContainerColor(),
                ) {
                    TvDropdownMenuItem(
                        text = { Text(stringResource(R.string.refresh_filters)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sync), contentDescription = null) },
                        onClick = {
                            headerMenuExpanded = false
                            onRefreshFilters()
                        },
                    )
                    TvDropdownMenuItem(
                        text = { Text(stringResource(R.string.save_filter)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_save), contentDescription = null) },
                        enabled = isSaveEnabled,
                        onClick = {
                            headerMenuExpanded = false
                            pendingSaveName = ""
                        },
                    )
                    TvDropdownMenuItem(
                        text = { Text(stringResource(R.string.blacklisted_tags)) },
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_cancel_multiple), contentDescription = null)
                        },
                        onClick = {
                            headerMenuExpanded = false
                            onOpenGlobalTagBlacklist()
                        },
                    )
                }
            }
            if (onClose != null) {
                TvTextButton(onClick = onClose) {
                    Text(stringResource(R.string.done), maxLines = 1)
                }
            }
        }

        if (blacklistedTagCount > 0) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                GlobalTagBlacklistStatus(
                    blacklistedTagCount = blacklistedTagCount,
                    onClick = onOpenGlobalTagBlacklist,
                    compact = true,
                )
            }
        }

        if (showHideInLibrary) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.hide_titles_in_library),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = hideInLibrary, onCheckedChange = onHideInLibraryChange)
            }
        }

        if (sortOrders.isNotEmpty() || locales.isNotEmpty()) {
            FilterPanelGroup(
                title = stringResource(R.string.sort_and_language),
                card = false,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (sortOrders.isNotEmpty()) {
                        Box(modifier = Modifier.weight(1f)) {
                            SortOrderFilterSection(
                                sourceName = sourceName,
                                sortOrders = sortOrders,
                                selectedSortOrder = selectedSortOrder,
                                expanded = sortExpanded,
                                onExpandedChange = { sortExpanded = it },
                                onSortOrderChange = onSortOrderChange,
                            )
                        }
                    }
                    if (locales.isNotEmpty()) {
                        Box(modifier = Modifier.weight(1f)) {
                            LocaleFilterSection(
                                locales = locales,
                                selectedLocale = selectedLocale,
                                expanded = localeExpanded,
                                onExpandedChange = { localeExpanded = it },
                                onLocaleChange = onLocaleChange,
                            )
                        }
                    }
                }
            }
        }

        if (contentTypes.isNotEmpty()) {
            FilterPanelGroup(
                title = stringResource(R.string.type),
                card = false,
            ) {
                CompactFilterChipFlow {
                    contentTypes.forEach { type ->
                        val isSelected = type in selectedContentTypes
                        CompactFilterChip(
                            selected = isSelected,
                            onClick = { onToggleContentType(type, !isSelected) },
                            label = stringResource(type.titleResId),
                            icon = searchPanelSelectionIcon(selected = isSelected),
                        )
                    }
                }
            }
        }

        if (states.isNotEmpty()) {
            FilterPanelGroup(
                title = stringResource(R.string.state),
                card = false,
            ) {
                CompactFilterChipFlow {
                    states.forEach { state ->
                        val isSelected = state in selectedStates
                        CompactFilterChip(
                            selected = isSelected,
                            onClick = { onToggleState(state, !isSelected) },
                            label = stringResource(state.titleResId),
                            icon = searchPanelSelectionIcon(selected = isSelected),
                        )
                    }
                }
            }
        }

        if (authors.isNotEmpty()) {
            FilterPanelGroup(
                title = stringResource(R.string.author),
                card = false,
            ) {
                FilterPanelSearchField(
                    value = selectedAuthor.orEmpty(),
                    onValueChange = { onAuthorChange(it.ifBlank { null }) },
                    placeholder = stringResource(R.string.author),
                    leadingIconRes = R.drawable.ic_user,
                    modifier = Modifier.fillMaxWidth(),
                )
                CompactFilterChipFlow {
                    authors.take(12).forEach { author ->
                        val isSelected = author == selectedAuthor
                        CompactFilterChip(
                            selected = isSelected,
                            onClick = { onAuthorChange(if (isSelected) null else author) },
                            label = author,
                            icon = searchPanelSelectionIcon(selected = isSelected),
                        )
                    }
                }
            }
        }

        if (hasLeadingSections && hasTagSections) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )
        }

        TagGroupsSection(
            title = stringResource(R.string.genres),
            tagGroups = tagGroups,
            excludeMode = false,
            isTextInputTag = isTextInputTag,
            textInputValue = textInputValue,
            textInputLabel = textInputLabel,
            onToggleTag = onToggleTag,
            onTextInputTagClick = { tag -> textInputDialog = tag },
        )

        if (excludedTagGroups.any { it.tags.isNotEmpty() }) {
            TagGroupsSection(
                title = stringResource(R.string.genres_exclude),
                tagGroups = excludedTagGroups,
                excludeMode = true,
                isTextInputTag = isTextInputTag,
                textInputValue = textInputValue,
                textInputLabel = textInputLabel,
                onToggleTag = onToggleTag,
                onTextInputTagClick = { tag -> textInputDialog = tag },
            )
        }

        if (!savedFilters.isEmpty() || savedFilters.isLoading) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )
            FilterPanelGroup(
                title = stringResource(R.string.saved_filters),
                card = false,
            ) {
                CompactFilterChipFlow {
                    savedFilters.availableItems.forEach { preset ->
                        val selected = preset in savedFilters.selectedItems
                        val moreDescription = "${preset.name}, ${stringResource(R.string.more)}"
                        FilterPresetChip(
                            name = preset.name,
                            selected = selected,
                            autoEnabled = preset.autoEnabled,
                            moreContentDescription = moreDescription,
                            onToggle = { onToggleSavedFilter(preset) },
                            onOpenMenu = { savedFilterMenuPreset = preset },
                            checkIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                            moreIcon = {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = moreDescription,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                            toggleModifier = Modifier.testTag("saved-filter-toggle:${preset.id}"),
                            moreModifier = Modifier.testTag("saved-filter-more:${preset.id}"),
                            menuExpanded = savedFilterMenuPreset == preset,
                            onDismissMenu = { savedFilterMenuPreset = null },
                            menuContainerColor = MaterialTheme.colorScheme.popupMenuContainerColor(),
                        ) {
                            TvDropdownMenuItem(
                                text = {
                                    Text(
                                        if (preset.autoEnabled) {
                                            stringResource(R.string.disable_auto_apply)
                                        } else {
                                            stringResource(R.string.enable_auto_apply)
                                        },
                                    )
                                },
                                onClick = {
                                    savedFilterMenuPreset = null
                                    onSetSavedFilterAutoEnabled(preset.id, !preset.autoEnabled)
                                },
                            )
                            TvDropdownMenuItem(
                                text = { Text(stringResource(R.string.rename)) },
                                onClick = {
                                    savedFilterMenuPreset = null
                                    pendingRenameFilter = preset
                                },
                            )
                            TvDropdownMenuItem(
                                text = { Text(stringResource(R.string.delete)) },
                                onClick = {
                                    savedFilterMenuPreset = null
                                    onDeleteSavedFilter(preset.id)
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
    }

    textInputDialog?.let { tag ->
        TextInputTagDialog(
            title = textInputLabel(tag),
            initialValue = textInputValue(tag).orEmpty(),
            onConfirm = { value ->
                onSetTextInputValue(tag, value.trim())
                textInputDialog = null
            },
            onClear = {
                onSetTextInputValue(tag, "")
                textInputDialog = null
            },
            onDismissRequest = { textInputDialog = null },
        )
    }

    pendingSaveName?.let { initialName ->
        val existingNames = remember(savedFilters.availableItems) {
            savedFilters.availableItems.mapTo(TreeSet(AlphanumComparator()), PersistableFilter::name)
        }
        SaveFilterNameDialog(
            initialValue = initialName,
            existingNames = existingNames,
            onDismiss = { pendingSaveName = null },
            onConfirm = { name ->
                pendingSaveName = null
                if (name in existingNames) {
                    pendingOverwriteName = name
                } else {
                    onSaveFilter(name)
                }
            },
        )
    }

    pendingOverwriteName?.let { name ->
        AlertDialog(
            onDismissRequest = { pendingOverwriteName = null },
            title = { Text(stringResource(R.string.save_filter)) },
            text = { Text(stringResource(R.string.filter_overwrite_confirm, name)) },
            confirmButton = {
                TvTextButton(
                    onClick = {
                        pendingOverwriteName = null
                        onSaveFilter(name)
                    },
                ) {
                    Text(stringResource(R.string.overwrite))
                }
            },
            dismissButton = {
                TvTextButton(
                    onClick = {
                        pendingOverwriteName = null
                        pendingSaveName = name
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    pendingRenameFilter?.let { preset ->
        val existingNames = remember(savedFilters.availableItems, preset.name) {
            savedFilters.availableItems
                .mapTo(TreeSet(AlphanumComparator()), PersistableFilter::name)
                .apply { remove(preset.name) }
        }
        SaveFilterNameDialog(
            initialValue = preset.name,
            existingNames = existingNames,
            rejectExistingName = true,
            onDismiss = { pendingRenameFilter = null },
            onConfirm = { name ->
                pendingRenameFilter = null
                onRenameSavedFilter(preset.id, name)
            },
        )
    }
}
