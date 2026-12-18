package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.library.AniListSyncResult
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason

@Composable
internal fun DesktopTrackerProgressSection(controller: DesktopController, content: SourceContent, branch: String?) {
    val accounts = controller.progressTrackerAccounts.filter {
        org.skepsun.kototoro.tracking.discovery.supportsTrackerProgress(it.site.id, content.source.contentType)
    }
    if (accounts.isEmpty()) return
    var selected by remember(content.id) { mutableStateOf(controller.aniListAccount.site) }
    val account = accounts.firstOrNull { it.site == selected } ?: accounts.first()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            accounts.forEach { option ->
                FilterChip(selected = option.site == selected, onClick = { selected = option.site },
                    label = { Text(option.site.title) })
            }
        }
        DesktopAniListProgress(controller, content.id, branch, content.source.contentType == "VIDEO", account, content.source.contentType)
        DesktopAniListBinding(controller, content, account)
    }
}

@Composable
internal fun DesktopAniListProgress(controller: DesktopController, workId: Long, branch: String?, episodes: Boolean,
    account: DesktopAniListAccount = controller.aniListAccount,
    kind: String = if (episodes) "VIDEO" else "MANGA",
) {
    val enabled by controller.trackerProgressSettings.enabled.collectAsState()
    if (!enabled) return

    // Disposing this also cancels work when the user opts out, switches work, or changes branch.
    key(workId, branch, kind, account.site) {
        val credentials by account.ui.collectAsState()
        val database = controller.session.storage.database
        val scope = rememberCoroutineScope()
        LaunchedEffect(account) { account.restore() }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var review by remember { mutableStateOf<DesktopAniListAccount.ProgressReview?>(null) }
        var result by remember { mutableStateOf<AniListSyncResult?>(null) }
        LaunchedEffect(credentials.name) {
            if (credentials.name == null) {
                review = null
                result = null
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = {
                    busy = true
                    failed = false
                    result = null
                    scope.launch {
                        try {
                            val comparison = account.compareProgress(database, workId, branch, episodes, kind)
                            if ((comparison.result as? AniListSyncResult.Held)?.proposal != null) review = comparison
                            else result = comparison.result
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = credentials.name != null && !credentials.busy && !busy && review == null,
                modifier = Modifier.testTag("details-anilist-progress"),
            ) { Text(account.text(if (busy) "tracker.progress.busy" else "tracker.progress.compare")) }
            val message = when {
                credentials.name == null -> account.text("tracker.progress.signIn")
                failed -> account.text("tracker.progress.failed")
                else -> result?.let { progress ->
                    when (progress) {
                        is AniListSyncResult.InSync -> account.text((if (episodes) "tracker.episodes.same" else "tracker.progress.same"), progress.progress)
                        is AniListSyncResult.Advanced -> account.text(
                            if (progress.direction == TrackingProgressDirection.TO_LOCAL)
                                (if (episodes) "tracker.episodes.imported" else "tracker.progress.imported") else (if (episodes) "tracker.episodes.uploaded" else "tracker.progress.uploaded"), progress.progress,
                        )
                        AniListSyncResult.Stale -> account.text("tracker.progress.stale")
                        is AniListSyncResult.Held -> account.text(
                            if (progress.reason == TrackingProgressHoldReason.PROGRESS_REDUCED)
                                "tracker.progress.reduced" else (if (episodes) "tracker.episodes.unavailable" else "tracker.progress.unavailable"),
                        )
                    }
                }
            }
            if (message != null) Text(message, style = MaterialTheme.typography.bodySmall)
        }
        val pending = review
        val observation = pending?.result as? AniListSyncResult.Held
        val proposal = observation?.proposal
        val local = observation?.observed?.local
        val remote = observation?.observed?.remote
        if (pending != null && proposal != null && local != null && remote != null && credentials.name != null) {
            AlertDialog(
                onDismissRequest = { review = null },
                title = { Text(account.text("tracker.progress.confirmTitle")) },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(account.text((if (episodes) "tracker.episodes.counts" else "tracker.progress.counts"), local, remote))
                    Text(account.text(
                        if (proposal.direction == TrackingProgressDirection.TO_LOCAL)
                            (if (episodes) "tracker.episodes.confirmImport" else "tracker.progress.confirmImport") else (if (episodes) "tracker.episodes.confirmUpload" else "tracker.progress.confirmUpload"), proposal.target,
                    ))
                } },
                confirmButton = { TextButton({
                    review = null
                    busy = true
                    failed = false
                    scope.launch {
                        try {
                            result = account.confirmProgress(database, pending)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(account.text("tracker.progress.apply")) } },
                dismissButton = { TextButton({ review = null }) { Text(account.text("common.cancel")) } },
            )
        }
    }
}
