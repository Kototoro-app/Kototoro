package org.skepsun.kototoro.reader.translate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.reader.translate.domain.NameReview
import org.skepsun.kototoro.reader.translate.domain.NameReviewCandidate
import org.skepsun.kototoro.reader.translate.domain.NameReviewResult
import org.skepsun.kototoro.reader.translate.domain.NameReviewStatus

/** Main-thread state for one open snapshot. Nothing is saved across reader sessions. */
internal class NameReviewInteraction(private val review: NameReview?) {
    var index by mutableStateOf(0)
        private set
    var result by mutableStateOf<NameReviewResult?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var cancelled by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var request = 0L
    private var job: Job? = null

    fun select(next: Int) {
        if (review?.candidates?.getOrNull(next) == null || index == next) return
        cancel()
        index = next
        cancelled = false
    }

    fun cancel() {
        request++
        job?.cancel()
        running = false
        cancelled = true
        failed = false
        result = null
    }

    fun start(scope: CoroutineScope, check: suspend (Int) -> NameReviewResult?, close: () -> Unit) {
        if (running || review?.candidates?.getOrNull(index) == null) return
        val selected = index
        val id = ++request
        val previous = job
        running = true
        failed = false
        cancelled = false
        job = scope.launch {
            try {
                previous?.join()
                val reply = check(selected)
                ensureActive()
                if (id != request || index != selected) return@launch
                if (reply == null || reply.revision != review.revision || reply.status == NameReviewStatus.STALE) {
                    close()
                } else {
                    result = reply
                }
            } catch (stop: CancellationException) {
                if (request == id) cancelled = true
                throw stop
            } catch (_: Exception) {
                if (request == id) failed = true
            } finally {
                if (request == id) running = false
            }
        }
    }
}

@Composable
fun NameReviewDialog(
    pageNumber: Int?,
    review: NameReview?,
    status: NameReviewStatus?,
    check: suspend (Int) -> NameReviewResult?,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val interaction = remember(review) { NameReviewInteraction(review) }
    DisposableEffect(interaction) { onDispose { interaction.cancel() } }
    val close = { interaction.cancel(); onClose() }
    val candidates = review?.candidates.orEmpty()
    val index = interaction.index
    val candidate = candidates.getOrNull(index)
    val result = interaction.result
    val current = if (interaction.failed) NameReviewStatus.ERROR else result?.status ?: status
    AlertDialog(
        onDismissRequest = close,
        title = { Text(uiString("name_review_title")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (candidate != null) {
                    Text(uiString("name_review_position", pageNumber ?: 1, index + 1, candidates.size))
                    if (candidates.size > 1) {
                        FlowRow {
                            TvTextButton(onClick = { interaction.select(index - 1) }, enabled = index > 0) {
                                Text(uiString("name_review_previous"))
                            }
                            TvTextButton(onClick = { interaction.select(index + 1) }, enabled = index < candidates.lastIndex) {
                                Text(uiString("name_review_next"))
                            }
                        }
                    }
                    NameReviewCard(candidate, result)
                }
                when {
                    interaction.running || current == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    interaction.cancelled -> Text(uiString("name_review_cancelled"))
                    current == NameReviewStatus.NOT_READY -> Text(uiString("name_review_unavailable"))
                    current == NameReviewStatus.NO_CANDIDATES -> Text(uiString("name_review_none"))
                    current == NameReviewStatus.KEEP -> Text(uiString("name_review_keep"))
                    current == NameReviewStatus.INSUFFICIENT_EVIDENCE -> Text(uiString("name_review_unknown"))
                    current == NameReviewStatus.ERROR -> Text(uiString("name_review_error"))
                    else -> Text(uiString("name_review_read_only"))
                }
            }
        },
        confirmButton = {
            when {
                interaction.running -> TvTextButton(onClick = interaction::cancel) { Text(uiString("cancel")) }
                candidate != null && (current == NameReviewStatus.READY || current == NameReviewStatus.ERROR) ->
                    TvTextButton(onClick = { interaction.start(scope, check, close) }) {
                        Text(uiString("name_review_check"))
                    }
                current == NameReviewStatus.PREVIEW -> TvTextButton(onClick = close) {
                    Text(uiString("name_review_keep"))
                }
            }
        },
        dismissButton = { TvTextButton(onClick = close) { Text(uiString("close")) } },
    )
}

@Composable
private fun NameReviewCard(candidate: NameReviewCandidate, result: NameReviewResult?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val term = candidate.term
            Text(uiString("name_review_term", term.original, term.translation), style = MaterialTheme.typography.labelLarge)
            Text(uiString("name_review_source"), style = MaterialTheme.typography.labelMedium)
            Text(candidate.focus.source)
            Text(uiString("name_review_shown"), style = MaterialTheme.typography.labelMedium)
            val shown = candidate.focus.shown
            val old = result?.old
            val start = old?.let { shown.indexOf(it) } ?: -1
            Text(buildAnnotatedString {
                append(shown)
                if (old != null && start >= 0) {
                    addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, start + old.length)
                }
            })
            result?.proposed?.let { proposed ->
                Text(uiString("name_review_proposed"), style = MaterialTheme.typography.labelMedium)
                Text(buildAnnotatedString {
                    append(proposed)
                    if (start >= 0) {
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + term.translation.length)
                    }
                })
            }
            if (!result?.evidence.isNullOrEmpty()) {
                Text(uiString("name_review_evidence"), style = MaterialTheme.typography.labelMedium)
                result.evidence.forEach { line -> Text(uiString("name_review_quote", line.index + 1, line.source)) }
            }
        }
    }
}
