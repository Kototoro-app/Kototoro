package org.skepsun.kototoro.reader.translate.domain

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings

internal fun nameReviewAllowed(incognito: Boolean?) = !EditionProfile.isPure && incognito == false

/** Visible fraction of the decoded image in original page coordinates. Each placement has its own identity. */
internal class ReviewFrame(
    val pageKey: Long,
    val uri: Uri,
    val stamp: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

internal fun EditableTranslationPage.visibleLines(frame: ReviewFrame): List<NameReviewLine> {
    val page = drawn ?: return emptyList()
    if (page.width <= 0 || page.height <= 0) return emptyList()
    val visible = inputs.indices.filter { index ->
        val box = page.bounds[index] ?: return@filter false
        !box.isEmpty && box.left >= frame.left * page.width && box.top >= frame.top * page.height &&
            box.right <= frame.right * page.width && box.bottom <= frame.bottom * page.height
    }
    return orderOcrRows(
        visible, sourceLang,
        { inputs[it].rect.centerX() }, { inputs[it].rect.centerY() }, { inputs[it].rect.height() },
    ).map { index ->
        val source = inputs[index].sourceText
        NameReviewLine(
            index, source, (corrections[index] ?: machineTranslations[source]).orEmpty().trim(),
            displayed = true, edited = index in corrections,
        )
    }
}

/** Scoped to one open reader panel. No page state lock is held across model or Room calls. */
internal class ReaderNameReview(
    val review: NameReview,
    private val engine: OnnxReaderTranslationEngine,
    private val settings: AppSettings,
    private val renders: Flow<Long>,
    private val repository: TranslationDictionaryRepository,
    private val dictionary: BookDictionary,
    private val current: () -> Boolean,
    private val sameImage: () -> Boolean,
) {
    suspend fun awaitInvalidation() {
        merge(
            settings.observe(
                AppSettings.KEY_ACTIVE_SPACE, AppSettings.KEY_READER_TRANSLATION_ENABLED,
                AppSettings.KEY_READER_TRANSLATION_SHOW_TRANSLATED, AppSettings.KEY_READER_TRANSLATION_MODE,
                AppSettings.KEY_READER_TRANSLATION_ONNX_MODEL_ID, AppSettings.KEY_READER_TRANSLATION_SOURCE_LANG,
                AppSettings.KEY_READER_TRANSLATION_TARGET_LANG,
            ).drop(1),
            repository.observeBook(dictionary.bookKey).filter { it != dictionary },
            renders.filter { !current() },
        ).first()
    }

    private suspend fun valid() = current() && engine.canReviewNames() && sameImage() &&
        repository.get(dictionary.bookKey) == dictionary && current()

    suspend fun check(index: Int): NameReviewResult? = withContext(Dispatchers.IO) {
        if (!valid()) return@withContext null
        val result = review.review(index, { review.revision.takeIf { current() } }) { prompt ->
            engine.reviewName(prompt, ::valid)
        }
        result.takeIf { it.status != NameReviewStatus.STALE && valid() }
    }
}
