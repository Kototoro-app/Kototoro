package org.skepsun.kototoro.core.lnreader

import android.content.Context
import androidx.core.content.edit

/**
 * Persistent key-value store behind the `@libs/storage` module of LNReader plugins.
 *
 * Mirrors LNReader's own layout (`<pluginId>_DB_<key>` holding `{created, value, expires?}` as JSON), so a plugin sees
 * the same semantics it has in the original app: values survive across calls and app restarts, and an expired value
 * reads as missing (`LNReaderStorageValues` in source-lnreader). The plugin settings screen writes the very same entries.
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

    private companion object {
        const val PREFS_NAME = "lnreader_plugin_storage"
        const val DB_INFIX = "_DB_"

        fun prefKey(pluginId: String, key: String) = pluginId + DB_INFIX + key
    }
}
