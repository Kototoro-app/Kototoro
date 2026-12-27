package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Rect
import android.net.Uri
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Identity of the actual image, including replacements at the same cache path. */
internal fun File.renderStamp(): String? = runCatching {
    val stat = android.system.Os.stat(absolutePath)
    "${stat.st_dev}:${stat.st_ino}:${stat.st_size}:${stat.st_mtime}"
}.getOrNull()

internal data class DrawnPage(
    val uri: Uri,
    val stamp: String,
    val key: String,
    val width: Int,
    val height: Int,
    val bounds: Map<Int, Rect>,
) {
    fun encode() = JSONObject().apply {
        put("uri", uri.toString())
        put("stamp", stamp)
        put("key", key)
        put("width", width)
        put("height", height)
        put("bounds", JSONObject(bounds.mapKeys { it.key.toString() }.mapValues { it.value.flattenToString() }))
    }

    companion object {
        fun decode(data: JSONObject): DrawnPage {
            val bounds = data.getJSONObject("bounds")
            return DrawnPage(
                data.getString("uri").toUri(), data.getString("stamp"), data.getString("key"),
                data.getInt("width"), data.getInt("height"),
                bounds.keys().asSequence().associate {
                    it.toInt() to checkNotNull(Rect.unflattenFromString(bounds.getString(it)))
                },
            )
        }
    }
}

internal data class EditableTranslationPage(
    val localUri: Uri,
    val renderKey: String,
    val sourceLang: String,
    val targetLang: String,
    val inputs: List<BubbleInput>,
    val machineTranslations: Map<String, String>,
    val corrections: Map<Int, String> = emptyMap(),
    val bookKey: String? = null,
    val drawn: DrawnPage? = null,
) {
    fun encode(): String = JSONObject().apply {
        put("uri", localUri.toString())
        put("key", renderKey)
        put("source", sourceLang)
        put("target", targetLang)
        drawn?.let { put("drawn", it.encode()) }
        if (!bookKey.isNullOrBlank()) {
            put("bookKey", bookKey)
        }
        put("translations", JSONObject(machineTranslations))
        put("corrections", JSONObject(corrections.mapKeys { it.key.toString() }))
        put("inputs", JSONArray(inputs.map { input ->
            JSONObject().apply {
                put("bounds", input.rect.flattenToString())
                put("text", input.sourceText)
                put("vertical", input.verticalPreferred)
                put("class", input.classId)
                put("anchored", input.detectorAnchored)
                put("content", input.sourceContentRect?.flattenToString())
                put("regions", JSONArray(input.sourceContentRects.map(Rect::flattenToString)))
            }
        }))
    }.toString()

    companion object {
        fun decode(value: String): EditableTranslationPage {
            val data = JSONObject(value)
            val inputs = data.getJSONArray("inputs")
            val translations = data.getJSONObject("translations")
            val corrections = data.getJSONObject("corrections")
            return EditableTranslationPage(
                localUri = data.getString("uri").toUri(),
                renderKey = data.getString("key"),
                sourceLang = data.getString("source"),
                targetLang = data.getString("target"),
                inputs = List(inputs.length()) { index ->
                    val bubble = inputs.getJSONObject(index)
                    val regions = bubble.getJSONArray("regions")
                    BubbleInput(
                        rect = checkNotNull(Rect.unflattenFromString(bubble.getString("bounds"))),
                        sourceText = bubble.getString("text"),
                        verticalPreferred = bubble.getBoolean("vertical"),
                        classId = bubble.getInt("class"),
                        detectorAnchored = bubble.getBoolean("anchored"),
                        sourceContentRect = Rect.unflattenFromString(bubble.optString("content")),
                        sourceContentRects = (0 until regions.length()).mapNotNull {
                            Rect.unflattenFromString(regions.getString(it))
                        },
                    )
                },
                machineTranslations = translations.keys().asSequence().associateWith(translations::getString),
                corrections = corrections.keys().asSequence().associate { it.toInt() to corrections.getString(it) },
                bookKey = data.optString("bookKey").ifBlank { null },
                drawn = data.optJSONObject("drawn")?.let(DrawnPage::decode),
            )
        }
    }
}
