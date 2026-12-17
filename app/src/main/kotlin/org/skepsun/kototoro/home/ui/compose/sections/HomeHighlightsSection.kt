package org.skepsun.kototoro.home.ui.compose.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvChipRing
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.theme.LocalBackgroundStyle
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.home.ui.HomeRecentItem
import org.skepsun.kototoro.home.ui.HomeRecommendationItem
import org.skepsun.kototoro.home.ui.HomeUpdateItem
import org.skepsun.kototoro.home.ui.compose.HOME_SECTION_GAP
import org.skepsun.kototoro.home.ui.compose.HomeBadge
import org.skepsun.kototoro.home.ui.compose.toHeroCountLabel
import org.skepsun.kototoro.parsers.model.Content

@Composable
internal fun HomeHighlightsSections(
    historyItems: List<HomeRecentItem>,
    recentHistoryCount: Int,
    updateItems: List<HomeUpdateItem>,
    unreadUpdatesCount: Int,
    recommendationItems: List<HomeRecommendationItem>,
    recommendationsCount: Int,
    recentSearches: List<String>,
    historyStyle: HomeRailStyle,
    updatesStyle: HomeRailStyle,
    recommendationsStyle: HomeRailStyle,
    onItemClick: (Content, Rect?, String?) -> Unit,
    onViewAllRecentClick: () -> Unit,
    onViewAllUpdatesClick: () -> Unit,
    onViewAllRecommendationsClick: () -> Unit,
    onConfigureHistoryClick: () -> Unit,
    onConfigureUpdatesClick: () -> Unit,
    onConfigureRecommendationsClick: () -> Unit,
    onConfigureRecentSearchesClick: () -> Unit,
    onRecentSearchClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val newChaptersLabel = stringResource(R.string.new_chapters)
    val historyDisplayItems = remember(historyItems) {
        historyItems.take(HOME_CONTENT_RAIL_PREVIEW_LIMIT).map {
            HomeCoverDisplayItem(
                content = it.content,
                sectionKey = "recent_history",
                stableKey = it.groupKey,
                counter = it.counter,
                progress = it.progress,
            )
        }
    }
    val updateDisplayItems = remember(updateItems, newChaptersLabel) {
        updateItems.take(HOME_CONTENT_RAIL_PREVIEW_LIMIT).map {
            HomeCoverDisplayItem(
                content = it.content,
                sectionKey = "recent_updates",
                stableKey = it.groupKey,
                counter = it.counter,
                progress = it.progress,
                supportingText = if (it.newChapters > 0) {
                    HomeCoverSupportingText.Text(
                        itemNewChaptersText(newChaptersLabel, it.newChapters),
                    )
                } else {
                    null
                },
            )
        }
    }
    val recommendationDisplayItems = remember(recommendationItems) {
        recommendationItems.take(HOME_CONTENT_RAIL_PREVIEW_LIMIT).map {
            HomeCoverDisplayItem(
                content = it.content,
                sectionKey = "recommendations",
                stableKey = it.groupKey,
                counter = it.counter,
                progress = it.progress,
            )
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(HOME_SECTION_GAP),
    ) {
        if (historyItems.isNotEmpty()) {
            HomeContentRowSection(
                title = stringResource(R.string.recent_history),
                sectionKey = "recent_history",
                items = historyDisplayItems,
                count = recentHistoryCount,
                railStyle = historyStyle,
                onItemClick = onItemClick,
                onMoreClick = onViewAllRecentClick,
                onConfigureClick = onConfigureHistoryClick,
                addTopSpacing = false,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        if (updateItems.isNotEmpty()) {
            HomeContentRowSection(
                title = stringResource(R.string.home_recent_updates),
                sectionKey = "recent_updates",
                items = updateDisplayItems,
                count = unreadUpdatesCount,
                railStyle = updatesStyle,
                onItemClick = onItemClick,
                onMoreClick = onViewAllUpdatesClick,
                onConfigureClick = onConfigureUpdatesClick,
                addTopSpacing = false,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        if (recommendationItems.isNotEmpty()) {
            HomeContentRowSection(
                title = stringResource(R.string.suggestions),
                sectionKey = "recommendations",
                items = recommendationDisplayItems,
                count = recommendationsCount,
                railStyle = recommendationsStyle,
                onItemClick = onItemClick,
                onMoreClick = onViewAllRecommendationsClick,
                onConfigureClick = onConfigureRecommendationsClick,
                addTopSpacing = false,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        if (recentSearches.isNotEmpty()) {
            HomeRecentSearchSection(
                queries = recentSearches,
                onConfigureClick = onConfigureRecentSearchesClick,
                onQueryClick = onRecentSearchClick,
            )
        }
    }
}

@Composable
private fun HomeRecentSearchSection(
    queries: List<String>,
    onConfigureClick: () -> Unit,
    onQueryClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val controlSize = if (LocalUiPresentationConfig.current.isTv) 48.dp else 32.dp
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val chipShape = RoundedCornerShape(if (expressive) 16.dp else 8.dp)
    val chipColors = AssistChipDefaults.assistChipColors(
        containerColor = if (expressive) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surface
        },
        labelColor = MaterialTheme.colorScheme.onSurface,
        trailingIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // Over the artwork backdrop, the title gets a lightweight pill for readability.
    val usesArtworkBackdrop = LocalBackgroundStyle.current.usesArtworkBackdrop
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 0.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (usesArtworkBackdrop) {
                    Surface(
                        modifier = Modifier.weight(1f, fill = false),
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.home_recent_searches),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.home_recent_searches),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                HomeBadge(
                    text = queries.size.toHeroCountLabel(),
                    iconRes = R.drawable.ic_history,
                )
            }
            CompositionLocalProvider(
                LocalMinimumInteractiveComponentSize provides controlSize,
            ) {
                IconButton(
                    onClick = onConfigureClick,
                    modifier = Modifier.size(controlSize).tvFocusable(shape = CircleShape, addFocusTarget = false),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_settings),
                        contentDescription = stringResource(R.string.home_recent_searches_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(controlSize / 2f),
                    )
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            queries.forEach { query ->
                AssistChip(
                    onClick = { onQueryClick(query) },
                    modifier = Modifier.height(32.dp).tvChipRing(chipShape),
                    shape = chipShape,
                    colors = chipColors,
                    trailingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_history),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    label = {
                        Text(
                            text = query,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }
    }
}

private const val HOME_CONTENT_RAIL_PREVIEW_LIMIT = 24
