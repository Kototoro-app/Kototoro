package org.skepsun.kototoro.core.parser

import androidx.collection.LongObjectMap
import androidx.collection.MutableLongObjectMap
import androidx.core.net.toUri
import androidx.room.withTransaction
import dagger.Reusable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.TABLE_FAVOURITES
import org.skepsun.kototoro.core.db.TABLE_FAVOURITE_CATEGORIES
import org.skepsun.kototoro.core.db.TABLE_PREFERENCES
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.ContentRating
import org.skepsun.kototoro.core.db.entity.MangaPrefsEntity
import org.skepsun.kototoro.core.db.entity.toEntities
import org.skepsun.kototoro.core.db.entity.toEntity
import org.skepsun.kototoro.core.db.entity.toContent
import org.skepsun.kototoro.core.db.entity.toContentChapters
import org.skepsun.kototoro.core.db.entity.toContentTags
import org.skepsun.kototoro.core.model.ContentIdentityKeys
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.getPreferredBranch
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.os.AppShortcutManager
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderModeOrigin
import org.skepsun.kototoro.core.prefs.ReaderModeSelection
import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.core.ui.util.ReversibleHandle
import org.skepsun.kototoro.core.util.ext.toFileOrNull
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.util.nullIfEmpty
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject
import org.skepsun.kototoro.download.ui.worker.DownloadWorker
import javax.inject.Provider
import org.skepsun.kototoro.tracker.domain.ChapterSnapshotResult
import org.skepsun.kototoro.tracker.domain.rekeyLegacyExtensionWorkInTransaction
import org.skepsun.kototoro.tracker.domain.storeChapterSnapshot
import org.skepsun.kototoro.video.data.VideoDownloadIndex
import org.skepsun.kototoro.video.data.legacyVideoDownloadMoves

@Reusable
class ContentDataRepository @Inject constructor(
    private val db: MangaDatabase,
    private val resolverProvider: Provider<ContentLinkResolver>,
    private val appShortcutManagerProvider: Provider<AppShortcutManager>,
    private val downloadSchedulerProvider: Provider<DownloadWorker.Scheduler>,
    private val storedContentIdentityResolver: StoredContentIdentityResolver,
    private val settings: AppSettings,
    private val videoDownloadIndex: VideoDownloadIndex,
) {

    sealed interface MetadataSourceSelection {
        data object Base : MetadataSourceSelection
        data class Tracking(
            val serviceId: Int,
            val remoteId: Long,
        ) : MetadataSourceSelection
    }

    data class IgnoredTrackingSuggestion(
        val serviceId: Int,
        val remoteId: Long,
    )

    suspend fun saveReaderMode(manga: Content, mode: ReaderMode, origin: ReaderModeOrigin) {
        db.withTransaction {
            val stored = storeContentAndReturn(manga, replaceExisting = false)
            val entity = db.getPreferencesDao().find(stored.id) ?: newEntity(stored.id)
            db.getPreferencesDao().upsert(entity.copy(mode = mode.id, modeOrigin = origin.id))
        }
    }

    /** Forgets the stored mode, so the title follows the default and detection again. */
    suspend fun clearReaderMode(mangaId: Long) {
        db.withTransaction {
            val entity = db.getPreferencesDao().find(mangaId) ?: return@withTransaction
            db.getPreferencesDao().upsert(entity.copy(mode = MODE_NONE, modeOrigin = null))
        }
    }

    suspend fun saveColorFilter(manga: Content, colorFilter: ReaderColorFilter?) {
        db.withTransaction {
            val stored = storeContentAndReturn(manga, replaceExisting = false)
            val entity = db.getPreferencesDao().find(stored.id) ?: newEntity(stored.id)
            db.getPreferencesDao().upsert(
                entity.copy(
                    cfBrightness = colorFilter?.brightness ?: 0f,
                    cfContrast = colorFilter?.contrast ?: 0f,
                    cfInvert = colorFilter?.isInverted == true,
                    cfGrayscale = colorFilter?.isGrayscale == true,
                ),
            )
        }
    }

    suspend fun saveChaptersReversed(manga: Content, isReversed: Boolean) {
        db.withTransaction {
            val stored = storeContentAndReturn(manga, replaceExisting = false)
            val entity = db.getPreferencesDao().find(stored.id) ?: newEntity(stored.id)
            db.getPreferencesDao().upsert(entity.copy(isChaptersReversed = isReversed))
        }
    }

    suspend fun isChaptersReversed(mangaId: Long): Boolean {
        return db.getPreferencesDao().find(mangaId)?.isChaptersReversed == true
    }

    suspend fun resetColorFilters() {
        db.getPreferencesDao().resetColorFilters()
    }

    /** Null when no mode is stored, including rows that only hold a colour filter, an override and the like. */
    suspend fun getReaderMode(mangaId: Long): ReaderModeSelection? {
        val entity = db.getPreferencesDao().find(mangaId) ?: return null
        return ReaderModeSelection(
            mode = ReaderMode.valueOf(entity.mode) ?: return null,
            origin = ReaderModeOrigin.valueOf(entity.modeOrigin),
        )
    }

    suspend fun getColorFilter(mangaId: Long): ReaderColorFilter? {
        return db.getPreferencesDao().find(mangaId)?.getColorFilterOrNull()
    }

    suspend fun getOverride(mangaId: Long): ContentOverride? {
        return db.getPreferencesDao().find(mangaId)?.getOverrideOrNull()
    }

    suspend fun getMetadataSourceSelection(mangaId: Long): MetadataSourceSelection? {
        val entity = db.getPreferencesDao().find(mangaId) ?: return null
        return entity.getMetadataSourceSelectionOrNull()
    }

    suspend fun getMetadataSourceSelections(mangaIds: Collection<Long>): LongObjectMap<MetadataSourceSelection> {
        if (mangaIds.isEmpty()) return MutableLongObjectMap(0)
        val map = MutableLongObjectMap<MetadataSourceSelection>(mangaIds.size)
        val prefs = db.getPreferencesDao().findByIds(mangaIds.distinct())
        for (entity in prefs) {
            map[entity.mangaId] = entity.getMetadataSourceSelectionOrNull() ?: continue
        }
        return map
    }

    suspend fun getIgnoredTrackingSuggestion(mangaId: Long): IgnoredTrackingSuggestion? {
        // Tracking suggestion suppression remains manga-local on purpose.
        // It is a hint for one local manifestation, not a work-owned user state.
        val entity = db.getPreferencesDao().find(mangaId) ?: return null
        val serviceId = entity.ignoredTrackingSuggestionService ?: return null
        val remoteId = entity.ignoredTrackingSuggestionRemoteId ?: return null
        return IgnoredTrackingSuggestion(
            serviceId = serviceId,
            remoteId = remoteId,
        )
    }

    suspend fun getOverrides(): LongObjectMap<ContentOverride> {
        val map = MutableLongObjectMap<ContentOverride>()
        db.getPreferencesDao().getOverrides().forEach { entity ->
            entity.getOverrideOrNull()?.let {
                map[entity.mangaId] = it
            }
        }
        return map
    }

    suspend fun getOverrides(mangaIds: Collection<Long>): LongObjectMap<ContentOverride> {
        if (mangaIds.isEmpty()) return MutableLongObjectMap(0)
        val distinctMangaIds = mangaIds.distinct()
        val result = MutableLongObjectMap<ContentOverride>(distinctMangaIds.size)
        db.getPreferencesDao().findByIds(distinctMangaIds).forEach { prefs ->
            prefs.getOverrideOrNull()?.let { result[prefs.mangaId] = it }
        }
        return result
    }

    suspend fun getReadingStatus(mangaId: Long): ScrobblingStatus? {
        return db.getPreferencesDao().find(mangaId)?.readingStatus?.let(ScrobblingStatus::valueOf)
    }

    /** Batch form of [getReadingStatus]: only works with a persisted reading status are returned. */
    suspend fun getReadingStatuses(mangaIds: Collection<Long>): Map<Long, ScrobblingStatus> {
        if (mangaIds.isEmpty()) return emptyMap()
        return db.getPreferencesDao().findByIds(mangaIds).mapNotNull { entity ->
            entity.readingStatus
                ?.let { name -> runCatching { ScrobblingStatus.valueOf(name) }.getOrNull() }
                ?.let { status -> entity.mangaId to status }
        }.toMap()
    }

    fun observeReadingStatus(mangaId: Long): Flow<ScrobblingStatus?> {
        return db.invalidationTracker.createFlow(
            tables = arrayOf(TABLE_PREFERENCES),
            emitInitialState = true,
        )
            .map { getReadingStatus(mangaId) }
            .distinctUntilChanged()
    }

    suspend fun setReadingStatus(
        mangaId: Long,
        status: ScrobblingStatus?,
    ) {
        db.withTransaction {
            val dao = db.getPreferencesDao()
            val entity = dao.find(mangaId) ?: newEntity(mangaId)
            dao.upsert(
                entity.copy(
                    readingStatus = status?.name,
                ),
            )
        }
    }

    suspend fun setOverride(manga: Content, override: ContentOverride?) {
        db.withTransaction {
            val stored = storeContentAndReturn(manga, replaceExisting = false)
            val normalizedOverride = override.normalized()
            val dao = db.getPreferencesDao()
            val entity = dao.find(stored.id) ?: newEntity(stored.id)
            dao.upsert(
                entity.copy(
                    titleOverride = normalizedOverride?.title,
                    coverUrlOverride = normalizedOverride?.coverUrl,
                    contentRatingOverride = normalizedOverride?.contentRating?.name,
                ),
            )
            // Sync the manga table's nsfw/content_rating columns so SQL-level filters
            // (e.g. HistoryDao "manga.nsfw = 1") respect the manual override.
            val effectiveRating = normalizedOverride?.contentRating ?: stored.contentRating
            val effectiveNsfw = stored.copy(contentRating = effectiveRating).isNsfw()
            db.getMangaDao().updateContentRating(stored.id, effectiveNsfw, effectiveRating?.name)
        }
    }

    /**
     * Marks stored works as adult or safe at once, like the details page does for one. Works that already show the
     * wanted mark are left alone. Returns how many changed and a handle that puts them back.
     */
    suspend fun setNsfw(mangaIds: Collection<Long>, isNsfw: Boolean): Pair<Int, ReversibleHandle> {
        val rating = (if (isNsfw) ContentRating.ADULT else ContentRating.SAFE).name
        val previous = db.withTransaction {
            val prefs = db.getPreferencesDao()
            db.getMangaDao().findEntitiesByIds(mangaIds.distinct()).filter { it.isNsfw != isNsfw }.map { manga ->
                val entity = prefs.find(manga.id) ?: newEntity(manga.id)
                prefs.upsert(entity.copy(contentRatingOverride = rating))
                db.getMangaDao().updateContentRating(manga.id, isNsfw, rating)
                manga to entity.contentRatingOverride
            }
        }
        return previous.size to ReversibleHandle {
            db.withTransaction {
                val prefs = db.getPreferencesDao()
                for ((manga, override) in previous) {
                    // A mark set in the meantime wins over the undo.
                    val entity = prefs.find(manga.id)?.takeIf { it.contentRatingOverride == rating } ?: continue
                    prefs.upsert(entity.copy(contentRatingOverride = override))
                    db.getMangaDao().updateContentRating(manga.id, manga.isNsfw, manga.contentRating)
                }
            }
        }
    }

    suspend fun setMetadataSourceSelection(
        mangaId: Long,
        selection: MetadataSourceSelection?,
    ) {
        upsertLegacyMetadataSourceSelection(
            mangaId = mangaId,
            selection = selection,
        )
    }

    suspend fun setIgnoredTrackingSuggestion(
        mangaId: Long,
        suggestion: IgnoredTrackingSuggestion?,
    ) {
        db.withTransaction {
            val dao = db.getPreferencesDao()
            val entity = dao.find(mangaId) ?: newEntity(mangaId)
            dao.upsert(
                entity.copy(
                    ignoredTrackingSuggestionService = suggestion?.serviceId,
                    ignoredTrackingSuggestionRemoteId = suggestion?.remoteId,
                ),
            )
        }
    }

    fun observeColorFilter(mangaId: Long): Flow<ReaderColorFilter?> {
        return db.getPreferencesDao().observe(mangaId)
            .map { it?.getColorFilterOrNull() }
            .distinctUntilChanged()
    }

    fun observeDisplayPreferencesChanges(): Flow<Int> {
        return db.invalidationTracker.createFlow(
            tables = arrayOf(TABLE_PREFERENCES),
            emitInitialState = true,
        )
            .map { displayPreferencesSignature() }
            .distinctUntilChanged()
    }

    private suspend fun displayPreferencesSignature(): Int {
        var result = 1
        db.getPreferencesDao().findDisplayPreferenceRows().forEach { prefs ->
            result = 31 * result + prefs.mangaId.hashCode()
            result = 31 * result + prefs.titleOverride.hashCode()
            result = 31 * result + prefs.coverUrlOverride.hashCode()
            result = 31 * result + prefs.contentRatingOverride.hashCode()
            result = 31 * result + prefs.metadataSourceKind.hashCode()
            result = 31 * result + prefs.metadataSourceService.hashCode()
            result = 31 * result + prefs.metadataSourceRemoteId.hashCode()
        }
        return result
    }

    suspend fun findContentById(mangaId: Long, withChapters: Boolean): Content? {
        val chapters = if (withChapters) {
            db.getChaptersDao().findAll(mangaId).takeUnless { it.isEmpty() }
        } else {
            null
        }
        return db.getMangaDao().find(mangaId)?.toContent(chapters)
    }

    suspend fun findPreferredLocalContentById(mangaId: Long, withChapters: Boolean): Content? {
        return findContentById(mangaId, withChapters)
    }

    suspend fun findDisplayContentById(mangaId: Long, withChapters: Boolean): Content? {
        return findContentById(mangaId, withChapters)
    }

    suspend fun findContentByPublicUrl(publicUrl: String): Content? {
        return db.getMangaDao().findByPublicUrl(publicUrl)?.toContent()
    }

    suspend fun resolveIntent(intent: ContentIntent, withChapters: Boolean): Content? {
        val mangaId = intent.mangaId
        val intentManga = intent.manga
        if (mangaId != 0L) {
            findContentById(mangaId, withChapters)?.let { cached ->
                if (intentManga == null || cached.hasSameRemoteIdentity(intentManga)) {
                    return cached
                }
            }
        }
        if (intentManga != null) {
            val resolved = storedContentIdentityResolver.resolveStoredContent(intentManga)
            if (resolved.id != intentManga.id) {
                findContentById(resolved.id, withChapters)?.let { cached ->
                    if (cached.hasSameRemoteIdentity(intentManga)) {
                        return cached
                    }
                }
            }
            return resolved.withCachedChaptersIfNeeded(withChapters)
        }
        intent.uri?.let { return resolverProvider.get().resolve(it).withCachedChaptersIfNeeded(withChapters) }
        return null
    }

    private fun Content.hasSameRemoteIdentity(other: Content): Boolean {
        if (source.name != other.source.name) {
            return false
        }
        if (other.url.isBlank() && other.publicUrl.isBlank()) {
            // Display stubs (feed / favourites / history cards, reader snapshots) are built without
            // urls on purpose, so there is no remote identity to compare. They must not shadow the
            // stored content: the source resolves details through the stored url, and an empty one
            // makes parsers such as Komiic query with an empty comic id.
            return true
        }
        val hasSameUrl = url.isNotBlank() && url == other.url
        val hasSamePublicUrl = publicUrl.isNotBlank() && publicUrl == other.publicUrl
        return hasSameUrl || hasSamePublicUrl
    }

    suspend fun storeContent(manga: Content, replaceExisting: Boolean) {
        storeContentAndReturn(manga, replaceExisting)
    }

    suspend fun storeContentAndReturn(manga: Content, replaceExisting: Boolean): Content {
        return db.withTransaction {
            // Progress saves hand over whatever the reader was opened with; keep the stored remote
            // identity so a url-less stub cannot erase it.
            val stored = storedContentIdentityResolver.resolveStoredContent(
                storedContentIdentityResolver.preserveStoredRemoteIdentity(manga),
            )
            if (!replaceExisting && db.getMangaDao().find(stored.id) != null) {
                return@withTransaction stored
            }
            // avoid storing local manga if remote one is already stored
            val existing = if (stored.isLocal) {
                db.getMangaDao().find(stored.id)?.manga
            } else {
                null
            }
            if (existing == null || existing.source == stored.source.name) {
                val tags = stored.tags.toEntities()
                db.getTagsDao().upsert(tags)
                db.getMangaDao().upsert(stored.toEntity(), tags)
                if (!stored.isLocal) {
                    storeChapters(stored)
                }
            }
            stored
        }
    }

    suspend fun resolveStoredContent(content: Content): Content {
        return storedContentIdentityResolver.resolveStoredContent(content)
    }

    suspend fun resolveStoredListIdentities(
        contents: List<Content>,
    ): Map<Int, StoredContentIdentityResolver.ResolvedListIdentity> {
        return storedContentIdentityResolver.resolveStoredListIdentities(contents)
    }

    private val pendingLegacyRecoveryIds = java.util.Collections.synchronizedSet(HashSet<Long>())

    suspend fun rekeyLegacyExtensionWorkIfNeeded(mangaId: Long): Boolean {
        if (mangaId == 0L) return false
        val upgraded = db.withTransaction {
            db.rekeyLegacyExtensionWorkInTransaction(mangaId)
        }
        if (upgraded) {
            pendingLegacyRecoveryIds += mangaId
        }
        upgradeVideoDownloads(mangaId)
        return upgraded
    }

    /**
     * Keeps downloaded videos findable once the stored chapters of [mangaId] carry their upgraded IDs. Runs after the
     * chapters are committed and on every later save, so an interrupted upgrade is completed by the next one.
     */
    private suspend fun upgradeVideoDownloads(mangaId: Long) {
        val legacyIds = videoDownloadIndex.getLegacyChapterIds(mangaId)
        if (legacyIds.isEmpty()) return
        val manga = db.getMangaDao().find(mangaId)?.manga ?: return
        if (!MihonModelRules.isExtensionSourceName(manga.source)) return
        val moves = legacyVideoDownloadMoves(legacyIds, db.getChaptersDao().findAll(mangaId), manga.url)
        videoDownloadIndex.moveChapters(mangaId, moves)
    }

    fun hasPendingLegacyRecovery(mangaId: Long): Boolean = mangaId in pendingLegacyRecoveryIds

    suspend fun updateContentSnapshot(manga: Content): Content {
        return updateContentSnapshot(manga, suppressRecoveredLegacyCollisions = false)
    }

    suspend fun updateContentSnapshot(
        manga: Content,
        suppressRecoveredLegacyCollisions: Boolean,
    ): Content {
        return db.withTransaction {
            upsertContentSnapshot(resolveStoredContent(manga)).also { stored ->
                if (!stored.isLocal) storeChapters(stored, suppressRecoveredLegacyCollisions)
            }
        }.also { upgradeVideoDownloads(it.id) }
    }

    suspend fun updateContentSnapshotAtAnchor(manga: Content, anchorMangaId: Long): Content =
        storeCheckedSnapshot(manga, anchorMangaId).first

    /**
     * [updateContentSnapshotAtAnchor] for a check, which needs to know what storing the chapter list found: the
     * new chapters recorded as updates, or that the list was not stored (see [storeChapterSnapshot]). The result is
     * null when no chapter list was stored at all.
     */
    suspend fun storeCheckedSnapshot(manga: Content, anchorMangaId: Long): Pair<Content, ChapterSnapshotResult?> {
        return db.withTransaction {
            check(db.getMangaDao().contains(anchorMangaId)) { "Unknown anchor manga: $anchorMangaId" }
            val stored = upsertContentSnapshot(manga.copy(id = anchorMangaId))
            stored to if (stored.isLocal) null else storeChapters(stored)
        }.also { upgradeVideoDownloads(anchorMangaId) }
    }

    private suspend fun upsertContentSnapshot(stored: Content): Content {
        val manga = storedContentIdentityResolver.preserveStoredRemoteIdentity(stored)
        val tags = manga.tags.toEntities()
        db.getTagsDao().upsert(tags)
        db.getMangaDao().upsert(manga.toEntity(), tags)
        return manga
    }

    /**
     * Stores the chapter list of a remote [manga], which records the new chapters of a tracked work as updates
     * wherever the list came from: a check, the details page or the reader. Null when [manga] carries no list.
     */
    private suspend fun storeChapters(
        manga: Content,
        suppressRecoveredLegacyCollisions: Boolean = false,
    ): ChapterSnapshotResult? {
        val chapters = manga.chapters ?: return null
        val suppress = suppressRecoveredLegacyCollisions || manga.id in pendingLegacyRecoveryIds
        val result = db.storeChapterSnapshot(
            mangaId = manga.id,
            workTitle = manga.title,
            chapters = chapters.withIndex().toEntities(manga.id).withSourceLinks(manga.id),
            now = System.currentTimeMillis(),
            fallbackBranch = manga.getPreferredBranch(null),
            markDuplicatesRead = settings.isTrackerMarkDuplicatesRead,
            suppressRecoveredLegacyCollisions = suppress,
        )
        if (result !is ChapterSnapshotResult.Incomplete && chapters.isNotEmpty()) {
            pendingLegacyRecoveryIds.remove(manga.id)
        }
        return result
    }

    /**
     * The reader saves its chapter list with the downloads merged in. Their file links must not replace what the source
     * said about these chapters: once a download is gone, the chapter is read from the source again.
     */
    private suspend fun List<ChapterEntity>.withSourceLinks(mangaId: Long): List<ChapterEntity> {
        if (none { it.url.isLocalChapterUrl() }) return this
        val stored = db.getChaptersDao().findAll(mangaId)
            .filterNot { it.url.isLocalChapterUrl() }
            .associateBy { it.chapterId }
        return map { chapter ->
            if (chapter.url.isLocalChapterUrl()) {
                stored[chapter.chapterId]?.copy(index = chapter.index) ?: chapter
            } else {
                chapter
            }
        }
    }

    suspend fun gcChaptersCache() {
        db.getChaptersDao().gc()
    }

    suspend fun findTags(source: ContentSource): Set<ContentTag> {
        return db.getTagsDao().findTags(source.name).toContentTags()
    }

    fun observeAllTagTitles(): Flow<List<String>> = db.getTagsDao().observeAllTitles()

    suspend fun cleanupLocalContent() {
        val dao = db.getMangaDao()
        val broken = listOf(LocalMangaSource.name, org.skepsun.kototoro.core.model.LocalNovelSource.name, org.skepsun.kototoro.core.model.LocalVideoSource.name)
            .flatMap { dao.findAllBySource(it) }
            .filter { x -> x.manga.url.toUri().toFileOrNull()?.exists() == false }
        if (broken.isNotEmpty()) {
            dao.delete(broken.map { it.manga })
        }
    }

    suspend fun cleanupDatabase() {
        // The Downloads list is built from WorkManager records and drops entries whose manga row is gone,
        // so works with no history/favourite (e.g. a downloaded but unwatched video) must keep their row.
        val downloadedContentIds = downloadSchedulerProvider.get().getTrackedContentIds()
        db.withTransaction {
            gcChaptersCache()
            val idsFromShortcuts = appShortcutManagerProvider.get().getContentShortcuts()
            val preservedLocalIds = idsFromShortcuts.mapNotNullTo(LinkedHashSet()) { shortcutId ->
                findDisplayContentById(shortcutId, withChapters = false)?.id
                    ?: findContentById(shortcutId, withChapters = false)?.id
            }
            preservedLocalIds += downloadedContentIds
            db.getMangaDao().cleanup(preservedLocalIds)
        }
    }

    fun observeOverridesTrigger(emitInitialState: Boolean) = db.invalidationTracker.createFlow(
        tables = arrayOf(TABLE_PREFERENCES),
        emitInitialState = emitInitialState,
    )

    fun observeFavoritesTrigger(emitInitialState: Boolean) = db.invalidationTracker.createFlow(
        tables = arrayOf(TABLE_FAVOURITES, TABLE_FAVOURITE_CATEGORIES),
        emitInitialState = emitInitialState,
    )

    private suspend fun Content.withCachedChaptersIfNeeded(flag: Boolean): Content = if (flag && !isLocal && chapters.isNullOrEmpty()) {
        val stored = db.getMangaDao().find(id)?.manga
        val hasIdentityMismatch = stored != null &&
            stored.source.isNotBlank() &&
            (url.isNotBlank() || publicUrl.isNotBlank()) &&
            !ContentIdentityKeys.hasSameIdentity(
                source = stored.source,
                url = stored.url,
                publicUrl = stored.publicUrl,
                otherSource = source.name,
                otherUrl = url,
                otherPublicUrl = publicUrl,
            )
        if (hasIdentityMismatch) {
            this
        } else {
            val cachedChapters = db.getChaptersDao().findAll(id)
            if (cachedChapters.isEmpty()) {
                this
            } else {
                copy(chapters = cachedChapters.toContentChapters())
            }
        }
    } else {
        this
    }

    private fun MangaPrefsEntity.getColorFilterOrNull(): ReaderColorFilter? {
        return if (cfBrightness != 0f || cfContrast != 0f || cfInvert || cfGrayscale || cfBookEffect) {
            ReaderColorFilter(
                brightness = cfBrightness,
                contrast = cfContrast,
                isInverted = cfInvert,
                isGrayscale = cfGrayscale,
                isBookBackground = cfBookEffect
            )
        } else {
            null
        }
    }

    private fun MangaPrefsEntity.getOverrideOrNull(): ContentOverride? {
        return if (titleOverride.isNullOrEmpty() && coverUrlOverride.isNullOrEmpty() && contentRatingOverride.isNullOrEmpty()) {
            null
        } else {
            ContentOverride(
                coverUrl = coverUrlOverride?.nullIfEmpty(),
                title = titleOverride?.nullIfEmpty(),
                contentRating = ContentRating(contentRatingOverride),
            )
        }
    }

    private fun MangaPrefsEntity.getMetadataSourceSelectionOrNull(): MetadataSourceSelection? {
        return metadataSourceSelectionOrNull(
            metadataSourceKind = metadataSourceKind,
            metadataSourceService = metadataSourceService,
            metadataSourceRemoteId = metadataSourceRemoteId,
        )
    }

    private fun metadataSourceSelectionOrNull(
        metadataSourceKind: String?,
        metadataSourceService: Int?,
        metadataSourceRemoteId: Long?,
    ): MetadataSourceSelection? {
        return when (metadataSourceKind) {
            null -> null
            "base" -> MetadataSourceSelection.Base
            "tracking" -> {
                val serviceId = metadataSourceService ?: return null
                val remoteId = metadataSourceRemoteId ?: return null
                MetadataSourceSelection.Tracking(
                    serviceId = serviceId,
                    remoteId = remoteId,
                )
            }
            else -> null
        }
    }

    private suspend fun upsertLegacyMetadataSourceSelection(
        mangaId: Long,
        selection: MetadataSourceSelection?,
    ) {
        val trackingSelection = selection.toTrackingSelectionOrNull()
        val dao = db.getPreferencesDao()
        val entity = dao.find(mangaId) ?: newEntity(mangaId)
        dao.upsert(
            entity.copy(
                metadataSourceKind = selection.toMetadataSourceKind(),
                metadataSourceService = trackingSelection?.serviceId,
                metadataSourceRemoteId = trackingSelection?.remoteId,
            ),
        )
    }

    private fun MetadataSourceSelection?.toMetadataSourceKind(): String? {
        return when (this) {
            null -> null
            MetadataSourceSelection.Base -> "base"
            is MetadataSourceSelection.Tracking -> "tracking"
        }
    }

    private fun MetadataSourceSelection?.toTrackingSelectionOrNull(): MetadataSourceSelection.Tracking? {
        return this as? MetadataSourceSelection.Tracking
    }

    private fun newEntity(mangaId: Long) = MangaPrefsEntity(
        mangaId = mangaId,
        mode = MODE_NONE,
        cfBrightness = ReaderColorFilter.EMPTY.brightness,
        cfContrast = ReaderColorFilter.EMPTY.contrast,
        cfInvert = ReaderColorFilter.EMPTY.isInverted,
        cfGrayscale = ReaderColorFilter.EMPTY.isGrayscale,
        cfBookEffect = ReaderColorFilter.EMPTY.isBookBackground,
        titleOverride = null,
        coverUrlOverride = null,
        contentRatingOverride = null,
        metadataSourceKind = null,
        metadataSourceService = null,
        metadataSourceRemoteId = null,
        readingStatus = null,
        ignoredTrackingSuggestionService = null,
        ignoredTrackingSuggestionRemoteId = null,
    )

    private fun ContentOverride?.normalized(): ContentOverride? {
        return this?.let {
            val normalized = ContentOverride(
                coverUrl = it.coverUrl?.nullIfEmpty(),
                title = it.title?.nullIfEmpty(),
                contentRating = it.contentRating,
            )
            if (normalized.coverUrl == null && normalized.title == null && normalized.contentRating == null) {
                null
            } else {
                normalized
            }
        }
    }

    private companion object {

        /** Not a [ReaderMode] id: the row holds other settings of the title, but no mode. */
        const val MODE_NONE = -1
    }
}
