package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity

/** What one library knows about a favourite category of another library. */
sealed interface ForeignCategory {
    data class Existing(val localId: Long) : ForeignCategory
    data class Missing(val isIdFree: Boolean) : ForeignCategory
    data object DeletedLocally : ForeignCategory
}

object CategoryMatching {

    /** Libraries number their categories themselves, so an id proves nothing without the same creation time. */
    fun isSame(a: FavouriteCategoryEntity, b: FavouriteCategoryEntity): Boolean =
        a.categoryId == b.categoryId && a.createdAt == b.createdAt

    /** Finds the category of [local] that [candidate], from another library, stands for; failing its identity, by title. */
    fun matchCategory(candidate: FavouriteCategoryEntity, local: List<FavouriteCategoryEntity>): ForeignCategory {
        val match = local.firstOrNull { isSame(it, candidate) }
            ?: local.firstOrNull { it.deletedAt == 0L && it.title == candidate.title }
            ?: local.firstOrNull { it.title == candidate.title && it.createdAt == candidate.createdAt }
        return when {
            match == null -> ForeignCategory.Missing(
                isIdFree = candidate.categoryId > 0 && local.none { it.categoryId == candidate.categoryId },
            )
            match.deletedAt == 0L -> ForeignCategory.Existing(match.categoryId.toLong())
            else -> ForeignCategory.DeletedLocally
        }
    }
}

/**
 * Category numbers for Kototoro Pure. The full app counts 1, 2, 3…; were Pure to count as well, categories both
 * apps create while offline would end up under one number. Pure's numbers are spread over a range the full app's
 * counting does not reach on its own, and follow from the creation time.
 */
object PureCategoryIds {

    private const val FIRST = 1_000_000
    private const val COUNT = 1_000_000_000

    fun fresh(createdAt: Long, taken: Set<Int>): Int = generateSequence(0L) { it + 1 }
        .map { attempt -> FIRST + (mix(createdAt + attempt * GOLDEN) ushr 1).mod(COUNT.toLong()).toInt() }
        .first { it !in taken }

    /** SplitMix64: neighbouring creation times give unrelated numbers. */
    private fun mix(seed: Long): Long {
        var z = seed + GOLDEN
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private const val GOLDEN = -0x61c8864680b583ebL
}
