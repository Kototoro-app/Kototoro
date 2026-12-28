package org.skepsun.kototoro.reader.image

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.skepsun.kototoro.reader.domain.ReaderPhaseTrace
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode
import org.skepsun.kototoro.reader.ui.scaling.ReaderResampleFilter
import org.skepsun.kototoro.reader.ui.scaling.ReaderScalingDirection
import org.skepsun.kototoro.reader.ui.scaling.ReaderScalingResampler
import org.skepsun.kototoro.reader.ui.scaling.ReaderUpsamplingMode
import org.skepsun.kototoro.reader.ui.scaling.resolveReaderScalingDirection
import java.util.EnumMap
import java.util.LinkedHashMap
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Bundled reader scaling configuration passed into scene renderers and comparison surfaces.
 * Defaults to [ReaderUpsamplingMode.DEFAULT] and [ReaderDownsamplingMode.DEFAULT], keeping
 * Kototoro's existing draw path untouched until the user opts in.
 */
@Stable
data class ReaderScalingConfig(
    val upsampling: ReaderUpsamplingMode = ReaderUpsamplingMode.DEFAULT,
    val downsampling: ReaderDownsamplingMode = ReaderDownsamplingMode.DEFAULT,
) {
    val isDefault: Boolean
        get() = upsampling == ReaderUpsamplingMode.DEFAULT && downsampling == ReaderDownsamplingMode.DEFAULT

    companion object {
        val Default = ReaderScalingConfig()
    }
}

/**
 * Bounded, off-UI-thread cache for CPU resampling fallbacks (`Lanczos3`, `EWA Robidoux`,
 * `Fractional Area`, and pre-API-33 `Bicubic (AR)`) and owner-scoped holder for API 33+
 * live GPU AGSL `RuntimeShader` state.
 *
 * Design guarantees:
 * - Never blocks the UI thread: CPU misses draw immediately (using live GPU `Area` interim when
 *   eligible on API 33+, or the caller's default draw quality) and schedule background work on
 *   [Dispatchers.Default].
 * - Coalesces duplicate requests for the same `(bitmap, srcRect, sampleRect, continuousSpan, dstSize, filter)` key.
 * - Enforces strict pixel and byte ceilings ([MAX_CACHE_BYTES], [MAX_SOURCE_PIXELS]) so large
 *   strips cannot trigger OOM.
 * - Drops all GPU shader/bitmap bindings on [clear] (reader/preview close or return to `DEFAULT`)
 *   and sweeps offscreen per-frame `BitmapShader` wrappers on [beginDraw].
 * - Exposes [revision] so draw-phase bridges can invalidate without triggering recomposition.
 */
@Stable
internal class ReaderScaledBitmapCache(
    private val scope: CoroutineScope,
    private val maxCacheBytes: Long = MAX_CACHE_BYTES,
    private val maxCacheEntries: Int = MAX_CACHE_ENTRIES,
    private val settleDebounceMs: Long = SETTLE_DEBOUNCE_MS,
    private val beforeResampleHook: (suspend () -> Unit)? = null,
) {
    /**
     * Stable key backed by the underlying [Bitmap]'s monotonic identity token + [Bitmap.getGenerationId],
     * so fresh Compose `asImageBitmap()` wrappers over the same resident tile always hit the same entry.
     */
    data class CacheKey(
        val bitmapToken: Long,
        val bitmapGenerationId: Int,
        val srcLeft: Int,
        val srcTop: Int,
        val srcWidth: Int,
        val srcHeight: Int,
        val sampleLeft: Int,
        val sampleTop: Int,
        val sampleWidth: Int,
        val sampleHeight: Int,
        val dstWidth: Int,
        val dstHeight: Int,
        val filter: ReaderResampleFilter,
        val srcOriginXBits: Int = canonicalFloatBits(srcLeft.toFloat()),
        val srcOriginYBits: Int = canonicalFloatBits(srcTop.toFloat()),
        val srcSpanWidthBits: Int = canonicalFloatBits(srcWidth.toFloat()),
        val srcSpanHeightBits: Int = canonicalFloatBits(srcHeight.toFloat()),
    )

    // A slot reserves space before its worker starts. Identity also guards publication after
    // cancellation, eviction or clear(), even if the same key has already been admitted again.
    private class Slot(val bytes: Long, var draw: Long) {
        var image: ImageBitmap? = null
        var job: Job? = null
    }

    private val lock = Any()
    private val slots = LinkedHashMap<CacheKey, Slot>(32, 0.75f, true)
    private var reservedBytes = 0L
    private var draw = 0L
    @Volatile
    private var currentDrawFrame = 0L
    private var lastDrawingTime: Long? = null
    private val resampleSemaphore = Semaphore(permits = 1)
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _scheduledCount = AtomicLong(0L)
    private val _completedCount = AtomicLong(0L)
    private val _cancelledCount = AtomicLong(0L)
    private val _cacheHitCount = AtomicLong(0L)
    private val _rejectedBudgetCount = AtomicLong(0L)

    // Owner-scoped GPU RuntimeShader / BitmapShader binding holder (API 33+), cleared on clear()
    // so switching filters, returning to Default, or closing the reader/preview never leaves
    // hardware/software page bitmaps pinned in a ThreadLocal.
    private var gpuShaderHolder: Any? = null

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    internal fun obtainGpuShaderHolder(): ReaderScalingShaderHolder {
        val existing = gpuShaderHolder as? ReaderScalingShaderHolder
        if (existing != null) return existing
        return ReaderScalingShaderHolder(initialFrameId = currentDrawFrame).also { gpuShaderHolder = it }
    }

    internal val hasActiveGpuShaderBinding: Boolean
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.hasBoundBitmap == true
        } else {
            false
        }

    internal val activeGpuBitmapToken: Long
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.boundBitmapToken ?: -1L
        } else {
            -1L
        }

    internal val activeGpuShaderKind: GpuShaderKind?
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.currentShaderKind
        } else {
            null
        }

    internal val gpuBitmapShaderAllocationCount: Long
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.bitmapShaderAllocationCount ?: 0L
        } else {
            0L
        }

    internal val gpuRuntimeShaderAllocationCount: Long
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.runtimeShaderAllocationCount ?: 0L
        } else {
            0L
        }

    val scheduledCount: Long get() = _scheduledCount.get()
    val completedCount: Long get() = _completedCount.get()
    val cancelledCount: Long get() = _cancelledCount.get()
    val cacheHitCount: Long get() = _cacheHitCount.get()
    val rejectedBudgetCount: Long get() = _rejectedBudgetCount.get()
    val cachedEntryCount: Int get() = synchronized(lock) { slots.values.count { it.image != null } }

    @Volatile
    private var listener: (() -> Unit)? = null

    fun setInvalidationListener(onReady: (() -> Unit)?) {
        listener = onReady
    }

    /** Scene renderers visit all visible tiles in one draw. Sibling preview canvases share the view's drawing time. */
    fun beginDraw(drawingTime: Long? = null) {
        val advancedDraw = synchronized(lock) {
            if (drawingTime == null || lastDrawingTime != drawingTime) {
                draw++
                currentDrawFrame = draw
                lastDrawingTime = drawingTime
                draw
            } else {
                null
            }
        }
        if (advancedDraw != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.onBeginDraw(advancedDraw)
        }
    }

    fun getOrSchedule(
        source: ImageBitmap,
        srcOffset: IntOffset,
        srcSize: IntSize,
        dstWidth: Int,
        dstHeight: Int,
        filter: ReaderResampleFilter,
        scheduleOnMiss: Boolean = true,
        sampleOffset: IntOffset = srcOffset,
        sampleSize: IntSize = srcSize,
        srcOriginX: Float = srcOffset.x.toFloat(),
        srcOriginY: Float = srcOffset.y.toFloat(),
        srcSpanWidth: Float = srcSize.width.toFloat(),
        srcSpanHeight: Float = srcSize.height.toFloat(),
    ): ImageBitmap? {
        if (dstWidth <= 0 || dstHeight <= 0 || srcSize.width <= 0 || srcSize.height <= 0) return null
        if (dstWidth > MAX_TARGET_EDGE_PX || dstHeight > MAX_TARGET_EDGE_PX) {
            if (scheduleOnMiss) _rejectedBudgetCount.incrementAndGet()
            return null
        }
        if (srcSize.width.toLong() * srcSize.height.toLong() > MAX_SOURCE_PIXELS) {
            if (scheduleOnMiss) _rejectedBudgetCount.incrementAndGet()
            return null
        }
        val targetPixels = dstWidth.toLong() * dstHeight.toLong()
        val estimatedBytes = targetPixels * 4L
        if (targetPixels > MAX_TARGET_PIXELS || estimatedBytes > maxCacheBytes || maxCacheEntries <= 0) {
            if (scheduleOnMiss) _rejectedBudgetCount.incrementAndGet()
            return null
        }

        val androidBitmap = runCatching { source.asAndroidBitmap() }.getOrNull() ?: return null
        if (androidBitmap.isRecycled) return null

        val bitmapToken = stableBitmapToken(androidBitmap)
        val key = CacheKey(
            bitmapToken = bitmapToken,
            bitmapGenerationId = androidBitmap.generationId,
            srcLeft = srcOffset.x,
            srcTop = srcOffset.y,
            srcWidth = srcSize.width,
            srcHeight = srcSize.height,
            sampleLeft = sampleOffset.x,
            sampleTop = sampleOffset.y,
            sampleWidth = sampleSize.width,
            sampleHeight = sampleSize.height,
            dstWidth = dstWidth,
            dstHeight = dstHeight,
            filter = filter,
            srcOriginXBits = canonicalFloatBits(srcOriginX),
            srcOriginYBits = canonicalFloatBits(srcOriginY),
            srcSpanWidthBits = canonicalFloatBits(srcSpanWidth),
            srcSpanHeightBits = canonicalFloatBits(srcSpanHeight),
        )

        synchronized(lock) {
            slots[key]?.let { hit ->
                hit.draw = draw
                if (hit.image != null) _cacheHitCount.incrementAndGet()
                return hit.image
            }
            if (!scheduleOnMiss) return null

            // During zoom the same region can request a new output size before the old job starts.
            val previous = slots.entries.firstOrNull { (other, slot) ->
                slot.job != null && slot.draw != draw && other.bitmapToken == key.bitmapToken &&
                    other.srcLeft == key.srcLeft && other.srcTop == key.srcTop &&
                    other.srcWidth == key.srcWidth && other.srcHeight == key.srcHeight
            }
            if (previous != null) removeSlot(previous.key)

            // Earlier visible tiles have priority until the next draw. Evict offscreen slots,
            // including pending work, only if the new output can actually be admitted.
            if (reservedBytes + estimatedBytes > maxCacheBytes || slots.size >= maxCacheEntries) {
                var visibleBytes = 0L
                var visibleCount = 0
                for (slot in slots.values) {
                    if (slot.draw == draw) {
                        visibleBytes += slot.bytes
                        visibleCount++
                    }
                }
                if (visibleCount >= maxCacheEntries || visibleBytes + estimatedBytes > maxCacheBytes) {
                    _rejectedBudgetCount.incrementAndGet()
                    return null
                }
                while (reservedBytes + estimatedBytes > maxCacheBytes || slots.size >= maxCacheEntries) {
                    removeSlot(slots.entries.first { it.value.draw != draw }.key)
                }
            }

            val slot = Slot(estimatedBytes, draw)
            slots[key] = slot
            reservedBytes += estimatedBytes
            _scheduledCount.incrementAndGet()
            slot.job = scope.launch(Dispatchers.Default) {
                if (settleDebounceMs > 0L) delay(settleDebounceMs)
                resampleSemaphore.withPermit {
                    beforeResampleHook?.invoke()
                    ensureActive()
                    val logTiming = BuildConfig.DEBUG && Log.isLoggable(SCALING_ENGINE_TAG, Log.DEBUG)
                    val startedNs = if (logTiming) System.nanoTime() else 0L
                    val bitmap = try {
                        ReaderPhaseTrace.section(ReaderPhaseTrace.RESAMPLE) {
                            resampleAndroidBitmap(
                                bitmap = androidBitmap,
                                srcOffset = srcOffset,
                                srcSize = srcSize,
                                dstWidth = dstWidth,
                                dstHeight = dstHeight,
                                filter = filter,
                                parallel = true,
                                sampleOffset = sampleOffset,
                                sampleSize = sampleSize,
                                srcOriginX = srcOriginX,
                                srcOriginY = srcOriginY,
                                srcSpanWidth = srcSpanWidth,
                                srcSpanHeight = srcSpanHeight,
                            )
                        }
                    } catch (_: OutOfMemoryError) {
                        null
                    } ?: return@withPermit
                    synchronized(lock) {
                        if (slots[key] !== slot || bitmap.allocationByteCount.toLong() > slot.bytes) {
                            bitmap.recycle()
                            return@withPermit
                        }
                        slot.image = bitmap.asImageBitmap()
                        slot.job = null
                        _completedCount.incrementAndGet()
                        _revision.value += 1L
                    }
                    if (logTiming) {
                        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000.0
                        Log.d(SCALING_ENGINE_TAG, "resampled ${srcSize.width}x${srcSize.height} -> ${dstWidth}x$dstHeight in ${elapsedMs}ms")
                    }
                    listener?.invoke()
                }
            }.also { job ->
                job.invokeOnCompletion { cause ->
                    if (cause is CancellationException) _cancelledCount.incrementAndGet()
                    synchronized(lock) {
                        if (slots[key] === slot) {
                            slot.job = null
                            if (slot.image == null) removeSlot(key)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun removeSlot(key: CacheKey) {
        val slot = slots.remove(key) ?: return
        reservedBytes -= slot.bytes
        slot.job?.cancel()
    }

    fun clear() {
        synchronized(lock) {
            val jobs = slots.values.mapNotNull { it.job }
            slots.clear()
            reservedBytes = 0L
            jobs.forEach { it.cancel() }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (gpuShaderHolder as? ReaderScalingShaderHolder)?.release()
        }
        gpuShaderHolder = null
    }

    companion object {
        private const val MAX_CACHE_BYTES = 36L * 1024L * 1024L // 36 MiB bounded working set (fits Fold wide spreads)
        private const val MAX_CACHE_ENTRIES = 32 // supports multi-tile viewports without thrashing
        private const val MAX_SOURCE_PIXELS = 24_000_000L // 24 MP cap per single resize job
        private const val MAX_TARGET_PIXELS = 8_500_000L // <=34 MiB ARGB_8888 output cap (e.g. 3072x2184 Fit-to-Height)
        private const val MAX_TARGET_EDGE_PX = 4096
        private const val SETTLE_DEBOUNCE_MS = 60L
        private const val SCALING_ENGINE_TAG = "ReaderScalingEngine"

        private val tokenLock = Any()
        private val bitmapTokens = WeakHashMap<Bitmap, Long>()
        private val nextBitmapToken = AtomicLong(1L)

        internal fun stableBitmapToken(bitmap: Bitmap): Long = synchronized(tokenLock) {
            bitmapTokens[bitmap] ?: nextBitmapToken.getAndIncrement().also { bitmapTokens[bitmap] = it }
        }

        internal fun canonicalFloatBits(value: Float): Int = (if (value == 0f) 0f else value).toBits()
    }
}

/**
 * Cooperatively cancellable helper executing [ReaderScalingResampler.prepareArgbResample] against an
 * Android [Bitmap] (safely handling hardware bitmaps and sub-rectangles) with streaming per-row reads
 * and structured-concurrency parallel row chunking (no `runBlocking`).
 */
internal suspend fun resampleAndroidBitmap(
    bitmap: Bitmap,
    srcOffset: IntOffset,
    srcSize: IntSize,
    dstWidth: Int,
    dstHeight: Int,
    filter: ReaderResampleFilter,
    parallel: Boolean = true,
    sampleOffset: IntOffset = srcOffset,
    sampleSize: IntSize = srcSize,
    srcOriginX: Float = srcOffset.x.toFloat(),
    srcOriginY: Float = srcOffset.y.toFloat(),
    srcSpanWidth: Float = srcSize.width.toFloat(),
    srcSpanHeight: Float = srcSize.height.toFloat(),
): Bitmap? {
    if (bitmap.isRecycled || srcSize.width <= 0 || srcSize.height <= 0 || dstWidth <= 0 || dstHeight <= 0) {
        return null
    }
    val safeLeft = srcOffset.x.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
    val safeTop = srcOffset.y.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
    val safeW = srcSize.width.coerceAtMost(bitmap.width - safeLeft)
    val safeH = srcSize.height.coerceAtMost(bitmap.height - safeTop)
    if (safeW <= 0 || safeH <= 0) return null

    // Clamp optional decoded tile seam-padding bounds to valid bitmap coordinates enclosing srcRect.
    val safeSampleLeft = sampleOffset.x.coerceIn(0, safeLeft)
    val safeSampleTop = sampleOffset.y.coerceIn(0, safeTop)
    val safeSampleRight = (sampleOffset.x + sampleSize.width).coerceIn(safeLeft + safeW, bitmap.width)
    val safeSampleBottom = (sampleOffset.y + sampleSize.height).coerceIn(safeTop + safeH, bitmap.height)
    val padLeft = (safeLeft - safeSampleLeft).coerceAtLeast(0)
    val padTop = (safeTop - safeSampleTop).coerceAtLeast(0)
    val padRight = (safeSampleRight - (safeLeft + safeW)).coerceAtLeast(0)
    val padBottom = (safeSampleBottom - (safeTop + safeH)).coerceAtLeast(0)
    val readWidth = safeW + padLeft + padRight
    val safeSpanW = srcSpanWidth.takeIf { it.isFinite() && it > 0f } ?: safeW.toFloat()
    val safeSpanH = srcSpanHeight.takeIf { it.isFinite() && it > 0f } ?: safeH.toFloat()
    val fractionalOffsetX = if (srcOriginX.isFinite()) srcOriginX - safeLeft.toFloat() else 0f
    val fractionalOffsetY = if (srcOriginY.isFinite()) srcOriginY - safeTop.toFloat() else 0f

    val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
        runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
    } else if (bitmap.config != Bitmap.Config.ARGB_8888) {
        runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
    } else {
        bitmap
    }
    val ownedCopy = readable !== bitmap
    try {
        val plan = ReaderScalingResampler.prepareArgbResample(
            srcW = safeW,
            srcH = safeH,
            dstW = dstWidth,
            dstH = dstHeight,
            filter = filter,
            padLeft = padLeft,
            padTop = padTop,
            padRight = padRight,
            padBottom = padBottom,
            srcOffsetX = fractionalOffsetX,
            srcOffsetY = fractionalOffsetY,
            srcSpanW = safeSpanW,
            srcSpanH = safeSpanH,
        )
        val dstPixels = IntArray(dstWidth * dstHeight)
        val readSourceRow: (Int, IntArray) -> Unit = { sy, rowOut ->
            readable.getPixels(rowOut, 0, readWidth, safeSampleLeft, safeSampleTop + sy, readWidth, 1)
        }
        if (parallel && safeW.toLong() * safeH.toLong() >= 120_000L && dstHeight >= 2) {
            val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 4).coerceAtMost(dstHeight)
            val chunk = (dstHeight + workers - 1) / workers
            coroutineScope {
                (0 until workers).mapNotNull { w ->
                    val start = w * chunk
                    val end = minOf(dstHeight, start + chunk)
                    if (start < end) {
                        async(Dispatchers.Default) {
                            plan.executeRowRange(
                                yStart = start,
                                yEnd = end,
                                dst = dstPixels,
                                readSourceRow = readSourceRow,
                                checkCancelled = { ensureActive() },
                                workerCount = workers,
                            )
                        }
                    } else {
                        null
                    }
                }.awaitAll()
            }
        } else {
            coroutineScope {
                plan.executeRowRange(
                    yStart = 0,
                    yEnd = dstHeight,
                    dst = dstPixels,
                    readSourceRow = readSourceRow,
                    checkCancelled = { ensureActive() },
                    workerCount = 1,
                )
            }
        }
        return Bitmap.createBitmap(dstPixels, dstWidth, dstHeight, Bitmap.Config.ARGB_8888)
    } catch (error: IllegalStateException) {
        // The tile store can release a scrolled-off tile between two background row reads.
        if (!readable.isRecycled || error is CancellationException) throw error
        return null
    } finally {
        if (ownedCopy) {
            readable.recycle()
        }
    }
}

/**
 * Execution path chosen for a downsampling draw call, shared between JVM unit tests and
 * [drawScaledReaderImage] as a single source of truth.
 */
internal enum class DownsamplingExecutionPath {
    DEFAULT,
    GPU_AREA,
    GPU_EWA_ROBIDOUX,
    GPU_LANCZOS3,
    CPU_CACHE_WITH_GPU_AREA_INTERIM,
    CPU_CACHE_WITH_DEFAULT_INTERIM,
}

internal const val MAX_GPU_AREA_RATIO: Float = 4.0f
internal const val MAX_GPU_EWA_RATIO: Float = 2.0f
internal const val MAX_GPU_LANCZOS3_RATIO: Float = 1.5f

/**
 * Resolves whether a downsampling draw executes live on the GPU via AGSL `RuntimeShader`
 * (API 33+) or falls back to [ReaderScaledBitmapCache] CPU resampling (with live GPU `Area`
 * interim when `max(scaleX, scaleY) <= MAX_GPU_AREA_RATIO` on API 33+).
 */
internal fun resolveDownsamplingExecutionPath(
    mode: ReaderDownsamplingMode,
    srcWidth: Float,
    srcHeight: Float,
    effectiveDstWidth: Float,
    effectiveDstHeight: Float,
    apiLevel: Int = Build.VERSION.SDK_INT,
    forceCpuDownsamplingFallback: Boolean = false,
): DownsamplingExecutionPath {
    if (mode == ReaderDownsamplingMode.DEFAULT) return DownsamplingExecutionPath.DEFAULT
    val gpuAvailable = apiLevel >= Build.VERSION_CODES.TIRAMISU && !forceCpuDownsamplingFallback
    if (!gpuAvailable) return DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM
    if (srcWidth <= 0f || srcHeight <= 0f || effectiveDstWidth <= 0f || effectiveDstHeight <= 0f) {
        return DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM
    }
    val maxRatio = maxOf(srcWidth / effectiveDstWidth, srcHeight / effectiveDstHeight)
    return when (mode) {
        ReaderDownsamplingMode.DEFAULT -> DownsamplingExecutionPath.DEFAULT
        ReaderDownsamplingMode.AREA -> {
            if (maxRatio <= MAX_GPU_AREA_RATIO) {
                DownsamplingExecutionPath.GPU_AREA
            } else {
                DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM
            }
        }
        ReaderDownsamplingMode.EWA_ROBIDOUX -> {
            if (maxRatio <= MAX_GPU_EWA_RATIO) {
                DownsamplingExecutionPath.GPU_EWA_ROBIDOUX
            } else if (maxRatio <= MAX_GPU_AREA_RATIO) {
                DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM
            } else {
                DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM
            }
        }
        ReaderDownsamplingMode.LANCZOS3 -> {
            if (maxRatio <= MAX_GPU_LANCZOS3_RATIO) {
                DownsamplingExecutionPath.GPU_LANCZOS3
            } else if (maxRatio <= MAX_GPU_AREA_RATIO) {
                DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM
            } else {
                DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM
            }
        }
    }
}

/**
 * Computes the rounded physical pixel dimensions for a resample request and cache key when the
 * drawing canvas is zoomed by [canvasScale], while the layout destination rectangle remains in
 * unzoomed canvas coordinates.
 */
internal fun resolvePhysicalResampleTarget(
    dstSize: IntSize,
    canvasScale: Float,
): IntSize {
    val safeScale = canvasScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    return IntSize(
        width = kotlin.math.round(dstSize.width * safeScale).toInt().coerceAtLeast(1),
        height = kotlin.math.round(dstSize.height * safeScale).toInt().coerceAtLeast(1),
    )
}

/**
 * Draws [image] (sub-rect `[srcOffset, srcSize]`, optional seam-padded `[sampleOffset, sampleSize]`,
 * and continuous source mapping `[srcOriginX/Y, srcSpanWidth/Height]`) into `[dstOffset, dstSize]`
 * applying the active [ReaderScalingConfig]:
 * - Default mode: identical to Compose `drawImage(..., filterQuality = defaultFilterQuality)`.
 * - 1:1 aligned pixels: passes source pixels through with [FilterQuality.None].
 * - Upsampling (`BICUBIC_ANTI_RINGING`): live GPU AGSL `RuntimeShader` on API 33+ hardware
 *   canvases, with [ReaderScaledBitmapCache] CPU fallback on older APIs or software canvases.
 * - Downsampling (`AREA`, `EWA_ROBIDOUX`, `LANCZOS3`): live Linear-Light GPU AGSL `RuntimeShader`
 *   on API 33+ hardware canvases up to the calibrated per-filter ratio ceiling (`4.0×` / `2.0×` /
 *   `1.5×`) when settled (`isInteracting == false`), falling back to [ReaderScaledBitmapCache]
 *   CPU resampling (with live GPU `Area` interim up to `4.0×` on API 33+ when settled) above the
 *   ceiling, on API < 33, or on software canvases. During active gestures/flings/turns
 *   (`isInteracting == true`), serves any warm CPU cache hit 1:1 or draws [defaultFilterQuality]
 *   so 120 Hz multi-page transitions never stall on heavy multi-tap shaders.
 */
internal fun DrawScope.drawScaledReaderImage(
    image: ImageBitmap,
    srcOffset: IntOffset = IntOffset.Zero,
    srcSize: IntSize = IntSize(image.width, image.height),
    dstOffset: IntOffset,
    dstSize: IntSize,
    colorFilter: ColorFilter?,
    scalingConfig: ReaderScalingConfig,
    scaledCache: ReaderScaledBitmapCache? = null,
    isInteracting: Boolean = false,
    canvasScale: Float = 1f,
    defaultFilterQuality: FilterQuality = FilterQuality.Medium,
    forceCpuBicubicFallback: Boolean = false,
    forceCpuDownsamplingFallback: Boolean = false,
    sampleOffset: IntOffset = srcOffset,
    sampleSize: IntSize = srcSize,
    srcOriginX: Float = srcOffset.x.toFloat(),
    srcOriginY: Float = srcOffset.y.toFloat(),
    srcSpanWidth: Float = srcSize.width.toFloat(),
    srcSpanHeight: Float = srcSize.height.toFloat(),
) {
    if (scalingConfig.isDefault) {
        drawImage(
            image = image,
            srcOffset = srcOffset,
            srcSize = srcSize,
            dstOffset = dstOffset,
            dstSize = dstSize,
            colorFilter = colorFilter,
            filterQuality = defaultFilterQuality,
        )
        return
    }

    val safeCanvasScale = canvasScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    val effectiveDstW = dstSize.width * safeCanvasScale
    val effectiveDstH = dstSize.height * safeCanvasScale
    val continuousSrcW = srcSpanWidth.takeIf { it.isFinite() && it > 0f } ?: srcSize.width.toFloat()
    val continuousSrcH = srcSpanHeight.takeIf { it.isFinite() && it > 0f } ?: srcSize.height.toFloat()
    val direction = resolveReaderScalingDirection(
        srcWidth = continuousSrcW,
        srcHeight = continuousSrcH,
        dstWidth = effectiveDstW,
        dstHeight = effectiveDstH,
    )

    when (direction) {
        ReaderScalingDirection.IDENTITY_1_TO_1 -> {
            drawImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = dstOffset,
                dstSize = dstSize,
                colorFilter = colorFilter,
                filterQuality = FilterQuality.None,
            )
        }

        ReaderScalingDirection.UPSAMPLING -> when (scalingConfig.upsampling) {
            ReaderUpsamplingMode.DEFAULT -> drawImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = dstOffset,
                dstSize = dstSize,
                colorFilter = colorFilter,
                filterQuality = defaultFilterQuality,
            )

            ReaderUpsamplingMode.NEAREST -> drawImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = dstOffset,
                dstSize = dstSize,
                colorFilter = colorFilter,
                filterQuality = FilterQuality.None,
            )

            ReaderUpsamplingMode.BILINEAR -> drawImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = dstOffset,
                dstSize = dstSize,
                colorFilter = colorFilter,
                filterQuality = FilterQuality.Low,
            )

            ReaderUpsamplingMode.BICUBIC_ANTI_RINGING -> {
                val drawnWithShader = if (!forceCpuBicubicFallback && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    drawWithAntiRingingBicubicShader(
                        image = image,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        srcOriginX = srcOriginX,
                        srcOriginY = srcOriginY,
                        srcSpanWidth = continuousSrcW,
                        srcSpanHeight = continuousSrcH,
                        sampleOffset = sampleOffset,
                        sampleSize = sampleSize,
                        dstOffset = dstOffset,
                        dstSize = dstSize,
                        colorFilter = colorFilter,
                        scaledCache = scaledCache,
                    )
                } else {
                    false
                }
                if (!drawnWithShader) {
                    val physicalTarget = resolvePhysicalResampleTarget(dstSize, safeCanvasScale)
                    val cached = scaledCache?.getOrSchedule(
                        source = image,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        dstWidth = physicalTarget.width,
                        dstHeight = physicalTarget.height,
                        filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                        scheduleOnMiss = !isInteracting,
                        sampleOffset = sampleOffset,
                        sampleSize = sampleSize,
                        srcOriginX = srcOriginX,
                        srcOriginY = srcOriginY,
                        srcSpanWidth = continuousSrcW,
                        srcSpanHeight = continuousSrcH,
                    )
                    if (cached != null) {
                        drawImage(
                            image = cached,
                            dstOffset = dstOffset,
                            dstSize = dstSize,
                            colorFilter = colorFilter,
                            filterQuality = FilterQuality.None,
                        )
                    } else {
                        drawImage(
                            image = image,
                            srcOffset = srcOffset,
                            srcSize = srcSize,
                            dstOffset = dstOffset,
                            dstSize = dstSize,
                            colorFilter = colorFilter,
                            filterQuality = defaultFilterQuality,
                        )
                    }
                }
            }
        }

        ReaderScalingDirection.DOWNSAMPLING -> {
            val mode = scalingConfig.downsampling
            val path = resolveDownsamplingExecutionPath(
                mode = mode,
                srcWidth = continuousSrcW,
                srcHeight = continuousSrcH,
                effectiveDstWidth = effectiveDstW,
                effectiveDstHeight = effectiveDstH,
                forceCpuDownsamplingFallback = forceCpuDownsamplingFallback,
            )
            when (path) {
                DownsamplingExecutionPath.DEFAULT -> drawImage(
                    image = image,
                    srcOffset = srcOffset,
                    srcSize = srcSize,
                    dstOffset = dstOffset,
                    dstSize = dstSize,
                    colorFilter = colorFilter,
                    filterQuality = defaultFilterQuality,
                )

                DownsamplingExecutionPath.GPU_AREA,
                DownsamplingExecutionPath.GPU_EWA_ROBIDOUX,
                DownsamplingExecutionPath.GPU_LANCZOS3,
                -> {
                    if (isInteracting) {
                        // Keep active drags, flings, and multi-page swipe transitions locked at
                        // 120 Hz; Compose redraws one settled frame as soon as interaction ends.
                        drawImage(
                            image = image,
                            srcOffset = srcOffset,
                            srcSize = srcSize,
                            dstOffset = dstOffset,
                            dstSize = dstSize,
                            colorFilter = colorFilter,
                            filterQuality = defaultFilterQuality,
                        )
                    } else {
                        val gpuKind = when (path) {
                            DownsamplingExecutionPath.GPU_AREA -> GpuDownsampleKind.AREA
                            DownsamplingExecutionPath.GPU_EWA_ROBIDOUX -> GpuDownsampleKind.EWA_ROBIDOUX
                            else -> GpuDownsampleKind.LANCZOS3
                        }
                        val drawnWithShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            drawWithDownsampleShader(
                                kind = gpuKind,
                                image = image,
                                srcOffset = srcOffset,
                                srcSize = srcSize,
                                srcOriginX = srcOriginX,
                                srcOriginY = srcOriginY,
                                srcSpanWidth = continuousSrcW,
                                srcSpanHeight = continuousSrcH,
                                sampleOffset = sampleOffset,
                                sampleSize = sampleSize,
                                dstOffset = dstOffset,
                                dstSize = dstSize,
                                effectiveDstWidth = effectiveDstW,
                                effectiveDstHeight = effectiveDstH,
                                colorFilter = colorFilter,
                                scaledCache = scaledCache,
                            )
                        } else {
                            false
                        }
                        if (!drawnWithShader) {
                            drawDownsampledViaCpuCache(
                                mode = mode,
                                image = image,
                                srcOffset = srcOffset,
                                srcSize = srcSize,
                                srcOriginX = srcOriginX,
                                srcOriginY = srcOriginY,
                                srcSpanWidth = continuousSrcW,
                                srcSpanHeight = continuousSrcH,
                                sampleOffset = sampleOffset,
                                sampleSize = sampleSize,
                                dstOffset = dstOffset,
                                dstSize = dstSize,
                                effectiveDstWidth = effectiveDstW,
                                effectiveDstHeight = effectiveDstH,
                                safeCanvasScale = safeCanvasScale,
                                colorFilter = colorFilter,
                                scaledCache = scaledCache,
                                isInteracting = isInteracting,
                                defaultFilterQuality = defaultFilterQuality,
                                useGpuAreaInterim = false,
                            )
                        }
                    }
                }

                DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM -> {
                    drawDownsampledViaCpuCache(
                        mode = mode,
                        image = image,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        srcOriginX = srcOriginX,
                        srcOriginY = srcOriginY,
                        srcSpanWidth = continuousSrcW,
                        srcSpanHeight = continuousSrcH,
                        sampleOffset = sampleOffset,
                        sampleSize = sampleSize,
                        dstOffset = dstOffset,
                        dstSize = dstSize,
                        effectiveDstWidth = effectiveDstW,
                        effectiveDstHeight = effectiveDstH,
                        safeCanvasScale = safeCanvasScale,
                        colorFilter = colorFilter,
                        scaledCache = scaledCache,
                        isInteracting = isInteracting,
                        defaultFilterQuality = defaultFilterQuality,
                        useGpuAreaInterim = true,
                    )
                }

                DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM -> {
                    drawDownsampledViaCpuCache(
                        mode = mode,
                        image = image,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        srcOriginX = srcOriginX,
                        srcOriginY = srcOriginY,
                        srcSpanWidth = continuousSrcW,
                        srcSpanHeight = continuousSrcH,
                        sampleOffset = sampleOffset,
                        sampleSize = sampleSize,
                        dstOffset = dstOffset,
                        dstSize = dstSize,
                        effectiveDstWidth = effectiveDstW,
                        effectiveDstHeight = effectiveDstH,
                        safeCanvasScale = safeCanvasScale,
                        colorFilter = colorFilter,
                        scaledCache = scaledCache,
                        isInteracting = isInteracting,
                        defaultFilterQuality = defaultFilterQuality,
                        useGpuAreaInterim = false,
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawDownsampledViaCpuCache(
    mode: ReaderDownsamplingMode,
    image: ImageBitmap,
    srcOffset: IntOffset,
    srcSize: IntSize,
    srcOriginX: Float,
    srcOriginY: Float,
    srcSpanWidth: Float,
    srcSpanHeight: Float,
    sampleOffset: IntOffset,
    sampleSize: IntSize,
    dstOffset: IntOffset,
    dstSize: IntSize,
    effectiveDstWidth: Float,
    effectiveDstHeight: Float,
    safeCanvasScale: Float,
    colorFilter: ColorFilter?,
    scaledCache: ReaderScaledBitmapCache?,
    isInteracting: Boolean,
    defaultFilterQuality: FilterQuality,
    useGpuAreaInterim: Boolean,
) {
    val filter = when (mode) {
        ReaderDownsamplingMode.AREA -> ReaderResampleFilter.AREA
        ReaderDownsamplingMode.EWA_ROBIDOUX -> ReaderResampleFilter.EWA_ROBIDOUX
        ReaderDownsamplingMode.LANCZOS3 -> ReaderResampleFilter.LANCZOS3
        ReaderDownsamplingMode.DEFAULT -> return
    }
    val physicalTarget = resolvePhysicalResampleTarget(dstSize, safeCanvasScale)
    val cached = scaledCache?.getOrSchedule(
        source = image,
        srcOffset = srcOffset,
        srcSize = srcSize,
        dstWidth = physicalTarget.width,
        dstHeight = physicalTarget.height,
        filter = filter,
        scheduleOnMiss = !isInteracting,
        sampleOffset = sampleOffset,
        sampleSize = sampleSize,
        srcOriginX = srcOriginX,
        srcOriginY = srcOriginY,
        srcSpanWidth = srcSpanWidth,
        srcSpanHeight = srcSpanHeight,
    )
    if (cached != null) {
        drawImage(
            image = cached,
            dstOffset = dstOffset,
            dstSize = dstSize,
            colorFilter = colorFilter,
            filterQuality = FilterQuality.None,
        )
        return
    }
    if (useGpuAreaInterim && !isInteracting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val drewInterim = drawWithDownsampleShader(
            kind = GpuDownsampleKind.AREA,
            image = image,
            srcOffset = srcOffset,
            srcSize = srcSize,
            srcOriginX = srcOriginX,
            srcOriginY = srcOriginY,
            srcSpanWidth = srcSpanWidth,
            srcSpanHeight = srcSpanHeight,
            sampleOffset = sampleOffset,
            sampleSize = sampleSize,
            dstOffset = dstOffset,
            dstSize = dstSize,
            effectiveDstWidth = effectiveDstWidth,
            effectiveDstHeight = effectiveDstHeight,
            colorFilter = colorFilter,
            scaledCache = scaledCache,
        )
        if (drewInterim) return
    }
    drawImage(
        image = image,
        srcOffset = srcOffset,
        srcSize = srcSize,
        dstOffset = dstOffset,
        dstSize = dstSize,
        colorFilter = colorFilter,
        filterQuality = defaultFilterQuality,
    )
}

internal enum class GpuShaderKind {
    BICUBIC_ANTI_RINGING,
    AREA,
    EWA_ROBIDOUX,
    LANCZOS3,
}

private enum class GpuDownsampleKind {
    AREA,
    EWA_ROBIDOUX,
    LANCZOS3,
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawWithDownsampleShader(
    kind: GpuDownsampleKind,
    image: ImageBitmap,
    srcOffset: IntOffset,
    srcSize: IntSize,
    srcOriginX: Float,
    srcOriginY: Float,
    srcSpanWidth: Float,
    srcSpanHeight: Float,
    sampleOffset: IntOffset,
    sampleSize: IntSize,
    dstOffset: IntOffset,
    dstSize: IntSize,
    effectiveDstWidth: Float,
    effectiveDstHeight: Float,
    colorFilter: ColorFilter?,
    scaledCache: ReaderScaledBitmapCache?,
): Boolean {
    if (dstSize.width <= 0 || dstSize.height <= 0 || srcSize.width <= 0 || srcSize.height <= 0) {
        return false
    }
    if (effectiveDstWidth <= 0f || effectiveDstHeight <= 0f || srcSpanWidth <= 0f || srcSpanHeight <= 0f) return false
    if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) return false
    val bitmap = runCatching { image.asAndroidBitmap() }.getOrNull() ?: return false
    if (bitmap.isRecycled) return false
    return runCatching {
        val holder = scaledCache?.obtainGpuShaderHolder() ?: ReaderScalingShaderHolder()
        val shaderKind = when (kind) {
            GpuDownsampleKind.AREA -> GpuShaderKind.AREA
            GpuDownsampleKind.EWA_ROBIDOUX -> GpuShaderKind.EWA_ROBIDOUX
            GpuDownsampleKind.LANCZOS3 -> GpuShaderKind.LANCZOS3
        }
        val shader = holder.acquireShader(shaderKind)
        val bitmapShader = holder.shaderForBitmap(bitmap, filterMode = BitmapShader.FILTER_MODE_NEAREST)
        val clampedSampleMinX = sampleOffset.x.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0)).toFloat()
        val clampedSampleMinY = sampleOffset.y.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0)).toFloat()
        val clampedSampleMaxX = (sampleOffset.x + sampleSize.width)
            .coerceIn(clampedSampleMinX.toInt() + 1, bitmap.width).toFloat()
        val clampedSampleMaxY = (sampleOffset.y + sampleSize.height)
            .coerceIn(clampedSampleMinY.toInt() + 1, bitmap.height).toFloat()
        shader.setInputShader("image", bitmapShader)
        shader.setFloatUniform("srcOrigin", srcOriginX, srcOriginY)
        shader.setFloatUniform("srcSize", srcSpanWidth, srcSpanHeight)
        shader.setFloatUniform("sampleMin", clampedSampleMinX + 0.5f, clampedSampleMinY + 0.5f)
        shader.setFloatUniform("sampleMax", clampedSampleMaxX - 0.5f, clampedSampleMaxY - 0.5f)
        shader.setFloatUniform("dstOrigin", dstOffset.x.toFloat(), dstOffset.y.toFloat())
        shader.setFloatUniform("dstSize", dstSize.width.toFloat(), dstSize.height.toFloat())
        shader.setFloatUniform("effectiveDstSize", effectiveDstWidth, effectiveDstHeight)
        holder.paint.shader = shader
        holder.paint.colorFilter = colorFilter?.asAndroidColorFilter()
        holder.dstRect.set(
            dstOffset.x.toFloat(),
            dstOffset.y.toFloat(),
            (dstOffset.x + dstSize.width).toFloat(),
            (dstOffset.y + dstSize.height).toFloat(),
        )
        try {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(holder.dstRect, holder.paint)
            }
        } finally {
            holder.paint.shader = null
            holder.paint.colorFilter = null
        }
        if (scaledCache == null) {
            holder.release()
        }
        true
    }.getOrDefault(false)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawWithAntiRingingBicubicShader(
    image: ImageBitmap,
    srcOffset: IntOffset,
    srcSize: IntSize,
    srcOriginX: Float,
    srcOriginY: Float,
    srcSpanWidth: Float,
    srcSpanHeight: Float,
    sampleOffset: IntOffset,
    sampleSize: IntSize,
    dstOffset: IntOffset,
    dstSize: IntSize,
    colorFilter: ColorFilter?,
    scaledCache: ReaderScaledBitmapCache?,
): Boolean {
    if (dstSize.width <= 0 || dstSize.height <= 0 || srcSize.width <= 0 || srcSize.height <= 0) {
        return false
    }
    if (srcSpanWidth <= 0f || srcSpanHeight <= 0f) return false
    if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) return false
    val bitmap = runCatching { image.asAndroidBitmap() }.getOrNull() ?: return false
    if (bitmap.isRecycled) return false
    return runCatching {
        val holder = scaledCache?.obtainGpuShaderHolder() ?: ReaderScalingShaderHolder()
        val shader = holder.acquireShader(GpuShaderKind.BICUBIC_ANTI_RINGING)
        val bitmapShader = holder.shaderForBitmap(bitmap, filterMode = BitmapShader.FILTER_MODE_NEAREST)
        val clampedSampleMinX = sampleOffset.x.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0)).toFloat()
        val clampedSampleMinY = sampleOffset.y.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0)).toFloat()
        val clampedSampleMaxX = (sampleOffset.x + sampleSize.width)
            .coerceIn(clampedSampleMinX.toInt() + 1, bitmap.width).toFloat()
        val clampedSampleMaxY = (sampleOffset.y + sampleSize.height)
            .coerceIn(clampedSampleMinY.toInt() + 1, bitmap.height).toFloat()
        shader.setInputShader("image", bitmapShader)
        shader.setFloatUniform("srcOrigin", srcOriginX, srcOriginY)
        shader.setFloatUniform("srcSize", srcSpanWidth, srcSpanHeight)
        shader.setFloatUniform("sampleMin", clampedSampleMinX + 0.5f, clampedSampleMinY + 0.5f)
        shader.setFloatUniform("sampleMax", clampedSampleMaxX - 0.5f, clampedSampleMaxY - 0.5f)
        shader.setFloatUniform("dstOrigin", dstOffset.x.toFloat(), dstOffset.y.toFloat())
        shader.setFloatUniform("dstSize", dstSize.width.toFloat(), dstSize.height.toFloat())
        holder.paint.shader = shader
        holder.paint.colorFilter = colorFilter?.asAndroidColorFilter()
        holder.dstRect.set(
            dstOffset.x.toFloat(),
            dstOffset.y.toFloat(),
            (dstOffset.x + dstSize.width).toFloat(),
            (dstOffset.y + dstSize.height).toFloat(),
        )
        try {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(holder.dstRect, holder.paint)
            }
        } finally {
            holder.paint.shader = null
            holder.paint.colorFilter = null
        }
        if (scaledCache == null) {
            holder.release()
        }
        true
    }.getOrDefault(false)
}

/**
 * Owner-scoped holder for API 33+ AGSL [RuntimeShader] and [BitmapShader] instances.
 *
 * Scopes both per-kind [RuntimeShader] and [BitmapShader] reuse to the active draw frame (via
 * [onBeginDraw]) so mixed-resolution spreads (e.g. one page on GPU Lanczos3 and its neighbour on
 * interim GPU Area) and multi-tile viewports avoid per-frame shader recompilation and JNI churn,
 * while automatically sweeping unused shaders and releasing pinned bitmaps after shader-free
 * frames, filter switches, or reader/preview disposal.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class ReaderScalingShaderHolder(
    initialFrameId: Long = 0L,
) {
    private class CachedBitmapShader(
        val genId: Int,
        val filterMode: Int,
        val shader: BitmapShader,
    )

    // Axis-aligned tile/page rects must explicitly disable edge anti-aliasing (Paint() defaults to
    // isAntiAlias = true on modern Android): under fractional zoom or pan, analytic edge coverage
    // blends background color through abutting tile seams (SRC_OVER).
    val paint = Paint().apply { isAntiAlias = false }
    val dstRect = RectF()

    private var activeKind: GpuShaderKind? = null
    private var frameId: Long = initialFrameId
    private var currentFrameRuntimeShaders = EnumMap<GpuShaderKind, RuntimeShader>(GpuShaderKind::class.java)
    private var prevFrameRuntimeShaders = EnumMap<GpuShaderKind, RuntimeShader>(GpuShaderKind::class.java)
    private var currentFrameShaders = HashMap<Long, CachedBitmapShader>(8)
    private var prevFrameShaders = HashMap<Long, CachedBitmapShader>(8)
    private var lastBitmapToken: Long = -1L
    private var _runtimeShaderAllocationCount: Long = 0L
    private var _bitmapShaderAllocationCount: Long = 0L

    val hasBoundBitmap: Boolean
        get() = currentFrameRuntimeShaders.isNotEmpty() ||
            prevFrameRuntimeShaders.isNotEmpty() ||
            currentFrameShaders.isNotEmpty() ||
            prevFrameShaders.isNotEmpty() ||
            paint.shader != null

    val boundBitmapToken: Long
        get() = lastBitmapToken

    val currentShaderKind: GpuShaderKind?
        get() = activeKind

    val runtimeShaderAllocationCount: Long
        get() = _runtimeShaderAllocationCount

    val bitmapShaderAllocationCount: Long
        get() = _bitmapShaderAllocationCount

    fun onBeginDraw(newFrameId: Long) {
        if (newFrameId == frameId) return
        // Sweep RuntimeShaders and BitmapShaders not used in the just-finished frame so evicted
        // pages/tiles and unused filter kinds are released on the next frame, while keeping
        // visible single- or mixed-filter spreads warm.
        prevFrameRuntimeShaders.clear()
        val swapRt = prevFrameRuntimeShaders
        prevFrameRuntimeShaders = currentFrameRuntimeShaders
        currentFrameRuntimeShaders = swapRt

        prevFrameShaders.clear()
        val swapBmp = prevFrameShaders
        prevFrameShaders = currentFrameShaders
        currentFrameShaders = swapBmp

        if (prevFrameRuntimeShaders.isEmpty() && prevFrameShaders.isEmpty()) {
            // The just-finished frame performed no AGSL draws; clear any remaining metadata/paint refs.
            paint.shader = null
            paint.colorFilter = null
            activeKind = null
            lastBitmapToken = -1L
        }
        frameId = newFrameId
    }

    fun acquireShader(kind: GpuShaderKind): RuntimeShader {
        currentFrameRuntimeShaders[kind]?.let {
            activeKind = kind
            return it
        }
        prevFrameRuntimeShaders.remove(kind)?.let {
            currentFrameRuntimeShaders[kind] = it
            activeKind = kind
            return it
        }
        // Construct before mutating state so a shader compilation error cannot leave holder state
        // out of sync. Without beginDraw() frame scoping (standalone one-off draws), switching
        // filters drops prior RuntimeShaders and BitmapShaders immediately.
        val created = RuntimeShader(shaderSource(kind))
        if (frameId == 0L) {
            paint.shader = null
            currentFrameRuntimeShaders.clear()
            prevFrameRuntimeShaders.clear()
            currentFrameShaders.clear()
            prevFrameShaders.clear()
            lastBitmapToken = -1L
        }
        _runtimeShaderAllocationCount++
        currentFrameRuntimeShaders[kind] = created
        activeKind = kind
        return created
    }

    fun shaderForBitmap(bitmap: Bitmap, filterMode: Int): BitmapShader {
        val token = ReaderScaledBitmapCache.stableBitmapToken(bitmap)
        val genId = bitmap.generationId
        val existingCurrent = currentFrameShaders[token]
        if (existingCurrent != null && existingCurrent.genId == genId && existingCurrent.filterMode == filterMode) {
            lastBitmapToken = token
            return existingCurrent.shader
        }
        val existingPrev = prevFrameShaders.remove(token)
        if (existingPrev != null && existingPrev.genId == genId && existingPrev.filterMode == filterMode) {
            currentFrameShaders[token] = existingPrev
            lastBitmapToken = token
            return existingPrev.shader
        }
        // Without beginDraw() frame scoping (e.g. standalone one-off draws), retain at most one
        // BitmapShader so switching pages immediately releases the previous page.
        if (frameId == 0L) {
            currentFrameShaders.clear()
            prevFrameShaders.clear()
        }
        return BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
            it.filterMode = filterMode
            _bitmapShaderAllocationCount++
            currentFrameShaders[token] = CachedBitmapShader(genId, filterMode, it)
            lastBitmapToken = token
        }
    }

    fun release() {
        paint.shader = null
        paint.colorFilter = null
        activeKind = null
        currentFrameRuntimeShaders.clear()
        prevFrameRuntimeShaders.clear()
        currentFrameShaders.clear()
        prevFrameShaders.clear()
        lastBitmapToken = -1L
    }

    companion object {
        private fun shaderSource(kind: GpuShaderKind): String = when (kind) {
            GpuShaderKind.BICUBIC_ANTI_RINGING -> BICUBIC_ANTI_RINGING_AGSL
            GpuShaderKind.AREA -> AREA_DOWNSAMPLE_AGSL
            GpuShaderKind.EWA_ROBIDOUX -> EWA_ROBIDOUX_DOWNSAMPLE_AGSL
            GpuShaderKind.LANCZOS3 -> LANCZOS3_DOWNSAMPLE_AGSL
        }

        // Uses AGSL's working-space intrinsics (toLinearSrgb / fromLinearSrgb) on straight RGB so
        // both encoded sRGB targets and linear-color-space render targets produce physically exact
        // linear-light downsampling, and recovers straight RGB from positive UNCLAMPED filtered
        // alpha before clamping output opacity so Lanczos negative-lobe alpha overshoot never
        // shifts constant ink color.
        private const val LINEAR_LIGHT_AGSL_HELPERS = """
            float4 decodeLinearPremul(half4 workingPremul) {
                float a = float(workingPremul.a);
                if (a <= 0.00001) return float4(0.0);
                if (abs(a - 1.0) <= 0.0001) {
                    return float4(float3(toLinearSrgb(workingPremul.rgb)), 1.0);
                }
                half3 straight = half3(float3(workingPremul.rgb) / a);
                return float4(float3(toLinearSrgb(straight)) * a, a);
            }

            half4 encodeWorkingPremul(float4 linearPremul) {
                float aRaw = linearPremul.a;
                if (aRaw <= 0.00001) return half4(0.0);
                float aOut = clamp(aRaw, 0.0, 1.0);
                float3 straightLin;
                if (abs(aRaw - 1.0) <= 0.0001) {
                    straightLin = linearPremul.rgb;
                } else {
                    straightLin = linearPremul.rgb / aRaw;
                }
                // Preserve out-of-sRGB linear components (e.g. Display-P3 primaries) across the
                // linear calculation and clamp only after converting back to the working space.
                half3 workingRgb = clamp(fromLinearSrgb(half3(straightLin)), half3(0.0), half3(1.0));
                return half4(workingRgb * half(aOut), half(aOut));
            }
        """

        private const val AREA_DOWNSAMPLE_AGSL = """
            uniform shader image;
            uniform float2 srcOrigin;
            uniform float2 srcSize;
            uniform float2 sampleMin;
            uniform float2 sampleMax;
            uniform float2 dstOrigin;
            uniform float2 dstSize;
            uniform float2 effectiveDstSize;
        """ + LINEAR_LIGHT_AGSL_HELPERS + """
            half4 main(float2 fragCoord) {
                float2 uv = (fragCoord - dstOrigin) / dstSize;
                float2 scale = max(float2(1.0), srcSize / effectiveDstSize);
                float2 centerEdge = srcOrigin + uv * srcSize;
                float2 leftEdge = centerEdge - 0.5 * scale;
                float2 rightEdge = centerEdge + 0.5 * scale;

                float2 first = floor(leftEdge);
                float2 last = max(first, ceil(rightEdge) - 1.0);
                int countX = int(clamp(last.x - first.x + 1.0, 1.0, 5.0));
                int countY = int(clamp(last.y - first.y + 1.0, 1.0, 5.0));

                float4 acc = float4(0.0);
                float sumW = 0.0;
                for (int ky = 0; ky < 5; ky++) {
                    if (ky >= countY) break;
                    float sy = first.y + float(ky);
                    float wy = max(0.0, min(rightEdge.y, sy + 1.0) - max(leftEdge.y, sy));
                    if (wy <= 0.0) continue;
                    float cy = clamp(sy + 0.5, sampleMin.y, sampleMax.y);
                    for (int kx = 0; kx < 5; kx++) {
                        if (kx >= countX) break;
                        float sx = first.x + float(kx);
                        float wx = max(0.0, min(rightEdge.x, sx + 1.0) - max(leftEdge.x, sx));
                        if (wx <= 0.0) continue;
                        float w = wx * wy;
                        float cx = clamp(sx + 0.5, sampleMin.x, sampleMax.x);
                        acc += decodeLinearPremul(image.eval(float2(cx, cy))) * w;
                        sumW += w;
                    }
                }

                if (sumW <= 0.000001) {
                    return image.eval(clamp(centerEdge, sampleMin, sampleMax));
                }
                return encodeWorkingPremul(acc / sumW);
            }
        """

        private const val EWA_ROBIDOUX_DOWNSAMPLE_AGSL = """
            uniform shader image;
            uniform float2 srcOrigin;
            uniform float2 srcSize;
            uniform float2 sampleMin;
            uniform float2 sampleMax;
            uniform float2 dstOrigin;
            uniform float2 dstSize;
            uniform float2 effectiveDstSize;
        """ + LINEAR_LIGHT_AGSL_HELPERS + """
            float robidouxWeight(float r) {
                if (r < 1.0) {
                    return ((1.1217842 * r - 1.9326764) * r * r) + 0.8739281;
                }
                if (r < 2.0) {
                    return (((-0.3739281 * r + 1.9326764) * r - 3.2435684) * r) + 1.7478561;
                }
                return 0.0;
            }

            half4 main(float2 fragCoord) {
                float2 uv = (fragCoord - dstOrigin) / dstSize;
                float2 scale = max(float2(1.0), srcSize / effectiveDstSize);
                float2 invScale = 1.0 / scale;
                float2 center = srcOrigin + uv * srcSize - 0.5;
                float2 support = 2.0 * scale;

                float2 first = floor(center - support) + 1.0;
                float2 last = floor(center + support);
                int countX = int(clamp(last.x - first.x + 1.0, 1.0, 9.0));
                int countY = int(clamp(last.y - first.y + 1.0, 1.0, 9.0));

                float4 acc = float4(0.0);
                float sumW = 0.0;
                for (int ky = 0; ky < 9; ky++) {
                    if (ky >= countY) break;
                    float sy = first.y + float(ky);
                    float dy = (sy - center.y) * invScale.y;
                    float dy2 = dy * dy;
                    if (dy2 >= 4.0) continue;
                    float cy = clamp(sy + 0.5, sampleMin.y, sampleMax.y);
                    for (int kx = 0; kx < 9; kx++) {
                        if (kx >= countX) break;
                        float sx = first.x + float(kx);
                        float dx = (sx - center.x) * invScale.x;
                        float r2 = dx * dx + dy2;
                        if (r2 >= 4.0) continue;
                        float w = robidouxWeight(sqrt(r2));
                        float cx = clamp(sx + 0.5, sampleMin.x, sampleMax.x);
                        acc += decodeLinearPremul(image.eval(float2(cx, cy))) * w;
                        sumW += w;
                    }
                }

                if (abs(sumW) <= 0.000001) {
                    return image.eval(clamp(center + 0.5, sampleMin, sampleMax));
                }
                return encodeWorkingPremul(acc / sumW);
            }
        """

        private const val LANCZOS3_DOWNSAMPLE_AGSL = """
            uniform shader image;
            uniform float2 srcOrigin;
            uniform float2 srcSize;
            uniform float2 sampleMin;
            uniform float2 sampleMax;
            uniform float2 dstOrigin;
            uniform float2 dstSize;
            uniform float2 effectiveDstSize;
        """ + LINEAR_LIGHT_AGSL_HELPERS + """
            float lanczos3Weight(float x) {
                float ax = abs(x);
                if (ax < 0.0001) return 1.0;
                if (ax >= 3.0) return 0.0;
                float pix = 3.14159265 * ax;
                return (sin(pix) / pix) * (sin(pix / 3.0) / (pix / 3.0));
            }

            half4 main(float2 fragCoord) {
                float2 uv = (fragCoord - dstOrigin) / dstSize;
                float2 scale = max(float2(1.0), srcSize / effectiveDstSize);
                float2 invScale = 1.0 / scale;
                float2 center = srcOrigin + uv * srcSize - 0.5;
                float2 support = 3.0 * scale;

                float2 first = floor(center - support) + 1.0;
                float2 last = floor(center + support);
                int countX = int(clamp(last.x - first.x + 1.0, 1.0, 10.0));
                int countY = int(clamp(last.y - first.y + 1.0, 1.0, 10.0));

                float wx[10];
                float sumWx = 0.0;
                for (int kx = 0; kx < 10; kx++) {
                    if (kx < countX) {
                        float w = lanczos3Weight((first.x + float(kx) - center.x) * invScale.x);
                        wx[kx] = w;
                        sumWx += w;
                    } else {
                        wx[kx] = 0.0;
                    }
                }

                float4 acc = float4(0.0);
                float sumWy = 0.0;
                for (int ky = 0; ky < 10; ky++) {
                    if (ky >= countY) break;
                    float sy = first.y + float(ky);
                    float wy = lanczos3Weight((sy - center.y) * invScale.y);
                    float cy = clamp(sy + 0.5, sampleMin.y, sampleMax.y);
                    float4 row = float4(0.0);
                    for (int kx = 0; kx < 10; kx++) {
                        if (kx >= countX) break;
                        float cx = clamp(first.x + float(kx) + 0.5, sampleMin.x, sampleMax.x);
                        row += decodeLinearPremul(image.eval(float2(cx, cy))) * wx[kx];
                    }
                    acc += row * wy;
                    sumWy += wy;
                }

                float norm = sumWx * sumWy;
                if (abs(norm) <= 0.000001) {
                    return image.eval(clamp(center + 0.5, sampleMin, sampleMax));
                }
                return encodeWorkingPremul(acc / norm);
            }
        """

        private const val BICUBIC_ANTI_RINGING_AGSL = """
            uniform shader image;
            uniform float2 srcOrigin;
            uniform float2 srcSize;
            uniform float2 sampleMin;
            uniform float2 sampleMax;
            uniform float2 dstOrigin;
            uniform float2 dstSize;

            float4 cubicWeights(float f) {
                float f2 = f * f;
                float f3 = f2 * f;
                return float4(
                    -0.5 * f3 + f2 - 0.5 * f,
                     1.5 * f3 - 2.5 * f2 + 1.0,
                    -1.5 * f3 + 2.0 * f2 + 0.5 * f,
                     0.5 * f3 - 0.5 * f2
                );
            }

            half4 main(float2 fragCoord) {
                float2 uv = (fragCoord - dstOrigin) / dstSize;
                float2 srcPos = srcOrigin + uv * srcSize - 0.5;
                float2 base = floor(srcPos);
                float2 f = srcPos - base;
                float4 wx = cubicWeights(f.x);
                float4 wy = cubicWeights(f.y);

                half4 sum = half4(0.0);
                for (int j = -1; j <= 2; j++) {
                    float sy = clamp(base.y + float(j) + 0.5, sampleMin.y, sampleMax.y);
                    half4 row = half4(0.0);
                    for (int i = -1; i <= 2; i++) {
                        float sx = clamp(base.x + float(i) + 0.5, sampleMin.x, sampleMax.x);
                        row += image.eval(float2(sx, sy)) * half(wx[i + 1]);
                    }
                    sum += row * half(wy[j + 1]);
                }

                float2 p00 = clamp(base + 0.5, sampleMin, sampleMax);
                float2 p11 = clamp(base + 1.5, sampleMin, sampleMax);
                half4 c00 = image.eval(float2(p00.x, p00.y));
                half4 c10 = image.eval(float2(p11.x, p00.y));
                half4 c01 = image.eval(float2(p00.x, p11.y));
                half4 c11 = image.eval(float2(p11.x, p11.y));
                half4 lo = min(min(c00, c10), min(c01, c11));
                half4 hi = max(max(c00, c10), max(c01, c11));
                return clamp(sum, lo, hi);
            }
        """
    }
}
