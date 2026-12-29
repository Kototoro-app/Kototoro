package org.skepsun.kototoro.ios

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.reader.translate.domain.NameReview
import org.skepsun.kototoro.reader.translate.domain.NameReviewLine
import org.skepsun.kototoro.reader.translate.domain.NameReviewPage
import org.skepsun.kototoro.reader.translate.domain.NameReviewStatus
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Swift projects only drawn, fully visible bubbles from the focused, completed rendering. */
class IosReviewLine(val index: Int, val source: String, val shown: String, val edited: Boolean)

class IosReviewCandidate internal constructor(
    val focus: IosReviewLine,
    val term: IosGlossaryTerm,
)

class IosReviewResult internal constructor(
    val status: String,
    val evidence: List<IosReviewLine> = emptyList(),
    val old: String? = null,
    val proposed: String? = null,
)

/** One sheet, owned and closed on the main thread. The model and its cancellable job stay in Swift. */
@OptIn(ExperimentalAtomicApi::class)
class IosNameReview internal constructor(
    revision: String,
    dictionary: BookDictionary,
    source: String,
    target: String,
    lines: List<IosReviewLine>,
    incognito: Boolean,
    pure: Boolean,
    private val changes: Flow<Set<String>>,
    private val unchanged: suspend () -> Boolean,
) {
    private val review = NameReview.prepare(
        NameReviewPage(
            revision, dictionary.bookKey, dictionary, source, target,
            translated = true, focused = true, visible = lines.isNotEmpty(),
            // iOS asks the interface the user set up, which Swift looks for when a check starts.
            incognito = incognito, pure = pure, gemmaReady = true,
            lines = lines.map { NameReviewLine(it.index, it.source, it.shown, displayed = true, edited = it.edited) },
        ),
    )
    val status = review.status.name
    val candidates = review.candidates.map {
        IosReviewCandidate(it.focus.export(), IosGlossaryTerm(it.term.original, it.term.translation))
    }
    private var watcher: Job? = null
    private val closed = AtomicBoolean(false)

    /** Room emits once on subscription too, covering a change while opening the sheet. */
    fun observeGlossary(invalidated: () -> Unit) {
        if (closed.load() || watcher != null) return
        watcher = CoroutineScope(Dispatchers.Main).launch {
            changes.map { unchanged() }.catch { emit(false) }.first { !it }
            if (!closed.exchange(true)) invalidated()
        }
    }

    fun close() {
        closed.store(true)
        watcher?.cancel()
        watcher = null
    }

    @Throws(Exception::class)
    suspend fun check(index: Int, model: IosLanguageModel): IosReviewResult {
        fun stale() = IosReviewResult(NameReviewStatus.STALE.name)
        if (closed.load() || !unchanged()) return stale()
        val result = review.review(index, { review.revision.takeUnless { closed.load() } }) { model.ask(it) }
        if (!unchanged() || closed.load()) return stale()
        return IosReviewResult(result.status.name, result.evidence.map { it.export() }, result.old, result.proposed)
    }

    private fun NameReviewLine.export() = IosReviewLine(index, source, shown, edited)
}
