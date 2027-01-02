package org.skepsun.kototoro.list.domain

import android.annotation.SuppressLint
import androidx.annotation.ColorRes
import androidx.annotation.IntDef
import androidx.collection.MutableLongObjectMap
import dagger.Reusable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.model.TagWarnings
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.core.ui.widgets.ChipModel
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.local.data.index.LocalContentIndex
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import org.skepsun.kototoro.tracking.discovery.data.TrackingSiteCacheRepository
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItemDetails
import org.skepsun.kototoro.tracker.domain.TrackingRepository
import org.skepsun.kototoro.tracker.domain.model.TrackingLogItem
import org.skepsun.kototoro.tracker.ui.feed.model.FeedItem
import org.skepsun.kototoro.core.db.MangaDatabase
import javax.inject.Inject

@Reusable
class ContentListMapper @Inject constructor(
    private val settings: AppSettings,
    private val trackingRepository: TrackingRepository,
    private val historyRepository: HistoryRepository,
    private val favouritesRepository: FavouritesRepository,
    private val localContentIndex: LocalContentIndex,
    private val dataRepository: ContentDataRepository,
    private val trackingSiteCacheRepository: TrackingSiteCacheRepository,
    private val db: MangaDatabase,
) {

    data class ListModelRequest(
        val manga: Content,
        val metadataSelectionOverride: ContentDataRepository.MetadataSourceSelection? = null,
        val useMetadataSelectionOverride: Boolean = false,
        val manualOverride: ContentOverride? = null,
        val useManualOverride: Boolean = false,
    )

    fun observeDisplayChanges(): Flow<Unit> = merge(
        dataRepository.observeDisplayPreferencesChanges().map { Unit },
        favouritesRepository.observeFavouriteBadgeChanges(),
        trackingSiteCacheRepository.observeDetailsUpdates().map { Unit },
        settings.observeAsFlow(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) { globalTagBlacklist }.map { Unit },
    )

    suspend fun toListModelList(
        manga: Collection<Content>,
        mode: ListMode,
        @Flags flags: Int = DEFAULTS,
    ): List<ContentListModel> = ArrayList<ContentListModel>(manga.size).apply {
        toListModelList(
            destination = this,
            manga = manga,
            mode = mode,
            flags = flags,
        )
    }

    suspend fun toRequestedListModelList(
        requests: Collection<ListModelRequest>,
        mode: ListMode,
        @Flags flags: Int = DEFAULTS,
        pinnedIds: Set<Long>? = null,
    ): List<ContentListModel> = ArrayList<ContentListModel>(requests.size).apply {
        toRequestedListModelList(
            destination = this,
            requests = requests,
            mode = mode,
            flags = flags,
            pinnedIds = pinnedIds,
        )
    }

    suspend fun toListModelList(
        destination: MutableCollection<in ContentListModel>,
        manga: Collection<Content>,
        mode: ListMode,
        @Flags flags: Int = DEFAULTS,
        pinnedIds: Set<Long>? = null,
    ) {
        val options = getOptions(flags)
        val items = if (manga is List<Content>) manga else manga.toList()
        val resolutions = dataRepository.resolveStoredListIdentities(items)
        val resolvedItems = items.mapIndexed { index, item ->
            resolutions[index]?.storedId?.let { item.copy(id = it) } ?: item
        }
        val lookupIds = resolvedItems.mapIndexedNotNull { index, item ->
            if (resolutions[index]?.hasCollidingStoredId == true) null else item.id
        }
        val manualOverrides = dataRepository.getOverrides()
        val metadataSelections = dataRepository.getMetadataSourceSelections(lookupIds)
        val counters = getCounters(lookupIds, options)
        val progress = getProgress(lookupIds, options)
        val readingStatuses = getReadingStatuses(lookupIds)
        val trackingDetailsCache = prefetchTrackingDetails(
            buildList { metadataSelections.forEach { _, selection -> add(selection) } },
        )
        resolvedItems.forEachIndexed { index, item ->
            val lookupId = if (resolutions[index]?.hasCollidingStoredId == true) null else item.id
            val metadataSelection = lookupId?.let { metadataSelections[it] }
            destination.add(
                toListModelImpl(
                    manga = item,
                    lookupId = lookupId,
                    mode = mode,
                    options = options,
                    pinnedIds = pinnedIds,
                    counters = counters,
                    progress = progress,
                    readingStatuses = readingStatuses,
                    metadataTrackingService = getMetadataTrackingService(metadataSelection),
                    override = resolveDisplayOverride(
                        manga = item,
                        manualOverride = lookupId?.let { manualOverrides[it] },
                        metadataSelection = metadataSelection,
                        trackingDetailsCache = trackingDetailsCache,
                    ),
                ),
            )
        }
    }

    suspend fun toRequestedListModelList(
        destination: MutableCollection<in ContentListModel>,
        requests: Collection<ListModelRequest>,
        mode: ListMode,
        @Flags flags: Int = DEFAULTS,
        pinnedIds: Set<Long>? = null,
    ) {
        val options = getOptions(flags)
        val requestList = if (requests is List<ListModelRequest>) requests else requests.toList()
        val resolutions = dataRepository.resolveStoredListIdentities(requestList.map { it.manga })
        val resolvedRequests = requestList.mapIndexed { index, request ->
            val resolvedManga = resolutions[index]?.storedId?.let { request.manga.copy(id = it) } ?: request.manga
            if (resolvedManga === request.manga) request else request.copy(manga = resolvedManga)
        }
        val lookupIds = resolvedRequests.mapIndexedNotNull { index, request ->
            if (resolutions[index]?.hasCollidingStoredId == true) null else request.manga.id
        }
        val metadataIds = resolvedRequests.mapIndexedNotNull { index, request ->
            if (request.useMetadataSelectionOverride || resolutions[index]?.hasCollidingStoredId == true) {
                null
            } else {
                request.manga.id
            }
        }.distinct()
        val manualOverrides = if (resolvedRequests.all(ListModelRequest::useManualOverride)) {
            MutableLongObjectMap<ContentOverride>(0)
        } else {
            dataRepository.getOverrides()
        }
        val metadataSelections = if (metadataIds.isEmpty()) {
            MutableLongObjectMap<ContentDataRepository.MetadataSourceSelection>(0)
        } else {
            dataRepository.getMetadataSourceSelections(metadataIds)
        }
        val counters = getCounters(lookupIds, options)
        val progress = getProgress(lookupIds, options)
        val readingStatuses = getReadingStatuses(lookupIds)
        val resolvedMetadataSelections = resolvedRequests.mapIndexed { index, request ->
            if (request.useMetadataSelectionOverride) {
                request.metadataSelectionOverride
            } else if (resolutions[index]?.hasCollidingStoredId == true) {
                null
            } else {
                metadataSelections[request.manga.id]
            }
        }
        val trackingDetailsCache = prefetchTrackingDetails(resolvedMetadataSelections)
        resolvedRequests.forEachIndexed { index, request ->
            val lookupId = if (resolutions[index]?.hasCollidingStoredId == true) null else request.manga.id
            val metadataSelection = resolvedMetadataSelections[index]
            destination.add(
                toListModelImpl(
                    manga = request.manga,
                    lookupId = lookupId,
                    mode = mode,
                    options = options,
                    pinnedIds = pinnedIds,
                    counters = counters,
                    progress = progress,
                    readingStatuses = readingStatuses,
                    metadataTrackingService = getMetadataTrackingService(metadataSelection),
                    override = resolveDisplayOverride(
                        manga = request.manga,
                        manualOverride = if (request.useManualOverride) {
                            request.manualOverride
                        } else {
                            lookupId?.let { manualOverrides[it] }
                        },
                        metadataSelection = metadataSelection,
                        trackingDetailsCache = trackingDetailsCache,
                    ),
                ),
            )
        }
    }

    suspend fun toListModel(
        manga: Content,
        mode: ListMode,
        @Flags flags: Int = DEFAULTS,
        metadataSelectionOverride: ContentDataRepository.MetadataSourceSelection? = null,
        useMetadataSelectionOverride: Boolean = false,
    ): ContentListModel {
        val resolution = dataRepository.resolveStoredListIdentities(listOf(manga))[0]
        val resolvedManga = resolution?.storedId?.let { manga.copy(id = it) } ?: manga
        val lookupId = if (resolution?.hasCollidingStoredId == true) null else resolvedManga.id
        val metadataSelection = if (useMetadataSelectionOverride) {
            metadataSelectionOverride
        } else {
            lookupId?.let { dataRepository.getMetadataSourceSelection(it) }
        }
        return toListModelImpl(
            manga = resolvedManga,
            lookupId = lookupId,
            mode = mode,
            options = getOptions(flags),
            counters = null,
            progress = null,
            readingStatuses = lookupId?.let { getReadingStatuses(listOf(it)) },
            metadataTrackingService = getMetadataTrackingService(metadataSelection),
            override = resolveDisplayOverride(
                manga = resolvedManga,
                manualOverride = lookupId?.let { dataRepository.getOverride(it) },
                metadataSelection = metadataSelection,
                trackingDetailsCache = HashMap(1),
            ),
        )
    }

    suspend fun toFeedItem(logItem: TrackingLogItem) = FeedItem(
        id = logItem.id,
        entityId = logItem.entityId,
        preferredLocalMangaId = logItem.preferredLocalMangaId,
        override = resolveDisplayOverride(
            manga = logItem.manga,
            manualOverride = dataRepository.getOverride(logItem.manga.id),
            metadataSelection = dataRepository.getMetadataSourceSelection(logItem.manga.id),
            trackingDetailsCache = HashMap(1),
        ),
        createdAt = logItem.createdAt,
        count = logItem.count ?: logItem.chapters.size,
        manga = logItem.manga,
        isNew = logItem.isNew,
    )

    suspend fun toFeedItems(logItems: List<TrackingLogItem>): List<FeedItem> {
        if (logItems.isEmpty()) {
            return emptyList()
        }
        val mangaIds = logItems.map { it.manga.id }
        val manualOverrides = dataRepository.getOverrides(mangaIds)
        val metadataSelections = dataRepository.getMetadataSourceSelections(mangaIds)
        val trackingDetailsCache = prefetchTrackingDetails(
            buildList { metadataSelections.forEach { _, selection -> add(selection) } },
        )
        val chapterCounts = db.getChaptersDao().findAllByMangaIds(mangaIds)
            .groupBy { it.mangaId }
            .mapValues { it.value.size }
        return logItems.map { logItem ->
            FeedItem(
                id = logItem.id,
                entityId = logItem.entityId,
                preferredLocalMangaId = logItem.preferredLocalMangaId,
                override = resolveDisplayOverride(
                    manga = logItem.manga,
                    manualOverride = manualOverrides[logItem.manga.id],
                    metadataSelection = metadataSelections[logItem.manga.id],
                    trackingDetailsCache = trackingDetailsCache,
                ),
                createdAt = logItem.createdAt,
                count = logItem.count ?: logItem.chapters.size,
                manga = logItem.manga,
                isNew = logItem.isNew,
                totalChapters = chapterCounts[logItem.manga.id] ?: 0,
            )
        }
    }

    fun mapTags(tags: Collection<ContentTag>) = tags.map {
        ChipModel(
            tint = getTagTint(it),
            title = it.title,
            data = it,
        )
    }

    /** Warning tint of a tag title (the shared warn-list), `0` when harmless. */
    @ColorRes
    fun tagTint(title: String): Int = if (isTagWarning(title)) R.color.warning else 0

    private fun isTagWarning(title: String) = settings.isTagsWarningsEnabled && TagWarnings.isWarned(title)

    private suspend fun toCompactListModel(
        manga: Content,
        lookupId: Long?,
        @Options options: Int,
        pinnedIds: Set<Long>?,
        counters: Map<Long, Int>?,
        progress: Map<Long, ReadingProgress>?,
        readingStatuses: Map<Long, ScrobblingStatus>?,
        metadataTrackingService: ScrobblerService?,
        override: ContentOverride?,
    ): ContentCompactListModel {
        val resolvedProgress = lookupId?.let { getProgress(it, options, progress) }
        return ContentCompactListModel(
            manga = manga,
            override = override,
            subtitle = manga.tags.joinToString(", ") { it.title }.ifBlank { null },
            counter = lookupId?.let { getCounter(it, options, counters) } ?: 0,
            progress = resolvedProgress,
            isPinned = lookupId?.let { isPinned(it, options, pinnedIds) } == true,
            metadataTrackingService = metadataTrackingService,
            readingStatus = deriveReadingStatus(lookupId?.let { readingStatuses?.get(it) }, resolvedProgress, manga.state),
        )
    }

    private suspend fun toDetailedListModel(
        manga: Content,
        lookupId: Long?,
        @Options options: Int,
        pinnedIds: Set<Long>?,
        counters: Map<Long, Int>?,
        progress: Map<Long, ReadingProgress>?,
        readingStatuses: Map<Long, ScrobblingStatus>?,
        metadataTrackingService: ScrobblerService?,
        override: ContentOverride?,
    ): ContentDetailedListModel {
        val resolvedProgress = lookupId?.let { getProgress(it, options, progress) }
        return ContentDetailedListModel(
            subtitle = manga.altTitles.firstOrNull(),
            manga = manga,
            override = override,
            counter = lookupId?.let { getCounter(it, options, counters) } ?: 0,
            progress = resolvedProgress,
            isFavorite = lookupId?.let { isFavorite(it, options) } == true,
            isSaved = lookupId?.let { isSaved(it, options) } == true,
            tags = mapTags(manga.tags),
            isPinned = lookupId?.let { isPinned(it, options, pinnedIds) } == true,
            metadataTrackingService = metadataTrackingService,
            readingStatus = deriveReadingStatus(lookupId?.let { readingStatuses?.get(it) }, resolvedProgress, manga.state),
        )
    }

    private suspend fun toGridModel(
        manga: Content,
        lookupId: Long?,
        @Options options: Int,
        pinnedIds: Set<Long>?,
        counters: Map<Long, Int>?,
        progress: Map<Long, ReadingProgress>?,
        readingStatuses: Map<Long, ScrobblingStatus>?,
        metadataTrackingService: ScrobblerService?,
        override: ContentOverride?
    ): ContentGridModel {
        val resolvedProgress = lookupId?.let { getProgress(it, options, progress) }
        return ContentGridModel(
            manga = manga,
            override = override,
            subtitle = manga.altTitles.firstOrNull(),
            counter = lookupId?.let { getCounter(it, options, counters) } ?: 0,
            progress = resolvedProgress,
            isFavorite = lookupId?.let { isFavorite(it, options) } == true,
            isSaved = lookupId?.let { isSaved(it, options) } == true,
            isPinned = lookupId?.let { isPinned(it, options, pinnedIds) } == true,
            metadataTrackingService = metadataTrackingService,
            readingStatus = deriveReadingStatus(lookupId?.let { readingStatuses?.get(it) }, resolvedProgress, manga.state),
        )
    }

    private suspend fun toListModelImpl(
        manga: Content,
        lookupId: Long?,
        mode: ListMode,
        @Options options: Int,
        pinnedIds: Set<Long>? = null,
        counters: Map<Long, Int>? = null,
        progress: Map<Long, ReadingProgress>? = null,
        readingStatuses: Map<Long, ScrobblingStatus>? = null,
        metadataTrackingService: ScrobblerService? = null,
        override: ContentOverride?,
    ): ContentListModel = when (mode) {
        ListMode.LIST -> toCompactListModel(
            manga,
            lookupId,
            options,
            pinnedIds,
            counters,
            progress,
            readingStatuses,
            metadataTrackingService,
            override,
        )
        ListMode.DETAILED_LIST -> toDetailedListModel(
            manga,
            lookupId,
            options,
            pinnedIds,
            counters,
            progress,
            readingStatuses,
            metadataTrackingService,
            override,
        )
        ListMode.GRID,
        ListMode.COMPACT_GRID,
        ListMode.MOVIE_GRID,
        ListMode.COMPACT_MOVIE_GRID -> toGridModel(
            manga,
            lookupId,
            options,
            pinnedIds,
            counters,
            progress,
            readingStatuses,
            metadataTrackingService,
            override,
        )
    }

    private suspend fun getCounters(mangaIds: Collection<Long>, @Options options: Int): Map<Long, Int>? {
        return if (options.isBadgeEnabled(COUNTER)) {
            trackingRepository.getNewChaptersCounts(mangaIds)
        } else {
            null
        }
    }

    private suspend fun getCounter(mangaId: Long, @Options options: Int, counters: Map<Long, Int>?): Int {
        return if (options.isBadgeEnabled(COUNTER)) {
            counters?.get(mangaId) ?: trackingRepository.getNewChaptersCount(mangaId)
        } else {
            0
        }
    }

    private suspend fun getProgress(mangaIds: Collection<Long>, @Options options: Int): Map<Long, ReadingProgress>? {
        return if (options.isBadgeEnabled(PROGRESS)) {
            historyRepository.getProgress(mangaIds, settings.progressIndicatorMode)
        } else {
            null
        }
    }

    private suspend fun getProgress(
        mangaId: Long,
        @Options options: Int,
        progress: Map<Long, ReadingProgress>?,
    ): ReadingProgress? {
        return if (options.isBadgeEnabled(PROGRESS)) {
            progress?.get(mangaId) ?: historyRepository.getProgress(mangaId, settings.progressIndicatorMode)
        } else {
            null
        }
    }

    /**
     * Persisted reading statuses for the batch, or null when the reading-status badge is not
     * selected in any corner — the default path then issues no extra query at all.
     */
    private suspend fun getReadingStatuses(mangaIds: Collection<Long>): Map<Long, ScrobblingStatus>? {
        return if (settings.isReadingStatusBadgeEnabled) {
            dataRepository.getReadingStatuses(mangaIds)
        } else {
            null
        }
    }

    private suspend fun isFavorite(mangaId: Long, @Options options: Int): Boolean {
        return options.isBadgeEnabled(FAVORITE) && favouritesRepository.isFavoriteByWork(mangaId)
    }

    private suspend fun isPinned(mangaId: Long, @Options options: Int, pinnedIds: Set<Long>?): Boolean {
        return pinnedIds?.contains(mangaId) ?: favouritesRepository.isPinned(listOf(mangaId))
    }

    private suspend fun isSaved(mangaId: Long, @Options options: Int): Boolean {
        return options.isBadgeEnabled(SAVED) && mangaId in localContentIndex
    }

    private fun getMetadataTrackingService(
        selection: ContentDataRepository.MetadataSourceSelection?,
    ): ScrobblerService? {
        selection as? ContentDataRepository.MetadataSourceSelection.Tracking
            ?: return null
        return ScrobblerService.entries.firstOrNull { it.id == selection.serviceId }
    }

    private suspend fun prefetchTrackingDetails(
        selections: Collection<ContentDataRepository.MetadataSourceSelection?>,
    ): HashMap<Pair<Int, Long>, TrackingSiteItemDetails?> {
        val keys = selections.mapNotNull { selection ->
            (selection as? ContentDataRepository.MetadataSourceSelection.Tracking)?.let {
                it.serviceId to it.remoteId
            }
        }
        return HashMap<Pair<Int, Long>, TrackingSiteItemDetails?>(keys.size).apply {
            keys.forEach { key -> put(key, null) }
            putAll(trackingSiteCacheRepository.readDetailsSummaries(keys))
        }
    }

    private suspend fun resolveDisplayOverride(
        manga: Content,
        manualOverride: ContentOverride?,
        metadataSelection: ContentDataRepository.MetadataSourceSelection?,
        trackingDetailsCache: MutableMap<Pair<Int, Long>, TrackingSiteItemDetails?>,
    ): ContentOverride? {
        val trackingOverride = (metadataSelection as? ContentDataRepository.MetadataSourceSelection.Tracking)
            ?.let { trackingSelection ->
                val service = ScrobblerService.entries.firstOrNull { it.id == trackingSelection.serviceId }
                    ?: return@let null
                val cacheKey = trackingSelection.serviceId to trackingSelection.remoteId
                val details = if (trackingDetailsCache.containsKey(cacheKey)) {
                    trackingDetailsCache[cacheKey]
                } else {
                    trackingSiteCacheRepository.readDetails(service, trackingSelection.remoteId).also { loaded ->
                        trackingDetailsCache[cacheKey] = loaded
                    }
                }
                ContentOverride(
                    coverUrl = details?.coverUrl?.takeIf { it.isNotBlank() },
                    title = details?.title?.takeIf { it.isNotBlank() },
                    contentRating = null,
                )
            }
        val merged = ContentOverride(
            coverUrl = manualOverride?.coverUrl ?: trackingOverride?.coverUrl,
            title = manualOverride?.title ?: trackingOverride?.title,
            contentRating = manualOverride?.contentRating,
        )
        return if (
            merged.coverUrl == null &&
            merged.title == null &&
            merged.contentRating == null
        ) {
            null
        } else {
            merged
        }
    }

    @ColorRes
    private fun getTagTint(tag: ContentTag): Int {
        return if (isTagWarning(tag.title)) R.color.warning else 0
    }

    private fun Int.isBadgeEnabled(@Options badge: Int) = this and badge == badge

    @Options
    @SuppressLint("WrongConstant")
    private fun getOptions(@Flags flags: Int): Int {
        var options = settings.getContentListBadges() or PROGRESS
        if (settings.isTrackerEnabled) {
            options = options or COUNTER
        }
        options = options and flags.inv()
        return options
    }

    @IntDef(DEFAULTS, NO_SAVED, NO_PROGRESS, NO_FAVORITE, NO_COUNTER, flag = true)
    @Retention(AnnotationRetention.SOURCE)
    annotation class Flags

    @IntDef(NONE, SAVED, FAVORITE, PROGRESS, COUNTER)
    @Retention(AnnotationRetention.SOURCE)
    private annotation class Options

    companion object {

        private const val NONE = 0
        private const val SAVED = 1
        private const val PROGRESS = 2
        private const val FAVORITE = 4
        private const val COUNTER = 8

        const val DEFAULTS = NONE
        const val NO_SAVED = SAVED
        const val NO_PROGRESS = PROGRESS
        const val NO_FAVORITE = FAVORITE
        const val NO_COUNTER = COUNTER
    }
}
