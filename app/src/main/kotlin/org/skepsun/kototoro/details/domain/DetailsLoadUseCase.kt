package org.skepsun.kototoro.details.domain

import android.os.SystemClock
import android.text.Html
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.text.getSpans
import androidx.core.text.parseAsHtml
import coil3.request.CachePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.isManga
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.core.util.ext.sanitize
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.explore.domain.RecoverContentUseCase
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.local.epub.expandDownloadedEpubChapters
import org.skepsun.kototoro.parsers.exception.NotFoundException
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.util.nullIfEmpty
import org.skepsun.kototoro.parsers.util.recoverNotNull
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.SourceProbeRequestGate
import org.skepsun.kototoro.sourcescore.withUserProbeOrigin
import javax.inject.Inject

internal fun Content.hasCompleteDetailsSnapshot(): Boolean {
    return !chapters.isNullOrEmpty() && description != null
}

/**
 * True when a cached Mihon/Tsundoku/Aniyomi work still holds legacy 32-bit chapter IDs (which can have dropped
 * colliding chapters on Crockford Base32 TSID servers like Komga) and should refresh once while online.
 */
internal fun Content.hasLegacyExtensionChapterIds(): Boolean {
    val cachedChapters = chapters ?: return false
    if (cachedChapters.isEmpty() || !MihonModelRules.isExtensionSourceName(source.name)) return false
    return cachedChapters.any { chapter ->
        MihonModelRules.isLegacyStoredChapterId(chapter.id, chapter.url, chapter.source.name)
    }
}

/**
 * True when every chapter of [content] can still be found by its ID after the downloads were merged in. Downloads are
 * also matched by number and title, and such a match takes the place of a listed chapter under another ID.
 */
private fun ContentDetails.keepsChaptersOf(content: Content): Boolean {
    val listed = content.chapters
    if (listed.isNullOrEmpty()) return false
    val mergedIds = allChapters.mapTo(HashSet(), ContentChapter::id)
    return listed.all { it.id in mergedIds }
}

private const val DETAILS_TRACE_TAG = "DetailsTrace"

/** How long an online chapter waits for its download to be found. Usually that takes a fraction of a second. */
private const val INDEXED_DOWNLOADS_TIMEOUT_MS = 2_000L

/** Komiic keeps its GraphQL comic id in `Content.url`; see [DetailsLoadUseCase.repairLostKomiicIdentity]. */
private const val KOMIIC_SOURCE_NAME = "KOMIIC"

private val Content.isKomiic: Boolean
    get() = source.name.equals(KOMIIC_SOURCE_NAME, ignoreCase = true)

private fun Content.traceSummary(): String {
    return "id=$id source=${source.name} locale=${source.locale} chapters=${chapters?.size ?: 0}"
}

/** On whose behalf details are loaded, which decides whether the answer may count towards the source's score. */
sealed interface DetailsRequest {

    /** Anything the reader did not ask for just now, or whose circumstances the caller does not know. Never counted. */
    data object Background : DetailsRequest

    /** The reader opened the work's own page. */
    data object Details : DetailsRequest

    /** A reader or player session; counted only once it is known not to be incognito. */
    data class Reader(val sessionIncognito: Boolean?) : DetailsRequest
}

class DetailsLoadUseCase @Inject constructor(
    private val mangaDataRepository: ContentDataRepository,
    private val localContentRepository: LocalMangaRepository,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val recoverUseCase: RecoverContentUseCase,
    private val imageGetter: Html.ImageGetter,
    private val networkState: NetworkState,
    private val mangaDatabase: org.skepsun.kototoro.core.db.MangaDatabase,
    private val probeGate: SourceProbeRequestGate,
) {

    constructor(
        mangaDataRepository: ContentDataRepository,
        localContentRepository: LocalMangaRepository,
        mangaRepositoryFactory: ContentRepository.Factory,
        recoverUseCase: RecoverContentUseCase,
        imageGetter: Html.ImageGetter,
        networkState: NetworkState,
        mangaDatabase: org.skepsun.kototoro.core.db.MangaDatabase,
    ) : this(
        mangaDataRepository,
        localContentRepository,
        mangaRepositoryFactory,
        recoverUseCase,
        imageGetter,
        networkState,
        mangaDatabase,
        SourceProbeRequestGate { _, _, _ -> false },
    )

    /**
     * @param preferDownloads for the reader, which opens a chapter from the first details it gets: downloads are then
     * part of them, so that a downloaded chapter never waits for its source
     */
    operator fun invoke(
        intent: ContentIntent,
        force: Boolean,
        preferDownloads: Boolean = false,
        request: DetailsRequest = DetailsRequest.Background,
    ): Flow<ContentDetails> = flow {
        val intentManga = requireNotNull(mangaDataRepository.resolveIntent(intent, withChapters = true)) {
            "Cannot resolve intent $intent"
        }
        val repairedManga = repairLostKomiicIdentity(intentManga)
            ?: repairLostRemoteIdentity(intentManga)
        val resolvedManga = repairedManga ?: mangaDataRepository.resolveStoredContent(intentManga)
        val migratedLegacyChapters = if (
            !resolvedManga.isLocal &&
            resolvedManga.id != 0L &&
            MihonModelRules.isExtensionSourceName(resolvedManga.source.name) &&
            (force || !networkState.isOfflineOrRestricted())
        ) {
            mangaDataRepository.rekeyLegacyExtensionWorkIfNeeded(resolvedManga.id)
        } else {
            false
        }
        val manga = if (migratedLegacyChapters) {
            mangaDataRepository.findContentById(resolvedManga.id, withChapters = true) ?: resolvedManga
        } else {
            resolvedManga
        }
        android.util.Log.i(
            DETAILS_TRACE_TAG,
            "load.invoke intentId=${intent.mangaId} force=$force intentManga=${intentManga.traceSummary()} " +
                "repaired=${repairedManga?.traceSummary()} resolvedManga=${manga.traceSummary()}",
        )
        val override = mangaDataRepository.getOverride(manga.id)
        // A reader opened offline must not start fetching pages from the cached remote
        // chapter list before the local downloads have been applied. Without any download
        // that cached list is still needed: its pages may be readable from the page cache.
        val isOfflineReader = preferDownloads && networkState.isOfflineOrRestricted()
        coroutineScope {
            // Online the chapter can be read without a download, so it must not wait for a scan of the storage, nor for
            // storage that does not answer. A lookup that takes longer goes on, and its result is used further down.
            val indexedContent = if (preferDownloads && !isOfflineReader && !manga.isLocal) {
                async(Dispatchers.IO) { localContentRepository.findIndexedContent(manga) }
            } else {
                null
            }
            val savedContent = if (isOfflineReader && !manga.isLocal) {
                localContentRepository.findSavedContent(manga, withDetails = true)
            } else {
                indexedContent?.let { withTimeoutOrNull(INDEXED_DOWNLOADS_TIMEOUT_MS) { it.await() } }
            }
            if (!isOfflineReader || (!manga.isLocal && savedContent == null)) {
                val details = ContentDetails(
                    manga = manga,
                    localContent = null,
                    override = override,
                    description = manga.description?.parseAsHtml(withImages = false),
                    isLoaded = false,
                )
                // The reading position is looked up in these chapters: without its chapter the reader would start over.
                val withDownloads = savedContent?.let(details::withLocalContent)?.takeIf { it.keepsChaptersOf(manga) }
                emit(withDownloads ?: details)
            }
            if (manga.isLocal) {
                loadLocal(manga, override, force, request)
            } else {
                val downloads = savedContent ?: indexedContent?.await()
                loadRemote(manga, override, force, request, downloads, migratedLegacyChapters)
            }
        }
    }.distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    /**
     * Load local manga + try to load the linked remote one if network is not restricted
     * Suppress any network errors
     */
    private suspend fun FlowCollector<ContentDetails>.loadLocal(
        manga: Content,
        override: ContentOverride?,
        force: Boolean,
        request: DetailsRequest,
    ) {
        val skipNetworkLoad = !force && networkState.isOfflineOrRestricted()
        val loadedLocalDetails = localContentRepository.getDetails(manga)
        val localDetails = if (override?.coverUrl?.takeIfUsableImageUri() != null) {
            loadedLocalDetails
        } else {
            loadedLocalDetails.withFirstPageCoverFallback(localContentRepository)
        }
        emit(
            ContentDetails(
                manga = localDetails,
                localContent = null,
                override = override,
                description = localDetails.description?.parseAsHtml(withImages = false),
                isLoaded = skipNetworkLoad,
            ),
        )
        if (skipNetworkLoad) {
            return
        }
        val remoteContent = localContentRepository.getRemoteContent(manga)
        if (remoteContent == null || remoteContent.url.startsWith("file://")) {
            emit(
                ContentDetails(
                    manga = localDetails,
                    localContent = null,
                    override = override,
                    description = localDetails.description?.parseAsHtml(withImages = true),
                    isLoaded = true,
                ),
            )
        } else {
            val remoteDetails = getDetails(
                seed = remoteContent,
                force = force,
                request = request,
                hasCoverOverride = override?.coverUrl?.takeIfUsableImageUri() != null,
            ).getOrNull()
            val storedDetails = if (remoteDetails != null) {
                mangaDataRepository.updateContentSnapshot(remoteDetails)
            } else {
                null
            }
            if (storedDetails != null) {
                android.util.Log.d(
                    "DetailsLoadUseCase",
                    "loadLocal: remote fallback details ready, mangaId=${storedDetails.id}, chapters=${storedDetails.chapters?.size ?: 0}, localChapters=${localDetails.chapters?.size ?: 0}",
                )
            }
            emit(
                ContentDetails(
                    manga = storedDetails ?: remoteDetails ?: remoteContent,
                    localContent = LocalContent(localDetails),
                    override = override,
                    description = (storedDetails ?: remoteDetails ?: localDetails).description?.parseAsHtml(withImages = true),
                    isLoaded = true,
                ),
            )
        }
    }

    /**
     * Load remote manga + saved one if available
     * Throw network errors after loading local manga only
     */
    private suspend fun FlowCollector<ContentDetails>.loadRemote(
        manga: Content,
        override: ContentOverride?,
        force: Boolean,
        request: DetailsRequest,
        savedContent: LocalContent?,
        migratedLegacyChapters: Boolean = false,
    ) = coroutineScope {
        val localContent = savedContent ?: localContentRepository.findSavedContent(manga, withDetails = true)
        val cachedStoredContent = if (!force && manga.id != 0L) {
            mangaDataRepository.findContentById(manga.id, withChapters = true)
        } else {
            null
        }
        val isOfflineOrRestricted = !force && networkState.isOfflineOrRestricted()
        val needsLegacyChapterMigration = !force &&
            !isOfflineOrRestricted &&
            MihonModelRules.isExtensionSourceName(manga.source.name) && (
                migratedLegacyChapters ||
                    mangaDataRepository.hasPendingLegacyRecovery(manga.id) ||
                    cachedStoredContent?.hasLegacyExtensionChapterIds() == true
                )
        val hasCachedDetails = !force &&
            cachedStoredContent?.hasCompleteDetailsSnapshot() == true &&
            !needsLegacyChapterMigration

        val skipNetworkLoad = !force && (isOfflineOrRestricted || hasCachedDetails)
        val hasAlternativeCover = override?.coverUrl?.takeIfUsableImageUri() != null ||
            localContent?.manga?.coverUrl?.takeIfUsableImageUri() != null ||
            localContent?.manga?.largeCoverUrl?.takeIfUsableImageUri() != null
        val resolvedCachedStoredContent = if (
            skipNetworkLoad &&
            !isOfflineOrRestricted &&
            !hasAlternativeCover &&
            cachedStoredContent != null
        ) {
            val resolved = cachedStoredContent.withFirstPageCoverFallback()
            if (resolved != cachedStoredContent) {
                runCatchingCancellable { mangaDataRepository.updateContentSnapshot(resolved) }
                    .getOrDefault(resolved)
            } else {
                cachedStoredContent
            }
        } else {
            cachedStoredContent
        }
        android.util.Log.d(
            DETAILS_TRACE_TAG,
            "load.remote manga=${manga.traceSummary()} cached=${cachedStoredContent?.traceSummary()} " +
                "localContent=${localContent?.manga?.traceSummary()} skipNetworkLoad=$skipNetworkLoad " +
                "hasCachedDetails=$hasCachedDetails offline=$isOfflineOrRestricted",
        )

        if (skipNetworkLoad) {
            if (localContent != null) {
                val baseManga = expandEpubChaptersIfNeeded(resolvedCachedStoredContent ?: manga)
                emit(
                    ContentDetails(
                        manga = baseManga,
                        localContent = localContent,
                        override = override,
                        description = (cachedStoredContent?.description ?: localContent.manga.description ?: manga.description)?.parseAsHtml(withImages = true),
                        isLoaded = true,
                    ),
                )
                return@coroutineScope
            } else if (hasCachedDetails) {
                val cachedDetails = expandEpubChaptersIfNeeded(checkNotNull(resolvedCachedStoredContent))
                emit(
                    ContentDetails(
                        manga = cachedDetails,
                        localContent = null,
                        override = override,
                        description = cachedDetails.description?.parseAsHtml(withImages = true),
                        isLoaded = true,
                    ),
                )
                return@coroutineScope
            }
        }

        val remoteDeferred = async {
            getDetails(
                seed = manga,
                force = force || needsLegacyChapterMigration,
                request = request,
                hasCoverOverride = override?.coverUrl?.takeIfUsableImageUri() != null,
            )
        }
        if (localContent != null) {
            emit(
                ContentDetails(
                    manga = cachedStoredContent ?: manga,
                    localContent = localContent,
                    override = override,
                    description = (cachedStoredContent?.description ?: localContent.manga.description ?: manga.description)?.parseAsHtml(withImages = true),
                    isLoaded = false,
                ),
            )
        }
        val remoteResult = remoteDeferred.await()
        android.util.Log.d(
            DETAILS_TRACE_TAG,
            "loadRemote: remoteDeferred completed for mangaId=${manga.id}, success=${remoteResult.isSuccess}, exception=${remoteResult.exceptionOrNull()?.javaClass?.simpleName}",
        )
        val canFallbackToCached = !force &&
            needsLegacyChapterMigration &&
            cachedStoredContent?.hasCompleteDetailsSnapshot() == true
        val remoteDetails = if (localContent != null || canFallbackToCached) {
            // If we have local or complete cached content during a migration refresh, don't fail the flow.
            remoteResult.getOrNull()
        } else {
            // No local fallback — propagate error
            remoteResult.getOrThrow()
        }
        if (remoteDetails != null) {
            val storedDetails = if (needsLegacyChapterMigration) {
                mangaDataRepository.updateContentSnapshot(
                    remoteDetails,
                    suppressRecoveredLegacyCollisions = true,
                )
            } else {
                mangaDataRepository.updateContentSnapshot(remoteDetails)
            }
            android.util.Log.d(
                DETAILS_TRACE_TAG,
                "loadRemote: remote details ready, mangaId=${storedDetails.id}, chapters=${storedDetails.chapters?.size ?: 0}, localChapters=${localContent?.manga?.chapters?.size ?: 0}",
            )
            emit(
                ContentDetails(
                    manga = storedDetails,
                    localContent = localContent,
                    override = override,
                    description = (storedDetails.description
                        ?: localContent?.manga?.description)?.parseAsHtml(withImages = true),
                    isLoaded = true,
                ),
            )
        } else if (localContent != null || canFallbackToCached) {
            // Network failed but we have local or cached content — mark as loaded with fallback data.
            val fallbackManga = expandEpubChaptersIfNeeded(cachedStoredContent ?: manga)
            emit(
                ContentDetails(
                    manga = fallbackManga,
                    localContent = localContent,
                    override = override,
                    description = (fallbackManga.description ?: localContent?.manga?.description ?: manga.description)
                        ?.parseAsHtml(withImages = true),
                    isLoaded = true,
                ),
            )
        }
    }

    private suspend fun getDetails(
        seed: Content,
        force: Boolean,
        request: DetailsRequest,
        hasCoverOverride: Boolean,
    ) = runCatchingCancellable {
        val start = SystemClock.elapsedRealtime()
        val repository = mangaRepositoryFactory.create(seed.source)
        android.util.Log.i(
            DETAILS_TRACE_TAG,
            "load.provider start seed=${seed.traceSummary()} force=$force repository=${repository::class.java.name}",
        )

        // 对于EPUB源（NoveliaWenku等），强制从服务器获取最新章节列表
        // 这样可以确保未下载的EPUB临时章节不会丢失
        val isEpubSource = seed.source.name.contains("WENKU", ignoreCase = true) ||
                           seed.source.name.contains("EPUB", ignoreCase = true)
        val shouldForceRefresh = force || isEpubSource

        val allowProbe = when (request) {
            DetailsRequest.Background -> false
            DetailsRequest.Details -> probeGate.canRecord(seed.isNsfw(), sessionIncognito = null, readerSession = false)
            is DetailsRequest.Reader ->
                probeGate.canRecord(seed.isNsfw(), sessionIncognito = request.sessionIncognito, readerSession = true)
        }
        val manga = withUserProbeOrigin(allowProbe) {
            if (repository is CachingContentRepository) {
                repository.getDetails(seed, if (shouldForceRefresh) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
            } else {
                repository.getDetails(seed)
            }
        }
        android.util.Log.d(
            DETAILS_TRACE_TAG,
            "getDetails: repository returned in ${SystemClock.elapsedRealtime() - start}ms for mangaId=${seed.id}",
        )

        android.util.Log.d("DetailsLoadUseCase", "getDetails: source=${seed.source.name}, isEpubSource=$isEpubSource, force=$force, shouldForceRefresh=$shouldForceRefresh")
        android.util.Log.d("DetailsLoadUseCase", "getDetails: manga has ${manga.chapters?.size ?: 0} chapters from server")
        android.util.Log.d(
            "DetailsLoadUseCase",
            "getDetails: mangaId=${manga.id}, url=${manga.url}, branches=${manga.chapters.orEmpty().groupBy { it.branch }.mapValues { it.value.size }}",
        )
        android.util.Log.d(
            "DetailsLoadUseCase",
            "getDetails: first chapters=${manga.chapters.orEmpty().take(3).map { "${it.id}|${it.branch}|${it.title}|${it.url}" }}",
        )

        // 检查是否有EPUB内部章节需要加载
        val expanded = expandEpubChaptersIfNeeded(manga)
        val resolved = if (hasCoverOverride) {
            expanded
        } else {
            expanded.withFirstPageCoverFallback(repository)
        }
        android.util.Log.d(
            "DetailsLoadUseCase",
            "getDetails: returning manga with ${resolved.chapters?.size ?: 0} chapters after post-processing, totalCost=${SystemClock.elapsedRealtime() - start}ms",
        )
        resolved
    }.recoverNotNull { e ->
        if (e is NotFoundException) {
            recoverUseCase(seed)
        } else {
            null
        }
    }

    /**
     * Restores the remote identity of a Komiic record that lost part of it.
     *
     * Komiic chapters keep their comic id in `ContentChapter.branch` (so image requests can restore
     * the Referer) while `url` carries that same id for the GraphQL queries. A record whose url was
     * blanked by an old url-less snapshot write can therefore still be rebuilt from its own stored
     * chapter rows, and the recovered id is written back onto the anchored row. Records whose url
     * survived but never stored a public url (older imports) get that url back, which is what the
     * "open in browser" action and the public-url identity match rely on.
     *
     * The stored chapter rows are the only trusted source for the id: chapters attached to the
     * navigation payload are display data and may belong to another work. The repair also refuses to
     * guess when the stored chapters name more than one comic id, and never builds a url from a value
     * that is not a Komiic comic id.
     */
    private suspend fun repairLostKomiicIdentity(content: Content): Content? {
        if (content.id == 0L || content.isLocal || !content.isKomiic) {
            return null
        }
        val needsComicId = content.url.isBlank()
        if (!needsComicId && content.publicUrl.isNotBlank()) {
            return null
        }
        val comicId = if (needsComicId) {
            recoverKomiicComicId(content) ?: return null
        } else {
            content.url.trim()
        }
        if (comicId.isEmpty() || !comicId.all(Char::isDigit)) {
            return null
        }
        val repository = runCatchingCancellable { mangaRepositoryFactory.create(content.source) }.getOrNull()
        val parserRepository = repository as? ParserContentRepository ?: return null
        val repaired = content.copy(
            url = comicId,
            // Same shape KomiicParser builds for a comic: "/comic/$id".toAbsoluteUrl(domain).
            publicUrl = "https://${parserRepository.domain}/comic/$comicId",
        )
        android.util.Log.w(
            DETAILS_TRACE_TAG,
            "load.repair restored Komiic identity for mangaId=${content.id}: comicId=$comicId",
        )
        return runCatchingCancellable {
            mangaDataRepository.updateContentSnapshotAtAnchor(repaired, content.id)
        }.getOrNull()
    }

    /**
     * Recovers historical rows whose generic remote identity was completely erased.
     *
     * Most parsers fail before producing [NotFoundException] when handed an empty content key, so
     * the normal error recovery in [getDetails] is never reached. Search the original source by the
     * persisted title first and let [RecoverContentUseCase] write the resolved identity back onto
     * the same local row.
     */
    private suspend fun repairLostRemoteIdentity(content: Content): Content? {
        if (
            content.id == 0L ||
            content.isLocal ||
            content.url.isNotBlank() ||
            content.publicUrl.isNotBlank()
        ) {
            return null
        }
        return recoverUseCase(content)?.takeIf { recovered ->
            recovered.url.isNotBlank() || recovered.publicUrl.isNotBlank()
        }
    }

    /** The stored chapters must unanimously name one comic id; a payload-supplied list is never used. */
    private suspend fun recoverKomiicComicId(content: Content): String? {
        return mangaDataRepository.findContentById(content.id, withChapters = true)
            ?.chapters
            ?.mapNotNull { it.branch?.trim()?.takeIf(String::isNotEmpty) }
            ?.distinct()
            ?.singleOrNull()
    }

    private suspend fun Content.withFirstPageCoverFallback(repository: ContentRepository? = null): Content {
        if (
            coverUrl?.takeIfUsableImageUri() != null ||
            largeCoverUrl?.takeIfUsableImageUri() != null ||
            !source.getContentType().isManga()
        ) {
            return this
        }
        val firstChapter = chapters?.firstOrNull() ?: return this
        val fallbackCoverUrl = runCatchingCancellable {
            val contentRepository = repository ?: mangaRepositoryFactory.create(source)
            val firstPage = contentRepository.getPages(firstChapter).firstOrNull()
                ?: return@runCatchingCancellable null
            runCatchingCancellable { contentRepository.getPageUrl(firstPage) }
                .getOrNull()
                ?.takeIfUsableImageUri()
                ?: firstPage.preview?.takeIfUsableImageUri()
        }.getOrNull() ?: return this
        return copy(
            coverUrl = fallbackCoverUrl,
            largeCoverUrl = fallbackCoverUrl,
        )
    }

    /**
     * 如果manga有EPUB下载章节，从数据库加载内部章节并展开
     *
     * 策略：
     * 1. 对于已下载的EPUB（有内部章节映射），用内部章节替换父章节
     * 2. 对于未下载的EPUB，保留原始下载章节
     * 3. 保留父章节的volume和branch信息到内部章节
     */
    private suspend fun expandEpubChaptersIfNeeded(manga: Content): Content {
        val chapters = manga.chapters ?: return manga

        // 从数据库加载所有内部章节映射
        // 不再依赖URL模式检测，直接查询数据库
        val epubChapterMappingDao = mangaDatabase.getEpubChapterMappingDao()
        val rawMappings = epubChapterMappingDao.findByContentId(manga.id)

        if (rawMappings.isEmpty()) return manga
        val allMappings = if (MihonModelRules.isExtensionSourceName(manga.source.name)) {
            val legacyToCurrent = HashMap<Long, Long>()
            for (chapter in chapters) {
                if (!MihonModelRules.isExtensionSourceName(chapter.source.name) || chapter.url.isBlank()) continue
                for (legacyId in MihonModelRules.legacyChapterIds(chapter.url, chapter.source.name, manga.url)) {
                    if (legacyId != chapter.id) {
                        legacyToCurrent[legacyId] = chapter.id
                    }
                }
            }
            if (legacyToCurrent.isEmpty()) {
                rawMappings
            } else {
                val updated = ArrayList<org.skepsun.kototoro.core.db.entity.EpubChapterMappingEntity>()
                val remapped = rawMappings.map { mapping ->
                    val nextParent = legacyToCurrent[mapping.parentChapterId]
                    if (nextParent != null && nextParent != mapping.parentChapterId) {
                        mapping.copy(parentChapterId = nextParent).also { updated += it }
                    } else {
                        mapping
                    }
                }
                if (updated.isNotEmpty()) {
                    epubChapterMappingDao.insertAll(updated)
                }
                remapped
            }
        } else {
            rawMappings
        }
        return manga.copy(chapters = chapters.expandDownloadedEpubChapters(allMappings))
    }

    private suspend fun String.parseAsHtml(withImages: Boolean): CharSequence? = if (withImages) {
        runInterruptible(Dispatchers.IO) {
            parseAsHtml(imageGetter = imageGetter)
        }?.filterSpans()
    } else {
        runInterruptible(Dispatchers.Default) {
            parseAsHtml()
        }?.filterSpans()?.sanitize()
    }?.trim()?.nullIfEmpty()

    private fun Spanned?.filterSpans(): Spanned? {
        val spannable = SpannableString.valueOf(this ?: return null)
        val spans = spannable.getSpans<ForegroundColorSpan>()
        for (span in spans) {
            spannable.removeSpan(span)
        }
        return spannable
    }
}
