package org.skepsun.kototoro.core.source

import okio.ByteString.Companion.encodeUtf8

/** Shared identity and URL rules for Mihon, Tsundoku, and Aniyomi extensions across Android, desktop, and iOS. */
object MihonModelRules {
    private val safeTags = setOf("safe", "all ages", "non-h", "sfw", "非h", "正常向", "全年龄", "全年龄向")
    private val adultTags = setOf("adult", "hentai", "18+", "nsfw", "mature", "ecchi", "smut", "explicit", "r18", "r-18")

    fun contentRating(isNsfw: Boolean, explicit: String?, genres: List<String>): String? = when {
        isNsfw -> "ADULT"
        explicit in setOf("SAFE", "SUGGESTIVE", "ADULT") -> explicit
        genres.any { it.lowercase() in safeTags } -> "SAFE"
        genres.any { it.trim().lowercase() in adultTags } -> "ADULT"
        else -> null
    }

    /**
     * Collision-resistant 63-bit positive non-zero ID derived from SHA-256.
     *
     * Base-31 polynomial hashes (both 32-bit `String.hashCode()` and 64-bit `longHashCode()`) collide
     * deterministically on sequential Crockford Base32 TSIDs used by servers such as Komga (e.g. `0P`/`11`
     * through `0X`/`19`, since `'P' - '1' == 31`).
     */
    private fun stableId(identity: String): Long {
        val digest = identity.encodeUtf8().sha256()
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (digest[i].toLong() and 0xFFL)
        }
        val positive = result and Long.MAX_VALUE
        return if (positive == 0L) 1L else positive
    }

    fun contentId(url: String, sourceName: String, title: String): Long {
        val identity = url.ifBlank { title.ifBlank { "unknown" } }
        return stableId("$sourceName|manga|$identity")
    }

    fun chapterId(url: String, sourceName: String, parentUrl: String? = null): Long {
        val identity = if (parentUrl == null) "$sourceName|chapter|$url"
        else "$sourceName|chapter|$parentUrl|$url"
        return stableId(identity)
    }

    fun pageId(chapterIdentity: String, index: Int): Long =
        stableId("$chapterIdentity|page|$index")

    /** Previous 64-bit base-31 polynomial hash; retained for migration and legacy snapshot detection. */
    fun legacyContentId(url: String, sourceName: String, title: String): Long {
        val identity = url.ifBlank { title.ifBlank { "unknown" } }
        var hash = 1125899906842597L
        for (character in "$sourceName|manga|$identity") hash = 31 * hash + character.code
        return hash and Long.MAX_VALUE
    }

    /** Previous 32-bit base-31 `String.hashCode()`; retained for migration and legacy snapshot detection. */
    fun legacyChapterId(url: String, sourceName: String, parentUrl: String? = null): Long {
        val identity = if (parentUrl == null) "$sourceName|chapter|$url"
        else "$sourceName|chapter|$parentUrl|$url"
        return identity.hashCode().toLong() and Long.MAX_VALUE
    }

    /** Previous Android Aniyomi episode ID hash before unifying on [chapterId]. */
    fun legacyAniyomiEpisodeId(url: String, sourceName: String): Long =
        "$sourceName|episode|$url".hashCode().toLong() and Long.MAX_VALUE

    fun isExtensionSourceName(sourceName: String): Boolean =
        sourceName.startsWith("MIHON_") ||
            sourceName.startsWith("TSUNDOKU_") ||
            sourceName.startsWith("ANIYOMI_")

    /**
     * True iff [id] has the exact bit pattern produced by `Int.hashCode().toLong() and Long.MAX_VALUE`
     * (either `0..Int.MAX_VALUE` for non-negative `hashCode()`, or `0x7FFF_FFFF_8000_0000L..Long.MAX_VALUE`
     * for negative sign-extended `hashCode()`).
     */
    fun isLegacyChapterIdShape(id: Long): Boolean =
        id == (id.toInt().toLong() and Long.MAX_VALUE)

    /**
     * All legacy 32-bit chapter IDs that older builds could have generated for a chapter of [sourceName],
     * including absolute, `baseUrl`-stripped (see [parentUrlVariants]), parent-less, and legacy Aniyomi forms.
     */
    fun legacyChapterIds(url: String, sourceName: String, parentUrl: String? = null): Set<Long> {
        if (!isExtensionSourceName(sourceName) || url.isBlank()) return emptySet()
        val ids = LinkedHashSet<Long>(6)
        val parentVariants = parentUrlVariants(parentUrl)
        val urlVariants = LinkedHashSet<String>(2)
        urlVariants += url
        stripOrigin(url)?.let { urlVariants += it }
        for (chapterUrl in urlVariants) {
            for (parent in parentVariants) {
                ids += legacyChapterId(chapterUrl, sourceName, parent)
            }
            if (sourceName.startsWith("ANIYOMI_")) {
                ids += legacyAniyomiEpisodeId(chapterUrl, sourceName)
            }
        }
        return ids
    }

    /**
     * True when [id], the ID a stored chapter row or download entry carries itself, predates the SHA-256 upgrade.
     * The shape alone decides: the parent URL it was hashed with may no longer be known, for example after the
     * source moved to another address. To match an ID against other chapters, use [isLegacyChapterId].
     */
    fun isLegacyStoredChapterId(id: Long, url: String, sourceName: String): Boolean =
        isLegacyChapterIdShape(id) && url.isNotBlank() && isExtensionSourceName(sourceName)

    /** True iff [id] is a legacy 32-bit extension chapter ID for `(sourceName, parentUrl, url)`. */
    fun isLegacyChapterId(id: Long, url: String, sourceName: String, parentUrl: String? = null): Boolean {
        if (!isLegacyChapterIdShape(id)) return false
        return id in legacyChapterIds(url, sourceName, parentUrl)
    }

    /**
     * Alternate 63-bit SHA-256 chapter IDs produced when an extension switches between absolute,
     * `baseUrl`-stripped (see [parentUrlVariants]), or blank parent URL forms.
     */
    fun alternateParentChapterIds(url: String, sourceName: String, parentUrl: String? = null): Set<Long> {
        if (!isExtensionSourceName(sourceName) || url.isBlank()) return emptySet()
        return parentUrlVariants(parentUrl).mapTo(LinkedHashSet()) { chapterId(url, sourceName, it) }
    }

    /**
     * Every parent URL a chapter of [parentUrl] may have been hashed with: none, the URL itself, and the URL with a
     * `baseUrl` stripped. A `baseUrl` can end in a path (`https://host/en`, a reverse proxy's `/komga`) that is not
     * known here, so each path suffix is a candidate.
     */
    private fun parentUrlVariants(parentUrl: String?): Set<String?> {
        val variants = LinkedHashSet<String?>()
        variants += null
        if (parentUrl.isNullOrBlank()) return variants
        variants += parentUrl
        val path = stripOrigin(parentUrl) ?: parentUrl
        val pathEnd = path.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) path.length else it }
        var slash = path.indexOf('/')
        while (slash in 0 until pathEnd) {
            variants += path.substring(slash)
            slash = path.indexOf('/', startIndex = slash + 1)
        }
        return variants
    }

    /**
     * True when [error] (or one of its causes) looks like a malformed or doubled-host URL failure
     * (e.g. an extension prepending `baseUrl` to an already-absolute URL), so retrying with `baseUrl`
     * stripped is warranted without flipping URLs on transient HTTP 5xx or timeout errors.
     */
    fun isStrippedUrlRetryError(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is IllegalArgumentException) return true
            when (current::class.simpleName) {
                "MalformedURLException",
                "URISyntaxException",
                "UnknownHostException",
                -> return true
            }
            val next = current.cause
            if (next === current) break
            current = next
            depth++
        }
        return false
    }

    private fun stripOrigin(url: String): String? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val schemeEnd = url.indexOf("://")
        val pathStart = url.indexOf('/', startIndex = schemeEnd + 3)
        return if (pathStart > 0) url.substring(pathStart) else null
    }

    /**
     * Mihon/Aniyomi's scanlator is a credit, not a translation branch. Groups become branches only when they offer
     * competing versions of one chapter number; otherwise every chapter stays on one list, as Mihon shows it
     * (Komga credits per-book translators, so a series with partly filled metadata would otherwise split).
     */
    fun <T> scanlatorBranches(chapters: List<T>, scanlator: (T) -> String?, number: (T) -> Float): Boolean {
        val owners = HashMap<Float, String?>()
        for (chapter in chapters) {
            val group = scanlator(chapter)?.takeIf(String::isNotBlank)
            val key = number(chapter)
            if (key !in owners) owners[key] = group else if (owners[key] != group) return true
        }
        return false
    }

    fun resolveUrl(baseUrl: String, url: String?): String? = when {
        url.isNullOrBlank() -> null
        url.startsWith("http") -> url
        url.startsWith("//") -> "https:$url"
        baseUrl.isNotBlank() -> baseUrl.trimEnd('/') + "/" + url.trimStart('/')
        else -> url
    }

    /** Preserve the existing Android cover-request policy without replacing a source-declared Referer. */
    fun coverReferer(imageUrl: String, declaredReferer: String?): String? =
        if (declaredReferer == null &&
            (imageUrl.contains("hitomi.la") || imageUrl.contains("gold-usergeneratedcontent.net"))) {
            "https://hitomi.la/"
        } else null

    /**
     * Repairs malformed or duplicated protocols (e.g. `https://ahttps//a/path` -> `https://a/path`)
     * while preserving valid absolute URLs required by extensions such as Komga (`$baseUrl/api/v1/series/<id>`).
     */
    fun repairMangaUrl(url: String): String {
        val embeddedProtocol = url.indexOf("http", startIndex = 1)
        var result = if (embeddedProtocol > 0) url.substring(embeddedProtocol) else url
        result = result.replace(Regex("^(https?)/+"), "$1://")
        return result
    }

    /** ID-only URLs are deliberately kept unchanged: several extensions use them as API parameters. */
    fun mangaUrl(baseUrl: String, url: String): String {
        var result = repairMangaUrl(url)
        if (baseUrl.isNotBlank() && result.startsWith(baseUrl.trimEnd('/'))) {
            val stripped = result.substring(baseUrl.trimEnd('/').length)
            if (stripped.startsWith('/') || stripped.isEmpty()) result = stripped
        }
        return result
    }

    fun cleanGenre(value: String): String {
        val match = Regex("""^\w+\((\w+)=([^,)]+)""").find(value)
        if (match != null) return match.groupValues[2]
        return if (value.matches(Regex("""^\w+=[^,)]+\)?$"""))) "" else value
    }
}
