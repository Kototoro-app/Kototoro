package org.skepsun.kototoro.sync.google.domain

import android.accounts.Account
import android.content.Context
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import androidx.room.withTransaction
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import org.skepsun.kototoro.mihon.MihonExtensionManager
import org.skepsun.kototoro.aniyomi.AniyomiExtensionManager
import org.skepsun.kototoro.ireader.IReaderExtensionManager
import org.skepsun.kototoro.tsundoku.TsundokuExtensionManager
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamRuntimeManager
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.library.GoogleDriveSyncCoordinator
import org.skepsun.kototoro.core.library.applyDriveTrackingBindings
import org.skepsun.kototoro.core.library.applySyncedHistory
import org.skepsun.kototoro.core.library.dumpDriveTrackingBindings
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ExternalExtensionRepoEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaSourceEntity
import org.skepsun.kototoro.core.extensions.GlobalExtensionManager
import org.skepsun.kototoro.core.extensions.jarPackageKey
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.extensions.repo.RepositoryRemovalLog
import org.skepsun.kototoro.extensions.runtime.ExternalExtensionLoaderSupport
import org.skepsun.kototoro.extensions.runtime.LocalApkExtensionSupport
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import org.skepsun.kototoro.sync.google.data.GoogleDriveSyncApi
import org.skepsun.kototoro.sync.google.data.GoogleDriveSyncAuth
import org.skepsun.kototoro.sync.google.data.GoogleDriveSyncSettings
import org.skepsun.kototoro.sync.google.data.applySyncStats
import org.skepsun.kototoro.sync.google.data.dumpSyncStats
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.MAX_SYNC_PACKAGE_SIZE_BYTES
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.sync.google.data.model.SyncFavouriteCategory
import org.skepsun.kototoro.sync.google.data.model.SyncFeedState
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.google.data.model.SyncJsonSource
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
import org.skepsun.kototoro.sync.google.data.model.SyncTrack
import org.skepsun.kototoro.sync.google.data.model.SyncTrackLog
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.edition.PureLibraryGuard
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.stats.data.StatsEntity
import org.skepsun.kototoro.tracker.data.TrackEntity
import org.skepsun.kototoro.tracker.data.mergeRestoredTrack
import org.skepsun.kototoro.tracker.data.mergeRestoredTrackLog
import org.skepsun.kototoro.tracker.data.TrackLogEntity
import org.skepsun.kototoro.tracker.data.normalizeTrackFeedState
import org.skepsun.kototoro.tracker.domain.TrackingRepository
import java.io.File
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

sealed interface GoogleDriveSyncResult {
    data object Success : GoogleDriveSyncResult
    data class AuthorizationRequired(val error: GoogleDriveSyncAuthorizationException) : GoogleDriveSyncResult
    data class Error(val message: String?, val retryable: Boolean = true) : GoogleDriveSyncResult
    data object Disabled : GoogleDriveSyncResult
}

@Singleton
class GoogleDriveSyncRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: GoogleDriveSyncSettings,
    private val appSettings: AppSettings,
    private val auth: GoogleDriveSyncAuth,
    private val api: GoogleDriveSyncApi,
    private val database: MangaDatabase,
    private val favouritesRepository: FavouritesRepository,
    private val historyRepository: HistoryRepository,
    private val trackingRepository: TrackingRepository,
    private val mihonExtensionManager: Lazy<MihonExtensionManager>,
    private val aniyomiExtensionManager: Lazy<AniyomiExtensionManager>,
    private val ireaderExtensionManager: Lazy<IReaderExtensionManager>,
    private val tsundokuExtensionManager: Lazy<TsundokuExtensionManager>,
    private val cloudstreamRuntimeManager: Lazy<CloudstreamRuntimeManager>,
    private val settingsStore: SettingsSyncStore,
    private val sourceStateModifiedStore: SourceStateModifiedStore,
    private val pureCategoryReconciler: Lazy<PureCategoryReconciler>,
) {

    val isSyncing = MutableStateFlow(false)
    val syncStage = MutableStateFlow<String?>(null)
    private val syncMutex = Mutex()
    private var unrestoredDuringSync: List<String> = emptyList()
    private val coordinator = GoogleDriveSyncCoordinator({ remote, _, _ ->
        mergeIntoLibrary(remote)
    })
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
        coerceInputValues = true
    }

    fun onSignedIn(email: String?, displayName: String?, account: Account?) {
        settings.accountEmail = email?.ifBlank { null } ?: "Google Drive"
        settings.accountName = displayName
        settings.googleAccountName = account?.name
    }

    fun shouldSyncOnStart(now: Long = System.currentTimeMillis()): Boolean {
        return settings.isSyncEnabled &&
            settings.isSignedIn &&
            settings.isSyncOnStart &&
            now - settings.lastSyncAttemptTimestamp >= GoogleDriveSyncSettings.START_SYNC_COOLDOWN_MS
    }

    suspend fun sync(): GoogleDriveSyncResult {
        if (!settings.isSyncEnabled) {
            return GoogleDriveSyncResult.Disabled
        }
        if (!settings.isSignedIn) {
            return GoogleDriveSyncResult.AuthorizationRequired(GoogleDriveSyncAuthorizationException())
        }
        if (!syncMutex.tryLock()) {
            Log.d(TAG, "sync skipped: another sync is already running")
            return GoogleDriveSyncResult.Success
        }
        isSyncing.value = true
        settings.lastSyncAttemptTimestamp = System.currentTimeMillis()
        return try {
            val token = auth.requireAccessToken()
            finishSync(performSync(token))
        } catch (e: GoogleDriveSyncAuthorizationException) {
            settings.lastSyncError = e.message
            GoogleDriveSyncResult.AuthorizationRequired(e)
        } catch (e: DriveSyncProtocolException) {
            settings.lastSyncError = e.message
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: GoogleDriveSyncSchemaException) {
            settings.lastSyncError = e.message
            Log.e(TAG, "sync failed: schema", e)
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: GoogleDriveSyncProtocolException) {
            settings.lastSyncError = e.message
            Log.e(TAG, "sync failed: protocol", e)
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: GoogleDriveSyncWriteBlockedException) {
            settings.lastSyncError = e.message
            Log.e(TAG, "sync failed: write blocked", e)
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            settings.lastSyncError = e.message ?: e.javaClass.simpleName
            Log.e(TAG, "sync failed: ${settings.lastSyncError}", e)
            GoogleDriveSyncResult.Error(settings.lastSyncError)
        } finally {
            syncStage.value = null
            isSyncing.value = false
            syncMutex.unlock()
        }
    }

    suspend fun deleteRemoteData(): GoogleDriveSyncResult {
        if (!settings.isSyncEnabled) {
            return GoogleDriveSyncResult.Disabled
        }
        return syncMutex.withLock {
            try {
                val token = auth.requireAccessToken()
                var failedCount = 0
                // The library file belongs to the full app as well: Pure only ever deletes its own settings.
                val libraryFiles = if (EditionProfile.isPure) {
                    emptyList()
                } else {
                    api.findCurrentSyncFiles(token).ifEmpty { api.findWorkV2SyncFiles(token) }
                }
                val files = libraryFiles + api.findSettingsSyncFiles(token, SETTINGS_FILE_NAME)
                files.distinctBy { it.id }.forEach { file ->
                    if (!deleteRemoteFileReporting(token, file.id)) {
                        failedCount++
                    }
                }
                if (failedCount > 0) {
                    GoogleDriveSyncResult.Error(
                        context.getString(R.string.sync_remote_delete_incomplete, failedCount),
                        retryable = true,
                    )
                } else if (EditionProfile.isPure) {
                    settings.lastSyncError = null
                    GoogleDriveSyncResult.Success
                } else {
                    settings.lastSyncTimestamp = 0L
                    settings.lastSyncError = null
                    settings.isDirty = false
                    GoogleDriveSyncResult.Success
                }
            } catch (e: GoogleDriveSyncAuthorizationException) {
                GoogleDriveSyncResult.AuthorizationRequired(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                GoogleDriveSyncResult.Error(e.message)
            }
        }
    }

    suspend fun importLegacyRemoteData(): GoogleDriveSyncResult {
        if (!settings.isSyncEnabled) {
            return GoogleDriveSyncResult.Disabled
        }
        if (!settings.isSignedIn) {
            return GoogleDriveSyncResult.AuthorizationRequired(GoogleDriveSyncAuthorizationException())
        }
        if (!syncMutex.tryLock()) {
            return GoogleDriveSyncResult.Success
        }
        isSyncing.value = true
        settings.lastSyncAttemptTimestamp = System.currentTimeMillis()
        return try {
            val token = auth.requireAccessToken()
            finishSync(importLegacyRemoteData(token))
        } catch (e: GoogleDriveSyncAuthorizationException) {
            settings.lastSyncError = e.message
            GoogleDriveSyncResult.AuthorizationRequired(e)
        } catch (e: DriveSyncProtocolException) {
            settings.lastSyncError = e.message
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: GoogleDriveSyncSchemaException) {
            settings.lastSyncError = e.message
            Log.e(TAG, "legacy sync import failed: schema", e)
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: GoogleDriveSyncProtocolException) {
            settings.lastSyncError = e.message
            Log.e(TAG, "legacy sync import failed: protocol", e)
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: GoogleDriveSyncWriteBlockedException) {
            settings.lastSyncError = e.message
            Log.e(TAG, "legacy sync import failed: write blocked", e)
            GoogleDriveSyncResult.Error(e.message, retryable = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            settings.lastSyncError = e.message ?: e.javaClass.simpleName
            Log.e(TAG, "legacy sync import failed: ${settings.lastSyncError}", e)
            GoogleDriveSyncResult.Error(settings.lastSyncError)
        } finally {
            syncStage.value = null
            isSyncing.value = false
            syncMutex.unlock()
        }
    }

    suspend fun signOut() {
        runCatching {
            auth.revokeAccess(settings.googleAccountName?.let { Account(it, GOOGLE_ACCOUNT_TYPE) })
        }
        settings.clearAccount()
    }

    private fun finishSync(unrestoredExtensions: List<String>): GoogleDriveSyncResult {
        settings.lastSyncTimestamp = System.currentTimeMillis()
        settings.isDirty = false
        val message = unrestoredExtensions.takeIf { it.isNotEmpty() }?.let {
            context.getString(R.string.sync_extensions_restore_incomplete, it.distinct().joinToString(", "))
        }
        settings.lastSyncError = message
        return if (message == null) GoogleDriveSyncResult.Success else GoogleDriveSyncResult.Error(message, retryable = false)
    }

    private suspend fun performSync(token: String): List<String> {
        unrestoredDuringSync = emptyList()
        val uploaded = coordinator.sync(api, token, settings.deviceId) { stage ->
            syncStage.value = stage.name.lowercase()
        }
        uploaded.duplicateFileIds.forEach { deleteRemoteFileBestEffort(token, it) }
        syncSettings(token)
        return unrestoredDuringSync
    }

    private suspend fun syncSettings(token: String) {
        if (!settings.isSettingsSyncEnabled) return
        try {
            val files = api.findSettingsSyncFiles(token, SETTINGS_FILE_NAME)
            var remoteStores: Map<String, Map<String, SettingEntry>> = emptyMap()
            for (file in files) {
                val bytes = api.download(token, file.id)
                val snapshot = runCatching {
                    json.decodeFromString(SettingsSnapshot.serializer(), bytes.decodeToString())
                }.getOrNull()
                if (snapshot == null) {
                    Log.w(TAG, "skipped unreadable settings snapshot ${file.id}")
                    continue
                }
                remoteStores = SettingsSyncMerger.mergeStores(remoteStores, snapshot.stores)
            }
            val now = System.currentTimeMillis()
            val local = settingsStore.buildLocal() + if (EditionProfile.isPure) {
                PureSourceSettings.encode(dumpSourceStates(), dumpRepositories(), RepositoryRemovalLog.entries(context))
            } else {
                emptyMap()
            }
            val merged = SettingsSyncMerger.mergeStores(local, remoteStores)
            val applied = settingsStore.apply(merged)
            if (EditionProfile.isPure) applyPureSourceSettings(merged)
            Log.d(TAG, "settings sync applied=$applied files=${files.size}")
            val payload = json.encodeToString(
                SettingsSnapshot.serializer(),
                SettingsSnapshot(deviceId = settings.deviceId, syncedAt = now, stores = merged),
            ).encodeToByteArray()
            val fileId = api.upload(token, payload, files.firstOrNull()?.id, SETTINGS_FILE_NAME)
            files.filter { it.id != fileId }.forEach { duplicate ->
                deleteRemoteFileBestEffort(token, duplicate.id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "settings sync failed: ${e.message}", e)
        }
    }

    private suspend fun applyPureSourceSettings(stores: Map<String, Map<String, SettingEntry>>) {
        val classifier = PureLibraryGuard(database).classifier()
        val dao = database.getExternalExtensionRepoDao()
        PureSourceSettings.removedRepositories(stores).forEach { (repository, removedAt) ->
            val (type, baseUrl) = repository
            RepositoryRemovalLog.record(context, type, baseUrl, removedAt)
            val local = dao.get(type, baseUrl)
            if (local != null && local.createdAt <= removedAt) dao.delete(type, baseUrl)
        }
        applySourceSettings(
            GoogleDriveSyncSnapshot(
                repositories = PureSourceSettings.repositories(stores),
                sourceStates = PureSourceSettings.states(stores).filter { classifier.isSupported(it.source) },
            ),
        )
    }

    private suspend fun applySourceSettings(snapshot: GoogleDriveSyncSnapshot) = sourceStateModifiedStore.withStateLock {
        val applied = database.withTransaction {
            database.restoreRepositories(snapshot)
            database.restoreSourceStates(snapshot)
        }
        applied.forEach { sourceStateModifiedStore.recordApplied(it.source, it.isEnabled, it.isPinned, it.sortKey, it.modifiedAt) }
    }

    private suspend fun importLegacyRemoteData(token: String): List<String> {
        val files = runSyncStep("list legacy drive files") {
            api.findLegacySyncFiles(token)
        }
        val decoded = ArrayList<GoogleDriveSyncSnapshot>(files.size)
        for (file in files) {
            val snapshot = runSyncStep("download legacy ${file.id}") {
                decodeLegacySnapshot(api.download(token, file.id))
            }
            if (snapshot != null) {
                decoded += snapshot
            }
        }
        val remote = runSyncStep("merge legacy remote snapshots") {
            GoogleDriveSyncMerger.combine(decoded)
        } ?: return emptyList()
        Log.d(TAG, "legacy import remote=${remote.debugSummary()} files=${files.size}")
        if (EditionProfile.isPure) {
            unrestoredDuringSync = emptyList()
            importLegacyIntoPure(token, remote)
            return unrestoredDuringSync
        }
        val unrestoredExtensions = runSyncStep("apply legacy remote snapshot") {
            applyToDatabase(remote)
        }
        runSyncStep("repair after sync") {
            repairAfterSync()
        }
        val upload = runSyncStep("build current snapshot after legacy import") {
            GoogleDriveSyncMerger.buildUploadSnapshot(buildLocalSnapshot(), remote)
                .copyForUpload(syncedAt = System.currentTimeMillis())
        }
        Log.d(TAG, "legacy import upload=${upload.debugSummary()} ${database.localDatabaseSummary()}")
        val payload = json.encodeToString(GoogleDriveSyncSnapshot.serializer(), upload).encodeToByteArray()
        val currentFiles = runSyncStep("list current drive files") {
            api.findCurrentSyncFiles(token)
        }
        val current = currentFiles.firstOrNull()
        val fileId = runSyncStep("upload current snapshot") {
            api.upload(token, payload, current?.id)
        }
        currentFiles.filter { it.id != fileId }.forEach { duplicate ->
            deleteRemoteFileBestEffort(token, duplicate.id)
        }
        return unrestoredExtensions
    }

    /** Merges [remote] into the database and returns what to upload. */
    private suspend fun mergeIntoLibrary(remote: GoogleDriveSyncSnapshot?): GoogleDriveSyncSnapshot {
        repairAfterSync()
        if (EditionProfile.isPure) {
            PureLibraryGuard(database).purgeUnsupportedWorks()
            pureCategoryReconciler.get().reconcile(remote)
        }
        val merged = GoogleDriveSyncMerger.mergeSnapshots(buildLocalSnapshot(), remote)
        // Null in the full app, which stores every kind of work itself.
        val partition = if (EditionProfile.isPure) {
            PureDriveSnapshotPartition.of(merged, PureLibraryGuard(database).classifier(), remote)
        } else {
            null
        }
        unrestoredDuringSync = applyToDatabase(partition?.supported ?: merged)
        if (EditionProfile.isPure && remote != null) {
            importFullAppRepositories(remote)
            unrestoredDuringSync += importFullAppExtensions(remote)
        }
        repairAfterSync()
        val upload = GoogleDriveSyncMerger.buildUploadSnapshot(buildLocalSnapshot(), merged)
        return (partition?.restoreInto(upload) ?: upload).copyForUpload(syncedAt = System.currentTimeMillis())
    }

    private suspend fun importFullAppRepositories(cloud: GoogleDriveSyncSnapshot) {
        val dao = database.getExternalExtensionRepoDao()
        PureSourceImport.repositories(cloud, dao.getAll(), RepositoryRemovalLog.entries(context).keys)
            .forEach { dao.upsert(it) }
    }

    /**
     * Installs the full app's manga extensions Pure does not have; returns the names of those it could not install.
     *
     * A package that was here at an earlier sync and is gone now was uninstalled, possibly outside the app. That list
     * must not be part of Android's backup: on a new device it would come back without the packages.
     */
    internal suspend fun importFullAppExtensions(cloud: GoogleDriveSyncSnapshot): List<String> {
        val seenFile = File(context.noBackupFilesDir, "pure_seen_extensions")
        val seen = if (seenFile.isFile) seenFile.readLines().toSet() else emptySet()
        val removed = ExtensionRemovalLog.entries(context).keys.map { (kind, id) -> PureSourceImport.keyOf(kind, id) }
        val missing = PureSourceImport.extensions(cloud, skipped = seen + removed, isInstalled = ::hasExtension)
        val unrestored = restoreExtensionPackages(GoogleDriveSyncSnapshot(extensions = missing))
        val present = PureSourceImport.candidates(cloud).filter(::hasExtension)
            .map { PureSourceImport.keyOf(it.kind, it.packageId) }
        if (!seen.containsAll(present)) seenFile.writeText((seen + present).joinToString("\n"))
        return unrestored
    }

    /** Whether any version of a JAR or Mihon extension is installed. */
    private fun hasExtension(ext: SyncExtensionPackage): Boolean = if (ext.kind.equals("jar", ignoreCase = true)) {
        File(context.filesDir, "plugins").listFiles().orEmpty().any {
            it.isFile && it.extension.equals("jar", ignoreCase = true) &&
                it.name.jarPackageKey() == ext.packageId.jarPackageKey()
        }
    } else {
        ExternalExtensionLoaderSupport.getPackageInfoOrNull(context.packageManager, ext.packageId) != null ||
            LocalApkExtensionSupport.getLocalArchivePackageInfoOrNull(
                context, context.packageManager, ext.kind.lowercase(), ext.packageId,
            ) != null
    }

    /** The current file belongs to the full app as well, so the legacy data joins it instead of replacing it. */
    private suspend fun importLegacyIntoPure(token: String, legacy: GoogleDriveSyncSnapshot) {
        val currentFiles = api.findCurrentSyncFiles(token)
        val current = GoogleDriveSyncMerger.combine(
            currentFiles.map { GoogleDriveSyncCodec.decode(api.download(token, it.id)) },
        )
        val cloud = if (current == null) {
            legacy
        } else {
            GoogleDriveSyncMerger.mergeSnapshots(current, legacy).withSourcePartsOf(current)
        }
        val fileId = api.upload(token, GoogleDriveSyncCodec.encode(mergeIntoLibrary(cloud)), currentFiles.firstOrNull()?.id)
        currentFiles.filter { it.id != fileId }.forEach { deleteRemoteFileBestEffort(token, it.id) }
    }

    private suspend fun repairAfterSync() {
        database.pruneLocalSyncResidue()
    }

    private suspend fun deleteRemoteFileBestEffort(token: String, fileId: String) {
        try {
            api.delete(token, fileId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Preserve best-effort cleanup, while allowing the owning sync job to be cancelled.
        }
    }

    /** Like [deleteRemoteFileBestEffort], but reports failure so the caller can surface it. */
    private suspend fun deleteRemoteFileReporting(token: String, fileId: String): Boolean {
        return try {
            api.delete(token, fileId)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "remote delete failed for $fileId: ${e.message}", e)
            false
        }
    }

    private suspend fun <T> runSyncStep(name: String, block: suspend () -> T): T {
        syncStage.value = name.substringBefore(' ')
        Log.d(TAG, "sync step start: $name")
        return try {
            block().also {
                Log.d(TAG, "sync step done: $name")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "sync step failed: $name", e)
            throw e
        }
    }

    private suspend fun buildLocalSnapshot(): GoogleDriveSyncSnapshot {
        val tracks = database.getTracksDao().dump()
        val logs = database.getTrackLogsDao().dump()
        val history = database.getHistoryDao().findAllEntriesIncludingDeleted()
        val favourites = database.getFavouritesDao().findAllEntriesIncludingDeleted()
        val stats = database.dumpSyncStats()
        val categories = database.getFavouriteCategoriesDao().dump()
        val contentIds = (
            tracks.map { it.mangaId } +
                logs.map { it.mangaId } +
                history.map { it.mangaId } +
                favourites.map { it.mangaId } +
                stats.map { it.mangaId }
        ).toSet()
        val content = database.findMangaEntitiesByIdsChunked(contentIds).map(::SyncContent)
        return GoogleDriveSyncSnapshot(
            schemaVersion = GoogleDriveSyncSnapshot.SCHEMA_VERSION,
            namespace = GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3,
            semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
            deviceId = settings.deviceId,
            syncedAt = System.currentTimeMillis(),
            content = content,
            categories = categories.map(::SyncFavouriteCategory),
            history = history.map(::SyncHistory),
            favourites = favourites.map(::SyncFavourite),
            stats = stats,
            feed = SyncFeedState(
                tracks = tracks.map(::SyncTrack),
                logs = logs.map(::SyncTrackLog),
            ),
            trackingBindings = database.dumpDriveTrackingBindings(),
            // Pure does not share these with the full app, see PureDriveSnapshotPartition.
            repositories = if (EditionProfile.isPure) emptyList() else dumpRepositories(),
            sourceStates = if (EditionProfile.isPure) emptyList() else dumpSourceStates(),
            jsonSources = if (EditionProfile.isPure) emptyList() else dumpJsonSources(),
            extensions = if (EditionProfile.isPure) emptyList() else dumpExtensionPackages(),
        )
    }

    private suspend fun MangaDatabase.findMangaEntitiesByIdsChunked(ids: Collection<Long>): List<MangaEntity> {
        if (ids.isEmpty()) {
            return emptyList()
        }
        return ids
            .chunked(SqliteBindParameterChunkSize)
            .flatMap { chunk -> getMangaDao().findEntitiesByIds(chunk) }
    }

    private suspend fun applyToDatabase(snapshot: GoogleDriveSyncSnapshot): List<String> {
        val norm = snapshot.normalizeToContentV3()
        sourceStateModifiedStore.withStateLock {
            val appliedSourceStates = mutableListOf<SyncSourceState>()
            database.withTransaction {
                val contentStore = database.syncContentStore()
                val contentImport = runSyncStep("apply content") {
                    importSyncContent(norm.content, contentStore)
                }
                runSyncStep("apply tracking bindings") {
                    database.applyDriveTrackingBindings(norm.trackingBindings, contentStore)
                }

                val categoryIdMapping = LinkedHashMap<Long, Long>()
                runSyncStep("apply categories") {
                    norm.categories.forEach { category ->
                        val existing = database.getFavouriteCategoriesDao().findIncludingDeleted(category.id)
                        if (existing == null || category.deletedAt >= existing.deletedAt) {
                            database.getFavouriteCategoriesDao().upsert(category.toEntity())
                        }
                        categoryIdMapping[category.id] = category.id
                    }
                }

                runSyncStep("apply history") {
                    norm.history.forEach { remote ->
                        val localMangaId = contentImport.localIdOf(remote.mangaId) ?: return@forEach
                        if (!database.getMangaDao().contains(localMangaId)) return@forEach
                        database.applySyncedHistory(localMangaId, remote)
                    }
                }

                runSyncStep("apply favourites") {
                    norm.favourites.forEach { remote ->
                        val localMangaId = contentImport.localIdOf(remote.mangaId) ?: return@forEach
                        val localCategoryId = categoryIdMapping[remote.categoryId] ?: remote.categoryId
                        if (!database.getMangaDao().contains(localMangaId)) return@forEach
                        val local = database.getFavouritesDao().find(localMangaId, localCategoryId)
                        if (local == null || remote.updatedAt >= local.updatedAt) {
                            database.getFavouritesDao().upsert(remote.toEntity(localMangaId, localCategoryId))
                        }
                    }
                }

                runSyncStep("apply stats") {
                    norm.stats.forEach { remote ->
                        val localMangaId = contentImport.localIdOf(remote.mangaId) ?: return@forEach
                        if (!database.getMangaDao().contains(localMangaId)) return@forEach
                        database.applySyncStats(remote, localMangaId)
                    }
                }

                runSyncStep("apply feed") {
                    norm.feed.tracks.forEach { track ->
                        val localMangaId = contentImport.localIdOf(track.mangaId) ?: return@forEach
                        if (database.getMangaDao().contains(localMangaId)) {
                            database.mergeTrack(
                                track.toEntity(localMangaId),
                            )
                        }
                    }
                    norm.feed.logs.forEach { log ->
                        val localMangaId = contentImport.localIdOf(log.mangaId) ?: return@forEach
                        if (database.getMangaDao().contains(localMangaId)) {
                            database.mergeTrackLog(
                                log.toEntity(localMangaId),
                            )
                        }
                    }
                }

                runSyncStep("apply repositories") {
                    database.restoreRepositories(norm)
                }
                runSyncStep("apply source states") {
                    appliedSourceStates += database.restoreSourceStates(norm)
                }
                runSyncStep("apply json sources") {
                    database.restoreJsonSources(norm)
                }
                runSyncStep("prune local sync residue") {
                    database.pruneLocalSyncResidue()
                }
            }
            appliedSourceStates.forEach { state ->
                sourceStateModifiedStore.recordApplied(
                    state.source, state.isEnabled, state.isPinned, state.sortKey, state.modifiedAt,
                )
            }
        }
        val unrestoredExtensions = runSyncStep("apply extension packages") {
            restoreExtensionPackages(norm)
        }
        runSyncStep("normalize track feed state") {
            database.normalizeTrackFeedState()
        }
        return unrestoredExtensions
    }

    private suspend fun MangaDatabase.pruneLocalSyncResidue() {
        val deletedUnidentifiable = getMangaDao().deleteUnidentifiableRemote()
        if (deletedUnidentifiable > 0) {
            Log.d(TAG, "sync pruned url-less content=$deletedUnidentifiable")
        }
        val deletedContent = getMangaDao().cleanupSyncResidue()
        if (deletedContent > 0) {
            Log.d(TAG, "sync pruned unreferenced content=$deletedContent")
        }
    }

    private suspend fun MangaDatabase.mergeTrack(remote: TrackEntity) {
        if (getMangaDao().contains(remote.mangaId)) mergeRestoredTrack(remote)
    }

    private suspend fun MangaDatabase.mergeTrackLog(remote: TrackLogEntity) {
        if (getMangaDao().contains(remote.mangaId)) {
            mergeRestoredTrackLog(remote)
        }
    }

    private fun decodeLegacySnapshot(bytes: ByteArray): GoogleDriveSyncSnapshot? {
        val text = bytes.decodeToString()
        if (text.isBlank()) {
            return null
        }
        val probe = runCatching {
            json.decodeFromString(SchemaProbe.serializer(), text)
        }.getOrNull()
        val version = probe?.schemaVersion
        if (version != null && version > GoogleDriveSyncSnapshot.SCHEMA_VERSION) {
            throw GoogleDriveSyncSchemaException(version)
        }
        return runCatching {
            json.decodeFromString(GoogleDriveSyncSnapshot.serializer(), text)
        }.getOrNull()
    }

    private fun GoogleDriveSyncSnapshot.debugSummary(): String {
        val norm = normalizeToContentV3()
        val activeFavourites = norm.favourites.filter { it.deletedAt == 0L }
        val activeHistory = norm.history.count { it.deletedAt == 0L }
        return "content=${norm.content.size} categories=${norm.categories.size} " +
            "history=${norm.history.size}/$activeHistory favourites=${norm.favourites.size}/${activeFavourites.size} " +
            "stats=${norm.stats.size} tracks=${norm.feed.tracks.size} logs=${norm.feed.logs.size}"
    }

    private suspend fun MangaDatabase.localDatabaseSummary(): String {
        return "favourites=${getFavouritesDao().findAllActiveEntries().size} history=${getHistoryDao().findAllEntriesIncludingDeleted().size}"
    }

    private fun MangaDatabase.syncContentStore(): SyncContentStore = object : SyncContentStore {
        override suspend fun findByIdentity(content: SyncContent): MangaEntity? {
            val dao = getMangaDao()
            if (content.url.isNotBlank()) {
                dao.findBySourceAndUrl(content.source, content.url)?.manga?.let { return it }
                dao.findBySourceAndPublicUrl(content.source, content.url)?.manga?.let { return it }
            }
            if (content.publicUrl.isNotBlank()) {
                dao.findBySourceAndPublicUrl(content.source, content.publicUrl)?.manga?.let { return it }
                dao.findBySourceAndUrl(content.source, content.publicUrl)?.manga?.let { return it }
            }
            return null
        }

        override suspend fun findById(id: Long): MangaEntity? = getMangaDao().find(id)?.manga

        override suspend fun contains(id: Long): Boolean = getMangaDao().contains(id)

        override suspend fun findMinId(): Long? = getMangaDao().findMinId()

        override suspend fun upsert(entity: MangaEntity) = getMangaDao().upsert(entity)
    }

    private fun GoogleDriveSyncSnapshot.copyForUpload(syncedAt: Long): GoogleDriveSyncSnapshot {
        val norm = normalizeToContentV3()
        return GoogleDriveSyncSnapshot(
            schemaVersion = GoogleDriveSyncSnapshot.SCHEMA_VERSION,
            namespace = GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3,
            semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
            deviceId = settings.deviceId,
            syncedAt = syncedAt,
            content = norm.content,
            categories = norm.categories,
            history = norm.history,
            favourites = norm.favourites,
            stats = norm.stats,
            feed = norm.feed,
            trackingBindings = norm.trackingBindings,
            config = norm.config,
            repositories = norm.repositories,
            sourceStates = norm.sourceStates,
            jsonSources = norm.jsonSources,
            extensions = norm.extensions,
        )
    }

    private suspend fun dumpRepositories(): List<SyncExtensionRepo> {
        return database.getExternalExtensionRepoDao().getAll().map(::SyncExtensionRepo)
    }

    private suspend fun dumpSourceStates(): List<SyncSourceState> = sourceStateModifiedStore.withStateLock {
        val entities = database.getSourcesDao().findAll()
        val modified = sourceStateModifiedStore.modifiedAt(entities)
        entities.map { SyncSourceState(it, modified[it.source] ?: 0L) }
    }

    private suspend fun dumpJsonSources(): List<SyncJsonSource> {
        return database.getJsonSourceDao().findAll().mapNotNull { entity ->
            val configBytes = entity.config.toByteArray(Charsets.UTF_8)
            if (configBytes.size > MAX_SYNC_PACKAGE_SIZE_BYTES) {
                null
            } else {
                SyncJsonSource(entity)
            }
        }
    }

    private fun dumpExtensionPackages(): List<SyncExtensionPackage> {
        val results = mutableListOf<SyncExtensionPackage>()

        // 1. Local APKs: mihon, aniyomi, ireader, tsundoku
        val ecosystems = listOf("mihon", "aniyomi", "ireader", "tsundoku")
        for (ecosystem in ecosystems) {
            val apkFiles = LocalApkExtensionSupport.findLocalApkFiles(context, ecosystem)
            for (file in apkFiles) {
                val pkgInfo = ExternalExtensionLoaderSupport.getPackageArchiveInfoOrNull(context.packageManager, file)
                val pkgName = pkgInfo?.packageName ?: file.nameWithoutExtension
                val label = pkgInfo?.applicationInfo?.loadLabel(context.packageManager)?.toString() ?: pkgName
                val versionName = pkgInfo?.versionName
                val versionCode = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
                val size = file.length()
                val isPayload = size in 1..MAX_SYNC_PACKAGE_SIZE_BYTES
                val payload = if (isPayload) {
                    runCatching { Base64.getEncoder().encodeToString(file.readBytes()) }.getOrNull()
                } else {
                    null
                }
                results.add(
                    SyncExtensionPackage(
                        packageId = pkgName,
                        name = label,
                        kind = ecosystem,
                        versionName = versionName,
                        versionCode = versionCode,
                        fileName = file.name,
                        sizeBytes = size,
                        isPayloadIncluded = isPayload && payload != null,
                        payloadBase64 = payload,
                        installedAt = file.lastModified(),
                    ),
                )
            }
        }

        // 2. JAR plugins
        val pluginsDir = File(context.filesDir, "plugins")
        if (pluginsDir.exists() && pluginsDir.isDirectory) {
            val jarPrefs = context.getSharedPreferences("jar_plugin_versions", Context.MODE_PRIVATE)
            val jarFiles = pluginsDir.listFiles { f -> f.isFile && f.extension.equals("jar", ignoreCase = true) }.orEmpty()
            for (file in jarFiles) {
                val pkgName = file.nameWithoutExtension
                val versionCode = jarPrefs.getLong(pkgName, 0L)
                val repoUrl = jarPrefs.getString("$pkgName:repo", null)
                val size = file.length()
                val isPayload = size in 1..MAX_SYNC_PACKAGE_SIZE_BYTES
                val payload = if (isPayload) {
                    runCatching { Base64.getEncoder().encodeToString(file.readBytes()) }.getOrNull()
                } else {
                    null
                }
                results.add(
                    SyncExtensionPackage(
                        packageId = pkgName,
                        name = pkgName,
                        kind = "jar",
                        versionCode = versionCode,
                        repoUrl = repoUrl,
                        fileName = file.name,
                        sizeBytes = size,
                        isPayloadIncluded = isPayload && payload != null,
                        payloadBase64 = payload,
                        installedAt = file.lastModified(),
                    ),
                )
            }
        }

        // 3. Cloudstream plugins
        val csDir = File(File(context.filesDir, "cloudstream"), "plugins")
        if (csDir.exists() && csDir.isDirectory) {
            val csPrefs = context.getSharedPreferences("cloudstream_plugin_versions", Context.MODE_PRIVATE)
            val csFiles = csDir.listFiles { f -> f.isFile && (f.extension.equals("cs3", ignoreCase = true) || f.extension.equals("jar", ignoreCase = true)) }.orEmpty()
            for (file in csFiles) {
                val pkgName = csPrefs.all.entries.firstOrNull { it.key.endsWith(":archive") && it.value == file.name }
                    ?.key?.substringBefore(":archive") ?: file.nameWithoutExtension
                val name = csPrefs.getString("$pkgName:name", pkgName) ?: pkgName
                val repoUrl = csPrefs.getString("$pkgName:repo", null)
                val versionCode = csPrefs.getLong(pkgName, 0L)
                val size = file.length()
                val isPayload = size in 1..MAX_SYNC_PACKAGE_SIZE_BYTES
                val payload = if (isPayload) {
                    runCatching { Base64.getEncoder().encodeToString(file.readBytes()) }.getOrNull()
                } else {
                    null
                }
                results.add(
                    SyncExtensionPackage(
                        packageId = pkgName,
                        name = name,
                        kind = "cloudstream",
                        versionCode = versionCode,
                        repoUrl = repoUrl,
                        fileName = file.name,
                        sizeBytes = size,
                        isPayloadIncluded = isPayload && payload != null,
                        payloadBase64 = payload,
                        installedAt = file.lastModified(),
                    ),
                )
            }
        }

        return results + extensionTombstones(results)
    }

    /** Local removals not superseded by a later reinstall of the same package. */
    private fun extensionTombstones(installed: List<SyncExtensionPackage>): List<SyncExtensionPackage> {
        return ExtensionRemovalLog.entries(context).mapNotNull { (key, removedAt) ->
            val (kind, packageId) = key
            // A system install is not synced, but it still means the user wants the package back: keep the
            // removal from deleting the managed copies of other devices.
            val reinstalled = isReinstalledAfterRemoval(kind, packageId, removedAt, installed) ||
                (kind in LOCAL_APK_SYNC_KINDS &&
                    ExternalExtensionLoaderSupport.getPackageInfoOrNull(context.packageManager, packageId) != null)
            if (reinstalled) {
                ExtensionRemovalLog.forget(context, kind, packageId)
                null
            } else {
                SyncExtensionPackage.tombstone(kind, packageId, removedAt)
            }
        }
    }

    private suspend fun MangaDatabase.restoreRepositories(snapshot: GoogleDriveSyncSnapshot) {
        snapshot.repositories.forEach { repo ->
            val existing = getExternalExtensionRepoDao().get(repo.type, repo.baseUrl)
            if (existing == null) {
                getExternalExtensionRepoDao().upsert(repo.toEntity())
            } else if (existing.name != repo.name || existing.website != repo.website || existing.signingKeyFingerprint != repo.signingKeyFingerprint) {
                getExternalExtensionRepoDao().upsert(
                    existing.copy(
                        name = repo.name.ifBlank { existing.name },
                        website = repo.website.ifBlank { existing.website },
                        signingKeyFingerprint = repo.signingKeyFingerprint.ifBlank { existing.signingKeyFingerprint },
                        updatedAt = maxOf(existing.updatedAt, repo.updatedAt),
                    ),
                )
            }
        }
    }

    private suspend fun MangaDatabase.restoreSourceStates(snapshot: GoogleDriveSyncSnapshot): List<SyncSourceState> {
        val applied = mutableListOf<SyncSourceState>()
        snapshot.sourceStates.forEach { state ->
            val existing = getSourcesDao().find(state.source)
            if (existing != null &&
                (sourceStateModifiedStore.modifiedAt(listOf(existing))[state.source] ?: 0L) > state.modifiedAt
            ) {
                if (state.usedAt > existing.lastUsedAt) getSourcesDao().setLastUsed(state.source, state.usedAt)
                return@forEach
            }
            if (existing != null) {
                getSourcesDao().upsert(
                    existing.copy(
                        isEnabled = state.isEnabled,
                        isPinned = state.isPinned,
                        sortKey = state.sortKey,
                        lastUsedAt = maxOf(existing.lastUsedAt, state.usedAt),
                    ),
                )
            } else {
                getSourcesDao().upsert(
                    MangaSourceEntity(
                        source = state.source,
                        isEnabled = state.isEnabled,
                        sortKey = state.sortKey,
                        addedIn = BuildConfig.VERSION_CODE,
                        lastUsedAt = state.usedAt,
                        isPinned = state.isPinned,
                        cfState = CloudFlareHelper.PROTECTION_NOT_DETECTED,
                    ),
                )
            }
            applied += state
        }
        return applied
    }

    private suspend fun MangaDatabase.restoreJsonSources(snapshot: GoogleDriveSyncSnapshot) {
        snapshot.jsonSources.forEach { remote ->
            val existing = (if (remote.id.isNotBlank()) getJsonSourceDao().getById(remote.id) else null)
                ?: getJsonSourceDao().findByName(remote.name)
            if (existing == null) {
                getJsonSourceDao().insert(remote.toEntity())
            } else if (remote.updatedAt >= existing.updatedAt) {
                getJsonSourceDao().update(
                    existing.copy(
                        name = remote.name,
                        config = remote.config.ifBlank { existing.config },
                        enabled = remote.isEnabled,
                        isPinned = remote.isPinned,
                        iconUrl = remote.iconUrl ?: existing.iconUrl,
                        updatedAt = remote.updatedAt,
                        lastUsedAt = maxOf(existing.lastUsedAt, remote.lastUsedAt),
                    ),
                )
            }
        }
    }

    internal suspend fun restoreExtensionPackages(snapshot: GoogleDriveSyncSnapshot): List<String> {
        if (snapshot.extensions.isEmpty()) return emptyList()
        val unrestored = mutableListOf<String>()
        var hasJarUpdated = false
        var hasCloudstreamUpdated = false
        var hasMihonUpdated = false
        var hasAniyomiUpdated = false
        var hasIReaderUpdated = false
        var hasTsundokuUpdated = false

        snapshot.extensions.forEach { ext ->
            if (ext.isDeleted) {
                val removed = runCatching { applyExtensionRemoval(ext) }.onFailure {
                    if (it is CancellationException) throw it
                    Log.e(TAG, "Failed to remove extension ${ext.packageId} deleted on another device", it)
                }.getOrDefault(false)
                if (removed) {
                    when (ext.kind.lowercase()) {
                        "jar" -> hasJarUpdated = true
                        "cloudstream" -> hasCloudstreamUpdated = true
                        "mihon" -> hasMihonUpdated = true
                        "aniyomi" -> hasAniyomiUpdated = true
                        "ireader" -> hasIReaderUpdated = true
                        "tsundoku" -> hasTsundokuUpdated = true
                    }
                }
                return@forEach
            }
            if (!ext.isPayloadIncluded || ext.payloadBase64.isNullOrBlank()) {
                if (!isExtensionInstalled(ext)) unrestored += ext.name
                return@forEach
            }
            val bytes = runCatching { Base64.getDecoder().decode(ext.payloadBase64) }.getOrNull()
            if (bytes == null || bytes.isEmpty() ||
                bytes.size > MAX_SYNC_PACKAGE_SIZE_BYTES ||
                (ext.sizeBytes > 0 && bytes.size.toLong() != ext.sizeBytes)
            ) {
                if (!isExtensionInstalled(ext)) unrestored += ext.name
                return@forEach
            }
            when (ext.kind.lowercase()) {
                "jar" -> {
                    runCatching {
                        val pluginsDir = File(context.filesDir, "plugins").apply { mkdirs() }
                        val targetFile = File(pluginsDir, ext.fileName ?: "${ext.packageId}.jar")
                        val jarPrefs = context.getSharedPreferences("jar_plugin_versions", Context.MODE_PRIVATE)
                        val localVersion = jarPrefs.getLong(ext.packageId, -1L)
                        val remoteVersion = ext.versionCode ?: 0L
                        if (!targetFile.exists() || targetFile.length() == 0L || remoteVersion > localVersion) {
                            writeSyncedExtension(targetFile, bytes, ext.sizeBytes)
                            keepInstalledAt(targetFile, ext.installedAt)
                            jarPrefs.edit()
                                .putLong(ext.packageId, remoteVersion)
                                .apply {
                                    ext.repoUrl?.let { putString("${ext.packageId}:repo", it) }
                                }
                                .apply()
                            hasJarUpdated = true
                        }
                        deleteStaleExtensionFiles(pluginsDir, targetFile, ext.packageId).forEach { stale ->
                            Log.i(TAG, "Removed stale jar ${stale.name} of ${ext.packageId}")
                        }
                    }.onFailure {
                        if (it is CancellationException) throw it
                        unrestored += ext.name
                        Log.e(TAG, "Failed to restore jar extension ${ext.packageId}", it)
                    }
                }
                "cloudstream" -> {
                    runCatching {
                        val csDir = File(File(context.filesDir, "cloudstream"), "plugins").apply { mkdirs() }
                        val fileName = ext.fileName ?: "${ext.packageId}.cs3"
                        val targetFile = File(csDir, fileName)
                        val csPrefs = context.getSharedPreferences("cloudstream_plugin_versions", Context.MODE_PRIVATE)
                        val localVersion = csPrefs.getLong(ext.packageId, -1L)
                        val remoteVersion = ext.versionCode ?: 0L
                        if (!targetFile.exists() || targetFile.length() == 0L || remoteVersion > localVersion) {
                            writeSyncedExtension(targetFile, bytes, ext.sizeBytes)
                            keepInstalledAt(targetFile, ext.installedAt)
                            csPrefs.edit()
                                .putLong(ext.packageId, remoteVersion)
                                .putString("${ext.packageId}:name", ext.name)
                                .putString("${ext.packageId}:archive", fileName)
                                .apply {
                                    ext.repoUrl?.let { putString("${ext.packageId}:repo", it) }
                                }
                                .apply()
                            hasCloudstreamUpdated = true
                        }
                    }.onFailure {
                        if (it is CancellationException) throw it
                        unrestored += ext.name
                        Log.e(TAG, "Failed to restore cloudstream extension ${ext.packageId}", it)
                    }
                }
                "mihon", "aniyomi", "ireader", "tsundoku" -> {
                    runCatching {
                        val ecosystem = ext.kind.lowercase()
                        val remoteVersion = ext.versionCode ?: 0L

                        // 1. Check if already installed in system (as a normal APK)
                        val systemInfo = ExternalExtensionLoaderSupport.getPackageInfoOrNull(context.packageManager, ext.packageId)
                        val systemVersion = systemInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: -1L
                        if (systemVersion >= remoteVersion) {
                            // System package already exists with equal or newer version, skip redundant sideload
                            return@runCatching
                        }

                        // 2. Check if already installed in local managed storage
                        val root = LocalApkExtensionSupport.getManagedExtensionsDir(context, ecosystem)
                        val targetDir = File(root, ext.packageId).apply { mkdirs() }
                        val targetFile = File(targetDir, "${ext.packageId}.apk")
                        val existingInfo = if (targetFile.exists() && targetFile.length() > 0L) {
                            ExternalExtensionLoaderSupport.getPackageArchiveInfoOrNull(context.packageManager, targetFile)
                        } else null
                        val localVersion = existingInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: -1L
                        if (targetFile.exists() && targetFile.length() > 0L && localVersion >= remoteVersion) {
                            // Local managed APK already exists with equal or newer version, skip redundant write
                            return@runCatching
                        }

                        // 3. Publish a complete, read-only APK so startup scans never see a partial file.
                        writeSyncedExtension(targetFile, bytes, ext.sizeBytes, readOnly = true)
                        keepInstalledAt(targetFile, ext.installedAt)
                        when (ecosystem) {
                            "mihon" -> hasMihonUpdated = true
                            "aniyomi" -> hasAniyomiUpdated = true
                            "ireader" -> hasIReaderUpdated = true
                            "tsundoku" -> hasTsundokuUpdated = true
                        }
                    }.onFailure {
                        if (it is CancellationException) throw it
                        unrestored += ext.name
                        Log.e(TAG, "Failed to restore apk extension ${ext.packageId}", it)
                    }
                }
                else -> unrestored += ext.name
            }
        }

        suspend fun reload(kind: String, action: suspend () -> Unit) {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                unrestored += snapshot.extensions.filter { it.kind.equals(kind, ignoreCase = true) }.map { it.name }
                Log.e(TAG, "Failed to reload $kind extensions after sync", e)
            }
        }
        if (hasJarUpdated) {
            reload("jar") { GlobalExtensionManager.initialize(context) }
        }
        if (hasCloudstreamUpdated) {
            reload("cloudstream") { cloudstreamRuntimeManager.get().initialize() }
        }
        if (hasMihonUpdated) {
            reload("mihon") { mihonExtensionManager.get().loadExtensions() }
        }
        if (hasAniyomiUpdated) {
            reload("aniyomi") { aniyomiExtensionManager.get().loadExtensions() }
        }
        if (hasIReaderUpdated) {
            reload("ireader") { ireaderExtensionManager.get().loadExtensions() }
        }
        if (hasTsundokuUpdated) {
            reload("tsundoku") { tsundokuExtensionManager.get().loadExtensions() }
        }
        return unrestored.distinct()
    }

    /**
     * Deletes the local copy of a package another device removed, unless this copy was installed after
     * the removal. System-installed APKs are never touched: only managed copies take part in sync.
     */
    private fun applyExtensionRemoval(ext: SyncExtensionPackage): Boolean {
        val removedAt = ext.deletedAt
        return when (val kind = ext.kind.lowercase()) {
            "jar" -> {
                val pluginsDir = File(context.filesDir, "plugins")
                val packageKey = ext.packageId.jarPackageKey()
                val files = pluginsDir
                    .listFiles { file -> file.isFile && file.extension.equals("jar", ignoreCase = true) }
                    .orEmpty()
                    .filter { it.name.jarPackageKey() == packageKey }
                if (files.isEmpty() || files.any { it.lastModified() > removedAt }) return false
                files.forEach { it.setWritable(true); it.delete() }
                context.getSharedPreferences("jar_plugin_versions", Context.MODE_PRIVATE).edit()
                    .remove(ext.packageId)
                    .remove("${ext.packageId}:repo")
                    .remove("${ext.packageId}:repoName")
                    .apply()
                true
            }
            "cloudstream" -> {
                val prefs = context.getSharedPreferences("cloudstream_plugin_versions", Context.MODE_PRIVATE)
                val archiveName = prefs.getString("${ext.packageId}:archive", null) ?: "${ext.packageId}.cs3"
                val file = File(File(File(context.filesDir, "cloudstream"), "plugins"), archiveName)
                if (!file.isFile || file.lastModified() > removedAt) return false
                file.setWritable(true)
                file.delete()
                prefs.edit()
                    .remove(ext.packageId)
                    .remove("${ext.packageId}:name")
                    .remove("${ext.packageId}:lang")
                    .remove("${ext.packageId}:repo")
                    .remove("${ext.packageId}:repoName")
                    .remove("${ext.packageId}:archive")
                    .remove("${ext.packageId}:icon")
                    .apply()
                true
            }
            "mihon", "aniyomi", "ireader", "tsundoku" -> {
                val archive = LocalApkExtensionSupport.getLocalArchivePackageInfoOrNull(
                    context, context.packageManager, kind, ext.packageId,
                )?.applicationInfo?.sourceDir?.let(::File) ?: return false
                if (archive.lastModified() > removedAt) return false
                LocalApkExtensionSupport.deleteManagedLocalPackage(context, kind, ext.packageId)
            }
            else -> false
        }
    }

    /** Restored files carry the original install time, so a removal made after it still wins later. */
    private fun keepInstalledAt(file: File, installedAt: Long) {
        if (installedAt > 0L) file.setLastModified(installedAt)
    }

    private fun isExtensionInstalled(ext: SyncExtensionPackage): Boolean {
        val version = ext.versionCode ?: 0L
        val kind = ext.kind.lowercase()
        if (kind == "jar" || kind == "cloudstream") {
            val directory = if (kind == "jar") File(context.filesDir, "plugins")
                else File(File(context.filesDir, "cloudstream"), "plugins")
            val file = File(directory, ext.fileName ?: "${ext.packageId}.${if (kind == "jar") "jar" else "cs3"}")
            val prefs = context.getSharedPreferences(
                if (kind == "jar") "jar_plugin_versions" else "cloudstream_plugin_versions",
                Context.MODE_PRIVATE,
            )
            return file.isFile && file.length() > 0 && prefs.getLong(ext.packageId, -1L) >= version
        }
        if (kind !in setOf("mihon", "aniyomi", "ireader", "tsundoku")) return false
        val systemInfo = ExternalExtensionLoaderSupport.getPackageInfoOrNull(context.packageManager, ext.packageId)
        if (systemInfo != null && PackageInfoCompat.getLongVersionCode(systemInfo) >= version) return true
        val root = LocalApkExtensionSupport.getManagedExtensionsDir(context, kind)
        val file = File(File(root, ext.packageId), "${ext.packageId}.apk")
        val archiveInfo = if (file.isFile && file.length() > 0) {
            ExternalExtensionLoaderSupport.getPackageArchiveInfoOrNull(context.packageManager, file)
        } else null
        return archiveInfo != null && PackageInfoCompat.getLongVersionCode(archiveInfo) >= version
    }

    @Serializable
    private class SchemaProbe(
        @SerialName("schema") val schemaVersion: Int? = null,
        @SerialName("namespace") val namespace: String? = null,
        @SerialName("semantic_schema") val semanticSchemaVersion: Int? = null,
    )

    private companion object {
        const val TAG = "GoogleDriveSync"
        val SETTINGS_FILE_NAME = if (EditionProfile.isPure) {
            GoogleDriveSyncApi.PURE_SETTINGS_FILE_NAME
        } else {
            GoogleDriveSyncApi.SETTINGS_FILE_NAME
        }
        private const val SqliteBindParameterChunkSize = 500
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"
        private val LOCAL_APK_SYNC_KINDS = setOf("mihon", "aniyomi", "ireader", "tsundoku")
    }
}
