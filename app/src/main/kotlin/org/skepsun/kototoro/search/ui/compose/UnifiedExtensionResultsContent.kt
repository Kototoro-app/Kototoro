package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.ContentSourceIcon
import org.skepsun.kototoro.core.ui.compose.HorizontalRailAnimatedVisibility
import org.skepsun.kototoro.core.ui.compose.rememberHorizontalRailScrollIntensity
import org.skepsun.kototoro.core.ui.compose.rememberRailAnimationFactor
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.list.ui.compose.ContentCardUiPrefs
import org.skepsun.kototoro.list.ui.compose.KototoroContentCard
import org.skepsun.kototoro.list.ui.model.ButtonFooter
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingFooter
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.search.ui.multi.SearchResultsListModel
import org.skepsun.kototoro.search.ui.multi.SearchResultsState
import org.skepsun.kototoro.search.ui.multi.sectionKey

/**
 * Modernized Apple-style editorial Extension search results list shared by the unified search
 * overlay and standalone [SearchResultsRoute] / `SearchActivity`.
 */
@Composable
fun UnifiedExtensionResultsContent(
    listModels: List<ListModel>,
    searchState: SearchResultsState,
    posterStyle: CompactPosterCardStyle,
    cardUiPrefs: ContentCardUiPrefs,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    selectedItemsIds: Set<Long>,
    selectionEnabled: Boolean,
    topPadding: Dp,
    bottomPadding: Dp,
    horizontalPadding: Dp = 12.dp,
    listState: LazyListState = rememberLazyListState(),
    header: (@Composable () -> Unit)? = null,
    metadataServiceTitle: String? = null,
    onSwitchToMetadata: (() -> Unit)? = null,
    onRetryFailed: () -> Unit,
    onRetrySource: (SearchResultsListModel) -> Unit,
    onSectionClick: (SearchResultsListModel) -> Unit,
    onItemClick: (ContentListModel) -> Unit,
    onItemLongClick: (ContentListModel) -> Unit,
    onContinueSearch: () -> Unit,
    onAdjustFilters: () -> Unit,
    restoreFocusSectionKey: String? = null,
    restoreFocusContentId: Long? = null,
    onItemFocused: (SearchResultsListModel, ContentListModel) -> Unit = { _, _ -> },
    onMoveVerticalFocus: (SearchResultsListModel, Int) -> Boolean = { _, _ -> false },
    onScrollOverlapChanged: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    val density = LocalDensity.current
    LaunchedEffect(listState, density, onScrollOverlapChanged) {
        val rampPx = with(density) { 48.dp.toPx() }
        snapshotFlow {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                listState.firstVisibleItemScrollOffset <= 0 || rampPx <= 0f -> 0f
                else -> (listState.firstVisibleItemScrollOffset / rampPx).coerceIn(0f, 1f)
            }
        }
            .distinctUntilChanged()
            .collect(onScrollOverlapChanged)
    }
    val sections = remember(listModels) { listModels.filterIsInstance<SearchResultsListModel>() }
    val supplementaryItems = remember(listModels) { listModels.filter { it !is SearchResultsListModel } }
    val resultCount = remember(searchState.sections) {
        searchState.sections.sumOf { section -> section.list.distinctBy { it.id }.size }
    }
    val statusModel = searchStatusModel(searchState, resultCount)

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .then(if (isTv) Modifier.focusGroup() else Modifier),
        contentPadding = PaddingValues(
            start = horizontalPadding,
            top = topPadding + 8.dp,
            end = horizontalPadding,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (header != null) {
            item(key = "ext_header", contentType = "ext_header") {
                header()
            }
        }
        if (statusModel != null) {
            item(key = "ext_status", contentType = "ext_status") {
                SearchStatusCard(
                    model = statusModel,
                    onRetryFailed = onRetryFailed,
                    containerColor = surfaceStyle.trayColor,
                    border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
                )
            }
        }
        itemsIndexed(
            items = sections,
            key = { _, section -> section.sectionKey },
            contentType = { _, _ -> "ext_source_section" },
        ) { sectionIndex, section ->
            EditorialExtensionSourceSection(
                section = section,
                showTopDivider = sectionIndex > 0,
                posterStyle = posterStyle,
                cardUiPrefs = cardUiPrefs,
                surfaceStyle = surfaceStyle,
                selectedItemsIds = selectedItemsIds,
                selectionEnabled = selectionEnabled,
                isSearching = searchState.isSearching,
                isRetrying = section.sectionKey in searchState.retryingSectionKeys,
                onRetryClick = { onRetrySource(section) },
                onSectionClick = { onSectionClick(section) },
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                restoreFocusToId = restoreFocusContentId.takeIf {
                    isTv && restoreFocusSectionKey == section.sectionKey
                },
                onItemFocused = { item -> onItemFocused(section, item) },
                onMoveVerticalFocus = { delta -> onMoveVerticalFocus(section, delta) },
            )
        }
        items(
            items = supplementaryItems,
            key = { item -> "ext_extra_${item.javaClass.simpleName}_${item.hashCode()}" },
            contentType = { "ext_supplementary" },
        ) { item ->
            FrostedExtensionSupplementaryItem(
                item = item,
                surfaceStyle = surfaceStyle,
                metadataServiceTitle = metadataServiceTitle,
                onSwitchToMetadata = onSwitchToMetadata,
                onContinueSearch = onContinueSearch,
                onAdjustFilters = onAdjustFilters,
            )
        }
    }
}

@Composable
private fun EditorialExtensionSourceSection(
    section: SearchResultsListModel,
    showTopDivider: Boolean,
    posterStyle: CompactPosterCardStyle,
    cardUiPrefs: ContentCardUiPrefs,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    selectedItemsIds: Set<Long>,
    selectionEnabled: Boolean,
    isSearching: Boolean,
    isRetrying: Boolean,
    onRetryClick: () -> Unit,
    onSectionClick: () -> Unit,
    onItemClick: (ContentListModel) -> Unit,
    onItemLongClick: (ContentListModel) -> Unit,
    restoreFocusToId: Long?,
    onItemFocused: (ContentListModel) -> Unit,
    onMoveVerticalFocus: (Int) -> Boolean,
) {
    val context = LocalContext.current
    val isTv = LocalUiPresentationConfig.current.isTv
    val rowState = rememberLazyListState()
    val scrollIntensity = rememberHorizontalRailScrollIntensity(rowState)
    val uniqueItems = remember(section.list) { section.list.distinctBy { it.id } }
    val resultFocusRequester = remember { FocusRequester() }
    val isFavourites = section.titleResId == R.string.favourites
    val isHistory = section.titleResId == R.string.history
    val showSeeAll = (isFavourites || section.source !== UnknownContentSource) && uniqueItems.isNotEmpty()

    LaunchedEffect(restoreFocusToId, uniqueItems) {
        val targetId = restoreFocusToId ?: return@LaunchedEffect
        val targetIndex = uniqueItems.indexOfFirst { it.id == targetId }
        if (targetIndex < 0) return@LaunchedEffect
        val targetKey = "${section.sectionKey}_$targetId"
        if (rowState.layoutInfo.visibleItemsInfo.none { it.key == targetKey }) {
            rowState.scrollToItem(targetIndex)
        }
        snapshotFlow { rowState.layoutInfo.visibleItemsInfo.any { it.key == targetKey } }.first { it }
        withFrameNanos { }
        resultFocusRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isTv) Modifier.focusGroup() else Modifier),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showTopDivider) {
            HorizontalDivider(thickness = 0.5.dp, color = surfaceStyle.dividerColor)
        }
        EditorialSectionHeader(
            title = section.getTitle(context),
            count = uniqueItems.size.takeIf { it > 0 },
            showSeeAll = showSeeAll,
            onSeeAll = onSectionClick,
            surfaceStyle = surfaceStyle,
            leadingIcon = {
                val badgeShape = RoundedCornerShape(8.dp)
                when {
                    isFavourites || isHistory -> Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(badgeShape)
                            .background(surfaceStyle.trayColor)
                            .border(0.5.dp, surfaceStyle.trayBorderColor, badgeShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(if (isFavourites) R.drawable.ic_heart_outline else R.drawable.ic_history),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    section.source !== UnknownContentSource -> Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(badgeShape)
                            .background(surfaceStyle.trayColor)
                            .border(0.5.dp, surfaceStyle.trayBorderColor, badgeShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        ContentSourceIcon(
                            source = section.source,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp)),
                        )
                    }
                }
            },
        )

        if (uniqueItems.isNotEmpty()) {
            val railAnimationFactor = rememberRailAnimationFactor()
            LazyRow(
                state = rowState,
                horizontalArrangement = Arrangement.spacedBy(if (isTv) 16.dp else 10.dp),
                modifier = Modifier
                    .then(if (isTv) Modifier.focusGroup() else Modifier)
                    .onKeyEvent { event ->
                        val delta = when (event.key) {
                            Key.DirectionDown -> 1
                            Key.DirectionUp -> -1
                            else -> 0
                        }
                        isTv && delta != 0 &&
                            (event.type != KeyEventType.KeyDown || onMoveVerticalFocus(delta))
                    },
            ) {
                itemsIndexed(
                    items = uniqueItems,
                    key = { _, item -> "${section.sectionKey}_${item.id}" },
                    contentType = { _, _ -> "search_result_card" },
                ) { index, item ->
                    HorizontalRailAnimatedVisibility(
                        animationKey = "search_${section.source.name}_${item.id}",
                        index = index,
                        listState = rowState,
                        scrollIntensity = scrollIntensity,
                        animationFactor = railAnimationFactor,
                        enableScrollLinkedAnimation = false,
                    ) { animatedModifier ->
                        Box(modifier = animatedModifier.width(posterStyle.itemWidth)) {
                            KototoroContentCard(
                                model = item,
                                isSelected = item.id in selectedItemsIds,
                                selectionModeActive = selectionEnabled,
                                sharedTransitionEnabled = false,
                                cardStyle = posterStyle,
                                uiPrefs = cardUiPrefs,
                                onClick = { onItemClick(item) },
                                onLongClick = { onItemLongClick(item) },
                                focusRequester = resultFocusRequester.takeIf { item.id == restoreFocusToId },
                                onFocused = { onItemFocused(item) },
                            )
                        }
                    }
                }
            }
        } else if (section.error == null) {
            Text(
                text = stringResource(R.string.nothing_found),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        section.error?.let { error ->
            FrostedInlineSourceError(
                error = error,
                isSearching = isSearching,
                isRetrying = isRetrying,
                onRetryClick = onRetryClick,
            )
        }
    }
}

@Composable
private fun FrostedInlineSourceError(
    error: Throwable,
    isSearching: Boolean,
    isRetrying: Boolean,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isNoResults = remember(error) { isNoResultsError(error) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (isNoResults) Icons.Filled.SearchOff else Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = if (isNoResults) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.error
            },
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = error.getDisplayMessage(context.resources),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (isRetrying) {
            CircularProgressIndicator(
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .size(18.dp),
                strokeWidth = 2.dp,
            )
        } else if (!isSearching) {
            TvTextButton(onClick = onRetryClick) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun FrostedExtensionSupplementaryItem(
    item: ListModel,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    metadataServiceTitle: String?,
    onSwitchToMetadata: (() -> Unit)?,
    onContinueSearch: () -> Unit,
    onAdjustFilters: () -> Unit,
) {
    when (item) {
        is ButtonFooter -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                OutlinedButton(
                    onClick = onContinueSearch,
                    modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                ) {
                    Text(stringResource(R.string.search_include_disabled))
                }
            }
        }

        is EmptyState -> {
            FrostedMessageCard(
                surfaceStyle = surfaceStyle,
                icon = {
                    Icon(
                        imageVector = Icons.Filled.SearchOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(34.dp),
                    )
                },
                title = stringResource(item.textPrimary),
                subtitle = stringResource(R.string.search_empty_hint),
                primaryLabel = stringResource(R.string.search_adjust_filters),
                onPrimary = onAdjustFilters,
                secondaryLabel = if (item.actionStringRes != 0) {
                    stringResource(R.string.search_include_disabled)
                } else {
                    null
                },
                onSecondary = if (item.actionStringRes != 0) onContinueSearch else null,
                tertiaryLabel = if (!metadataServiceTitle.isNullOrBlank() && onSwitchToMetadata != null) {
                    stringResource(R.string.search_switch_to_metadata, metadataServiceTitle)
                } else {
                    null
                },
                onTertiary = onSwitchToMetadata,
            )
        }

        is LoadingFooter,
        LoadingState,
        -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }

        else -> Unit
    }
}
