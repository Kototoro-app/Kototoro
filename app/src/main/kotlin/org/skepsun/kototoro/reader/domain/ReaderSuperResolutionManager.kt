package org.skepsun.kototoro.reader.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.util.Log
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import okio.ByteString.Companion.encodeUtf8
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.toUnderlyingZipUri
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrStore
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrIdentity
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog
import org.skepsun.kototoro.reader.translate.data.OnnxModelCategory
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import org.skepsun.kototoro.reader.translate.data.RealCuganNcnnEngine
import org.skepsun.kototoro.reader.translate.data.RealEsrganNcnnEngine
import org.skepsun.kototoro.reader.translate.data.Anime4kImageEngine
import org.skepsun.kototoro.video.player.Anime4KShaderAssets
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReaderSuperResolutionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val onnxModelManager: OnnxModelManager,
) {
    private val TAG = "ReaderSuperResolutionManager"
    private val engineMutex = Mutex()
    private val cacheDir = File(context.cacheDir, "sr_cache").apply { mkdirs() }

    private var activeModelId: String? = null
    private var realesrganEngine: RealEsrganNcnnEngine? = null
    private var realcuganEngine: RealCuganNcnnEngine? = null
    private var anime4kEngine: Anime4kImageEngine? = null

    // GPU device-lost recovery: track consecutive failures to detect irrecoverable state.
    // Once VK_ERROR_DEVICE_LOST fires, the Vulkan device is PERMANENTLY broken for
    // this process lifetime. Every subsequent vkQueueSubmit will fail, flooding logcat
    // with thousands of errors and wasting battery. After MAX_CONSECUTIVE_FAILURES
    // we stop trying until the user restarts the app.
    private var consecutiveFailures = 0
    private val MAX_CONSECUTIVE_FAILURES = 3

    // Maximum input pixels to prevent enormous output bitmaps that OOM or overwhelm the GPU.
    // ESRGAN 4x: 1500x2100 input -> 6000x8400 output = 50M px = 200MB bitmap
    // CUGaN  2x: 3000x4200 input -> 6000x8400 output = 50M px = 200MB bitmap
    private val MAX_INPUT_PIXELS_ESRGAN = 1500L * 2100L  // ~3.15M px -> 50M px output
    private val MAX_INPUT_PIXELS_CUGAN  = 3000L * 4200L  // ~12.6M px -> 50M px output

    private val OUTPUT_EXTENSIONS = listOf("jpg", "webp")

    // The native library stays loaded once an NCNN engine has been created, so pausing is safe from then on.
    @Volatile
    private var isNcnnLibraryLoaded = false
    private var lastTouchPauseAt = 0L
    private val TOUCH_PAUSE_MS = 1_000L
    private val TOUCH_PAUSE_RENEW_MS = 100L
    private val FLING_PAUSE_MS = 800L

    suspend fun processImage(
        originalUri: Uri,
        modelId: String,
        noiseLevel: Int,
        cacheLimitMb: Int,
        skipFromWidth: Int = 0,
        outputQuality: Int = DEFAULT_OUTPUT_QUALITY,
    ): Uri? = processImageImpl(originalUri, modelId, noiseLevel, cacheLimitMb, skipFromWidth, outputQuality, null)

    private data class PreparedTarget(val transaction: PreparedSrStore.Transaction, val pageId: String, val recipe: String)
    private var activePreparedRecipe: String? = null

    /** Explicit offline preparation writes directly to its bounded generation, never to the ephemeral LRU. */
    internal suspend fun prepareImage(
        originalUri: Uri,
        modelId: String,
        noiseLevel: Int,
        outputQuality: Int,
        transaction: PreparedSrStore.Transaction,
        pageId: String,
        recipe: String,
    ): Boolean {
        if (preparedRecipe(modelId, noiseLevel, outputQuality) != recipe) return false
        return processImageImpl(
            originalUri, modelId, noiseLevel, 0, 0, outputQuality, PreparedTarget(transaction, pageId, recipe),
        ) != null && preparedRecipe(modelId, noiseLevel, outputQuality) == recipe
    }

    private suspend fun processImageImpl(
        originalUri: Uri,
        modelId: String,
        noiseLevel: Int,
        cacheLimitMb: Int,
        skipFromWidth: Int,
        outputQuality: Int,
        preparedTarget: PreparedTarget?,
    ): Uri? = if (EditionProfile.isPure) null else withContext(Dispatchers.IO) {
        val source = resolveSource(originalUri) ?: return@withContext null
        val effectiveQuality = normalizeOutputQuality(outputQuality)

        // Filenames repeat across chapters; a replaced source file must also invalidate its result.
        val hash = computeCacheHash(source.identity, modelId, noiseLevel, effectiveQuality)
        val cachedFile = OUTPUT_EXTENSIONS.firstNotNullOfOrNull { extension ->
            File(cacheDir, "sr_$hash.$extension").takeIf { it.exists() && it.length() > 0 }
        }
        if (cachedFile != null && preparedTarget == null) {
            Log.d(TAG, "Using cached SR image: ${cachedFile.name}")
            updateCacheLru(cachedFile)
            return@withContext cachedFile.toUri()
        }

        // Decode only dimensions first to check size limits
        val boundsOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        source.decode(boundsOpts)
        // A page already as wide as the screen is shown downscaled, so upscaling it in real time would only
        // cost GPU time while the reader scrolls. Prepared results above are still used for such pages.
        if (skipFromWidth > 0 && boundsOpts.outWidth >= skipFromWidth) {
            Log.d(TAG, "Skipping SR: input width ${boundsOpts.outWidth} already covers $skipFromWidth px")
            return@withContext null
        }

        // If we've hit too many consecutive GPU failures, the Vulkan device is likely
        // in an irrecoverable DEVICE_LOST state. Skip to avoid flooding logcat.
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
            Log.w(TAG, "SR engine disabled: $consecutiveFailures consecutive GPU failures. " +
                    "Restart app to retry.")
            return@withContext null
        }

        Log.d(TAG, "Starting SR processing for $originalUri with model $modelId")
        val startedAt = SystemClock.elapsedRealtime()
        var decodedAt = startedAt
        var processedAt = startedAt

        var isOpaqueSource = false
        val resultBitmap: Bitmap? = try {
            engineMutex.withLock {
                if (!isActive) return@withLock null
                if (preparedTarget != null && activePreparedRecipe != preparedTarget.recipe) {
                    releaseEngines()
                    activeModelId = null
                }
                initEngineIfNeeded(modelId)
                activePreparedRecipe = preparedTarget?.recipe

                val isEsrgan = modelId.contains("realesrgan", ignoreCase = true)
                val ncnnModel = NcnnModel.of(modelId)
                val isAnime4k = modelId.startsWith("ANIME4K_")

                val inputPixels = boundsOpts.outWidth.toLong() * boundsOpts.outHeight.toLong()

                if (!isAnime4k) {
                    val maxPixels = if (ncnnModel.scale >= 4) MAX_INPUT_PIXELS_ESRGAN else MAX_INPUT_PIXELS_CUGAN

                    if (inputPixels > maxPixels) {
                        Log.d(TAG, "Skipping SR: input ${boundsOpts.outWidth}x${boundsOpts.outHeight}" +
                                " (${inputPixels / 1_000_000}M px) exceeds limit for ${ncnnModel.scale}x")
                        return@withLock null
                    }
                }

                // Force ARGB_8888 — BitmapFactory might pick RGB_565 for JPEGs
                // on some devices, which breaks the native 4-byte-per-pixel assumption.
                val decodeOpts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val originalBitmap = source.decode(decodeOpts) ?: return@withLock null
                decodedAt = SystemClock.elapsedRealtime()

                val outBmp: Bitmap? = if (isAnime4k) {
                    anime4kEngine?.process(originalBitmap)
                } else if (isEsrgan) {
                    realesrganEngine?.process(originalBitmap)
                } else {
                    realcuganEngine?.process(originalBitmap)
                }
                isOpaqueSource = !originalBitmap.hasAlpha()
                processedAt = SystemClock.elapsedRealtime()
                originalBitmap.recycle()

                // Validate: null output likely means GPU DEVICE_LOST
                if (outBmp == null) {
                    Log.e(TAG, "SR process returned null — possible GPU device lost")
                    consecutiveFailures++
                    if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                        Log.e(TAG, "GPU appears irrecoverable. Destroying engine.")
                        releaseEngines()
                    }
                    null
                } else {
                    consecutiveFailures = 0  // reset on success
                    outBmp
                }
            }
        } catch (e: Exception) {
            // Turning pages cancels the loads of pages left behind; that is not a GPU failure, and counting it
            // switched super resolution off for the rest of the process after three quick page turns.
            if (e is CancellationException) throw e
            Log.e(TAG, "NCNN SR processing failed", e)
            consecutiveFailures++
            null
        }

        if (resultBitmap != null) {
            // Encoding a 2x page as WebP took longer than many upscales; JPEG is several times faster to write
            // and to decode. Sources with transparency keep WebP, which JPEG would fill with black.
            val (format, extension) = if (isOpaqueSource) {
                Bitmap.CompressFormat.JPEG to "jpg"
            } else {
                Bitmap.CompressFormat.WEBP to "webp"
            }
            if (preparedTarget != null) {
                try {
                    check(resultBitmap.width > 0 && resultBitmap.height > 0)
                    val preparedFormat = if (isOpaqueSource) PreparedSrStore.Format.JPEG else PreparedSrStore.Format.WEBP
                    preparedTarget.transaction.writePage(preparedTarget.pageId, preparedFormat) { output ->
                        check(resultBitmap.compress(format, effectiveQuality, output)) { "Prepared SR image encoding failed" }
                    }
                    // Internal success marker. The staged path intentionally never escapes.
                    return@withContext originalUri
                } finally {
                    resultBitmap.recycle()
                }
            }
            val outputFile = File(cacheDir, "sr_$hash.$extension")
            val partFile = File(cacheDir, "sr_$hash.$extension.part")
            try {
                FileOutputStream(partFile).use { out ->
                    check(resultBitmap.compress(format, effectiveQuality, out)) { "SR image encoding failed" }
                }
                check(partFile.renameTo(outputFile)) { "Cannot publish ${outputFile.name}" }
                manageCache(cacheLimitMb)
                Log.d(
                    TAG,
                    "SR done ${boundsOpts.outWidth}x${boundsOpts.outHeight}: wait+decode=${decodedAt - startedAt}ms " +
                        "process=${processedAt - decodedAt}ms save=${SystemClock.elapsedRealtime() - processedAt}ms",
                )
                return@withContext outputFile.takeIf { it.isFile && it.length() > 0L }?.toUri()
            } catch (e: Exception) {
                Log.e(TAG, "NCNN SR Processing Save failed", e)
                partFile.delete()
                // The final name is published atomically. Do not remove another writer's valid result.
            } finally {
                resultBitmap.recycle()
            }
        }

        null
    }

    /**
     * Downloaded chapters are CBZ archives, so pages reach the reader as `file+zip`/`content+zip` entries.
     * Their identity is the archive and entry rather than a decoded copy in the page cache, whose name
     * changes every time it is rewritten; this keeps prepared results reachable from the reader.
     */
    private fun resolveSource(uri: Uri): SourceImage? = when {
        uri.isFileUri() -> {
            val file = uri.toFile()
            if (!file.exists()) {
                null
            } else {
                SourceImage(
                    identity = listOf(file.canonicalPath, file.length().toString(), file.lastModified().toString()),
                ) { options -> BitmapFactory.decodeFile(file.absolutePath, options) }
            }
        }

        uri.isZipUri() -> {
            val entryName = uri.fragment
            val archive = File(uri.path ?: uri.schemeSpecificPart)
            if (entryName.isNullOrEmpty() || !archive.isFile) {
                null
            } else {
                // An unreadable archive is a missing page, not a GPU failure.
                val bytes by lazy {
                    runCatching {
                        ZipFile(archive).use { zip ->
                            zip.getEntry(entryName)?.let { entry -> zip.getInputStream(entry).use { it.readBytes() } }
                        }
                    }.getOrNull()
                }
                SourceImage(
                    identity = listOf(
                        archive.canonicalPath,
                        archive.length().toString(),
                        archive.lastModified().toString(),
                        entryName,
                    ),
                ) { options -> bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size, options) } }
            }
        }

        uri.isContentZipUri() -> {
            val entryName = uri.fragment
            val archiveUri = uri.toUnderlyingZipUri()
            val archive = DocumentFile.fromSingleUri(context, archiveUri)
            if (entryName.isNullOrEmpty() || archive == null || !archive.exists()) {
                null
            } else {
                val bytes by lazy {
                    runCatching {
                        ContentZipArchive.withEntry(context.contentResolver, uri) { it.readBytes() }
                    }.getOrNull()
                }
                SourceImage(
                    identity = listOf(
                        archiveUri.toString(),
                        archive.length().toString(),
                        archive.lastModified().toString(),
                        entryName,
                    ),
                ) { options -> bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size, options) } }
            }
        }

        else -> null
    }

    private class SourceImage(
        val identity: List<String>,
        val decode: (BitmapFactory.Options) -> Bitmap?,
    )

    private data class ModelFileKey(val path: String, val length: Long, val modified: Long)
    private val preparedModelDigests = ConcurrentHashMap<ModelFileKey, String>()
    private val preparedShaderDigests = ConcurrentHashMap<String, String>()

    /**
     * No model download or engine initialization. A missing/unreadable local model cannot establish
     * a matching recipe; the reader falls back rather than rendering an unverified preparation.
     */
    internal suspend fun preparedRecipe(modelId: String, noiseLevel: Int, outputQuality: Int): String? = withContext(Dispatchers.IO) {
        if (EditionProfile.isPure) return@withContext null
        try {
            if (preparedModelDigests.size > 64) preparedModelDigests.clear()
            val revision: String
            val scale: Int
            if (modelId.startsWith("ANIME4K_")) {
                val preset = anime4kPreset(modelId)
                revision = preset.joinToString("|") { name ->
                    val file = File(Anime4KShaderAssets.installedShaderDirectory(context), name)
                    val value = if (file.isFile) {
                        val key = ModelFileKey(file.canonicalPath, file.length(), file.lastModified())
                        preparedModelDigests.computeIfAbsent(key) { file.inputStream().use { digest(it) } }.also {
                            check(file.length() == key.length && file.lastModified() == key.modified)
                        }
                    } else {
                        preparedShaderDigests.computeIfAbsent(name) { context.assets.open("shaders/$name").use { digest(it) } }
                    }
                    name + ":" + value
                }
                scale = if (modelId == "ANIME4K_C" || modelId == "ANIME4K_CA") 1 else 2
            } else {
                val catalog = OnnxOfficialModelCatalog.findById(modelId)
                    ?.takeIf { it.category == OnnxModelCategory.IMAGE_SUPER_RESOLUTION } ?: return@withContext null
                if (!onnxModelManager.isModelDownloaded(modelId)) return@withContext null
                val model = NcnnModel.of(modelId)
                scale = model.scale
                val dir = onnxModelManager.getModelDir(modelId)
                val artifacts = listOf("${model.fileName}.param", "${model.fileName}.bin").map { name ->
                    val file = dir.walkTopDown().firstOrNull { it.isFile && it.name == name } ?: return@withContext null
                    val key = ModelFileKey(file.canonicalPath, file.length(), file.lastModified())
                    val value = preparedModelDigests.computeIfAbsent(key) { file.inputStream().use { digest(it) } }
                    check(file.length() == key.length && file.lastModified() == key.modified)
                    name + ":" + value
                }
                revision = listOf(catalog.id, catalog.version, catalog.sha256.orEmpty()).plus(artifacts).joinToString("|")
            }
            PreparedSrIdentity.recipe(
                "android-native-sr-v1:$modelId", revision, scale, noiseLevel, normalizeOutputQuality(outputQuality), "android-jpeg-webp-v1",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun digest(input: java.io.InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun anime4kPreset(modelId: String) = when (modelId) {
        "ANIME4K_A" -> Anime4KShaderAssets.modeAPreset
        "ANIME4K_B" -> Anime4KShaderAssets.modeBPreset
        "ANIME4K_C" -> Anime4KShaderAssets.modeCPreset
        "ANIME4K_AA" -> Anime4KShaderAssets.modeAPlusPreset
        "ANIME4K_BB" -> Anime4KShaderAssets.modeBPlusPreset
        "ANIME4K_CA" -> Anime4KShaderAssets.modeCAPlusPreset
        else -> Anime4KShaderAssets.modeAPreset
    }

    private suspend fun initEngineIfNeeded(modelId: String) {
        if (activeModelId == modelId) {
            if (realesrganEngine != null || realcuganEngine != null || anime4kEngine != null) return
        }

        releaseEngines()
        consecutiveFailures = 0  // reset counter when switching engines

        if (modelId.startsWith("ANIME4K_")) {
            val preset = anime4kPreset(modelId)
            val shadersDir = Anime4KShaderAssets.ensureShadersCopied(context)
            anime4kEngine = Anime4kImageEngine(context)
            anime4kEngine?.initialize(shadersDir, preset)
        } else {
            if (!onnxModelManager.isModelDownloaded(modelId)) {
                Log.e(TAG, "SR model not downloaded: $modelId")
                throw IllegalStateException("Super resolution model not downloaded")
            }

            val modelsDir = onnxModelManager.getModelDir(modelId)
            val ncnnModel = NcnnModel.of(modelId)
            val expectedParamName = "${ncnnModel.fileName}.param"
            val expectedBinName = "${ncnnModel.fileName}.bin"

            val paramFile = modelsDir.walkTopDown().firstOrNull { it.name == expectedParamName }
                ?: throw IllegalStateException("No parameter file $expectedParamName found for model $modelId")
            val binFile = modelsDir.walkTopDown().firstOrNull { it.name == expectedBinName }
                ?: throw IllegalStateException("No binary file $expectedBinName found for model $modelId")

            if (modelId.contains("realesrgan", ignoreCase = true)) {
                realesrganEngine = RealEsrganNcnnEngine()
                realesrganEngine?.initialize(
                    paramFile.absolutePath,
                    binFile.absolutePath,
                    ttaMode = false,
                    scale = ncnnModel.scale,
                )
            } else {
                realcuganEngine = RealCuganNcnnEngine()
                realcuganEngine?.initialize(paramFile.absolutePath, binFile.absolutePath, ttaMode = false)
            }
            isNcnnLibraryLoaded = true
        }
        activeModelId = modelId
    }

    /**
     * Gives the reader's frames the GPU while the user touches or flings: NCNN holds between tiles until the
     * gesture settles (see sr_yield.h). Anime4K runs short GL passes and needs no pause.
     */
    fun onReaderTouch(action: Int) {
        if (!isNcnnLibraryLoaded) return
        val now = SystemClock.uptimeMillis()
        val pauseMs = when (action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> FLING_PAUSE_MS
            MotionEvent.ACTION_MOVE -> if (now - lastTouchPauseAt < TOUCH_PAUSE_RENEW_MS) return else TOUCH_PAUSE_MS
            else -> TOUCH_PAUSE_MS
        }
        lastTouchPauseAt = now
        RealCuganNcnnEngine.pauseForNative(pauseMs)
    }

    private fun releaseEngines() {
        realesrganEngine?.release()
        realesrganEngine = null
        realcuganEngine?.release()
        realcuganEngine = null
        anime4kEngine?.release()
        anime4kEngine = null
    }

    private fun updateCacheLru(file: File) {
        file.setLastModified(System.currentTimeMillis())
    }

    private fun manageCache(limitMb: Int) {
        if (limitMb < 0) return
        val limitBytes = limitMb * 1024L * 1024L
        val files = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var totalSize = files.sumOf { it.length() }

        for (file in files) {
            if (totalSize <= limitBytes) break
            totalSize -= file.length()
            file.delete()
        }
    }

    suspend fun release() = withContext(Dispatchers.IO + NonCancellable) {
        engineMutex.withLock {
            releaseEngines()
            activeModelId = null
            consecutiveFailures = 0
        }
    }

    /** The model files inside an NCNN model package and the scale they upscale by. */
    private enum class NcnnModel(val fileName: String, val scale: Int) {
        REALESRGAN_X4PLUS_ANIME("realesrgan-x4plus-anime", 4),
        REALESR_ANIMEVIDEOV3_X2("realesr-animevideov3-x2", 2),
        REALCUGAN_2X_CONSERVATIVE("up2x-conservative", 2),
        ;

        companion object {
            fun of(modelId: String): NcnnModel = when {
                modelId.contains("animevideov3", ignoreCase = true) -> REALESR_ANIMEVIDEOV3_X2
                modelId.contains("realesrgan", ignoreCase = true) -> REALESRGAN_X4PLUS_ANIME
                else -> REALCUGAN_2X_CONSERVATIVE
            }
        }
    }

    companion object {
        const val DEFAULT_OUTPUT_QUALITY = 92
        const val MIN_OUTPUT_QUALITY = 70
        const val MAX_OUTPUT_QUALITY = 100

        internal fun normalizeOutputQuality(quality: Int): Int =
            quality.coerceIn(MIN_OUTPUT_QUALITY, MAX_OUTPUT_QUALITY)

        internal fun computeCacheHash(
            sourceIdentity: List<String>,
            modelId: String,
            noiseLevel: Int,
            outputQuality: Int = DEFAULT_OUTPUT_QUALITY,
        ): String {
            val normalizedQuality = normalizeOutputQuality(outputQuality)
            val parts = buildList(sourceIdentity.size + 3) {
                addAll(sourceIdentity)
                add(modelId)
                add(noiseLevel.toString())
                // Keep existing default-quality cache files valid while isolating custom qualities.
                if (normalizedQuality != DEFAULT_OUTPUT_QUALITY) {
                    add("q$normalizedQuality")
                }
            }
            return parts.joinToString("\u0000").encodeUtf8().sha256().hex()
        }
    }
}
