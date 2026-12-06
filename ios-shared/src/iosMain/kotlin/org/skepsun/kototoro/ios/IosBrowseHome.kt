package org.skepsun.kototoro.ios

import org.skepsun.kototoro.explore.home.BrowseHomeRules
import org.skepsun.kototoro.explore.home.NewReleaseHeading
import org.skepsun.kototoro.explore.home.ReleaseCandidate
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

/** The release lead: volumes newest first, and whether its heading may say "released today". */
class IosNewReleases internal constructor(
    val releasedToday: Boolean,
    val items: List<IosTrackingItem>,
)

/**
 * The browse home page's shared rules (`core-domain` [BrowseHomeRules]) on the values Swift holds. Callers filter by
 * content space and adult setting first; these only merge, order and pick.
 */
object IosBrowseHome {
    val heroLimit: Int get() = BrowseHomeRules.HERO_LIMIT

    fun trackingSite(saved: Int, legacy: Int, fallback: Int, candidates: List<IosTrackingSite>): Int =
        BrowseHomeRules.trackingSite(saved, legacy, fallback, candidates.map { it.id })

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

    /** Only today's planned releases, dated new volumes, recent trends, or fallback charts qualify. */
    fun showsHero(
        todayAiring: Int,
        datedTrending: Int,
        newReleases: Int,
        fallback: Int = 0,
    ): Boolean = BrowseHomeRules.heroSource(todayAiring, datedTrending, newReleases, fallback) != null

    /** The volumes the release lead shows on [today] (yyyy-MM-dd), or null when none qualifies. */
    fun newReleases(items: List<IosTrackingItem>, today: String): IosNewReleases? {
        val releases = BrowseHomeRules.newReleases(
            items.map { ReleaseCandidate(it.key, it.seriesId, it.releaseDate) }, today,
        ) ?: return null
        val byKey = items.associateBy { it.key }
        return IosNewReleases(releases.heading == NewReleaseHeading.TODAY,
            releases.entries.map { byKey.getValue(it.key) })
    }

    val homeSectionLimit: Int get() = BrowseHomeRules.HOME_SECTION_LIMIT

    /**
     * The site's preview rails (at most [homeSectionLimit]) among its [sections] for the space's kind, the most
     * time-bound first; on SIMKL [preferSeries] picks the TV lists over the anime ones. All-time charts may appear when
     * nothing more recent exists; show their `note` with the heading.
     */
    fun homeSections(
        sections: List<IosTrackingDiscoverySection>,
        preferSeries: Boolean,
        preferAnime: Boolean = false,
    ): List<IosTrackingDiscoverySection> = homeSections(sections, preferSeries, excluding = null, preferAnime = preferAnime)

    /**
     * The preview rails without [excluding] (the id of the section the lead shows, see [heroSection]), the next
     * sections moving up. Pass null while the lead has no works so the page keeps that section as a rail.
     */
    fun homeSections(
        sections: List<IosTrackingDiscoverySection>,
        preferSeries: Boolean,
        excluding: String?,
        preferAnime: Boolean = false,
    ): List<IosTrackingDiscoverySection> =
        BrowseHomeRules.homeSections(
            sections.map { it.value },
            preferSeries = preferSeries,
            excludedSectionId = excluding,
            preferAnime = preferAnime,
        ).map(::IosTrackingDiscoverySection)

    /** The section whose works may lead the page, or null when none exists. */
    fun heroSection(sections: List<IosTrackingDiscoverySection>): IosTrackingDiscoverySection? =
        heroSection(sections, preferSeries = false, preferAnime = false)

    /**
     * The section whose works may lead the page among all of the site's [sections] for the kind (not only the home
     * rails); on SIMKL [preferSeries] picks the TV schedule; on TMDB [preferAnime] picks anime over live-action.
     */
    fun heroSection(
        sections: List<IosTrackingDiscoverySection>,
        preferSeries: Boolean,
        preferAnime: Boolean = false,
    ): IosTrackingDiscoverySection? =
        BrowseHomeRules.heroSection(sections.map { it.value }, preferSeries, preferAnime)?.let(::IosTrackingDiscoverySection)

    /** The main rail's section among [sections], or null when the site has none. Superseded by [homeSections]. */
    fun mainSection(sections: List<IosTrackingSection>, preferSeries: Boolean): String? =
        BrowseHomeRules.mainSection(sections.map { it.id }, preferSeries)

    fun isSchedule(section: String): Boolean = BrowseHomeRules.isSchedule(section)

    /** A site rail without works shown elsewhere on the page ([shown] keys), at most [limit]. */
    fun trackingRail(items: List<IosTrackingItem>, shown: List<String>, limit: Int): List<IosTrackingItem> =
        BrowseHomeRules.distinctRail(items, shown.toSet(), limit) { it.key }
}

/** Matches Swift's `ContentMarks.key`: works are keyed by source and id. */
private val IosSourceContent.homeKey: String get() = "$sourceName|$id"
