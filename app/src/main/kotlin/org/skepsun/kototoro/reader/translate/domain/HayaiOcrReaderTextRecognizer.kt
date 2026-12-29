package org.skepsun.kototoro.reader.translate.domain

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
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recognizer for Japanese, Chinese, Korean and English that reads a whole text block at once. Regions should be
 * complete blocks, not single lines.
 */
@Singleton
class HayaiOcrReaderTextRecognizer private constructor(
    private val modelManager: OnnxModelManager,
    private val modelId: String,
) : ReaderTextRecognizer {

    @Inject
    constructor(modelManager: OnnxModelManager) : this(modelManager, MODEL_ID)

    /** Reads with the ZH model, for installations that do not have the current one yet. */
    internal val former: ReaderTextRecognizer by lazy {
        HayaiOcrReaderTextRecognizer(modelManager, FORMER_MODEL_ID)
    }

    private class Runtime(
        val prefill: OrtSession,
        val decoder: OrtSession,
        val positionTable: FloatArray,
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
                        val text = decode(preprocess(readable, region.rect, current), current) { ensureActive() }.trim()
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
            val files = FILE_NAMES.map { File(dir, it) }
            check(files.all(File::isFile)) { "Incomplete Hayai model in ${dir.absolutePath}" }
            val (prefillFile, decoderFile, positionFile, tokenizerFile) = files
            withContext(Dispatchers.IO) {
                val positionTable = HayaiOcrModel.readPositionTable(positionFile.readBytes())
                val vocabulary = loadVocabulary(tokenizerFile)
                val prefill = createSession(prefillFile)
                val decoder = try {
                    createSession(decoderFile)
                } catch (e: Throwable) {
                    prefill.close()
                    throw e
                }
                Runtime(prefill, decoder, positionTable, vocabulary).also { runtime = it }
            }
        }
    }

    private fun createSession(file: File): OrtSession = OrtSession.SessionOptions().use { options ->
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        options.setIntraOpNumThreads(INTRA_OP_THREADS)
        OrtEnvironment.getEnvironment().createSession(file.absolutePath, options)
    }

    private fun preprocess(bitmap: Bitmap, rect: Rect, runtime: Runtime): HayaiOcrModel.Input {
        val left = rect.left.coerceIn(0, bitmap.width - 1)
        val top = rect.top.coerceIn(0, bitmap.height - 1)
        val width = rect.right.coerceIn(left + 1, bitmap.width) - left
        val height = rect.bottom.coerceIn(top + 1, bitmap.height) - top
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, left, top, width, height)
        return HayaiOcrModel.preprocess(pixels, width, height, runtime.positionTable)
    }

    private inline fun decode(input: HayaiOcrModel.Input, runtime: Runtime, checkActive: () -> Unit): String {
        val tokens = ArrayList<Int>()
        val patches = input.paddedPatches.toLong()
        val valuesShape = longArrayOf(1, patches, HayaiOcrModel.PATCH_VALUES.toLong())
        var result = runWith(
            runtime.prefill,
            "pixel_values" to floats(input.pixels, valuesShape),
            "pos_embeds" to floats(input.positions, valuesShape),
            "spatial_shapes" to longs(longArrayOf(input.grid.rows.toLong(), input.grid.columns.toLong()), 1, 2),
            "bos_ids" to longs(longArrayOf(HayaiOcrModel.BOS_ID.toLong()), 1, 1),
            "l_vis_arange" to longs(LongArray(input.visionTokens) { it.toLong() }, input.visionTokens.toLong()),
        )
        try {
            // Every image token and the start token; each later step adds the token it was given.
            var attention = readLongs(result[3] as OnnxTensor) + 1L
            while (true) {
                val next = argMax(result[0] as OnnxTensor)
                if (next == HayaiOcrModel.EOS_ID || next == HayaiOcrModel.PAD_ID) break
                tokens += next
                if (tokens.size == HayaiOcrModel.MAX_NEW_TOKENS) break
                checkActive()
                val following = runWith(
                    runtime.decoder,
                    "input_ids" to longs(longArrayOf(next.toLong()), 1, 1),
                    "past_attention_mask" to longs(attention, 1, attention.size.toLong()),
                    "position_id" to longs(longArrayOf(tokens.size.toLong()), 1),
                    borrowed = mapOf(
                        "k_cache_in" to result[1] as OnnxTensor,
                        "v_cache_in" to result[2] as OnnxTensor,
                    ),
                )
                result.close()
                result = following
                attention += 1L
            }
        } finally {
            result.close()
        }
        return HayaiOcrModel.decode(tokens, runtime.vocabulary)
    }

    /** Closes [owned] after the run; [borrowed] tensors belong to the previous result. */
    private fun runWith(
        session: OrtSession,
        vararg owned: Pair<String, OnnxTensor>,
        borrowed: Map<String, OnnxTensor> = emptyMap(),
    ): OrtSession.Result = try {
        session.run(owned.toMap() + borrowed)
    } finally {
        owned.forEach { it.second.close() }
    }

    private fun floats(values: FloatArray, shape: LongArray): OnnxTensor =
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(values), shape)

    private fun longs(values: LongArray, vararg shape: Long): OnnxTensor =
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), LongBuffer.wrap(values), shape)

    private fun readLongs(tensor: OnnxTensor): LongArray {
        val buffer = tensor.longBuffer
        return LongArray(buffer.remaining()).also(buffer::get)
    }

    private fun argMax(logits: OnnxTensor): Int {
        val buffer = logits.floatBuffer
        var best = 0
        for (index in 1 until buffer.remaining()) if (buffer[index] > buffer[best]) best = index
        return best
    }

    private fun loadVocabulary(file: File): List<String> {
        val entries = JSONObject(file.readText()).getJSONObject("model").getJSONObject("vocab")
        return HayaiOcrModel.vocabulary(entries.keys().asSequence().associateWith(entries::getInt))
    }

    companion object {
        const val MODEL_ID = "hayai_ocr_v27_cjk_int4"

        /** Cannot be selected any more, but is used until [MODEL_ID] is installed. */
        const val FORMER_MODEL_ID = "hayai_ocr_v27_zh_int4"
        private val FILE_NAMES =
            listOf("hayai_prefill_int4.onnx", "hayai_decode_int4.onnx", "pos_embedding.npy", "tokenizer.json")
        private const val INTRA_OP_THREADS = 4
        private const val MIN_CROP_SIZE = 16
    }
}
