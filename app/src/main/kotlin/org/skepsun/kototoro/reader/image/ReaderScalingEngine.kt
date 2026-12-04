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
 * Bounded, off-UI-thread cache for high-quality separable downsampling (`Lanczos3` and
 * `Fractional Area`) and pre-API-33 CPU upsampling fallbacks.
 *
 * Design guarantees:
 * - Never blocks the UI thread: misses draw immediately with the existing bitmap and schedule
 *   background work on [Dispatchers.Default].
 * - Coalesces duplicate requests for the same `(bitmap, srcRect, dstSize, filter)` key.
 * - Enforces a strict pixel and byte ceiling ([MAX_CACHE_BYTES], [MAX_SOURCE_PIXELS]) so large
 *   strips cannot trigger OOM.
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
        val dstWidth: Int,
        val dstHeight: Int,
        val filter: ReaderResampleFilter,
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
    private var lastDrawingTime: Long? = null
    private val resampleSemaphore = Semaphore(permits = 1)
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _scheduledCount = AtomicLong(0L)
    private val _completedCount = AtomicLong(0L)
    private val _cancelledCount = AtomicLong(0L)
    private val _cacheHitCount = AtomicLong(0L)
    private val _rejectedBudgetCount = AtomicLong(0L)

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
        synchronized(lock) {
            if (drawingTime == null || lastDrawingTime != drawingTime) draw++
            lastDrawingTime = drawingTime
        }
    }

    fun getOrSchedule(
        source: ImageBitmap,
        srcOffset: IntOffset,
        srcSize: IntSize,
        dstWidth: Int,
        dstHeight: Int,
        filter: ReaderResampleFilter,
    ): ImageBitmap? {
        if (dstWidth <= 0 || dstHeight <= 0 || srcSize.width <= 0 || srcSize.height <= 0) return null
        if (dstWidth > MAX_TARGET_EDGE_PX || dstHeight > MAX_TARGET_EDGE_PX) {
            _rejectedBudgetCount.incrementAndGet()
            return null
        }
        if (srcSize.width.toLong() * srcSize.height.toLong() > MAX_SOURCE_PIXELS) {
            _rejectedBudgetCount.incrementAndGet()
            return null
        }
        val targetPixels = dstWidth.toLong() * dstHeight.toLong()
        val estimatedBytes = targetPixels * 4L
        if (targetPixels > MAX_TARGET_PIXELS || estimatedBytes > maxCacheBytes || maxCacheEntries <= 0) {
            _rejectedBudgetCount.incrementAndGet()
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
            dstWidth = dstWidth,
            dstHeight = dstHeight,
            filter = filter,
        )

        synchronized(lock) {
            slots[key]?.let { hit ->
                hit.draw = draw
                if (hit.image != null) _cacheHitCount.incrementAndGet()
                return hit.image
            }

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
    }

    companion object {
        private const val MAX_CACHE_BYTES = 24L * 1024L * 1024L // 24 MiB bounded working set
        private const val MAX_CACHE_ENTRIES = 32 // supports multi-tile viewports without thrashing
        private const val MAX_SOURCE_PIXELS = 24_000_000L // 24 MP cap per single resize job
        private const val MAX_TARGET_PIXELS = 6_000_000L // <=24 MiB ARGB_8888 output cap
        private const val MAX_TARGET_EDGE_PX = 4096
        private const val SETTLE_DEBOUNCE_MS = 60L
        private const val SCALING_ENGINE_TAG = "ReaderScalingEngine"

        private val tokenLock = Any()
        private val bitmapTokens = WeakHashMap<Bitmap, Long>()
        private val nextBitmapToken = AtomicLong(1L)

        internal fun stableBitmapToken(bitmap: Bitmap): Long = synchronized(tokenLock) {
            bitmapTokens[bitmap] ?: nextBitmapToken.getAndIncrement().also { bitmapTokens[bitmap] = it }
        }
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
): Bitmap? {
    if (bitmap.isRecycled || srcSize.width <= 0 || srcSize.height <= 0 || dstWidth <= 0 || dstHeight <= 0) {
        return null
    }
    val safeLeft = srcOffset.x.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
    val safeTop = srcOffset.y.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
    val safeW = srcSize.width.coerceAtMost(bitmap.width - safeLeft)
    val safeH = srcSize.height.coerceAtMost(bitmap.height - safeTop)
    if (safeW <= 0 || safeH <= 0) return null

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
        )
        val dstPixels = IntArray(dstWidth * dstHeight)
        val readSourceRow: (Int, IntArray) -> Unit = { sy, rowOut ->
            readable.getPixels(rowOut, 0, safeW, safeLeft, safeTop + sy, safeW, 1)
        }
        if (parallel && safeW.toLong() * safeH.toLong() >= 120_000L) {
            val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val chunk = (dstHeight + workers - 1) / workers
            coroutineScope {
                (0 until workers).mapNotNull { w ->
                    val start = w * chunk
                    val end = minOf(dstHeight, start + chunk)
                    if (start < end) {
                        async(Dispatchers.Default) {
                            plan.executeRowRange(start, end, dstPixels, readSourceRow) {
                                ensureActive()
                            }
                        }
                    } else {
                        null
                    }
                }.awaitAll()
            }
        } else {
            coroutineScope {
                plan.executeRowRange(0, dstHeight, dstPixels, readSourceRow) {
                    ensureActive()
                }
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
 * Draws [image] (sub-rect `[srcOffset, srcSize]`) into `[dstOffset, dstSize]` applying the active
 * [ReaderScalingConfig]:
 * - Default mode: identical to Compose `drawImage(..., filterQuality = FilterQuality.Medium)`.
 * - 1:1 aligned pixels: passes source pixels through with [FilterQuality.None].
 * - Upsampling (`BICUBIC_ANTI_RINGING`): real-time GPU AGSL `RuntimeShader` on API 33+ (zero extra
 *   bitmap memory, 120 FPS live during zoom/pan), with [ReaderScaledBitmapCache] CPU fallback on
 *   older APIs.
 * - Downsampling (`LANCZOS3`, `AREA`): serves the cached target-sized separable resampled bitmap
 *   drawn 1:1 (`FilterQuality.None`), falling back to immediate `FilterQuality.Medium` while the
 *   background job computes (or while [isInteracting] is true).
 */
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
    val direction = resolveReaderScalingDirection(
        srcWidth = srcSize.width.toFloat(),
        srcHeight = srcSize.height.toFloat(),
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
                        dstOffset = dstOffset,
                        dstSize = dstSize,
                        colorFilter = colorFilter,
                    )
                } else {
                    false
                }
                if (!drawnWithShader) {
                    val physicalTarget = resolvePhysicalResampleTarget(dstSize, safeCanvasScale)
                    val cached = if (!isInteracting) {
                        scaledCache?.getOrSchedule(
                            source = image,
                            srcOffset = srcOffset,
                            srcSize = srcSize,
                            dstWidth = physicalTarget.width,
                            dstHeight = physicalTarget.height,
                            filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                        )
                    } else {
                        null
                    }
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

        ReaderScalingDirection.DOWNSAMPLING -> when (scalingConfig.downsampling) {
            ReaderDownsamplingMode.DEFAULT -> drawImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = dstOffset,
                dstSize = dstSize,
                colorFilter = colorFilter,
                filterQuality = defaultFilterQuality,
            )

            ReaderDownsamplingMode.AREA,
            ReaderDownsamplingMode.LANCZOS3,
            -> {
                val filter = if (scalingConfig.downsampling == ReaderDownsamplingMode.LANCZOS3) {
                    ReaderResampleFilter.LANCZOS3
                } else {
                    ReaderResampleFilter.AREA
                }
                val physicalTarget = resolvePhysicalResampleTarget(dstSize, safeCanvasScale)
                val cached = if (!isInteracting) {
                    scaledCache?.getOrSchedule(
                        source = image,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        dstWidth = physicalTarget.width,
                        dstHeight = physicalTarget.height,
                        filter = filter,
                    )
                } else {
                    null
                }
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
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawWithAntiRingingBicubicShader(
    image: ImageBitmap,
    srcOffset: IntOffset,
    srcSize: IntSize,
    dstOffset: IntOffset,
    dstSize: IntSize,
    colorFilter: ColorFilter?,
): Boolean {
    if (dstSize.width <= 0 || dstSize.height <= 0 || srcSize.width <= 0 || srcSize.height <= 0) {
        return false
    }
    val bitmap = runCatching { image.asAndroidBitmap() }.getOrNull() ?: return false
    if (bitmap.isRecycled) return false
    return runCatching {
        val holder = AntiRingingShaderHolder.get()
        val shader = holder.shader
        val bitmapShader = holder.shaderForBitmap(bitmap)
        shader.setInputShader("image", bitmapShader)
        shader.setFloatUniform("srcOrigin", srcOffset.x.toFloat(), srcOffset.y.toFloat())
        shader.setFloatUniform("srcSize", srcSize.width.toFloat(), srcSize.height.toFloat())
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
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(holder.dstRect, holder.paint)
        }
        true
    }.getOrDefault(false)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AntiRingingShaderHolder {
    val shader = RuntimeShader(BICUBIC_ANTI_RINGING_AGSL)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val dstRect = RectF()
    private var lastBitmapToken: Long = -1L
    private var lastBitmapGenId: Int = -1
    private var lastBitmapShader: BitmapShader? = null

    fun shaderForBitmap(bitmap: Bitmap): BitmapShader {
        val token = ReaderScaledBitmapCache.stableBitmapToken(bitmap)
        val genId = bitmap.generationId
        val cached = lastBitmapShader
        if (cached != null && token == lastBitmapToken && genId == lastBitmapGenId) {
            return cached
        }
        return BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
            lastBitmapToken = token
            lastBitmapGenId = genId
            lastBitmapShader = it
        }
    }

    companion object {
        private val threadLocal = ThreadLocal<AntiRingingShaderHolder>()

        fun get(): AntiRingingShaderHolder {
            return threadLocal.get() ?: AntiRingingShaderHolder().also { threadLocal.set(it) }
        }

        private const val BICUBIC_ANTI_RINGING_AGSL = """
            uniform shader image;
            uniform float2 srcOrigin;
            uniform float2 srcSize;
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
                float2 minC = srcOrigin + 0.5;
                float2 maxC = srcOrigin + srcSize - 0.5;

                half4 sum = half4(0.0);
                for (int j = -1; j <= 2; j++) {
                    float sy = clamp(base.y + float(j) + 0.5, minC.y, maxC.y);
                    half4 row = half4(0.0);
                    for (int i = -1; i <= 2; i++) {
                        float sx = clamp(base.x + float(i) + 0.5, minC.x, maxC.x);
                        row += image.eval(float2(sx, sy)) * half(wx[i + 1]);
                    }
                    sum += row * half(wy[j + 1]);
                }

                float2 p00 = clamp(base + 0.5, minC, maxC);
                float2 p11 = clamp(base + 1.5, minC, maxC);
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
