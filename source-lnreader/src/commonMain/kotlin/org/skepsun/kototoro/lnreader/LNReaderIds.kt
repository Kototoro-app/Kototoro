package org.skepsun.kototoro.lnreader

/**
 * Android's identity rules for LNReader plugins, so works saved on one platform are the same rows on the other
 * (library, history, backups and sync key on these IDs and URLs):
 * - the source is `JSON_LNREADER_<hex of hashCode(site or plugin id)>` (`JsonSourceManager.generateSourceId`);
 * - a work's ID is the positive 31-bit `hashCode` of the plugin's novel path (`LNReaderContentRepository`);
 * - a chapter's ID adds its index to the hash of its path, and its URL is `novelPath|||chapterPath`.
 */
object LNReaderIds {
    const val SOURCE_PREFIX = "JSON_LNREADER_"
    const val CHAPTER_SEPARATOR = "|||"
    const val CONTENT_TYPE = "NOVEL"

    fun owns(sourceName: String): Boolean = sourceName.startsWith(SOURCE_PREFIX)

    /** `JsonSourceManager.generateSourceId(site.ifBlank { id }, LNREADER)` on Android. */
    fun sourceId(site: String, pluginId: String): String =
        SOURCE_PREFIX + javaHashCode(site.ifBlank { pluginId }).toUInt().toString(16).uppercase()

    fun contentId(path: String): Long = javaHashCode(path).toLong() and 0x7FFFFFFF

    fun chapterId(path: String, index: Int): Long = (javaHashCode(path).toLong() and 0x7FFFFFFF) + index

    fun chapterUrl(novelPath: String, chapterPath: String): String = novelPath + CHAPTER_SEPARATOR + chapterPath

    /** The plugin's own chapter path inside a chapter URL. */
    fun chapterPath(chapterUrl: String): String {
        val parts = chapterUrl.split(CHAPTER_SEPARATOR, limit = 2)
        return if (parts.size == 2) parts[1] else chapterUrl
    }

    /** `java.lang.String.hashCode`, over UTF-16 code units, on every platform. */
    fun javaHashCode(value: String): Int {
        var hash = 0
        for (char in value) hash = 31 * hash + char.code
        return hash
    }

    /**
     * The web page of a chapter (Android's `chapterBrowserUrl`): the site is whatever [publicUrl] has in front of
     * the novel path.
     */
    fun chapterBrowserUrl(publicUrl: String, chapterUrl: String): String? {
        if (!chapterUrl.contains(CHAPTER_SEPARATOR)) return null
        val novelPath = chapterUrl.substringBefore(CHAPTER_SEPARATOR)
        val chapterPath = chapterUrl.substringAfter(CHAPTER_SEPARATOR)
        if (chapterPath.startsWith("http", ignoreCase = true)) return chapterPath
        val trimmedNovel = novelPath.trimStart('/')
        if (trimmedNovel.isEmpty() || !publicUrl.endsWith(trimmedNovel, ignoreCase = true)) return null
        val site = publicUrl.dropLast(trimmedNovel.length).trimEnd('/')
        if (!site.startsWith("http", ignoreCase = true)) return null
        return site + "/" + chapterPath.trimStart('/')
    }
}
