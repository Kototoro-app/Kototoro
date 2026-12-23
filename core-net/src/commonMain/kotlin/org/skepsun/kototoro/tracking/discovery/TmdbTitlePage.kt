package org.skepsun.kototoro.tracking.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/**
 * TMDB list/search responses contain only one localized title. At most one optional request per *page*,
 * never per poster. Match by type and ID (not rank or text); retain the original response, ordering and overview.
 */
suspend fun tmdbTitlePage(defaultLanguage: String, requestedLanguage: String?,
    load: suspend (String) -> JsonObject): JsonObject {
    val original = load(defaultLanguage)
    val requested = requestedLanguage?.takeIf { it.matches(Regex("[a-z]{2,3}(-[A-Za-z]{2,4})?")) }
        ?: return original
    val localized = if (requested.equals(defaultLanguage, true)) original else try {
        load(requested)
    } catch (e: CancellationException) { throw e } catch (_: Exception) { return original }
    fun JsonObject.key() = number("id")?.let { it to str("media_type") }
    val rows = localized.arr("results").filterIsInstance<JsonObject>().mapNotNull { r -> r.key()?.let { it to r } }.toMap()
    return JsonObject(original + ("results" to JsonArray(original.arr("results").map { raw ->
        val row = raw as? JsonObject ?: return@map raw
        val match = rows[row.key()] ?: return@map raw
        val text = match.str("title") ?: match.str("name") ?: return@map raw
        val native = row.str("original_title") ?: row.str("original_name")
        // The server can return untranslated original text, even for a requested locale.
        if (text == native && row.str("original_language") != requested.substringBefore('-')) return@map raw
        JsonObject(row + ("kototoro_title_translation" to buildJsonObject { put("tag", requested); put("text", text) }))
    })))
}
