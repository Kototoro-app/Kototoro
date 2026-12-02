package org.skepsun.kototoro.reader.ui.compose

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toFile
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.reader.image.ReaderImageAsset
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tracks active-page authoritative source dimensions and projected displayed dimensions in
 * physical pixels across every reader backend without triggering extra downloads or full decodes.
 *
 * Reporting is strictly gated on [isObserved] (true only while an options/display UI is open),
 * ensuring zero per-frame allocations, zero header I/O, and zero diagnostic string formatting
 * while reading with the menu closed.
 */
@Stable
internal class ReaderPageMetricsStore {

    private val entries = ConcurrentHashMap<Long, ReaderPageResolutionInfo>()
    private val authoritativeOriginals = ConcurrentHashMap<Long, IntSize>()
    private val unavailableOriginals = ConcurrentHashMap.newKeySet<Long>()
    private val revisionCounter = AtomicLong(0L)
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val observerCount = AtomicInteger(0)
    private val _isObserved = MutableStateFlow(false)
    val isObserved: StateFlow<Boolean> = _isObserved.asStateFlow()

    @Volatile
    private var lastLoggedDiagKey: String? = null

    fun acquireObserver() {
        if (observerCount.incrementAndGet() > 0) {
            _isObserved.value = true
        }
    }

    fun releaseObserver() {
        val remaining = observerCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        if (remaining == 0) {
            _isObserved.value = false
        }
    }

    /**
     * Records authoritative oriented source dimensions (from original file header or original
     * un-enhanced decoder) that cannot be overwritten by SR enhancement or reduced-size decodes.
     */
    fun recordAuthoritativeOriginal(pageKey: Long, size: IntSize) {
        if (size.width <= 0 || size.height <= 0) return
        val clearedUnavailable = unavailableOriginals.remove(pageKey)
        val prev = authoritativeOriginals[pageKey]
        if (prev == size && !clearedUnavailable) return
        authoritativeOriginals[pageKey] = size
        val existing = entries[pageKey]
        if (existing != null) {
            entries[pageKey] = existing.copy(
                originalWidthPx = size.width,
                originalHeightPx = size.height,
                isOriginalUnavailable = false,
            )
        }
        _revision.value = revisionCounter.incrementAndGet()
    }

    /**
     * Marks a completed original-dimension lookup as unavailable (for example when the original
     * cache file was evicted or its header could not be decoded) so the UI reports Unavailable
     * instead of staying in Pending… indefinitely while keeping Displayed live.
     */
    fun markOriginalUnavailable(pageKey: Long) {
        if (authoritativeOriginals.containsKey(pageKey)) return
        val existing = entries[pageKey]
        if (existing?.hasOriginalDimensions == true) return
        val added = unavailableOriginals.add(pageKey)
        if (existing != null && !existing.isOriginalUnavailable) {
            entries[pageKey] = existing.copy(isOriginalUnavailable = true)
            _revision.value = revisionCounter.incrementAndGet()
        } else if (added) {
            _revision.value = revisionCounter.incrementAndGet()
        }
    }

    /**
     * Clears renderer-emitted display/region geometry (for example when switching reader mode or
     * renderer) while preserving authoritative source dimensions, so the UI shows an honest
     * unavailable/pending state until the new active renderer reports a measurement.
     */
    fun invalidateDisplayed() {
        if (entries.isEmpty()) return
        entries.clear()
        lastLoggedDiagKey = null
        _revision.value = revisionCounter.incrementAndGet()
    }

    /**
     * Clears renderer-emitted geometry for a single page (for example when a fallback decoder
     * cannot produce a measurement) while preserving any authoritative source dimensions.
     */
    fun clearPageGeometry(pageKey: Long) {
        if (entries.remove(pageKey) != null) {
            _revision.value = revisionCounter.incrementAndGet()
        }
    }

    fun report(info: ReaderPageResolutionInfo) {
        if (!_isObserved.value) return
        val pageKey = info.pageKey ?: return
        val existing = entries[pageKey]
        val authoritative = authoritativeOriginals[pageKey]
        val sameRendererAndRegionMode = existing != null &&
            existing.rendererName == info.rendererName &&
            existing.isCropped == info.isCropped &&
            existing.isSplit == info.isSplit

        val resolvedOriginalW = authoritative?.width
            ?: info.originalWidthPx
            ?: existing?.originalWidthPx
        val resolvedOriginalH = authoritative?.height
            ?: info.originalHeightPx
            ?: existing?.originalHeightPx

        val resolvedRegionW = if (info.isCropped || info.isSplit) {
            info.regionWidthPx ?: if (sameRendererAndRegionMode) existing.regionWidthPx else null
        } else {
            null
        }
        val resolvedRegionH = if (info.isCropped || info.isSplit) {
            info.regionHeightPx ?: if (sameRendererAndRegionMode) existing.regionHeightPx else null
        } else {
            null
        }

        val hasResolvedOriginal = (resolvedOriginalW ?: 0) > 0 && (resolvedOriginalH ?: 0) > 0
        if (hasResolvedOriginal) {
            unavailableOriginals.remove(pageKey)
        }
        val normalized = info.copy(
            originalWidthPx = resolvedOriginalW,
            originalHeightPx = resolvedOriginalH,
            isOriginalUnavailable = !hasResolvedOriginal &&
                (info.isOriginalUnavailable || unavailableOriginals.contains(pageKey)),
            regionWidthPx = resolvedRegionW,
            regionHeightPx = resolvedRegionH,
        )
        if (normalized == existing) return
        entries[pageKey] = normalized
        if (entries.size > MAX_TRACKED_PAGES) {
            val iterator = entries.keys.iterator()
            while (entries.size > MAX_TRACKED_PAGES && iterator.hasNext()) {
                val oldest = iterator.next()
                if (oldest != pageKey) iterator.remove()
            }
        }
        _revision.value = revisionCounter.incrementAndGet()
        if (BuildConfig.DEBUG) {
            logScalingDiagnostic(normalized)
        }
    }

    fun resolve(
        primaryPageKey: Long?,
        secondaryPageKey: Long? = null,
        authoritativeOriginalSize: IntSize? = null,
        secondaryAuthoritativeOriginalSize: IntSize? = null,
    ): ReaderPageResolutionInfo? {
        if (primaryPageKey == null) return null
        val primary = resolveSingle(primaryPageKey, authoritativeOriginalSize)
        val companion = secondaryPageKey
            ?.takeIf { it != primaryPageKey }
            ?.let { key ->
                val hasEntry = entries.containsKey(key) ||
                    authoritativeOriginals.containsKey(key) ||
                    secondaryAuthoritativeOriginalSize != null
                if (hasEntry) resolveSingle(key, secondaryAuthoritativeOriginalSize) else null
            }
        return if (companion != null) {
            primary.copy(secondaryPage = companion)
        } else {
            primary
        }
    }

    private fun resolveSingle(
        pageKey: Long,
        authoritativeOverride: IntSize?,
    ): ReaderPageResolutionInfo {
        val authoritative = authoritativeOverride ?: authoritativeOriginals[pageKey]
        val entry = entries[pageKey]
        if (entry == null) {
            return ReaderPageResolutionInfo(
                pageKey = pageKey,
                originalWidthPx = authoritative?.width,
                originalHeightPx = authoritative?.height,
                isOriginalUnavailable = authoritative == null && unavailableOriginals.contains(pageKey),
            )
        }
        return if (authoritative != null &&
            (
                entry.originalWidthPx != authoritative.width ||
                    entry.originalHeightPx != authoritative.height ||
                    entry.isOriginalUnavailable
                )
        ) {
            entry.copy(
                originalWidthPx = authoritative.width,
                originalHeightPx = authoritative.height,
                isOriginalUnavailable = false,
            )
        } else if (authoritative == null && !entry.hasOriginalDimensions &&
            entry.isOriginalUnavailable != unavailableOriginals.contains(pageKey)
        ) {
            entry.copy(isOriginalUnavailable = unavailableOriginals.contains(pageKey))
        } else {
            entry
        }
    }

    private fun logScalingDiagnostic(info: ReaderPageResolutionInfo) {
        if (!BuildConfig.DEBUG || !info.hasDisplayedDimensions) return
        val diagKey = buildString {
            append(info.pageKey).append(':')
            append(info.rendererName).append(':')
            append(info.originalWidthPx).append('x').append(info.originalHeightPx).append(':')
            append(info.regionWidthPx).append('x').append(info.regionHeightPx).append(':')
            append(info.decodedWidthPx).append('x').append(info.decodedHeightPx).append(':')
            append(info.displayedWidthPx).append('x').append(info.displayedHeightPx)
        }
        if (diagKey == lastLoggedDiagKey) return
        lastLoggedDiagKey = diagKey
        val scalePct = resolveDisplayedScalePercent(info)
        Log.d(
            SCALING_DIAG_TAG,
            "page=${info.pageKey} renderer=${info.rendererName ?: "unknown"} " +
                "orig=${info.originalWidthPx}x${info.originalHeightPx} " +
                "region=${info.regionWidthPx}x${info.regionHeightPx} " +
                "decoded=${info.decodedWidthPx}x${info.decodedHeightPx} " +
                "displayed=${info.displayedWidthPx}x${info.displayedHeightPx} " +
                "scale=${scalePct ?: -1}% crop=${info.isCropped} split=${info.isSplit}",
        )
    }

    private companion object {
        const val MAX_TRACKED_PAGES = 24
        const val SCALING_DIAG_TAG = "ReaderScalingDiag"
    }
}

internal val LocalReaderPageMetricsStore = staticCompositionLocalOf<ReaderPageMetricsStore?> { null }
internal val LocalReaderExternalScale = compositionLocalOf { 1f }
internal val LocalReaderPageSlotLabel = compositionLocalOf<String?> { null }

/**
 * Extracts decoded bitmap / active tile pyramid pixel dimensions from a [ReaderImageAsset] for
 * diagnostic and resolution reporting.
 */
internal fun extractSceneDecodedSize(asset: ReaderImageAsset?): IntSize? = when (asset) {
    is ReaderImageAsset.ComposeImage -> IntSize(asset.imageBitmap.width, asset.imageBitmap.height)
    is ReaderImageAsset.AndroidBitmap -> IntSize(asset.bitmap.width, asset.bitmap.height)
    is ReaderImageAsset.Tiled -> {
        val activeGrid = asset.target?.grid ?: asset.base.grid
        val s = activeGrid.sampleSize.coerceAtLeast(1)
        IntSize(
            (activeGrid.pageSize.width / s).coerceAtLeast(1),
            (activeGrid.pageSize.height / s).coerceAtLeast(1),
        )
    }
    else -> null
}

/**
 * Header-only oriented pixel dimension probe for any local, archive (`file+zip`, `zip`, `cbz`,
 * `content+zip`), or `content://` page URI supported by Kototoro.
 * Reads only the image header + EXIF orientation without triggering downloads or allocating
 * a pixel buffer.
 */
internal fun probeOrientedImageBounds(context: Context, uri: Uri): IntSize? = runCatching {
    when {
        uri.isFileUri() -> probeOrientedImageBounds(uri.toFile())
        uri.isZipUri() -> {
            val zipPath = uri.path ?: uri.schemeSpecificPart ?: return@runCatching null
            val entryName = uri.fragment ?: return@runCatching null
            ZipFile(zipPath).use { zip ->
                val entry = zip.getEntry(entryName)?.takeUnless { it.isDirectory }
                    ?: return@runCatching null
                val raw = zip.getInputStream(entry).use(::decodeBoundsFromStream)
                    ?: return@runCatching null
                val orientation = runCatching {
                    zip.getInputStream(entry).use(::readExifOrientationFromStream)
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                applyExifOrientationToBounds(raw, orientation)
            }
        }
        uri.isContentZipUri() -> {
            var result: IntSize? = null
            ContentZipArchive.withEntry(context.contentResolver, uri) { input ->
                result = probeOrientedImageBoundsFromSingleStream(input)
            }
            result
        }
        uri.scheme == "content" -> {
            val raw = context.contentResolver.openInputStream(uri)?.use(::decodeBoundsFromStream)
                ?: return@runCatching null
            val orientation = runCatching {
                context.contentResolver.openInputStream(uri)?.use(::readExifOrientationFromStream)
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            applyExifOrientationToBounds(raw, orientation)
        }
        else -> null
    }
}.getOrNull()

private fun probeOrientedImageBoundsFromSingleStream(input: InputStream): IntSize? {
    val buffered = BufferedInputStream(input, HEADER_MARK_LIMIT_BYTES)
    buffered.mark(HEADER_MARK_LIMIT_BYTES)
    val raw = decodeBoundsFromStream(buffered) ?: return null
    val orientation = runCatching {
        buffered.reset()
        readExifOrientationFromStream(buffered)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    return applyExifOrientationToBounds(raw, orientation)
}

private fun decodeBoundsFromStream(input: InputStream): IntSize? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(input, null, options)
    val rawW = options.outWidth
    val rawH = options.outHeight
    return if (rawW > 0 && rawH > 0) IntSize(rawW, rawH) else null
}

private fun readExifOrientationFromStream(input: InputStream): Int =
    ExifInterface(input).getAttributeInt(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.ORIENTATION_NORMAL,
    )

internal fun applyExifOrientationToBounds(raw: IntSize, orientation: Int): IntSize {
    val swapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
        orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
        orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
        orientation == ExifInterface.ORIENTATION_TRANSVERSE
    return if (swapped) IntSize(raw.height, raw.width) else raw
}

private const val HEADER_MARK_LIMIT_BYTES = 128 * 1024

/**
 * Header-only oriented pixel dimension probe for a local cached page file.
 * Reads only the image header + EXIF orientation without allocating a pixel buffer.
 */
internal fun probeOrientedImageBounds(file: File): IntSize? = runCatching {
    if (!file.isFile || !file.canRead()) return@runCatching null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, options)
    val rawW = options.outWidth
    val rawH = options.outHeight
    if (rawW <= 0 || rawH <= 0) return@runCatching null
    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    applyExifOrientationToBounds(IntSize(rawW, rawH), orientation)
}.getOrNull()

/**
 * Computes projected physical pixel size for a page drawn inside [viewportWidth] × [viewportHeight]
 * under [zoomMode] multiplied by [zoomScale].
 */
internal fun computeProjectedPageSizePx(
    viewportWidth: Int,
    viewportHeight: Int,
    sourceWidth: Int,
    sourceHeight: Int,
    zoomMode: ZoomMode,
    zoomScale: Float,
): IntSize? {
    if (viewportWidth <= 0 || viewportHeight <= 0 || sourceWidth <= 0 || sourceHeight <= 0) return null
    val safeScale = zoomScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    val baseScale = when (zoomMode) {
        ZoomMode.FIT_CENTER, ZoomMode.KEEP_START -> min(
            viewportWidth.toFloat() / sourceWidth.toFloat(),
            viewportHeight.toFloat() / sourceHeight.toFloat(),
        )
        ZoomMode.FIT_WIDTH -> viewportWidth.toFloat() / sourceWidth.toFloat()
        ZoomMode.FIT_HEIGHT -> viewportHeight.toFloat() / sourceHeight.toFloat()
    }
    val w = max(1, (sourceWidth * baseScale * safeScale).roundToInt())
    val h = max(1, (sourceHeight * baseScale * safeScale).roundToInt())
    return IntSize(w, h)
}

/**
 * Selects which visible page a continuous scene host (Webtoon / Continuous Horizontal) should
 * report metrics for: prefers the active page reported to [ComposeReaderController] (which in
 * Webtoon is the center-line page rather than the first partially-visible page), falling back
 * to the frame's active page or status page when the reported page is not in the current frame.
 */
internal fun resolveContinuousSceneMetricsPageId(
    reportedActiveKey: Long?,
    statusPageId: PageId,
    frameActivePageId: PageId?,
    visiblePageIds: Collection<PageId>,
): PageId? {
    val candidates = listOfNotNull(
        reportedActiveKey?.let(::PageId),
        frameActivePageId,
        statusPageId,
    )
    return candidates.firstOrNull { it in visiblePageIds }
}
