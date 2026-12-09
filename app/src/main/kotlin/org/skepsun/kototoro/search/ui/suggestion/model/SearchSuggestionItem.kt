package org.skepsun.kototoro.search.ui.suggestion.model

import androidx.annotation.StringRes
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.ui.widgets.ChipModel
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.list.ui.ListModelDiffCallback
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.LocalEntitySuggestion

sealed interface SearchSuggestionItem : ListModel {

    data class ContentList(
        val items: List<Content>,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is ContentList
        }
    }

    data class LocalEntityList(
        val items: List<LocalEntitySuggestion>,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is LocalEntityList
        }

        override fun getChangePayload(previousState: ListModel): Any {
            return ListModelDiffCallback.PAYLOAD_NESTED_LIST_CHANGED
        }
    }

    data class TrackingEntityList(
        val service: ScrobblerService,
        val items: List<TrackingEntity>,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is TrackingEntityList && service == other.service
        }

        override fun getChangePayload(previousState: ListModel): Any {
            return ListModelDiffCallback.PAYLOAD_NESTED_LIST_CHANGED
        }
    }

    /** One work from the library page the overlay is narrowed to. */
    data class LibraryMatch(
        val scope: LibrarySearchScope,
        val content: Content,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is LibraryMatch && other.content.id == content.id
        }
    }

    /** Visual grid preview of recent works from the active library page when the query is blank. */
    data class LibraryPreview(
        val scope: LibrarySearchScope,
        val items: List<Content>,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is LibraryPreview && other.scope == scope
        }

        override fun getChangePayload(previousState: ListModel): Any {
            return ListModelDiffCallback.PAYLOAD_NESTED_LIST_CHANGED
        }
    }

    data class RecentQuery(
        val query: String,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is RecentQuery && query == other.query
        }
    }

    data class Hint(
        val query: String,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is Hint && query == other.query
        }
    }

    data class Author(
        val name: String,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is Author && name == other.name
        }
    }

    data class Source(
        val source: ContentSource,
        val isEnabled: Boolean,
    ) : SearchSuggestionItem {

        val isNsfw: Boolean
            get() = source.isNsfw()

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is Source && other.source.name == source.name
        }

        override fun getChangePayload(previousState: ListModel): Any? {
            if (previousState !is Source) {
                return super.getChangePayload(previousState)
            }
            return if (isEnabled != previousState.isEnabled) {
                ListModelDiffCallback.PAYLOAD_CHECKED_CHANGED
            } else {
                null
            }
        }
    }

    data class SourceTip(
        val source: ContentSource,
        val isEnabled: Boolean = true,
    ) : SearchSuggestionItem {

        val isNsfw: Boolean
            get() = source.isNsfw()

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is SourceTip && other.source.name == source.name
        }
    }

    data class Tags(
        val tags: List<ChipModel>,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean {
            return other is Tags
        }

        override fun getChangePayload(previousState: ListModel): Any {
            return ListModelDiffCallback.PAYLOAD_NESTED_LIST_CHANGED
        }
    }

    data class Text(
        @StringRes val textResId: Int,
        val error: Throwable?,
    ) : SearchSuggestionItem {

        override fun areItemsTheSame(other: ListModel): Boolean = other is Text
            && textResId == other.textResId
            && error?.javaClass == other.error?.javaClass
            && error?.message == other.error?.message
    }
}

data class TrackingEntity(
    val service: ScrobblerService,
    val entityType: EntityType,
    val remoteId: Long,
    val name: String,
    val altName: String? = null,
    val coverUrl: String? = null,
    val url: String? = null,
    val subtitle: String? = null,
    val scoreText: String? = null,
)
