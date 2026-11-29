package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.settings.SettingsSliderRow
import org.skepsun.kototoro.core.ui.settings.SettingsSwitchRow
import org.skepsun.kototoro.desktop.runtime.DesktopDuplicateEntry
import org.skepsun.kototoro.desktop.runtime.DesktopDuplicateGroup
import org.skepsun.kototoro.desktop.runtime.DesktopDuplicateSettings
import org.skepsun.kototoro.migration.data.LibraryRow
import kotlin.math.roundToInt

/** What the duplicates page shows; [groups] is null while the library is still being compared. */
data class DesktopDuplicatesState(
    val settings: DesktopDuplicateSettings = DesktopDuplicateSettings(),
    val groups: List<DesktopDuplicateGroup>? = null,
    /** Group key → id of the entry to keep; the recommended entry until the user picks another. */
    val keep: Map<String, Long> = emptyMap(),
    val merging: Set<String> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
    val mergedCount: Int = 0,
    val confirmMergeAll: Boolean = false,
)

/**
 * Android's "find duplicates" screen: favourites that are one work are listed in groups; the user picks the entry
 * that stays and merges the rest into it, or dismisses the group as not duplicates. Matching is exact by default;
 * the fuzzy switch adds titles at least as similar as the threshold, as on Android and iOS.
 */
@Composable
internal fun DesktopDuplicatesPage(controller: DesktopController, state: DesktopAppState) {
    val duplicates = state.duplicates
    val groups = duplicates.groups
    val active = !state.busy
    DesktopPageBar(modifier = Modifier.widthIn(max = 820.dp).fillMaxWidth(), bar = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SettingsSwitchRow(AndroidStrings["library_duplicates_fuzzy"], null, duplicates.settings.fuzzy,
                active && duplicates.merging.isEmpty(), { controller.setDuplicateFuzzy(it) },
                testTag = "duplicates-fuzzy")
            if (duplicates.settings.fuzzy) {
                SettingsSliderRow(AndroidStrings["library_duplicates_threshold"],
                    AndroidStrings["library_duplicates_threshold_loose"] + " ← → " +
                        AndroidStrings["library_duplicates_threshold_strict"],
                    (duplicates.settings.threshold * 100).roundToInt(), 50..95, { "$it%" },
                    active && duplicates.merging.isEmpty(), { controller.setDuplicateThreshold(it / 100f) },
                    step = 5, testTag = "duplicates-threshold")
            }
            Text(AndroidStrings[if (duplicates.settings.fuzzy) "library_duplicates_fuzzy_summary"
                else "library_duplicates_exact_summary"],
                style = MaterialTheme.typography.bodySmall, color = Muted,
                modifier = Modifier.padding(horizontal = 4.dp).testTag("duplicates-summary"))
        }
    }) { padding ->
        when {
            groups == null -> Row(Modifier.padding(padding), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(desktopText("duplicates.searching"), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("duplicates-loading"))
            }

            groups.isEmpty() -> Text(
                if (duplicates.mergedCount > 0) desktopText("duplicates.merged", duplicates.mergedCount)
                else AndroidStrings[if (duplicates.settings.fuzzy) "library_duplicates_none_fuzzy"
                    else "library_duplicates_none"],
                style = MaterialTheme.typography.bodyLarge, color = Muted,
                modifier = Modifier.padding(padding).padding(16.dp).testTag("duplicates-empty"))

            else -> Column(Modifier.padding(padding)) {
                Text(AndroidStrings["library_duplicates_hint"], style = MaterialTheme.typography.bodySmall,
                    color = Muted, modifier = Modifier.padding(vertical = 8.dp))
                Button({ controller.requestMergeAllDuplicates() }, enabled = active && duplicates.merging.isEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("duplicates-merge-all")) {
                    Text(desktopText("duplicates.mergeAll", groups.size))
                }
                LazyColumn(Modifier.fillMaxWidth().testTag("duplicates-list"),
                    contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(groups, key = { it.key }) { group ->
                        val keepId = duplicates.keep[group.key] ?: group.recommendedId
                        DuplicateGroupCard(controller, group, keepId, duplicates.group(group.key),
                            enabled = active && !duplicates.merging.contains(group.key))
                    }
                }
            }
        }
    }
    if (duplicates.confirmMergeAll) {
        AlertDialog(
            onDismissRequest = { controller.dismissMergeAllDuplicates() },
            title = { Text(desktopText("duplicates.mergeAll", groups?.size ?: 0)) },
            text = { Text(AndroidStrings["library_duplicates_merge_all_message"]) },
            confirmButton = {
                TextButton({ controller.mergeAllDuplicates() }, modifier = Modifier.testTag("duplicates-merge-all-confirm")) {
                    Text(AndroidStrings["library_duplicates_merge"])
                }
            },
            dismissButton = {
                TextButton({ controller.dismissMergeAllDuplicates() },
                    modifier = Modifier.testTag("duplicates-merge-all-cancel")) { Text(desktopText("common.cancel")) }
            },
            modifier = Modifier.testTag("duplicates-merge-all-dialog"),
        )
    }
}

private class GroupProgress(val merging: Boolean, val error: String?)

private fun DesktopDuplicatesState.group(key: String) = GroupProgress(key in merging, errors[key])

@Composable
private fun DuplicateGroupCard(
    controller: DesktopController,
    group: DesktopDuplicateGroup,
    keepId: Long,
    progress: GroupProgress,
    enabled: Boolean,
) {
    val keep = group.entries.first { it.id == keepId }
    Card(Modifier.fillMaxWidth().testTag("duplicates-group:${group.key}")) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text(keep.row.title, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(desktopText("duplicates.entries", group.entries.size), style = MaterialTheme.typography.bodySmall,
                    color = Muted)
                if (group.fuzzy) {
                    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.padding(start = 8.dp).testTag("duplicates-fuzzy-badge")) {
                        Text(AndroidStrings["library_duplicates_fuzzy_badge"],
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                    }
                }
            }
            if (group.fuzzy) {
                Text(AndroidStrings["library_duplicates_fuzzy_check"], style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 16.dp))
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(group.entries, key = { it.id }) { entry ->
                    DuplicateEntryCard(controller, entry, selected = entry.id == keepId,
                        onClick = { if (enabled) controller.selectDuplicateKeep(group.key, entry.id) },
                        onOpen = { controller.openDuplicate(entry.content) })
                }
            }
            progress.error?.let {
                Text(AndroidStrings.format("migration_item_failed", it), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton({ controller.ignoreDuplicate(group.key) }, enabled = enabled,
                    modifier = Modifier.testTag("duplicates-ignore:${group.key}")) {
                    Text(AndroidStrings["library_duplicates_not_duplicates"])
                }
                Spacer(Modifier.width(4.dp))
                Button({ controller.mergeDuplicate(group.key) }, enabled = enabled,
                    modifier = Modifier.testTag("duplicates-merge:${group.key}")) {
                    if (progress.merging) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(AndroidStrings["library_duplicates_merge"])
                }
            }
        }
    }
}

@Composable
private fun DuplicateEntryCard(
    controller: DesktopController,
    entry: DesktopDuplicateEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onOpen: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        shape = shape,
        modifier = Modifier.width(128.dp).clip(shape).clickable(onClick = onClick)
            .testTag("duplicates-entry:${entry.id}"),
    ) {
        Column(Modifier.padding(8.dp)) {
            Box {
                Box(Modifier.fillMaxWidth().aspectRatio(13f / 18f).clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpen)) {
                    DesktopCover(entry.content, controller.session.covers, Modifier.matchParentSize())
                }
                val badge = when {
                    selected -> AndroidStrings["library_duplicates_keep"]
                    entry.sourceBroken -> AndroidStrings["duplicate_source_broken"]
                    else -> null
                }
                if (badge != null) {
                    Surface(color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        shape = RoundedCornerShape(6.dp), modifier = Modifier.padding(4.dp)) {
                        Text(badge, color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onError, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                    }
                }
            }
            Text(controller.duplicateSourceLabel(entry.row.source), style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp))
            if (entry.row.knownChapters > 0) {
                Text(AndroidStrings.format("library_duplicates_chapters", entry.row.knownChapters),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(duplicateReadingLabel(entry.row), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun duplicateReadingLabel(row: LibraryRow): String {
    val chapter = row.historyChapterNumber
    val percent = row.historyPercent ?: 0f
    return when {
        chapter != null -> AndroidStrings.format("duplicate_read_to",
            if (chapter % 1f == 0f) chapter.toInt().toString() else chapter.toString())
        percent > 0f -> AndroidStrings.format("duplicate_read_percent",
            (percent.coerceIn(0f, 1f) * 100).toInt().coerceAtLeast(1))
        else -> AndroidStrings["duplicate_unread"]
    }
}
