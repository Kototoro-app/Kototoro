package org.skepsun.kototoro.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.skepsun.kototoro.reader.translate.domain.CharSpotOcrModel
import org.skepsun.kototoro.reader.translate.domain.HayaiOcrModel
import org.skepsun.kototoro.reader.translate.domain.RtDetrTextBoxes
import org.skepsun.kototoro.reader.translate.domain.orderOcrRows
import platform.Foundation.NSData
import platform.Foundation.create

/** Rows of a page, from [top] up to [bottom], that are given to the detector together. */
class IosPageSlice internal constructor(internal val value: RtDetrTextBoxes.Slice) {
    val top: Int get() = value.top
    val bottom: Int get() = value.bottom
}

/** A block of text in pixels of the page. */
data class IosTextBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Android's reading of the RT-DETR comic detector for one page: which parts to look at and what the answers mean. */
class IosTextDetection(private val width: Int, private val height: Int) {
    private val found = mutableListOf<RtDetrTextBoxes.Box>()

    /** The side of the square image the detector takes. */
    val inputSize: Int get() = RtDetrTextBoxes.INPUT_SIZE

    val slices: List<IosPageSlice> = RtDetrTextBoxes.slices(width, height).map(::IosPageSlice)

    /** Adds the detector's outputs for [slice]: 64-bit [labels], and [boxes] and [scores] as floats. */
    fun add(slice: IosPageSlice, labels: NSData, boxes: NSData, scores: NSData) {
        found += RtDetrTextBoxes.decode(
            labels = labels.toLongArray(),
            boxes = boxes.toFloatArray(),
            scores = scores.toFloatArray(),
            slice = slice.value,
            pageWidth = width,
            pageHeight = height,
        )
    }

    /** The blocks of text, without the speech bubbles around them. */
    fun textBoxes(): List<IosTextBox> = RtDetrTextBoxes.merge(found)
        .filter { it.classId != RtDetrTextBoxes.CLASS_BUBBLE }
        .map { IosTextBox(it.left, it.top, it.right, it.bottom) }
}

/** Android's reading order of the blocks of text on a page. */
object IosReadingOrder {
    /**
     * The indices of [boxes] in reading order: rows from the top, each read in the direction of [language] (a
     * language code; right to left for Japanese). Any coordinates do, as long as both axes use one unit each.
     */
    fun order(boxes: List<IosTextBox>, language: String): List<Int> =
        orderOcrRows(
            boxes.indices.toList(),
            language,
            centerX = { (boxes[it].left + boxes[it].right) / 2 },
            centerY = { (boxes[it].top + boxes[it].bottom) / 2 },
            height = { boxes[it].bottom - boxes[it].top },
        )
}

/** An image as planar RGB floats. */
class IosOcrInput(val pixels: NSData, val width: Int, val height: Int)

/** Android's use of the CharSpot recognizer; [vocabulary] is the model's `vocab.json`. */
class IosCharSpot @Throws(Exception::class) constructor(vocabulary: String) {
    private val vocabulary = CharSpotOcrModel.buildVocabulary(
        Json.parseToJsonElement(vocabulary).jsonObject.getValue("characters").jsonArray.map { it.jsonPrimitive.content },
    )

    /** What the model takes for a block of text given as rows of RGBA bytes. */
    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    fun input(rgba: NSData, width: Int, height: Int): IosOcrInput {
        val input = CharSpotOcrModel.preprocess(rgba.toArgb(width, height), width, height)
        return IosOcrInput(input.pixels.toNSData(), input.width, input.height)
    }

    /** The text of the outputs `ids` and `order`, both 64-bit. */
    fun text(ids: NSData, order: NSData): String =
        CharSpotOcrModel.decode(ids.toLongArray(), order.toLongArray(), vocabulary).trim()
}

/**
 * What Hayai's prefill model takes for one block of text: [pixels] and [positions] each hold [patches] rows of
 * [IosHayai.patchValues] floats, for a crop of [rows] by [columns] patches.
 */
class IosHayaiInput(
    val pixels: NSData,
    val positions: NSData,
    val rows: Int,
    val columns: Int,
    val patches: Int,
    val visionTokens: Int,
)

/**
 * Android's use of the Hayai recognizer, which reads Chinese, English and Korean blocks: [tokenizer] is the model's
 * `tokenizer.json` and [positions] the bytes of `pos_embedding.npy`.
 */
class IosHayai @Throws(Exception::class) constructor(tokenizer: String, positions: NSData) {
    private val vocabulary = HayaiOcrModel.vocabulary(
        Json.parseToJsonElement(tokenizer).jsonObject.getValue("model").jsonObject.getValue("vocab").jsonObject
            .mapValues { it.value.jsonPrimitive.int },
    )
    private val positionTable = HayaiOcrModel.readPositionTable(positions.toByteArray())

    val patchValues: Int get() = HayaiOcrModel.PATCH_VALUES
    val startToken: Int get() = HayaiOcrModel.BOS_ID
    val maxTokens: Int get() = HayaiOcrModel.MAX_NEW_TOKENS

    /** Whether [token] ends the text. */
    fun ends(token: Int): Boolean = token == HayaiOcrModel.EOS_ID || token == HayaiOcrModel.PAD_ID

    /** What the prefill model takes for a block of text given as rows of RGBA bytes. */
    @OptIn(ExperimentalForeignApi::class)
    fun input(rgba: NSData, width: Int, height: Int): IosHayaiInput {
        val input = HayaiOcrModel.preprocess(rgba.toArgb(width, height), width, height, positionTable)
        return IosHayaiInput(
            pixels = input.pixels.toNSData(),
            positions = input.positions.toNSData(),
            rows = input.grid.rows,
            columns = input.grid.columns,
            patches = input.paddedPatches,
            visionTokens = input.visionTokens,
        )
    }

    /** The text of the tokens read, without the start and end. */
    fun text(tokens: List<Int>): String = HayaiOcrModel.decode(tokens, vocabulary).trim()
}

/** Packed RGB of rows of RGBA bytes; alpha is left out. */
@OptIn(ExperimentalForeignApi::class)
private fun NSData.toArgb(width: Int, height: Int): IntArray {
    require(length.toLong() >= width * height * 4L) { "Not enough pixels for ${width}x$height" }
    val bytes = checkNotNull(this.bytes).reinterpret<ByteVar>()
    return IntArray(width * height) { index ->
        fun channel(offset: Int) = bytes[index * 4 + offset].toInt() and 0xFF
        (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun FloatArray.toNSData(): NSData = usePinned {
    NSData.create(bytes = it.addressOf(0), length = size.toULong() * Float.SIZE_BYTES.toULong())
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val values = bytes?.reinterpret<ByteVar>() ?: return ByteArray(0)
    return ByteArray(length.toInt()) { values[it] }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toLongArray(): LongArray {
    val values = bytes?.reinterpret<LongVar>() ?: return LongArray(0)
    return LongArray((length / Long.SIZE_BYTES.toULong()).toInt()) { values[it] }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toFloatArray(): FloatArray {
    val values = bytes?.reinterpret<FloatVar>() ?: return FloatArray(0)
    return FloatArray((length / Float.SIZE_BYTES.toULong()).toInt()) { values[it] }
}
