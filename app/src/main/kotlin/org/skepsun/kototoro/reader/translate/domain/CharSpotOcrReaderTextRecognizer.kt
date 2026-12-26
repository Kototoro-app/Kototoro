package org.skepsun.kototoro.reader.translate.domain

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.core.net.toFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.skepsun.kototoro.core.image.BitmapDecoderCompat
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog
import java.io.File
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Japanese recognizer that reads a whole text block at once. Regions should be complete blocks, not
 * single lines: the model finds the characters and their reading order itself.
 */
@Singleton
class CharSpotOcrReaderTextRecognizer private constructor(
    private val modelManager: OnnxModelManager,
    private val modelId: String,
) : ReaderTextRecognizer {

    @Inject
    constructor(modelManager: OnnxModelManager) : this(modelManager, MODEL_ID)

    /** Reads with the first-series model, for installations that do not have the current one yet. */
    internal val former: ReaderTextRecognizer by lazy {
        CharSpotOcrReaderTextRecognizer(modelManager, FORMER_MODEL_ID)
    }

    private class Runtime(
        val session: OrtSession,
        val vocabulary: List<String>,
    )

    private val runtimeLock = Mutex()
    private val inferenceLock = Mutex()
    @Volatile private var runtime: Runtime? = null

    override suspend fun recognize(sourceUri: Uri, regions: List<TextRegion>): List<OcrTextBlock> {
        if (regions.isEmpty()) return emptyList()
        val bitmap = withContext(Dispatchers.IO) { BitmapDecoderCompat.decode(sourceUri.toFile()) }
        return try {
            recognize(bitmap, regions)
        } finally {
            bitmap.recycle()
        }
    }

    override suspend fun recognize(bitmap: Bitmap, regions: List<TextRegion>): List<OcrTextBlock> {
        if (regions.isEmpty()) return emptyList()
        return inferenceLock.withLock {
            val current = ensureRuntime() ?: return@withLock emptyList()
            withContext(Dispatchers.Default) {
                bitmap.useReadablePixels { readable ->
                    regions.mapNotNull { region ->
                        ensureActive()
                        if (region.rect.width() < MIN_CROP_SIZE || region.rect.height() < MIN_CROP_SIZE) {
                            return@mapNotNull null
                        }
                        val text = decode(preprocess(readable, region.rect), current).trim()
                        if (text.isBlank()) null else OcrTextBlock(
                            text = text,
                            boundingBox = region.rect,
                            confidence = region.confidence,
                            directionHint = region.directionHint,
                            angleHintDegrees = region.angleHintDegrees,
                            isAxisAligned = region.isAxisAligned,
                            quadPoints = region.quadPoints,
                            detectorId = region.detectorId,
                        )
                    }
                }
            }
        }
    }

    private suspend fun ensureRuntime(): Runtime? {
        runtime?.let { return it }
        return runtimeLock.withLock {
            runtime?.let { return@withLock it }
            val model = OnnxOfficialModelCatalog.findById(modelId) ?: return@withLock null
            val dir = File(modelManager.ensureModelReady(model))
            val modelFile = File(dir, model.files.single { it.fileName.endsWith(".onnx") }.fileName)
            val vocabFile = File(dir, model.files.single { it.fileName.endsWith("vocab.json") }.fileName)
            check(modelFile.isFile && vocabFile.isFile) { "Incomplete CharSpot model in ${dir.absolutePath}" }
            withContext(Dispatchers.IO) {
                val vocabulary = CharSpotOcrModel.buildVocabulary(loadCharacters(vocabFile))
                val session = OrtSession.SessionOptions().use { options ->
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    options.setIntraOpNumThreads(INTRA_OP_THREADS)
                    OrtEnvironment.getEnvironment().createSession(modelFile.absolutePath, options)
                }
                Runtime(session, vocabulary).also { runtime = it }
            }
        }
    }

    private fun preprocess(bitmap: Bitmap, rect: Rect): CharSpotOcrModel.Input {
        val left = rect.left.coerceIn(0, bitmap.width - 1)
        val top = rect.top.coerceIn(0, bitmap.height - 1)
        val width = rect.right.coerceIn(left + 1, bitmap.width) - left
        val height = rect.bottom.coerceIn(top + 1, bitmap.height) - top
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, left, top, width, height)
        return CharSpotOcrModel.preprocess(pixels, width, height)
    }

    private fun decode(input: CharSpotOcrModel.Input, runtime: Runtime): String {
        return OnnxTensor.createTensor(
            OrtEnvironment.getEnvironment(),
            FloatBuffer.wrap(input.pixels),
            longArrayOf(1, 3, input.height.toLong(), input.width.toLong()),
        ).use { tensor ->
            runtime.session.run(mapOf(INPUT_NAME to tensor), OUTPUT_NAMES).use { result ->
                CharSpotOcrModel.decode(
                    ids = readIntegers(result, OUTPUT_IDS),
                    order = readIntegers(result, OUTPUT_ORDER),
                    vocabulary = runtime.vocabulary,
                )
            }
        }
    }

    private fun readIntegers(result: OrtSession.Result, name: String): LongArray {
        val tensor = result.get(name)
            .orElseThrow { IllegalStateException("Missing CharSpot output $name") } as OnnxTensor
        // An empty crop yields zero-length outputs, which have no native buffer to read.
        if (tensor.info.shape.any { it == 0L }) return LongArray(0)
        return if (tensor.info.type == OnnxJavaType.INT32) {
            val buffer = tensor.intBuffer
            LongArray(buffer.remaining()) { buffer.get().toLong() }
        } else {
            val buffer = tensor.longBuffer
            LongArray(buffer.remaining()) { buffer.get() }
        }
    }

    private fun loadCharacters(file: File): List<String> {
        val characters = JSONObject(file.readText()).getJSONArray("characters")
        return List(characters.length()) { index -> characters.getString(index) }
    }

    companion object {
        const val MODEL_ID = "charspot_v2_small_fast"

        /** Cannot be selected any more, but is used until [MODEL_ID] is installed. */
        const val FORMER_MODEL_ID = "charspot_base_q8_fast"
        private const val INPUT_NAME = "img"
        private const val OUTPUT_IDS = "ids"
        private const val OUTPUT_ORDER = "order"
        private val OUTPUT_NAMES = setOf(OUTPUT_IDS, OUTPUT_ORDER)
        private const val INTRA_OP_THREADS = 2
        private const val MIN_CROP_SIZE = 16
    }
}

/** Page images are often decoded into GPU memory, where their pixels cannot be read directly. */
internal inline fun <T> Bitmap.useReadablePixels(block: (Bitmap) -> T): T {
    if (config != Bitmap.Config.HARDWARE) return block(this)
    val copy = checkNotNull(copy(Bitmap.Config.ARGB_8888, false)) { "Cannot read the page image" }
    return try {
        block(copy)
    } finally {
        copy.recycle()
    }
}
