package org.skepsun.kototoro.source.ireader

import ireader.core.source.model.Filter
import ireader.core.source.model.Listing
import org.skepsun.kototoro.core.source.SourceFilterChange
import org.skepsun.kototoro.core.source.SourceFilterKind
import org.skepsun.kototoro.core.source.SourceFilterNode
import org.skepsun.kototoro.core.source.SourceFilterValue
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceTriState

/**
 * IReader's filters and listings as the protocol's dynamic filter tree. Nodes are addressed by their position
 * (`f0`, `f2.1` inside a group), so a fresh `getFilters()` list receives the client's values; the listings, when an
 * extension has more than the two the sort orders already cover, are one more choice ([LISTING]).
 */
internal object IReaderFilters {
    const val LISTING = "listing"

    fun nodes(listings: List<Listing>, filters: List<Filter<*>>): List<SourceFilterNode> {
        val tree = filters.mapIndexed { index, filter -> node("f$index", filter) }
        return if (listings.size > 2) {
            listOf(SourceFilterNode(LISTING, "Listing", SourceFilterKind.SELECT, SourceFilterValue.Choice(0),
                listings.map { it.name })) + tree
        } else tree
    }

    private fun node(id: String, filter: Filter<*>): SourceFilterNode = when (filter) {
        is Filter.Note -> SourceFilterNode(id, filter.name, SourceFilterKind.HEADER)
        is Filter.Text -> SourceFilterNode(id, filter.name, SourceFilterKind.TEXT, SourceFilterValue.Text(filter.value))
        is Filter.Check -> if (filter.allowsExclusion) {
            SourceFilterNode(id, filter.name, SourceFilterKind.TRISTATE, SourceFilterValue.TriState(when (filter.value) {
                true -> SourceTriState.INCLUDE
                false -> SourceTriState.EXCLUDE
                null -> SourceTriState.IGNORE
            }))
        } else {
            SourceFilterNode(id, filter.name, SourceFilterKind.CHECKBOX, SourceFilterValue.Toggle(filter.value == true))
        }
        is Filter.Select -> SourceFilterNode(id, filter.name, SourceFilterKind.SELECT,
            SourceFilterValue.Choice(filter.value), filter.options.toList())
        is Filter.Sort -> SourceFilterNode(id, filter.name, SourceFilterKind.SORT,
            filter.value?.let { SourceFilterValue.Sort(it.index, it.ascending) }, filter.options.toList())
        is Filter.Group -> SourceFilterNode(id, filter.name, SourceFilterKind.GROUP,
            children = filter.filters.mapIndexed { index, child -> node("$id.$index", child) })
        else -> SourceFilterNode(id, filter.name, SourceFilterKind.UNSUPPORTED)
    }

    /** The listing index the client chose, if it chose one. */
    fun listing(changes: List<SourceFilterChange>): Int? =
        (changes.firstOrNull { it.id == LISTING }?.value as? SourceFilterValue.Choice)?.index

    /** Applies [changes] (other than the listing) to [filters]; true when any filter left its initial value. */
    fun apply(filters: List<Filter<*>>, changes: List<SourceFilterChange>): Boolean {
        for (change in changes) {
            if (change.id == LISTING) continue
            val filter = find(filters, change.id) ?: throw SourceInvalidArgumentException()
            set(filter, change.value)
        }
        return filters.any(::changed)
    }

    private fun changed(filter: Filter<*>): Boolean = when (filter) {
        is Filter.Group -> filter.filters.any(::changed)
        is Filter.Note -> false
        else -> !filter.isDefaultValue()
    }

    private fun find(filters: List<Filter<*>>, id: String): Filter<*>? {
        val path = id.removePrefix("f").split('.').map { it.toIntOrNull() ?: return null }
        var level = filters
        var found: Filter<*>? = null
        for (index in path) {
            found = level.getOrNull(index) ?: return null
            level = (found as? Filter.Group)?.filters.orEmpty()
        }
        return found
    }

    private fun set(filter: Filter<*>, value: SourceFilterValue?) {
        when (filter) {
            is Filter.Text -> filter.value = (value as? SourceFilterValue.Text ?: invalid()).value
            is Filter.Check -> filter.value = when (value) {
                is SourceFilterValue.Toggle -> value.value.takeIf { it }
                is SourceFilterValue.TriState -> when (value.value) {
                    SourceTriState.INCLUDE -> true
                    SourceTriState.EXCLUDE -> if (filter.allowsExclusion) false else invalid()
                    SourceTriState.IGNORE -> null
                }
                else -> invalid()
            }
            is Filter.Select -> {
                val index = (value as? SourceFilterValue.Choice ?: invalid()).index
                if (index !in filter.options.indices) invalid()
                filter.value = index
            }
            is Filter.Sort -> filter.value = when (value) {
                null -> null
                is SourceFilterValue.Sort -> {
                    if (value.index !in filter.options.indices) invalid()
                    Filter.Sort.Selection(value.index, value.ascending)
                }
                else -> invalid()
            }
            else -> invalid()
        }
    }

    private fun invalid(): Nothing = throw SourceInvalidArgumentException()
}
