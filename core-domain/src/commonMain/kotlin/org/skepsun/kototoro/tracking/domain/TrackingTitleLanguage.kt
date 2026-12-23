package org.skepsun.kototoro.tracking.domain

import kotlinx.serialization.json.Json

/** A device-local display preference. Keys are also used by native clients; never persist ordinals. */
enum class TrackingTitleLanguage(val key: String) {
    DEFAULT("default"), SYSTEM("system"), ENGLISH("en"), NATIVE("native"), ROMAJI("romaji"), CHINESE("zh");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** Keys are lower-case BCP 47 tags, plus "native" and "romaji". No unlabelled aliases are input here. */
fun trackingDisplayTitle(default: String, variants: Map<String, String>, preference: String?, locale: String = ""): String {
    val mode = TrackingTitleLanguage.fromKey(preference)
    val requested = when (mode) {
        TrackingTitleLanguage.DEFAULT -> return default
        TrackingTitleLanguage.CHINESE -> trackerRequestLanguage("zh", locale)?.lowercase() ?: "zh"
        TrackingTitleLanguage.SYSTEM -> locale.replace('_', '-').lowercase()
        else -> mode.key
    }
    if (requested.isBlank()) return default
    val base = requested.substringBefore('-')
    val keys = buildList {
        add(requested)
        if (base == "zh") {
            when {
                requested.contains("hant") || requested in listOf("zh-tw", "zh-hk", "zh-mo") -> addAll(listOf("zh-hant", "zh-tw", "zh-hk"))
                requested.contains("hans") || requested in listOf("zh-cn", "zh-sg") -> addAll(listOf("zh-hans", "zh-cn", "zh-sg"))
                else -> addAll(listOf("zh", "zh-hans", "zh-cn", "zh-hant", "zh-tw"))
            }
        }
        add(base)
        if (base == "zh" && mode == TrackingTitleLanguage.CHINESE) addAll(listOf("zh-hans", "zh-cn", "zh-hant", "zh-tw"))
    }
    for (key in keys) variants[key]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    // An English regional title is still English. Don't silently select a transliteration or a different script.
    return variants.entries.firstOrNull { (key, value) ->
        value.isNotBlank() && key.substringBefore('-') == base && key.substringAfter('-', "").length == 2 &&
            base != "zh"
    }?.value ?: default
}


/** Nullable for pre-feature caches. Malformed old data is never used to infer a language. */
fun decodeTrackerTitles(json: String?): Map<String, String> = json?.let {
    runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull()
}.orEmpty()

fun encodeTrackerTitles(variants: Map<String, String>): String? =
    variants.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }

/** A local, validated language parameter for providers that localize list responses server-side. */
fun trackerRequestLanguage(preference: String?, appLocale: String): String? = when (TrackingTitleLanguage.fromKey(preference)) {
    TrackingTitleLanguage.ENGLISH -> "en-US"
    TrackingTitleLanguage.CHINESE -> if (appLocale.replace('_', '-').lowercase().let { "hant" in it || it.endsWith("-tw") || it.endsWith("-hk") || it.endsWith("-mo") }) "zh-TW" else "zh-CN"
    TrackingTitleLanguage.SYSTEM -> {
        val parts = appLocale.replace('_', '-').split('-')
        val base = parts.first().lowercase()
        when {
            !base.matches(Regex("[a-z]{2,3}")) -> null
            base == "zh" -> if (parts.any { it.lowercase() in listOf("hant", "tw", "mo", "hk") }) "zh-TW" else "zh-CN"
            else -> parts.drop(1).firstOrNull { it.length == 2 }?.let { "$base-${it.uppercase()}" } ?: base
        }
    }
    else -> null
}
