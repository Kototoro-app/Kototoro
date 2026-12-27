package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.model.ContentIdentityKeys
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot

/**
 * Makes local category numbers safe to merge with [cloud], where categories are matched by number alone: a local
 * category that shares its number with a different cloud category moves to a free number, and one the cloud holds under
 * the same title becomes that category.
 *
 * Categories already shared (same number and creation time) are left alone, whatever their title, so renames and
 * deletions keep travelling as usual, and a second run finds nothing to do.
 */
class CategoryReconciliation(cloud: GoogleDriveSyncSnapshot) {

    class Change(
        val from: FavouriteCategoryEntity,
        val toId: Int,
        /** The cloud category [from] becomes, or null when it only changes its number. */
        val cloudCategory: FavouriteCategoryEntity?,
    )

    private val cloudCategories = cloud.categories.map { it.toEntity() }

    /** Works removed from a cloud category, with the time of the removal. */
    private val cloudRemovals: Map<Pair<String, Long>, Long> = run {
        val keys = cloud.content.associate { it.id to identityKey(it.source, it.id, it.url, it.publicUrl) }
        cloud.favourites.filter { it.deletedAt != 0L }.mapNotNull { favourite ->
            keys[favourite.mangaId]?.let { (it to favourite.categoryId) to favourite.updatedAt }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
    }

    fun plan(local: List<FavouriteCategoryEntity>): List<Change> {
        val deletedHere = local.filter { it.deletedAt != 0L }
        // A category deleted here may live on in the cloud; a new one with its title must not follow it into deletion.
        val adoptable = cloudCategories.filter { c -> deletedHere.none { CategoryMatching.isSame(it, c) } }
        val taken = (local + cloudCategories).mapTo(HashSet()) { it.categoryId }
        return local.mapNotNull { category ->
            if (cloudCategories.any { CategoryMatching.isSame(it, category) }) return@mapNotNull null
            val match = if (category.deletedAt == 0L) CategoryMatching.matchCategory(category, adoptable) else null
            when {
                match is ForeignCategory.Existing -> Change(
                    category, match.localId.toInt(), adoptable.first { it.categoryId.toLong() == match.localId },
                )
                cloudCategories.any { it.categoryId == category.categoryId } ->
                    Change(category, PureCategoryIds.fresh(category.createdAt, taken).also(taken::add), null)
                else -> null
            }
        }
    }

    /** Carries out [changes]; the caller owns the transaction. */
    suspend fun apply(database: MangaDatabase, changes: List<Change>) {
        val categories = database.getFavouriteCategoriesDao()
        val favourites = database.getFavouritesDao()
        // Everything is taken out before anything is put back, as one category may move into the number of another.
        // Removals are dropped: they were about the old number and would remove works from the cloud's category.
        val members = changes.map { change ->
            val id = change.from.categoryId.toLong()
            favourites.findActive(id).also {
                favourites.forgetCategory(id)
                categories.forget(id)
            }
        }
        for (change in changes) {
            if (categories.findIncludingDeleted(change.toId.toLong()) == null) {
                categories.insert(change.cloudCategory ?: change.from.copy(categoryId = change.toId))
            }
        }
        for ((change, works) in changes.zip(members)) {
            val keys = if (change.cloudCategory == null) emptyMap() else findKeys(database, works)
            for (work in works) {
                val categoryId = change.toId.toLong()
                val existing = favourites.find(work.mangaId, categoryId)
                if (existing != null && existing.deletedAt == 0L && existing.updatedAt >= work.updatedAt) continue
                val removedAt = maxOf(
                    existing?.takeIf { it.deletedAt != 0L }?.updatedAt ?: 0L,
                    keys[work.mangaId]?.let { cloudRemovals[it to categoryId] } ?: 0L,
                )
                // Both libraries keep what they had: an earlier removal elsewhere was not about this category.
                favourites.upsert(
                    work.copy(categoryId = categoryId, updatedAt = maxOf(work.updatedAt, removedAt + 1)),
                )
            }
        }
    }

    private suspend fun findKeys(database: MangaDatabase, works: List<FavouriteEntity>): Map<Long, String> =
        works.map { it.mangaId }.chunked(MAX_BIND_PARAMETERS)
            .flatMap { database.getMangaDao().findEntitiesByIds(it) }
            .associate { manga: MangaEntity ->
                manga.id to identityKey(manga.source, manga.id, manga.url, manga.publicUrl)
            }

    private fun identityKey(source: String, id: Long, url: String, publicUrl: String) =
        ContentIdentityKeys.contentCompactKey(source, id, url, publicUrl)

    private companion object {
        const val MAX_BIND_PARAMETERS = 500
    }
}
