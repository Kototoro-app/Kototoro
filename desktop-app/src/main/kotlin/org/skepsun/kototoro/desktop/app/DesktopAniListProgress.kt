package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason

@Composable
internal fun DesktopAniListProgress(controller: DesktopController, workId: Long, branch: String?, episodes: Boolean) {
    // Disposing this key also cancels any comparison when the user switches work or chapter branch.
    key(workId, branch, episodes) {
        val account = controller.aniListAccount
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
                            val comparison = account.compareProgress(database, workId, branch, episodes)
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
            ) { Text(desktopText(if (busy) "tracker.progress.busy" else "tracker.progress.compare")) }
            val message = when {
                credentials.name == null -> desktopText("tracker.progress.signIn")
                failed -> desktopText("tracker.progress.failed")
                else -> result?.let { progress ->
                    when (progress) {
                        is AniListSyncResult.InSync -> desktopText((if (episodes) "tracker.episodes.same" else "tracker.progress.same"), progress.progress)
                        is AniListSyncResult.Advanced -> desktopText(
                            if (progress.direction == TrackingProgressDirection.TO_LOCAL)
                                (if (episodes) "tracker.episodes.imported" else "tracker.progress.imported") else (if (episodes) "tracker.episodes.uploaded" else "tracker.progress.uploaded"), progress.progress,
                        )
                        AniListSyncResult.Stale -> desktopText("tracker.progress.stale")
                        is AniListSyncResult.Held -> desktopText(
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
                title = { Text(desktopText("tracker.progress.confirmTitle")) },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(desktopText((if (episodes) "tracker.episodes.counts" else "tracker.progress.counts"), local, remote))
                    Text(desktopText(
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
                }) { Text(desktopText("tracker.progress.apply")) } },
                dismissButton = { TextButton({ review = null }) { Text(desktopText("common.cancel")) } },
            )
        }
    }
}
