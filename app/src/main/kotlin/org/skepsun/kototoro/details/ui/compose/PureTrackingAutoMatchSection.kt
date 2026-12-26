package org.skepsun.kototoro.details.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.ui.compose.DetailsSectionHeader
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.ReadingSearchSectionUiState
import org.skepsun.kototoro.details.ui.model.DetailsSourceOption
import org.skepsun.kototoro.parsers.model.Content
import java.util.Locale

private const val INITIAL_VISIBLE_MATCHES = 6
private val NON_ALNUM_PATTERN = Regex("[\\p{Punct}\\p{Space}]+")

/**
 * Returns true when the Details page is showing a tracking-site work (Bangumi, AniList, MAL,
 * ComicK, etc.) that has not yet been bound to a local reading source.
 */
internal fun isUnboundTrackingWork(
    isWorkDetails: Boolean,
    isTemporaryReadOnly: Boolean,
    contentSourceName: String?,
    readingSourceOptions: List<DetailsSourceOption>,
): Boolean = isWorkDetails &&
    !isTemporaryReadOnly &&
    contentSourceName?.startsWith("TRACKING_") == true &&
    readingSourceOptions.isEmpty()

internal fun normalizeTrackingMatchTitle(raw: String): String =
    raw.lowercase(Locale.ROOT).replace(NON_ALNUM_PATTERN, "").trim()

@Immutable
internal data class PureTrackingSourceMatch(
    val content: Content,
    val sourceTitle: String,
    val isExactTitleMatch: Boolean,
    val isPartialTitleMatch: Boolean,
    val sourceOrderIndex: Int,
)

/**
 * Collects, deduplicates, and ranks source search results for an unbound tracking work — mirroring
 * iOS `TrackingSourceMatcher`: exact normalized title matches surface first, followed by partial
 * substring matches (length >= 2), then remaining source candidates, preserving enabled source order.
 */
internal fun rankPureTrackingSourceMatches(
    sections: List<ReadingSearchSectionUiState>,
    targetTitles: List<String>,
    resolveSourceTitle: (ContentSourceInfo) -> String,
): List<PureTrackingSourceMatch> {
    val normalizedTargets = targetTitles
        .map(::normalizeTrackingMatchTitle)
        .filter { it.isNotEmpty() }
        .distinct()

    val seen = HashSet<String>()
    val ranked = mutableListOf<PureTrackingSourceMatch>()

    sections.forEachIndexed { sourceIndex, section ->
        val sourceTitle = resolveSourceTitle(section.source)
        section.items.forEach { candidate ->
            val key = "${candidate.source.name}|${candidate.id}|${candidate.url}"
            if (!seen.add(key)) return@forEach

            val candidateTitles = buildList {
                add(candidate.title)
                addAll(candidate.altTitles)
            }.map(::normalizeTrackingMatchTitle).filter { it.isNotEmpty() }

            val isExact = normalizedTargets.isNotEmpty() && candidateTitles.any { ct ->
                normalizedTargets.any { tt -> ct == tt }
            }
            val isPartial = !isExact && normalizedTargets.isNotEmpty() && candidateTitles.any { ct ->
                ct.length >= 2 && normalizedTargets.any { tt ->
                    tt.length >= 2 && (ct.contains(tt) || tt.contains(ct))
                }
            }
            ranked.add(
                PureTrackingSourceMatch(
                    content = candidate,
                    sourceTitle = sourceTitle,
                    isExactTitleMatch = isExact,
                    isPartialTitleMatch = isPartial,
                    sourceOrderIndex = sourceIndex,
                ),
            )
        }
    }

    return ranked.sortedWith(
        compareByDescending<PureTrackingSourceMatch> { it.isExactTitleMatch }
            .thenByDescending { it.isPartialTitleMatch }
            .thenBy { it.sourceOrderIndex },
    )
}

/**
 * Automatic source matching section displayed inline on unbound tracking-site work Details pages
 * (aligned with iOS `TrackingSourcesSection`). Tapping any matched manga binds & opens it in place.
 */
@Composable
internal fun PureTrackingAutoMatchSection(
    targetTitles: List<String>,
    enabledSources: List<ContentSourceInfo>,
    searchSections: List<ReadingSearchSectionUiState>,
    isLoading: Boolean,
    hasSearched: Boolean,
    outerHorizontalPadding: Dp,
    onSelectMatch: (Content) -> Unit,
    onRetryMatch: () -> Unit,
    onManualSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showAllMatches by rememberSaveable { mutableStateOf(false) }

    val matches = remember(searchSections, targetTitles, context) {
        rankPureTrackingSourceMatches(
            sections = searchSections,
            targetTitles = targetTitles,
            resolveSourceTitle = { info -> info.mangaSource.getTitle(context) },
        )
    }
    val totalSources = searchSections.size.takeIf { it > 0 } ?: enabledSources.size
    val completedSources = searchSections.count { !it.isPending && !it.isLoading }
    val visibleMatches = if (showAllMatches) matches else matches.take(INITIAL_VISIBLE_MATCHES)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = outerHorizontalPadding, vertical = 10.dp)
            .testTag("pure-tracking-auto-match-section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DetailsSectionHeader(title = stringResource(R.string.pure_details_available_sources_title)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onRetryMatch,
                    enabled = !isLoading && enabledSources.isNotEmpty(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.pure_details_match_retry))
                }
            }
        }

        // Status / progress line
        when {
            enabledSources.isEmpty() && !isLoading -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.34f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.pure_details_matching_sources_none_enabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }
            isLoading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 2.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(
                            R.string.pure_details_matching_sources_progress,
                            completedSources,
                            totalSources.coerceAtLeast(1),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            hasSearched -> {
                Text(
                    text = if (matches.isEmpty()) {
                        stringResource(R.string.pure_details_matching_sources_empty, totalSources)
                    } else {
                        stringResource(R.string.pure_details_matching_sources_found, matches.size, totalSources)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
        }

        // Matched source cards
        if (visibleMatches.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visibleMatches.forEach { match ->
                    PureTrackingSourceMatchCard(
                        match = match,
                        onClick = { onSelectMatch(match.content) },
                    )
                }
            }
        }

        if (matches.size > INITIAL_VISIBLE_MATCHES) {
            TextButton(
                onClick = { showAllMatches = !showAllMatches },
                modifier = Modifier.align(Alignment.Start),
            ) {
                Text(
                    text = if (showAllMatches) {
                        stringResource(R.string.pure_details_match_collapse)
                    } else {
                        stringResource(R.string.pure_details_match_show_all, matches.size)
                    },
                )
            }
        }

        if (enabledSources.isNotEmpty()) {
            OutlinedButton(
                onClick = onManualSearch,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pure_details_match_manual_search))
            }
        }
    }
}

@Composable
private fun PureTrackingSourceMatchCard(
    match: PureTrackingSourceMatch,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val coverUrl = match.content.coverUrl?.takeIfUsableImageUri()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (match.isExactTitleMatch) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.36f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .aspectRatio(0.7f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                if (coverUrl != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(coverUrl)
                            .crossfade(true)
                            .mangaExtra(match.content)
                            .build(),
                        contentDescription = match.content.title,
                        contentScale = ContentScale.Crop,
                        placeholder = rememberSafePainter(R.drawable.ic_placeholder),
                        error = rememberSafePainter(R.drawable.ic_placeholder),
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = rememberSafePainter(R.drawable.ic_placeholder),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = match.content.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = match.sourceTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (match.isExactTitleMatch) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.pure_details_match_exact_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = stringResource(R.string.pure_details_match_bind_and_read),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
