package org.skepsun.kototoro.core.ui.compose

import org.skepsun.kototoro.core.ui.chips.choicePillPosition
import org.skepsun.kototoro.core.ui.chips.CompactChoicePill
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.FilledTonalButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.core.ui.text.uiString

/** Viewing a slot never selects its metadata. Hosts persist only explicit actions. */
data class TrackingMetadataSlot(
    val key: String,
    val label: String,
    val title: String?,
    val usesMetadata: Boolean,
    val isOriginal: Boolean = false,
    val authorized: Boolean = false,
    val editable: Boolean = false,
    val communityScore: String? = null,
    val status: Int? = null,
    val rating: Float = 0f,
    val progress: Int = 0,
    val catalogLabel: String? = null,
    val searchable: Boolean = true,
    /** Cover of the linked work (or the source's own cover); hosts draw it through `cover`. */
    val coverUrl: String? = null,
    /** Some providers report exact decimal/unknown chapter numbers rather than integer counts. */
    val integerProgressEditable: Boolean = true,
    val rawProgress: String? = null,
    val rawVolume: String? = null,
    val supportedStatusIndices: List<Int>? = null,
)

@Composable
fun TrackingMetadataContent(
    slots: List<TrackingMetadataSlot>,
    selectedKey: String?,
    statuses: List<String>,
    busy: Boolean,
    searching: Boolean,
    onSelectSlot: (TrackingMetadataSlot) -> Unit,
    onUseMetadata: (TrackingMetadataSlot) -> Unit,
    onSearch: (TrackingMetadataSlot) -> Unit,
    onRemove: (TrackingMetadataSlot) -> Unit,
    onSave: (TrackingMetadataSlot, Int, Float, Int?) -> Unit,
    modifier: Modifier = Modifier,
    headerModifier: Modifier = Modifier,
    searchContent: @Composable () -> Unit = {},
    /** Draws [TrackingMetadataSlot.coverUrl] filling the given frame; the shared module loads no images itself. */
    cover: @Composable (TrackingMetadataSlot) -> Unit = {},
    onSaveRawProgress: ((TrackingMetadataSlot, String?, Float, Int?) -> Unit)? = null,
) {
    val selected = slots.firstOrNull { it.key == selectedKey } ?: slots.firstOrNull()
    var showAllSlots by rememberSaveable { mutableStateOf(false) }
    val rowState = rememberLazyListState()
    LaunchedEffect(selected?.key, showAllSlots) {
        if (!showAllSlots) {
            val index = slots.indexOfFirst { it.key == selected?.key }
            if (index >= 0) rowState.animateScrollToItem(index)
        }
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(headerModifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        uiString("details_tracking_metadata"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (slots.size > 2) {
                        TextButton(
                            onClick = { showAllSlots = !showAllSlots },
                            enabled = !busy,
                            modifier = Modifier.testTag("tracking-slots-toggle"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                if (showAllSlots) uiString("collapse")
                                else "${uiString("view_all")} (${slots.size})",
                            )
                        }
                    }
                }
                Text(uiString("details_tracking_metadata_hint"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            if (showAllSlots) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val columns = ((maxWidth + 10.dp) / (TrackingSlotWidth + 10.dp)).toInt().coerceAtLeast(3)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        slots.chunked(columns).forEach { rowSlots ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                rowSlots.forEach { slot ->
                                    TrackingMetadataSlotCard(
                                        slot = slot,
                                        active = slot.key == selected?.key,
                                        busy = busy,
                                        cover = cover,
                                        onClick = {
                                            onSelectSlot(slot)
                                            showAllSlots = false
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(columns - rowSlots.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            } else {
                LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(slots, key = TrackingMetadataSlot::key) { slot ->
                        TrackingMetadataSlotCard(
                            slot = slot,
                            active = slot.key == selected?.key,
                            busy = busy,
                            cover = cover,
                            onClick = { onSelectSlot(slot) },
                            modifier = Modifier.width(TrackingSlotWidth),
                        )
                    }
                }
            }
        }
        if (busy) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        selected?.let { slot ->
            item(key = "selected:${slot.key}") {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (slot.title != null && slot.coverUrl != null) {
                                TrackingSlotCover(slot, active = false, cover = cover, modifier = Modifier.width(44.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(slot.label, style = MaterialTheme.typography.titleSmall)
                                slot.title?.let {
                                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                }
                                slot.communityScore?.let {
                                    Text(uiString("details_tracking_community_score", it),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        slot.catalogLabel?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (slot.title != null) {
                            FilledTonalButton(
                                onClick = { onUseMetadata(slot) }, enabled = !busy && !slot.usesMetadata,
                                modifier = Modifier.fillMaxWidth().testTag("tracking-use-metadata"),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(uiString(if (slot.usesMetadata) "details_tracking_metadata_active"
                                    else "details_tracking_use_metadata"))
                            }
                        }
                        if (slot.editable) {
                            TrackingProgressEditor(slot, statuses, busy, onSave, onSaveRawProgress)
                        } else if (!slot.integerProgressEditable && slot.authorized && slot.title != null) {
                            Text(slot.rawProgress?.let { uiString("comick_progress_value", it) }
                                ?: uiString("comick_unknown_progress"), style = MaterialTheme.typography.bodySmall)
                            slot.rawVolume?.let { Text(uiString("comick_volume_value", it),
                                style = MaterialTheme.typography.bodySmall) }
                            Text(uiString("comick_read_only_hint"), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (!slot.isOriginal) {
                            Text(uiString(if (slot.authorized) "details_tracking_link_hint"
                                else "details_metadata_source_login_hint"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!slot.isOriginal) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                if (slot.searchable) TextButton(onClick = { onSearch(slot) }, enabled = !busy) {
                                    Text(uiString(if (slot.title == null) "search" else "details_tracking_replace"))
                                }
                                if (slot.title != null) TextButton(onClick = { onRemove(slot) }, enabled = !busy) {
                                    Text(uiString("details_tracking_unlink"), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (searching) item { searchContent() }
    }
}

private val TrackingSlotWidth = 76.dp
private val TrackingSlotShape = RoundedCornerShape(10.dp)

/**
 * One tracker as a narrow poster, as iOS's bindings panel: the linked work's cover, the site and the work's title.
 * An unlinked site shows a "+" plate; the slot whose metadata the page uses carries a filled dot.
 */
@Composable
private fun TrackingMetadataSlotCard(
    slot: TrackingMetadataSlot,
    active: Boolean,
    busy: Boolean,
    cover: @Composable (TrackingMetadataSlot) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .testTag("tracking-slot:${slot.key}")
            .clip(TrackingSlotShape)
            .tvFocusable(shape = TrackingSlotShape, addFocusTarget = false)
            .clickable(enabled = !busy, onClick = onClick)
            .semantics { selected = active },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TrackingSlotCover(slot, active = active, cover = cover, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (slot.usesMetadata) {
                Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
            Text(
                slot.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            slot.title ?: uiString("details_tracking_unlinked"),
            style = MaterialTheme.typography.bodySmall,
            color = if (slot.title == null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TrackingSlotCover(
    slot: TrackingMetadataSlot,
    active: Boolean,
    cover: @Composable (TrackingMetadataSlot) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .clip(TrackingSlotShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, TrackingSlotShape)
                else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f), TrackingSlotShape),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (slot.title == null) "+" else slot.label.take(1),
            style = if (slot.title == null) MaterialTheme.typography.headlineSmall
                else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .7f),
        )
        if (slot.title != null && slot.coverUrl != null) {
            Box(Modifier.matchParentSize()) { cover(slot) }
        }
    }
}

@Composable
private fun TrackingProgressEditor(
    slot: TrackingMetadataSlot,
    statuses: List<String>,
    busy: Boolean,
    onSave: (TrackingMetadataSlot, Int, Float, Int?) -> Unit,
    onSaveRawProgress: ((TrackingMetadataSlot, String?, Float, Int?) -> Unit)?,
) {
    val initialProgress = if (slot.integerProgressEditable) slot.progress.toString() else slot.rawProgress.orEmpty()
    val rawEditable = !slot.integerProgressEditable && onSaveRawProgress != null
    var progress by rememberSaveable(slot.key, initialProgress) { mutableStateOf(initialProgress) }
    var rating by rememberSaveable(slot.key, slot.rating) { mutableStateOf((slot.rating * 10f).toString()) }
    var status by rememberSaveable(slot.key, slot.status) { mutableStateOf(slot.status) }
    val parsedProgress = progress.toIntOrNull()?.takeIf { it >= 0 }
    val rawChanged = rawEditable && progress != initialProgress
    val rawValid = !rawChanged || (progress.length in 1..32 && progress.matches(Regex("[0-9]+(?:\\.[0-9]+)?")))
    val progressValid = if (slot.integerProgressEditable) parsedProgress != null else rawValid
    val parsedRating = rating.toFloatOrNull()?.takeIf {
        it.isFinite() && it in 0f..10f && (slot.integerProgressEditable || it == slot.rating * 10f || it % 1f == 0f)
    }
    val changed = (if (slot.integerProgressEditable) parsedProgress != slot.progress else rawChanged) ||
        parsedRating != slot.rating * 10f || status != slot.status
    val statusIndices = slot.supportedStatusIndices?.filter { it in statuses.indices } ?: statuses.indices.toList()
    LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items(statusIndices.size) { position ->
            val index = statusIndices[position]
            CompactChoicePill(selected = status == index, onClick = { status = index }, enabled = !busy,
                label = statuses[index],
                position = choicePillPosition(position, statusIndices.size))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = progress, onValueChange = { progress = it },
            enabled = !busy && (slot.integerProgressEditable || rawEditable),
            label = { Text(uiString("details_tracking_progress")) }, singleLine = true,
            placeholder = { if (!slot.integerProgressEditable) Text(uiString("comick_unknown_progress")) },
            keyboardOptions = KeyboardOptions(keyboardType = if (slot.integerProgressEditable) KeyboardType.Number else KeyboardType.Decimal),
            isError = !progressValid, modifier = Modifier.weight(1f).testTag("tracking-progress"),
            shape = RoundedCornerShape(14.dp))
        OutlinedTextField(value = rating, onValueChange = { rating = it }, enabled = !busy,
            label = { Text(uiString("details_tracking_personal_score")) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = parsedRating == null, modifier = Modifier.weight(1f).testTag("tracking-rating"),
            shape = RoundedCornerShape(14.dp))
    }
    if (!slot.integerProgressEditable && slot.rawVolume != null) {
        Text(uiString("comick_volume_value", slot.rawVolume), style = MaterialTheme.typography.bodySmall)
    }
    FilledTonalButton(
        onClick = {
            if (slot.integerProgressEditable) {
                onSave(slot, requireNotNull(parsedProgress), requireNotNull(parsedRating) / 10f, status)
            } else if (onSaveRawProgress != null) {
                onSaveRawProgress(slot, progress.takeIf { rawChanged }, requireNotNull(parsedRating) / 10f, status)
            } else {
                onSave(slot, slot.progress, requireNotNull(parsedRating) / 10f, status)
            }
        },
        enabled = !busy && changed && progressValid && parsedRating != null,
        modifier = Modifier.fillMaxWidth().testTag("tracking-save"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(uiString("save")) }
}
