package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.desktop.runtime.DesktopDuplicatePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.extensions.resolveJarPriorityOrder
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.desktop.compat.MihonDesktopPlatform
import org.skepsun.kototoro.cloudstream.desktop.CloudstreamPluginRegistry
import org.skepsun.kototoro.cloudstream.desktop.CloudstreamSourceRuntime
import org.skepsun.kototoro.desktop.runtime.DesktopCloudstreamRecord
import org.skepsun.kototoro.desktop.runtime.DesktopDownloadPreferences
import org.skepsun.kototoro.desktop.runtime.DesktopInstallPhase
import org.skepsun.kototoro.desktop.runtime.DesktopInstallProgress
import org.skepsun.kototoro.desktop.runtime.KEY_SOURCE_NSFW_OVERRIDES
import org.skepsun.kototoro.desktop.runtime.KEY_SOURCE_SFW_OVERRIDES
import org.skepsun.kototoro.desktop.runtime.desktopSourceNsfwOverrides
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionFiles
import org.skepsun.kototoro.desktop.runtime.DesktopManagedCloudstreamPlugin
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionKind
import org.skepsun.kototoro.desktop.runtime.DesktopManagedJar
import org.skepsun.kototoro.desktop.runtime.DesktopManagedParserPlugin
import org.skepsun.kototoro.desktop.runtime.DesktopNavigationPreferences
import org.skepsun.kototoro.desktop.runtime.DesktopParserPlatform
import org.skepsun.kototoro.desktop.runtime.DesktopParserRecord
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import org.skepsun.kototoro.desktop.runtime.DesktopStorageUsage
import org.skepsun.kototoro.desktop.runtime.desktopStorageUsage
import org.skepsun.kototoro.desktop.runtime.DesktopLibrary
import org.skepsun.kototoro.desktop.runtime.DesktopRepositories
import org.skepsun.kototoro.desktop.runtime.DesktopRepositoryCatalog
import org.skepsun.kototoro.desktop.runtime.persistRepositoryPreference
import org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy
import org.skepsun.kototoro.extensions.install.decodeExtensionInstallPolicies
import org.skepsun.kototoro.extensions.install.encodeExtensionInstallPolicies
import org.skepsun.kototoro.extensions.repo.ExtensionStoreIndex
import org.skepsun.kototoro.parserhost.ParserPluginArchitecture
import org.skepsun.kototoro.parserhost.ParserPluginRegistry
import org.skepsun.kototoro.parserhost.ParserSourceInfo
import org.skepsun.kototoro.parserhost.ParserSourceRuntime
import org.skepsun.kototoro.source.host.*
import java.io.Closeable
import java.io.IOException
import java.nio.file.Path
import org.skepsun.kototoro.reader.core.IntSize
import java.util.concurrent.atomic.AtomicLong

/** Desktop owns platform/storage lifetime; all source calls use the existing shared JSON contract. */
class DesktopSession private constructor(
    val storage: DesktopRuntime,
    private val platform: MihonDesktopPlatform,
    val registry: MihonJarRegistry,
    private val parserPlatform: DesktopParserPlatform,
    val parsers: ParserPluginRegistry,
    /** Android's proxy settings; it routes every request of the shared SDK client. */
    val proxy: org.skepsun.kototoro.desktop.runtime.DesktopProxy,
    /** Android's GitHub download mirror; the Windows host applies it to every GitHub download it starts. */
    val githubMirror: org.skepsun.kototoro.desktop.runtime.DesktopGitHubMirror,
) : Closeable {
    private val ids = AtomicLong()
    private val installed = storage.preferences.open("desktop_extensions")
    /** Android's `SourceLockStore` file: one boolean per source name, exactly as the phone build writes it. */
    private val sourceLocks = storage.preferences.open("source_locks")
    internal val repositories = DesktopRepositories(storage.paths.root,
        storage.preferences.open("desktop_repositories"), mirror = githubMirror::rewrite)
    internal val sourceDiagnostics = DesktopSourceDiagnostics(storage.paths.root)
    private val mihonRuntime = MihonSourceRuntime(registry, storage.images, platform.preferenceContext())
    private val aniyomiRuntime = AniyomiSourceRuntime(registry, storage.images, platform.preferenceContext())
    internal val playbackResources = DesktopPlaybackResources()

    // Promote each candidate response token once, so mirrors remain usable after the host's pickup deadline.
    internal fun retainPlaybackLease(initial: String): String =
        requireNotNull(aniyomiRuntime.retainPlaybackLease(initial)) { desktopText("video.managedStreamExpired") }

    internal fun acquirePlaybackLease(page: SourcePage): Closeable? {
        val retained = page.playbackLeaseId?.let(::retainPlaybackLease) ?: return null
        return Closeable { releasePlaybackLeases(setOf(retained)) }
    }

    internal fun releasePlaybackLeases(ids: Set<String>) {
        ids.forEach { id ->
            runCatching { aniyomiRuntime.releasePlaybackLease(id) }.onFailure {
                java.util.logging.Logger.getLogger(DesktopSession::class.java.name)
                    .warning("Could not close an Aniyomi playback lease (${it.javaClass.simpleName})")
            }
        }
    }
    private val parserRuntime = ParserSourceRuntime(parsers, parserPlatform, storage.images, ebookAssets = storage.images.directory)
    /** Cloudstream plugins run in the same compatibility runtime and HTTP client (cookies, Cloudflare solver). */
    internal val cloudstream = CloudstreamPluginRegistry(storage.paths.root.resolve("cache/cloudstream"),
        platform.preferenceContext(), platform.sharedHttpClient())
    private val cloudstreamRuntime = CloudstreamSourceRuntime(cloudstream, storage.images)
    /** Android's imported JSON sources (TVBox / Apple CMS links); the shared importer skips spider sites. */
    internal val jsonSources = org.skepsun.kototoro.desktop.runtime.DesktopJsonSources(
        storage.preferences.open("desktop_json_sources"),
    )
    private val jsonClient = platform.sharedHttpClient()
    private val loopbackProbeClient by lazy {
        jsonClient.newBuilder().proxy(java.net.Proxy.NO_PROXY).followRedirects(false).build()
    }
    internal val jsonHttp = org.skepsun.kototoro.tvbox.TvBoxHttp { url, headers ->
        withContext(Dispatchers.IO) {
            val request = okhttp3.Request.Builder().url(url).apply {
                headers.forEach { (name, value) -> header(name, value) }
            }.build()
            jsonClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code} $url")
                response.body?.string().orEmpty()
            }
        }
    }
    @Volatile private var jsonSourceCache = jsonSources.all()
    private val tvboxRuntime = org.skepsun.kototoro.tvbox.MacCmsSourceRuntime(jsonHttp) {
        jsonSourceCache.filterNot { DesktopLegadoSourceRuntime.owns(it.id) }.map {
            org.skepsun.kototoro.tvbox.TvBoxSource(it.id, it.name, it.config, it.iconUrl)
        }
    }
    /** Legado book sources share the JSON store; only novel sources (`bookSourceType` 0) are decoded into this list. */
    @Volatile private var legadoSourceCache = jsonSourceCache.mapNotNull(DesktopLegadoCatalog::source)
    /** Android's `legado_source_store` and `legado_book_store`, each in its own preference file. */
    private val legadoPlatform = DesktopLegadoScriptPlatform(
        client = jsonClient,
        root = storage.paths.root.resolve("cache/legado"),
        stores = { name -> storage.preferences.open("desktop_$name") },
    )
    private val legadoVariables = DesktopLegadoVariableStore(legadoPlatform.store("legado_source_store"))
    private val legadoRuntime = DesktopLegadoRuntime(
        sources = { legadoSourceCache },
        createEngine = { org.skepsun.kototoro.core.javascript.RhinoJavaScriptEngine(legadoPlatform) },
        createExecutor = { desktopLegadoExecutor(jsonClient, it.config, legadoVariables) },
        variableStore = legadoVariables,
    )

    /** Sites the JSON runtime serves right now; the runtime reads the same list. */
    internal fun jsonSourceList(): List<org.skepsun.kototoro.desktop.runtime.DesktopJsonSource> = jsonSourceCache

    /** Android's `favicon_cache`: the browse tiles draw the site's own icon instead of a letter when they can. */
    internal val favicons = DesktopFavicons(
        directory = storage.paths.favicons,
        fetch = DesktopFavicons.httpFetcher(jsonClient),
        candidates = { listing -> iconCandidates(listing) },
        packaged = { listing -> packagedIcons(listing) },
    )

    /**
     * The extension APK icons of a source — Android's `fetchPluginIcon`, which asks the package manager and never the
     * network. A Mihon/Aniyomi/Tsundoku source always has one because the APK ships it.
     */
    private fun packagedIcons(listing: SourceListing): List<Path> = when (listing.ecosystem) {
        SourceEcosystem.MIHON, SourceEcosystem.TSUNDOKU, SourceEcosystem.ANIYOMI -> registry.installed()
            .filter { extension -> extension.sources.any { it.source.name == listing.source.name } }
            .mapNotNull { extension -> repositories.packagedIcon(extension.metadata.sha256) }
        else -> emptyList()
    }

    /**
     * The icon addresses Android's favicon fetcher walks for one source: what the source's own metadata names first
     * (a plugin's `getFavicons()`, a TVBox `iconUrl`). Failing to resolve them is not an error — the tile keeps its
     * letter.
     */
    private suspend fun iconCandidates(listing: SourceListing): List<String> {
        val candidates = mutableListOf<String>()
        listing.iconUrl?.takeIf(String::isNotBlank)?.let(candidates::add)
        val name = listing.source.name
        if (parsers.owns(name)) runCatching { parserRuntime.favicons(name) }.getOrNull()?.let(candidates::addAll)
        return candidates.distinct()
    }

    /**
     * A changed proxy must not reuse a connection the previous route opened, so the desktop page drops the pool right
     * after saving. The client itself keeps working; only its idle connections go away.
     */
    internal fun resetHttpConnections() {
        platform.sharedHttpClient().connectionPool.evictAll()
    }

    /**
     * Android's proxy "test connection" row: a plain HTTP GET through the shared client, so whatever the page saved is
     * what gets exercised (including SOCKS and credentials). Returns the round-trip latency in milliseconds.
     */
    internal suspend fun testProxyConnection(): Long = withContext(Dispatchers.IO) {
        val startedAt = System.nanoTime()
        jsonClient.newCall(okhttp3.Request.Builder().url(PROXY_TEST_URL).build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code} ${response.message}" }
            (System.nanoTime() - startedAt) / 1_000_000
        }
    }

    /** Re-reads the stored documents after an import or a removal; read failures stay in [startupErrors]. */
    internal suspend fun reloadJsonSources() {
        jsonSourceCache = jsonSources.all()
        legadoSourceCache = jsonSourceCache.mapNotNull(DesktopLegadoCatalog::source)
        startupErrors.clear()
        startupErrors += jsonSources.errors
        tvboxRuntime.invalidate()
    }

    /** Follows the shared TVBox import rules: multi-repository links, CMS APIs and documents all land here. */
    internal suspend fun importJsonSources(url: String, title: String?) =
        org.skepsun.kototoro.tvbox.TvBoxImport.importFromUrl(jsonHttp, url, title)
    /** The document behind an import link, so the caller can tell a Legado catalog from a TVBox one. */
    internal suspend fun fetchJsonDocument(url: String): String = jsonHttp.get(url, emptyMap())
    internal suspend fun importJsonDocument(content: String, locator: String, title: String?) =
        org.skepsun.kototoro.tvbox.TvBoxImport.importDocument(jsonHttp, content, locator, title)

    internal val scores = DesktopSourceScores(this)
    val sources: SourceRuntime = SourceProtocolClient(
        SourceEndpoint(
            scores.host.probing(RoutedSourceRuntime(listOf(
                RoutedSourceRuntime.Route(mihonRuntime::owns, mihonRuntime),
                RoutedSourceRuntime.Route(aniyomiRuntime::owns, aniyomiRuntime),
                RoutedSourceRuntime.Route(parsers::owns, parserRuntime),
                RoutedSourceRuntime.Route(cloudstreamRuntime::owns, cloudstreamRuntime),
                RoutedSourceRuntime.Route(org.skepsun.kototoro.tvbox.MacCmsSourceRuntime::owns, tvboxRuntime),
                RoutedSourceRuntime.Route(DesktopLegadoSourceRuntime::owns, legadoRuntime),
            ))) { listingOf(it)?.source },
            sourceDiagnostics::record,
            challengeOf = { null },
            releasePlaybackLease = { releasePlaybackLeases(setOf(it)) },
        ),
    ) { "desktop-${ids.incrementAndGet()}" }
    /** The shared `replace_rules` table: the settings page edits it, the novel reader applies it. */
    val replaceRules = org.skepsun.kototoro.desktop.runtime.DesktopReplaceRules(storage.database)

    /** Android's dictionary_rules: the online dictionaries a text selection can look the word up in. */
    val dictionaryRules = org.skepsun.kototoro.desktop.runtime.DesktopDictionaryRules(storage.database)
    val library = DesktopLibrary(storage.database) { name ->
        registry.installed().flatMap { it.sources }.firstOrNull { it.source.name == name }?.source
            ?: parsers.sources().firstOrNull { it.source.name == name }?.source
            ?: cloudstream.sources().firstOrNull { it.name == name }?.let(CloudstreamSourceRuntime::sourceRef)
            ?: jsonSourceCache.firstOrNull { it.id == name }?.let(::jsonSourceRef)
    }
    /** New-chapter tracking with Android's rules; details refresh through the normal source protocol. */
    val tracker = org.skepsun.kototoro.desktop.runtime.DesktopTracker(
        database = storage.database,
        library = library,
        fetchDetails = { content -> sources.getDetails(content, SourceDetailsFetchMode.FORCE_REFRESH) },
        preferredBranch = { content ->
            org.skepsun.kototoro.core.ui.chapters.resolvePreferredChapterBranch(content.chapters.orEmpty(),
                SourceChapter::branch, SourceChapter::id, null, desktopChapterBranchLocales())
        },
        fetchChapters = { content ->
            if (mihonRuntime.owns(content.source.name)) {
                sources.getDetails(content, SourceDetailsFetchMode.CHAPTERS_REFRESH)
            } else null
        },
    )

    /** Suggestions with Android's worker rules, from the installed sources, stored in the shared table. */
    val suggestions = org.skepsun.kototoro.desktop.runtime.DesktopSuggestions(library, sources) { community }

    /** Set by the controller once it built the community; suggestion runs ask it for community picks. */
    @Volatile internal var community: org.skepsun.kototoro.core.library.community.CommunityService? = null

    /** Android's feed read model over the shared tracker tables, classified by the installed ecosystems. */
    val feed = org.skepsun.kototoro.tracker.domain.feed.FeedSnapshotAssembler(
        contentGroupOf = { name, nsfw -> desktopContentGroup(listingOf(name)?.source?.contentType, nsfw) },
        originGroupOf = { name -> listingOf(name)?.ecosystem?.originGroup() ?: org.skepsun.kototoro.core.jsonsource.OriginGroup.EXTERNAL },
    )

    private fun listingOf(name: String): SourceListing? = sourceListings().firstOrNull { it.source.name == name }

    val startupErrors = mutableListOf<String>()
    val browserChallenges get() = platform.browserChallenges
    private val readerImages = DesktopReaderImages(storage.paths.images, storage.preferences.open("desktop_reader_images")) {
        sources.fetchImage(it)
    }
    internal val downloadStore = DesktopDownloadStore(storage.preferences)
    /** Android's download speed/retry preferences; the queue reads them per chapter and per page. */
    internal val downloadPreferences = DesktopDownloadPreferences(
        storage.preferences.open("desktop_download_settings"),
    )
    /** Android's main navigation list (`nav_main`); the rail renders it and 更多 keeps the exit. */
    internal val navigationPreferences = DesktopNavigationPreferences(storage.preferences.open("desktop_nav"))
    /** CBZ export reads the same verified blobs as the reader; no second copy of the images lives in the store. */
    internal val downloadExporter = DesktopDownloadExporter(storage.paths.images)
    /** Automatic sweep of the unreachable page blocks; the controller runs it when the queue goes idle. */
    internal val downloadMaintenance = DesktopDownloadMaintenance(downloadStore, storage.preferences,
        storage.preferences.open("desktop_download_maintenance"))
    /** The data cleanup page's own switch; Android keeps `chapters_clear_auto` in its default preferences. */
    private val cleanupPreferences = storage.preferences.open("desktop_cleanup")

    /** The duplicates finder's matching setting and the groups dismissed as "not duplicates". */
    internal val duplicatePreferences = DesktopDuplicatePreferences(storage.preferences.open("desktop_duplicates"))

    /**
     * Android's `AppSettings.KEY_CHAPTERS_CLEAR_AUTO`: drop the downloaded chapters a work has already read whenever the
     * app starts. Off by default, like Android.
     */
    fun chaptersClearAuto(): Boolean =
        (cleanupPreferences.snapshot()[CHAPTERS_CLEAR_AUTO_KEY] as? SourcePreferenceValue.Toggle)?.value ?: false

    fun setChaptersClearAuto(clear: Boolean) {
        cleanupPreferences.edit(SourcePreferenceEdit(changes = mapOf(
            CHAPTERS_CLEAR_AUTO_KEY to SourcePreferenceValue.Toggle(clear),
        )))
    }

    /** Blobs a saved chapter still needs; the image budget never evicts these, offline reading would break. */
    internal fun downloadedImageBlobs(): Set<String> = downloadStore.records.value
        .flatMap { record -> record.pages.mapNotNull { page -> page.artifact?.relativePath } }
        .toSet()

    internal fun imageCacheReport(budgetMb: Int): DesktopImageCacheReport =
        DesktopImageBudget.inspect(storage.paths.images, downloadedImageBlobs(), budgetMb)

    /** Android's storage page on this data root; the walk is IO, so the page never runs it on the UI thread. */
    internal suspend fun storageUsage(): DesktopStorageUsage =
        withContext(Dispatchers.IO) { desktopStorageUsage(storage.paths) }

    internal suspend fun enforceImageBudget(budgetMb: Int, clear: Boolean = false): DesktopImageCacheReport =
        DesktopImageBudget.enforce(storage.paths.images, downloadedImageBlobs(), budgetMb, clear)

    /** Android's "clear pages cache": the reader index only, see [DesktopReaderImages.clearIndex]. */
    internal suspend fun clearReaderIndex(): Int = readerImages.clearIndex()

    internal fun readerIndexCount(): Int = readerImages.size()

    init { startupErrors.addAll(downloadStore.errors); startupErrors.addAll(repositories.errors) }

    /** Finds balloons and lettering for the reader's smart zoom. */
    internal val smartZoomModel = DesktopSmartZoomModel()

    /** NCNN super-resolution of reader pages; the controller keeps [upscale] in step with the reader settings. */
    val superResolution = org.skepsun.kototoro.desktop.runtime.DesktopSuperResolution(storage.paths.root, shaderUpscaler = {
        // Anime4K pages render offscreen through the same libmpv and shaders as video enhancement.
        org.skepsun.kototoro.desktop.player.MpvLocator.find(storage.paths.root)?.let { library ->
            val enhancer = org.skepsun.kototoro.desktop.player.MpvImageEnhancer(library,
                org.skepsun.kototoro.desktop.player.MpvShaderLibrary(storage.paths.root.resolve("cache/mpv-shaders")))
            org.skepsun.kototoro.desktop.runtime.DesktopShaderUpscaler { input, output, width, height, model ->
                enhancer.enhance(input, output, width, height,
                    org.skepsun.kototoro.desktop.player.Anime4KImagePreset.valueOf(model.name.removePrefix("ANIME4K_")))
            }
        }
    }, mirror = githubMirror::rewrite)
    @Volatile internal var upscale = org.skepsun.kototoro.desktop.runtime.DesktopUpscaleSetting()
    /** Android's "crop pages" for the open reading mode; the controller keeps it in step with the reader settings. */
    @Volatile internal var cropPages = false
    private val mutableUpscaleError = MutableStateFlow<String?>(null)
    internal val upscaleError = mutableUpscaleError.asStateFlow()

    internal suspend fun readerImage(page: SourcePage, refresh: Boolean = false,
        priority: Int = if (refresh) PRIORITY_RETRY else PRIORITY_VISIBLE): DesktopReaderImage {
        if (!refresh) downloadStore.page(page)?.artifact?.let { artifact ->
            return cropped(upscaled(readerImages.openArtifact(page, artifact)
                ?: throw IOException(desktopText("error.localDownloadMissing"))))
        }
        return cropped(upscaled(readerImages.load(page, readerRevision(page.source.name), refresh, priority)))
    }

    /** Plain white margins removed, as Android crops pages; long tiled pages keep their full geometry. */
    private suspend fun cropped(image: DesktopReaderImage): DesktopReaderImage {
        if (!cropPages || image.tiled) return image
        val bounds = try { withContext(DesktopDispatchers.decode) { DesktopImageDecoder.contentBounds(image.path, image.width, image.height) } }
            catch (error: kotlinx.coroutines.CancellationException) { throw error } catch (_: Exception) { null }
        return image.copy(crop = bounds)
    }

    /**
     * The page as the reader shows it: upscaled when a model is chosen and installed, else the original. A failing
     * program never costs the page; its message is kept for the reader settings to show.
     */
    private suspend fun upscaled(image: DesktopReaderImage): DesktopReaderImage {
        val setting = upscale
        if (setting.model == null) return image
        return try {
            val output = superResolution.upscale(image.path, image.width, image.height, setting) ?: return image
            mutableUpscaleError.value = null
            withContext(Dispatchers.IO) { DesktopImageDecoder.header(output) }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            mutableUpscaleError.value = error.message ?: error.javaClass.simpleName
            image
        }
    }

    internal suspend fun readerGeometry(pages: List<SourcePage>): Map<Long, IntSize> {
        val pinned = pages.mapNotNull { page -> downloadStore.page(page)?.let {
            page.id to IntSize(it.width, it.height)
        } }.toMap()
        val remaining = pages.filter { it.id !in pinned }
        return if (remaining.isEmpty()) pinned else readerImages.geometry(remaining,
            readerRevision(remaining.first().source.name)) + pinned
    }

    internal fun readerRevision(sourceName: String): String = registry.installed().firstOrNull { installed ->
        installed.sources.any { it.source.name == sourceName }
    }?.metadata?.sha256 ?: parsers.pluginFor(sourceName)?.metadata?.sha256 ?: cloudstream.pluginFor(sourceName)?.sha256
        ?: throw SourceInvalidArgumentException()

    /** An illustration inside a novel chapter, fetched like a page: same client, cache index and challenge handling. */
    internal suspend fun novelImage(chapter: SourceChapter, image: SourceContentImage): DesktopReaderImage {
        val identity = java.nio.ByteBuffer.wrap(java.security.MessageDigest.getInstance("SHA-256")
            .digest(image.url.toByteArray(Charsets.UTF_8))).long
        val page = SourcePage(identity, image.url, null, chapter.source, image.headers.takeIf { it.isNotEmpty() })
        return downloadRequest { readerImages.load(page, readerRevision(chapter.source.name)) }
    }

    /**
     * Every installed source of every ecosystem, as the UI lists them. Parsers marked `@Broken` are listed like any
     * other: [reconcileBrokenSources] switches them off when they first appear, and the user can switch one on.
     */
    fun sourceListings(): List<SourceListing> =
        registry.installed().flatMap { extension -> extension.sources.map { mihonListing(it, extension.metadata.ecosystem) } } +
            parsers.sources().map(::parserListing) +
            cloudstream.sources().map(::cloudstreamListing) +
            jsonSourceCache.map(::jsonListing)

    /**
     * Android's per-source switch (`SourceEntity.enabled`): a disabled source stays installed and keeps serving the
     * works already stored from it, it is just no longer offered for browsing, search or recommendations. The names
     * live next to the installed-extension list because they share its lifetime — uninstalling a package drops its
     * sources, and a stale name here only means "already hidden".
     */
    fun disabledSources(): Set<String> =
        (installed.snapshot()["disabled_sources"] as? SourcePreferenceValue.TextSet)?.values.orEmpty()

    /**
     * Android's `SourceLockStore`: the `source_locks` preference file, one key per source whose switch is pinned to
     * the state it had when the lock was set. Keeping the same file and key shape as the phone build means a synced
     * or restored settings file describes the same sources without a translation step.
     */
    fun lockedSources(): Set<String> = sourceLocks.snapshot()
        .filterValues { (it as? SourcePreferenceValue.Toggle)?.value == true }
        .keys

    /** Locks [name] at the state it has now, or removes its entry; the stored switch value is left untouched. */
    fun setSourceLock(name: String, locked: Boolean) {
        sourceLocks.edit(SourcePreferenceEdit(changes = mapOf(
            name to if (locked) SourcePreferenceValue.Toggle(true) else null,
        )))
    }

    /** Stores the switch state; enabling drops the name instead of keeping a growing "false" set. */
    fun setSourceEnabled(name: String, enabled: Boolean) = setSourcesEnabled(listOf(name), enabled)

    /**
     * Android's `setSourcesEnabled(ids, enabled)` for the bulk buttons: one store write for the whole batch, so a
     * "disable all in the current filter" cannot leave the list half switched when the process dies mid-way.
     * A locked source is skipped, exactly as Android's lock ignores bulk switches; only unlocking makes it writable.
     */
    fun setSourcesEnabled(names: Collection<String>, enabled: Boolean) {
        val targets = names.filterNot { it in lockedSources() }
        if (targets.isEmpty()) return
        val disabled = disabledSources().toMutableSet()
        if (enabled) disabled -= targets.toSet() else disabled += targets
        installed.edit(SourcePreferenceEdit(changes = mapOf(
            "disabled_sources" to SourcePreferenceValue.TextSet(disabled),
        )))
    }

    /**
     * Android's `source_nsfw_overrides` / `source_sfw_overrides`: the two sets the user edits from the source selection
     * bar's NSFW chip, kept in the same store as `disabled_sources` because they describe the same installed source.
     */
    fun sourceNsfwOverrides(): SourceNsfwOverrideSet = desktopSourceNsfwOverrides(installed.snapshot())

    /**
     * Android's `setSourcesNsfw(ids, isNsfw)` for the selection bar: the caller already dropped the sources whose flag
     * does not change, and both sets are written in one edit so a crash cannot leave a name in both.
     */
    fun setSourcesNsfw(names: Collection<String>, isNsfw: Boolean) {
        if (names.isEmpty()) return
        val updated = sourceNsfwOverrides().withOverride(names, isNsfw)
        installed.edit(SourcePreferenceEdit(changes = mapOf(
            KEY_SOURCE_NSFW_OVERRIDES to SourcePreferenceValue.TextSet(LinkedHashSet(updated.nsfw)),
            KEY_SOURCE_SFW_OVERRIDES to SourcePreferenceValue.TextSet(LinkedHashSet(updated.sfw)),
        )))
    }

    /**
     * Android's deduplication order for JARs that declare the same source. On Windows the named JARs are the parser
     * plugins, and the parser host reads the order when the session opens (Android rebuilds its source list at the
     * same point), so a reordered list takes effect with the next start.
     */
    fun jarPriorityOrder(): String =
        (installed.snapshot()[JAR_PRIORITY_ORDER_KEY] as? SourcePreferenceValue.Text)?.value.orEmpty()

    /** The installed parser plugin ids in the saved order; plugins the order does not name keep the default ranking. */
    fun jarPriorityNames(): List<String> =
        resolveJarPriorityOrder(parsers.installed().map { it.id }, jarPriorityOrder())

    /** Stores Android's comma separated order, which is also what a shared backup carries. */
    fun setJarPriorityOrder(names: List<String>) {
        installed.edit(SourcePreferenceEdit(changes = mapOf(
            JAR_PRIORITY_ORDER_KEY to SourcePreferenceValue.Text(names.joinToString(",")),
        )))
    }

    /**
     * The retired `show_broken_sources` switch (default off). Only [reconcileBrokenSources] reads it, once, so that the
     * people who had it on keep the broken parsers they could see.
     */
    private fun showBrokenSources(): Boolean =
        (installed.snapshot()[SHOW_BROKEN_SOURCES_KEY] as? SourcePreferenceValue.Toggle)?.value ?: false

    /**
     * Android's explicit-enable rule for parsers marked `@Broken`: such a parser is offered only after the user
     * switches it on in extension management. Each one is switched off the first time it shows up (recorded in
     * `broken_sources_seen`, so a later switch-on sticks); the first run instead keeps what the retired switch showed,
     * so nothing visible disappears and nothing hidden appears.
     */
    fun reconcileBrokenSources() {
        val broken = parsers.sources().filter { it.broken }.mapTo(LinkedHashSet()) { it.source.name }
        val stored = installed.snapshot()[SEEN_BROKEN_SOURCES_KEY] as? SourcePreferenceValue.TextSet
        val seen = stored?.values.orEmpty()
        val fresh = broken - seen
        if (fresh.isEmpty()) return
        val keepVisible = stored == null && showBrokenSources()
        val disabled = disabledSources().toMutableSet().apply { if (!keepVisible) addAll(fresh) }
        installed.edit(SourcePreferenceEdit(changes = mapOf(
            "disabled_sources" to SourcePreferenceValue.TextSet(disabled),
            SEEN_BROKEN_SOURCES_KEY to SourcePreferenceValue.TextSet(LinkedHashSet(seen + fresh)),
        )))
    }

    /**
     * Android's `extension_install_policies`: what installing a package does to the sources it brings, per kind. The
     * entries keep Android's `"<type>=<POLICY>"` text, and a kind nobody configured is absent — that is what
     * `AppSettings.getExtensionInstallPolicy` turns into [ExtensionInstallPolicy.ASK_EVERY_TIME].
     */
    fun extensionInstallPolicies(): Map<String, ExtensionInstallPolicy> =
        decodeExtensionInstallPolicies(
            (installed.snapshot()[EXTENSION_INSTALL_POLICIES_KEY] as? SourcePreferenceValue.TextSet)?.values,
        )

    /** Stores one kind's answer; the default drops its entry instead of keeping a growing "ask" set, as Android does. */
    fun setExtensionInstallPolicy(kind: DesktopInstallKind, policy: ExtensionInstallPolicy) =
        writeExtensionInstallPolicies(extensionInstallPolicies() + (kind.typeName to policy))

    /** Android's "apply to all sources" segmented row: one store write for every kind this host installs. */
    fun setAllExtensionInstallPolicies(policy: ExtensionInstallPolicy) =
        writeExtensionInstallPolicies(DesktopInstallKind.entries.associate { it.typeName to policy })

    private fun writeExtensionInstallPolicies(policies: Map<String, ExtensionInstallPolicy>) {
        installed.edit(SourcePreferenceEdit(changes = mapOf(
            EXTENSION_INSTALL_POLICIES_KEY to SourcePreferenceValue.TextSet(
                encodeExtensionInstallPolicies(policies.filterValues { it != ExtensionInstallPolicy.ASK_EVERY_TIME }),
            ),
        )))
    }

    /**
     * Android's `setSourcesEnabled(ids, enabled)` right after an install: `INSTALL_ONLY` takes the new sources out of
     * browsing, `INSTALL_AND_ENABLE` leaves them in. `null` keeps the switches the package's sources already had, which
     * is what an update wants (Android's `enableAfterInstall = null`) and what a caller that has no policy answer means.
     */
    private fun applyInstallPolicy(names: List<String>, enableSources: Boolean?) {
        if (enableSources == null || names.isEmpty()) return
        setSourcesEnabled(names, enableSources)
    }

    /**
     * Page lists of chapters opened lately. Going back to a chapter asked the source for its pages again, which is the
     * slow part of a chapter switch; page URLs of some sources expire, so an entry only lives for [PAGE_LIST_TTL_MILLIS].
     */
    private class CachedPageList(val pages: List<SourcePage>, val at: Long)
    private val pageLists = object : LinkedHashMap<Pair<Long, Long>, CachedPageList>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, Long>, CachedPageList>?) = size > 16
    }

    internal suspend fun chapterPages(contentId: Long, chapter: SourceChapter): List<SourcePage> {
        downloadStore.find(contentId, chapter)?.takeIf { it.isComplete }?.pages?.map { it.page }?.let { return it }
        val key = contentId to chapter.id
        val now = System.currentTimeMillis()
        synchronized(pageLists) { pageLists[key] }?.takeIf { now - it.at < PAGE_LIST_TTL_MILLIS }?.let { return it.pages }
        val raw = sources.getPages(chapter, null)
        // Reader and bookmark image caches must not retain ephemeral video endpoints.
        val pages = try { raw.filter { it.playbackLeaseId == null } }
        finally { releasePlaybackLeases(raw.desktopPlaybackLeaseIds()) }
        if (pages.isNotEmpty()) synchronized(pageLists) { pageLists[key] = CachedPageList(pages, now) }
        return pages
    }

    /** The page a bookmark points at, for its card in the details bookmark list; null when the page is gone. */
    internal suspend fun bookmarkImage(contentId: Long, chapter: SourceChapter,
        pageIndex: Int): DesktopReaderImage? = chapterPages(contentId, chapter).getOrNull(pageIndex)
        ?.let { readerImage(it) }

    internal suspend fun downloadPages(chapter: SourceChapter) = downloadRequest {
        val pages = sources.getPages(chapter, null)
        val transient = pages.desktopPlaybackLeaseIds()
        if (transient.isNotEmpty()) {
            // This job downloads page images, not video episodes. Do not persist short-lived proxy URLs.
            releasePlaybackLeases(transient)
            error(desktopText("error.noPages"))
        }
        pages
    }

    internal suspend fun prepareDownload(page: SourcePage, revision: String, known: SourceImageArtifact?) =
        downloadRequest { readerImages.prepareDownload(page, revision, known) }

    /**
     * Requests a site a background load could not get past Cloudflare on. Called from a user action, so the
     * interceptor solves it hidden or asks the user in the verification window, which stores the clearance.
     */
    internal suspend fun verifySite(url: String) = withContext(Dispatchers.IO) {
        platform.sharedHttpClient().newCall(okhttp3.Request.Builder().url(url).get().build()).execute().close()
    }

    private suspend fun <T> downloadRequest(block: suspend () -> T): T {
        val challenges = browserChallenges
        return if (challenges == null) block() else challenges.withRequestCancellation(block)
    }
    internal val covers = DesktopCovers(storage.paths.images, storage.preferences.open("desktop_covers")) {
        content, large ->
        try {
            downloadRequest { sources.fetchCover(content, large) }
        } catch (error: SourceRemoteException) {
            // JSON/TVBox sources have no cover operation: they only name a URL, which Android also loads directly.
            if (error.error.code == SourceErrorCode.UNSUPPORTED_OPERATION) downloadedCover(content, large) else throw error
        }
    }

    /**
     * Answers one URL through the shared client without downloading its body: null when it answered, the reason
     * otherwise. The source tester uses it for video episodes, whose "page" is a stream rather than an image, so the
     * only proof a stream works is that the host answers — the player itself would be the alternative, and a test page
     * must not start one.
     */
    internal suspend fun probeUrl(url: String, managedStream: Boolean): String? = withContext(Dispatchers.IO) {
        try {
            val request = okhttp3.Request.Builder().url(url).get().build()
            val local = managedStream && request.url.scheme == "http" && request.url.host == "127.0.0.1"
            (if (local) loopbackProbeClient else jsonClient).newCall(request).execute().use { response ->
                if (response.isSuccessful) null else "HTTP ${response.code}"
            }
        } catch (error: java.io.IOException) {
            error.message ?: error.javaClass.simpleName
        }
    }

    /** Plain GET of a cover URL into the image directory, for sources whose protocol has no cover operation. */
    private suspend fun downloadedCover(content: SourceContent, large: Boolean): SourceCoverArtifact {
        val url = (if (large) content.largeCoverUrl ?: content.coverUrl else content.coverUrl)
            ?.takeIf(String::isNotBlank) ?: throw SourceInvalidArgumentException()

        val (bytes, type) = withContext(Dispatchers.IO) {
            val request = okhttp3.Request.Builder().url(url).get().build()
            jsonClient.newCall(request).execute().use { response ->

                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Cover response has no body")
                val mime = body.contentType()?.toString()?.substringBefore(';')
                    ?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                body.bytes() to mime
            }
        }

        currentCoroutineContext().ensureActive()
        val sha256 = imageKey(bytes)
        val relativePath = "$sha256.img"
        val target = storage.paths.images.resolve(relativePath)
        withContext(Dispatchers.IO) {
            if (!java.nio.file.Files.isRegularFile(target) ||
                java.nio.file.Files.size(target) != bytes.size.toLong()
            ) {
                java.nio.file.Files.createDirectories(target.parent)
                java.nio.file.Files.write(target, bytes)
            }
        }

        return SourceCoverArtifact(content.source, content.id, relativePath, sha256, bytes.size.toLong(), type)
    }
    internal val browser = MihonDesktopPlatform.defaultBridgeExecutable()?.let {
        DesktopBrowser(it, storage.paths.root.resolve("compat/browser-debug"), platform::cookieBridge)
    }

    /**
     * Imports a Mihon extension or a parser plugin; the jar's own contents tell which.
     *
     * [enableSources] is Android's install policy answer for the sources this package brings (see
     * [extensionInstallPolicies]); a picked file always installs, so a caller that asks the user first passes the
     * answer and never [org.skepsun.kototoro.extensions.install.ExtensionInstallPolicy.ASK_EVERY_TIME] itself.
     */
    suspend fun importJar(
        path: Path,
        enableSources: Boolean? = null,
        progress: DesktopInstallProgress? = null,
    ): InstalledExtension = withContext(Dispatchers.IO) {
        when (DesktopExtensionFiles.kind(path)) {
            // Mihon manga, Tsundoku novels and Aniyomi anime share the jar/APK pipeline; the manifest names the runtime.
            DesktopExtensionKind.MIHON, DesktopExtensionKind.ANIYOMI ->
                installManaged(repositories.import(path), enableSources, progress)
            DesktopExtensionKind.PARSER -> installParser(repositories.importParserPlugin(path), enableSources, progress)
            DesktopExtensionKind.CLOUDSTREAM ->
                installCloudstream(repositories.importCloudstreamPlugin(path), enableSources, progress)
        }
    }

    /**
     * Installs a package copy another device put in Google Drive. The record names a parser or Cloudstream plugin,
     * because [path] is a temporary file; everything else identifies itself by its manifest.
     */
    internal suspend fun installSynced(
        extension: org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage,
        path: Path,
    ): InstalledExtension = when (extension.kind.lowercase()) {
        "jar" -> installParser(repositories.importParserPlugin(path,
            DesktopExtensionFiles.parserPluginId("${extension.packageId}.jar"))
            .copy(versionCode = extension.versionCode?.takeIf { it > 0 }), enableSources = null)
        "cloudstream" -> installCloudstream(repositories.importCloudstreamPlugin(path, extension.packageId),
            enableSources = null)
        else -> installManaged(repositories.import(path), enableSources = null)
    }

    /** [enableSources]: `true` keeps the imported sources switchable, `false` adds them to `disabled_sources`. */
    internal suspend fun installExtension(
        catalog: DesktopRepositoryCatalog,
        extension: ExtensionStoreIndex.Extension,
        enableSources: Boolean? = null,
        progress: DesktopInstallProgress? = null,
    ): InstalledExtension = if (catalog.isParserPlugin(extension)) {
        installParser(repositories.downloadParserPlugin(catalog, extension, progress), enableSources, progress)
    } else if (catalog.isCloudstreamPlugin(extension)) {
        installCloudstream(
            repositories.downloadCloudstreamPlugin(extension.resources.apkUrl, extension.packageName, progress),
            enableSources, progress,
        )
    } else {
        installManaged(repositories.download(catalog, extension, progress), enableSources, progress)
    }

    private suspend fun installManaged(
        managed: DesktopManagedJar,
        enableSources: Boolean?,
        progress: DesktopInstallProgress? = null,
    ): InstalledExtension =
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            context.ensureActive()
            progress?.invoke(DesktopInstallPhase.INSTALLING, 0, -1)
            val local = registry.installed().firstOrNull { it.metadata.packageName == managed.identity.packageName }
            require(local == null || local.metadata.versionCode <= managed.identity.versionCode) { desktopText("error.olderExtension") }
            val extension = registry.replace(managed.path, managed.identity) {
                context.ensureActive()
                val jar = SourceHostJar(managed.path.toString(), managed.identity)
                persistRepositoryPreference(installed, managed.identity.packageName,
                    SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(jar)))
            }
            val listings = extension.sources.map { mihonListing(it, extension.metadata.ecosystem) }
            applyInstallPolicy(listings.map { it.source.name }, enableSources)
            InstalledExtension(extension.metadata.displayName, listings)
        }

    private suspend fun installParser(
        managed: DesktopManagedParserPlugin,
        enableSources: Boolean?,
        progress: DesktopInstallProgress? = null,
    ): InstalledExtension =
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            context.ensureActive()
            progress?.invoke(DesktopInstallPhase.INSTALLING, 0, -1)
            val plugin = parsers.replace(managed.path, managed.id, managed.sha256) {
                context.ensureActive()
                val record = DesktopParserRecord(managed.id, managed.path.toString(), managed.sha256, managed.versionCode)
                persistRepositoryPreference(installed, PARSER_KEY_PREFIX + managed.id,
                    SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(record)))
            }
            val listings = plugin.sources.map(::parserListing)
            applyInstallPolicy(listings.map { it.source.name }, enableSources)
            // After the policy, so "install and enable" does not switch on a parser marked broken.
            reconcileBrokenSources()
            InstalledExtension(desktopText("extensions.installedSummary", plugin.id, plugin.sources.size), listings)
        }

    /** Loads the plugin, then records it; a plugin whose record cannot be written is unloaded again. */
    internal suspend fun installCloudstream(
        managed: DesktopManagedCloudstreamPlugin,
        enableSources: Boolean?,
        progress: DesktopInstallProgress? = null,
    ): InstalledExtension =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            progress?.invoke(DesktopInstallPhase.INSTALLING, 0, -1)
            val plugin = cloudstream.load(managed.path, managed.id, managed.sha256)
            try {
                val record = DesktopCloudstreamRecord(managed.id, managed.path.toString(), managed.sha256)
                persistRepositoryPreference(installed, CLOUDSTREAM_KEY_PREFIX + managed.id,
                    SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(record)))
            } catch (error: Throwable) {
                cloudstream.unload(managed.id)
                throw error
            }
            val listings = plugin.sources.map(::cloudstreamListing)
            applyInstallPolicy(listings.map { it.source.name }, enableSources)
            InstalledExtension(desktopText("extensions.installedSummary", plugin.manifest.name ?: plugin.id, plugin.sources.size),
                listings)
        }

    /** Every installed extension and parser plugin, as the extension manager lists them. */
    fun installedEntries(): List<DesktopInstalledEntry> =
        registry.installed().map { extension ->
            val metadata = extension.metadata
            DesktopInstalledEntry(DesktopInstalledKind.EXTENSION, metadata.packageName, metadata.displayName,
                metadata.ecosystem, metadata.versionName, metadata.versionCode, extension.sources.size,
                extension.sources.map { it.source.name })
        } + parsers.installed().let { plugins ->
            val versions = parserVersions()
            plugins.map { plugin -> plugin to versions[plugin.id] }
        }.map { (plugin, versionCode) ->
            DesktopInstalledEntry(DesktopInstalledKind.PARSER, plugin.id, plugin.id,
                plugin.sources.firstOrNull()?.let { parserListing(it).ecosystem } ?: SourceEcosystem.KOTOTORO,
                versionCode?.let { "v$it" } ?: plugin.metadata.sha256.take(8), versionCode, plugin.sources.size,
                plugin.sources.map { it.source.name })
        } + cloudstream.installed().map { plugin ->
            DesktopInstalledEntry(DesktopInstalledKind.CLOUDSTREAM, plugin.id, plugin.manifest.name ?: plugin.id,
                SourceEcosystem.CLOUDSTREAM, "v${plugin.manifest.version}", plugin.manifest.version.toLong(),
                plugin.sources.size, plugin.sources.map { cloudstreamListing(it).source.name })
        }

    /**
     * Removes an extension: its install record first (so a crash never resurrects half of it), then its sources;
     * calls already running finish on the retiring loader. Unreferenced artifacts are deleted afterwards.
     */
    suspend fun uninstall(entry: DesktopInstalledEntry) = withContext(Dispatchers.IO) {
        val key = when (entry.kind) {
            DesktopInstalledKind.PARSER -> PARSER_KEY_PREFIX + entry.id
            DesktopInstalledKind.CLOUDSTREAM -> CLOUDSTREAM_KEY_PREFIX + entry.id
            DesktopInstalledKind.EXTENSION -> entry.id
        }
        require(key in installed.snapshot()) { desktopText("error.extensionRecordMissing") }
        if (!installed.edit(SourcePreferenceEdit(changes = mapOf(key to null)))) throw IOException(desktopText("error.extensionRecordDelete"))
        val unloaded = when (entry.kind) {
            DesktopInstalledKind.PARSER -> parsers.unload(entry.id)
            DesktopInstalledKind.CLOUDSTREAM -> cloudstream.unload(entry.id)
            DesktopInstalledKind.EXTENSION -> registry.unload(entry.id)
        }
        check(unloaded) { desktopText("error.extensionNotLoaded") }
        pruneDisabledSources()
        cleanupArtifacts()
    }

    /**
     * Forgets switch entries whose source is gone with the package, so the set cannot grow across reinstalls. The seen
     * broken parsers go with them: a reinstalled broken parser starts switched off again instead of enabled.
     */
    private fun pruneDisabledSources() {
        val known = sourceListings().mapTo(mutableSetOf()) { it.source.name }
        val snapshot = installed.snapshot()
        val disabled = disabledSources()
        val kept = disabled.filterTo(mutableSetOf()) { it in known }
        val seen = (snapshot[SEEN_BROKEN_SOURCES_KEY] as? SourcePreferenceValue.TextSet)?.values
        val keptSeen = seen?.filterTo(LinkedHashSet()) { it in known }
        if (kept.size == disabled.size && keptSeen?.size == seen?.size) return
        installed.edit(SourcePreferenceEdit(changes = buildMap {
            put("disabled_sources", SourcePreferenceValue.TextSet(kept))
            if (keptSeen != null) put(SEEN_BROKEN_SOURCES_KEY, SourcePreferenceValue.TextSet(keptSeen))
        }))
    }

    /** Artifacts of earlier versions and removed extensions; the files records still point at are kept. */
    fun cleanupArtifacts(): Int {
        val referenced = installed.snapshot().mapNotNull { (key, value) ->
            val text = (value as? SourcePreferenceValue.Text)?.value ?: return@mapNotNull null
            runCatching {
                if (key.startsWith(PARSER_KEY_PREFIX)) Path.of(SourceProtocolJson.decodeFromString<DesktopParserRecord>(text).path)
                else if (key.startsWith(CLOUDSTREAM_KEY_PREFIX)) {
                    Path.of(SourceProtocolJson.decodeFromString<DesktopCloudstreamRecord>(text).path)
                } else Path.of(SourceProtocolJson.decodeFromString<SourceHostJar>(text).path)
            }.getOrNull()
        }.toSet()
        return repositories.cleanupArtifacts(referenced)
    }

    /**
     * Newer versions of installed extensions in the saved repositories (the highest offered wins). Repositories that
     * cannot be read are reported, not fatal.
     */
    suspend fun checkUpdates(): DesktopUpdateCheck {
        val installedVersions = installedVersions()
        val updates = linkedMapOf<String, DesktopExtensionUpdate>()
        val failures = mutableListOf<String>()
        val saved = repositories.saved()
        // The refresh started from this list: a repository deleted before its turn must not be written back.
        val savedAtStart = saved.mapTo(HashSet()) { it.indexUrl }
        for (repository in saved) {
            val catalog = try { repositories.fetch(repository.indexUrl, savedAtStart) } catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (error: Exception) { failures += "${repository.name}：${error.message ?: error.javaClass.simpleName}"; continue }
            for (extension in catalog.extensions) {
                val current = installedVersions[extension.packageName] ?: continue
                if (extension.versionCode <= current) continue
                val known = updates[extension.packageName]
                if (known == null || known.extension.versionCode < extension.versionCode) {
                    updates[extension.packageName] = DesktopExtensionUpdate(catalog, extension, current)
                }
            }
        }
        return DesktopUpdateCheck(updates.values.toList(), failures)
    }

    internal suspend fun applyUpdate(
        update: DesktopExtensionUpdate,
        progress: DesktopInstallProgress? = null,
    ) = installExtension(update.catalog, update.extension, progress = progress)

    /** Installed versions by package name (Cloudstream: plugin id and manifest version), for repository listings. */
    fun installedVersions(): Map<String, Long> =
        registry.installed().associate { it.metadata.packageName to it.metadata.versionCode } +
            cloudstream.installed().associate { it.id to it.manifest.version.toLong() } +
            // A parser plugin without a recorded version (file import, older record) counts as 0: the repository's
            // build is offered as an update instead of the row claiming the listed version is installed.
            parserVersions().let { versions -> parsers.installed().associate { it.id to (versions[it.id] ?: 0L) } }

    /** Recorded repository versions of the installed parser plugins, by plugin id. */
    private fun parserVersions(): Map<String, Long> = installed.snapshot().mapNotNull { (key, value) ->
        if (!key.startsWith(PARSER_KEY_PREFIX)) return@mapNotNull null
        val text = (value as? SourcePreferenceValue.Text)?.value ?: return@mapNotNull null
        runCatching { SourceProtocolJson.decodeFromString<DesktopParserRecord>(text) }.getOrNull()
            ?.let { record -> record.versionCode?.let { record.id to it } }
    }.toMap()

    private fun restoreJars() {
        for ((key, value) in installed.snapshot()) {
            // The same store also holds plain bookkeeping keys (source switches, update flags), not just JAR records.
            val text = (value as? SourcePreferenceValue.Text)?.value ?: continue
            try {
                if (key.startsWith(PARSER_KEY_PREFIX)) {
                    val record = SourceProtocolJson.decodeFromString<DesktopParserRecord>(text)
                    parsers.load(Path.of(record.path), record.id, record.sha256)
                } else if (key.startsWith(CLOUDSTREAM_KEY_PREFIX)) {
                    val record = SourceProtocolJson.decodeFromString<DesktopCloudstreamRecord>(text)
                    cloudstream.load(Path.of(record.path), record.id, record.sha256)
                } else {
                    val jar = SourceProtocolJson.decodeFromString<SourceHostJar>(text)
                    registry.load(Path.of(jar.path), jar.identity)
                }
            } catch (error: Exception) {
                startupErrors += desktopText("error.extensionRestoreFailed", error.message ?: error.javaClass.simpleName)
            }
        }
    }

    override fun close() {
        var failure: Throwable? = null
        for (owner in listOfNotNull(scores, favicons, covers, browser, repositories, parsers, cloudstream,
            playbackResources, aniyomiRuntime, registry, platform, storage)) {
            try { owner.close() } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    companion object {
        suspend fun open(root: Path): DesktopSession {
            var created: DesktopSession? = null
            try {
                return withContext(Dispatchers.IO) { openOnIo(root).also { created = it } }
            } catch (error: Throwable) {
                withContext(NonCancellable + Dispatchers.IO) {
                    try { created?.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                }
                throw error
            }
        }

        private suspend fun openOnIo(root: Path): DesktopSession {
            // The runtime reports catalog keys with English fallbacks; from here they follow the interface language.
            org.skepsun.kototoro.desktop.runtime.DesktopRuntimeStrings.install(DesktopStrings::localized)
            // The browser-verification failures of the compatibility layer follow the interface language too.
            org.skepsun.kototoro.desktop.compat.DesktopChallengeMessages.install(DesktopStrings::localized)
            val storage = DesktopRuntime.open(root)
            // Android installs its crash writer before the UI starts; here the data root is only known once storage is
            // open, so the reports of a failed source or renderer land in `<root>/logs/crash_logs` from this point on.
            org.skepsun.kototoro.desktop.runtime.DesktopCrashLogs
                .of(storage.paths, DesktopAppVersion.load().versionName)
                .install()
            // The proxy the settings page edits becomes the SDK client's route before any source is constructed.
            val network = storage.preferences.open("desktop_network")
            val proxy = org.skepsun.kototoro.desktop.runtime.DesktopProxy(network)
            val githubMirror = org.skepsun.kototoro.desktop.runtime.DesktopGitHubMirror(network)
            val platform = MihonDesktopPlatform(storage.paths.root.resolve("compat"), enableBrowserChallenges = true,
                proxySelector = proxy.selector, proxyAuthenticator = proxy.authenticator)
            var registry: MihonJarRegistry? = null
            var parsers: ParserPluginRegistry? = null
            try {
                registry = MihonJarRegistry(platform.initialize(storage.preferences))
                // Parser plugins reuse the platform's HTTP client: one cookie store and challenge flow for all ecosystems.
                val parserPlatform = DesktopParserPlatform(platform.sharedHttpClient(), storage.preferences)
                // Android's JAR priority decides which of two plugins declaring the same source serves it; read it
                // before the registry resolves anything, like Android builds its extensions list with it.
                val jarPriorityOrder = (storage.preferences.open("desktop_extensions").snapshot()[JAR_PRIORITY_ORDER_KEY]
                    as? SourcePreferenceValue.Text)?.value.orEmpty()
                parsers = ParserPluginRegistry(parserPlatform, priority = parserPluginPriority(jarPriorityOrder))
                return DesktopSession(storage, platform, registry, parserPlatform, parsers, proxy, githubMirror).also {
                    it.restoreJars()
                    it.reconcileBrokenSources()
                    // Superseded and removed versions are deleted once nothing has them open.
                    runCatching { it.cleanupArtifacts() }
                }
            } catch (error: Throwable) {
                for (owner in listOfNotNull(parsers, registry, platform, storage)) {
                    try { owner.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                }
                throw error
            }
        }

    }
}

enum class DesktopInstalledKind { EXTENSION, PARSER, CLOUDSTREAM }

/**
 * One installed extension (Mihon / Tsundoku / Aniyomi) or parser plugin, for the extension manager.
 * [sourceNames] is what Android's package header expands into: the sources this package declares, in its own order.
 */
data class DesktopInstalledEntry(
    val kind: DesktopInstalledKind,
    val id: String,
    val label: String,
    val ecosystem: SourceEcosystem,
    val version: String,
    val versionCode: Long?,
    val sources: Int,
    val sourceNames: List<String> = emptyList(),
)

data class DesktopExtensionUpdate(
    val catalog: DesktopRepositoryCatalog,
    val extension: ExtensionStoreIndex.Extension,
    val installedVersion: Long,
)

data class DesktopUpdateCheck(val updates: List<DesktopExtensionUpdate>, val failures: List<String>)

/** What an import or install produced: a label for messages and the sources it added, ready to select. */
class InstalledExtension(val label: String, val sources: List<SourceListing>)

private const val PAGE_LIST_TTL_MILLIS = 10 * 60 * 1000L
private const val PARSER_KEY_PREFIX = "parser:"
private const val CLOUDSTREAM_KEY_PREFIX = "cloudstream:"
/** The same plain-HTTP target Android's proxy page tests against. */
private const val PROXY_TEST_URL = "http://neverssl.com"

private fun cloudstreamListing(source: org.skepsun.kototoro.cloudstream.model.CloudstreamSource) =
    SourceListing(CloudstreamSourceRuntime.sourceRef(source), source.displayName, SourceEcosystem.CLOUDSTREAM, supportsLatest = false)

private fun jsonSourceRef(source: org.skepsun.kototoro.desktop.runtime.DesktopJsonSource) = SourceRef(
    source.id, "",
    if (DesktopLegadoSourceRuntime.owns(source.id)) "NOVEL" else org.skepsun.kototoro.tvbox.MacCmsSourceRuntime.CONTENT_TYPE,
)

private fun jsonListing(source: org.skepsun.kototoro.desktop.runtime.DesktopJsonSource) = SourceListing(
    jsonSourceRef(source), source.name,
    if (DesktopLegadoSourceRuntime.owns(source.id)) SourceEcosystem.LEGADO else SourceEcosystem.TVBOX,
    supportsLatest = false,
    // Android's TVBox/JSON sources carry their own icon; the site address answers when the document had none.
    iconUrl = source.iconUrl?.takeIf(String::isNotBlank),
    siteUrl = source.api?.takeIf(String::isNotBlank),
)

private fun mihonListing(source: MihonSourceDescriptor, ecosystem: SourceEcosystem) =
    SourceListing(source.source, source.displayName, ecosystem, source.supportsLatest, source.sourceId)

private fun parserListing(info: ParserSourceInfo) = SourceListing(
    info.source,
    // Android's `ContentSource.title`: `"$baseTitle (${getString(source_broken)})"` for a `@Broken` parser.
    if (info.broken) "${info.title} (${AndroidStrings[SOURCE_BROKEN_STRING]})" else info.title,
    when (info.architecture) {
        ParserPluginArchitecture.KOTOTORO -> SourceEcosystem.KOTOTORO
        ParserPluginArchitecture.KOTATSU -> SourceEcosystem.KOTATSU
        ParserPluginArchitecture.TSUKI -> SourceEcosystem.UMA
    },
    supportsLatest = true,
)

/** Android's `R.string.source_broken`. */
private const val SOURCE_BROKEN_STRING = "source_broken"
