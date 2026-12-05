package org.skepsun.kototoro.search.ui.compose

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.ui.multi.SearchResultsState

/** Declaration order is the order of the rows in the advanced panel and of the criteria chips. */
enum class SearchAdvancedField { TITLE, AUTHOR, TAGS }

/**
 * What the advanced panel holds. The values apply to every search for as long as they are filled in, whether
 * the panel is expanded or not; collapsed they show as removable chips.
 */
@Immutable
data class SearchAdvancedValues(
    val title: String = "",
    val author: String = "",
    val tags: String = "",
) {
    val activeFields: List<SearchAdvancedField>
        get() = SearchAdvancedField.entries.filter { this[it].isNotBlank() }

    /** Nothing a search would use. */
    val isBlank: Boolean
        get() = activeFields.isEmpty()

    operator fun get(field: SearchAdvancedField): String = when (field) {
        SearchAdvancedField.TITLE -> title
        SearchAdvancedField.AUTHOR -> author
        SearchAdvancedField.TAGS -> tags
    }

    fun with(field: SearchAdvancedField, value: String): SearchAdvancedValues = when (field) {
        SearchAdvancedField.TITLE -> copy(title = value)
        SearchAdvancedField.AUTHOR -> copy(author = value)
        SearchAdvancedField.TAGS -> copy(tags = value)
    }

    companion object {
        fun from(params: AdvancedSearchParams?): SearchAdvancedValues = SearchAdvancedValues(
            title = params?.title.orEmpty(),
            author = params?.author.orEmpty(),
            tags = params?.tags.orEmpty(),
        )

        val Saver: Saver<SearchAdvancedValues, Any> = listSaver(
            save = { listOf(it.title, it.author, it.tags) },
            restore = { SearchAdvancedValues(title = it[0], author = it[1], tags = it[2]) },
        )
    }
}

data class SearchRequest(
    val query: String,
    val kind: SearchKind,
    val advanced: AdvancedSearchParams?,
) {
    val isEmpty: Boolean
        get() = query.isBlank() && advanced == null
}

/**
 * @param baseKind the kind the search surface was opened with; used while no advanced value is filled in.
 * @param explicitKind a kind the user asked for by picking a suggestion.
 */
fun resolveSearchRequest(
    query: String,
    values: SearchAdvancedValues,
    baseKind: SearchKind,
    explicitKind: SearchKind? = null,
): SearchRequest {
    val text = query.trim()
    if (values.isBlank) {
        val kind = explicitKind ?: baseKind.takeUnless { it == SearchKind.ADVANCED } ?: SearchKind.SIMPLE
        return SearchRequest(text, kind, null)
    }
    // An author suggestion keeps the other criteria: its name becomes the author criterion, not a title query.
    val isAuthorPick = explicitKind == SearchKind.AUTHOR
    val advancedText = if (isAuthorPick) "" else text
    return SearchRequest(
        query = advancedText,
        kind = SearchKind.ADVANCED,
        advanced = AdvancedSearchParams(
            query = advancedText,
            title = values.title.trim(),
            tags = values.tags.trim(),
            author = if (isAuthorPick) text else values.author.trim(),
        ),
    )
}

enum class SearchStatusIndicator { RUNNING, DONE, WARNING }

sealed interface SearchStatusTitle {
    data object Starting : SearchStatusTitle
    data object Refreshing : SearchStatusTitle
    data class ResultsSoFar(val count: Int) : SearchStatusTitle
    data class Results(val count: Int) : SearchStatusTitle
}

sealed interface SearchStatusDetail {
    data object Preparing : SearchStatusDetail

    /** [total] is zero when only local sections were searched; then only the failures are worth saying. */
    data class Progress(val completed: Int, val total: Int, val failed: Int) : SearchStatusDetail
    data class Searched(val total: Int) : SearchStatusDetail
    data class Retrying(val count: Int) : SearchStatusDetail
}

data class SearchStatusModel(
    val indicator: SearchStatusIndicator,
    val title: SearchStatusTitle,
    val detail: SearchStatusDetail?,
    val showRetry: Boolean = false,
    /** Fraction for the bar in the card's bottom edge; null while the amount of work is unknown. */
    val progress: Float? = null,
) {
    val isRunning: Boolean
        get() = indicator == SearchStatusIndicator.RUNNING
}

/** @return null when the card has nothing to add: a finished search without results or failures. */
fun searchStatusModel(state: SearchResultsState, resultCount: Int): SearchStatusModel? {
    val failed = state.failedSources
    val total = state.totalSources
    if (!state.isSearching) {
        if (resultCount == 0 && failed == 0) return null
        return SearchStatusModel(
            indicator = if (failed > 0) SearchStatusIndicator.WARNING else SearchStatusIndicator.DONE,
            title = SearchStatusTitle.Results(resultCount),
            detail = when {
                failed > 0 -> SearchStatusDetail.Progress(state.completedSources, total, failed)
                total > 0 -> SearchStatusDetail.Searched(total)
                else -> null
            },
            showRetry = failed > 0,
        )
    }
    val retrying = state.retryingSectionKeys.size
    if (state.retryTotal > 0 && retrying > 0) {
        return SearchStatusModel(
            indicator = SearchStatusIndicator.RUNNING,
            title = SearchStatusTitle.Results(resultCount),
            detail = SearchStatusDetail.Retrying(retrying),
            progress = (state.retryTotal - retrying).toFloat() / state.retryTotal,
        )
    }
    return SearchStatusModel(
        indicator = SearchStatusIndicator.RUNNING,
        title = when {
            state.isRefreshing -> SearchStatusTitle.Refreshing
            resultCount == 0 && total == 0 -> SearchStatusTitle.Starting
            else -> SearchStatusTitle.ResultsSoFar(resultCount)
        },
        detail = if (total > 0) {
            // While refreshing, the failed sections still on screen belong to the previous search.
            SearchStatusDetail.Progress(state.completedSources, total, if (state.isRefreshing) 0 else failed)
        } else {
            SearchStatusDetail.Preparing
        },
        progress = if (total > 0) state.completedSources.toFloat() / total else null,
    )
}

private const val STATUS_MIN_TEXT_WIDTH_DP = 180f
private const val STATUS_LARGE_FONT_SCALE = 1.3f

/** Whether the status card's retry button leaves too little room beside the text and needs its own row. */
fun searchStatusRetryNeedsOwnRow(textWidthDp: Float, fontScale: Float): Boolean =
    textWidthDp < STATUS_MIN_TEXT_WIDTH_DP || fontScale >= STATUS_LARGE_FONT_SCALE

private val NoResultsMessage = Regex(
    "no results|nothing found|没有找到相关|未找到相关|沒有找到相關|找不到相关|没有搜索结果",
    RegexOption.IGNORE_CASE,
)

/**
 * Some sources report an empty answer by throwing. That is not a failure worth the error colour; there is no
 * common exception type for it, so the message is all there is to go by.
 */
fun isNoResultsError(error: Throwable): Boolean =
    error.javaClass.simpleName.startsWith("NoResults") ||
        error.message?.let { NoResultsMessage.containsMatchIn(it) } == true
