package org.skepsun.kototoro.favourites.domain.library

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
