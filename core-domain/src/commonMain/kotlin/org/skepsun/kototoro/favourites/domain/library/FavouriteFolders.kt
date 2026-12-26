package org.skepsun.kototoro.favourites.domain.library

import org.skepsun.kototoro.list.domain.ListSortOrder

/** One cell of a favourites category: a work, or a folder gathering works the user put together. */
sealed interface FavouriteFolderEntry {
    data class Work(val id: Long) : FavouriteFolderEntry

    /** [ids] keep the category's order; the folder takes the place of its first work. */
    data class Folder(val name: String, val ids: List<Long>) : FavouriteFolderEntry
}

/**
 * Folds the works of a category slice into folders. [orderedIds] is the slice in display order (pins, sort, filters
 * applied); a folder appears where its first visible work would, so sorting and pinning still move it. Works whose
 * folder is null stay single cells.
 */
fun groupFavouriteFolders(orderedIds: List<Long>, folderOf: (Long) -> String?): List<FavouriteFolderEntry> {
    val folders = LinkedHashMap<String, ArrayList<Long>>()
    val entries = ArrayList<FavouriteFolderEntry?>(orderedIds.size)
    val folderSlots = HashMap<String, Int>()
    for (id in orderedIds) {
        val name = folderOf(id)?.trim()?.takeIf(String::isNotEmpty)
        if (name == null) {
            entries += FavouriteFolderEntry.Work(id)
            continue
        }
        val members = folders.getOrPut(name) { ArrayList() }
        if (members.isEmpty()) {
            folderSlots[name] = entries.size
            entries += null
        }
        members += id
    }
    folderSlots.forEach { (name, slot) -> entries[slot] = FavouriteFolderEntry.Folder(name, folders.getValue(name)) }
    return entries.filterNotNull()
}

/** The folder names of [memberships] (one category's), sorted, for "move to folder" pickers. */
fun favouriteFolderNames(memberships: Collection<FavouriteMembership>): List<String> =
    memberships.mapNotNull { it.folder?.trim()?.takeIf(String::isNotEmpty) }.distinct().sortedBy { it.lowercase() }

/**
 * Orders [ids] according to [manualOrder]; any id not yet present in [manualOrder] stays after the ordered ones,
 * keeping its relative position from [ids].
 */
fun sortFavouriteManualIds(ids: List<Long>, manualOrder: List<Long>): List<Long> {
    if (manualOrder.isEmpty() || ids.size < 2) return ids
    val rank = HashMap<Long, Int>(manualOrder.size)
    manualOrder.forEachIndexed { index, id -> if (id !in rank) rank[id] = index }
    val originalIndex = HashMap<Long, Int>(ids.size)
    ids.forEachIndexed { index, id -> if (id !in originalIndex) originalIndex[id] = index }
    return ids.sortedWith(
        compareBy<Long> { rank[it] ?: Int.MAX_VALUE }
            .thenBy { originalIndex[it] ?: Int.MAX_VALUE },
    )
}

/**
 * Per-folder sort preferences shared between Android and Desktop: each `(categoryId, folderName)` may override the
 * category's sort order with its own [ListSortOrder] (including [ListSortOrder.MANUAL] with an explicit id list).
 */
data class FavouriteFolderSortPrefs(
    val orders: Map<Pair<Long, String>, ListSortOrder> = emptyMap(),
    val manualOrders: Map<Pair<Long, String>, List<Long>> = emptyMap(),
) {
    fun orderOf(categoryId: Long, folder: String): ListSortOrder? = orders[categoryId to folder.trim()]

    fun manualOrderOf(categoryId: Long, folder: String): List<Long> = manualOrders[categoryId to folder.trim()].orEmpty()

    fun withOrder(categoryId: Long, folder: String, order: ListSortOrder?): FavouriteFolderSortPrefs {
        val key = categoryId to folder.trim()
        if (key.second.isEmpty()) return this
        val next = orders.toMutableMap()
        if (order == null) next.remove(key) else next[key] = order
        return copy(orders = next)
    }

    fun withManualOrder(categoryId: Long, folder: String, ids: List<Long>): FavouriteFolderSortPrefs {
        val key = categoryId to folder.trim()
        if (key.second.isEmpty()) return this
        val nextManual = manualOrders.toMutableMap()
        if (ids.isEmpty()) nextManual.remove(key) else nextManual[key] = ids
        val nextOrders = orders.toMutableMap()
        nextOrders[key] = ListSortOrder.MANUAL
        return copy(orders = nextOrders, manualOrders = nextManual)
    }

    fun renameFolder(categoryId: Long, oldName: String, newName: String?): FavouriteFolderSortPrefs {
        val oldKey = categoryId to oldName.trim()
        val trimmedNew = newName?.trim()?.takeIf(String::isNotEmpty)
        val nextOrders = orders.toMutableMap()
        val nextManual = manualOrders.toMutableMap()
        val existingOrder = nextOrders.remove(oldKey)
        val existingManual = nextManual.remove(oldKey)
        if (trimmedNew != null) {
            val newKey = categoryId to trimmedNew
            if (existingOrder != null) nextOrders[newKey] = existingOrder
            if (existingManual != null) nextManual[newKey] = existingManual
        }
        return copy(orders = nextOrders, manualOrders = nextManual)
    }

    /** Moves the folders of renumbered categories along; a folder the target already sorts keeps its order. */
    fun remapCategories(mapping: Map<Long, Long>): FavouriteFolderSortPrefs {
        fun <T> Map<Pair<Long, String>, T>.remapped(): Map<Pair<Long, String>, T> {
            val (moved, kept) = entries.partition { it.key.first in mapping }
            return moved.associate { (key, value) -> (mapping.getValue(key.first) to key.second) to value } +
                kept.associate { it.key to it.value }
        }
        return copy(orders = orders.remapped(), manualOrders = manualOrders.remapped())
    }

    companion object {
        fun encodeOrders(orders: Map<Pair<Long, String>, ListSortOrder>): String =
            orders.entries.joinToString("\n") { (key, order) ->
                "${key.first}|${escapeFolderField(key.second)}|${order.name}"
            }

        fun decodeOrders(raw: String?): Map<Pair<Long, String>, ListSortOrder> {
            if (raw.isNullOrBlank()) return emptyMap()
            val result = LinkedHashMap<Pair<Long, String>, ListSortOrder>()
            for (line in raw.lineSequence()) {
                if (line.isBlank()) continue
                val parts = splitEscaped(line, '|')
                if (parts.size != 3) continue
                val categoryId = parts[0].toLongOrNull() ?: continue
                val folder = unescapeFolderField(parts[1]).trim().takeIf(String::isNotEmpty) ?: continue
                val order = ListSortOrder.entries.firstOrNull { it.name == parts[2] } ?: continue
                result[categoryId to folder] = order
            }
            return result
        }

        fun encodeManualOrders(manualOrders: Map<Pair<Long, String>, List<Long>>): String =
            manualOrders.entries.joinToString("\n") { (key, ids) ->
                "${key.first}|${escapeFolderField(key.second)}|${ids.joinToString(",")}"
            }

        fun decodeManualOrders(raw: String?): Map<Pair<Long, String>, List<Long>> {
            if (raw.isNullOrBlank()) return emptyMap()
            val result = LinkedHashMap<Pair<Long, String>, List<Long>>()
            for (line in raw.lineSequence()) {
                if (line.isBlank()) continue
                val parts = splitEscaped(line, '|')
                if (parts.size != 3) continue
                val categoryId = parts[0].toLongOrNull() ?: continue
                val folder = unescapeFolderField(parts[1]).trim().takeIf(String::isNotEmpty) ?: continue
                val ids = parts[2].split(',').mapNotNull { it.trim().toLongOrNull() }
                if (ids.isNotEmpty()) result[categoryId to folder] = ids
            }
            return result
        }

        private fun escapeFolderField(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '|' -> append("\\p")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    else -> append(ch)
                }
            }
        }

        private fun unescapeFolderField(value: String): String = buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        '\\' -> append('\\')
                        'p' -> append('|')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        else -> append(value[i + 1])
                    }
                    i += 2
                } else {
                    append(ch)
                    i++
                }
            }
        }

        private fun splitEscaped(line: String, delimiter: Char): List<String> = line.split(delimiter)
    }
}
