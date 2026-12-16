package org.skepsun.kototoro.video.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.video.ui.findPlayerChapterGroupIndex
import org.skepsun.kototoro.video.ui.groupPlayerChapters

@Composable
internal fun VideoPlaybackLayout(
    showEpisodes: Boolean,
    animateEpisodeResize: Boolean,
    videoAspect: Float,
    onCollapseEpisodes: () -> Unit,
    title: String?,
    description: String?,
    chapters: List<ContentChapter>,
    currentChapterId: Long?,
    onChapterSelected: (ContentChapter) -> Unit,
    player: @Composable BoxScope.(compactPreview: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val aspect = videoAspect.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
        val expandedHeight = (maxWidth / aspect).coerceAtMost(maxHeight * 0.58f)
        val expansion by animateFloatAsState(
            targetValue = if (showEpisodes) 1f else 0f,
            animationSpec = if (animateEpisodeResize) tween(220) else snap(),
            label = "portraitEpisodeViewport",
        )
        val showEpisodeArea = showEpisodes || (animateEpisodeResize && expansion > 0f)
        val playerHeight = if (animateEpisodeResize) maxHeight - (maxHeight - expandedHeight) * expansion else maxHeight
        Column(Modifier.fillMaxSize()) {
            // Resize the existing render surface. Layout changes never replace it or recreate playback.
            Box(
                modifier = Modifier.fillMaxWidth().height(playerHeight)
                    .then(if (showEpisodeArea) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)
                    .clipToBounds().background(Color.Black),
            ) { player(showEpisodeArea) }
            if (showEpisodeArea) {
                PortraitEpisodePanel(
                    title = title,
                    description = description,
                    chapters = chapters,
                    currentChapterId = currentChapterId,
                    onChapterSelected = onChapterSelected,
                    onCollapse = onCollapseEpisodes,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PortraitEpisodePanel(
    title: String?,
    description: String?,
    chapters: List<ContentChapter>,
    currentChapterId: Long?,
    onChapterSelected: (ContentChapter) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(chapters) { groupPlayerChapters(chapters) }
    var groupIndex by remember(groups) {
        mutableIntStateOf(findPlayerChapterGroupIndex(groups, currentChapterId))
    }
    var groupMenuOpen by remember { mutableStateOf(false) }
    var showDescription by remember { mutableStateOf(false) }
    val group = groups.getOrNull(groupIndex)
    val ungrouped = stringResource(R.string.video_chapter_group_ungrouped)
    val colors = MaterialTheme.colorScheme
    Column(modifier.background(colors.surface).navigationBarsPadding().clipToBounds()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (groups.size > 1) {
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { groupMenuOpen = true }) {
                        Text(
                            text = group?.name ?: ungrouped,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = groupMenuOpen, onDismissRequest = { groupMenuOpen = false }) {
                        groups.forEachIndexed { index, candidate ->
                            DropdownMenuItem(
                                text = { Text(candidate.name ?: ungrouped) },
                                onClick = {
                                    groupIndex = index
                                    groupMenuOpen = false
                                },
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.chapters),
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
            }
            if (!description.isNullOrBlank()) {
                IconButton(onClick = { showDescription = !showDescription }) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = stringResource(R.string.description),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onCollapse) {
                Icon(
                    Icons.Filled.ExpandLess,
                    contentDescription = stringResource(R.string.collapse),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
        if (showDescription && !description.isNullOrBlank()) {
            Text(
                text = listOfNotNull(title, description).joinToString("\n"),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 100.dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (group != null) key(groupIndex, group.name) {
            val initialIndex = remember {
                group.chapters.indexOfFirst { it.id == currentChapterId }.coerceAtLeast(0)
            }
            LazyColumn(
                state = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                itemsIndexed(items = group.chapters, key = { _, chapter -> chapter.id }) { index, chapter ->
                    val selected = chapter.id == currentChapterId
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .background(
                                if (selected) colors.secondaryContainer else Color.Transparent,
                                MaterialTheme.shapes.medium,
                            )
                            .selectable(selected = selected, role = Role.RadioButton) { if (!selected) onChapterSelected(chapter) }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = chapter.getLocalizedTitle(LocalResources.current, index + 1),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                        )
                    }
                }
            }
        }
    }
}
