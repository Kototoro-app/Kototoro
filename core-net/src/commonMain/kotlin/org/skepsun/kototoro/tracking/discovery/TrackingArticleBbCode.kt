package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.JsonObject

internal const val SHIKIMORI_REVIEW_TOPIC = "Topics::EntryTopics::ReviewTopic"
internal const val SHIKIMORI_ORIGIN = "https://shikimori.io"

/** The topics API includes generated HTML for news/entry cards; only its canonical author-written body is an article. */
internal fun shikimoriArticleBody(topic: JsonObject): TrackingArticleBody? =
    completeTrackingArticleBody(topic.str("body"), TrackingArticleFormat.SHIKIMORI_BBCODE)

internal fun isShikimoriReviewTopic(topic: JsonObject): Boolean =
    topic.str("type") in setOf("Review", "ReviewTopic", SHIKIMORI_REVIEW_TOPIC) || topic.str("kind") == "review"

internal fun shikimoriTopicUrl(topic: JsonObject): String? = topic.str("url")?.takeIf { it.isNotBlank() }
    ?: topic.str("id")?.takeIf { it.isNotEmpty() && it.all { char -> char in '0'..'9' } }
        ?.let { "$SHIKIMORI_ORIGIN/forum/$it" }

private val tag = Regex(
    """\[(/?)(b|i|s|u|center|right|color|size|br|hr|p|h3|quote|spoiler(?:_v1)?|list|\*|url|anime|manga|ranobe|character|person|topic|user|img|image|video|poster|code)(?:=([^\]\r\n]*))?\]""",
    RegexOption.IGNORE_CASE,
)
private val safeExplicitUrl = Regex("""(?i)https?://[^\s<>()\[\]\\]+""")
private val mediaTags = setOf("img", "image", "poster", "video")
private val inlineSpoiler = Regex("""\|\|([^|\r\n]+)\|\|""")
private val inAppEntryPaths = mapOf(
    "anime" to "animes", "manga" to "mangas", "ranobe" to "ranobe",
    "character" to "characters", "person" to "people",
)

/**
 * Convert an explicit subset of the providers' BBCode to the existing native Markdown pipeline.
 * No WebView, web HTML, fetches, events, images, or arbitrary tags. Unknown BBCode stays visible as text.
 * Spoilers normalize to the same reserved markers that the article reader hides by default.
 */
fun shikimoriArticleMarkdown(source: String): String = trackingBbCodeMarkdown(source, shikimori = true)

fun mangaUpdatesArticleMarkdown(source: String): String = trackingBbCodeMarkdown(source, shikimori = false)

private fun trackingBbCodeMarkdown(source: String, shikimori: Boolean): String {
    val normalized = source.replace("~!", "&#126;!").replace("!~", "!&#126;")
    val mediaEnd = mediaTags.associateWith { name -> normalized.lastIndexOf("[/$name]", ignoreCase = true) }
    val output = StringBuilder(normalized.length)
    var from = 0
    var quoteDepth = 0
    var listDepth = 0
    var spoilerDepth = 0
    var openUrl: String? = null
    var inCode = false
    var inMedia: String? = null

    fun text(start: Int, end: Int) {
        if (inMedia != null) return
        for (i in start until end) {
            val c = normalized[i]
            output.append(c)
            if (c == '\n' && quoteDepth > 0) output.append(">".repeat(quoteDepth)).append(' ')
        }
    }

    for (match in tag.findAll(normalized)) {
        val closing = match.groupValues[1].isNotEmpty()
        val name = match.groupValues[2].lowercase()
        val argument = match.groupValues[3]
        text(from, match.range.first)
        from = match.range.last + 1
        if (inMedia != null) {
            if (closing && inMedia == name) inMedia = null
            continue
        }
        if (inCode && !(closing && name == "code")) {
            text(match.range.first, from)
            continue
        }
        when (name) {
            "b" -> output.append("**")
            "i" -> output.append('*')
            "s" -> output.append("~~")
            "u", "center", "right", "color", "size" -> Unit
            "br" -> if (!closing) output.append(if (quoteDepth > 0) "\n> " else "  \n")
            "hr" -> if (!closing) output.append("\n\n---\n\n")
            "p" -> if (closing) output.append("\n\n")
            "h3" -> output.append(if (closing) "\n\n" else "\n\n### ")
            "quote" -> {
                if (!closing) {
                    quoteDepth = (quoteDepth + 1).coerceAtMost(6)
                    output.append("\n\n").append(">".repeat(quoteDepth)).append(' ')
                } else {
                    quoteDepth = (quoteDepth - 1).coerceAtLeast(0)
                    output.append("\n\n")
                }
            }
            "spoiler", "spoiler_v1" -> {
                if (closing && spoilerDepth > 0) {
                    if (--spoilerDepth == 0) output.append("!~")
                } else if (!closing && spoilerDepth++ == 0) {
                    output.append("~!")
                }
            }
            "list" -> {
                listDepth = (if (closing) listDepth - 1 else listDepth + 1).coerceIn(0, 6)
                if (closing && listDepth == 0) output.append("\n\n")
            }
            "*" -> if (!closing) output.append('\n').append("  ".repeat((listDepth - 1).coerceAtLeast(0))).append("- ")
            "code" -> {
                inCode = !closing
                output.append("\n\n~~~\n")
            }
            "url", "anime", "manga", "ranobe", "character", "person", "topic", "user" -> {
                if (!closing) {
                    val numericArgument = argument.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
                    openUrl = when {
                        shikimori && name in inAppEntryPaths && numericArgument != null ->
                            "$SHIKIMORI_ORIGIN/${inAppEntryPaths.getValue(name)}/$numericArgument"
                        argument.matches(safeExplicitUrl) -> argument
                        name == "url" && argument.isEmpty() ->
                            normalized.substring(from, minOf(normalized.length, from + 2_048)).let { tail ->
                                tail.indexOf("[/url]", ignoreCase = true).takeIf { it >= 0 }
                                    ?.let { end -> tail.substring(0, end).takeIf { it.matches(safeExplicitUrl) } }
                            }
                        else -> null
                    }
                    if (openUrl != null) output.append('[')
                } else {
                    openUrl?.let { output.append("](").append(it).append(')') }
                    openUrl = null
                }
            }
            "img", "image", "poster", "video" ->
                if (!closing && mediaEnd.getValue(name) >= from) inMedia = name
        }
    }
    text(from, normalized.length)
    return output.toString().let { if (shikimori) normalizeShikimoriInlineSpoilers(it) else it }
}

/** Inline pipes inside a block spoiler may not close that block. */
private fun normalizeShikimoriInlineSpoilers(source: String): String = buildString {
    var index = 0
    while (index < source.length) {
        val block = source.indexOf("~!", index).takeIf { it >= 0 } ?: source.length
        append(inlineSpoiler.replace(source.substring(index, block)) { "~!${it.groupValues[1]}!~" })
        if (block == source.length) break
        val close = source.indexOf("!~", block + 2)
        index = if (close < 0) source.length else close + 2
        append(source, block, index)
    }
}

/** MangaUpdates sends nested author.user_info, not a top-level author.username in current responses. */
internal fun parseMangaUpdatesComments(json: JsonObject): List<TrackingCommentThread> =
    json.arr("results").take(12).mapNotNull { element ->
        val record = (element as? JsonObject)?.obj("record") ?: return@mapNotNull null
        val authorObject = record.obj("author")
        val user = authorObject.obj("user_info")
        val author = user.str("username") ?: authorObject.str("name") ?: authorObject.str("username").orEmpty()
        val raw = record.str("content").orEmpty().trim()
        val id = record.str("id").orEmpty()
        if (id.isBlank() || author.isBlank() || raw.isEmpty()) return@mapNotNull null
        val title = record.str("subject")
        val preview = hideAniListReviewSpoilers(mangaUpdatesArticleMarkdown(raw.take(8_000))).take(600)
        TrackingCommentThread(
            id = id,
            author = author,
            avatarUrl = user.obj("avatar").str("url"),
            userUrl = user.str("url"),
            postedAt = record.obj("time_added").let { it.str("as_rfc3339") ?: it.str("as_string") }?.take(10),
            content = listOfNotNull(title, preview.takeIf { it.isNotBlank() }).joinToString("\n").take(600),
            title = title,
            body = completeTrackingArticleBody(raw, TrackingArticleFormat.MANGAUPDATES_BBCODE),
        )
    }
