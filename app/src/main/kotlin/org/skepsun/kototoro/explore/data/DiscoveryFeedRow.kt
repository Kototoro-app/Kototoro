package org.skepsun.kototoro.explore.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import org.skepsun.kototoro.filter.data.ContentListFilterSerializer
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.SortOrder

/**
 * Persisted configuration for a single row in the Explore Source Discovery Feed.
 *
 * A row targets a content source by [sourceName] and optionally references a saved filter
 * ([savedFilterId], matching [org.skepsun.kototoro.filter.data.PersistableFilter.id]), an inline
 * [customFilter] configured with that source's filter sheet, or a keyword [query]. When all of
 * them are null/blank, the row loads the source's default listing. [filterSortOrder] stores the
 * sort order returned by the custom filter editor alongside [customFilter].
 */
@Serializable
@JsonIgnoreUnknownKeys
data class DiscoveryFeedRow(
    @SerialName("id")
    val id: String,
    @SerialName("source_name")
    val sourceName: String,
    @SerialName("saved_filter_id")
    val savedFilterId: Int? = null,
    @Serializable(with = ContentListFilterSerializer::class)
    @SerialName("custom_filter")
    val customFilter: ContentListFilter? = null,
    @SerialName("filter_sort_order")
    val filterSortOrder: SortOrder? = null,
    @SerialName("query")
    val query: String? = null,
    @SerialName("display_name")
    val displayName: String,
    @SerialName("sort_order")
    val sortOrder: Int = 0,
    @SerialName("is_hidden")
    val isHidden: Boolean = false,
) {

    val normalizedQuery: String?
        get() = query?.trim()?.takeIf { it.isNotEmpty() }
}
