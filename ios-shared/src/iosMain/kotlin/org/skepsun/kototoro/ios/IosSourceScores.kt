package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import org.skepsun.kototoro.core.library.sourcescore.*
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceQualityOrder

class IosSourceQuality internal constructor(internal val value: org.skepsun.kototoro.sourcescore.domain.SourceQuality) {
    val popular get() = value.popular
    val stable get() = value.stable
}

/** Swift keeps the credential in a WhenUnlockedThisDeviceOnly Keychain slot. */
interface IosScoreStorage {
    fun value(key: String): String?
    fun save(key: String, value: String?): Boolean
    fun readSecret(): String?
    fun createSecret(): String?
    fun removeSecret()
    fun scoresChanged()
    fun statisticsChanged()
}

class IosSourceScores(library: IosLibrary, storage: IosScoreStorage, zone: String) {
    private val client = HttpClient(Darwin) {
        followRedirects = false
        engine { configureSession { HTTPShouldSetCookies = false } }
        install(HttpTimeout) { requestTimeoutMillis = 15_000 }
    }
    private val prefs = object : ScorePreferences {
        override fun read(key: String) = storage.value(key)
        override fun write(key: String, value: String?) = storage.save(key, value)
    }
    internal val host = SourceScoreHost(library.database, SourceScoreApi(client), prefs,
        ScoreKeyStore(storage::readSecret, storage::createSecret, storage::removeSecret), zone)
    private val current get() = host.state.value

    init {
        host.observeChanges(storage::scoresChanged)
        host.observeStatistics(storage::statisticsChanged)
    }

    private val statistics get() = host.statistics.value
    val download get() = current.settings.download
    val adult get() = current.settings.adult
    val upload get() = current.settings.upload
    val region get() = current.settings.region.name
    val regions get() = SourceScoreRegion.entries.map { it.name }
    val remaining get() = current.remaining
    val checkedAt get() = current.checkedAt
    val lastUpload get() = current.lastUpload
    val fetchFailed get() = current.fetchError != null
    val uploadFailed get() = current.uploadFailed
    val todayRequests get() = statistics.today.localRequests
    val todayShareableRequests get() = statistics.today.shareableRequests
    val todayStartAt get() = statistics.today.startMillis
    val todayEndAt get() = statistics.today.endMillis
    val pendingState get() = statistics.pending.state.name
    val pendingRequests get() = statistics.pending.requests
    val pendingDays get() = statistics.pending.days
    val pendingSettledDays get() = statistics.pending.settledDays
    /** Local millis of the earliest possible upload; 0 when upload is off or no start day is recorded. */
    val firstUploadAt get() = statistics.firstUploadAt ?: 0L
    val firstUploadPassed get() = statistics.firstUploadAtPassed
    val statisticsError get() = statistics.error != null
    val statisticsLastUploadAt get() = statistics.lastUploadAt
    /** False for older local states that never recorded the final batch's request count. */
    val lastUploadRequestsKnown get() = statistics.lastUploadRequests != null
    /** Final accepted batch request count; check [lastUploadRequestsKnown] before displaying it. */
    val lastUploadRequests get() = statistics.lastUploadRequests ?: 0L

    /** Capture one board, clock and privacy override set for the whole catalog. No work while scrolling. */
    internal fun candidates(sources: List<IosSource>): Map<String, IosSourceQuality> {
        val read = host.discovery()
        return sources.mapNotNull { source ->
            read(source.ref())?.let { source.name to IosSourceQuality(it) }
        }.toMap()
    }

    /** Return indices so Swift can retain its cached facts and source rows. */
    fun discoveryOrder(sources: List<IosSource>, mode: String, pinned: Set<String>,
        qualities: Map<String, IosSourceQuality>): List<Int> {
        val order = SourceQualityOrder.entries.firstOrNull { it.name == mode } ?: return sources.indices.toList()
        return order.sorted(sources.indices.toList(), { sources[it].name in pinned }) { qualities[sources[it].name]?.value }
    }

    fun recommended(sources: List<IosSource>): List<IosSource> = host.recommended(sources) { it.ref() }

    @Throws(Exception::class)
    suspend fun configure(download: Boolean, adult: Boolean, region: String) = host.configure(download, adult, region)

    @Throws(Exception::class)
    suspend fun changeUpload(enabled: Boolean, withdraw: Boolean) = host.setUpload(enabled, withdraw)

    @Throws(Exception::class)
    suspend fun preview(): String? = when (val result = host.preview()) {
        SourceScoreUploadPreview.Empty -> ""
        is SourceScoreUploadPreview.TransientError -> null
        is SourceScoreUploadPreview.Ready -> result.body
    }

    @Throws(Exception::class)
    suspend fun clearStatistics() = host.clear()

    @Throws(Exception::class)
    suspend fun refreshStatistics() {
        host.refreshStatistics()
    }

    internal fun close() {
        host.close()
        client.close()
    }
}

internal fun IosSource.ref() = SourceRef(name, locale, contentType)
