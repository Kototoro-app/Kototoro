package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.net.subtitle.subtitleAssetCacheKey
import org.skepsun.kototoro.desktop.player.MAX_SUBTITLE_DELAY_MS
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties

/** Scope to an exact media stream, not a title, native track index or global preference.
 *  Raw stream URLs may contain authentication information; only digests are saved. */
internal fun desktopSubtitleOffsetKey(
    contentId: Long?,
    contentSource: String?,
    chapterId: Long,
    chapterSource: String?,
    streamId: Long,
    streamSource: String?,
    streamIndex: Int,
    streamUrl: String,
    asset: DesktopValidatedSubtitle,
    savesProgress: Boolean,
): String? {
    if (!savesProgress || contentId == null || contentId == 0L || chapterId == 0L || streamId == 0L ||
        contentSource.isNullOrBlank() || chapterSource.isNullOrBlank() || streamSource.isNullOrBlank() ||
        streamUrl.isBlank() || streamIndex < 0
    ) return null
    val digest = MessageDigest.getInstance("SHA-256")
    listOf("subtitle-offset-v2", contentSource, contentId.toString(), chapterSource, chapterId.toString(),
        streamSource, streamId.toString(), streamIndex.toString(), streamUrl, asset.originalHash,
        subtitleAssetCacheKey(asset.normalized)).forEach { field ->
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Device-only offset preferences. No subtitle files, source URLs, provider keys or credentials are persisted. */
internal class DesktopSubtitleTimingStore(root: Path) {
    private val path = root.resolve("subtitle-timing.properties")

    fun read(key: String?): Long = synchronized(lock) {
        if (key == null) return@synchronized 0L
        readAll()[key]?.toString()?.toLongOrNull()?.takeIf { it in -MAX_SUBTITLE_DELAY_MS..MAX_SUBTITLE_DELAY_MS } ?: 0L
    }

    fun save(key: String?, millis: Long) = synchronized(lock) {
        if (key == null) return@synchronized
        require(key.matches(keyPattern) && millis in -MAX_SUBTITLE_DELAY_MS..MAX_SUBTITLE_DELAY_MS)
        val values = readAll()
        if (millis == 0L) values.remove(key) else {
            // Bounded device data, even if a user's sources use frequently rotating signed stream links.
            if (!values.containsKey(key) && values.size >= 512) values.remove(values.keys.first())
            values[key] = millis.toString()
        }
        Files.createDirectories(path.parent)
        val temporary = Files.createTempFile(path.parent, "subtitle-timing-", ".tmp")
        try {
            Files.newOutputStream(temporary).use { values.store(it, null) }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
        Unit
    }

    private fun readAll(): Properties {
        val result = Properties()
        runCatching {
            if (Files.isRegularFile(path) && Files.size(path) <= 128 * 1024) {
                Files.newInputStream(path).use(result::load)
                result.keys.toList().forEach { key ->
                    if (!key.toString().matches(keyPattern) ||
                        result[key]?.toString()?.toLongOrNull()?.let { it in -MAX_SUBTITLE_DELAY_MS..MAX_SUBTITLE_DELAY_MS } != true
                    ) result.remove(key)
                }
                while (result.size > 512) result.remove(result.keys.first())
            }
        }.onFailure { result.clear() }
        return result
    }

    private companion object {
        val lock = Any()
        val keyPattern = Regex("[a-f0-9]{64}")
    }
}

internal data class DesktopTimedSubtitle(val asset: DesktopValidatedSubtitle, val offsetKey: String?)
