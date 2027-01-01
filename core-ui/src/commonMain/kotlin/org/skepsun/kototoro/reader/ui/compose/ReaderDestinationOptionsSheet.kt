package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvHorizontalEdgeGuard
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.StableSheetAnchor
import org.skepsun.kototoro.reader.ui.compose.design.ReaderIconChoiceBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSwitchRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelTabBar
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.panel.LocalReaderSheetActions
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelHost
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelSurfaceMode

/** Plain model for one action card or tile inside [ReaderDestinationOptionsSheet]. */
@Immutable
data class ReaderDestinationActionItem(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val testTag: String? = null,
    val onClick: () -> Unit,
)

/** Host-supplied labels for the shared [ReaderDestinationOptionsSheet]. */
@Immutable
data class ReaderDestinationSheetStrings(
    val tabPage: String,
    val tabNavigate: String,
    val tabNavigateA11y: String,
    val tabOptions: String,
    val moreSettingsDescription: String,
    val sectionPageActions: String,
    val sectionReading: String,
    val sectionChapterActions: String,
    val scopeNote: String = "",
)

/** Navigation actions exposed by [ReaderDestinationOptionsSheet] to host action tiles. */
interface ReaderDestinationNavigator {
    fun openNavigate()
    fun openDisplay()
}

/**
 * Shared manga reader destination sheet used by both Android and Desktop.
 *
 * Hosts supply platform-specific actions, optional [navigateContent] (chapters / pages / bookmarks),
 * optional [displayPreview], and optional [extraSettingsTabs] (such as Translation).
 */
@Composable
fun ReaderDestinationOptionsSheet(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    destinationStrings: ReaderDestinationSheetStrings,
    features: ReaderOptionsFeatures,
    colors: ReaderPanelColors,
    surfaceMode: ReaderPanelSurfaceMode,
    title: String = "",
    subtitle: String = "",
    primaryPageActions: (ReaderDestinationNavigator) -> List<ReaderDestinationActionItem> = { emptyList() },
    secondaryActions: (ReaderDestinationNavigator) -> List<ReaderDestinationActionItem> = { emptyList() },
    pageInfoContent: (@Composable () -> Unit)? = null,
    navigateContent: (@Composable (dragModifier: Modifier) -> Unit)? = null,
    displayPreview: (@Composable () -> Unit)? = null,
    extraSettingsTabs: List<ReaderOptionsTab> = emptyList(),
    openExpanded: Boolean = false,
    onBackOverride: ((ReaderMenuDestination) -> Boolean)? = null,
    onDestinationChanged: (ReaderMenuDestination) -> Unit = {},
    onSettingsTabChanged: (ReaderSettingsTab) -> Unit = {},
) {
    val destinations = remember(navigateContent != null) {
        resolveReaderMenuDestinations(hasNavigate = navigateContent != null)
    }
    val resolvedInitialDestination = remember(state.initialDestination, destinations) {
        resolveInitialReaderMenuDestination(state.initialDestination, destinations)
    }
    var selectedDestinationOrdinal by rememberSaveable(resolvedInitialDestination) {
        mutableIntStateOf(resolvedInitialDestination.ordinal)
    }
    val selectedDestination = remember(selectedDestinationOrdinal, destinations) {
        ReaderMenuDestination.entries.getOrNull(selectedDestinationOrdinal)
            ?.takeIf { it in destinations }
            ?: ReaderMenuDestination.PAGE
    }
    var selectedSettingsTabOrdinal by rememberSaveable(state.initialSettingsTab) {
        mutableIntStateOf(state.initialSettingsTab.ordinal)
    }
    val selectedSettingsTab = remember(selectedSettingsTabOrdinal) {
        ReaderSettingsTab.entries.getOrNull(selectedSettingsTabOrdinal) ?: ReaderSettingsTab.LAYOUT
    }
    LaunchedEffect(selectedDestination) {
        onDestinationChanged(selectedDestination)
    }
    LaunchedEffect(selectedSettingsTab) {
        onSettingsTabChanged(selectedSettingsTab)
    }

    val destinationFocusRequester = remember { FocusRequester() }
    val initialAnchor = if (openExpanded) {
        null
    } else if (shouldAutoExpandForDestination(resolvedInitialDestination)) {
        StableSheetAnchor.ThreeQuarter
    } else {
        StableSheetAnchor.Middle
    }

    ReaderPanelHost(
        colors = colors,
        surfaceMode = surfaceMode,
        onDismissRequest = callbacks.onDismiss,
        usePeekAnchor = false,
        collapseHeaderWhenExpanded = false,
        openExpanded = openExpanded,
        initialAnchor = initialAnchor,
        initialFocusRequester = destinationFocusRequester,
        onBackOverride = onBackOverride?.let { override ->
            { override(selectedDestination) }
        },
        header = {
            val sheetActions = LocalReaderSheetActions.current
            val labels = destinations.map { destination ->
                when (destination) {
                    ReaderMenuDestination.PAGE -> destinationStrings.tabPage
                    ReaderMenuDestination.NAVIGATE -> destinationStrings.tabNavigate
                    ReaderMenuDestination.SETTINGS -> destinationStrings.tabOptions
                }
            }
            val contentDescriptions = destinations.map { destination ->
                if (destination == ReaderMenuDestination.NAVIGATE) {
                    destinationStrings.tabNavigateA11y
                } else {
                    null
                }
            }
            val tabTags = destinations.map { destination ->
                "reader-menu-destination:${destination.name}"
            }
            ReaderPanelTabBar(
                labels = labels,
                selectedIndex = destinations.indexOf(selectedDestination).coerceAtLeast(0),
                onSelected = { index ->
                    val next = destinations[index]
                    selectedDestinationOrdinal = next.ordinal
                    if (!openExpanded && shouldAutoExpandForDestination(next)) {
                        sheetActions.expandToThreeQuarter()
                    }
                },
                selectedFocusRequester = destinationFocusRequester,
                contentDescriptions = contentDescriptions,
                tabTestTags = tabTags,
                modifier = Modifier.testTag("reader-menu-destination-bar"),
                trailing = {
                    IconButton(
                        onClick = {
                            callbacks.onDismiss()
                            callbacks.onOpenSettings()
                        },
                        modifier = Modifier
                            .testTag("reader-options-settings")
                            .tvFocusable(shape = CircleShape, addFocusTarget = false)
                            .tvHorizontalEdgeGuard(blockRight = true),
                    ) {
                        Icon(
                            imageVector = ReaderPanelIcons.Settings,
                            contentDescription = destinationStrings.moreSettingsDescription,
                        )
                    }
                },
            )
        },
    ) { dragModifier ->
        val sheetActions = LocalReaderSheetActions.current
        val navigator = remember(destinations, openExpanded, sheetActions) {
            object : ReaderDestinationNavigator {
                override fun openNavigate() {
                    if (ReaderMenuDestination.NAVIGATE in destinations) {
                        selectedDestinationOrdinal = ReaderMenuDestination.NAVIGATE.ordinal
                        if (!openExpanded) {
                            sheetActions.expandToThreeQuarter()
                        }
                    }
                }

                override fun openDisplay() {
                    selectedSettingsTabOrdinal = ReaderSettingsTab.DISPLAY.ordinal
                    selectedDestinationOrdinal = ReaderMenuDestination.SETTINGS.ordinal
                    if (!openExpanded) {
                        sheetActions.expandToThreeQuarter()
                    }
                }
            }
        }
        when (selectedDestination) {
            ReaderMenuDestination.PAGE -> {
                ReaderPageDestinationContent(
                    state = state,
                    callbacks = callbacks,
                    strings = strings,
                    destinationStrings = destinationStrings,
                    features = features,
                    title = title,
                    subtitle = subtitle,
                    primaryPageActions = primaryPageActions(navigator),
                    secondaryActions = secondaryActions(navigator),
                    pageInfoContent = pageInfoContent,
                )
            }
            ReaderMenuDestination.NAVIGATE -> {
                LaunchedEffect(openExpanded) {
                    if (!openExpanded) {
                        sheetActions.expandToThreeQuarter()
                    }
                }
                navigateContent?.invoke(dragModifier)
            }
            ReaderMenuDestination.SETTINGS -> {
                ReaderSettingsDestinationContent(
                    state = state,
                    callbacks = callbacks,
                    strings = strings,
                    features = features,
                    selectedTab = selectedSettingsTab,
                    onSelectedTabChange = { selectedSettingsTabOrdinal = it.ordinal },
                    dragModifier = dragModifier,
                    openExpanded = openExpanded,
                    displayPreview = displayPreview,
                    extraTabs = extraSettingsTabs,
                    scopeNote = destinationStrings.scopeNote,
                )
            }
        }
    }
}

@Composable
private fun ReaderPageDestinationContent(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    destinationStrings: ReaderDestinationSheetStrings,
    features: ReaderOptionsFeatures,
    title: String,
    subtitle: String,
    primaryPageActions: List<ReaderDestinationActionItem>,
    secondaryActions: List<ReaderDestinationActionItem>,
    pageInfoContent: (@Composable () -> Unit)?,
) {
    val colors = currentReaderPanelColors()

    ReaderOptionsPageList {
        if (title.isNotBlank() || subtitle.isNotBlank()) {
            item {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .testTag("reader-page-destination-header"),
                ) {
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.content,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.contentSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (primaryPageActions.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = destinationStrings.sectionPageActions,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.contentSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        primaryPageActions.forEach { action ->
                            ReaderPageActionCard(
                                icon = action.icon,
                                label = action.label,
                                active = action.active,
                                onClick = action.onClick,
                                modifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (action.testTag != null) {
                                            Modifier.testTag(action.testTag)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = destinationStrings.sectionReading,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.contentSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderScopeBadge(
                        label = strings.scopeThisTitle,
                        accent = true,
                    )
                }
                val modes = features.modes
                ReaderIconChoiceBar(
                    options = modes.map(strings::mode),
                    selectedIndex = modes.indexOf(state.mode),
                    onSelected = { callbacks.onModeChanged(modes[it]) },
                    icon = { index ->
                        Icon(
                            imageVector = modes[index].icon(),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    modifier = Modifier.testTag("reader-options-modes"),
                )
            }
        }

        item {
            ReaderOptionSwitchRow(
                label = strings.smartZoom,
                subtitle = strings.smartZoomHint,
                checked = state.smartZoom,
                onCheckedChange = callbacks.onSmartZoomChanged,
                modifier = Modifier.testTag("reader-smart-zoom"),
            )
        }

        if (state.smartZoom && state.bubbleDictionary != null) {
            item {
                ReaderOptionSwitchRow(
                    label = org.skepsun.kototoro.core.ui.text.uiString("reader_bubble_dictionary"),
                    subtitle = org.skepsun.kototoro.core.ui.text.uiString("reader_bubble_dictionary_hint"),
                    checked = state.bubbleDictionary,
                    onCheckedChange = callbacks.onBubbleDictionaryChanged,
                    modifier = Modifier.testTag("reader-bubble-dictionary"),
                )
            }
        }

        if (pageInfoContent != null) {
            item {
                pageInfoContent()
            }
        }

        if (secondaryActions.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = destinationStrings.sectionChapterActions,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.contentSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    ReaderOptionsActionGrid {
                        secondaryActions.forEach { action ->
                            ReaderOptionActionTile(
                                icon = action.icon,
                                label = action.label,
                                active = action.active,
                                onClick = action.onClick,
                                modifier = if (action.testTag != null) {
                                    Modifier.testTag(action.testTag)
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderSettingsDestinationContent(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    features: ReaderOptionsFeatures,
    selectedTab: ReaderSettingsTab,
    onSelectedTabChange: (ReaderSettingsTab) -> Unit,
    dragModifier: Modifier,
    openExpanded: Boolean,
    displayPreview: (@Composable () -> Unit)?,
    extraTabs: List<ReaderOptionsTab>,
    scopeNote: String,
) {
    val sheetActions = LocalReaderSheetActions.current
    LaunchedEffect(openExpanded) {
        if (!openExpanded) {
            sheetActions.expandToThreeQuarter()
        }
    }
    val tabs = buildList {
        add(
            ReaderOptionsTab(strings.tabLayout) {
                ReaderLayoutOptionsPage(state, callbacks, strings, features)
            },
        )
        add(
            ReaderOptionsTab(strings.tabDisplay) {
                ReaderDisplayOptionsPage(state, callbacks, strings, features, appearancePreview = displayPreview)
            },
        )
        addAll(extraTabs)
    }
    val pagerState = rememberPagerState(
        initialPage = selectedTab.ordinal.coerceIn(0, tabs.lastIndex),
        pageCount = { tabs.size },
    )
    val scope = rememberCoroutineScope()
    LaunchedEffect(selectedTab, tabs.size) {
        val target = selectedTab.ordinal.coerceIn(0, tabs.lastIndex)
        if (pagerState.currentPage != target && pagerState.targetPage != target) {
            pagerState.scrollToPage(target)
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        val pageTab = ReaderSettingsTab.entries.getOrNull(pagerState.currentPage)
        if (pageTab != null && pageTab != selectedTab) {
            onSelectedTabChange(pageTab)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("reader-settings-destination"),
    ) {
        ReaderPanelTabBar(
            labels = tabs.map { it.label },
            selectedIndex = pagerState.currentPage,
            onSelected = { index ->
                ReaderSettingsTab.entries.getOrNull(index)?.let(onSelectedTabChange)
                scope.launch { pagerState.animateScrollToPage(index) }
            },
            modifier = dragModifier.testTag("reader-settings-subtabs"),
        )
        HorizontalPager(
            state = pagerState,
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { page ->
            tabs[page].content()
        }
        if (scopeNote.isNotBlank()) {
            Text(
                text = scopeNote,
                style = MaterialTheme.typography.labelSmall,
                color = currentReaderPanelColors().contentSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reader-options-scope-note")
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
fun ReaderPageActionCard(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = currentReaderPanelColors()
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (active) colors.selectedContainer else colors.card,
        contentColor = colors.content,
        border = if (active) BorderStroke(1.dp, colors.accent) else null,
        modifier = modifier
            .heightIn(min = 66.dp)
            .tvFocusable(shape = shape, addFocusTarget = false),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) colors.accent else colors.content,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = colors.content,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderOptionsActionGrid(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        maxItemsInEachRow = 2,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}

@Composable
fun FlowRowScope.ReaderOptionActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val colors = currentReaderPanelColors()
    val shape = MaterialTheme.shapes.medium
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (active) colors.selectedContainer else colors.card,
        border = if (active) BorderStroke(1.dp, colors.accent) else null,
        modifier = modifier
            .weight(1f)
            .heightIn(min = 52.dp)
            .tvFocusable(shape = shape, addFocusTarget = false),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = colors.content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}
