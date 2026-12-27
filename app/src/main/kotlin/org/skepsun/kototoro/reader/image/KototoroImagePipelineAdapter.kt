package org.skepsun.kototoro.reader.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Animatable
import android.net.Uri
import android.os.Build
import android.os.Trace
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.ImageLoader
import coil3.asDrawable
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.request.allowConversionToBitmap
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.request.transformations
import coil3.size.Size
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.image.AvifAnimatedDrawable
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.PrefetchReadiness
import org.skepsun.kototoro.reader.core.ReaderCameraSnapshot
import org.skepsun.kototoro.reader.core.ReaderResourceWindow
import org.skepsun.kototoro.reader.core.ReaderScene
import org.skepsun.kototoro.reader.domain.ReaderPhaseTrace
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImagePipeline
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImageState
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderPageTransformation
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Production adapter bridging the decoupled [ReaderImagePipeline] contract
 * to Kototoro's existing, stable [ComposeReaderImagePipeline] and Coil3 [ImageLoader].
 *
 * Conforms to ADR 0002 Constraint 2 & 4:
 * 1. ImagePipeline owns resource scheduling and caching.
 * 2. Emits polymorphic [ReaderImageAsset] handles without forcing premature in-memory Bitmap copies.
 */
class KototoroImagePipelineAdapter(
    private val context: Context,
    private val composePipeline: ComposeReaderImagePipeline,
    private val imageLoader: ImageLoader,
    private val scope: CoroutineScope,
    private val isCropEnabled: Boolean = false,
    private val bitmapConfig: Bitmap.Config = Bitmap.Config.ARGB_8888,
    private val isReaderOptimizationEnabled: Boolean = false,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    regionDecoderFactory: RegionDecoderFactory? = null,
    private val decodePlanner: DecodePlanner = DecodePlanner(),
    tileManager: ReaderTileManager? = null,
    private val viewportSizeProvider: () -> IntSize = { IntSize(1080, 2400) },
    private val pageLookup: (PageId) -> ReaderPage? = { null },
) : ReaderImagePipeline {

    private val cachedAssets = ConcurrentHashMap<PageId, ReaderImageAsset>()
    private val inFlightLoads = ConcurrentHashMap<PageId, Deferred<ReaderImageAsset?>>()
    private val inFlightSourceLoads = ConcurrentHashMap<PageId, Job>()
    private val regionSources = ConcurrentHashMap<PageId, RegionDecodeSource>()
    /** Ids that own tiles and a region source, per page. A reload has its own id until the old tiles are released. */
    private val tileOwners = ConcurrentHashMap<PageId, Set<PageId>>()

    /** Key of the page version whose load was last started. A page without an entry counts as its first load. */
    private val requestedVersions = ConcurrentHashMap<PageId, Long>()

    /** Source file of the presented asset, so a reload that resolves to the same file does not decode it again. */
    private val presentedSources = ConcurrentHashMap<PageId, String>()

    /** Last regions requested for a tiled page: what a replacement has to cover before it is shown. */
    private val lastTileRegions = ConcurrentHashMap<PageId, Pair<IntRect, IntRect?>>()

    @Volatile
    private var currentWindow: ReaderResourceWindow? = null
    private val decodeAdmissionLock = Any()
    private val inFlightDecodeReservations = IdentityHashMap<Any, Long>()

    @Volatile
    private var tileManagerInitialized: Boolean = tileManager != null

    val actualRegionDecoderFactory: RegionDecoderFactory? by lazy {
        regionDecoderFactory ?: runCatching {
            AndroidRegionDecoderFactory(context, ioDispatcher, preferredBitmapConfig = bitmapConfig)
        }.getOrNull()
    }

    val actualTileManager: ReaderTileManager by lazy {
        tileManagerInitialized = true
        tileManager ?: ReaderTileManager(
            // TileMemoryBudget.DEFAULT_MAX_BYTES is the default on purpose: see the sizing note in
            // docs/architecture/renderer-engine-review-2026-12.md (H3) for why a heap-derived cap was
            // written and then withdrawn instead of shipped.
            scope = scope,
            decodeDispatcher = ioDispatcher,
            sourceFactory = { id -> regionSources[id] },
            costOf = { payload ->
                when (payload) {
                    is Bitmap -> payload.allocationByteCount.toLong()
                    else -> 0L
                }
            },
            payloadReleaser = { payload ->
                if (payload is Bitmap && !payload.isRecycled) {
                    payload.recycle()
                }
            },
        )
    }

    val tileStore: TileStore get() = actualTileManager

    override fun requestTiles(pageId: PageId, visibleRegion: IntRect, lookaheadRegion: IntRect?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()) {
            Trace.setCounter("Reader.CachedAssetCount", cachedAssets.size.toLong())
            Trace.setCounter("Reader.RegionSourceCount", regionSources.size.toLong())
        }
        val asset = cachedAssets[pageId] as? ReaderImageAsset.Tiled ?: return
        lastTileRegions[pageId] = visibleRegion to lookaheadRegion
        actualTileManager.requestTiles(asset.base.grid, visibleRegion, lookaheadRegion)
        asset.target?.let { target ->
            actualTileManager.requestTiles(target.grid, visibleRegion, lookaheadRegion)
        }
    }

    @Volatile
    private var desiredReadiness: Map<PageId, PrefetchReadiness>? = null

    @Volatile
    private var decodeCamera = ReaderDecodeCamera(1f)

    /**
     * Limits reported by the renderer that will draw these bitmaps.
     *
     * The policy ceiling is only an upper bound: without this the planner assumes it on every device,
     * which is optimistic on hardware whose texture limit is lower. The host reports the real value
     * from the canvas it draws into.
     */
    @Volatile
    private var rendererCapabilities: RendererCapabilities = RendererCapabilities.Unknown

    fun setRendererCapabilities(capabilities: RendererCapabilities) {
        rendererCapabilities = capabilities
    }

    /**
     * Largest bitmap a decode may allocate, taken from the same source of truth [DecodePlanner]
     * validated the plan against: the renderer's measured limits, or the policy's safety limit while
     * the renderer has not reported them. It exists because the loader has a ceiling of its own
     * (Coil: 4096x4096) and silently applies it *on top of* the requested size.
     */
    private val rendererBitmapLimitPx: IntSize
        get() = rendererCapabilities.effectiveLimits(
            safetyLimitPx = decodePlanner.tilePolicy.safetyDimensionLimitPx,
            fallbackDefaultPx = decodePlanner.tilePolicy.safetyDimensionLimitPx,
        )

    /** Last zoom target width requested per page, so a repeated settle is not decoded again. */
    private val zoomReacquireTargets = ConcurrentHashMap<PageId, Int>()
    private val mutableAssets = MutableStateFlow<Map<PageId, ReaderImageAsset>>(emptyMap())
    override val assets = mutableAssets.asStateFlow()
    private val mutableLoadStates = MutableStateFlow<Map<PageId, ReaderImageLoadState>>(emptyMap())
    override val loadStates = mutableLoadStates.asStateFlow()

    /**
     * Sums currently resident presentation bitmap bytes, the shared tile ledger (counted once),
     * and active in-flight decode reservations. Must be called under [decodeAdmissionLock].
     *
     * Intentionally includes any existing bitmap for a page being replaced because the old bitmap
     * stays live in memory until [storeAsset] swaps it out.
     */
    private fun estimateResidentWorkingSetBytesLocked(): Long {
        // Fallback when allocationByteCount is unavailable (e.g. unit-test mocks or Animated assets):
        // stay conservative at 4 bytes/pixel because Coil does not guarantee 2 bpp on RGB_565 requests.
        val fallbackBpp = 4L
        var total = 0L
        for ((_, asset) in cachedAssets) {
            total += when (asset) {
                is ReaderImageAsset.ComposeImage -> {
                    val allocBytes = runCatching { asset.imageBitmap.asAndroidBitmap().allocationByteCount.toLong() }
                        .getOrDefault(0L)
                    if (allocBytes > 0L) {
                        allocBytes
                    } else {
                        asset.imageBitmap.width.toLong() * asset.imageBitmap.height.toLong() * fallbackBpp
                    }
                }
                is ReaderImageAsset.AndroidBitmap -> {
                    val allocBytes = runCatching { asset.bitmap.allocationByteCount.toLong() }.getOrDefault(0L)
                    if (allocBytes > 0L) {
                        allocBytes
                    } else {
                        asset.bitmap.width.toLong() * asset.bitmap.height.toLong() * fallbackBpp
                    }
                }
                is ReaderImageAsset.Preview -> {
                    val allocBytes = runCatching { asset.imageBitmap.asAndroidBitmap().allocationByteCount.toLong() }
                        .getOrDefault(0L)
                    if (allocBytes > 0L) {
                        allocBytes
                    } else {
                        asset.imageBitmap.width.toLong() * asset.imageBitmap.height.toLong() * fallbackBpp
                    }
                }
                is ReaderImageAsset.Animated -> {
                    asset.width.toLong() * asset.height.toLong() * fallbackBpp
                }
                // Tiled assets share one budget ledger in actualTileManager; charged once below.
                is ReaderImageAsset.Tiled,
                is ReaderImageAsset.Encoded,
                -> 0L
            }
        }
        if (tileManagerInitialized) {
            total += runCatching { actualTileManager.budget.residentBytes }.getOrDefault(0L).coerceAtLeast(0L)
        }
        for (reserved in inFlightDecodeReservations.values) {
            total += reserved
        }
        return total
    }

    private fun updateAssets(transform: (Map<PageId, ReaderImageAsset>) -> Map<PageId, ReaderImageAsset>) {
        val updated = mutableAssets.updateAndGet(transform)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()) {
            Trace.setCounter("Reader.ActivePresentationAssets", updated.size.toLong())
        }
    }

    private fun setLoadState(pageId: PageId, state: ReaderImageLoadState) {
        val updated = mutableLoadStates.updateAndGet { it + (pageId to state) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()) {
            // How many pages the pipeline is telling the reader to show a spinner for. A turn over an
            // already-decoded page must not move this counter; it exists because that regression was
            // invisible in frame timings and could only be seen in the UI.
            Trace.setCounter("Reader.LoadingPages", updated.values.count { it is ReaderImageLoadState.Loading }.toLong())
        }
    }

    private fun publishPreview(pageId: PageId, previewUrl: String) {
        val existing = cachedAssets[pageId]
        if (existing?.isAuthoritativePresentation == true) return

        scope.launch(ioDispatcher) {
            try {
                val req = ImageRequest.Builder(context)
                    .data(previewUrl)
                    .build()
                val res = imageLoader.execute(req)
                if (res is SuccessResult) {
                    val previewBmp = res.image.toBitmap()
                    synchronized(cachedAssets) {
                        val current = cachedAssets[pageId]
                        if (current?.isAuthoritativePresentation == true) return@launch
                        val asset = ReaderImageAsset.Preview(pageId, previewBmp.asImageBitmap())
                        cachedAssets[pageId] = asset
                        updateAssets { it + (pageId to asset) }
                    }
                }
            } catch (_: Throwable) {
                // Non-fatal preview failure; original load proceeds
            }
        }
    }

    /**
     * Stores an asset in the pipeline cache. Presentation assets can be staged without publishing
     * them to the renderer; the scene host uses that to apply the decoded dimensions first and
     * publish the bitmap only after the scene geometry is coherent.
     */
    private fun storeAsset(
        pageId: PageId,
        asset: ReaderImageAsset,
        publishPresentation: Boolean = true,
    ): Boolean = synchronized(cachedAssets) {
        val readinessMap = desiredReadiness
        if (readinessMap != null) {
            val targetReadiness = readinessMap[pageId] ?: return@synchronized false
            if (asset !is ReaderImageAsset.Encoded && targetReadiness != PrefetchReadiness.PRESENTATION_READY) {
                return@synchronized false
            }
        }
        val existing = cachedAssets[pageId]
        if (existing?.isAuthoritativePresentation == true && !asset.isAuthoritativePresentation) {
            return@synchronized false
        }
        cachedAssets[pageId] = asset
        if (existing !== asset) releaseAnimation(existing)
        if (asset !is ReaderImageAsset.Encoded && publishPresentation) {
            publishStoredPresentation(pageId, asset)
        }
        true
    }

    /** Presentation ownership ends at eviction, replacement, or disposal of the scene host. */
    private fun releaseAnimation(asset: ReaderImageAsset?) {
        val drawable = (asset as? ReaderImageAsset.Animated)?.drawable ?: return
        if (drawable is AvifAnimatedDrawable) drawable.release() else (drawable as? Animatable)?.stop()
        drawable.callback = null
    }

    fun close() = synchronized(cachedAssets) {
        desiredReadiness = emptyMap()
        onAssetLoaded = null
        evictOutside(emptySet())
    }

    /** Publishes a staged presentation asset if the resource window still owns it. */
    private fun publishStoredPresentation(pageId: PageId, asset: ReaderImageAsset) {
        if (!asset.isAuthoritativePresentation || cachedAssets[pageId] !== asset) return
        updateAssets { it + (pageId to asset) }
        setLoadState(pageId, ReaderImageLoadState.Ready)
        releaseReplacedTiles(pageId, asset)
    }

    /** Key of the page's current version. Pages the host does not know keep their scene id. */
    private fun versionOf(pageId: PageId): Long =
        pageLookup(pageId)?.takeIf { it.reloadNonce != 0L }?.readerKey ?: pageId.value

    /** Whether the host replaced the page since the load behind its current asset, failure or request was started. */
    private fun isOutdated(pageId: PageId): Boolean =
        !syntheticAssets.containsKey(pageId) && (requestedVersions[pageId] ?: pageId.value) != versionOf(pageId)

    /**
     * Reloads pages whose version changed under an unchanged id, visible pages first. What is on screen stays there
     * until its replacement is decoded; requests and failures of the old version are dropped.
     */
    fun reloadChangedPages() {
        val window = currentWindow ?: return
        val outdated = window.requests.mapTo(LinkedHashSet()) { it.pageId }.filter(::isOutdated)
        if (outdated.isEmpty()) return
        for (pageId in outdated) {
            inFlightLoads.remove(pageId)?.cancel()
            inFlightSourceLoads.remove(pageId)?.cancel()
            synchronized(cachedAssets) {
                val current = cachedAssets[pageId]
                if (current is ReaderImageAsset.Encoded) cachedAssets.remove(pageId)
                if (current?.isAuthoritativePresentation != true) mutableLoadStates.update { it - pageId }
            }
        }
        processRequests(window)
    }

    /** Releases tiles of earlier versions, after the frames that may still draw them. */
    private fun releaseReplacedTiles(pageId: PageId, asset: ReaderImageAsset) {
        val kept = (asset as? ReaderImageAsset.Tiled)?.grid?.pageId
        if (tileOwners[pageId].orEmpty().none { it != kept }) return
        scope.launch {
            delay(REPLACED_TILES_RELEASE_DELAY_MS)
            // The page may have been replaced or evicted again meanwhile.
            if (cachedAssets[pageId] === asset) releaseTileOwners(pageId) { it != kept }
        }
    }

    private fun releaseTileOwners(pageId: PageId, predicate: (PageId) -> Boolean = { true }) {
        val released = ArrayList<PageId>()
        tileOwners.computeIfPresent(pageId) { _, owners ->
            released += owners.filter(predicate)
            (owners - released.toSet()).takeIf { it.isNotEmpty() }
        }
        for (owner in released) {
            actualTileManager.releasePage(owner)
            regionSources.remove(owner)
        }
    }

    /** Waits until [asset] can cover what the page it replaces shows, so the swap has no blank or blurred frame. */
    private suspend fun awaitReplacementTiles(replaced: ReaderImageAsset, asset: ReaderImageAsset.Tiled) {
        val needed = HashSet<TileKey>()
        asset.overviewKey?.let(needed::add)
        val regions = lastTileRegions[asset.pageId]
        if (regions != null && replaced is ReaderImageAsset.Tiled && replaced.grid.pageSize == asset.grid.pageSize) {
            actualTileManager.requestTiles(asset.grid, regions.first, regions.second)
            asset.grid.tilesIntersecting(regions.first).mapTo(needed) { it.key }
        }
        withTimeoutOrNull(REPLACEMENT_TILES_TIMEOUT_MS) {
            actualTileManager.tiles.first { tiles -> needed.all(tiles::containsKey) }
        }
    }

    /** Identifies the content behind [uri]; a rendered page may be written again to the same file. */
    private fun sourceStamp(uri: Uri): String {
        val value = uri.toString()
        val file = value.takeIf { it.startsWith("file:") }
            ?.let { runCatching { File(java.net.URI(it).path) }.getOrNull() }
            ?: return value
        return "$value#${file.lastModified()}#${file.length()}"
    }

    var onAssetLoaded: ((PageId, ReaderImageAsset) -> Unit)? = null

    override fun probeCachedDimensions(pageId: PageId): IntSize? {
        val inMemory = cachedAssets[pageId]
        if (inMemory is ReaderImageAsset.ComposeImage) {
            return IntSize(inMemory.imageBitmap.width, inMemory.imageBitmap.height)
        }
        if (inMemory is ReaderImageAsset.AndroidBitmap) {
            return IntSize(inMemory.bitmap.width, inMemory.bitmap.height)
        }
        if (inMemory is ReaderImageAsset.Animated) {
            return IntSize(inMemory.width, inMemory.height)
        }
        if (inMemory is ReaderImageAsset.Tiled) {
            return inMemory.grid.pageSize
        }
        if (inMemory is ReaderImageAsset.Preview) {
            return null
        }

        val state = composePipeline.cachedState(versionOf(pageId))
        val uri = when (state) {
            is ComposeReaderImageState.OriginalReady -> state.original
            is ComposeReaderImageState.EnhancedReady -> state.enhanced
            else -> null
        } ?: return null

        val memoryImage = imageLoader.memoryCache?.get(MemoryCache.Key(uri.toString()))?.image ?: return null
        val bmp = runCatching { memoryImage.toBitmap() }.getOrNull() ?: return null
        return IntSize(bmp.width, bmp.height)
    }

    override fun getCachedAsset(pageId: PageId): ReaderImageAsset? {
        val inMemory = cachedAssets[pageId]
        if (inMemory != null) return inMemory

        val state = composePipeline.cachedState(versionOf(pageId))
        val uri = when (state) {
            is ComposeReaderImageState.OriginalReady -> state.original
            is ComposeReaderImageState.EnhancedReady -> state.enhanced
            else -> null
        } ?: return null

        val encoded = ReaderImageAsset.Encoded(pageId, uri.toString())
        storeAsset(pageId, encoded)
        return encoded
    }

    override suspend fun acquireAsset(pageId: PageId): ReaderImageAsset? = acquireAsset(pageId, force = false)

    override suspend fun retryAsset(pageId: PageId): ReaderImageAsset? = acquireAsset(pageId, force = true)

    /**
     * Assets the host draws itself for pages that have no image source, such as the chapter break page. They go
     * through the same store and publish path as a decoded page, so the scene animates them like any other page.
     */
    private val syntheticAssets = ConcurrentHashMap<PageId, ReaderImageAsset>()

    /**
     * Registers [asset] as the content of its page and publishes it to the renderer. Calling it again replaces the
     * content, for example after a theme change.
     */
    suspend fun setSyntheticAsset(asset: ReaderImageAsset) {
        val pageId = asset.pageId
        syntheticAssets[pageId] = asset
        publishSyntheticAsset(pageId, asset)
    }

    fun clearSyntheticAsset(pageId: PageId) {
        syntheticAssets.remove(pageId)
    }

    private suspend fun publishSyntheticAsset(pageId: PageId, asset: ReaderImageAsset) {
        if (!storeAsset(pageId, asset, publishPresentation = false)) return
        withContext(Dispatchers.Main) {
            onAssetLoaded?.invoke(pageId, asset)
            publishStoredPresentation(pageId, asset)
        }
    }

    private suspend fun acquireAsset(pageId: PageId, force: Boolean): ReaderImageAsset? {
        syntheticAssets[pageId]?.let { asset ->
            if (cachedAssets[pageId] !== asset) publishSyntheticAsset(pageId, asset)
            return asset
        }
        val deferred = synchronized(inFlightLoads) {
            inFlightLoads[pageId]?.let { existing ->
                val isOutdated = isOutdated(pageId)
                if (!existing.isCompleted && !isOutdated) return@synchronized existing
                inFlightLoads.remove(pageId, existing)
                if (isOutdated) existing.cancel()
            }
            if (!force && !isOutdated(pageId)) {
                if (loadStates.value[pageId] is ReaderImageLoadState.Failed) return null
                val cached = cachedAssets[pageId]
                if (cached is ReaderImageAsset.ComposeImage || cached is ReaderImageAsset.Tiled || cached is ReaderImageAsset.Animated) {
                    return cached
                }
            }
            val page = pageLookup(pageId) ?: return null
            val version = versionOf(pageId)
            requestedVersions[pageId] = version
            // The first load of a page owns its tiles under the page's own id.
            val tileOwner = PageId(version)
            val replaced = cachedAssets[pageId]?.takeIf { it.isAuthoritativePresentation }
            scope.async(ioDispatcher, start = CoroutineStart.LAZY) {
                // H0: one section around the whole decode/publish of a page, so the load can be attributed to
                // the pipeline instead of the download or the renderer.
                // An async section: the decode suspends and can resume on another IO thread.
                val trace = ReaderPhaseTrace.begin(ReaderPhaseTrace.DECODE_ASSET)
                // A decode that hits the memory cache finishes in a few milliseconds, so publishing a
                // loading state up front made every warm page turn flash the "加载中…" overlay over a
                // page that was already decoded (e.g. with reduced preloading). The state is therefore
                // published only once the wait becomes perceptible; a genuinely slow page still gets
                // its indicator, just not before it is worth showing.
                // Progress reports go through the same gate as the initial publish. `observe` emits
                // Downloading for every page whose source is not in its state cache yet - the normal
                // case while turning page after page - and publishing those immediately put the
                // "加载中…" overlay back on screen for the few frames a cached page needs to decode.
                val loadingAnnounced = AtomicBoolean(false)
                val loadingPublish = scope.launch {
                    delay(LOADING_STATE_DELAY_MS)
                    loadingAnnounced.set(true)
                    // Only announce loading while the page is still unresolved, and atomically: the
                    // acquisition can resolve (or fail) on another thread at any moment, and that
                    // outcome has to win. A read-then-write here lost that race and turned a failed
                    // page back into a loading one.
                    mutableLoadStates.update { states ->
                        if (states.containsKey(pageId)) states else states + (pageId to ReaderImageLoadState.Loading())
                    }
                }
                var decodedAsset: ReaderImageAsset? = null
                val reservationToken = Any()
                var hasDecodeReservation = false
                try {
                    val readyState = composePipeline.observe(page, force).onEach {
                        if (it is ComposeReaderImageState.Downloading && loadingAnnounced.get() && replaced == null) {
                            setLoadState(pageId, ReaderImageLoadState.Loading(it.progress))
                        }
                        if (it is ComposeReaderImageState.PreviewReady) {
                            publishPreview(pageId, it.previewUrl)
                        }
                    }.firstOrNull {
                        it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.EnhancedReady ||
                            it is ComposeReaderImageState.Failed
                    } ?: error("Image source completed without an image")

                    if (readyState is ComposeReaderImageState.Failed) {
                        setLoadState(pageId, ReaderImageLoadState.Failed(readyState.cause))
                        return@async null
                    }

                    val uri = when (readyState) {
                        is ComposeReaderImageState.OriginalReady -> readyState.original
                        is ComposeReaderImageState.EnhancedReady -> readyState.enhanced
                        else -> error("Image source did not produce a display URI")
                    }
                    val isAnimatedHint = when (readyState) {
                        is ComposeReaderImageState.OriginalReady -> readyState.isAnimated
                        is ComposeReaderImageState.EnhancedReady -> readyState.isAnimated
                        else -> false
                    }

                    val sourceStamp = sourceStamp(uri)
                    if (!force && replaced != null && cachedAssets[pageId] === replaced &&
                        presentedSources[pageId] == sourceStamp
                    ) {
                        return@async replaced
                    }

                    // Attempt region decoding and planning for non-animated images
                    val factory = actualRegionDecoderFactory
                    // The plan's LOD has to survive into the request: without a size constraint Coil
                    // decodes the original resolution, which turns a 6000x9000 page into a ~216MB
                    // bitmap even though the planner resolved a ~13.5MB sampled decode for it.
                    var plannedDecodeSize: IntSize? = null
                    var decodePlan: DecodePlan? = null
                    val tiledAsset: ReaderImageAsset.Tiled? = if (factory != null && !isAnimatedHint) {
                        runCatching {
                            val cropBounds = if (isCropEnabled) composePipeline.getTrimmedBounds(uri) else null
                            val initialSource = factory.create(uri, isAnimatedHint = false)
                            if (!initialSource.metadata.isAnimated) {
                                val contentRect = if (cropBounds != null) {
                                    IntRect(cropBounds.left, cropBounds.top, cropBounds.right, cropBounds.bottom)
                                        .intersectionOrNull(IntRect.fromLtwh(0, 0, initialSource.metadata.size.width, initialSource.metadata.size.height))
                                        ?: IntRect.fromLtwh(0, 0, initialSource.metadata.size.width, initialSource.metadata.size.height)
                                } else {
                                    IntRect.fromLtwh(0, 0, initialSource.metadata.size.width, initialSource.metadata.size.height)
                                }
                                val geometry = ImageSourceGeometry(
                                    encodedSize = initialSource.metadata.size,
                                    contentRect = contentRect,
                                    orientationDegrees = initialSource.geometry.orientationDegrees,
                                )
                                val vpSize = viewportSizeProvider()
                                val cameraScale = decodeCamera.scaleFor(pageId)
                                val rasterFormat = if (bitmapConfig == Bitmap.Config.RGB_565) {
                                    RasterFormat.RGB_565
                                } else {
                                    RasterFormat.ARGB_8888
                                }
                                val trackAdmissionBudget = decodePlanner.maxFullDecodePixels > 0L
                                val plan: DecodePlan = if (trackAdmissionBudget) {
                                    // Coil's RGB_565 path only disables hardware bitmaps and does not force
                                    // 2-byte software output, so budget extra full-decode admission and
                                    // in-flight reservations conservatively at 4 bytes/pixel (ARGB_8888).
                                    val admissionFormat = RasterFormat.ARGB_8888
                                    val admissionBpp = admissionFormat.estimatedBytesPerPixel.toLong()
                                    val encodedBytes = maxOf(
                                        initialSource.metadata.size.width,
                                        geometry.encodedSize.width,
                                    ).toLong() * maxOf(
                                        initialSource.metadata.size.height,
                                        geometry.encodedSize.height,
                                    ).toLong() * admissionBpp
                                    // ComposeReaderPageTransformation runs TrimTransformation then split while
                                    // holding the input bitmap live, so charge every transient output bitmap
                                    // both before promotion admission and in the in-flight reservation ledger.
                                    val logicalBytes = geometry.logicalSize.width.toLong() *
                                        geometry.logicalSize.height.toLong() * admissionBpp
                                    val cropCopyBytes = if (isCropEnabled) logicalBytes else 0L
                                    val splitCopyBytes = if (page.split != ReaderPageSplit.NONE && geometry.logicalSize.width >= 2) {
                                        (geometry.logicalSize.width / 2).toLong() *
                                            geometry.logicalSize.height.toLong() * admissionBpp
                                    } else {
                                        0L
                                    }
                                    val extraTransientBytes = cropCopyBytes + splitCopyBytes
                                    synchronized(decodeAdmissionLock) {
                                        val residentBytes = estimateResidentWorkingSetBytesLocked()
                                        val resolvedPlan = decodePlanner.plan(
                                            pageId = pageId,
                                            metadata = initialSource.metadata,
                                            geometry = geometry,
                                            viewportWidth = vpSize.width.coerceAtLeast(100),
                                            viewportHeight = vpSize.height.coerceAtLeast(100),
                                            cameraScale = cameraScale,
                                            capabilities = rendererCapabilities,
                                            format = admissionFormat,
                                            residentWorkingSetBytes = residentBytes,
                                            extraDecodeTransientBytes = extraTransientBytes,
                                        )
                                        if (resolvedPlan !is DecodePlan.Tiled) {
                                            val reserveBytes = when (resolvedPlan) {
                                                is DecodePlan.Single -> {
                                                    maxOf(resolvedPlan.estimatedResidentCostBytes, encodedBytes) +
                                                        extraTransientBytes
                                                }
                                                is DecodePlan.SampledSingle -> {
                                                    val sampledTransient = if (isCropEnabled || page.split != ReaderPageSplit.NONE) {
                                                        resolvedPlan.estimatedResidentCostBytes
                                                    } else {
                                                        0L
                                                    }
                                                    resolvedPlan.estimatedResidentCostBytes + sampledTransient
                                                }
                                                is DecodePlan.AnimatedSingle,
                                                is DecodePlan.Tiled,
                                                -> 0L
                                            }
                                            if (reserveBytes > 0L) {
                                                inFlightDecodeReservations[reservationToken] = reserveBytes
                                                hasDecodeReservation = true
                                            }
                                        }
                                        resolvedPlan
                                    }
                                } else {
                                    decodePlanner.plan(
                                        pageId = pageId,
                                        metadata = initialSource.metadata,
                                        geometry = geometry,
                                        viewportWidth = vpSize.width.coerceAtLeast(100),
                                        viewportHeight = vpSize.height.coerceAtLeast(100),
                                        cameraScale = cameraScale,
                                        capabilities = rendererCapabilities,
                                        format = rasterFormat,
                                    )
                                }
                                // H2: recorded here, where the plan is in scope, and applied to the Coil request
                                // below. The plan is modelled already - display-only pixels may be HARDWARE,
                                // anything the CPU will read must be SOFTWARE - but nothing consumed the verdict,
                                // so a page bound for OCR was also uploaded as a texture and then had to be
                                // copied back to the heap.
                                //
                                // HARDWARE only when the renderer actually reported its limits: the planner
                                // resolves capabilities to allowHardware = true *only* in that case. When it has
                                // not, the verdict is SOFTWARE on every device, and acting on it here would take
                                // working pages out of GPU memory (Coil's default is hardware on API 26+) and put
                                // them in the Java heap. So an unresolved renderer means "no opinion", not "no
                                // hardware": three states, and the null one preserves today's behaviour.
                                decodePlan = plan
                                if (plan is DecodePlan.Tiled) {
                                    tileOwners.merge(pageId, setOf(tileOwner)) { owners, added -> owners + added }
                                    regionSources[tileOwner] = initialSource
                                    val split = page.split.toTileSplit()
                                    // Both rungs are built once, here: the base is the level this page
                                    // needs at fit scale (what a neighbour shows) and the target the
                                    // level the camera already demands. Nothing rebuilds them later
                                    // except a genuine level change - see updateTileLadders.
                                    val ladder = resolveTileLadder(
                                        sourceContentWidthPx = geometry.logicalSize.width,
                                        viewportWidthPx = vpSize.width.coerceAtLeast(100),
                                        cameraScale = cameraScale,
                                    )
                                    val grid = TileGrid(
                                        pageId = tileOwner,
                                        geometry = geometry,
                                        split = split,
                                        tileDimension = plan.tileDimension,
                                        sampleSize = ladder.baseSampleSize,
                                    )
                                    val targetLayer = ladder.targetSampleSize?.let { targetSampleSize ->
                                        ReaderImageAsset.TileLayer(
                                            grid = TileGrid(
                                                pageId = tileOwner,
                                                geometry = geometry,
                                                split = split,
                                                tileDimension = plan.tileDimension,
                                                sampleSize = targetSampleSize,
                                            ),
                                        )
                                    }
                                    actualTileManager.requestOverview(grid, plan.overviewLod.sampleSize)
                                    val overviewKey = grid.overviewTile(plan.overviewLod.sampleSize).key
                                    val asset = ReaderImageAsset.Tiled(
                                        pageId = pageId,
                                        base = ReaderImageAsset.TileLayer(grid = grid, overviewKey = overviewKey),
                                        target = targetLayer,
                                        tileStore = actualTileManager,
                                    )
                                    if (replaced != null) awaitReplacementTiles(replaced, asset)
                                    val retained = storeAsset(pageId, asset, publishPresentation = false)
                                    composePipeline.onImageDecoded(page, grid.pageSize.width, grid.pageSize.height)
                                    if (retained) {
                                        presentedSources[pageId] = sourceStamp
                                        withContext(Dispatchers.Main) {
                                            onAssetLoaded?.invoke(pageId, asset)
                                            publishStoredPresentation(pageId, asset)
                                        }
                                    }
                                    asset
                                } else {
                                    plannedDecodeSize = plan.requestedDecodeSize()
                                    null
                                }
                            } else {
                                null
                            }
                        }.getOrNull()
                    } else {
                        null
                    }

                    if (tiledAsset != null) {
                        return@async tiledAsset
                    }
                    val request = ImageRequest.Builder(context)
                        .data(uri)
                        // A decoder can discover animation even when the metadata hint missed it.
                        .allowConversionToBitmap(false)
                        .apply {
                            plannedDecodeSize?.let { size(it.width, it.height) }
                            // H2: the nullable plan's three-state verdict reaches every request path,
                            // including factory-less/animated pages; RGB_565 always forces software.
                            decodePlan.resolveCoilAllowHardware(
                                rendererCapabilities = rendererCapabilities,
                                isRgb565 = bitmapConfig == Bitmap.Config.RGB_565,
                            )?.let { allowHardware(it) }
                            if (isReaderOptimizationEnabled) {
                                memoryCachePolicy(CachePolicy.DISABLED)
                            }
                            if (!isAnimatedHint) {
                                transformations(ComposeReaderPageTransformation(isCropEnabled, page.split))
                            }
                        }
                        // Coil's own ceiling defaults to 4096x4096 and is applied *in addition to* the
                        // requested size (DecodeUtils.computeDstSize(..., maxSize)), so a 720x7768 page
                        // the planner had just resolved as a full-resolution Single arrived as
                        // 380x4096 and the renderer stretched it 3.4x: the blur in issue #539, and it
                        // only showed on long-strip pages, whose tiled/full-page plans are the ones
                        // whose decoded height exceeds 4096. The pipeline's ceiling is the only one
                        // allowed to decide this - the plan was validated against exactly this limit.
                        .maxBitmapSize(
                            Size(
                                rendererBitmapLimitPx.width,
                                rendererBitmapLimitPx.height,
                            ),
                        )
                        .build()
                    val result = imageLoader.execute(request)
                    if (result is SuccessResult) {
                        val drawable = result.image.asDrawable(context.resources)
                        val isAnimatedDrawable = drawable is Animatable
                        val presentationAsset: ReaderImageAsset = if (isAnimatedDrawable) {
                            val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 1080
                            val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 1920
                            ReaderImageAsset.Animated(
                                pageId = pageId,
                                drawable = drawable,
                                width = width,
                                height = height,
                            )
                        } else {
                            val bmp = result.image.toBitmap()
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()) {
                                Trace.setCounter("Reader.PresentationWidthPx", bmp.width.toLong())
                            }
                            ReaderImageAsset.ComposeImage(pageId, bmp.asImageBitmap())
                        }

                        decodedAsset = presentationAsset
                        val retained = if (hasDecodeReservation) {
                            synchronized(decodeAdmissionLock) {
                                val stored = storeAsset(pageId, presentationAsset, publishPresentation = false)
                                inFlightDecodeReservations.remove(reservationToken)
                                hasDecodeReservation = false
                                stored
                            }
                        } else {
                            storeAsset(pageId, presentationAsset, publishPresentation = false)
                        }
                        if (!retained) return@async null
                        presentedSources[pageId] = sourceStamp
                        val width = when (presentationAsset) {
                            is ReaderImageAsset.Animated -> presentationAsset.width
                            is ReaderImageAsset.ComposeImage -> presentationAsset.imageBitmap.width
                            else -> 1080
                        }
                        val height = when (presentationAsset) {
                            is ReaderImageAsset.Animated -> presentationAsset.height
                            is ReaderImageAsset.ComposeImage -> presentationAsset.imageBitmap.height
                            else -> 1920
                        }
                        composePipeline.onImageDecoded(page, width, height)
                        if (retained) {
                            withContext(Dispatchers.Main) {
                                onAssetLoaded?.invoke(pageId, presentationAsset)
                                publishStoredPresentation(pageId, presentationAsset)
                            }
                        }
                        presentationAsset
                    } else {
                        throw (result as ErrorResult).throwable
                    }
                } catch (cancelled: CancellationException) {
                    mutableLoadStates.update { it - pageId }
                    throw cancelled
                } catch (error: Exception) {
                    setLoadState(pageId, ReaderImageLoadState.Failed(error))
                    null
                } finally {
                    if (hasDecodeReservation) {
                        synchronized(decodeAdmissionLock) {
                            inFlightDecodeReservations.remove(reservationToken)
                        }
                        hasDecodeReservation = false
                    }
                    ReaderPhaseTrace.end(ReaderPhaseTrace.DECODE_ASSET, trace)
                    // A pending "loading" must never land after the page resolved, failed, or was
                    // cancelled - including the early returns above.
                    loadingPublish.cancel()
                    decodedAsset?.let { asset ->
                        if (cachedAssets[pageId] !== asset) releaseAnimation(asset)
                    }
                }
            }.also { task ->
                inFlightLoads[pageId] = task
                task.invokeOnCompletion { inFlightLoads.remove(pageId, task) }
            }
        }
        deferred.start()
        return deferred.await()
    }

    override fun updateResourceWindow(window: ReaderResourceWindow) {
        val desired = HashMap<PageId, PrefetchReadiness>(window.requests.size)
        for (request in window.requests) {
            val existing = desired[request.pageId]
            if (existing == null || request.readiness == PrefetchReadiness.PRESENTATION_READY) {
                desired[request.pageId] = request.readiness
            }
        }
        this.desiredReadiness = desired
        this.currentWindow = window

        // 1. Evict pages completely outside the window
        evictOutside(desired.keys)

        // 2. Downgrade presentation assets that are now only requested as SOURCE_READY
        downgradeToSource(desired)

        // 3. Process requests
        processRequests(window)
    }

    private fun processRequests(window: ReaderResourceWindow) {
        val desired = desiredReadiness.orEmpty()
        for (request in window.requests) {
            val pageId = request.pageId
            // Synthetic pages have no source to load, but the window evicts and downgrades their asset like any
            // other, so it is published again whenever the page is asked to be presentable.
            val synthetic = syntheticAssets[pageId]
            if (synthetic != null) {
                val targetReadiness = desired[pageId] ?: request.readiness
                if (targetReadiness == PrefetchReadiness.PRESENTATION_READY && cachedAssets[pageId] !== synthetic) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { publishSyntheticAsset(pageId, synthetic) }
                }
                continue
            }
            val page = pageLookup(pageId) ?: continue

            val isOutdated = isOutdated(pageId)
            if (!isOutdated && loadStates.value[pageId] is ReaderImageLoadState.Failed) {
                continue
            }

            val targetReadiness = desired[pageId] ?: request.readiness
            if (targetReadiness == PrefetchReadiness.PRESENTATION_READY) {
                val current = cachedAssets[pageId]
                val isPresentable = current is ReaderImageAsset.ComposeImage || current is ReaderImageAsset.Tiled ||
                    current is ReaderImageAsset.Animated
                if (!isOutdated && (isPresentable || inFlightLoads.containsKey(pageId))) {
                    continue
                }
                inFlightSourceLoads.remove(pageId)?.cancel()
                // UNDISPATCHED registers the in-flight Deferred before another window update can race it.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    acquireAsset(pageId)
                }
            } else {
                if (cachedAssets.containsKey(pageId) ||
                    inFlightLoads.containsKey(pageId) ||
                    inFlightSourceLoads.containsKey(pageId)
                ) {
                    continue
                }
                requestedVersions[pageId] = versionOf(pageId)
                val job = scope.launch(ioDispatcher, start = CoroutineStart.LAZY) {
                    try {
                        val readyState = composePipeline.observe(page).firstOrNull {
                            it is ComposeReaderImageState.OriginalReady || it is ComposeReaderImageState.EnhancedReady ||
                                it is ComposeReaderImageState.Failed
                        }
                        // Foreground requests own visible state; a speculative failure must not overwrite their result.
                        if (readyState is ComposeReaderImageState.Failed && !inFlightLoads.containsKey(pageId)) {
                            setLoadState(pageId, ReaderImageLoadState.Failed(readyState.cause))
                        }
                        val uri = when (readyState) {
                            is ComposeReaderImageState.OriginalReady -> readyState.original
                            is ComposeReaderImageState.EnhancedReady -> readyState.enhanced
                            else -> null
                        }
                        if (uri != null) {
                            storeAsset(pageId, ReaderImageAsset.Encoded(pageId, uri.toString()))
                        }
                    } finally {
                        inFlightSourceLoads.remove(pageId, currentCoroutineContext().job)
                    }
                }
                val existing = inFlightSourceLoads.putIfAbsent(pageId, job)
                if (existing == null) {
                    job.start()
                } else {
                    job.cancel()
                }
            }
        }
    }

    private fun downgradeToSource(desired: Map<PageId, PrefetchReadiness>) {
        for ((pageId, readiness) in desired) {
            if (readiness != PrefetchReadiness.SOURCE_READY) continue
            if (syntheticAssets.containsKey(pageId)) continue

            // Cancel any speculative decode that is no longer within the presentation window
            inFlightLoads.remove(pageId)?.cancel()

            val current = cachedAssets[pageId]
            if (current != null && current !is ReaderImageAsset.Encoded) {
                presentedSources.remove(pageId)
                if (current is ReaderImageAsset.Tiled) {
                    releaseTileOwners(pageId)
                } else if (current is ReaderImageAsset.Animated) {
                    releaseAnimation(current)
                }
                // Remove presentation asset from renderer-facing state flow and ready state
                updateAssets { it - pageId }
                mutableLoadStates.update { it - pageId }

                // Downgrade in-memory cache to lightweight Encoded handle
                val uri = when (val state = composePipeline.cachedState(versionOf(pageId))) {
                    is ComposeReaderImageState.OriginalReady -> state.original
                    is ComposeReaderImageState.EnhancedReady -> state.enhanced
                    else -> null
                }
                if (uri != null) {
                    cachedAssets[pageId] = ReaderImageAsset.Encoded(pageId, uri.toString())
                } else {
                    cachedAssets.remove(pageId)
                }
            }
        }
    }

    override fun observeAsset(pageId: PageId): Flow<ReaderImageAsset?> = flow {
        val cached = cachedAssets[pageId]
        if (cached != null) {
            emit(cached)
            if (cached is ReaderImageAsset.ComposeImage || cached is ReaderImageAsset.Tiled || cached is ReaderImageAsset.Animated) return@flow
        }
        val acquired = acquireAsset(pageId)
        if (acquired != null && acquired != cached) {
            emit(acquired)
        }
    }

    private fun evictOutside(retainedPageIds: Set<PageId>) {
        val evictedPageIds = HashSet<PageId>()
        for (pageId in cachedAssets.keys) {
            if (pageId !in retainedPageIds) evictedPageIds.add(pageId)
        }
        for (pageId in inFlightLoads.keys) {
            if (pageId !in retainedPageIds) evictedPageIds.add(pageId)
        }
        for (pageId in inFlightSourceLoads.keys) {
            if (pageId !in retainedPageIds) evictedPageIds.add(pageId)
        }
        for (pageId in evictedPageIds) {
            evictAsset(pageId)
        }
    }

    private fun evictAsset(pageId: PageId) {
        inFlightLoads.remove(pageId)?.cancel()
        val current = cachedAssets.remove(pageId)
        if (current is ReaderImageAsset.Animated) {
            releaseAnimation(current)
        }
        inFlightSourceLoads.remove(pageId)?.cancel()
        releaseTileOwners(pageId)
        requestedVersions.remove(pageId)
        presentedSources.remove(pageId)
        lastTileRegions.remove(pageId)
        // A page that comes back later deserves its own zoom decision, not the stale one.
        zoomReacquireTargets.remove(pageId)
        updateAssets { it - pageId }
        mutableLoadStates.update { it - pageId }
    }

    /**
     * Responds to camera / zoom settle by evaluating multi-LOD tile requests
     * for visible pages and releasing over-sampled tiles upon zoom-out.
     */
    /**
     * Brings every tiled page's ladder in line with the camera.
     *
     * Replaces the old per-settle re-plan (which asked [DecodePlanner] for each cached page on every
     * settle and rebuilt the base grid whenever the answer stepped a level): the level is now a pure
     * function of the page size, the viewport and the camera, so a layer is only built, replaced or
     * dropped when that level actually changes. Same intent, without rebuilding grids under a moving
     * camera - the experiment that did rebuild per frame launched 26k decodes for zero frame gain.
     */
    private fun updateTileLadders(camera: ReaderDecodeCamera) {
        val vpWidth = viewportSizeProvider().width.coerceAtLeast(100)
        for ((pageId, asset) in cachedAssets) {
            if (asset !is ReaderImageAsset.Tiled) continue
            val currentSampleSize = (asset.target ?: asset.base).sampleSize
            val ladder = resolveTileLadder(
                sourceContentWidthPx = asset.grid.pageSize.width,
                viewportWidthPx = vpWidth,
                cameraScale = camera.scaleFor(pageId),
                currentSampleSize = currentSampleSize,
            )
            var updated = asset

            if (asset.base.sampleSize != ladder.baseSampleSize) {
                actualTileManager.releaseTiles { it.pageId == asset.grid.pageId && it.sampleSize == asset.base.sampleSize }
                updated = updated.copy(
                    base = ReaderImageAsset.TileLayer(
                        grid = asset.grid.withSampleSize(ladder.baseSampleSize),
                        overviewKey = asset.base.overviewKey,
                    ),
                )
            }

            if (updated.target?.sampleSize != ladder.targetSampleSize) {
                updated.target?.let { stale ->
                    actualTileManager.releaseTiles { it.pageId == asset.grid.pageId && it.sampleSize == stale.sampleSize }
                }
                updated = updated.copy(
                    target = ladder.targetSampleSize?.let { targetSampleSize ->
                        ReaderImageAsset.TileLayer(
                            grid = asset.grid.withSampleSize(targetSampleSize),
                        )
                    },
                )
            }

            if (updated !== asset) {
                cachedAssets[pageId] = updated
                updateAssets { it + (pageId to updated) }
            }
        }
    }

    fun onCameraSettled(
        snapshot: ReaderCameraSnapshot,
        scene: ReaderScene? = null,
        activePageIds: List<PageId>? = null,
    ) {
        val camera = ReaderDecodeCamera(snapshot.scale, activePageIds)
        val visibleBounds = snapshot.visibleBoundsInScene
        // The camera feeds the next decode plan (sampled pages re-acquire at their own LOD) and the
        // tile ladder, so a zoomed page is painted from its own level instead of the fit one.
        decodeCamera = camera
        updateTileLadders(camera)

        // Sharp tiles for the magnified band start decoding at settle instead of waiting for the next
        // debounced visible-frame tick. Both layers are requested for every visible frame anyway
        // (KototoroImagePipelineAdapter.requestTiles), so this only shortens the first sharp frame.
        val targetLayers = cachedAssets.mapNotNull { (pageId, asset) ->
            (asset as? ReaderImageAsset.Tiled)?.target?.let { pageId to it }
        }
        if (targetLayers.isNotEmpty() && scene != null) {
            for ((pageId, target) in targetLayers) {
                val pageSceneBounds = scene.pageGeometries.firstOrNull { it.pageId == pageId }?.sceneBounds
                    ?: continue
                if (pageSceneBounds.width <= 0f || pageSceneBounds.height <= 0f) continue
                val intersection = pageSceneBounds.intersectionOrNull(visibleBounds) ?: continue
                actualTileManager.requestTiles(target.grid, intersection.toPageLogical(pageSceneBounds, target.grid))
            }
        }

        // Sampled pages are not tiles: they were decoded for the fit scale, so a zoomed reader
        // would be shown an upscaled bitmap unless the page is decoded again for this camera.
        // Each page is re-decoded once per target width; a repeated settle at the same zoom is not
        // worth another multi-megabyte decode.
        val viewportWidth = viewportSizeProvider().width
        for ((pageId, asset) in cachedAssets) {
            val decodedWidth = when (asset) {
                is ReaderImageAsset.ComposeImage -> asset.imageBitmap.width
                is ReaderImageAsset.AndroidBitmap -> asset.bitmap.width
                else -> continue
            }
            val scale = camera.scaleFor(pageId)
            val lastAttempt = zoomReacquireTargets[pageId]
            if (shouldAttemptZoomReacquire(scale, decodedWidth, viewportWidth, lastAttempt)) {
                zoomReacquireTargets[pageId] = (viewportWidth * scale).toInt()
                scope.launch(ioDispatcher) { acquireAsset(pageId, force = true) }
            }
        }
    }
}

/**
 * A paged zoom belongs to one slot, which may contain two pages. Neighbours are prepared at fit
 * scale so zooming cannot force a fresh load for a hidden page. Continuous readers share a camera.
 */
internal class ReaderDecodeCamera(
    private val scale: Float,
    private val activePageIds: List<PageId>? = null,
) {
    fun scaleFor(pageId: PageId): Float =
        if (activePageIds == null || pageId in activePageIds) scale else 1f
}

/** Same grid at another level: the lattice, geometry and gutters describe the page, not the LOD. */
private fun TileGrid.withSampleSize(sampleSize: Int): TileGrid = TileGrid(
    pageId = pageId,
    geometry = geometry,
    split = split,
    tileDimension = tileDimension,
    sampleSize = sampleSize,
    outputGutterPx = outputGutterPx,
    seamPaddingPx = seamPaddingPx,
)

/** Maps a scene-space rectangle into page-logical pixels of [grid]. */
private fun FloatRect.toPageLogical(sceneBounds: FloatRect, grid: TileGrid): IntRect {
    val scaleX = grid.pageSize.width.toFloat() / sceneBounds.width
    val scaleY = grid.pageSize.height.toFloat() / sceneBounds.height
    return IntRect(
        left = ((left - sceneBounds.left) * scaleX).toInt().coerceIn(0, grid.pageSize.width),
        top = ((top - sceneBounds.top) * scaleY).toInt().coerceIn(0, grid.pageSize.height),
        right = kotlin.math.ceil((right - sceneBounds.left) * scaleX).toInt().coerceIn(0, grid.pageSize.width),
        bottom = kotlin.math.ceil((bottom - sceneBounds.top) * scaleY).toInt().coerceIn(0, grid.pageSize.height),
    )
}

internal fun ReaderPageSplit.toTileSplit(): TileSplit = when (this) {
    ReaderPageSplit.NONE -> TileSplit.NONE
    ReaderPageSplit.LEFT -> TileSplit.LEFT
    ReaderPageSplit.RIGHT -> TileSplit.RIGHT
}

/**
 * Decode size the image request must carry for [this] plan, or `null` to leave it unconstrained.
 *
 * A sampled plan resolved its target from the viewport and the source size, and dropping that
 * decision makes the loader decode the original resolution instead - a 6000x9000 page becomes a
 * ~216MB bitmap where the plan asked for ~13.5MB. Tiled plans draw from the tile store and single
 * plans are already exactly one bitmap at the source size, so neither needs a constraint.
 */
internal fun DecodePlan?.requestedDecodeSize(): IntSize? = when (this) {
    is DecodePlan.SampledSingle -> targetSize
    else -> null
}

/**
 * Three-state hardware policy for the Coil request built from [this] plan:
 * `true` = hardware, `false` = software, `null` = no opinion (leave Coil's default alone).
 *
 * A resolved renderer may only allow HARDWARE when the plan chose it, so CPU-read pages and region
 * tiles stay software even when hardware is available. An unresolved renderer means "no opinion"
 * rather than "no hardware": the planner itself falls back to SOFTWARE without reported limits, and
 * acting on that fallback would move working pages out of GPU memory. RGB_565 must disable hardware
 * before any plan verdict because Coil cannot produce a hardware bitmap in that config.
 */
internal fun DecodePlan?.resolveCoilAllowHardware(
    rendererCapabilities: RendererCapabilities,
    isRgb565: Boolean,
): Boolean? {
    if (isRgb565) return false
    if (rendererCapabilities !is RendererCapabilities.Resolved) return null
    return when (this) {
        is DecodePlan.Single -> allocatorPolicy == DecodeAllocatorPolicy.HARDWARE
        is DecodePlan.SampledSingle -> allocatorPolicy == DecodeAllocatorPolicy.HARDWARE
        else -> null
    }
}

/** Shortfall below which a sampled page is left as it is rather than decoded again. */
private const val ZOOM_REACQUIRE_THRESHOLD = 1.25f

/**
 * How long an acquisition may run before it reports itself as loading.
 *
 * Warm decodes (memory-cache hits) finish well inside this window, so they never flash a loading
 * overlay over a page that is already there; slow pages still get their indicator, just not before
 * the wait is worth showing.
 */
private const val LOADING_STATE_DELAY_MS = 120L

/** How long the tiles of a replaced page version outlive it: a few frames, until nothing draws them anymore. */
private const val REPLACED_TILES_RELEASE_DELAY_MS = 250L

/** A replacement that cannot decode its first tiles in this time is shown anyway. */
private const val REPLACEMENT_TILES_TIMEOUT_MS = 3_000L

/**
 * Whether a sampled page must be decoded again for the current camera.
 *
 * A page decoded to [decodedWidthPx] and shown across a [viewportWidthPx] viewport is only
 * upscaled once the zoomed demand passes the decoded width by [threshold]; anything smaller is
 * within the resampling headroom and not worth the memory churn.
 */
internal fun shouldReacquireForZoom(
    scale: Float,
    decodedWidthPx: Int,
    viewportWidthPx: Int,
    threshold: Float = ZOOM_REACQUIRE_THRESHOLD,
): Boolean {
    if (scale <= 1f || decodedWidthPx <= 0 || viewportWidthPx <= 0) return false
    return decodedWidthPx * threshold < viewportWidthPx * scale
}

/**
 * Whether a zoom re-decode should be attempted at all, given the width already requested for that
 * page. Settles repeat while panning, and retrying an identical target only churns decode memory.
 */
internal fun shouldAttemptZoomReacquire(
    scale: Float,
    decodedWidthPx: Int,
    viewportWidthPx: Int,
    lastAttemptWidthPx: Int?,
): Boolean {
    if (!shouldReacquireForZoom(scale, decodedWidthPx, viewportWidthPx)) return false
    val targetWidthPx = viewportWidthPx * scale
    val previous = lastAttemptWidthPx ?: return true
    return targetWidthPx > previous * 1.1f
}
