package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Extract only language-labelled work titles; the returned map is not a replacement for matching aliases. */
fun trackerTitleVariants(service: Int, row: JsonObject): Map<String, String> = buildMap {
    fun putTitle(key: String?, value: String?) {
        if (key.isNullOrBlank() || value.isNullOrBlank()) return
        val tag = key.lowercase().replace('_', '-')
        if (tag !in this) put(tag, value.trim())
    }
    fun JsonObject.firstText(key: String) = str(key) ?: (arr(key).firstOrNull() as? JsonPrimitive)?.contentOrNull
    when (service) {
        1 -> {
            putTitle("ru", row.str("russian")); putTitle("en", row.firstText("english")); putTitle("ja", row.firstText("japanese"))
        }
        2 -> with(row.obj("title")) {
            putTitle("en", str("english")); putTitle("native", str("native")); putTitle("romaji", str("romaji"))
        }
        3 -> with(row.obj("alternative_titles")) {
            putTitle("ja", str("ja")); putTitle("en", str("en"))
        }
        4 -> {
            val attrs = row["attributes"] as? JsonObject ?: row
            attrs.obj("titles").forEach { (tag, raw) ->
                val value = (raw as? JsonPrimitive)?.contentOrNull
                when (tag.lowercase()) {
                    "en_jp" -> putTitle("romaji", value)
                    "en_cn" -> putTitle("zh-latn", value)
                    "en_kr" -> putTitle("ko-latn", value)
                    else -> putTitle(tag, value)
                }
            }
        }
        5 -> { putTitle("native", row.str("name")); putTitle("zh", row.str("name_cn")) }
        // 6 (MangaUpdates): associated[] records carry a title but no verified language or role, so none is used.
        7 -> {
            putTitle("en", row.str("en_title") ?: row.str("title_en"))
            putTitle("romaji", row.str("title_romaji"))
            val originals = row.arr("alt_titles").filterIsInstance<JsonObject>()
                .filter { it.str("type") == "original" }
                .mapNotNull { (it.str("name") ?: it.str("title"))?.trim()?.takeIf(String::isNotBlank) }
                .distinct()
            putTitle("native", originals.singleOrNull())
        }
        8 -> {
            fun JsonObject.priority(): Int {
                val traits = arr("traits").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                return (if (str("is_primary") == "true") 8 else 0) + when {
                    "official" in traits -> 4; "native" in traits -> 2; else -> 0
                }
            }
            val titles = row.arr("titles").filterIsInstance<JsonObject>().sortedByDescending { it.priority() }
            titles.forEach { putTitle(it.str("language"), it.str("title")) }
            val original = row.str("original_language")?.lowercase()
            // A native trait explicitly identifies the original even when original_language is absent.
            // Never pick a script transliteration as the original via a native-labelled record.
            val native = titles.firstOrNull { entry ->
                val tag = entry.str("language")?.lowercase()?.split('-').orEmpty()
                "latn" !in tag && entry.arr("traits").any { (it as? JsonPrimitive)?.contentOrNull == "native" }
            }
            putTitle("native", native?.str("title"))
            if (original != null && "latn" !in original.split('-')) putTitle("native", get(original))
            putTitle("romaji", get("ja-latn"))
            putTitle("native", row.str("native_title"))
            if (original == "ja") putTitle("romaji", row.str("romanized_title"))
        }
        9 -> {
            val localized = row.obj("kototoro_title_translation")
            putTitle(localized.str("tag"), localized.str("text"))
            val native = row.str("original_name") ?: row.str("original_title")
            putTitle("native", native); putTitle(row.str("original_language"), native)
            row.obj("translations").arr("translations").filterIsInstance<JsonObject>().forEach {
                val lang = it.str("iso_639_1") ?: return@forEach
                val region = it.str("iso_3166_1")
                val data = it.obj("data")
                putTitle(if (region == null) lang else "$lang-$region", data.str("title") ?: data.str("name"))
            }
        }
        10 -> putTitle("native", row.str("original_title") ?: row.str("origin_title"))
        11 -> {
            val labels = (row.arr("titles") + row.arr("md_titles")).filterIsInstance<JsonObject>()
                .sortedByDescending { it.str("is_default") == "true" }
            labels.forEach { putTitle(it.str("lang"), it.str("title")) }
            putTitle("romaji", get("ja-latn"))
        }
    }
}
