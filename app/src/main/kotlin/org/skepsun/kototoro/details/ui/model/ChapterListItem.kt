package org.skepsun.kototoro.details.ui.model

import android.content.res.Resources
import android.text.format.DateUtils
import org.jsoup.internal.StringUtil.StringJoiner
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.core.ui.chapters.chapterMatchesQuery
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.parsers.model.ContentChapter
import kotlin.experimental.and

data class ChapterListItem(
    val chapter: ContentChapter,
    val flags: Byte,
    /** A background translation of this chapter already finished for the current language pair. */
    val isTranslated: Boolean = false,
    val isTranslationStale: Boolean = false,
    /** Fraction of the chapter already translated; null when no translation has started. */
    val translationProgress: Float? = null,
    val isDimmed: Boolean = (flags and FLAG_UNREAD) == 0.toByte(),
    /** Used for local stats only. Keep the original chapter URL for playback and downloads. */
    val videoStatsUri: String? = null,
) : ListModel {

    private var cachedTitle: String? = null

    var description: String? = null
        private set
        get() {
            if (field != null) return field
            field = buildDescription()
            return field
        }

    var uploadDate: CharSequence? = null
        private set
        get() {
            if (field != null) return field
            if (chapter.uploadDate == 0L) return null
            field = DateUtils.getRelativeTimeSpanString(
                chapter.uploadDate,
                System.currentTimeMillis(),
                DateUtils.DAY_IN_MILLIS,
            )
            return field
        }

    val isCurrent: Boolean
        get() = hasFlag(FLAG_CURRENT)

    val isUnread: Boolean
        get() = hasFlag(FLAG_UNREAD)

    val isDownloaded: Boolean
        get() = hasFlag(FLAG_DOWNLOADED)

    val isBookmarked: Boolean
        get() = hasFlag(FLAG_BOOKMARKED)

    val isNew: Boolean
        get() = hasFlag(FLAG_NEW)

    val isGrid: Boolean
        get() = hasFlag(FLAG_GRID)

    operator fun contains(query: String): Boolean = with(chapter) {
        chapterMatchesQuery(query, title, numberString(), volumeString())
    }

    fun getTitle(resources: Resources): String {
        cachedTitle?.let {
            return it
        }
        return chapter.getLocalizedTitle(resources).also {
            cachedTitle = it
        }
    }

    /** Only omit the row label when it names the very same branch as the visible filter chip. */
    internal fun descriptionForFilter(activeBranch: String?): String? =
        if (activeBranch != null && chapter.branch == activeBranch &&
            (chapter.scanlator?.takeIf(String::isNotBlank) ?: chapter.branch) == activeBranch
        ) buildDescription(includeGroup = false) else description

    private fun buildDescription(includeGroup: Boolean = true): String {
        val joiner = StringJoiner(" • ")
        chapter.numberString()?.let {
            joiner.add("#").append(it)
        }
        uploadDate?.let { date ->
            joiner.add(date.toString())
        }
        val scanlator = chapter.scanlator?.takeIf { it.isNotBlank() } ?: chapter.branch?.takeIf { it.isNotBlank() }
        scanlator?.takeIf { includeGroup }?.let {
            joiner.add(it)
        }
        return joiner.complete()
    }

    private fun hasFlag(flag: Byte): Boolean {
        return (flags and flag) == flag
    }

    override fun areItemsTheSame(other: ListModel): Boolean {
        return other is ChapterListItem && chapter.id == other.chapter.id
    }

    override fun getChangePayload(previousState: ListModel): Any? {
        if (previousState !is ChapterListItem) {
            return super.getChangePayload(previousState)
        }
        if (isDimmed != previousState.isDimmed || videoStatsUri != previousState.videoStatsUri) return null
        return if (chapter == previousState.chapter && flags != previousState.flags) {
            flags
        } else if (
            chapter == previousState.chapter &&
            (
                isTranslated != previousState.isTranslated ||
                    isTranslationStale != previousState.isTranslationStale ||
                    translationProgress != previousState.translationProgress
                )
        ) {
            isTranslated
        } else {
            super.getChangePayload(previousState)
        }
    }

    companion object {

        const val FLAG_UNREAD: Byte = 2
        const val FLAG_CURRENT: Byte = 4
        const val FLAG_NEW: Byte = 8
        const val FLAG_BOOKMARKED: Byte = 16
        const val FLAG_DOWNLOADED: Byte = 32
        const val FLAG_GRID: Byte = 64
    }
}
