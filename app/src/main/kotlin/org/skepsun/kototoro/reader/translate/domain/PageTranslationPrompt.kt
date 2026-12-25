package org.skepsun.kototoro.reader.translate.domain

import java.util.Locale

/**
 * Asks a general language model for several lines at once, so that it can use the lines around each one, for example
 * to correct characters that were misread.
 */
internal object PageTranslationPrompt {
    private const val MAX_LINES = 12
    private const val MAX_CHARS = 1200
    private val numbered = Regex("""^\s*(\d{1,3})\s*[.．、:：)）]\s*(.*)$""")
    private val lineBreak = Regex("""\s*\n\s*""")

    /** Splits the texts into groups that fit into the context of the model; the order is kept. */
    fun split(texts: List<String>): List<List<String>> {
        val groups = mutableListOf<MutableList<String>>()
        var chars = 0
        for (text in texts) {
            val group = groups.lastOrNull()
            if (group == null || group.size == MAX_LINES || chars + text.length > MAX_CHARS) {
                groups += mutableListOf(text)
                chars = text.length
            } else {
                group += text
                chars += text.length
            }
        }
        return groups
    }

    fun build(texts: List<String>, sourceLang: String, targetLang: String): String {
        val separator = if (sourceLang.substringBefore('-').lowercase() in setOf("ja", "zh")) "" else " "
        return buildString {
            append("You are a professional translator of comics and novels. Below are ${texts.size} numbered lines of ")
            append(languageName(sourceLang))
            append(" text in reading order. They were read by OCR, so a few characters may have been mistaken for ")
            append("similar-looking ones; use the context to correct them silently.\nTranslate every line into natural, ")
            append("colloquial ")
            append(languageName(targetLang))
            append(". Keep the numbering, write exactly one line per item, and output only the translations without ")
            append("explanations.\n")
            texts.forEachIndexed { index, text ->
                append("\n${index + 1}. ")
                append(text.trim().replace(lineBreak, separator))
            }
        }
    }

    /** The translations by position; null where the answer has none. */
    fun parse(answer: String, count: Int): List<String?> {
        val result = arrayOfNulls<StringBuilder>(count)
        var current: StringBuilder? = null
        for (line in answer.lines()) {
            val match = numbered.matchEntire(line)
            val index = match?.groupValues?.get(1)?.toInt()?.minus(1)
            if (index != null) {
                // Numbers that were not asked for, or were answered before, are dropped.
                current = StringBuilder(match.groupValues[2].trim())
                if (index in 0 until count && result[index] == null) result[index] = current
            } else if (line.isNotBlank()) {
                current?.append(' ')?.append(line.trim())
            }
        }
        if (count == 1 && result[0] == null) result[0] = StringBuilder(answer.trim())
        return result.map { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
    }

    private fun languageName(tag: String): String {
        val locale = Locale.forLanguageTag(tag.trim().replace('_', '-'))
        if (locale.language == "zh") {
            val isTraditional = locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")
            return if (isTraditional) "Traditional Chinese" else "Simplified Chinese"
        }
        return locale.getDisplayLanguage(Locale.ENGLISH).ifBlank { tag }
    }
}
