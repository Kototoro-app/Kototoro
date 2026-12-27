package org.skepsun.kototoro.extensions.repo

import android.content.Context
import androidx.core.content.edit

/**
 * Extension repositories the user removed in Kototoro Pure, with the time of the removal. Pure takes missing
 * repositories over from the full app on every Drive sync, so it has to know which ones are missing on purpose.
 */
object RepositoryRemovalLog {

    private const val PREFS_NAME = "pure_repository_removals"
    private const val SEPARATOR = '|'

    fun record(
        context: Context,
        type: ExternalExtensionType,
        baseUrl: String,
        removedAt: Long = System.currentTimeMillis(),
    ) {
        val prefs = prefs(context)
        val key = "${type.name}$SEPARATOR$baseUrl"
        if (removedAt > prefs.getLong(key, 0L)) prefs.edit { putLong(key, removedAt) }
    }

    fun entries(context: Context): Map<Pair<ExternalExtensionType, String>, Long> =
        prefs(context).all.mapNotNull { (key, value) ->
            val type = ExternalExtensionType.entries.find { it.name == key.substringBefore(SEPARATOR) }
            if (type == null || value !is Long) null else (type to key.substringAfter(SEPARATOR)) to value
        }.toMap()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
