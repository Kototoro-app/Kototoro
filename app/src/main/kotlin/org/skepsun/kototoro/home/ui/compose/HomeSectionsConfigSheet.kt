package org.skepsun.kototoro.home.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.compose.KototoroSheetSurface
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.SheetDragHandle
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.list.ui.compose.DisplayModeSelector
import org.skepsun.kototoro.list.ui.compose.DisplayOptionsScrimColor
import org.skepsun.kototoro.list.ui.compose.GridSizeSlider
import org.skepsun.kototoro.list.ui.compose.RailRowsSelector

/** Stable indices for opening [HomeSectionsConfigRoute] at a specific section. */
const val HOME_SECTIONS_TAB_QUICK_ACTIONS = 3
const val HOME_SECTIONS_TAB_RECENT_SEARCHES = 4

/**
 * Display options for Home rails, quick access and recent searches.
 * Each poster rail has independent list mode, grid size and rows per rail page.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HomeSectionsConfigRoute(
    onDismissRequest: () -> Unit,
    initialTab: Int = 0,
) {
    val context = LocalContext.current
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val prefs by settings.observeAsState(
        AppSettings.KEY_HOME_SECTION_LIST_MODE_HISTORY,
        AppSettings.KEY_HOME_SECTION_LIST_MODE_UPDATES,
        AppSettings.KEY_HOME_SECTION_LIST_MODE_RECOMMENDATIONS,
        AppSettings.KEY_HOME_SECTION_GRID_SIZE_HISTORY,
        AppSettings.KEY_HOME_SECTION_GRID_SIZE_UPDATES,
        AppSettings.KEY_HOME_SECTION_GRID_SIZE_RECOMMENDATIONS,
        AppSettings.KEY_HOME_SECTION_RAIL_ROWS_HISTORY,
        AppSettings.KEY_HOME_SECTION_RAIL_ROWS_UPDATES,
        AppSettings.KEY_HOME_SECTION_RAIL_ROWS_RECOMMENDATIONS,
        AppSettings.KEY_HOME_HIDDEN_QUICK_ACTIONS,
        AppSettings.KEY_HOME_SHOW_RECENT_SEARCHES,
    ) {
        HomeSectionsConfigPrefs(
            historyListMode = homeSectionListModeHistory,
            updatesListMode = homeSectionListModeUpdates,
            recommendationsListMode = homeSectionListModeRecommendations,
            historyGridSize = homeSectionGridSizeHistory,
            updatesGridSize = homeSectionGridSizeUpdates,
            recommendationsGridSize = homeSectionGridSizeRecommendations,
            historyRailRows = homeSectionRailRowsHistory,
            updatesRailRows = homeSectionRailRowsUpdates,
            recommendationsRailRows = homeSectionRailRowsRecommendations,
            hiddenQuickActions = homeHiddenQuickActions,
            showRecentSearches = homeShowRecentSearches,
        )
    }
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, HOME_SECTIONS_TAB_RECENT_SEARCHES)) }
    val tabTitles = listOf(
        stringResource(R.string.recent_history),
        stringResource(R.string.home_recent_updates),
        stringResource(R.string.suggestions),
        stringResource(R.string.quick_access),
        stringResource(R.string.home_recent_searches),
    )
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        dragHandle = null,
        shape = MaterialTheme.shapes.extraLarge,
        scrimColor = DisplayOptionsScrimColor,
    ) {
        KototoroSheetSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            style = GlassDefaults.prominentStyle().copy(
                containerAlpha = 0.8f,
                minimumContainerAlpha = 0.6f,
            ),
        ) {
            // The sheet covers the page the shell backdrop samples, so a glass slider thumb here would show
            // that page through the sheet; draw the solid thumb instead.
            CompositionLocalProvider(LocalLiquidGlassBackdrop provides null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 16.dp, top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SheetDragHandle(
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Text(
                        text = stringResource(R.string.display_options),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    HomeDisplayOptionsTabs(
                        titles = tabTitles,
                        selectedIndex = selectedTabIndex,
                        onSelect = { selectedTabIndex = it },
                    )
                    when (selectedTabIndex) {
                        0 -> HomeSectionConfigContent(
                            listMode = prefs.historyListMode,
                            gridSize = prefs.historyGridSize,
                            railRows = prefs.historyRailRows,
                            onListModeSelected = { settings.homeSectionListModeHistory = it },
                            onGridSizeChange = { settings.homeSectionGridSizeHistory = it },
                            onRailRowsChange = { settings.homeSectionRailRowsHistory = it },
                        )

                        1 -> HomeSectionConfigContent(
                            listMode = prefs.updatesListMode,
                            gridSize = prefs.updatesGridSize,
                            railRows = prefs.updatesRailRows,
                            onListModeSelected = { settings.homeSectionListModeUpdates = it },
                            onGridSizeChange = { settings.homeSectionGridSizeUpdates = it },
                            onRailRowsChange = { settings.homeSectionRailRowsUpdates = it },
                        )

                        2 -> HomeSectionConfigContent(
                            listMode = prefs.recommendationsListMode,
                            gridSize = prefs.recommendationsGridSize,
                            railRows = prefs.recommendationsRailRows,
                            onListModeSelected = { settings.homeSectionListModeRecommendations = it },
                            onGridSizeChange = { settings.homeSectionGridSizeRecommendations = it },
                            onRailRowsChange = { settings.homeSectionRailRowsRecommendations = it },
                        )

                        HOME_SECTIONS_TAB_QUICK_ACTIONS -> HomeQuickActionsConfigContent(
                            hidden = prefs.hiddenQuickActions,
                            onToggle = { action, visible ->
                                settings.homeHiddenQuickActions =
                                    toggleHomeQuickAction(settings.homeHiddenQuickActions, action, visible)
                            },
                        )

                        HOME_SECTIONS_TAB_RECENT_SEARCHES -> HomeRecentSearchesConfigContent(
                            visible = prefs.showRecentSearches,
                            onToggle = { settings.homeShowRecentSearches = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeDisplayOptionsTabs(
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val scrollState = rememberScrollState()
    val requesters = remember(titles.size) { List(titles.size) { BringIntoViewRequester() } }

    // The section gear can open directly on the trailing tab. Wait for the strip's first measure,
    // so the request has real bounds even when the bottom sheet is still opening.
    LaunchedEffect(selectedIndex, requesters) {
        snapshotFlow { scrollState.viewportSize }.first { it > 0 }
        requesters.getOrNull(selectedIndex)?.bringIntoView()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .horizontalScroll(scrollState)
            .padding(horizontal = 4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        titles.forEachIndexed { index, title ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .bringIntoViewRequester(requesters[index])
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(CircleShape)
                    .tvFocusable(shape = CircleShape, addFocusTarget = false)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                val labelModifier = if (selected) {
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
                } else {
                    Modifier
                }
                Text(
                    text = title,
                    modifier = labelModifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun HomeRecentSearchesConfigContent(
    visible: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = visible, role = Role.Switch, onValueChange = onToggle)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.home_show_recent_searches), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.home_show_recent_searches_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = visible, onCheckedChange = null)
    }
}

@Immutable
private data class HomeSectionsConfigPrefs(
    val historyListMode: ListMode,
    val updatesListMode: ListMode,
    val recommendationsListMode: ListMode,
    val historyGridSize: Int,
    val updatesGridSize: Int,
    val recommendationsGridSize: Int,
    val historyRailRows: Int,
    val updatesRailRows: Int,
    val recommendationsRailRows: Int,
    val hiddenQuickActions: Set<String>,
    val showRecentSearches: Boolean,
)

@Composable
private fun HomeSectionConfigContent(
    listMode: ListMode,
    gridSize: Int,
    railRows: Int,
    onListModeSelected: (ListMode) -> Unit,
    onGridSizeChange: (Int) -> Unit,
    onRailRowsChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DisplayModeSelector(
            currentListMode = listMode,
            onListModeSelected = onListModeSelected,
        )

        GridSizeSlider(
            title = stringResource(R.string.grid_size),
            value = gridSize,
            onValueChange = onGridSizeChange,
        )

        if (listMode == ListMode.LIST || listMode == ListMode.DETAILED_LIST) {
            RailRowsSelector(
                railRows = railRows,
                onRailRowsChange = onRailRowsChange,
            )
        }
    }
}

/** One switch per Home quick access shortcut; an off switch hides that shortcut from the Home grid. */
@Composable
private fun HomeQuickActionsConfigContent(
    hidden: Set<String>,
    onToggle: (HomeQuickActionId, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        HomeQuickActionId.entries.forEach { action ->
            val visible = action.key !in hidden
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = visible,
                        role = Role.Switch,
                        onValueChange = { onToggle(action, it) },
                    )
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(
                    painter = painterResource(action.iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(action.labelRes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = visible, onCheckedChange = null)
            }
        }
    }
}
