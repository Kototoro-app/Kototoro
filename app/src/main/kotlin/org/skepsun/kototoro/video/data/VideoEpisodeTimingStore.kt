package org.skepsun.kototoro.video.data

import android.content.Context
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.ui.ReaderState
import java.security.MessageDigest

/**
 * Optional local-only timing for a video history position. The snapshot does not decide playback
 * or change synced history. A different episode, source, position or fraction cannot reuse it.
 */
internal object VideoEpisodeTimingStore {
    fun save(context: Context, content: Content, state: ReaderState, durationMs: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = key(content)
        val editor = prefs.edit()
        if (durationMs > state.page && state.page > 0 && state.scroll in 1..9_999) {
            editor.putString(key, "${state.chapterId}:${state.page}:${state.scroll}:$durationMs")
        } else {
            editor.remove(key)
        }
        editor.apply()
    }

    fun remainingMs(context: Context, content: Content, history: ContentHistory): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return parseVideoEpisodeRemainingMs(
            prefs.getString(key(content), null),
            history.chapterId,
            history.page,
            history.scroll,
        )
    }

    private fun key(content: Content): String {
        val identity = "${content.source.name}\u0000${content.id}\u0000${content.url}"
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private const val PREFS = "video_episode_timing"
}

internal fun parseVideoEpisodeRemainingMs(
    snapshot: String?,
    chapterId: Long,
    positionMs: Int,
    scroll: Int,
): Long? {
    if (positionMs <= 0 || scroll !in 1..9_999) return null
    val parts = snapshot?.split(':', limit = 4) ?: return null
    if (parts.size != 4 ||
        parts[0].toLongOrNull() != chapterId ||
        parts[1].toIntOrNull() != positionMs ||
        parts[2].toIntOrNull() != scroll
    ) return null
    val durationMs = parts[3].toLongOrNull() ?: return null
    if (durationMs <= positionMs || (positionMs.toFloat() / durationMs * 10_000).toInt() != scroll) return null
    return durationMs - positionMs
}
