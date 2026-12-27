package org.skepsun.kototoro.reader.translate.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryPolicy

/** [index] is the original block index, independent of reading order and repeated text. */
data class NameReviewLine(
    val index: Int,
    val source: String,
    val shown: String,
    val displayed: Boolean,
    val edited: Boolean,
) {
    override fun toString() = "NameReviewLine(index=$index)"
}

/**
 * The host projects just the focused page in reading order, never translation history or a prefetch queue.
 * [NameReviewLine.displayed] on each line requires actual display on this page. When uncertain, omit the line.
 * [revision] must change on navigation (including return), edits, rendering, settings, model or glossary changes.
 * [dictionary] is the book's own dictionary including exclusions, without global or preset additions.
 * [gemmaReady] requires the selected, installed local Gemma 4 E2B runtime.
 */
data class NameReviewPage(
    val revision: String,
    val bookKey: String,
    val dictionary: BookDictionary,
    val sourceLang: String,
    val targetLang: String,
    val translated: Boolean,
    val focused: Boolean,
    val visible: Boolean,
    val incognito: Boolean,
    val pure: Boolean,
    val gemmaReady: Boolean,
    val lines: List<NameReviewLine>,
) {
    override fun toString() = "NameReviewPage(lines=${lines.size})"
}

enum class NameReviewStatus {
    NOT_READY, NO_CANDIDATES, READY, KEEP, PREVIEW, INSUFFICIENT_EVIDENCE, ERROR, STALE,
}

class NameReviewCandidate internal constructor(
    val focus: NameReviewLine,
    val term: DictPair,
    internal val before: List<NameReviewLine>,
    /** Other glossary names of this line that are already translated as the book wants. */
    internal val satisfied: List<DictPair>,
)

class NameReviewResult internal constructor(
    val revision: String,
    val status: NameReviewStatus,
    val evidence: List<NameReviewLine> = emptyList(),
    val old: String? = null,
    val proposed: String? = null,
)

/** A read-only snapshot. Only the selected candidate can be sent to the local text model. */
class NameReview private constructor(
    val revision: String,
    val status: NameReviewStatus,
    val candidates: List<NameReviewCandidate> = emptyList(),
) {
    private val inference = Mutex()

    /**
     * [currentRevision] returns null when dismissed or superseded. Check the revision and selection again
     * when publishing the result on the UI thread. Cancel the job on dismissal or selection change.
     * [ask] runs once on the existing local engine, with [MAX_OUTPUT_TOKENS] and no retries or tools.
     */
    suspend fun review(
        index: Int,
        currentRevision: () -> String?,
        ask: suspend (prompt: String) -> String,
    ): NameReviewResult {
        fun result(status: NameReviewStatus) = NameReviewResult(revision, status)
        currentCoroutineContext().ensureActive()
        if (status != NameReviewStatus.READY) return result(status)
        val candidate = candidates.getOrNull(index) ?: return result(NameReviewStatus.STALE)
        if (currentRevision() != revision) return result(NameReviewStatus.STALE)
        val request = NameReviewPrompt.build(candidate) ?: return result(NameReviewStatus.INSUFFICIENT_EVIDENCE)
        // Do not queue a double tap behind the current inference.
        if (!inference.tryLock()) return result(NameReviewStatus.STALE)
        val answer = try {
            ask(request.prompt)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            inference.unlock()
        }
        currentCoroutineContext().ensureActive()
        if (currentRevision() != revision) return result(NameReviewStatus.STALE)
        if (answer == null) return result(NameReviewStatus.ERROR)
        return request.validate(revision, answer)
    }

    companion object {
        const val MAX_OUTPUT_TOKENS = 128

        fun prepare(page: NameReviewPage): NameReview {
            fun unavailable() = NameReview(page.revision, NameReviewStatus.NOT_READY)
            if (page.pure || page.incognito || !page.gemmaReady || !page.translated || !page.focused || !page.visible ||
                page.revision.isBlank() || page.bookKey.isBlank() || page.dictionary.bookKey != page.bookKey ||
                page.sourceLang.tag() !in setOf("ja", "ja-jp") || page.targetLang.tag() !in simplifiedChinese ||
                page.lines.none(NameReviewLine::displayed)
            ) return unavailable()

            val pairs = page.dictionary.pairs
            val excluded = pairs.filter(DictPair::excluded).mapTo(hashSetOf()) { it.original.trim().lowercase() }
            val terms = pairs.filter { it.excluded || it.original.trim().lowercase() !in excluded }
            if (terms.none { !it.excluded && it.original.isNotBlank() && it.translation.isNotBlank() }) {
                return unavailable()
            }

            val candidates = mutableListOf<NameReviewCandidate>()
            val before = ArrayDeque<NameReviewLine>()
            val indices = hashSetOf<Int>()
            for (line in page.lines) {
                if (line.index < 0 || !indices.add(line.index)) return unavailable()
                if (!line.displayed || line.edited || line.source.isBlank() || line.shown.isBlank()) continue
                val matches = TranslationDictionaryPolicy.relevantMatches(line.source, terms).distinct()
                val term = conflict(line, matches)
                if (term != null) candidates += NameReviewCandidate(line, term, before.toList(), matches - term)
                if (before.size == 2) before.removeFirst()
                before.addLast(line)
            }
            val status = if (candidates.isEmpty()) NameReviewStatus.NO_CANDIDATES else NameReviewStatus.READY
            return NameReview(page.revision, status, candidates)
        }

        private val simplifiedChinese = setOf("zh", "zh-cn", "zh-hans", "zh-hans-cn", "zh-sg", "zh-hans-sg")

        private fun String.tag() = trim().lowercase().replace('_', '-')

        private fun conflict(line: NameReviewLine, matches: List<DictPair>): DictPair? {
            val conflict = matches.singleOrNull { !line.shown.contains(it.translation, ignoreCase = true) }
                ?: return null
            val source = line.source.lowercase()
            val name = conflict.original.lowercase()
            val start = source.indexOf(name)
            if (start < 0 || start != source.lastIndexOf(name)) return null
            // A satisfied term can still overlap the conflict. Never infer which one the author intended.
            for (other in matches) {
                if (other == conflict) continue
                val key = other.original.lowercase()
                val offset = source.indexOf(key, (start - key.length + 1).coerceAtLeast(0))
                if (offset in 0 until start + name.length) return null
            }
            return conflict
        }
    }
}
