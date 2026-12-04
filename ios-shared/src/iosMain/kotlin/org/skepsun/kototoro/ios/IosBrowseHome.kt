package org.skepsun.kototoro.ios

import org.skepsun.kototoro.explore.home.BrowseHomeRules
import org.skepsun.kototoro.explore.home.UpNextEntry
import org.skepsun.kototoro.explore.home.UpNextResume
import org.skepsun.kototoro.explore.home.UpNextUpdate

/** One wide card of the browse page's "up next" rail: the work, and what its reading and update records say. */
class IosUpNextItem internal constructor(
    /** The history row of the work, when it has been read. */
    val history: IosLibraryEntry?,
    /** The update record, when the update checker found new chapters. */
    val update: IosUpdate?,
    private val value: UpNextEntry,
) {
    val content: IosSourceContent = history?.content ?: requireNotNull(update).content
    val key: String get() = value.key
    val activityAt: Long get() = value.activityAt
    val hasProgress: Boolean get() = value.progress != null
    /** 0…1; meaningful only with [hasProgress]. */
    val progress: Float get() = value.progress ?: 0f
    val newChapters: Int get() = value.newChapters
}

/**
 * The browse home page's shared rules (`core-domain` [BrowseHomeRules]) on the values Swift holds. Callers filter by
 * content space and adult setting first; these only merge, order and pick.
 */
object IosBrowseHome {
    val upNextLimit: Int get() = BrowseHomeRules.UP_NEXT_LIMIT
    val railLimit: Int get() = BrowseHomeRules.RAIL_LIMIT
    val collageSize: Int get() = BrowseHomeRules.COLLAGE_SIZE

    fun upNext(history: List<IosLibraryEntry>, updates: List<IosUpdate>, limit: Int): List<IosUpNextItem> {
        val historyByKey = history.associateBy { it.content.homeKey }
        val updateByKey = updates.associateBy { it.content.homeKey }
        val entries = BrowseHomeRules.upNext(
            resume = history.map {
                UpNextResume(it.content.homeKey, it.updatedAt, if (it.hasProgress) it.progress else null)
            },
            updates = updates.map { UpNextUpdate(it.content.homeKey, it.checkedAt, it.newChapters) },
            limit = limit,
        )
        return entries.map { IosUpNextItem(historyByKey[it.key], updateByKey[it.key], it) }
    }

    /**
     * Whether the page may show the immersive lead: only today's releases qualify, since no connected site offers a
     * chart limited to a stated recent period yet ([datedTrending] stays 0 until one does).
     */
    fun showsHero(todayAiring: Int, datedTrending: Int): Boolean =
        BrowseHomeRules.heroSource(todayAiring, datedTrending) != null

    /** The section of the main rail among [sections], or null when the site has none for the kind. */
    fun mainSection(sections: List<IosTrackingSection>, preferSeries: Boolean): String? =
        BrowseHomeRules.mainSection(sections.map { it.id }, preferSeries)

    fun isSchedule(section: String): Boolean = BrowseHomeRules.isSchedule(section)

    /** A site rail without works shown elsewhere on the page ([shown] keys), at most [limit]. */
    fun trackingRail(items: List<IosTrackingItem>, shown: List<String>, limit: Int): List<IosTrackingItem> =
        BrowseHomeRules.distinctRail(items, shown.toSet(), limit) { it.key }
}

/** Matches Swift's `ContentMarks.key`: works are keyed by source and id. */
private val IosSourceContent.homeKey: String get() = "$sourceName|$id"
