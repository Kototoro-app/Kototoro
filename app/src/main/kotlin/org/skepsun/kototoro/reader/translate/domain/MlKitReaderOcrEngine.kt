package org.skepsun.kototoro.reader.translate.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.skepsun.kototoro.core.LocalizedAppContext
import org.skepsun.kototoro.core.image.BitmapDecoderCompat
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderOcrQuality
import org.skepsun.kototoro.core.util.ext.awaitCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import androidx.core.net.toFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class MlKitReaderOcrEngine @Inject constructor(
    @LocalizedAppContext private val context: Context,
    private val settings: AppSettings,
) : ReaderOcrService, ReaderTextRecognizer {

    override suspend fun recognize(request: OcrRequest): List<OcrTextBlock> {
        val sourceUri = request.sourceUri
        val sourceLang = request.sourceLang
        log { "recognize start lang=$sourceLang uri=$sourceUri" }
        val recognizer = recognizerFor(sourceLang)
        return try {
            val offsetRect = request.roi
            var decodedBitmap: Bitmap? = null
            var cropBitmap: Bitmap? = null
            try {
                var scaleX = 1.0
                var scaleY = 1.0
                val quality = settings.readerTranslationOcrQuality
                val image = if (offsetRect == null) {
                    val scaled = if (quality != ReaderOcrQuality.BALANCED && sourceUri.scheme == "file") {
                        runInterruptible(Dispatchers.IO) { decodeOcrPage(sourceUri.toFile(), quality) }
                    } else null
                    if (scaled != null) {
                        decodedBitmap = scaled.bitmap
                        scaleX = scaled.sourceWidth.toDouble() / scaled.bitmap.width
                        scaleY = scaled.sourceHeight.toDouble() / scaled.bitmap.height
                        InputImage.fromBitmap(scaled.bitmap, 0)
                    } else {
                        InputImage.fromFilePath(context, sourceUri)
                    }
                } else {
                    val pageBitmap = runInterruptible(Dispatchers.IO) {
                        BitmapDecoderCompat.decode(sourceUri.toFile())
                    }
                    decodedBitmap = pageBitmap
                    val crop = cropBitmap(pageBitmap, offsetRect)
                    cropBitmap = crop
                    InputImage.fromBitmap(crop, 0)
                }
                fun toPage(box: Rect) = Rect(
                    (box.left * scaleX).roundToInt() + (offsetRect?.left ?: 0),
                    (box.top * scaleY).roundToInt() + (offsetRect?.top ?: 0),
                    (box.right * scaleX).roundToInt() + (offsetRect?.left ?: 0),
                    (box.bottom * scaleY).roundToInt() + (offsetRect?.top ?: 0),
                )
                val blocks = recognizer.process(image).awaitCancellable().textBlocks.map {
                    val boundingBox = it.boundingBox?.let(::toPage)
                    val symbolBox = it.lines.firstOrNull()?.elements?.firstOrNull()?.symbols?.firstOrNull()?.boundingBox
                    val correctedSymbolBox = symbolBox?.let(::toPage)
                    OcrTextBlock(
                        text = it.text,
                        boundingBox = boundingBox,
                        firstSymbolBox = correctedSymbolBox,
                        directionHint = inferTextDirectionHint(boundingBox, it.text),
                        angleHintDegrees = inferTextAngleHintDegrees(boundingBox, it.text),
                        isAxisAligned = inferAxisAlignedHint(boundingBox),
                        quadPoints = boundingBox?.let(::rectToTextQuad),
                    )
                }
                log { "recognize done blocks=${blocks.size}" }
                blocks
            } finally {
                cropBitmap?.recycle()
                decodedBitmap?.takeIf { it !== cropBitmap }?.recycle()
            }
        } finally {
            recognizer.close()
        }
    }

    override suspend fun recognize(sourceUri: android.net.Uri, regions: List<TextRegion>): List<OcrTextBlock> {
        if (regions.isEmpty()) return emptyList()
        val bitmap = runInterruptible(Dispatchers.IO) {
            BitmapDecoderCompat.decode(sourceUri.toFile())
        }
        return try {
            recognize(bitmap, regions)
        } finally {
            bitmap.recycle()
        }
    }

    override suspend fun recognize(bitmap: Bitmap, regions: List<TextRegion>): List<OcrTextBlock> =
        recognize(bitmap, regions, settings.readerTranslationSourceLanguage)

    suspend fun recognize(bitmap: Bitmap, regions: List<TextRegion>, sourceLanguage: String): List<OcrTextBlock> {
        if (regions.isEmpty()) return emptyList()
        val recognizer = recognizerFor(sourceLanguage)
        return try {
            buildList {
                for (region in regions) {
                    val crop = cropBitmap(bitmap, region.rect)
                    try {
                        val result = recognizer.process(InputImage.fromBitmap(crop, 0)).awaitCancellable()
                        result.textBlocks.mapTo(this) { block ->
                            val localBox = block.boundingBox
                            val boundingBox = localBox?.let { box ->
                                Rect(
                                    box.left + region.rect.left,
                                    box.top + region.rect.top,
                                    box.right + region.rect.left,
                                    box.bottom + region.rect.top,
                                )
                            } ?: Rect(region.rect)
                            OcrTextBlock(
                                text = block.text,
                                boundingBox = boundingBox,
                                directionHint = region.directionHint,
                                angleHintDegrees = region.angleHintDegrees,
                                isAxisAligned = region.isAxisAligned,
                                quadPoints = if (localBox == null) region.quadPoints else rectToTextQuad(boundingBox),
                                detectorId = region.detectorId,
                            )
                        }
                    } finally {
                        if (crop !== bitmap) crop.recycle()
                    }
                }
            }
        } finally {
            recognizer.close()
        }
    }

    // The Latin recognizer reads Hangul as Latin garbage (#688), so every CJK source needs its own script model.
    private fun recognizerFor(sourceLang: String): TextRecognizer = when (sourceLang) {
        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        "zh", "zh-cn", "zh-hans", "zh-tw", "zh-hant" -> {
            TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        }

        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private data class OcrPage(val bitmap: Bitmap, val sourceWidth: Int, val sourceHeight: Int)

    private fun decodeOcrPage(file: java.io.File, quality: ReaderOcrQuality): OcrPage? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Match the render decoder's EXIF orientation before mapping boxes back to page coordinates.
            var width = 0
            var height = 0
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                width = info.size.width
                height = info.size.height
                val scale = quality.pageScale(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize((width * scale).roundToInt(), (height * scale).roundToInt())
            }
            return OcrPage(bitmap, width, height)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val scale = quality.pageScale(bounds.outWidth, bounds.outHeight)
        if (scale == 1.0) return null
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inDensity = 10000
            inTargetDensity = (inDensity * scale).roundToInt()
            if (scale == 0.5) {
                inSampleSize = 2
                inScaled = false
            }
        }) ?: return null
        return OcrPage(bitmap, bounds.outWidth, bounds.outHeight)
    }

    private fun cropBitmap(source: Bitmap, box: Rect): Bitmap {
        val left = box.left.coerceIn(0, source.width - 1)
        val top = box.top.coerceIn(0, source.height - 1)
        val right = box.right.coerceIn(left + 1, source.width)
        val bottom = box.bottom.coerceIn(top + 1, source.height)
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
    }

    private inline fun log(message: () -> String) {
        if (settings.isReaderTranslationDebugLogsEnabled) {
            Log.d(LOG_TAG, message())
        }
    }

    private companion object {

        const val LOG_TAG = "ReaderOcrMlKit"
    }
}
