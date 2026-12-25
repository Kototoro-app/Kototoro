package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.library.SourceTracking
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.TrackingPage
import org.skepsun.kototoro.tracking.domain.encodeTrackerTitles
import org.skepsun.kototoro.tracking.domain.trackingDisplayTitle

/** Public title search is independent of login and integer-progress synchronization. */
@Composable
internal fun DesktopComicKBinding(controller: DesktopController, content: SourceContent) {
    val site = PublicTrackingSite.COMICK
    val kind = content.source.contentType
    if (!site.supports(kind)) return
    val account = controller.comickAccount
    val language by controller.trackerProgressSettings.titleLanguage.collectAsState()
    val appLocale by DesktopStrings.tag
    key(content.id, content.source.name, content.url, kind) {
        val database = controller.session.storage.database
        val dao = database.getTrackingSiteDao()
        val scope = rememberCoroutineScope()
        val accountState by account.ui.collectAsState()
        var loaded by remember { mutableStateOf(false) }
        var linkedId by remember { mutableStateOf<Long?>(null) }
        var linkedItem by remember { mutableStateOf<TrackingSiteItemEntity?>(null) }
        var open by remember { mutableStateOf(false) }
        var input by remember { mutableStateOf(content.title) }
        var submittedQuery by remember { mutableStateOf("") }
        var pageIndex by remember { mutableIntStateOf(1) }
        var results by remember { mutableStateOf<TrackingPage?>(null) }
        var candidate by remember { mutableStateOf<TrackingMetadata?>(null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var refreshBusy by remember { mutableStateOf(false) }
        var entryError by remember { mutableStateOf(false) }
        var observation by remember { mutableStateOf<DesktopComicKAccount.Observation?>(null) }
        var editOpen by remember { mutableStateOf(false) }
        var unlinkDialog by remember { mutableStateOf(false) }

        suspend fun reloadLink() {
            val link = dao.findLinksByManga(site.id, content.id).firstOrNull()
            linkedId = link?.remoteId
            linkedItem = link?.let { dao.findItem(site.id, it.remoteId) }
            loaded = true
        }

        LaunchedEffect(database) { reloadLink(); account.restore() }
        LaunchedEffect(accountState.epoch, linkedId) {
            observation = null
            entryError = false
            editOpen = false
        }

        fun search(query: String, page: Int) {
            busy = true
            error = null
            candidate = null
            scope.launch {
                try {
                    val found = account.search(query, kind, page)
                    results = found.copy(items = found.items.filter { it.service == site.id && it.mediaKind == kind })
                    submittedQuery = query
                    pageIndex = page
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    error = "tracker.comick.searchFailed"
                } finally {
                    busy = false
                }
            }
        }

        fun dismiss() {
            if (busy) return
            open = false
            candidate = null
            results = null
            error = null
            input = content.title
            submittedQuery = ""
            pageIndex = 1
        }

        if (loaded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (linkedId == null) {
                    OutlinedButton(
                        onClick = { open = true },
                        modifier = Modifier.testTag("details-comick-link"),
                        enabled = !busy,
                    ) { Text(desktopText("tracker.comick.link")) }
                } else {
                    Text(desktopText("tracker.comick.linked", linkedItem?.title ?: "ComicK"), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val id = linkedId ?: return@OutlinedButton
                                refreshBusy = true
                                entryError = false
                                observation = null
                                scope.launch {
                                    try {
                                        observation = account.observe(id, kind)
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (_: Exception) {
                                        entryError = true
                                    } finally {
                                        refreshBusy = false
                                    }
                                }
                            },
                            enabled = accountState.name != null && !accountState.busy && !refreshBusy && !busy,
                            modifier = Modifier.testTag("details-comick-read"),
                        ) { Text(desktopText(if (refreshBusy) "tracker.progress.busy" else "tracker.comick.readProgress")) }
                        TextButton(onClick = { unlinkDialog = true }, enabled = !refreshBusy && !busy) {
                            Text(desktopText("tracker.comick.unlink"))
                        }
                    }
                    val currentObservation = observation?.takeIf { it.epoch == accountState.epoch }
                    val observed = currentObservation?.entry
                    when {
                        accountState.name == null -> Text(desktopText("tracker.comick.signIn"), style = MaterialTheme.typography.bodySmall)
                        entryError -> Text(desktopText("tracker.comick.readFailed"), color = MaterialTheme.colorScheme.error)
                        currentObservation != null && observed == null -> Text(desktopText("tracker.comick.noEntry"), style = MaterialTheme.typography.bodySmall)
                        observed != null -> {
                            // These are exact remote values, not the legacy integer fallback. A null stays unknown.
                            val unknown = desktopText("tracker.comick.unknown")
                            Text(desktopText("tracker.comick.remoteProgress", observed.rawProgress ?: unknown),
                                style = MaterialTheme.typography.bodySmall)
                            observed.rawVolume?.let { Text(desktopText("tracker.comick.remoteVolume", it), style = MaterialTheme.typography.bodySmall) }
                            Text(desktopText("tracker.comick.remoteStatus", deskComicKStatus(observed.status)),
                                style = MaterialTheme.typography.bodySmall)
                            Text(desktopText("tracker.comick.remoteRating", observed.score.takeIf { it > 0 }?.toString() ?: unknown),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (currentObservation != null && accountState.name != null) {
                        if (accountState.canWrite) {
                            OutlinedButton(onClick = { editOpen = true }, enabled = !busy && !refreshBusy && !accountState.busy,
                                modifier = Modifier.testTag("details-comick-edit")) {
                                Text(desktopText(if (observed == null) "tracker.comick.addRemote" else "tracker.comick.edit"))
                            }
                        } else {
                            Text(desktopText("tracker.comick.writePermission"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!open) error?.let { Text(desktopText(it), color = MaterialTheme.colorScheme.error) }
                }
                Text(desktopText("tracker.comick.readOnly"), style = MaterialTheme.typography.bodySmall)
            }
        }

        if (open) {
            val selected = candidate
            AlertDialog(
                onDismissRequest = { dismiss() },
                title = { Text(desktopText(if (selected == null) "tracker.comick.link" else "tracker.comick.confirm")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (selected == null) {
                            OutlinedTextField(
                                value = input, onValueChange = { input = it.take(320); results = null; error = null },
                                enabled = !busy,
                                singleLine = true,
                                label = { Text(desktopText("tracker.comick.searchTitle")) },
                                modifier = Modifier.fillMaxWidth().testTag("comick-title-query"),
                            )
                            val found = results
                            if (found != null) {
                                if (found.items.isEmpty()) Text(desktopText("tracker.comick.noResults"))
                                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    found.items.forEach { item ->
                                        OutlinedButton(
                                            onClick = { candidate = item; error = null },
                                            enabled = !busy,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(trackingDisplayTitle(item.title, item.titleVariants, language.key, appLocale) +
                                                (item.year?.let { " ($it)" } ?: ""))
                                        }
                                    }
                                }
                                Row {
                                    TextButton(onClick = { search(submittedQuery, pageIndex - 1) }, enabled = pageIndex > 1 && !busy) {
                                        Text(desktopText("tracker.comick.previous"))
                                    }
                                    TextButton(onClick = { search(submittedQuery, pageIndex + 1) }, enabled = found.hasMore && !busy) {
                                        Text(desktopText("tracker.comick.next"))
                                    }
                                }
                            }
                        } else {
                            Text(trackingDisplayTitle(selected.title, selected.titleVariants, language.key, appLocale),
                                style = MaterialTheme.typography.titleMedium)
                            Text(desktopText("tracker.comick.localWork", content.title))
                            Text(desktopText("tracker.link.localOnly"))
                            TextButton(onClick = { candidate = null }, enabled = !busy) { Text(desktopText("tracker.comick.otherResult")) }
                        }
                        error?.let { Text(desktopText(it), color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !busy && (selected != null || input.isNotBlank()),
                        onClick = {
                            if (selected == null) {
                                search(input.trim(), 1)
                            } else {
                                busy = true
                                error = null
                                scope.launch {
                                    var done = false
                                    try {
                                        require(selected.service == site.id && selected.mediaKind == kind)
                                        done = SourceTracking(database).bindIfUnbound(content, selected.comickLinkEntity())
                                        reloadLink()
                                        if (!done) error = "tracker.comick.alreadyLinked"
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (_: Exception) {
                                        error = "tracker.comick.saveFailed"
                                    } finally {
                                        busy = false
                                    }
                                    if (done) dismiss()
                                }
                            }
                        },
                    ) { Text(desktopText(when {
                        busy -> "tracker.progress.busy"
                        selected == null -> "tracker.comick.search"
                        else -> "tracker.link.apply"
                    })) }
                },
                dismissButton = { TextButton({ dismiss() }, enabled = !busy) { Text(desktopText("common.cancel")) } },
            )
        }
        val pendingEdit = observation?.takeIf { it.epoch == accountState.epoch }
        if (editOpen && pendingEdit != null && accountState.canWrite && accountState.name != null) {
            DesktopComicKEditDialog(pendingEdit,
                onDismiss = { editOpen = false },
                onConfirm = { edit ->
                    // Confirming edits is the only code path that writes to ComicK.
                    editOpen = false
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            observation = account.edit(pendingEdit, edit)
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (_: Exception) {
                            observation = null
                            error = "tracker.comick.editFailed"
                        } finally {
                            busy = false
                        }
                    }
                },
            )
        }
        if (unlinkDialog) {
            AlertDialog(
                onDismissRequest = { unlinkDialog = false },
                title = { Text(desktopText("tracker.comick.unlink")) },
                text = { Text(desktopText("tracker.comick.unlinkHint")) },
                confirmButton = {
                    TextButton(onClick = {
                        unlinkDialog = false
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                SourceTracking(database).unbind(content, site.id)
                                reloadLink()
                            } catch (failure: CancellationException) {
                                throw failure
                            } catch (_: Exception) {
                                error = "tracker.comick.saveFailed"
                            } finally {
                                busy = false
                            }
                        }
                    }) { Text(desktopText("tracker.comick.unlink")) }
                },
                dismissButton = { TextButton(onClick = { unlinkDialog = false }) { Text(desktopText("common.cancel")) } },
            )
        }
    }
}

internal fun TrackingMetadata.comickLinkEntity(): TrackingSiteItemEntity {
    require(service == PublicTrackingSite.COMICK.id && !rawHid.isNullOrBlank())
    val now = System.currentTimeMillis()
    return TrackingSiteItemEntity(
        service = service, remoteId = remoteId, remoteHid = rawHid, title = title,
        altTitles = null, titleVariantsJson = encodeTrackerTitles(titleVariants),
        primaryTitle = null, secondaryTitle = null, rating = score, scoreMax = scoreMax,
        rank = null, summary = null, progressText = null, updatedAtText = null, tags = null,
        year = year, authors = null, coverUrl = coverUrl, totalEpisodes = totalChapters,
        publishDate = releaseDate, siteUrl = url, cachedAt = now, updatedAt = now,
    )
}

private val comickStatuses = listOf("PLANNED", "READING", "COMPLETED", "ON_HOLD", "DROPPED")

private fun deskComicKStatus(status: String) =
    if (status in comickStatuses) desktopText("tracker.comick.status.$status") else status

private val comicKDecimal = Regex("[0-9]+(?:\\.[0-9]+)?")

/** The fields start blank: an unselected field is not sent, including a hidden unknown progress or decimal rating. */
@Composable
private fun DesktopComicKEditDialog(
    observed: DesktopComicKAccount.Observation,
    onDismiss: () -> Unit,
    onConfirm: (DesktopComicKAccount.Edit) -> Unit,
) {
    val entry = observed.entry
    var status by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var volume by remember { mutableStateOf("") }
    var rating by remember { mutableStateOf("") }
    var clearRating by remember { mutableStateOf(false) }
    val score = if (clearRating) 0f else rating.toIntOrNull()?.takeIf { it in 1..10 }?.toFloat()
    val valid = (entry != null || status != null) &&
        (status != null || score != null || progress.isNotBlank()) &&
        (progress.isBlank() || comicKDecimal.matches(progress)) &&
        (volume.isBlank() || (progress.isNotBlank() && comicKDecimal.matches(volume))) &&
        (rating.isBlank() || score != null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(desktopText(if (entry == null) "tracker.comick.addRemote" else "tracker.comick.edit")) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(desktopText("tracker.comick.editHint"))
                Box {
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(status?.let(::deskComicKStatus) ?: desktopText(
                            if (entry == null) "tracker.comick.selectStatus" else "tracker.comick.keepStatus",
                        ))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (entry != null) DropdownMenuItem(text = { Text(desktopText("tracker.comick.keepStatus")) },
                            onClick = { status = null; menu = false })
                        comickStatuses.forEach { option ->
                            DropdownMenuItem(text = { Text(deskComicKStatus(option)) }, onClick = { status = option; menu = false })
                        }
                    }
                }
                OutlinedTextField(
                    value = progress, onValueChange = { progress = it.take(48).trim() },
                    label = { Text(desktopText("tracker.comick.setProgress")) },
                    placeholder = { Text(entry?.rawProgress ?: desktopText("tracker.comick.unknown")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("comick-edit-progress"),
                )
                if (observed.kind == "MANGA") {
                    OutlinedTextField(
                        value = volume, onValueChange = { volume = it.take(48).trim() },
                        label = { Text(desktopText("tracker.comick.setVolume")) },
                        placeholder = { Text(entry?.rawVolume ?: desktopText("tracker.comick.unknown")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("comick-edit-volume"),
                    )
                }
                OutlinedTextField(
                    value = rating, onValueChange = { rating = it.take(2).trim() },
                    label = { Text(desktopText("tracker.comick.setRating")) },
                    placeholder = { Text(entry?.score?.takeIf { it > 0 }?.toString() ?: desktopText("tracker.comick.unknown")) },
                    singleLine = true, enabled = !clearRating,
                    modifier = Modifier.fillMaxWidth().testTag("comick-edit-rating"),
                )
                if (entry != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = clearRating, onCheckedChange = { clearRating = it; if (it) rating = "" })
                    Text(desktopText("tracker.comick.clearRating"))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onConfirm(DesktopComicKAccount.Edit(status = status, score = score,
                    progress = progress.takeIf(String::isNotBlank), volume = volume.takeIf(String::isNotBlank)))
            }) { Text(desktopText("tracker.comick.applyRemote")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(desktopText("common.cancel")) } },
    )
}
