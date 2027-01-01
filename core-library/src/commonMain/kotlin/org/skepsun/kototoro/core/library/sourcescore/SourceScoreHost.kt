package org.skepsun.kototoro.core.library.sourcescore

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.sourcescore.ProbingSourceRuntime
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.domain.*
import kotlin.time.Clock

/** Local to the installation. Replace each value atomically, outside library backup and sync. */
interface ScorePreferences {
    fun read(key: String): String?
    fun write(key: String, value: String?): Boolean
}

data class ScoreStatus(
    val settings: SourceScoreSwitches,
    val checkedAt: Long,
    val lastUpload: Long,
    val remaining: Int,
    val fetchError: SourceScoreSyncError?,
    val uploadFailed: Boolean,
    val board: SourceScoreBoard?,
)

/** Desktop and native hosts run while the application is active. The service owns retry and daily limits. */
class SourceScoreHost(
    database: MangaDatabase,
    api: SourceScoreApi,
    private val preferences: ScorePreferences,
    keys: SourceScoreUploadKeyStore,
    zone: String,
    private val overrides: () -> SourceNsfwOverrideSet = { SourceNsfwOverrideSet() },
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val edit = Mutex()
    private val recorder = SourceProbeRecorder(
        database.getSourceProbeDao(),
        scope,
        overrides,
        nowMillis = nowMillis,
    )
    private val snapshot = object : SourceScoreStateStore {
        override fun read() = preferences.read("snapshot")
        override fun write(value: String?) = preferences.write("snapshot", value)
    }

    // The first eligible day is also the consent marker. Never persist it separately from withdrawal state.
    private val upload = object : SourceScoreStateStore {
        fun since() = preferences.read("upload")?.substringBefore('\n')?.toLongOrNull() ?: 0L
        override fun read() = preferences.read("upload")?.substringAfter('\n', "")?.ifEmpty { null }
        override fun write(value: String?) = writeUpload(since() > 0, since(), value)
        override fun writeUpload(enabled: Boolean, since: Long, state: String?) =
            preferences.write("upload", "${if (enabled) since else 0L}\n${state.orEmpty()}")
    }
    private val defaultRegion = SourceScoreRegion.ofTimeZone(zone)
    private fun switches(): SourceScoreSwitches {
        val settings = preferences.read("settings")?.split('|').orEmpty()
        return SourceScoreSwitches(
            download = settings.getOrNull(0).toBoolean(),
            adult = settings.getOrNull(1).toBoolean(),
            region = SourceScoreRegion.of(settings.getOrNull(2)) ?: defaultRegion,
            upload = upload.since() > 0,
        )
    }

    private val service = SourceScoreService(
        database.getSourceProbeDao(), database.getSourceScoreDao(), api, snapshot, ::switches,
        nowMillis = nowMillis,
        uploadStateStore = upload, uploadSinceDay = upload::since, uploadKeyStore = keys,
        currentAdultSource = { overrides().resolve(it) == true },
        probeRecorder = recorder,
    )

    private fun status(board: SourceScoreBoard?): ScoreStatus {
        val sync = service.state()
        val sent = service.uploadState()
        return ScoreStatus(switches(), sync.checkedAt, sent.lastUploadAt, service.pendingWithdrawDays().size,
            sync.lastError, sent.lastError != null, board)
    }

    private val mutable = MutableStateFlow(status(null))
    val state = mutable.asStateFlow()
    private val maintenance = Mutex()
    private val statisticsLock = Mutex()

    private val mutableStatistics = MutableStateFlow(
        SourceScoreStatisticsCalculator.calculate(
            nowMillis = nowMillis(),
            uploadEnabled = switches().upload,
            allowAdult = switches().adult,
            uploadSinceDay = upload.since(),
            uploadState = service.uploadState(),
            rows = emptyList(),
            currentAdultSource = { overrides().resolve(it) == true },
        ),
    )

    /**
     * Device-local statistics that update live as probes are recorded, upload state changes or the UTC day rolls over.
     * Kept apart from [state] so a single finished request does not trigger ranking/snapshot observers.
     */
    val statistics = mutableStatistics.asStateFlow()

    init {
        scope.launch {
            while (isActive) {
                runCatching { refresh() }
                delay(15 * 60_000L)
            }
        }
        val changes = recorder.changes
        val initialChange = changes.value
        scope.launch {
            changes.collectLatest { value ->
                if (value == initialChange) return@collectLatest
                try {
                    refreshStatistics()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The next probe change, day rollover or maintenance refresh will retry the local read.
                }
            }
        }
        scope.launch {
            while (isActive) {
                val now = nowMillis()
                val delayMillis = (SourceScoreDays.nextStartMillis(now) - now).coerceAtLeast(1L)
                delay(delayMillis)
                try {
                    refreshStatistics()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Keep the previous snapshot and retry at the next rollover or maintenance refresh.
                }
            }
        }
    }

    fun observeChanges(notify: () -> Unit) {
        scope.launch { state.collect { notify() } }
    }

    fun observeStatistics(notify: () -> Unit) {
        scope.launch { statistics.collect { notify() } }
    }

    fun close() = scope.cancel()

    /** Recomputes local statistics without any network request; called on page entry/resume and at UTC midnight. */
    suspend fun refreshStatistics() {
        statisticsLock.withLock {
            mutableStatistics.value = service.uploadStatistics(nowMillis())
        }
    }

    fun probing(runtime: SourceRuntime, source: (String) -> SourceRef?): SourceRuntime =
        ProbingSourceRuntime(runtime, recorder, source)

    private fun rank(ref: SourceRef, board: SourceScoreBoard, marks: SourceNsfwOverrideSet): SourceRank {
        val medium = sourceMediumOf(ref.contentType)
        if (medium == null || !SourceScoreEligibility.isEligible(ref.name)) {
            return SourceRank(SourceScoring.DEFAULT_PRIOR, SourceScoring.DEFAULT_PRIOR, 0.0, 0.0)
        }
        return board.rank(ref.name, medium, SourceScoreEligibility.isAdult(ref.name, ref.contentType, marks))
    }

    /** Capture a single consented board, clock and set of overrides for an entire display pass. */
    fun discovery(): (SourceRef) -> SourceQuality? {
        val current = state.value
        val board = current.board?.takeIf { current.settings.download && it.hasCommunity } ?: return { null }
        val marks = overrides()
        val now = nowMillis()
        return { ref ->
            sourceMediumOf(ref.contentType)?.let { medium ->
                val adult = SourceScoreEligibility.isAdult(ref.name, ref.contentType, marks)
                board.quality(ref.name, medium, adult, now)
            }
        }
    }

    fun <T> recommended(items: List<T>, source: (T) -> SourceRef): List<T> {
        val board = state.value.board ?: return items
        val marks = overrides()
        return SourceScoring.recommend(items, { false }) { rank(source(it), board, marks) }
    }

    suspend fun refresh() = withContext(Dispatchers.Default) {
        maintenance.withLock {
            recorder.flush()
            if (state.value.board == null) edit.withLock { mutable.value = status(service.board()) }
            if (switches().download || service.isCleanupPending()) service.sync()
            if (switches().upload || service.hasWithdrawalPending()) service.processOnce()
            edit.withLock { mutable.value = status(service.board()) }
            refreshStatistics()
        }
    }

    suspend fun configure(download: Boolean, adult: Boolean, region: String): Boolean = withContext(Dispatchers.Default) {
        edit.withLock {
            if (SourceScoreRegion.of(region) == null) return@withLock false
            val old = switches()
            if (old.adult != adult || old.region.name != region) service.invalidateUploadAuthorization()
            if (!preferences.write("settings", "$download|$adult|$region")) return@withLock false
            if (!download || old.region.name != region) service.markCleanupPending(force = true)
            mutable.value = status(state.value.board?.localOnly())
            refreshStatistics()
            scope.launch { runCatching { refresh() } }
            true
        }
    }

    suspend fun setUpload(enabled: Boolean, withdraw: Boolean): Boolean {
        // Block POST admission before dispatch, even if the settings screen closes during the write.
        if (!enabled) service.beginUploadRevocation()
        return try {
            withContext(Dispatchers.Default + NonCancellable) {
                edit.withLock {
                    val saved = if (enabled) {
                        if (switches().upload) return@withLock true
                        if (service.hasWithdrawalPending() || !service.prepareUpload()) return@withLock false
                        val tomorrow = SourceScoreDays.today(nowMillis()) + 1
                        upload.writeUpload(true, tomorrow, upload.read()).also { if (!it) service.discardNewUploadKey() }
                    } else service.disableUpload(withdraw)
                    if (!enabled) service.setUploadWithdrawIntentPending(!saved && withdraw)
                    mutable.value = status(state.value.board)
                    refreshStatistics()
                    if (saved && withdraw) scope.launch { runCatching { refresh() } }
                    saved
                }
            }
        } finally {
            if (!enabled) service.endUploadRevocation()
        }
    }

    suspend fun preview() = withContext(Dispatchers.Default) { service.previewNextUpload() }

    suspend fun clear(): Boolean = withContext(Dispatchers.Default) {
        service.invalidateUploadAuthorization()
        edit.withLock {
            recorder.clear().also {
                mutable.value = status(service.board())
                refreshStatistics()
            }
        }
    }
}

/** A dedicated credential slot, independent of the reader's community identity. */
class ScoreKeyStore(
    private val load: () -> String?,
    private val create: () -> String?,
    private val remove: () -> Unit,
) : SourceScoreUploadKeyStore {
    override fun isAvailable() = true
    override fun read(): SourceScoreUploadKeyState {
        val hex = try {
            load() ?: return SourceScoreUploadKeyState.NotFound
        } catch (_: Exception) {
            return SourceScoreUploadKeyState.TransientUnavailable
        }
        if (hex.isEmpty()) return SourceScoreUploadKeyState.TransientUnavailable
        val bytes = runCatching { hex.hexToByteArray() }.getOrNull()
        return if (bytes?.size == SourceScoreCrypto.SECRET_BYTES) SourceScoreUploadKeyState.Present(bytes)
        else SourceScoreUploadKeyState.Corrupted
    }

    override fun getOrCreate(): ByteArray? = when (val key = read()) {
        is SourceScoreUploadKeyState.Present -> key.key
        SourceScoreUploadKeyState.NotFound -> create()?.let { readOrNull() }
        else -> null
    }

    override fun delete() = remove()
}
