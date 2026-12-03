package org.skepsun.kototoro.core.lnreader

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Persistent key-value store behind the `@libs/storage` module of LNReader plugins.
 *
 * Mirrors LNReader's own layout (`<pluginId>_DB_<key>` holding `{created, value, expires?}` as JSON), so a plugin sees
 * the same semantics it has in the original app: values survive across calls and app restarts, and an expired value
 * reads as missing. The plugin settings screen writes through [writeValue] to the very same entries.
 */
class LNReaderPluginStorage(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getRaw(pluginId: String, key: String): String? = prefs.getString(prefKey(pluginId, key), null)

    fun setRaw(pluginId: String, key: String, item: String) {
        prefs.edit { putString(prefKey(pluginId, key), item) }
    }

    fun delete(pluginId: String, key: String) {
        prefs.edit { remove(prefKey(pluginId, key)) }
    }

    fun keys(pluginId: String): List<String> {
        val prefix = prefKey(pluginId, "")
        return prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
    }

    /** The live value of [key], or null when it was never set, has expired or is unreadable. */
    fun readValue(pluginId: String, key: String, now: Long = System.currentTimeMillis()): JsonElement? {
        val raw = getRaw(pluginId, key) ?: return null
        val item = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val expires = item["expires"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
        if (expires != null && expires > 0 && now > expires) {
            delete(pluginId, key)
            return null
        }
        return item["value"]?.takeIf { it !is JsonNull }
    }

    fun writeValue(pluginId: String, key: String, value: JsonElement, now: Long = System.currentTimeMillis()) {
        val item = JsonObject(
            mapOf(
                "created" to kotlinx.serialization.json.JsonPrimitive(java.time.Instant.ofEpochMilli(now).toString()),
                "value" to value,
            ),
        )
        setRaw(pluginId, key, item.toString())
    }

    private companion object {
        const val PREFS_NAME = "lnreader_plugin_storage"
        const val DB_INFIX = "_DB_"
        val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun prefKey(pluginId: String, key: String) = pluginId + DB_INFIX + key
    }
}
