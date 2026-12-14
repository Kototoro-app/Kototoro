package org.skepsun.kototoro.video.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.video.ui.groupPlayerChapters

@Composable
internal fun VideoPlaybackLayout(
    isPortrait: Boolean,
    isTv: Boolean,
    inPip: Boolean,
    screenLocked: Boolean,
    title: String?,
    description: String?,
    chapters: List<ContentChapter>,
    currentChapterId: Long?,
    onChapterSelected: (ContentChapter) -> Unit,
    player: @Composable BoxScope.() -> Unit,
) {
    val showDetails = isPortrait && !isTv && !inPip && !screenLocked && !title.isNullOrBlank() && chapters.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Leave space below the centered transport for the skip button, seek bar and actions.
        val playerSize = if (showDetails) {
            val height = maxOf(maxWidth * (9f / 16f), 416.dp).coerceAtMost(maxHeight * 0.75f)
            Modifier.height(height).consumeWindowInsets(WindowInsets.navigationBars)
        } else {
            Modifier.fillMaxHeight()
        }
        Column(Modifier.fillMaxSize()) {
            // Keep the same AndroidView instances attached through rotation, lock and PiP.
            Box(
                modifier = Modifier.fillMaxWidth().then(playerSize).clipToBounds().background(Color.Black),
                content = player,
            )
            if (showDetails) {
                val groups = remember(chapters) { groupPlayerChapters(chapters) }
                val colors = MaterialTheme.colorScheme
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().background(colors.surface).navigationBarsPadding(),
                    contentPadding = PaddingValues(16.dp),
                ) {
                    item {
                        Text(title, style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                    }
                    if (!description.isNullOrBlank()) {
                        item {
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    groups.forEachIndexed { groupIndex, group ->
                        item {
                            val fallback = if (groups.size == 1) {
                                R.string.chapters
                            } else {
                                R.string.video_chapter_group_ungrouped
                            }
                            Text(
                                text = group.name ?: stringResource(fallback),
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                                modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
                            )
                        }
                        itemsIndexed(
                            items = group.chapters,
                            key = { _, chapter -> "$groupIndex:${chapter.id}" },
                        ) { index, chapter ->
                            val selected = chapter.id == currentChapterId
                            Text(
                                text = chapter.getLocalizedTitle(LocalResources.current, index + 1),
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .background(
                                        if (selected) colors.secondaryContainer else Color.Transparent,
                                        MaterialTheme.shapes.medium,
                                    )
                                    .selectable(selected) { if (!selected) onChapterSelected(chapter) }
                                    .padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
