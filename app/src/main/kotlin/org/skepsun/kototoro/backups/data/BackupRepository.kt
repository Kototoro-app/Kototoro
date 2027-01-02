package org.skepsun.kototoro.backups.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import androidx.collection.ArrayMap
import androidx.room.withTransaction
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.serializer
import org.json.JSONArray
import org.json.JSONObject
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.data.model.BackupIndex
import org.skepsun.kototoro.backups.data.model.forKotatsuCompatibility
import org.skepsun.kototoro.backups.data.model.BookmarkBackup
import org.skepsun.kototoro.backups.data.model.CategoryBackup
import org.skepsun.kototoro.backups.data.model.ContentBackup
import org.skepsun.kototoro.backups.data.model.ExtensionRepoBackup
import org.skepsun.kototoro.backups.data.model.FavouriteBackup
import org.skepsun.kototoro.backups.data.model.GlossaryBackup
import org.skepsun.kototoro.backups.data.model.HistoryBackup
import org.skepsun.kototoro.backups.data.model.ScrobblingBackup
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.tracker.domain.remapLegacyExtensionChapterId
import org.skepsun.kototoro.backups.data.model.SourceBackup
import org.skepsun.kototoro.scrobbling.common.data.restoreScrobbling
import org.skepsun.kototoro.settings.sources.groups.SOURCE_GROUP_MAX_BYTES
import org.skepsun.kototoro.settings.sources.groups.SourceGroup
import org.skepsun.kototoro.settings.sources.groups.SourceGroupJson
import org.skepsun.kototoro.settings.sources.groups.isValid
import org.skepsun.kototoro.backups.data.model.SourceOriginBackup
import org.skepsun.kototoro.backups.data.model.StatisticBackup
import org.skepsun.kototoro.backups.data.model.TagBackup
import org.skepsun.kototoro.backups.data.model.TrackBackup
import org.skepsun.kototoro.backups.data.model.TrackLogBackup
import org.skepsun.kototoro.backups.data.model.WorkFavouriteBackup
import org.skepsun.kototoro.backups.data.model.WorkHistoryBackup
import org.skepsun.kototoro.backups.data.model.WorkStatisticBackup
import org.skepsun.kototoro.backups.domain.BackupRestoreFormat
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.CrossEditionRestore
import org.skepsun.kototoro.core.edition.newCategoryId
import org.skepsun.kototoro.core.library.ForeignCategory
import org.skepsun.kototoro.backups.domain.of
import org.skepsun.kototoro.backups.domain.SourceOriginMaterializer
import org.skepsun.kototoro.core.library.applyBackupTrackingBindings
import org.skepsun.kototoro.core.library.dumpGlossaries
import org.skepsun.kototoro.core.library.restoreGlossary
import org.skepsun.kototoro.core.library.dumpDriveTrackingBindings
import org.skepsun.kototoro.core.model.ContentIdentityKeys
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ExternalExtensionRepoEntity
import org.skepsun.kototoro.core.db.entity.RestoreCheckpointDao
import org.skepsun.kototoro.core.db.entity.RestoreCheckpointEntity
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.core.edition.PureLibraryGuard
import org.skepsun.kototoro.core.edition.PureWorkClassifier
import org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import org.skepsun.kototoro.core.prefs.withWebDavSettingsOf
import org.skepsun.kototoro.settings.sources.groups.SourceGroupsDirectory
import org.skepsun.kototoro.core.util.CompositeResult
import org.skepsun.kototoro.core.util.progress.Progress
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.filter.data.PersistableFilter
import org.skepsun.kototoro.filter.data.SavedFiltersRepository
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.data.TapGridSettings
import org.skepsun.kototoro.settings.sources.unified.UnifiedRecommendedRepositories
import org.skepsun.kototoro.settings.sources.unified.UnifiedRecommendedRepository
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourceKind
import org.skepsun.kototoro.tracker.data.mergeRestoredTrack
import org.skepsun.kototoro.tracker.data.mergeRestoredTrackLog
import org.skepsun.kototoro.tracker.data.normalizeTrackFeedState
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

private const val TAG = "BackupRepo"
private const val RESTORE_TRANSACTION_BATCH_SIZE = 100

/** Stands in the category mapping for a category of the other edition that was deleted in this library. */
private const val CATEGORY_DELETED_LOCALLY = Long.MIN_VALUE

private val LEGACY_RESTORE_ONLY_SECTIONS = setOf(
    BackupSection.ENTITY_GRAPH_ENTITIES,
    BackupSection.ENTITY_GRAPH_BINDINGS,
    BackupSection.ENTITY_GRAPH_RELATIONS,
    BackupSection.ENTITY_GRAPH_PREFS,
    BackupSection.WORK_HISTORY,
    BackupSection.WORK_FAVOURITES,
    BackupSection.WORK_STATS,
)

private val DEFERRED_RESTORE_ORDER = listOf(
    BackupSection.CATEGORIES,
    BackupSection.CONTENTS,
    BackupSection.HISTORY,
    BackupSection.FAVOURITES,
    BackupSection.BOOKMARKS,
    BackupSection.SCROBBLING,
    BackupSection.STATS,
    BackupSection.WORK_HISTORY,
    BackupSection.WORK_FAVOURITES,
    BackupSection.WORK_STATS,
    BackupSection.TRACKS,
    BackupSection.TRACK_LOGS,
)

private val MAPPING_SNAPSHOT_SECTIONS = setOf(
    BackupSection.CATEGORIES,
    BackupSection.CONTENTS,
    BackupSection.HISTORY,
    BackupSection.FAVOURITES,
    BackupSection.BOOKMARKS,
)

private val BackupSection.requiresDeferredRestore: Boolean
    get() = this in DEFERRED_RESTORE_ORDER

/** The table a section restores into; legacy WORK_* sections share the manga tables. */
private val BackupSection.restoreTarget: BackupSection
    get() = when (this) {
        BackupSection.WORK_HISTORY -> BackupSection.HISTORY
        BackupSection.WORK_FAVOURITES -> BackupSection.FAVOURITES
        BackupSection.WORK_STATS -> BackupSection.STATS
        else -> this
    }

@Serializable
private data class RestoreMappingSnapshotDto(
    val legacyCategoryIdMapping: Map<String, Long> = emptyMap(),
    val restoredContentIdMapping: Map<String, Long> = emptyMap(),
)

/**
 * 恢复会话 checkpoint 跟踪器：在同一行里持久化「已完成节」与「跨节映射快照」，
 * 使被打断的恢复（进程被杀 / 崩溃 / 取消）能以相同的 restore_id 断点续传。
 */
private class RestoreCheckpointSession(
    private val dao: RestoreCheckpointDao,
    private val id: String,
    private val mode: BackupRepository.RestoreMode,
    private val sections: Set<BackupSection>,
    private val json: Json,
    legacyCategoryIdMapping: MutableMap<Long, Long>,
    restoredContentIdMapping: MutableMap<Long, Long>,
) {

    private val scopeLegacyCategoryIdMapping = legacyCategoryIdMapping
    private val scopeRestoredContentIdMapping = restoredContentIdMapping

    /** 已完成并落盘的节（处理顺序）。 */
    val done = LinkedHashSet<BackupSection>()

    /** checkpoint 里已有的已完成节数量（用于 resume 后的起始进度）。 */
    var startedDoneCount = 0
        private set

    val isResuming: Boolean
        get() = startedDoneCount > 0

    private fun encodeDone(): String {
        return json.encodeToString(done.toList().map { it.name })
    }

    private fun encodeMapping(): String {
        return json.encodeToString(
            RestoreMappingSnapshotDto(
                legacyCategoryIdMapping = scopeLegacyCategoryIdMapping.entries
                    .associate { (k, v) -> k.toString() to v },
                restoredContentIdMapping = scopeRestoredContentIdMapping.entries
                    .associate { (k, v) -> k.toString() to v },
            ),
        )
    }

    suspend fun load(): Boolean {
        val row = dao.findById(id) ?: return false
        if (row.mode != mode.name) return false
        val storedSections = runCatching {
            json.decodeFromString<List<String>>(row.sectionsJson).mapNotNullTo(linkedSetOf()) {
                runCatching { BackupSection.valueOf(it) }.getOrNull()
            }
        }.getOrDefault(emptySet())
        if (storedSections != sections) return false
        val storedDone = runCatching {
            json.decodeFromString<List<String>>(row.doneJson).mapNotNullTo(linkedSetOf()) {
                runCatching { BackupSection.valueOf(it) }.getOrNull()
            }
        }.getOrDefault(emptySet())
        done += storedDone.filterTo(linkedSetOf()) { it in sections }
        startedDoneCount = done.size
        row.mappingJson?.let { raw ->
            runCatching {
                json.decodeFromString<RestoreMappingSnapshotDto>(raw)
            }.onSuccess { snapshot ->
                snapshot.legacyCategoryIdMapping.forEach { (k, v) ->
                    scopeLegacyCategoryIdMapping[k.toLongOrNull() ?: return@forEach] = v
                }
                snapshot.restoredContentIdMapping.forEach { (k, v) ->
                    scopeRestoredContentIdMapping[k.toLongOrNull() ?: return@forEach] = v
                }
            }
        }
        return true
    }

    suspend fun advance(section: BackupSection, mappingChanged: Boolean = false) {
        done += section
        val hasMappingSource = mappingChanged || MAPPING_SNAPSHOT_SECTIONS.any { it in done }
        dao.upsert(
            RestoreCheckpointEntity(
                id = id,
                mode = mode.name,
                sectionsJson = json.encodeToString(sections.map { it.name }),
                doneJson = encodeDone(),
                mappingJson = if (hasMappingSource) encodeMapping() else null,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun complete() {
        dao.deleteById(id)
    }
}

@Reusable
class BackupRepository @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val database: MangaDatabase,
    private val settings: AppSettings,
    private val tapGridSettings: TapGridSettings,
    private val mangaSourcesRepository: ContentSourcesRepository,
    private val savedFiltersRepository: SavedFiltersRepository,
    private val sourceStateModifiedStore: org.skepsun.kototoro.sync.google.domain.SourceStateModifiedStore,
) {

    private val sourceLocks: org.skepsun.kototoro.settings.sources.lock.SourceLockStore
        get() = org.skepsun.kototoro.settings.sources.lock.SourceLockStore.get(appContext)

    enum class ExportFormat(
        val sections: List<BackupSection>,
    ) {
        KOTOTORO(BackupSection.entries.filterNot { it in LEGACY_RESTORE_ONLY_SECTIONS }),
        KOTATSU(BackupRestoreFormat.KOTATSU_COMPATIBLE_SECTIONS),
    }

    enum class RestoreMode {
        MERGE,
        SNAPSHOT_REPLACE,
    }

    private fun logAuth(msg: String) = runCatching { println("[BackupAuth] $msg") }

    private val json = Json {
        allowSpecialFloatingPointValues = true
        coerceInputValues = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        useAlternativeNames = false
    }

    data class RestoreBackupResult(
        val result: CompositeResult,
        val legacyJarReposImported: Boolean,
        val backupIndex: BackupIndex?,
        val resumedSections: Int = 0,
    )

    data class RestoreSemanticContext(
        val transportGeneration: Int,
        val semanticSchemaVersion: Int,
    ) {
        val isLegacySemanticSchema: Boolean
            get() = semanticSchemaVersion < BackupIndex.LEGACY_SEMANTIC_SCHEMA_BOUNDARY

        /** A current-writer, current-schema snapshot whose merged result may be re-uploaded. */
        val isAuthoritativeSchema: Boolean
            get() = transportGeneration >= BackupIndex.WRITER_GENERATION_V3 && !isLegacySemanticSchema
    }

    private fun dumpContentSnapshots(): Flow<ContentBackup> = flow {
        val anchorIds = LinkedHashSet<Long>()
        anchorIds += database.getHistoryDao().findAllEntriesIncludingDeleted().map { it.mangaId }
        anchorIds += database.getFavouritesDao().findAllEntriesIncludingDeleted().map { it.mangaId }
        database.dumpReadingStatistics().collect { anchorIds += it.mangaId }
        if (anchorIds.isEmpty()) {
            return@flow
        }
        anchorIds.chunked(RESTORE_TRANSACTION_BATCH_SIZE).forEach { chunk ->
            database.getMangaDao().findWithTagsByIds(chunk).forEach { content ->
                emit(ContentBackup(content))
            }
        }
    }

    suspend fun createBackup(
        output: ZipOutputStream,
        progress: FlowCollector<Progress>?,
        format: ExportFormat = ExportFormat.KOTOTORO,
    ) {
        progress?.emit(Progress.INDETERMINATE)
        val installedSources = if (format == ExportFormat.KOTOTORO) {
            mangaSourcesRepository.getAllAvailableSourcesUnfiltered()
        } else {
            null
        }
        var commonProgress = Progress(0, format.sections.size)
        val exportedAt = System.currentTimeMillis()
        val kotatsuSourceNames = if (format == ExportFormat.KOTATSU) {
            mangaSourcesRepository.getAllAvailableSourcesUnfiltered()
                .filterIsInstance<KotatsuParserSource>()
                .mapTo(LinkedHashSet()) { it.name }
        } else {
            emptySet()
        }
        for (section in format.sections) {
            when (section) {
                BackupSection.INDEX -> output.writeJsonArray(
                    section = BackupSection.INDEX,
                    data = flowOf(
                        when (format) {
                            ExportFormat.KOTOTORO -> BackupIndex(
                                deviceId = settings.backupDeviceId,
                                dataVersion = settings.backupWebDavDataVersion + 1,
                                exportedAt = exportedAt,
                            )
                            ExportFormat.KOTATSU -> BackupIndex.forKotatsuCompatibility(exportedAt)
                        },
                    ),
                    serializer = serializer(),
                )

                BackupSection.HISTORY -> output.writeJsonArray(
                    section = BackupSection.HISTORY,
                    data = database.getHistoryDao().dump()
                        .filter { it.history.deletedAt == 0L }
                        .filter { format != ExportFormat.KOTATSU || it.manga.source in kotatsuSourceNames }
                        .map { HistoryBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.CATEGORIES -> output.writeJsonArray(
                    section = BackupSection.CATEGORIES,
                    data = database.getFavouriteCategoriesDao().findAll().map(::CategoryBackup).asFlow(),
                    serializer = serializer(),
                )

                BackupSection.FAVOURITES -> output.writeJsonArray(
                    section = BackupSection.FAVOURITES,
                    data = database.getFavouritesDao().dump()
                        .filter { it.favourite.deletedAt == 0L }
                        .filter { format != ExportFormat.KOTATSU || it.manga.source in kotatsuSourceNames }
                        .map { FavouriteBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.SETTINGS -> output.writeString(
                    section = BackupSection.SETTINGS,
                    data = dumpSettings(),
                )

                BackupSection.SETTINGS_READER_GRID -> output.writeString(
                    section = BackupSection.SETTINGS_READER_GRID,
                    data = dumpReaderGridSettings(),
                )

                BackupSection.BOOKMARKS -> output.writeJsonArray(
                    section = BackupSection.BOOKMARKS,
                    data = database.getBookmarksDao().dump().map {
                        BookmarkBackup(
                            manga = it.first,
                            entities = it.second,
                        )
                    }.filter { format != ExportFormat.KOTATSU || it.manga.source in kotatsuSourceNames },
                    serializer = serializer(),
                )

                BackupSection.SOURCES -> output.writeJsonArray(
                    section = BackupSection.SOURCES,
                    data = (
                        if (format == ExportFormat.KOTATSU) {
                            database.getSourcesDao().dumpEnabled()
                        } else {
                            database.getSourcesDao().findAll().asFlow()
                        }
                    ).filter { format != ExportFormat.KOTATSU || it.source in kotatsuSourceNames }
                        .map { SourceBackup(it, exportLockCode(sourceLocks.get(it.source))) }
                        .let { native ->
                            if (format == ExportFormat.KOTATSU || EditionProfile.isPure) {
                                native
                            } else {
                                // JSON sources are stored in their own table; export their locks too.
                                kotlinx.coroutines.flow.flow {
                                    emitAll(native)
                                    database.getJsonSourceDao().findAll().forEach {
                                        emit(
                                            SourceBackup(
                                                source = it.id,
                                                sortKey = 0,
                                                lastUsedAt = it.lastUsedAt,
                                                addedIn = 0,
                                                isPinned = it.isPinned,
                                                isEnabled = it.enabled,
                                                lock = exportLockCode(sourceLocks.get(it.id)),
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                    serializer = serializer(),
                )

                BackupSection.SOURCE_ORIGINS -> output.writeJsonArray(
                    section = BackupSection.SOURCE_ORIGINS,
                    data = materializeSourceOrigins(installedSources),
                    serializer = serializer(),
                )

                BackupSection.EXTENSION_REPOS -> {
                    val repoTypes = if (EditionProfile.isPure) {
                        PureContentPolicy.EXTENSION_TYPES
                    } else {
                        ExternalExtensionType.entries
                    }
                    val repos = buildList {
                        for (type in repoTypes) {
                            addAll(database.getExternalExtensionRepoDao().getByType(type))
                        }
                    }
                    output.writeJsonArray(
                        section = BackupSection.EXTENSION_REPOS,
                        data = repos.asFlow().map { ExtensionRepoBackup(it) },
                        serializer = serializer(),
                    )
                }

                BackupSection.EXTENSION_GROUPS -> output.writeJsonArray(
                    section = BackupSection.EXTENSION_GROUPS,
                    data = readStoredSourceGroups().asFlow(),
                    serializer = serializer(),
                )

                BackupSection.SCROBBLING -> output.writeJsonArray(
                    section = BackupSection.SCROBBLING,
                    data = database.getScrobblingDao().dumpEnabled()
                        .filter { scrobbling ->
                            format != ExportFormat.KOTATSU ||
                                database.getMangaDao().find(scrobbling.mangaId)
                                    ?.manga
                                    ?.source
                                    ?.let { it in kotatsuSourceNames } == true
                        }
                        .map { ScrobblingBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.TRACKS -> output.writeJsonArray(
                    section = BackupSection.TRACKS,
                    data = database.getTracksDao().dump().asFlow().map { TrackBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.TRACKING_BINDINGS -> {
                    val bindings = database.withTransaction { database.dumpDriveTrackingBindings() }
                    if (bindings.isNotEmpty()) {
                        output.writeJsonArray(
                            section = BackupSection.TRACKING_BINDINGS,
                            data = bindings.asFlow(),
                            serializer = SyncTrackingBinding.serializer(),
                        )
                    }
                }

                BackupSection.GLOSSARIES -> {
                    val glossaries = database.dumpGlossaries()
                    if (glossaries.isNotEmpty()) {
                        output.writeJsonArray(
                            section = BackupSection.GLOSSARIES,
                            data = glossaries.asFlow(),
                            serializer = serializer(),
                        )
                    }
                }

                BackupSection.TRACK_LOGS -> output.writeJsonArray(
                    section = BackupSection.TRACK_LOGS,
                    data = database.getTrackLogsDao().dump().asFlow().map { TrackLogBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.CONTENTS -> output.writeJsonArray(
                    section = BackupSection.CONTENTS,
                    data = dumpContentSnapshots(),
                    serializer = serializer(),
                )

                BackupSection.STATS -> output.writeJsonArray(
                    section = BackupSection.STATS,
                    data = database.dumpReadingStatistics()
                        .filter { stat ->
                            format != ExportFormat.KOTATSU ||
                                database.getMangaDao().find(stat.mangaId)?.manga?.source in kotatsuSourceNames
                        },
                    serializer = serializer(),
                )

                BackupSection.WORK_HISTORY,
                BackupSection.WORK_FAVOURITES,
                BackupSection.WORK_STATS,
                BackupSection.ENTITY_GRAPH_ENTITIES,
                BackupSection.ENTITY_GRAPH_BINDINGS,
                BackupSection.ENTITY_GRAPH_RELATIONS,
                BackupSection.ENTITY_GRAPH_PREFS -> error("Legacy entity sections are restore-only")

                BackupSection.SAVED_FILTERS -> {
                    val sources = mangaSourcesRepository.getEnabledSources().filter { source ->
                        format != ExportFormat.KOTATSU || source.name in kotatsuSourceNames
                    }
                    val filters = sources.flatMap { source ->
                        savedFiltersRepository.getAll(source)
                    }
                    output.writeJsonArray(
                        section = BackupSection.SAVED_FILTERS,
                        data = filters.asFlow(),
                        serializer = serializer(),
                    )
                }

                BackupSection.AUTH -> output.writeString(
                    section = BackupSection.AUTH,
                    data = dumpAuth(),
                )
            }
            progress?.emit(commonProgress)
            commonProgress++
        }
        progress?.emit(commonProgress)
    }

    private suspend fun materializeSourceOrigins(
        installedSources: List<ContentSource>? = null,
    ): Flow<SourceOriginBackup> = flow {
        val now = System.currentTimeMillis()
        val existing = database.getSourceOriginsDao().findAll().associateBy { it.sourceKey }
        val installedByName = (installedSources ?: mangaSourcesRepository.getAllAvailableSourcesUnfiltered())
            .associateBy { it.name }
        val keys = LinkedHashSet<String>()
        keys += existing.keys
        keys += database.getSourcesDao().findAll().map { it.source }
        keys += installedByName.keys
        keys += database.getMangaDao().distinctSources()
        keys.sorted().forEach { key ->
            val origin = existing[key]
                ?: SourceOriginMaterializer.minimalOrigin(key, installedByName[key], now)
            emit(SourceOriginBackup.fromEntity(origin))
        }
    }

    private suspend fun materializeSourceOriginsIntoDb() {
        val now = System.currentTimeMillis()
        val existing = database.getSourceOriginsDao().findAll().associateBy { it.sourceKey }
        val installedByName = mangaSourcesRepository.getAllAvailableSourcesUnfiltered()
            .associateBy { it.name }
        val keys = LinkedHashSet<String>()
        keys += database.getSourcesDao().findAll().map { it.source }
        keys += database.getMangaDao().distinctSources()
        keys -= existing.keys
        keys.sorted().forEach { key ->
            database.getSourceOriginsDao().upsert(
                SourceOriginMaterializer.minimalOrigin(key, installedByName[key], now),
            )
        }
    }

    suspend fun restoreBackup(
        input: ZipInputStream,
        sections: Set<BackupSection>,
        progress: FlowCollector<Progress>?,
        restoreMode: RestoreMode = RestoreMode.MERGE,
        checkpointId: String? = null,
        preserveLocalSources: Boolean = false,
        isFromWebDav: Boolean = false,
        /** For a merge of a backup that is not the latest word: it mostly adds what is missing. */
        olderBackups: OlderBackupsMerge? = null,
    ): RestoreBackupResult {
        val restoreStartedAt = SystemClock.elapsedRealtime()
        val effectiveSections = sections.withImplicitRestoreSections()
        Log.d(TAG, "restoreBackup: start mode=$restoreMode sections=${effectiveSections.joinToString()}")
        progress?.emit(Progress.INDETERMINATE)
        var entry = input.nextEntry
        var result = CompositeResult.EMPTY
        val archiveSections = linkedSetOf<BackupSection>()
        val restoredSections = linkedSetOf<BackupSection>()
        val legacyCategoryIdMapping = LinkedHashMap<Long, Long>()
        val restoredContentIdMap = LinkedHashMap<Long, Long>()
        val restoredLinks = HashSet<Pair<Int, Long>>()
        fun mapContentId(id: Long): Long = restoredContentIdMap[id] ?: id
        val deferredEntries = LinkedHashMap<BackupSection, ByteArray>()
        var backupIndex: BackupIndex? = null
        var restoreContext = resolveRestoreSemanticContext(null)
        val checkpoint = checkpointId?.takeIf { it.isNotBlank() }?.let { id ->
            RestoreCheckpointSession(
                dao = database.getRestoreCheckpointDao(),
                id = id,
                mode = restoreMode,
                sections = effectiveSections,
                json = json,
                legacyCategoryIdMapping = legacyCategoryIdMapping,
                restoredContentIdMapping = restoredContentIdMap,
            ).also { it.load() }
        }
        if (checkpoint?.isResuming == true) {
            Log.i(
                TAG,
                "restoreBackup: RESUMING from " +
                    checkpoint.startedDoneCount + "/" + effectiveSections.size + " sections",
            )
        }
        var commonProgress = Progress(
            checkpoint?.startedDoneCount?.coerceIn(0, effectiveSections.size) ?: 0,
            effectiveSections.size,
        )
        progress?.emit(commonProgress)
        val pureLibrary = if (EditionProfile.isPure) PureLibraryGuard(database) else null
        var pureClassifier: PureWorkClassifier? = null
        val worksLeftOut = HashSet<Long>()
        // The index is the first entry of every archive, so this is settled before any other section.
        var isForeignBackup = false
        database.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys = OFF")
        try {
            /** The sections calling this are deferred, so SOURCE_ORIGINS of the same archive is already stored. */
            suspend fun isLeftOutOfPure(manga: ContentBackup): Boolean {
                if (pureLibrary == null) return false
                val classifier = pureClassifier ?: pureLibrary.classifier().also { pureClassifier = it }
                if (classifier.isSupported(manga.source, manga.contentType)) return false
                worksLeftOut += manga.id
                return true
            }

            /** Sections that only carry an id follow the works; foreign keys are off and would not stop them. */
            suspend fun isMissingInPure(mangaId: Long): Boolean =
                pureLibrary != null && mangaId !in database.getMangaDao()

            suspend fun restoreSection(section: BackupSection?, sectionInput: InputStream): CompositeResult {
                val sectionStartedAt = SystemClock.elapsedRealtime()
                // This section is deliberately not deferred: resolve portable owner IDs before
                // applying the numeric-ID based legacy content sections.
                val portableTracking = BackupSection.TRACKING_BINDINGS in restoredSections
                val sectionResult = when (section) {
                    BackupSection.INDEX -> {
                        backupIndex = sectionInput.readBackupIndex()
                        restoreContext = resolveRestoreSemanticContext(backupIndex)
                        isForeignBackup = CrossEditionRestore.isForeign(BackupEdition.ofAppId(backupIndex?.appId))
                        check(!isForeignBackup || restoreMode == RestoreMode.MERGE) {
                            "A backup of ${backupIndex?.appId} can only be merged"
                        }
                        CompositeResult.EMPTY
                    }
                    BackupSection.CATEGORIES -> sectionInput.readJsonArray<CategoryBackup>(serializer()).restoreToDb("CATEGORIES") {
                        if (isForeignBackup) {
                            mergeForeignCategory(it, legacyCategoryIdMapping)
                        } else if (restoreContext.isLegacySemanticSchema && restoreMode == RestoreMode.MERGE) {
                            restoreLegacyCategory(it, legacyCategoryIdMapping)
                        } else {
                            val dao = getFavouriteCategoriesDao()
                            val category = it.toEntity()
                            val local = if (olderBackups != null) {
                                dao.findIncludingDeleted(category.categoryId.toLong())
                            } else {
                                null
                            }
                            // One deleted here comes back, or the favourites in it would be lost.
                            if (local == null || local.deletedAt != 0L) dao.upsert(category)
                        }
                    }

                    BackupSection.CONTENTS -> sectionInput.readJsonArray<ContentBackup>(serializer()).restoreToDb("CONTENTS", olderBackups = olderBackups) {
                        if (isLeftOutOfPure(it)) return@restoreToDb
                        upsertContent(
                            it,
                            restoreContext,
                            protectOwnerIdentity = portableTracking,
                            mergeContentIdMap = if (restoreMode == RestoreMode.MERGE) restoredContentIdMap else null,
                            olderBackups = olderBackups,
                        )
                    }

                    BackupSection.HISTORY -> sectionInput.readJsonArray<HistoryBackup>(serializer()).restoreToDb("HISTORY", olderBackups = olderBackups) {
                        if (isLeftOutOfPure(it.manga)) return@restoreToDb
                        val targetMangaId = upsertContent(
                            it.manga,
                            restoreContext,
                            protectOwnerIdentity = portableTracking,
                            mergeContentIdMap = if (restoreMode == RestoreMode.MERGE) restoredContentIdMap else null,
                            olderBackups = olderBackups,
                        )
                        val raw = it.toEntity().copy(mangaId = targetMangaId)
                        val history = raw.copy(
                            chapterId = remapLegacyExtensionChapterId(targetMangaId, raw.chapterId),
                            parentChapterId = raw.parentChapterId?.let { p ->
                                remapLegacyExtensionChapterId(targetMangaId, p)
                            },
                            furthestChapterId = remapLegacyExtensionChapterId(targetMangaId, raw.furthestChapterId),
                        )
                        restoreHistory(history, restoreMode, olderBackups)
                    }

                    BackupSection.FAVOURITES -> sectionInput.readJsonArray<FavouriteBackup>(serializer()).restoreToDb("FAVOURITES", olderBackups = olderBackups) {
                        if (isLeftOutOfPure(it.manga)) return@restoreToDb
                        val candidate = it.toEntity()
                        val targetCategoryId = legacyCategoryIdMapping[candidate.categoryId] ?: candidate.categoryId
                        if (targetCategoryId == CATEGORY_DELETED_LOCALLY) return@restoreToDb
                        val targetMangaId = upsertContent(
                            it.manga,
                            restoreContext,
                            protectOwnerIdentity = portableTracking,
                            mergeContentIdMap = if (restoreMode == RestoreMode.MERGE) restoredContentIdMap else null,
                            olderBackups = olderBackups,
                        )
                        val mappedCandidate = candidate.copy(mangaId = targetMangaId, categoryId = targetCategoryId)
                        restoreFavourite(mappedCandidate, restoreMode, olderBackups)
                    }

                    BackupSection.SETTINGS -> sectionInput.readMap().let { map ->
                        val isKototoro = backupIndex?.appId == org.skepsun.kototoro.BuildConfig.APPLICATION_ID
                        val filteredMap = if (EditionProfile.isPure) {
                            map.filterKeys { BackupSettingsFilter.isRestorableKey(it, isPure = true) }
                        } else {
                            map
                        }
                        val finalMap = if (isKototoro) {
                            filteredMap
                        } else {
                            filteredMap.toMutableMap().apply {
                                this[AppSettings.KEY_DOWNLOADS_MAX_ACTIVE_SERIES] = AppSettings.DOWNLOADS_MAX_ACTIVE_SERIES_DEFAULT
                            }
                        }
                        settings.upsertAll(
                            if (isFromWebDav) finalMap.withWebDavSettingsOf(settings.getAllValues()) else finalMap,
                        )
                        CompositeResult.success()
                    }

                    BackupSection.SETTINGS_READER_GRID -> if (EditionProfile.isPure) {
                        sectionInput.drain()
                        CompositeResult.EMPTY
                    } else {
                        sectionInput.readMap().let {
                            tapGridSettings.upsertAll(it)
                            CompositeResult.success()
                        }
                    }

                    BackupSection.BOOKMARKS -> sectionInput.readJsonArray<BookmarkBackup>(serializer()).restoreToDb("BOOKMARKS", olderBackups = olderBackups) {
                        if (isLeftOutOfPure(it.manga)) return@restoreToDb
                        val targetMangaId = upsertContent(
                            it.manga,
                            restoreContext,
                            it.tags.ifEmpty { it.manga.tags },
                            protectOwnerIdentity = portableTracking,
                            mergeContentIdMap = if (restoreMode == RestoreMode.MERGE) restoredContentIdMap else null,
                            olderBackups = olderBackups,
                        )
                        val remapped = it.bookmarks.mapNotNull { b ->
                            val entity = b.toEntity().copy(mangaId = targetMangaId)
                            val nextChapterId = remapLegacyExtensionChapterId(targetMangaId, entity.chapterId)
                            val nextPageId = if (entity.pageId == entity.chapterId) nextChapterId else entity.pageId
                            val candidate = entity.copy(pageId = nextPageId, chapterId = nextChapterId)
                            if (restoreMode == RestoreMode.MERGE) {
                                val local = getBookmarksDao().find(targetMangaId, candidate.pageId)
                                if (local != null && olderBackups != null) {
                                    null
                                } else if (
                                    local != null &&
                                    local.page == candidate.page &&
                                    MihonModelRules.isLegacyChapterIdShape(candidate.chapterId) &&
                                    !MihonModelRules.isLegacyChapterIdShape(local.chapterId)
                                ) {
                                    candidate.copy(chapterId = local.chapterId)
                                } else {
                                    candidate
                                }
                            } else {
                                candidate
                            }
                        }
                        getBookmarksDao().upsert(remapped)
                    }

                    BackupSection.SOURCES -> {
                        val restoredLocks = LinkedHashMap<String, Int>()
                        val sourcesResult = sectionInput.readJsonArray<SourceBackup>(serializer()).restoreToDb(
                            "SOURCES",
                            trackSourceChanges = true,
                        ) {
                            if (EditionProfile.isPure && !PureContentPolicy.isSupported(it.source)) {
                                return@restoreToDb
                            }
                            if (it.source.startsWith("JSON_")) {
                                // JSON sources keep their own table; only an existing row gets the backup state,
                                // and a merge leaves the local state alone.
                                if (restoreMode == RestoreMode.SNAPSHOT_REPLACE && getJsonSourceDao().getById(it.source) != null) {
                                    val now = System.currentTimeMillis()
                                    getJsonSourceDao().setEnabled(it.source, it.isEnabled, now)
                                    getJsonSourceDao().setPinned(it.source, it.isPinned, now)
                                }
                            } else when (sourceRowRestoreAction(preserveLocalSources)) {
                                // Automatic restore: never overwrite a local row (enabled, pin, order, Cloudflare state, last use).
                                SourceRowRestoreAction.INSERT_IF_ABSENT -> getSourcesDao().insertIfAbsent(listOf(it.toEntity()))
                                SourceRowRestoreAction.UPSERT -> getSourcesDao().upsert(it.toEntity())
                            }
                            if (it.lock != SourceBackup.LOCK_UNKNOWN) restoredLocks[it.source] = it.lock
                        }
                        restoreSourceLocks(restoredLocks, restoreMode, preserveLocalSources)
                        sourcesResult
                    }

                    BackupSection.SOURCE_ORIGINS -> sectionInput.readJsonArray<SourceOriginBackup>(serializer()).restoreToDb(
                        "SOURCE_ORIGINS",
                    ) {
                        if (isForeignBackup && getSourceOriginsDao().countByKey(it.toEntity().sourceKey) > 0) {
                            return@restoreToDb
                        }
                        getSourceOriginsDao().upsert(it.toEntity())
                    }

                    BackupSection.EXTENSION_REPOS -> sectionInput.readJsonArray<ExtensionRepoBackup>(serializer()).restoreToDb("EXTENSION_REPOS") {
                        val entity = it.toEntity()
                        if (EditionProfile.isPure && entity.type !in PureContentPolicy.EXTENSION_TYPES) {
                            return@restoreToDb
                        }
                        getExternalExtensionRepoDao().upsert(entity)
                    }

                    BackupSection.EXTENSION_GROUPS -> {
                        val replace = restoreMode == RestoreMode.SNAPSHOT_REPLACE
                        val staging = File(appContext.filesDir, "source_groups.restoring")
                        val targetDir = if (replace) staging.also { it.deleteRecursively() } else sourceGroupsDir()
                        val groupsResult = sectionInput.readJsonArray<SourceGroup>(serializer())
                            .restoreWithoutTransaction("EXTENSION_GROUPS") {
                                storeSourceGroup(it, targetDir)
                            }
                        if (replace && groupsResult.isAllSuccess) {
                            groupsResult + runCatching { swapSourceGroupsDir(staging) }
                        } else {
                            if (replace) staging.deleteRecursively()
                            groupsResult
                        }
                    }

                    BackupSection.SCROBBLING -> sectionInput.readJsonArray<ScrobblingBackup>(serializer()).restoreToDb("SCROBBLING") {
                        if (EditionProfile.isPure && !PureContentPolicy.isSupportedScrobbler(it.scrobbler)) {
                            return@restoreToDb
                        }
                        if (it.scrobbler == 11) {
                            require(it.mediaType in setOf("manga", "anime")) { "Invalid ComicK backup media type" }
                            require(org.skepsun.kototoro.tracking.discovery.ComicKTitleId.encode(
                                requireNotNull(it.remoteHid) { "Missing ComicK backup HID" },
                            ) == it.targetId) { "ComicK backup identity mismatch" }
                        }
                        val targetMangaId = mapContentId(it.mangaId)
                        val entity = it.toEntity()
                        val mapped = if (targetMangaId == entity.mangaId) {
                            entity
                        } else {
                            org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity(
                                scrobbler = entity.scrobbler,
                                id = entity.id,
                                mangaId = targetMangaId,
                                targetId = entity.targetId,
                                status = entity.status,
                                chapter = entity.chapter,
                                comment = entity.comment,
                                rating = entity.rating,
                                mediaType = entity.mediaType,
                                remoteTitle = entity.remoteTitle,
                                remoteCoverUrl = entity.remoteCoverUrl,
                                remoteUrl = entity.remoteUrl,
                                remoteHid = entity.remoteHid,
                                rawProgress = entity.rawProgress,
                                rawVolume = entity.rawVolume,
                            )
                        }
                        restoreScrobbling(mapped, restoredLinks)
                    }

                    BackupSection.TRACKS -> sectionInput.readJsonArray<TrackBackup>(serializer()).restoreToDb("TRACKS") {
                        val targetMangaId = mapContentId(it.mangaId)
                        if (isMissingInPure(targetMangaId)) return@restoreToDb
                        val entity = it.toEntity()
                        val remapped = org.skepsun.kototoro.tracker.data.TrackEntity(
                            mangaId = targetMangaId,
                            lastChapterId = remapLegacyExtensionChapterId(targetMangaId, entity.lastChapterId),
                            newChapters = entity.newChapters,
                            lastCheckTime = entity.lastCheckTime,
                            lastChapterDate = entity.lastChapterDate,
                            lastResult = entity.lastResult,
                            lastError = entity.lastError,
                        )
                        mergeRestoredTrack(remapped)
                    }

                    // Always merge explicit links and unlinks, including in snapshot-replace mode.
                    // An absent section in a legacy ZIP never clears local tracking state.
                    BackupSection.TRACKING_BINDINGS -> sectionInput
                        .readJsonArray(SyncTrackingBinding.serializer())
                        .filter {
                            !EditionProfile.isPure || PureContentPolicy.isSupported(it.owner.source, it.owner.contentType)
                        }
                        .chunked(RESTORE_TRANSACTION_BATCH_SIZE)
                        .restoreToDb("TRACKING_BINDINGS", batchSize = 1, olderBackups = olderBackups) { rows ->
                            applyBackupTrackingBindings(rows) { createdId ->
                                // The work's own section comes later and brings its tags.
                                olderBackups?.works?.plusAssign(createdId)
                            }
                        }

                    BackupSection.GLOSSARIES -> sectionInput.readJsonArray<GlossaryBackup>(serializer()).restoreToDb("GLOSSARIES") {
                        restoreGlossary(it)
                    }

                    BackupSection.TRACK_LOGS -> sectionInput.readJsonArray<TrackLogBackup>(serializer()).restoreToDb("TRACK_LOGS") {
                        val targetMangaId = mapContentId(it.mangaId)
                        if (isMissingInPure(targetMangaId)) return@restoreToDb
                        val entity = it.toEntity()
                        val remapped = org.skepsun.kototoro.tracker.data.TrackLogEntity(
                            id = entity.id,
                            mangaId = targetMangaId,
                            chapters = entity.chapters,
                            createdAt = entity.createdAt,
                            isUnread = entity.isUnread,
                            chapterMetadata = entity.chapterMetadata,
                        )
                        mergeRestoredTrackLog(remapped)
                    }

                    BackupSection.STATS -> sectionInput.readJsonArray<StatisticBackup>(serializer()).restoreToDb("STATS") {
                        val targetMangaId = mapContentId(it.mangaId)
                        // Left behind by a work that is gone, so it is not in the backup either. A work that is but
                        // could not be stored has been reported by its own section.
                        if (targetMangaId !in getMangaDao()) return@restoreToDb
                        val mappedStat = if (targetMangaId == it.mangaId) {
                            it
                        } else {
                            StatisticBackup(targetMangaId, it.startedAt, it.duration, it.pages, it.session)
                        }
                        restoreReadingStatistic(mappedStat)
                    }

                    // Legacy WORK_* rows land on their anchor manga. CONTENTS is restored first,
                    // so a missing anchor means the row has nothing to attach to: skip it rather than
                    // leave a dangling foreign key. (0 and negative ids are valid manga ids.)
                    BackupSection.WORK_HISTORY -> sectionInput.readJsonArray<WorkHistoryBackup>(serializer()).restoreToDb("WORK_HISTORY", olderBackups = olderBackups) {
                        val targetMangaId = mapContentId(it.anchorMangaId)
                        if (targetMangaId in getMangaDao()) {
                            // upsertSync keeps the row's deleted_at: legacy snapshots carry
                            // tombstones, which a plain upsert would resurrect as active history.
                            val raw = it.toHistoryEntity().copy(mangaId = targetMangaId)
                            val history = raw.copy(
                                chapterId = remapLegacyExtensionChapterId(targetMangaId, raw.chapterId),
                                parentChapterId = raw.parentChapterId?.let { p ->
                                    remapLegacyExtensionChapterId(targetMangaId, p)
                                },
                                furthestChapterId = remapLegacyExtensionChapterId(targetMangaId, raw.furthestChapterId),
                            )
                            restoreHistory(history, restoreMode, olderBackups)
                        }
                    }

                    BackupSection.WORK_FAVOURITES -> sectionInput.readJsonArray<WorkFavouriteBackup>(serializer()).restoreToDb("WORK_FAVOURITES", olderBackups = olderBackups) {
                        val anchorMangaId = it.anchorMangaId?.let(::mapContentId)
                        if (anchorMangaId != null && anchorMangaId in getMangaDao()) {
                            val targetCategoryId = legacyCategoryIdMapping[it.categoryId] ?: it.categoryId
                            if (targetCategoryId == CATEGORY_DELETED_LOCALLY) return@restoreToDb
                            val fav = it.toFavouriteEntity(targetMangaId = anchorMangaId, targetCategoryId = targetCategoryId)
                            restoreFavourite(fav, restoreMode, olderBackups)
                        }
                    }

                    BackupSection.WORK_STATS -> sectionInput.readJsonArray<WorkStatisticBackup>(serializer()).restoreToDb("WORK_STATS") {
                        val anchorMangaId = mapContentId(it.anchorMangaId)
                        if (anchorMangaId in getMangaDao()) {
                            getStatsDao().upsert(it.toStatsEntity().copy(mangaId = anchorMangaId))
                        }
                    }

                    BackupSection.SAVED_FILTERS -> sectionInput.readJsonArray<PersistableFilter>(serializer())
                        .restoreWithoutTransaction("SAVED_FILTERS") {
                            if (EditionProfile.isPure && !PureContentPolicy.isSupported(it.source.name)) {
                                return@restoreWithoutTransaction
                            }
                            savedFiltersRepository.save(it)
                        }

                    BackupSection.AUTH -> sectionInput.readMap().let {
                        restoreAuth(it)
                        CompositeResult.success()
                    }

                    BackupSection.ENTITY_GRAPH_ENTITIES,
                    BackupSection.ENTITY_GRAPH_BINDINGS,
                    BackupSection.ENTITY_GRAPH_RELATIONS,
                    BackupSection.ENTITY_GRAPH_PREFS -> {
                        sectionInput.drain()
                        CompositeResult.EMPTY
                    }

                    null -> CompositeResult.EMPTY
                }
                if (section != null) {
                    restoredSections.add(section)
                    Log.d(
                        TAG,
                        "restoreSection: section=" + section +
                            " failures=" + sectionResult.failures.size +
                            " elapsedMs=" + (SystemClock.elapsedRealtime() - sectionStartedAt),
                    )
                }
                return sectionResult
            }

            val initiallyDone = checkpoint?.done?.toSet().orEmpty()
            // Legacy and current sections share tables (HISTORY + WORK_HISTORY -> history, ...).
            // Each table is cleared once, before the first section writing it; tables of sections
            // already completed by a resumed checkpoint hold restored data and must not be cleared.
            val clearedTargets = initiallyDone.mapTo(HashSet()) { it.restoreTarget }
            while (entry != null) {
                val section = BackupSection.of(entry)
                if (section != null) {
                    archiveSections.add(section)
                }
                if (section != null && (section !in effectiveSections ||
                        isForeignBackup && section !in CrossEditionRestore.LIBRARY_SECTIONS)
                ) {
                    input.closeEntry()
                    entry = input.nextEntry
                    continue
                }
                if (section != null && section in initiallyDone) {
                    // A resumed restore still has to know what it is reading.
                    if (section == BackupSection.INDEX) restoreSection(section, input)
                    restoredSections.add(section)
                    Log.d(TAG, "restoreBackup: skip done section=" + section)
                    input.closeEntry()
                    entry = input.nextEntry
                    continue
                }
                if (section?.requiresDeferredRestore == true) {
                    deferredEntries[section] = input.readBytes()
                } else {
                    if (section != null && restoreMode == RestoreMode.SNAPSHOT_REPLACE &&
                        clearedTargets.add(section.restoreTarget)
                    ) {
                        clearRestoreTargets(effectiveSections, actOn = setOf(section))
                    }
                    result += restoreSection(section, input)
                    section?.let { checkpoint?.advance(it) }
                    progress?.emit(commonProgress)
                    commonProgress++
                }
                input.closeEntry()
                entry = input.nextEntry
            }
            for (section in DEFERRED_RESTORE_ORDER) {
                val bytes = deferredEntries[section] ?: continue
                if (section in initiallyDone) {
                    restoredSections.add(section)
                    Log.d(TAG, "restoreBackup: skip done deferred section=" + section)
                    continue
                }
                if (restoreMode == RestoreMode.SNAPSHOT_REPLACE && clearedTargets.add(section.restoreTarget)) {
                    clearRestoreTargets(effectiveSections, actOn = setOf(section))
                }
                result += restoreSection(section, ByteArrayInputStream(bytes))
                checkpoint?.advance(section)
                progress?.emit(commonProgress)
                commonProgress++
            }
            checkpoint?.complete()
            if (BackupSection.SOURCE_ORIGINS !in archiveSections && BackupSection.SOURCES in restoredSections) {
                materializeSourceOriginsIntoDb()
            }
            val legacyJarReposImported = restoreLegacyJarRepositoriesIfNeeded(effectiveSections, archiveSections, restoredSections)
            trimRestoredTrackLogs(restoredSections)
            if (pureLibrary != null) {
                // SCROBBLING may precede the works in the archive, and works restored before this filter existed
                // are still in the database. The purge relies on cascading deletes.
                worksLeftOut.chunked(RESTORE_TRANSACTION_BATCH_SIZE).forEach { ids ->
                    database.getMangaDao().deleteScrobblingsOf(ids)
                }
                database.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys = ON")
                pureLibrary.purgeUnsupportedWorks()
            }
            Log.i(
                TAG,
                "restoreBackup: SUCCESS elapsedMs=" + (SystemClock.elapsedRealtime() - restoreStartedAt) +
                    " failures=" + result.failures.size,
            )
            return RestoreBackupResult(
                result = result,
                legacyJarReposImported = legacyJarReposImported,
                backupIndex = backupIndex,
                resumedSections = checkpoint?.startedDoneCount ?: 0,
            )
        } finally {
            database.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys = ON")
        }
    }

    fun resolveRestoreSemanticContext(backupIndex: BackupIndex?): RestoreSemanticContext {
        return RestoreSemanticContext(
            transportGeneration = backupIndex?.transportGeneration ?: BackupIndex.WRITER_GENERATION_V1,
            semanticSchemaVersion = backupIndex?.semanticSchemaVersion ?: 1,
        )
    }

    private fun OutputStream.write(str: String) = write(str.toByteArray())

    private fun InputStream.readString(): String = readBytes().decodeToString()

    private fun InputStream.drain() {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (read(buffer) >= 0) {
            // Discard remaining bytes in the current backup entry.
        }
    }

    private fun dumpSettings(): String {
        val map = settings.getAllValues().filterKeys { BackupSettingsFilter.isBackupableKey(it) }
        return JSONObject(map).toString()
    }

    private fun dumpReaderGridSettings(): String {
        return JSONObject(tapGridSettings.getAllValues()).toString()
    }

    private fun dumpAuth(): String {
        val root = JSONObject()
        val prefs = appContext.getSharedPreferences("cookies", Context.MODE_PRIVATE)
        val prefsObj = JSONObject(prefs.all as Map<*, *>)
        root.put("cookies_prefs", prefsObj)

        runCatching { CookieManager.getInstance().flush() }
        val webviewDir = File(appContext.dataDir, "app_webview")
        val webviewMap = JSONObject()
        val keepPrefixes = arrayOf("Cookies", "Cookies-", "Cookies.", "Web Data", "Local Storage")
        webviewDir
            .takeIf { it.exists() }
            ?.walkTopDown()
            ?.filter { file ->
                file.isFile && keepPrefixes.any { prefix -> file.name.startsWith(prefix) }
            }
            ?.forEach { f ->
                val rel = f.relativeTo(webviewDir).path
                runCatching {
                    val b64 = Base64.getEncoder().encodeToString(f.readBytes())
                    webviewMap.put(rel, b64)
                }
            }
        root.put("webview_cookies", webviewMap)
        logAuth(
            "dump prefs=${prefsObj.length()} entries, webview_files=${webviewMap.length()}," +
                " webview_names=${webviewMap.keys().asSequence().joinToString()}",
        )
        return root.toString()
    }

    private fun restoreAuth(map: Map<String, Any?>) {
        (map["cookies_prefs"] as? JSONObject)?.let { jo ->
            val prefs = appContext.getSharedPreferences("cookies", Context.MODE_PRIVATE)
            val editor = prefs.edit()
            editor.clear()
            val keys = jo.keys()
            var count = 0
            while (keys.hasNext()) {
                val k = keys.next()
                when (val v = jo.get(k)) {
                    is String -> editor.putString(k, v)
                    is Boolean -> editor.putBoolean(k, v)
                    is Int -> editor.putInt(k, v)
                    is Long -> editor.putLong(k, v)
                    is Double -> editor.putFloat(k, v.toFloat())
                }
                count++
            }
            editor.apply()
            logAuth("restore prefs cookies count=$count")
        }

        (map["webview_cookies"] as? JSONObject)?.let { jo ->
            val webviewDir = File(appContext.dataDir, "app_webview")
            webviewDir.mkdirs()
            val keys = jo.keys()
            var restored = 0
            while (keys.hasNext()) {
                val relPath = keys.next()
                val b64 = jo.optString(relPath).takeIf { it.isNotEmpty() } ?: continue
                runCatching {
                    val data = Base64.getDecoder().decode(b64)
                    val outFile = File(webviewDir, relPath)
                    outFile.parentFile?.mkdirs()
                    outFile.writeBytes(data)
                    restored++
                }
            }
            logAuth("restore webview cookie files count=$restored")
            runCatching { CookieManager.getInstance().flush() }
        }
    }

    private suspend fun MangaDatabase.upsertContent(
        manga: ContentBackup,
        restoreContext: RestoreSemanticContext,
        tags: Set<TagBackup> = manga.tags,
        protectOwnerIdentity: Boolean = false,
        mergeContentIdMap: MutableMap<Long, Long>? = null,
        olderBackups: OlderBackupsMerge? = null,
    ): Long {
        val raw = manga.toEntity()
        val mappedId = mergeContentIdMap?.get(raw.id)
        val existingAtId = getMangaDao().find(mappedId ?: raw.id)?.manga
        val matchedByUrl = if (
            mergeContentIdMap != null &&
            existingAtId == null &&
            MihonModelRules.isExtensionSourceName(raw.source)
        ) {
            raw.url.takeIf(String::isNotBlank)?.let {
                getMangaDao().findBySourceAndUrl(raw.source, it)?.manga
            } ?: raw.publicUrl.takeIf(String::isNotBlank)?.let {
                getMangaDao().findBySourceAndPublicUrl(raw.source, it)?.manga
            }
        } else {
            null
        }
        val local = existingAtId ?: matchedByUrl
        val targetId = local?.id ?: raw.id
        if (mergeContentIdMap != null && targetId != raw.id) {
            mergeContentIdMap[raw.id] = targetId
        }
        val entity = if (targetId == raw.id) raw else raw.copy(id = targetId)
        if (protectOwnerIdentity || getTrackingSiteDao().hasManualTrackingLink(entity.id)) {
            require(local == null || ContentIdentityKeys.hasSameIdentity(
                source = local.source, url = local.url, publicUrl = local.publicUrl,
                otherSource = entity.source, otherUrl = entity.url, otherPublicUrl = entity.publicUrl,
            )) {
                "Backup content ID ${entity.id} conflicts with local tracking state"
            }
        }
        if (olderBackups != null && local != null && targetId !in olderBackups.works) return targetId
        val tagEntities = tags.map { it.toEntity() }
        if (olderBackups == null) {
            getTagsDao().upsert(tagEntities)
        } else {
            val localTags = getTagsDao().findByIds(tagEntities.map { it.id }).mapTo(HashSet()) { it.id }
            val addedTags = tagEntities.filter { it.id !in localTags || it.id in olderBackups.tags }
            getTagsDao().upsert(addedTags)
            addedTags.forEach { olderBackups.tags += it.id }
            olderBackups.works += targetId
        }
        // Backups do not have these two, so a merge must not take them away.
        val merged = if (mergeContentIdMap != null) {
            entity.copy(description = local?.description, sourceData = local?.sourceData)
        } else {
            entity
        }
        getMangaDao().upsert(merged, tagEntities)
        return targetId
    }

    private suspend fun MangaDatabase.restoreHistory(
        history: HistoryEntity,
        mode: RestoreMode,
        olderBackups: OlderBackupsMerge?,
    ) {
        val local = if (mode == RestoreMode.MERGE) getHistoryDao().findIncludingDeleted(history.mangaId) else null
        if (local != null && local.deletedAt != 0L) {
            // Only a later reading undoes a deletion. Old app versions did not give the deleted row a new updatedAt.
            if (history.updatedAt <= maxOf(local.updatedAt, local.deletedAt)) return
        } else if (local != null) {
            val winsTie = (olderBackups == null || history.mangaId in olderBackups.history) &&
                !(
                    MihonModelRules.isLegacyChapterIdShape(history.chapterId) &&
                        !MihonModelRules.isLegacyChapterIdShape(local.chapterId)
                    )
            if (history.updatedAt < local.updatedAt || history.updatedAt == local.updatedAt && !winsTie) return
        }
        getHistoryDao().upsertSync(history)
        olderBackups?.history?.plusAssign(history.mangaId)
    }

    private suspend fun MangaDatabase.restoreFavourite(
        favourite: FavouriteEntity,
        mode: RestoreMode,
        olderBackups: OlderBackupsMerge?,
    ) {
        val key = favourite.mangaId to favourite.categoryId
        val local = if (mode == RestoreMode.MERGE) getFavouritesDao().find(key.first, key.second) else null
        if (local != null) {
            // Not every app version and platform gives a pin a new time, so rows of the same time can differ.
            val winsTie = olderBackups == null || key in olderBackups.favourites
            if (favourite.updatedAt < local.updatedAt || favourite.updatedAt == local.updatedAt && !winsTie) return
        }
        getFavouritesDao().upsert(favourite)
        olderBackups?.favourites?.plusAssign(key)
    }

    private suspend fun MangaDatabase.restoreLegacyCategory(
        backup: CategoryBackup,
        categoryIdMapping: MutableMap<Long, Long>,
    ) {
        val dao = getFavouriteCategoriesDao()
        val candidate = backup.toEntity()
        val sameTitle = dao.findAll().firstOrNull { it.title == candidate.title }
        val localCategoryId = when {
            sameTitle != null -> sameTitle.categoryId.toLong()
            candidate.categoryId > 0 && dao.findIncludingDeleted(candidate.categoryId.toLong()) == null -> {
                dao.upsert(candidate)
                candidate.categoryId.toLong()
            }
            else -> dao.insert(
                candidate.copy(
                    categoryId = dao.newCategoryId(candidate.createdAt),
                    sortKey = dao.getNextSortKey(),
                ),
            )
        }
        categoryIdMapping[candidate.categoryId.toLong()] = localCategoryId
    }

    private suspend fun MangaDatabase.mergeForeignCategory(
        backup: CategoryBackup,
        categoryIdMapping: MutableMap<Long, Long>,
    ) {
        val dao = getFavouriteCategoriesDao()
        val candidate = backup.toEntity()
        categoryIdMapping[candidate.categoryId.toLong()] =
            when (val match = CrossEditionRestore.matchCategory(candidate, dao.dump())) {
                is ForeignCategory.Existing -> match.localId
                ForeignCategory.DeletedLocally -> CATEGORY_DELETED_LOCALLY
                is ForeignCategory.Missing -> dao.insert(
                    candidate.copy(
                        categoryId = if (match.isIdFree) candidate.categoryId else dao.newCategoryId(candidate.createdAt),
                        sortKey = dao.getNextSortKey(),
                    ),
                )
            }
    }

    /**
     * Applies the lock codes of a restored SOURCES section in one batch. A merge keeps locks that already exist
     * locally; "unlocked" never writes a marker (the key is removed instead).
     */
    private fun restoreSourceLocks(codes: Map<String, Int>, mode: RestoreMode, preserveLocalSources: Boolean) {
        // Only state the restore really replaced counts as the user's own; a merge keeps local locks and their marks.
        if (mode == RestoreMode.SNAPSHOT_REPLACE) sourceLocks.setGroupApplied(emptySet())
        if (!preserveLocalSources) {
            appContext.getSharedPreferences("group_applied_pins", Context.MODE_PRIVATE).edit().clear().commit()
        }
        if (codes.isEmpty()) return
        val merge = mode == RestoreMode.MERGE
        val set = LinkedHashMap<String, Boolean?>()
        val unlock = ArrayList<String>()
        for ((name, code) in codes) {
            if (merge && sourceLocks.get(name) != null) continue
            when (code) {
                SourceBackup.LOCK_ON -> set[name] = true
                SourceBackup.LOCK_OFF -> set[name] = false
                SourceBackup.LOCK_NONE -> if (!merge) unlock += name
            }
        }
        if (set.isNotEmpty()) {
            sourceLocks.setAll(set)
        }
        if (unlock.isNotEmpty()) sourceLocks.remove(unlock)
    }

    /** Unlocked sources are exported without a lock code (older readers and merges then keep their local lock). */
    private fun exportLockCode(locked: Boolean?): Int =
        if (locked == null) SourceBackup.LOCK_UNKNOWN else SourceBackup.lockCode(locked)

    private suspend fun clearRestoreTargets(
        sections: Set<BackupSection>,
        actOn: Set<BackupSection> = sections,
    ) {
        if (actOn.isEmpty()) {
            return
        }
        database.withTransaction {
            if (BackupSection.HISTORY in actOn || BackupSection.WORK_HISTORY in actOn) {
                database.getHistoryDao().clear()
            }
            if (BackupSection.CATEGORIES in actOn) {
                database.getFavouriteCategoriesDao().deleteAll()
            }
            if (BackupSection.FAVOURITES in actOn || BackupSection.WORK_FAVOURITES in actOn) {
                database.getFavouritesDao().clear()
            }
            if (BackupSection.BOOKMARKS in actOn) {
                database.getBookmarksDao().deleteAll()
            }
            if (BackupSection.SCROBBLING in actOn) {
                database.getScrobblingDao().deleteAll()
            }
            if (BackupSection.TRACKS in actOn) {
                database.getTracksDao().clear()
            }
            if (BackupSection.TRACK_LOGS in actOn) {
                database.getTrackLogsDao().clear()
            }
            if (BackupSection.STATS in actOn || BackupSection.WORK_STATS in actOn) {
                database.getStatsDao().clear()
                database.getReadingRecordDao().clearAllSessions()
            }
            if (BackupSection.EXTENSION_REPOS in actOn) {
                database.getExternalExtensionRepoDao().deleteAll()
            }
            if (BackupSection.SOURCE_ORIGINS in actOn) {
                database.getSourceOriginsDao().deleteAll()
            }
            if (BackupSection.SOURCES in actOn) {
                // The section replaces the sources table and the source locks; JSON source rows are kept.
                database.getSourcesDao().deleteAll()
                sourceLocks.remove(sourceLocks.locks.value.keys.toList())
            }
        }
    }

    private suspend fun trimRestoredTrackLogs(sections: Set<BackupSection>) {
        if (BackupSection.TRACKS !in sections && BackupSection.TRACK_LOGS !in sections) {
            return
        }
        database.normalizeTrackFeedState()
    }

    private fun Set<BackupSection>.withImplicitRestoreSections(): Set<BackupSection> {
        val expanded = LinkedHashSet(this)
        expanded += BackupSection.INDEX
        if (BackupSection.HISTORY in this) {
            expanded += BackupSection.WORK_HISTORY
        }
        if (BackupSection.FAVOURITES in this) {
            expanded += BackupSection.WORK_FAVOURITES
        }
        if (BackupSection.STATS in this) {
            expanded += BackupSection.WORK_STATS
        }
        if (
            BackupSection.HISTORY in expanded ||
            BackupSection.FAVOURITES in expanded ||
            BackupSection.BOOKMARKS in expanded ||
            BackupSection.TRACKS in expanded ||
            BackupSection.TRACK_LOGS in expanded ||
            BackupSection.WORK_HISTORY in expanded ||
            BackupSection.WORK_FAVOURITES in expanded ||
            BackupSection.WORK_STATS in expanded
        ) {
            expanded += BackupSection.CONTENTS
        }
        return expanded
    }

    private suspend fun restoreLegacyJarRepositoriesIfNeeded(
        requestedSections: Set<BackupSection>,
        archiveSections: Set<BackupSection>,
        restoredSections: Set<BackupSection>,
    ): Boolean {
        val repoDao = database.getExternalExtensionRepoDao()
        if (!LegacyJarRepoCompat.shouldImport(
                requestedSections = requestedSections,
                archiveSections = archiveSections,
                restoredSections = restoredSections,
                hasExistingJarRepos = repoDao.getByType(ExternalExtensionType.JAR).isNotEmpty(),
            )
        ) {
            return false
        }

        val legacyJarRepos = LegacyJarRepoCompat.buildEntities(now = System.currentTimeMillis())

        legacyJarRepos.forEach { repoDao.upsert(it) }
        return legacyJarRepos.isNotEmpty()
    }

    private suspend fun <T> ZipOutputStream.writeJsonArray(
        section: BackupSection,
        data: Flow<T>,
        serializer: SerializationStrategy<T>,
    ) {
        data.onStart {
            putNextEntry(ZipEntry(section.entryName))
            write("[")
        }.onCompletion { error ->
            if (error == null) {
                write("]")
            }
            closeEntry()
            flush()
        }.collectIndexed { index, value ->
            if (index > 0) {
                write(",")
            }
            json.encodeToStream(serializer, value, this)
        }
    }

    private fun <T> InputStream.readJsonArray(
        serializer: DeserializationStrategy<T>,
    ): Sequence<T> = json.decodeToSequence(this, serializer, DecodeSequenceMode.ARRAY_WRAPPED)

    private fun InputStream.readMap(): Map<String, Any?> {
        val jo = JSONArray(readString()).getJSONObject(0)
        val map = ArrayMap<String, Any?>(jo.length())
        val keys = jo.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = jo.get(key)
        }
        return map
    }

    private fun InputStream.readBackupIndex(): BackupIndex? {
        return readJsonArray(BackupIndex.serializer()).firstOrNull()
    }

    private fun ZipOutputStream.writeString(
        section: BackupSection,
        data: String,
    ) {
        putNextEntry(ZipEntry(section.entryName))
        try {
            write("[")
            write(data)
            write("]")
        } finally {
            closeEntry()
            flush()
        }
    }

    private suspend fun <T> Sequence<T>.restoreToDb(
        label: String,
        batchSize: Int = RESTORE_TRANSACTION_BATCH_SIZE,
        failFast: Boolean = false,
        trackSourceChanges: Boolean = false,
        olderBackups: OlderBackupsMerge? = null,
        block: suspend MangaDatabase.(T) -> Unit,
    ): CompositeResult {
        val startedAt = SystemClock.elapsedRealtime()
        var processed = 0
        var result = CompositeResult.EMPTY
        val batch = ArrayList<T>(batchSize)

        suspend fun flushBatch() {
            if (batch.isEmpty()) return
            val batchStartedAt = SystemClock.elapsedRealtime()
            var batchResult = CompositeResult.EMPTY
            val restoreBatch: suspend () -> Unit = {
                batch.forEach { item ->
                    if (failFast) {
                        database.block(item)
                        batchResult += CompositeResult.success()
                    } else {
                        batchResult += runCatchingCancellable {
                            database.block(item)
                        }
                    }
                }
            }
            var isStored = false
            try {
                if (trackSourceChanges) {
                    sourceStateModifiedStore.withLocalChanges(database, block = restoreBatch)
                } else {
                    database.withTransaction { restoreBatch() }
                }
                // A failed record can undo the whole batch: a nested transaction that fails takes the outer one along.
                isStored = batchResult.failures.isEmpty()
            } finally {
                olderBackups?.endTransaction(isStored)
            }
            processed += batch.size
            result += batchResult
            batch.clear()
        }

        for (item in this) {
            batch += item
            if (batch.size >= batchSize) {
                flushBatch()
            }
        }
        flushBatch()
        Log.d(TAG, "restoreToDb: label=$label complete count=$processed totalMs=${SystemClock.elapsedRealtime() - startedAt}")
        return result
    }

    private fun sourceGroupsDir() = SourceGroupsDirectory.resolve(appContext.filesDir)

    private fun swapSourceGroupsDir(staging: File) = synchronized(SourceGroupsDirectory.lock) {
        // Resolving first puts back the only copy an interrupted earlier swap left aside.
        val dir = sourceGroupsDir()
        staging.mkdirs()
        val previous = SourceGroupsDirectory.previous(appContext.filesDir)
        previous.deleteRecursively()
        val hadPrevious = dir.exists()
        if (hadPrevious) check(dir.renameTo(previous)) { "Cannot move aside source groups" }
        try {
            try {
                java.nio.file.Files.move(
                    staging.toPath(),
                    dir.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    staging.toPath(),
                    dir.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (e: Throwable) {
            dir.deleteRecursively()
            if (hadPrevious) previous.renameTo(dir)
            throw e
        }
        previous.deleteRecursively()
        Unit
    }

    private fun readStoredSourceGroups(): List<SourceGroup> = sourceGroupsDir()
        .listFiles { f -> f.isFile && f.extension == "json" }.orEmpty()
        .filter { it.length() in 1..SOURCE_GROUP_MAX_BYTES }
        .mapNotNull { file ->
            runCatching { SourceGroupJson.decode(file.readText()) }.getOrNull()
                ?.takeIf { it.isValid() && file.nameWithoutExtension == it.id }
        }

    /** Restores a group file; an existing group with the same id is kept (merge, never overwrite). */
    private fun storeSourceGroup(group: SourceGroup, dir: File) {
        check(group.isValid()) { "Invalid source group ${group.id}" }
        dir.mkdirs()
        val target = java.io.File(dir, "${group.id}.json")
        if (target.exists()) return
        val temp = java.io.File(dir, "${group.id}.json.tmp")
        temp.writeText(SourceGroupJson.encode(group))
        check(temp.renameTo(target)) { "Cannot store source group ${group.id}" }
    }

    private suspend fun <T> Sequence<T>.restoreWithoutTransaction(
        label: String,
        block: suspend (T) -> Unit,
    ): CompositeResult {
        val startedAt = SystemClock.elapsedRealtime()
        var processed = 0
        val result = fold(CompositeResult.EMPTY) { res, item ->
            processed++
            res + runCatchingCancellable {
                block(item)
            }
        }
        Log.d(TAG, "restoreWithoutTransaction: label=$label complete count=$processed totalMs=${SystemClock.elapsedRealtime() - startedAt}")
        return result
    }
}

internal object LegacyJarRepoCompat {

    fun shouldImport(
        requestedSections: Set<BackupSection>,
        archiveSections: Set<BackupSection>,
        restoredSections: Set<BackupSection>,
        hasExistingJarRepos: Boolean,
    ): Boolean {
        if (BackupSection.SOURCES !in requestedSections) return false
        if (BackupSection.SOURCES !in restoredSections) return false
        if (BackupSection.EXTENSION_REPOS in archiveSections) return false
        if (hasExistingJarRepos) return false
        return true
    }

    fun buildEntities(
        now: Long,
        recommendedRepos: List<UnifiedRecommendedRepository> = UnifiedRecommendedRepositories.byKind(UnifiedSourceKind.JAR),
    ): List<ExternalExtensionRepoEntity> {
        return recommendedRepos.mapNotNull { repo ->
            val normalizedIndexUrl = normalizeIndexUrl(repo.url) ?: return@mapNotNull null
            val baseUrl = normalizedIndexUrl.removeSuffix("/index.min.json")
            ExternalExtensionRepoEntity(
                type = ExternalExtensionType.JAR,
                baseUrl = baseUrl,
                name = "Kototoro: ${repo.name}",
                shortName = repo.name,
                website = baseUrl,
                signingKeyFingerprint = baseUrl.hashCode().toString(16),
                createdAt = now,
                updatedAt = now,
                lastSuccessAt = 0L,
                lastError = null,
                version = null,
            )
        }
    }

    private fun normalizeIndexUrl(input: String): String? {
        val trimmed = input.trim()
        return when {
            trimmed.isEmpty() -> null
            trimmed.endsWith("/index.min.json") -> trimmed
            else -> "$trimmed/index.min.json"
        }
    }
}

internal enum class SourceRowRestoreAction { INSERT_IF_ABSENT, UPSERT }

internal fun sourceRowRestoreAction(preserveLocalSources: Boolean): SourceRowRestoreAction =
    if (preserveLocalSources) SourceRowRestoreAction.INSERT_IF_ABSENT else SourceRowRestoreAction.UPSERT
