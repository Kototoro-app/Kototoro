package org.skepsun.kototoro.core.edition

import org.skepsun.kototoro.core.library.PureCategoryIds
import org.skepsun.kototoro.favourites.data.FavouriteCategoriesDao

/** The number for a new favourite category: the database counts in the full app, see [PureCategoryIds] for Pure. */
internal suspend fun FavouriteCategoriesDao.newCategoryId(createdAt: Long): Int =
    if (EditionProfile.isPure) PureCategoryIds.fresh(createdAt, dump().mapTo(HashSet()) { it.categoryId }) else 0
