package org.skepsun.kototoro.reader.translate.domain

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * HTML wire format of the free Google endpoint. Neighbouring texts travel as the paragraphs of one document, so the
 * service sees them in context. The endpoint is undocumented, therefore [decode] only accepts an intact document.
 */
internal object GoogleHtmlTranslation {

    /** Characters of one HTML document, markup and entities included; the service refuses about 5000. */
    const val MAX_HTML_CHARS = 4000

    /** Source characters in one plain request; those are GET, so percent-encoded text has to fit in the URL. */
    const val MAX_PLAIN_CHARS = 1500

    private const val MAX_PARAGRAPHS = 50
    private const val SENTENCE_ENDS = ".!?…。！？؟۔"
    private val HTML_SPACES = Regex("[ \\t\\r\\n\\u000C]+")
    private const val CLOSING_MARKS = "\"'”’»)]」』）】"

    /** Groups consecutive texts, each from [splitForHtml], in their original order. */
    fun batches(texts: List<String>): List<List<String>> {
        val result = ArrayList<MutableList<String>>()
        var chars = 0
        for (text in texts) {
            val current = result.lastOrNull()
            val length = encodeParagraph(current?.size ?: 0, text).length
            if (current == null || current.size >= MAX_PARAGRAPHS || chars + length > MAX_HTML_CHARS) {
                result += mutableListOf(text)
                chars = encodeParagraph(0, text).length
            } else {
                current += text
                chars += length
            }
        }
        return result
    }

    /** A short single line has no structure worth any markup. */
    fun needsHtml(batch: List<String>): Boolean =
        batch.size > 1 || batch.any { '\n' in it || it.length > MAX_PLAIN_CHARS }

    fun encode(texts: List<String>): String =
        texts.withIndex().joinToString("") { (index, text) -> encodeParagraph(index, text) }

    /**
     * Returns the plain text of each paragraph in request order. Null when a paragraph is missing, repeated or empty,
     * or when text sits outside of them: a neighbour may then hold the wrong translation.
     */
    fun decode(html: String, count: Int): List<String>? {
        val body = Jsoup.parseBodyFragment(html).body()
        val paragraphs = body.children()
        if (paragraphs.size != count || body.textNodes().any { !it.isBlank }) return null
        val byId = paragraphs.filter { it.normalName() == "p" }.associateBy { it.id() }
        return List(count) { index ->
            val paragraph = byId[index.toString()] ?: return null
            paragraph.plainText().ifEmpty { return null }
        }
    }

    private fun Element.plainText(): String {
        val text = StringBuilder()
        traverse { node, _ ->
            when {
                node is TextNode -> text.append(node.wholeText.replace(HTML_SPACES, " "))
                node.normalName() == "br" -> text.append('\n')
            }
        }
        return text.lines().joinToString("\n") { it.replace(HTML_SPACES, " ").trim() }.trim()
    }

    /** Pieces of [text] that each fit into an HTML request of their own, whatever their markup adds. */
    fun splitForHtml(text: String): List<String> =
        split(text, MAX_HTML_CHARS - paragraph(0, "").length) { encode(it).length }

    /**
     * Cuts [text] into pieces that cost at most [maxCost]: after a line, else a sentence, else a word.
     * Loses nothing but the difference between line break styles.
     */
    fun split(text: String, maxCost: Int, cost: (Char) -> Int = { 1 }): List<String> {
        val lines = normalizeLineBreaks(text)
        val pieces = ArrayList<String>()
        var start = 0
        while (true) {
            var limit = start
            var total = 0
            while (limit < lines.length) {
                total += cost(lines[limit])
                if (total > maxCost) break
                limit++
            }
            if (limit == lines.length) break
            val end = cutPosition(lines, start, limit)
            pieces += lines.substring(start, end)
            start = end
        }
        pieces += lines.substring(start)
        return pieces
    }

    private fun cutPosition(text: String, start: Int, limit: Int): Int {
        // A cut in the first half would only produce needless tiny pieces.
        val candidates = limit downTo start + (limit - start) / 2 + 1
        return candidates.firstOrNull { text[it - 1] == '\n' }
            ?: candidates.firstOrNull { isSentenceEnd(text, it) }
            ?: candidates.firstOrNull { text[it - 1].isWhitespace() }
            ?: if (text[limit - 1].isHighSurrogate()) limit - 1 else limit
    }

    private fun isSentenceEnd(text: String, position: Int): Boolean {
        if (text[position] in SENTENCE_ENDS || text[position] in CLOSING_MARKS) return false
        var last = position - 1
        while (last > 0 && text[last] in CLOSING_MARKS) last--
        // An ASCII dot inside a number or an address is not a sentence end.
        return text[last] in SENTENCE_ENDS && (text[last].code > 0x7F || text[position].isWhitespace())
    }

    /**
     * Translates consecutive [pieces] of one text and puts them back together. Blank when any piece failed,
     * so that a truncated translation is never shown or cached.
     */
    suspend fun translatePieces(
        pieces: List<String>,
        targetLang: String,
        translate: suspend (String) -> String,
    ): String {
        val spaced = targetLang.substringBefore('-').lowercase() !in setOf("zh", "ja", "th")
        return buildString {
            var gap = ""
            for (piece in pieces) {
                val core = piece.trim()
                gap += piece.takeWhile { it.isWhitespace() }
                if (core.isEmpty()) continue
                val translation = translate(core).trim().ifEmpty { return "" }
                if (isNotEmpty()) append(if ('\n' in gap) gap else if (spaced) " " else "")
                append(translation)
                gap = piece.takeLastWhile { it.isWhitespace() }
            }
        }
    }

    private fun normalizeLineBreaks(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

    private fun paragraph(index: Int, content: String): String = "<p id=\"$index\">$content</p>"

    private fun encode(char: Char): String = when (char) {
        '&' -> "&amp;"
        '<' -> "&lt;"
        '>' -> "&gt;"
        '\n' -> "<br>"
        else -> char.toString()
    }

    private fun encodeParagraph(index: Int, text: String): String =
        paragraph(index, buildString { normalizeLineBreaks(text).forEach { append(encode(it)) } })
}
