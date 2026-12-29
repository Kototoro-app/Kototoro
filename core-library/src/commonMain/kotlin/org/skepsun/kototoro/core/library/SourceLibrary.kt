package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.history.domain.ChapterOrder
import org.skepsun.kototoro.history.domain.furthestReadChapterId
import androidx.room.immediateTransaction
import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import org.skepsun.kototoro.bookmarks.data.BookmarkEntity
import org.skepsun.kototoro.bookmarks.domain.novelBookmarkProgress
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.*
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.tracker.domain.completeUpdateChapter
import org.skepsun.kototoro.tracker.domain.rekeyLegacyExtensionWorkInTransaction
import org.skepsun.kototoro.tracker.domain.storeChapterSnapshot
import org.skepsun.kototoro.tracker.domain.ChapterSnapshotResult
import org.skepsun.kototoro.tracker.domain.recomputeLegacyUpdateCounter
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.migration.domain.HistoryChapterRemap
import org.skepsun.kototoro.migration.domain.MigrationChapter
import org.skepsun.kototoro.suggestions.domain.LibraryWork
import org.skepsun.kototoro.suggestions.domain.RankedSuggestion
import org.skepsun.kototoro.suggestions.domain.SuggestionDirection
import org.skepsun.kototoro.migration.domain.MigrationContentInput
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.domain.MigrationPlanRules
import org.skepsun.kototoro.migration.domain.requireMappedReferences
import org.skepsun.kototoro.migration.domain.requireTransferableData
import org.skepsun.kototoro.migration.domain.MigrationSnapshot
import org.skepsun.kototoro.stats.domain.ReadingStatsPeriod
import org.skepsun.kototoro.migration.domain.DuplicateGroupingRules
import org.skepsun.kototoro.migration.domain.LibraryDuplicateGroup
import org.skepsun.kototoro.stats.domain.ReadingStatsWindow
import org.skepsun.kototoro.stats.domain.StatsContentKind
import org.skepsun.kototoro.stats.domain.deriveReadingStatistics

/** Platform DTO projection over the existing shared schema, with no parallel library or history database. */
class SourceLibrary(
    private val database: MangaDatabase,
    /** The clock the reading stop measures with; a host that has one already passes it, tests move it. */
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val sourceLookup: (String) -> SourceRef?,
) {
    /** Android keeps its collector in the reader view model; the library holds the open stop for the host instead. */
    private val readingSessions = ReadingSessionTracker(clock)

    /**
     * Android's `stats_on`. With statistics switched off the reader still saves history and progress, but the tracker
     * writes no session or statistics row — Android's `StatsCollector` is simply not attached. The host keeps this in
     * step with its own services setting; it starts on, which is Android's default.
     */
    var statsRecording: Boolean = true

    /** Apply the same duplicate-chapter policy to every chapter-list write, including details and reader saves. */
    var markDuplicateChaptersRead: Boolean = false

    /** Works whose stored chapters were locally upgraded from legacy 32-bit IDs and await one recovery save. */
    private val pendingLegacyRecoveryMutex = Mutex()
    private val pendingLegacyRecoveryIds = HashSet<Long>()

    suspend fun favourites(withChapters: Boolean = true): List<SourceContent> = database.getFavouritesDao()
        .findAllWithActiveCategory(0, Int.MAX_VALUE).distinctBy { it.manga.id }
        .map { content(it.manga, it.tags, withChapters) }

    suspend fun history(withChapters: Boolean = true): List<SourceContent> = database.getHistoryDao().findRecent(200)
        .map { content(it.manga, it.tags, withChapters) }

    suspend fun progress(id: Long): HistoryEntity? = database.getHistoryDao().find(id)

    /**
     * Re-anchors remote works from a source listing to their already-stored DB row by `(source, url)` /
     * `(source, publicUrl)`, keeping existing desktop/iOS library rows intact across identity hash upgrades.
     * Items whose own stored row already matches keep their existing ID without scanning URLs.
     */
    suspend fun resolveStoredContents(contents: List<SourceContent>): List<SourceContent> {
        if (contents.isEmpty()) return contents
        val dao = database.getMangaDao()
        val ids = contents.mapNotNull { it.id.takeIf { id -> id != 0L } }.distinct()
        val byId = if (ids.isEmpty()) emptyMap() else dao.findEntitiesByIds(ids).associateBy { it.id }
        val unmatchedIndices = ArrayList<Int>()
        for (i in contents.indices) {
            val item = contents[i]
            val existing = byId[item.id]
            if (existing != null && hasSameIdentity(existing, item)) continue
            if (item.url.isNotBlank() || item.publicUrl.isNotBlank()) {
                unmatchedIndices += i
            }
        }
        if (unmatchedIndices.isEmpty()) return contents
        val urls = unmatchedIndices.mapNotNull { contents[it].url.takeIf(String::isNotBlank) }.distinct()
        val publicUrls = unmatchedIndices.mapNotNull { contents[it].publicUrl.takeIf(String::isNotBlank) }.distinct()
        val byUrl = if (urls.isEmpty()) {
            emptyMap()
        } else {
            urls.chunked(500)
                .flatMap { dao.findLanInternalUrls(it) }
                .groupBy({ it.source to it.url }, { it.id })
                .mapValues { it.value.min() }
        }
        val publicUrlCounts = HashMap<Pair<String, String>, Int>()
        for (idx in unmatchedIndices) {
            val item = contents[idx]
            if (item.publicUrl.isNotBlank()) {
                val key = item.source.name to item.publicUrl
                publicUrlCounts[key] = (publicUrlCounts[key] ?: 0) + 1
            }
        }
        val byPublicUrl = if (publicUrls.isEmpty()) {
            emptyMap()
        } else {
            publicUrls.chunked(500)
                .flatMap { dao.findLanIdentities(it) }
                .groupBy({ it.source to it.publicUrl }, { it.id })
                .filterValues { it.size == 1 }
                .mapValues { it.value.single() }
        }
        val usedStoredIds = HashSet<Long>(contents.size)
        for (item in contents) {
            val existing = byId[item.id]
            if (existing != null && hasSameIdentity(existing, item)) {
                usedStoredIds += item.id
            }
        }
        val unmatchedSet = unmatchedIndices.toHashSet()
        return contents.mapIndexed { index, item ->
            if (index !in unmatchedSet) return@mapIndexed item
            val uniquePublicKey = item.publicUrl.takeIf(String::isNotBlank)?.let { item.source.name to it }
                ?.takeIf { publicUrlCounts[it] == 1 }
            val matchedId = item.url.takeIf(String::isNotBlank)?.let { byUrl[item.source.name to it] }
                ?: uniquePublicKey?.let { byPublicUrl[it] }
            if (matchedId != null && matchedId != item.id && usedStoredIds.add(matchedId)) {
                item.copy(id = matchedId)
            } else {
                item
            }
        }
    }

    suspend fun resolveStoredContent(content: SourceContent): SourceContent =
        resolveStoredContents(listOf(content)).single()

    suspend fun rekeyLegacyExtensionWork(mangaId: Long): Boolean {
        if (mangaId == 0L) return false
        val upgraded = database.useWriterConnection { connection ->
            connection.immediateTransaction { database.rekeyLegacyExtensionWorkInTransaction(mangaId) }
        }
        if (upgraded) {
            pendingLegacyRecoveryMutex.withLock { pendingLegacyRecoveryIds += mangaId }
        }
        return upgraded
    }

    /** Collection pages can defer full chapter lists; last-read captions and progress stay in the snapshot. */
    suspend fun snapshot(
        history: Boolean = false,
        withChapters: Boolean = true,
    ): SourceLibrarySnapshot = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            val categories = database.getFavouriteCategoriesDao().findAll()
            val categoryIds = categories.map { it.categoryId.toLong() }.toSet()
            val memberships = database.getFavouritesDao().findAllActiveEntries()
                .filter { membership -> membership.categoryId in categoryIds }
                .groupBy { it.mangaId }
            val items = if (history) history(withChapters) else favourites(withChapters)
            val ids = items.map { it.id }
            // Room expands `IN (:ids)` into a literal list, so an empty shelf has to skip the bulk queries.
            val progress = if (ids.isEmpty()) {
                emptyMap()
            } else {
                database.getHistoryDao().findAllByMangaIds(ids).associateBy { it.mangaId }
            }
            // The macro filters read the same rows Android's snapshot carries: the stored nsfw flag and the
            // update checker's new-chapter counter. Both are one bulk query, not a per-card lookup.
            val nsfwIds: Set<Long> = if (ids.isEmpty()) {
                emptySet()
            } else {
                database.getMangaDao().findEntitiesByIds(ids)
                    .mapNotNullTo(HashSet()) { if (it.isNsfw) it.id else null }
            }
            val newChapters: Map<Long, Int> = if (ids.isEmpty()) {
                emptyMap()
            } else {
                database.getTracksDao().findNewChapters(ids).associate { it.mangaId to it.count }
            }
            // One lookup of just the chapters being read; works can hold thousands of chapters each.
            val chapters = if (history && progress.isNotEmpty()) {
                database.getChaptersDao().findReadingByMangaIds(progress.keys)
                    .associateBy { it.mangaId to it.chapterId }
            } else emptyMap()
            SourceLibrarySnapshot(items.map { item ->
                val member = memberships[item.id].orEmpty()
                val reading = progress[item.id]
                SourceLibraryEntry(item, member.map { it.categoryId }.toSet(),
                    if (history) reading?.updatedAt ?: 0L else member.maxOfOrNull { it.updatedAt } ?: 0L,
                    reading?.updatedAt, reading?.percent,
                    reading?.let { chapters[item.id to it.chapterId] }
                        ?.let { SourceLibraryChapter(it.title, it.number, it.sourceData) },
                    item.id in nsfwIds, newChapters[item.id] ?: 0,
                    // A work can sit in several categories; Android's DAO reads MAX(pinned), i.e. any row may pin it.
                    isPinned = member.any { it.isPinned },
                    folders = member.mapNotNull { m -> m.folder?.takeIf(String::isNotBlank)?.let { m.categoryId to it } }.toMap())
            }, categories.map { SourceLibraryCategory(it.categoryId.toLong(), it.title) })
        }
    }

    /** The tab rail in Android's category order; cheap enough to re-read after every edit. */
    suspend fun categories(): List<SourceLibraryCategory> = database.getFavouriteCategoriesDao().findAll()
        .map { SourceLibraryCategory(it.categoryId.toLong(), it.title) }

    /**
     * Android's favourites-category screen lives in the shared layer so every platform edits the same rows:
     * creating appends to the tab rail, renaming only touches the title, and deleting takes the memberships
     * with it (the work itself stays favourited nowhere, exactly like Android's `removeCategories`).
     */
    suspend fun createCategory(
        title: String,
        order: ListSortOrder = ListSortOrder.NEWEST,
        track: Boolean = false,
        onShelf: Boolean = true,
    ): Long {
        val name = title.trim()
        require(name.isNotEmpty()) { "a category needs a title" }
        val dao = database.getFavouriteCategoriesDao()
        return dao.insert(FavouriteCategoryEntity(
            categoryId = 0,
            createdAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
            sortKey = dao.getNextSortKey(),
            title = name,
            order = order.name,
            track = track,
            isVisibleInLibrary = onShelf,
            deletedAt = 0L,
        )).toLong()
    }

    suspend fun renameCategory(id: Long, title: String) {
        val name = title.trim()
        require(name.isNotEmpty()) { "a category needs a title" }
        val dao = database.getFavouriteCategoriesDao()
        val stored = dao.findIncludingDeleted(id) ?: return
        dao.update(id, name, stored.order, stored.track, stored.isVisibleInLibrary)
    }

    suspend fun setCategoryTracking(id: Long, enabled: Boolean) =
        database.getFavouriteCategoriesDao().updateTracking(id, enabled)

    suspend fun setCategoryVisibility(id: Long, visible: Boolean) =
        database.getFavouriteCategoriesDao().updateVisibility(id, visible)

    suspend fun removeCategories(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                for (id in ids.distinct()) {
                    database.getFavouritesDao().deleteAll(id)
                    database.getFavouriteCategoriesDao().delete(id)
                }
                database.getChaptersDao().gc()
            }
        }
    }

    suspend fun reorderCategories(orderedIds: List<Long>) {
        val dao = database.getFavouriteCategoriesDao()
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                for ((index, id) in orderedIds.withIndex()) {
                    dao.updateSortKey(id, index)
                }
            }
        }
    }

    suspend fun bookmarks(contentId: Long): List<SourceBookmark> = database.getBookmarksDao().observe(contentId)
        .first().map { it.desktopBookmark() }

    /**
     * Android's `BookmarksRepository.observeBookmarks()`: every work that has saved positions, with those positions.
     * One joined read, so a shelf of the whole table does not ask the source for anything; works come back without
     * chapters, which only the reader needs. Groups keep the DAO's per-work `percent` order. Chapter titles are
     * resolved from this work's chapter table in one more read, because the sections hold works that are not open.
     */
    suspend fun bookmarkGroups(): List<SourceBookmarkGroup> {
        val rows = database.getBookmarksDao().observe().first()
        val chapters = database.getChaptersDao()
            .findByIds(rows.values.flatten().mapTo(HashSet()) { it.chapterId })
            .associateBy { it.chapterId }
        return rows.map { (row, saved) ->
            SourceBookmarkGroup(content(row.manga, row.tags, withChapters = false),
                saved.map { entity ->
                    val chapter = chapters[entity.chapterId]
                    entity.desktopBookmark().copy(chapterTitle = chapter?.title.orEmpty(), chapterSourceData = chapter?.sourceData)
                })
        }
    }

    /**
     * Android's `removeBookmarks(ids)` for cards held across works: one transaction, by page id, so a grid can drop a
     * whole selection without re-reading each work. Returns how many rows are gone.
     */
    suspend fun removeBookmarks(pageIds: Collection<Long>): Int = database.useWriterConnection { connection ->
        connection.immediateTransaction {
            val dao = database.getBookmarksDao()
            pageIds.distinct().sumOf { dao.delete(it) }
        }
    }

    /** Toggle by reading position, as Android does, even if a source regenerates its page id. */
    suspend fun toggleBookmark(content: SourceContent, chapter: SourceChapter, page: SourcePage,
        index: Int, pageCount: Int, scroll: Float = 0f) {
        require(scroll.isFinite() && scroll >= 0f && scroll.toDouble() <= Int.MAX_VALUE.toDouble())
        require(page.source.name == chapter.source.name)
        toggleBookmarkPosition(content, chapter, index, pageCount, page.id, scroll.toInt(), page.preview ?: page.url, null)
    }

    /**
     * Novel positions are engine block indexes; the schema's image field holds a plain text excerpt. A chapter of a
     * downloaded book is bookmarked under its own id, placed by the download it came from ([part]).
     */
    suspend fun toggleNovelBookmark(content: SourceContent, chapter: SourceChapter, block: Int,
        blockCount: Int, preview: String, part: SourceChapterPart? = null) {
        require(content.source.contentType in setOf("NOVEL", "HENTAI_NOVEL"))
        toggleBookmarkPosition(content, chapter, block, blockCount, null, 0, sourceNovelBookmarkPreview(preview), part)
    }

    suspend fun removeBookmark(content: SourceContent, bookmark: SourceBookmark) =
        database.useWriterConnection { connection ->
            require(content.id == bookmark.contentId)
            connection.immediateTransaction {
                requireSameIdentity(requireNotNull(database.getMangaDao().find(content.id)).manga, content)
                val dao = database.getBookmarksDao()
                val stored = dao.find(content.id, bookmark.pageId)
                // A stale card must not delete a replacement bookmark at the same position. The chapter title is
                // display data that `bookmarkGroups` fills in, not part of the stored bookmark.
                require(stored?.desktopBookmark()?.copy(chapterTitle = bookmark.chapterTitle,
                    chapterSourceData = bookmark.chapterSourceData) == bookmark) {
                    "Bookmark has changed or no longer exists"
                }
                dao.delete(requireNotNull(stored))
            }
        }

    /**
     * Android's chapter card bookmark: the whole chapter at its first page, without a reading position.
     * The chapter id doubles as the page id, so one chapter holds at most one such card.
     */
    suspend fun addChapterBookmark(content: SourceContent, chapter: SourceChapter) =
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val existing = database.getMangaDao().find(content.id)?.manga
                val targetId = if (existing == null) {
                    saveInTransaction(content).first
                } else {
                    requireSameIdentity(existing, content)
                    content.id
                }
                require(database.getChaptersDao().findAll(targetId).any {
                    it.chapterId == chapter.id && it.branch == chapter.branch && it.url == chapter.url &&
                        it.source == chapter.source.name
                }) { "Refresh details before bookmarking a changed chapter" }
                val dao = database.getBookmarksDao()
                if (dao.find(targetId, chapter.id) == null) {
                    val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
                    dao.insert(BookmarkEntity(targetId, chapter.id, chapter.id, 0, 0,
                        content.coverUrl.orEmpty(), now, 0f))
                }
            }
        }

    private suspend fun toggleBookmarkPosition(content: SourceContent, chapter: SourceChapter, index: Int,
        pageCount: Int, pageId: Long?, scroll: Int, preview: String, part: SourceChapterPart?,
    ) = database.useWriterConnection { connection ->
        require(pageCount > 0 && index in 0 until pageCount)
        val stored = part?.let { require(it.index in 0 until it.count); it.parent } ?: chapter
        val branch = requireNotNull(content.chapters).filter { it.branch == stored.branch }
        val storedIndex = branch.indexOfFirst { it.id == stored.id }
        require(storedIndex >= 0 && branch[storedIndex].url == stored.url &&
            branch[storedIndex].source.name == stored.source.name)
        // A book's chapter takes its share of the download's place in the branch.
        val parts = part?.count ?: 1
        val chapterIndex = storedIndex * parts + (part?.index ?: 0)
        connection.immediateTransaction {
            val existing = database.getMangaDao().find(content.id)?.manga
            val targetId = if (existing == null) {
                saveInTransaction(content).first
            } else {
                requireSameIdentity(existing, content)
                content.id
            }
            require(database.getChaptersDao().findAll(targetId).any {
                it.chapterId == stored.id && it.branch == stored.branch && it.url == stored.url &&
                    it.source == stored.source.name
            }) { "Refresh details before bookmarking a changed chapter" }
            val dao = database.getBookmarksDao()
            if (dao.observe(targetId, chapter.id, index).first() != null) {
                dao.delete(targetId, chapter.id, index)
            } else {
                val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
                var id = pageId ?: now
                if (pageId == null) while (dao.find(targetId, id) != null) id++
                dao.insert(BookmarkEntity(targetId, id, chapter.id, index, scroll,
                    preview, now,
                    novelBookmarkProgress(chapterIndex, branch.size * parts, index, pageCount)))
            }
        }
    }

    private fun BookmarkEntity.desktopBookmark() =
        SourceBookmark(mangaId, pageId, chapterId, page, scroll, createdAt, percent, imageUrl)

    suspend fun find(id: Long): SourceContent? = database.getMangaDao().find(id)?.let { content(it.manga, it.tags) }

    suspend fun findMany(ids: Collection<Long>, withChapters: Boolean = false): List<SourceContent> =
        ids.distinct().chunked(200).flatMap { chunk ->
            database.getMangaDao().findWithTagsByIds(chunk)
                .map { content(it.manga, it.tags, withChapters = withChapters) }
        }

    /** Complete source-scoped work set, independent of the History screen's display limit. */
    suspend fun recoveryWorks(sourceKey: String): List<SourceContent> =
        database.useReaderConnection { connection ->
            connection.deferredTransaction {
                val ids = database.getMangaDao().findLibrarySourceReferences(sourceKey).map { it.id }
                findMany(ids).filter { it.source.name == sourceKey }
            }
        }

    /** Use the normal sync tombstones, preserving the complementary record kind and all other sources. */
    suspend fun removeRecoveryRecords(sourceKey: String, favourites: Boolean, expectedCount: Int, installedSources: Set<String>) {
        require(sourceKey.isNotBlank() && sourceKey !in installedSources &&
            sourceKey !in setOf("LOCAL", "LOCAL_NOVEL", "LOCAL_VIDEO"))
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val ids = database.getMangaDao().findLibrarySourceReferences(sourceKey)
                    .filter { it.favourite == favourites }.map { it.id }.distinct()
                check(expectedCount > 0 && ids.size == expectedCount) { "受影响的记录已变更，请刷新并重新确认" }
                for (id in ids) {
                    currentCoroutineContext().ensureActive()
                    if (favourites) database.getFavouritesDao().delete(id) else removeHistory(id)
                }
                currentCoroutineContext().ensureActive()
            }
        }
    }

    suspend fun isFavourite(id: Long): Boolean {
        val categories = database.getFavouritesDao().findCategories(id)
        return database.getFavouriteCategoriesDao().findByIds(categories).isNotEmpty()
    }

    /**
     * Android's batch pin writes the flag on the favourites rows, so it survives a reload and the shelf can order by
     * it; works that are not favourites have no row to write and are simply left alone. A changed row gets a new time,
     * which is what lets a pin made here win over a backup or another device that has the old state.
     */
    suspend fun setPinned(ids: Collection<Long>, isPinned: Boolean) {
        if (ids.isEmpty()) return
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val dao = database.getFavouritesDao()
                val now = clock()
                for (chunk in ids.distinct().chunked(900)) {
                    dao.upsert(dao.findAllActiveByMangaIds(chunk).filter { it.isPinned != isPinned }
                        .map { it.copy(isPinned = isPinned, updatedAt = maxOf(now, it.updatedAt + 1)) })
                    // Removed rows follow, without a new time that would make the removal look more recent.
                    dao.setPinned(chunk, isPinned)
                }
            }
        }
    }

    /** Android's favourites folders: puts [ids] of [categoryId] into [folder], or out of any when it is null. */
    suspend fun setFolder(categoryId: Long, ids: Collection<Long>, folder: String?, now: Long) {
        if (ids.isEmpty()) return
        database.getFavouritesDao().setFolder(categoryId, ids, folder?.trim()?.takeIf(String::isNotEmpty), now)
    }

    /** Renames folder [oldName] of [categoryId]; a null [newName] ungroups it, its works staying in the category. */
    suspend fun renameFolder(categoryId: Long, oldName: String, newName: String?, now: Long) =
        database.getFavouritesDao().renameFolder(categoryId, oldName, newName?.trim()?.takeIf(String::isNotEmpty), now)

    suspend fun removeFavourite(id: Long) = database.useWriterConnection { connection ->
        connection.immediateTransaction { database.getFavouritesDao().delete(id) }
    }

    suspend fun removeHistory(id: Long) = database.getHistoryDao().delete(id)

    suspend fun setCategories(content: SourceContent, categoryIds: Set<Long>) = database.useWriterConnection { connection ->
        connection.immediateTransaction {
            val valid = database.getFavouriteCategoriesDao().findAll().map { it.categoryId.toLong() }.toSet()
            require(categoryIds.all { it in valid }) { "Category no longer exists" }
            val targetId = saveInTransaction(content).first
            val dao = database.getFavouritesDao()
            dao.findActiveByMangaId(targetId).filter { it.categoryId !in categoryIds }.forEach {
                dao.delete(targetId, it.categoryId)
            }
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            for (categoryId in categoryIds) {
                addMembership(targetId, categoryId, now)
            }
        }
    }

    /** Android's bulk category toggle: untouched memberships and richer stored details remain intact. */
    suspend fun updateCategories(contents: List<SourceContent>, included: Set<Long>, excluded: Set<Long>) {
        require(contents.isNotEmpty() && contents.map { it.id }.distinct().size == contents.size)
        require(included.intersect(excluded).isEmpty())
        if (included.isEmpty() && excluded.isEmpty()) return
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val valid = database.getFavouriteCategoriesDao().findAll().map { it.categoryId.toLong() }.toSet()
                require((included + excluded).all { it in valid }) { "Category no longer exists" }
                val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
                for (content in contents) {
                    val existing = database.getMangaDao().find(content.id)?.manga
                    val targetId = if (existing == null) {
                        if (included.isEmpty()) continue
                        saveInTransaction(content).first
                    } else {
                        requireSameIdentity(existing, content)
                        content.id
                    }
                    for (categoryId in excluded) database.getFavouritesDao().delete(targetId, categoryId)
                    for (categoryId in included) addMembership(targetId, categoryId, now)
                }
            }
        }
    }

    private suspend fun addMembership(contentId: Long, categoryId: Long, now: Long) {
        val dao = database.getFavouritesDao()
        val previous = dao.find(contentId, categoryId)
        dao.upsert(FavouriteEntity(mangaId = contentId, categoryId = categoryId,
            sortKey = previous?.sortKey ?: 0, isPinned = previous?.isPinned ?: false,
            createdAt = previous?.createdAt ?: now, updatedAt = now, deletedAt = 0,
            folder = previous?.takeIf { it.deletedAt == 0L }?.folder))
    }

    /**
     * Stores [content]; storing its chapter list records the new chapters of a tracked work
     * ([storeChapterSnapshot]), and the result says what that found. [fallbackBranch] and [now] are a check's, which
     * knows the preferred branch and runs on its own clock.
     */
    suspend fun save(
        content: SourceContent,
        fallbackBranch: String? = null,
        now: Long = clock(),
        suppressRecoveredLegacyCollisions: Boolean = false,
    ): ChapterSnapshotResult? = database.useWriterConnection { connection ->
        connection.immediateTransaction {
            saveInTransaction(content, fallbackBranch, now, suppressRecoveredLegacyCollisions).second
        }
    }

    /** Android's migration plan, committed with target details in one transaction; files and bookmarks stay owned
     * by the original work. The target's other categories and newer reading position are retained when merging.
     * [localChanges] is restricted to local DAOs of this same database; no external work belongs in the writer. */
    suspend fun migrate(
        old: SourceContent,
        target: SourceContent,
        keepOriginal: Boolean,
        allowEmptySource: Boolean = false,
        localChanges: suspend (targetId: Long) -> Unit = {},
    ) {
        require(old.id != target.id && old.source.name != target.source.name) { "请选择其他来源的作品" }
        require(old.source.contentType.removePrefix("HENTAI_") == target.source.contentType.removePrefix("HENTAI_")) {
            "只能换到同类型作品"
        }
        val targetChapters = target.chapters
        require(!targetChapters.isNullOrEmpty() && targetChapters.all { it.source.name == target.source.name }) {
            "目标作品没有可用章节"
        }
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                currentCoroutineContext().ensureActive()
                migrateInTransaction(old, target, if (keepOriginal) MigrationMode.COPY else MigrationMode.REPLACE,
                    MigrationDataFlag.ALL, forceHistory = false, keepTargetTrack = false,
                    allowEmptySource = allowEmptySource)
                // Additional local rows must share this writer/transaction; any failure rolls back
                // the migrated library rows, never report a failed migration after committing them.
                localChanges(target.id)
                currentCoroutineContext().ensureActive()
            }
        }
    }

    /**
     * Android's duplicate finder over the shared schema: the same grouping as Android and iOS, with [fuzzyThreshold]
     * (0.5…1) joining near titles as well; null matches exactly. The pairwise comparison runs off the caller's thread.
     */
    suspend fun duplicateGroups(
        ignoredKeys: Set<String>,
        fuzzyThreshold: Double?,
        isSourceAvailable: (String) -> Boolean,
        keysOf: (title: String, altTitles: List<String>) -> Set<String>,
        familyOf: (contentType: String) -> String?,
    ): List<LibraryDuplicateGroup> {
        val dao = database.getMigrationDao()
        val rows = dao.findLibraryRows()
        val trackingIds = dao.findLibraryTrackingIds()
        val unavailable = rows.mapTo(HashSet()) { it.source }.filterTo(HashSet()) { !isSourceAvailable(it) }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            DuplicateGroupingRules.group(rows, unavailable, ignoredKeys, keysOf, familyOf, fuzzyThreshold,
                trackingIds)
        }
    }

    /**
     * Android's duplicate merge: every duplicate folds into [keep] in one transaction. Categories, notes, stats and
     * tracking links move over; only [progressFrom] (the duplicate read furthest beyond [keep]) moves its reading
     * progress, so the furthest progress survives. The duplicates leave favourites and history, but their rows stay
     * (downloads, bookmarks), and the kept entry's own update tracking is kept.
     */
    suspend fun mergeDuplicates(keep: SourceContent, duplicates: List<SourceContent>, progressFrom: Long?) {
        require(duplicates.isNotEmpty() && duplicates.none { it.id == keep.id } &&
            duplicates.map { it.id }.distinct().size == duplicates.size)
        require(progressFrom == null || duplicates.any { it.id == progressFrom })
        require(progressFrom == null || !keep.chapters.isNullOrEmpty()) { "无法读取保留作品的章节，进度不能合并" }
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                currentCoroutineContext().ensureActive()
                requireSameIdentity(requireNotNull(database.getMangaDao().find(keep.id)) { "保留的作品已不在作品库" }.manga, keep)
                for (duplicate in duplicates) {
                    val takeProgress = duplicate.id == progressFrom
                    migrateInTransaction(duplicate, keep, MigrationMode.REPLACE,
                        if (takeProgress) MigrationDataFlag.ALL else MigrationDataFlag.ALL - MigrationDataFlag.PROGRESS,
                        forceHistory = takeProgress, keepTargetTrack = true)
                    // The duplicate is gone from the library; do not leave it behind in history.
                    database.getHistoryDao().delete(duplicate.id)
                }
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun migrateInTransaction(
        old: SourceContent,
        target: SourceContent,
        mode: MigrationMode,
        flags: Set<MigrationDataFlag>,
        forceHistory: Boolean,
        keepTargetTrack: Boolean,
        allowEmptySource: Boolean = false,
    ) {
        val storedOld = find(old.id)
        storedOld?.let { requireSameIdentity(requireNotNull(database.getMangaDao().find(old.id)).manga, old) }
        val original = storedOld?.takeIf { !it.chapters.isNullOrEmpty() } ?: old
        val dao = database.getMigrationDao()
        val favourites = database.getFavouritesDao()
        val history = database.getHistoryDao()
        val prefs = database.getPreferencesDao()
        val links = database.getTrackingSiteDao()
        val tracks = database.getTracksDao()
        val snapshot = MigrationSnapshot(favourites.findActiveByMangaId(old.id), history.find(old.id),
            prefs.find(old.id), links.findLinksByManga(old.id), tracks.find(old.id),
            dao.findNotes(old.id), dao.findSessions(old.id), dao.findJumpPoints(old.id))
        val previousTargetChapters = database.getChaptersDao().findAll(target.id)
        val previousTargetHistory = history.find(target.id)
        val snapshotResult = saveInTransaction(target).second
        var persistedTargetChapters: List<ChapterEntity> = emptyList()
        val effectiveTarget = if (!keepTargetTrack) {
            require(snapshotResult !is ChapterSnapshotResult.Incomplete) { "The target chapter list was incomplete" }
            persistedTargetChapters = database.getChaptersDao().findAll(target.id)
            val requestedIds = target.chapters.orEmpty().map { it.id }
            require(requestedIds.isNotEmpty() && requestedIds.distinct().size == requestedIds.size &&
                persistedTargetChapters.all { it.source == target.source.name } &&
                persistedTargetChapters.mapTo(HashSet()) { it.chapterId } == requestedIds.toSet()) {
                "The target chapter list could not be saved completely"
            }
            requireNotNull(find(target.id))
        } else {
            target
        }
        val historyChapterId = if (!keepTargetTrack) {
            snapshot.history?.parentChapterId ?: snapshot.history?.chapterId
        } else snapshot.history?.chapterId
        val plan = MigrationPlanRules.plan(original.migrationInput(historyChapterId),
            effectiveTarget.migrationInput(null), snapshot, mode, flags, kotlin.time.Clock.System.now().toEpochMilliseconds(),
            strictChapterOwnership = !keepTargetTrack)
        if (!keepTargetTrack) {
            if (!allowEmptySource) {
                plan.requireTransferableData(plan.moveStats && database.getStatsDao().findAll(old.id).isNotEmpty())
            }
            plan.requireMappedReferences(effectiveTarget.chapters.orEmpty().mapTo(HashSet()) { it.id })
        }
        if (plan.deleteOldFavourites) favourites.delete(old.id)
        for (entry in plan.favouritesToUpsert) {
            // Existing target memberships keep their own pin and sorting preference.
            if (favourites.find(target.id, entry.categoryId)?.deletedAt != 0L) favourites.upsert(entry)
        }
        if (plan.deleteOldHistory) history.delete(old.id)
        var carriedHistory = false
        plan.historyToUpsert?.let {
            if (forceHistory || previousTargetHistory == null || previousTargetHistory.updatedAt < it.updatedAt) {
                history.upsert(it)
                carriedHistory = true
            }
        }
        if (!keepTargetTrack && !carriedHistory) {
            history.find(target.id)?.let { kept ->
                val remapped = HistoryChapterRemap.remap(kept, previousTargetChapters, persistedTargetChapters)
                if (remapped != kept) history.upsert(remapped)
            }
        }
        plan.prefsToUpsert?.let { if (prefs.find(target.id) == null) prefs.upsert(it) }
        plan.trackingLinksToDelete.forEach { links.deleteLink(it.service, it.remoteId, it.mangaId) }
        plan.trackingLinksToUpsert.forEach { links.upsertLink(it) }
        if (plan.deleteOldTrack) tracks.delete(old.id)
        plan.trackToUpsert?.let { if (!keepTargetTrack || tracks.find(target.id) == null) tracks.upsert(it) }
        if (plan.notesToUpdate.isNotEmpty()) dao.updateNotes(plan.notesToUpdate)
        if (plan.notesToInsert.isNotEmpty()) dao.insertNotes(plan.notesToInsert)
        if (plan.moveStats) dao.moveStats(old.id, target.id)
        if (plan.sessionsToUpdate.isNotEmpty()) dao.updateSessions(plan.sessionsToUpdate)
        if (plan.jumpPointsToUpdate.isNotEmpty()) dao.updateJumpPoints(plan.jumpPointsToUpdate)
    }

    private fun SourceContent.migrationInput(historyChapterId: Long?): MigrationContentInput {
        val chapters = chapters.orEmpty()
        val current = chapters.firstOrNull { it.id == historyChapterId }
        val branch = if (current != null) current.branch else chapters.groupBy { it.branch }.maxByOrNull { it.value.size }?.key
        return MigrationContentInput(id, source.name, chapters.map {
            MigrationChapter(it.id, it.volume, it.number, it.branch, it.uploadDate)
        }, branch)
    }

    /** The stored suggestions, most relevant first. */
    suspend fun suggestions(limit: Int): List<SourceContent> = database.getSuggestionDao().getTopContent(limit)
        .map { content(it.manga, it.tags) }

    /** When each stored suggestion was first put on the list it is still on. */
    suspend fun suggestionAges(): Map<Long, Long> =
        database.getSuggestionDao().findAll().associate { it.mangaId to it.createdAt }

    /** Why each stored suggestion is one: its direction and, where it has one, the tag key it is suggested for. */
    suspend fun suggestionReasons(): Map<Long, Pair<SuggestionDirection, String?>> =
        database.getSuggestionDao().findAll().associate { it.mangaId to (SuggestionDirection.of(it.direction) to it.reason) }

    /**
     * The library as evidence of taste: history most recently read first, then what was saved and never opened.
     * Reads progress and tags only, no chapters.
     */
    suspend fun libraryWorks(historyLimit: Int): List<LibraryWork> {
        val read = database.getHistoryDao().findRecent(historyLimit)
        val saved = database.getFavouritesDao().findAllWithActiveCategory(0, Int.MAX_VALUE).distinctBy { it.manga.id }
        val savedIds = saved.mapTo(HashSet(saved.size)) { it.manga.id }
        val readIds = read.mapTo(HashSet(read.size)) { it.manga.id }
        return read.map { row ->
            LibraryWork(
                titles = listOf(row.manga.title) + row.manga.altTitles?.split('\n').orEmpty(),
                tags = row.tags.map { it.title },
                isFavourite = row.manga.id in savedIds,
                percent = row.history.percent.takeIf { it >= 0f },
                chapters = row.history.chaptersCount,
                lastReadAt = row.history.updatedAt,
                id = row.manga.id,
                source = row.manga.source,
                contentType = row.manga.contentType,
                isAdult = row.manga.isNsfw,
            )
        } + saved.filterNot { it.manga.id in readIds }.map { row ->
            LibraryWork(
                titles = listOf(row.manga.title) + row.manga.altTitles?.split('\n').orEmpty(),
                tags = row.tags.map { it.title },
                isFavourite = true,
                id = row.manga.id,
                source = row.manga.source,
                contentType = row.manga.contentType,
                isAdult = row.manga.isNsfw,
            )
        }
    }

    /**
     * Replaces the suggestions table in one transaction, as Android's SuggestionRepository.replace does.
     * A work whose id collides with a different stored work is skipped instead of failing the batch. One that was
     * already on the list keeps the time it was first put there, which is what lets a suggestion nobody opens sink.
     */
    suspend fun replaceSuggestions(items: List<RankedSuggestion<SourceContent>>, createdAt: Long): Int =
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val dao = database.getSuggestionDao()
                val ages = dao.findAll().associate { it.mangaId to it.createdAt }
                dao.deleteAll()
                var stored = 0
                for (item in items) {
                    val content = item.item
                    val existing = database.getMangaDao().find(content.id)?.manga
                    if (existing != null && runCatching { requireSameIdentity(existing, content) }.isFailure) continue
                    // List results carry no description or chapters; a stored work keeps its richer row.
                    val targetId = if (existing == null) saveInTransaction(content).first else content.id
                    dao.upsert(org.skepsun.kototoro.suggestions.data.SuggestionEntity(targetId, item.relevance,
                        ages[targetId] ?: createdAt, item.direction.name, item.reason))
                    stored++
                }
                stored
            }
        }

    suspend fun addFavourite(content: SourceContent) = database.useWriterConnection { connection ->
        connection.immediateTransaction {
            val targetId = saveInTransaction(content).first
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val categories = database.getFavouriteCategoriesDao()
            val category = categories.findAll().firstOrNull { it.title == "收藏" }
            val categoryId = category?.categoryId?.toLong() ?: categories.insert(FavouriteCategoryEntity(
                categoryId = 0, createdAt = now, sortKey = categories.getNextSortKey(),
                // Android creates categories with update tracking on; the subscriptions page relies on it.
                title = "收藏", order = "NEWEST", track = true, isVisibleInLibrary = true, deletedAt = 0,
            ))
            addMembership(targetId, categoryId, now)
        }
    }

    /**
     * A chapter of a downloaded book ([part]) is recorded under its own id with the download as its parent, as
     * Android records EPUB chapters; the download is what the stored chapter list holds.
     */
    suspend fun recordPage(content: SourceContent, chapter: SourceChapter, page: Int, pageCount: Int,
        lastVisiblePage: Int = page, scroll: Float = 0f, part: SourceChapterPart? = null,
        resetFurthest: Boolean = false) {
        // Android's StatsCollector upserts its row on every state change of an open reader; the row is written after
        // the history transaction closes, because a second writer connection cannot be opened from inside it.
        val stats = database.useWriterConnection { connection ->
            require(pageCount > 0 && page in 0 until pageCount)
            require(lastVisiblePage in page until pageCount)
            require(scroll.isFinite() && scroll >= 0f)
            val stored = part?.let { require(it.index in 0 until it.count); it.parent } ?: chapter
            val branch = requireNotNull(content.chapters).filter { it.branch == stored.branch }
            val storedIndex = branch.indexOfFirst { it.id == stored.id }
            require(storedIndex >= 0) { "Reading chapter is missing from this work" }
            val parts = part?.count ?: 1
            val chapterIndex = storedIndex * parts + (part?.index ?: 0)
            connection.immediateTransaction {
                val existing = database.getMangaDao().find(content.id)?.manga
                val targetId = if (existing == null) {
                    saveInTransaction(content).first
                } else {
                    requireSameIdentity(existing, content)
                    content.id
                }
                require(database.getChaptersDao().findAll(targetId).any {
                    it.chapterId == stored.id && it.branch == stored.branch && it.url == stored.url
                }) { "Refresh details before recording a changed chapter" }
                val now = clock()
                val percent = (chapterIndex + (lastVisiblePage + 1f) / pageCount) / (branch.size * parts)
                val previous = database.getHistoryDao().find(targetId)
                database.getHistoryDao().upsert(HistoryEntity(
                    mangaId = targetId, createdAt = previous?.createdAt ?: now, updatedAt = now,
                    chapterId = chapter.id, page = page, scroll = scroll,
                    percent = percent,
                    deletedAt = 0, chaptersCount = branch.size, parentChapterId = part?.parent?.id,
                    // Reopening an earlier chapter must not mark the later ones unread again, as on Android.
                    furthestChapterId = if (resetFurthest) {
                        stored.id
                    } else {
                        furthestReadChapterId(
                            previousFurthestId = previous?.takeIf { it.deletedAt == 0L }?.furthestChapterId ?: 0L,
                            openedChapterId = stored.id,
                            chapters = content.chapters?.map { ChapterOrder(it.id, it.number, it.volume) },
                        )
                    },
                ))
                val write = if (statsRecording) {
                    readingSessions.onPage(targetId, stored.id, page, percent, now)
                } else {
                    null
                }
                if (lastVisiblePage == pageCount - 1 && (part == null || part.index == part.count - 1)) {
                    database.completeUpdateChapter(targetId, stored.id, now)
                }
                // Android saves every reading position through `updateReadChapter`, which also rebuilds a badge whose
                // chapters predate identities; without that call such a counter outlives the reading forever. The
                // counter only depends on the chapter read, so staying on one page does not re-read the chapter list.
                if (previous?.chapterId != chapter.id || lastVisiblePage == pageCount - 1) {
                    database.recomputeLegacyUpdateCounter(targetId, stored.id)
                }
                write
            }
        }
        stats?.let { writeReadingSession(it) }
    }

    /** Android's `StatsCollector.onPause` together with `ReadingRecordRepository.recordSession`. */
    suspend fun beginReadingSession() = readingSessions.begin()

    /** Closes the open stop, if any: the session row and the final stats row land in one transaction. */
    suspend fun finishReadingSession() {
        val write = readingSessions.finish() ?: return
        writeReadingSession(write)
    }

    /** Drops the open stop without writing its session, for a reader the host stops tracking. */
    fun abandonReadingSession() = readingSessions.abandon()

    private suspend fun writeReadingSession(write: ReadingSessionWrite): Unit {
        // Statistics off: the stop is dropped rather than stored, so the stats page keeps the last recorded read.
        if (!statsRecording) return
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val dao = database.getStatsDao()
                // Android's commit keeps the larger of the two rows, so a late writer never shrinks a stop.
                val previous = dao.find(write.stats.mangaId, write.stats.startedAt)
                dao.upsert(write.stats.copy(
                    duration = maxOf(write.stats.duration, previous?.duration ?: 0L),
                    pages = maxOf(write.stats.pages, previous?.pages ?: 0),
                ))
                write.session?.let { database.getReadingRecordDao().insertSession(it) }
            }
        }
    }

    /**
     * Android's `StatsRepository.getDashboard` without the category filter Windows does not offer yet: the shared
     * derivation over this library's session rows, legacy stats rows and the works they belong to. [kind] drops the
     * works of the other content types before deriving, the way Android filters `contents` — the derivation only walks
     * the ids it is given, so the daily and hourly series shrink with the same filter.
     */
    suspend fun readingStatistics(period: ReadingStatsPeriod, zone: TimeZone, now: Long = clock(),
        kind: StatsContentKind = StatsContentKind.ALL): LibraryReadingStats = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            val window = ReadingStatsWindow(period, now, zone)
            val sessions = database.getReadingRecordDao().findOverlapping(window.from, window.now)
            val legacy = database.getStatsDao().findOverlapping(window.from, window.now)
            val ids = (sessions.map { it.mangaId } + legacy.map { it.mangaId }).distinct()
            val contents = ids.chunked(200).flatMap { database.getMangaDao().findWithTagsByIds(it) }
            val kinds = contents.associate { it.manga.id to StatsContentKind.fromType(it.manga.contentType) }
                .filterValues { kind == StatsContentKind.ALL || it == kind }
            val snapshot = deriveReadingStatistics(sessions, legacy, kinds, window)
            val works = contents.associate { it.manga.id to content(it.manga, it.tags, withChapters = false) }
            LibraryReadingStats(
                works = snapshot.works.mapNotNull { record ->
                    works[record.contentId]?.let { work ->
                        LibraryReadingStatsWork(work, record.kind, record.duration, record.sessions, record.units,
                            record.lastActivityAt)
                    }
                },
                dailyActivity = snapshot.dailyActivity,
                hourlyActivity = snapshot.hourlyActivity,
                totalDuration = snapshot.totalDuration,
                activeDays = snapshot.activeDays,
                currentStreak = snapshot.currentStreak,
                sessionCount = snapshot.sessionCount,
            )
        }
    }

    /**
     * Android's `StatsRepository.getContentSnapshot`: one work over the whole history, as its statistics sheet shows
     * it. Picking a work on Android opens that sheet rather than its details, so the numbers and the day series here
     * come from the same shared derivation the dashboard uses, just narrowed to a single work.
     */
    suspend fun contentReadingStats(contentId: Long, zone: TimeZone,
        now: Long = clock()): LibraryContentStats = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            val kind = StatsContentKind.fromType(database.getMangaDao().find(contentId)?.manga?.contentType)
            val snapshot = deriveReadingStatistics(
                database.getReadingRecordDao().findSessions(contentId),
                database.getStatsDao().findAll(contentId),
                mapOf(contentId to kind),
                ReadingStatsWindow(ReadingStatsPeriod.ALL, now, zone),
            )
            val record = snapshot.works.singleOrNull()
            LibraryContentStats(
                kind = kind,
                totalDuration = snapshot.totalDuration,
                sessionCount = snapshot.sessionCount,
                units = record?.units ?: 0,
                firstActivityAt = record?.firstActivityAt,
                dailyActivity = snapshot.dailyActivity,
            )
        }
    }

    /** Android's "clear statistics": the session rows and the legacy rows both go, history stays. */
    suspend fun clearReadingStatistics() = database.useWriterConnection { connection ->
        connection.immediateTransaction {
            database.getStatsDao().clear()
            database.getReadingRecordDao().clearAllSessions()
        }
    }

    private suspend fun saveInTransaction(
        content: SourceContent,
        fallbackBranch: String? = null,
        now: Long = clock(),
        suppressRecoveredLegacyCollisions: Boolean = false,
    ): Pair<Long, ChapterSnapshotResult?> {
        val existingAtId = database.getMangaDao().find(content.id)?.manga
        val resolved = if (existingAtId != null) {
            requireSameIdentity(existingAtId, content)
            content
        } else {
            resolveStoredContent(content)
        }
        val entity = MangaEntity(
            id = resolved.id, title = resolved.title, altTitles = resolved.altTitles.joinToString("\n"),
            url = resolved.url, publicUrl = resolved.publicUrl, rating = resolved.rating,
            isNsfw = resolved.isNsfw,
            contentRating = resolved.contentRating, coverUrl = resolved.coverUrl.orEmpty(),
            largeCoverUrl = resolved.largeCoverUrl, state = resolved.state,
            authors = resolved.authors.joinToString("\n"),
            source = resolved.source.name, description = resolved.description,
            contentType = resolved.source.contentType, sourceData = resolved.sourceData,
        )
        val tags = resolved.tags.map { tag ->
            // Matches the existing Android TagEntity identity, including its signed 64-bit result.
            val id = "${tag.key}_${tag.source.name}".fold(1125899906842597L) { hash, char -> 31 * hash + char.code }
            TagEntity(id, tag.title, tag.key, tag.source.name, false)
        }
        val previousTags = database.getTagsDao().findByIds(tags.map { it.id }).associateBy { it.id }
        val stableTags = tags.map { tag ->
            val previous = previousTags[tag.id]
            require(previous == null || (previous.key == tag.key && previous.source == tag.source)) {
                "Tag identity collision"
            }
            tag.copy(isPinned = previous?.isPinned ?: tag.isPinned)
        }
        database.getTagsDao().upsert(stableTags)
        database.getMangaDao().upsert(entity, stableTags)
        val chapters = resolved.chapters ?: return resolved.id to null
        val isPendingRecovery = pendingLegacyRecoveryMutex.withLock { resolved.id in pendingLegacyRecoveryIds }
        val suppress = suppressRecoveredLegacyCollisions || isPendingRecovery
        val snapshotResult = database.storeChapterSnapshot(
            mangaId = resolved.id,
            workTitle = resolved.title,
            chapters = chapters.mapIndexed { index, chapter ->
                ChapterEntity(chapter.id, resolved.id, chapter.title.orEmpty(), chapter.number, chapter.volume,
                    chapter.url, chapter.scanlator, chapter.uploadDate, chapter.branch, chapter.source.name,
                    index, chapter.sourceData)
            },
            now = now,
            fallbackBranch = fallbackBranch,
            markDuplicatesRead = markDuplicateChaptersRead,
            suppressRecoveredLegacyCollisions = suppress,
        )
        if (snapshotResult !is ChapterSnapshotResult.Incomplete && chapters.isNotEmpty() && isPendingRecovery) {
            pendingLegacyRecoveryMutex.withLock { pendingLegacyRecoveryIds.remove(resolved.id) }
        }
        return resolved.id to snapshotResult
    }

    private fun hasSameIdentity(existing: MangaEntity, content: SourceContent): Boolean =
        existing.source == content.source.name && (
            existing.url == content.url ||
                (existing.publicUrl.isNotBlank() && existing.publicUrl == content.publicUrl)
            )

    private fun requireSameIdentity(existing: MangaEntity, content: SourceContent) {
        require(hasSameIdentity(existing, content)) {
            "Content identity collision: ${content.id}"
        }
    }

    private suspend fun content(entity: MangaEntity, tags: List<TagEntity>, withChapters: Boolean = true): SourceContent {
        val source = sourceLookup(entity.source) ?: SourceRef(entity.source, "", entity.contentType ?: "MANGA")
        val chapters = (if (withChapters) database.getChaptersDao().findAll(entity.id) else emptyList()).map { chapter ->
            SourceChapter(chapter.chapterId, chapter.title.takeIf { it.isNotBlank() }, chapter.number, chapter.volume,
                chapter.url, chapter.scanlator, chapter.uploadDate, chapter.branch,
                sourceLookup(chapter.source) ?: source, chapter.sourceData)
        }
        return SourceContent(entity.id, entity.title, split(entity.altTitles), entity.url, entity.publicUrl,
            entity.rating, entity.contentRating, entity.coverUrl.takeIf { it.isNotBlank() },
            tags.map { SourceTag(it.title, it.key, sourceLookup(it.source) ?: source) }.toSet(),
            entity.state, split(entity.authors), source, entity.largeCoverUrl, entity.description,
            chapters.takeIf { it.isNotEmpty() }, entity.sourceData)
    }

    private fun split(value: String?): Set<String> = value?.split('\n')?.filter { it.isNotBlank() }?.toSet().orEmpty()
}

/** Chapter [index] of the [count] inside a downloaded book, listed in place of the download ([parent]). */
data class SourceChapterPart(val parent: SourceChapter, val index: Int, val count: Int)
