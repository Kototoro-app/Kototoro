package org.skepsun.kototoro.core.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.backups.data.model.GlossaryBackup
import org.skepsun.kototoro.backups.data.model.*
import org.skepsun.kototoro.backups.data.dumpReadingStatistics
import org.skepsun.kototoro.backups.data.restoreReadingStatistic
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.stats.data.StatsEntity
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import org.skepsun.kototoro.tracker.data.TrackEntity
import org.skepsun.kototoro.tracker.data.TrackLogEntity
import org.skepsun.kototoro.tracker.data.mergeRestoredTrack
import org.skepsun.kototoro.tracker.data.mergeRestoredTrackLog
import org.skepsun.kototoro.tracker.domain.remapLegacyExtensionChapterId

/**
 * Same decoding rules as Android: newer writers may add fields, older ones may omit them.
 *
 * [Json.allowSpecialFloatingPointValues] mirrors the Android writer, which opens it because a reading progress can be
 * `NaN`/`Infinity` (a novel offset divided by an unknown page count, a row written before the progress was computed).
 * Without it a single such row makes the whole archive unreadable here, which is exactly the "Android backup will not
 * restore on Windows" report. The values are normalized on the way into the tables, see [normalizeBackupPercent].
 */
val LibraryBackupJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    allowSpecialFloatingPointValues = true
}

/** Platform archive reader; each section is one JSON array, as in Android/Kotatsu backups. */
interface LibraryBackupInput {
    suspend fun <T> rows(section: BackupSection, serializer: DeserializationStrategy<T>, consume: suspend (T) -> Unit)
}

/** Platform archive writer; [write] receives UTF-8 JSON fragments of the currently open section. */
interface LibraryBackupOutput {
    fun beginSection(section: BackupSection)
    fun write(text: String)
    fun endSection()
}

/** Library transport over shared backup DTOs and the existing v84 tables; merge never clears local tables. */
class LibraryBackup(
    private val database: MangaDatabase,
    private val localizeError: (String) -> String = { it },
) {

    suspend fun export(output: LibraryBackupOutput, appId: String, appVersion: Int, now: Long) {
        database.useWriterConnection { connection -> connection.immediateTransaction {
            write(output, BackupSection.INDEX, flowOf(BackupIndex(appId, appVersion,
                BackupIndex.WRITER_GENERATION_V3, BackupIndex.CURRENT_SYNC_SCHEMA_VERSION, createdAt = now)),
                BackupIndex.serializer())
            write(output, BackupSection.CATEGORIES,
                database.getFavouriteCategoriesDao().findAll().asFlow().map(::CategoryBackup), CategoryBackup.serializer())
            write(output, BackupSection.FAVOURITES,
                database.getFavouritesDao().dump().map(::FavouriteBackup), FavouriteBackup.serializer())
            write(output, BackupSection.HISTORY,
                database.getHistoryDao().dump().map(::HistoryBackup), HistoryBackup.serializer())
            write(output, BackupSection.SOURCES,
                database.getSourcesDao().dumpEnabled().map(::SourceBackup), SourceBackup.serializer())
            val ids = (database.getHistoryDao().findActiveMangaIds() +
                database.getFavouritesDao().findAllActiveEntries().map { it.mangaId }).toMutableSet()
            write(output, BackupSection.BOOKMARKS, database.getBookmarksDao().dump().map { (manga, bookmarks) ->
                ids += manga.manga.id
                BookmarkBackup(manga, bookmarks)
            }, BookmarkBackup.serializer())
            write(output, BackupSection.STATS, database.dumpReadingStatistics().map {
                ids += it.mangaId
                it
            }, StatisticBackup.serializer())
            write(output, BackupSection.SOURCE_ORIGINS,
                database.getSourceOriginsDao().findAll().asFlow().map(SourceOriginBackup::fromEntity),
                SourceOriginBackup.serializer())
            write(output, BackupSection.EXTENSION_REPOS,
                database.getExternalExtensionRepoDao().getAll().asFlow().map(::ExtensionRepoBackup),
                ExtensionRepoBackup.serializer())
            // Update checks travel with their works, like Android's tracks / track_logs sections.
            val tracks = database.getTracksDao().dump()
            val logs = database.getTrackLogsDao().dump()
            ids += tracks.map { it.mangaId }
            ids += logs.map { it.mangaId }
            write(output, BackupSection.TRACKS, tracks.asFlow().map(::TrackBackup), TrackBackup.serializer())
            write(output, BackupSection.TRACK_LOGS, logs.asFlow().map(::TrackLogBackup), TrackLogBackup.serializer())
            write(output, BackupSection.CONTENTS, flow {
                for (chunk in ids.chunked(100)) {
                    database.getMangaDao().findWithTagsByIds(chunk).forEach { emit(ContentBackup(it)) }
                }
            }, ContentBackup.serializer())
            val bindings = database.dumpDriveTrackingBindings()
            if (bindings.isNotEmpty()) {
                write(output, BackupSection.TRACKING_BINDINGS, bindings.asFlow(), SyncTrackingBinding.serializer())
            }
            val glossaries = database.dumpGlossaries()
            if (glossaries.isNotEmpty()) {
                write(output, BackupSection.GLOSSARIES, glossaries.asFlow(), GlossaryBackup.serializer())
            }
        } }
    }

    private suspend fun <T> write(output: LibraryBackupOutput, section: BackupSection, rows: Flow<T>,
        serializer: SerializationStrategy<T>) {
        output.beginSection(section)
        output.write("[")
        var first = true
        rows.collect { row ->
            currentCoroutineContext().ensureActive()
            if (!first) output.write(",")
            first = false
            output.write(LibraryBackupJson.encodeToString(serializer, row))
        }
        output.write("]")
        output.endSection()
    }

    /**
     * Merges [archive] into the library, all of it or nothing. [keepsLocal] is for one that is not the latest word: what
     * has no time of its own that would tell which side is newer (works and their tags, bookmarks, source states,
     * repositories) is only added, and at equal times the row that is here stays.
     */
    suspend fun restore(
        archive: LibraryBackupInput,
        keepsLocal: Boolean = false,
    ): Int = database.useWriterConnection { connection ->
        connection.immediateTransaction {
            var restored = 0
            val anchors = hashSetOf<Long>()
            val contentIdMap = hashMapOf<Long, Long>()
            fun mapMangaId(id: Long): Long = contentIdMap[id] ?: id
            val categories = linkedMapOf<Long, Long>()
            val dao = database.getFavouriteCategoriesDao()
            archive.rows(BackupSection.CATEGORIES, CategoryBackup.serializer()) { backup ->
                val candidate = backup.toEntity()
                require(backup.categoryId.toLong() !in categories) { localizeError("备份包含重复收藏分类") }
                val sameTitle = dao.findAll().firstOrNull { it.title == candidate.title }
                val target = when {
                    sameTitle != null -> sameTitle.categoryId.toLong()
                    else -> dao.insert(candidate.copy(categoryId = 0, sortKey = dao.getNextSortKey()))
                }
                require(target in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { localizeError("本地收藏分类编号超出范围") }
                categories[backup.categoryId.toLong()] = target
                restored++
            }
            archive.rows(BackupSection.CONTENTS, ContentBackup.serializer()) {
                val resolvedId = saveContent(it, contentIdMap = contentIdMap, keepsLocal = keepsLocal)
                anchors += resolvedId
                restored++
            }
            suspend fun favourite(candidate: FavouriteEntity) {
                val category = categories[candidate.categoryId]
                    ?: throw IllegalArgumentException(localizeError("备份收藏缺少对应分类"))
                val targetMangaId = mapMangaId(candidate.mangaId)
                require(targetMangaId in database.getMangaDao()) { localizeError("备份收藏缺少对应作品") }
                val remote = candidate.copy(mangaId = targetMangaId, categoryId = category)
                val local = database.getFavouritesDao().find(remote.mangaId, remote.categoryId)
                // Not every app version gives a pin a new time, so rows of the same time can differ.
                val preferRemote = local == null || remote.updatedAt > local.updatedAt ||
                    (!keepsLocal && remote.updatedAt == local.updatedAt)
                if (preferRemote) database.getFavouritesDao().upsert(remote)
                restored++
            }
            suspend fun history(row: HistoryEntity) {
                val targetMangaId = mapMangaId(row.mangaId)
                require(targetMangaId in database.getMangaDao()) { localizeError("备份历史缺少对应作品") }
                require(row.page >= 0 && row.chaptersCount >= 0) { localizeError("备份阅读进度无效") }
                // Android writers never validated the progress floats: overshoot (1.0000001), novel offsets and NaN or
                // Infinity for a session whose percentage was never computed all leak into the file. Normalize instead
                // of refusing the archive — a bad float is one unreadable row, not a broken library.
                val remote = row.copy(
                    mangaId = targetMangaId,
                    chapterId = database.remapLegacyExtensionChapterId(targetMangaId, row.chapterId),
                    parentChapterId = row.parentChapterId?.let {
                        database.remapLegacyExtensionChapterId(targetMangaId, it)
                    },
                    furthestChapterId = database.remapLegacyExtensionChapterId(targetMangaId, row.furthestChapterId),
                    scroll = normalizeBackupScroll(row.scroll),
                    percent = normalizeBackupPercent(row.percent),
                )
                val local = database.getHistoryDao().findIncludingDeleted(remote.mangaId)
                val preferRemote = when {
                    local == null -> true
                    // Only a later reading undoes a deletion. Android before 1.3.14 did not give the deleted row a new
                    // updatedAt.
                    local.deletedAt != 0L -> remote.updatedAt > maxOf(local.updatedAt, local.deletedAt)
                    remote.updatedAt != local.updatedAt -> remote.updatedAt > local.updatedAt
                    else -> !keepsLocal && !(
                        MihonModelRules.isLegacyChapterIdShape(remote.chapterId) &&
                            !MihonModelRules.isLegacyChapterIdShape(local.chapterId)
                        )
                }
                if (preferRemote) database.getHistoryDao().upsertSync(remote)
                restored++
            }
            archive.rows(BackupSection.FAVOURITES, FavouriteBackup.serializer()) {
                require(it.mangaId == it.manga.id) { localizeError("备份收藏作品编号不一致") }
                saveContent(it.manga, contentIdMap = contentIdMap, keepsLocal = keepsLocal); favourite(it.toEntity())
            }
            archive.rows(BackupSection.HISTORY, HistoryBackup.serializer()) {
                require(it.mangaId == it.manga.id) { localizeError("备份历史作品编号不一致") }
                saveContent(it.manga, contentIdMap = contentIdMap, keepsLocal = keepsLocal); history(it.toEntity())
            }
            archive.rows(BackupSection.WORK_FAVOURITES, WorkFavouriteBackup.serializer()) {
                // Old work state is projected onto its anchor, without restoring the removed entity graph.
                val anchor = it.anchorMangaId?.let(::mapMangaId)
                if (anchor != null && anchor in anchors) favourite(it.toFavouriteEntity(anchor))
                else require(it.deletedAt != 0L) { localizeError("旧备份收藏缺少作品锚点") }
            }
            archive.rows(BackupSection.WORK_HISTORY, WorkHistoryBackup.serializer()) {
                val anchor = mapMangaId(it.anchorMangaId)
                if (anchor in anchors) history(it.toHistoryEntity().copy(mangaId = anchor))
                else require(it.deletedAt != 0L) { localizeError("旧备份历史缺少作品锚点") }
            }
            archive.rows(BackupSection.BOOKMARKS, BookmarkBackup.serializer()) { backup ->
                val targetMangaId = saveContent(
                    backup.manga,
                    backup.tags.ifEmpty { backup.manga.tags },
                    contentIdMap = contentIdMap,
                    keepsLocal = keepsLocal,
                )
                for (row in backup.bookmarks) {
                    currentCoroutineContext().ensureActive()
                    require(row.mangaId == backup.manga.id) { localizeError("备份书签作品编号不一致") }
                    require(row.page >= 0 && row.scroll >= 0) { localizeError("备份书签位置无效") }
                    val raw = row.toEntity().let {
                        it.copy(mangaId = targetMangaId, percent = normalizeBackupPercent(it.percent))
                    }
                    val remappedChapterId = database.remapLegacyExtensionChapterId(targetMangaId, raw.chapterId)
                    val remappedPageId = if (raw.pageId == raw.chapterId) remappedChapterId else raw.pageId
                    val remote = raw.copy(pageId = remappedPageId, chapterId = remappedChapterId)
                    val local = database.getBookmarksDao().find(remote.mangaId, remote.pageId)
                    if (local != null && keepsLocal) continue
                    val remoteIsLegacy = MihonModelRules.isLegacyChapterIdShape(remote.chapterId)
                    val localIsLegacy = local != null && MihonModelRules.isLegacyChapterIdShape(local.chapterId)
                    val isRekeyedLegacyMatch = local != null &&
                        local.page == remote.page &&
                        remoteIsLegacy != localIsLegacy
                    require(
                        local == null ||
                            (local.chapterId == remote.chapterId && local.page == remote.page) ||
                            isRekeyedLegacyMatch,
                    ) {
                        localizeError("备份书签编号与本地页面冲突")
                    }
                    val effectiveRemote = if (isRekeyedLegacyMatch && remoteIsLegacy) {
                        remote.copy(chapterId = local!!.chapterId)
                    } else {
                        remote
                    }
                    val upgradeLegacyLocal = isRekeyedLegacyMatch && localIsLegacy
                    if (local == null || effectiveRemote.createdAt >= local.createdAt || upgradeLegacyLocal) {
                        val merged = if (upgradeLegacyLocal && effectiveRemote.createdAt < local!!.createdAt) {
                            local.copy(chapterId = effectiveRemote.chapterId)
                        } else {
                            effectiveRemote
                        }
                        database.getBookmarksDao().upsert(listOf(merged))
                    }
                    restored++
                }
            }
            suspend fun statistic(remote: StatsEntity) {
                val mapped = remote.copy(mangaId = mapMangaId(remote.mangaId))
                require(mapped.mangaId in database.getMangaDao()) { localizeError("备份阅读统计缺少对应作品") }
                require(mapped.duration >= 0 && mapped.pages >= 0) { localizeError("备份阅读统计无效") }
                val local = database.getStatsDao().find(mapped.mangaId, mapped.startedAt)
                // Session counters have no update timestamp; merge maxima rather than add duplicate totals.
                database.getStatsDao().upsert(mapped.copy(duration = maxOf(mapped.duration, local?.duration ?: 0),
                    pages = maxOf(mapped.pages, local?.pages ?: 0)))
                restored++
            }
            archive.rows(BackupSection.STATS, StatisticBackup.serializer()) {
                val targetMangaId = mapMangaId(it.mangaId)
                val mappedStat = if (targetMangaId == it.mangaId) {
                    it
                } else {
                    StatisticBackup(targetMangaId, it.startedAt, it.duration, it.pages, it.session)
                }
                database.restoreReadingStatistic(mappedStat)
                restored++
            }
            archive.rows(BackupSection.WORK_STATS, WorkStatisticBackup.serializer()) {
                // Removed work ownership is read only as a legacy projection anchor.
                val anchor = mapMangaId(it.anchorMangaId)
                if (anchor in anchors) statistic(it.toStatsEntity().copy(mangaId = anchor))
            }
            archive.rows(BackupSection.SOURCES, SourceBackup.serializer()) {
                if (keepsLocal) database.getSourcesDao().insertIfAbsent(listOf(it.toEntity()))
                else database.getSourcesDao().upsert(it.toEntity())
                restored++
            }
            archive.rows(BackupSection.SOURCE_ORIGINS, SourceOriginBackup.serializer()) {
                require(it.sourceKey.isNotBlank()) { localizeError("备份来源分组无效") }
                val local = database.getSourceOriginsDao().getByKey(it.sourceKey)
                if (local == null || it.updatedAt >= local.updatedAt) database.getSourceOriginsDao().upsert(it.toEntity())
                restored++
            }
            archive.rows(BackupSection.EXTENSION_REPOS, ExtensionRepoBackup.serializer()) {
                require(it.baseUrl.isNotBlank()) { localizeError("备份扩展仓库地址无效") }
                val repo = it.toEntity()
                val dao = database.getExternalExtensionRepoDao()
                if (!keepsLocal || dao.get(repo.type, repo.baseUrl) == null) dao.upsert(repo)
                restored++
            }
            // Rows of works the archive does not carry are skipped rather than failing the whole merge.
            archive.rows(BackupSection.TRACKS, TrackBackup.serializer()) {
                val targetMangaId = mapMangaId(it.mangaId)
                if (targetMangaId in database.getMangaDao()) {
                    val entity = it.toEntity()
                    val remapped = TrackEntity(
                        mangaId = targetMangaId,
                        lastChapterId = database.remapLegacyExtensionChapterId(targetMangaId, entity.lastChapterId),
                        newChapters = entity.newChapters,
                        lastCheckTime = entity.lastCheckTime,
                        lastChapterDate = entity.lastChapterDate,
                        lastResult = entity.lastResult,
                        lastError = entity.lastError,
                    )
                    database.mergeRestoredTrack(remapped)
                    restored++
                }
            }
            archive.rows(BackupSection.TRACK_LOGS, TrackLogBackup.serializer()) {
                val targetMangaId = mapMangaId(it.mangaId)
                if (targetMangaId in database.getMangaDao()) {
                    val entity = it.toEntity()
                    val remapped = TrackLogEntity(
                        id = entity.id,
                        mangaId = targetMangaId,
                        chapters = entity.chapters,
                        createdAt = entity.createdAt,
                        isUnread = entity.isUnread,
                        chapterMetadata = entity.chapterMetadata,
                    )
                    database.mergeRestoredTrackLog(remapped)
                    restored++
                }
            }
            val trackingRows = ArrayList<SyncTrackingBinding>(TRACKING_BINDINGS_BATCH_SIZE)
            archive.rows(BackupSection.TRACKING_BINDINGS, SyncTrackingBinding.serializer()) { row ->
                trackingRows.add(row)
                if (trackingRows.size >= TRACKING_BINDINGS_BATCH_SIZE) {
                    database.applyBackupTrackingBindings(trackingRows)
                    trackingRows.clear()
                }
                restored++
            }
            database.applyBackupTrackingBindings(trackingRows)
            archive.rows(BackupSection.GLOSSARIES, GlossaryBackup.serializer()) {
                database.restoreGlossary(it); restored++
            }
            restored
        }
    }

    private fun normalizeBackupPercent(percent: Float): Float = when {
        !percent.isFinite() -> BACKUP_PROGRESS_NONE
        percent in -1f..1f -> percent
        percent > 1f && percent <= 1f + PERCENT_OVERSHOOT -> 1f
        else -> BACKUP_PROGRESS_NONE
    }

    /** A scroll offset the reader can restore: Android may write `NaN`/`Infinity` for a session it never measured. */
    private fun normalizeBackupScroll(scroll: Float): Float = if (scroll.isFinite() && scroll >= 0f) scroll else 0f

    private suspend fun saveContent(
        backup: ContentBackup,
        tagBackups: Set<TagBackup> = backup.tags,
        contentIdMap: MutableMap<Long, Long>,
        keepsLocal: Boolean,
    ): Long {
        val raw = backup.toEntity()
        val mappedId = contentIdMap[raw.id]
        val existingAtId = database.getMangaDao().find(mappedId ?: raw.id)?.manga
        val matchedByUrl = if (existingAtId == null && MihonModelRules.isExtensionSourceName(raw.source)) {
            raw.url.takeIf(String::isNotBlank)?.let {
                database.getMangaDao().findBySourceAndUrl(raw.source, it)?.manga
            } ?: raw.publicUrl.takeIf(String::isNotBlank)?.let {
                database.getMangaDao().findBySourceAndPublicUrl(raw.source, it)?.manga
            }
        } else {
            null
        }
        val local = existingAtId ?: matchedByUrl
        val targetId = local?.id ?: raw.id
        if (targetId != raw.id) {
            contentIdMap[raw.id] = targetId
        }
        val candidate = if (targetId == raw.id) raw else raw.copy(id = targetId)
        require(local == null || (local.source == candidate.source &&
            (local.url == candidate.url || (local.publicUrl.isNotBlank() && local.publicUrl == candidate.publicUrl)))) {
            ERROR_ARGUMENT.replace(localizeError("备份作品编号与本地记录冲突：%@")) { candidate.id.toString() }
        }
        val tags = tagBackups.map { it.toEntity() }
        require(tags.map { it.id }.toSet().size == tags.size) { localizeError("备份包含重复标签编号") }
        val oldTags = database.getTagsDao().findByIds(tags.map { it.id }).associateBy { it.id }
        val stableTags = tags.map { tag ->
            val previous = oldTags[tag.id]
            require(previous == null || (previous.source == tag.source && previous.key == tag.key)) { localizeError("备份标签编号冲突") }
            tag.copy(isPinned = tag.isPinned || previous?.isPinned == true)
        }
        if (local != null && keepsLocal) return targetId
        database.getTagsDao().upsert(if (keepsLocal) stableTags.filter { it.id !in oldTags } else stableTags)
        // The Android wire format has no opaque source data/description/chapters; retain existing details.
        database.getMangaDao().upsert(candidate.copy(description = local?.description, sourceData = local?.sourceData), stableTags)
        return targetId
    }

    companion object {
        private const val PERCENT_OVERSHOOT = 0.1f
        private const val TRACKING_BINDINGS_BATCH_SIZE = 100
        private val ERROR_ARGUMENT = Regex("%(?:1\\$)?@")

        val supportedSections = setOf(BackupSection.CONTENTS, BackupSection.CATEGORIES, BackupSection.FAVOURITES,
            BackupSection.HISTORY, BackupSection.SOURCES, BackupSection.WORK_FAVOURITES, BackupSection.WORK_HISTORY,
            BackupSection.BOOKMARKS, BackupSection.STATS, BackupSection.WORK_STATS, BackupSection.SOURCE_ORIGINS,
            BackupSection.EXTENSION_REPOS, BackupSection.TRACKS, BackupSection.TRACK_LOGS,
            BackupSection.TRACKING_BINDINGS, BackupSection.GLOSSARIES)

        fun requireSupported(index: BackupIndex, localizeError: (String) -> String = { it }) {
            require(index.semanticSchemaVersion in 1..BackupIndex.CURRENT_SYNC_SCHEMA_VERSION &&
                index.transportGeneration in 1..BackupIndex.WRITER_GENERATION_V3) { localizeError("备份版本尚不支持") }
        }

        /** Reads every present section once, so a malformed row fails the preview rather than the merge. */
        suspend fun count(input: LibraryBackupInput, present: Set<BackupSection>,
            localizeError: (String) -> String = { it }): Map<BackupSection, Int> {
            val counts = linkedMapOf<BackupSection, Int>()
            suspend fun <T> count(section: BackupSection, serializer: DeserializationStrategy<T>, size: (T) -> Int = { 1 }) {
                if (section !in present) return
                var count = 0L
                input.rows(section, serializer) {
                    count += size(it)
                    require(count <= Int.MAX_VALUE) { localizeError("备份记录数量超出范围") }
                }
                counts[section] = count.toInt()
            }
            count(BackupSection.CONTENTS, ContentBackup.serializer())
            count(BackupSection.CATEGORIES, CategoryBackup.serializer())
            count(BackupSection.FAVOURITES, FavouriteBackup.serializer())
            count(BackupSection.HISTORY, HistoryBackup.serializer())
            count(BackupSection.SOURCES, SourceBackup.serializer())
            count(BackupSection.WORK_FAVOURITES, WorkFavouriteBackup.serializer())
            count(BackupSection.WORK_HISTORY, WorkHistoryBackup.serializer())
            count(BackupSection.BOOKMARKS, BookmarkBackup.serializer()) { it.bookmarks.size }
            count(BackupSection.STATS, StatisticBackup.serializer())
            count(BackupSection.WORK_STATS, WorkStatisticBackup.serializer())
            count(BackupSection.SOURCE_ORIGINS, SourceOriginBackup.serializer())
            count(BackupSection.EXTENSION_REPOS, ExtensionRepoBackup.serializer())
            count(BackupSection.TRACKS, TrackBackup.serializer())
            count(BackupSection.TRACK_LOGS, TrackLogBackup.serializer())
            count(BackupSection.TRACKING_BINDINGS, SyncTrackingBinding.serializer())
            count(BackupSection.GLOSSARIES, GlossaryBackup.serializer())
            require(counts.isNotEmpty()) { localizeError("备份没有可恢复的图书馆数据或来源节") }
            return counts
        }
    }
}
