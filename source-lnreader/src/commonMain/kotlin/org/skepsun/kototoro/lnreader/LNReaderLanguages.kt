package org.skepsun.kototoro.lnreader

/**
 * LNReader names a plugin's language by its native name ("Русский", "中文, 汉语, 漢語"); the app's language filters
 * work on BCP 47 tags. Unknown names (and "Multi") map to "", which is language-agnostic.
 */
object LNReaderLanguages {
    private val codes = mapOf(
        "english" to "en",
        "русский" to "ru",
        "español" to "es",
        "العربية" to "ar",
        "français" to "fr",
        "türkçe" to "tr",
        "bahasa indonesia" to "id",
        "中文, 汉语, 漢語" to "zh",
        "中文" to "zh",
        "português" to "pt",
        "tiếng việt" to "vi",
        "ไทย" to "th",
        "日本語" to "ja",
        "조선말, 한국어" to "ko",
        "한국어" to "ko",
        "українська" to "uk",
        "বাংলা" to "bn",
        "polski" to "pl",
        "deutsch" to "de",
        "italiano" to "it",
    )

    fun code(language: String): String {
        val name = language.replace("\u200e", "").replace("\u200f", "").trim()
        if (name.length in 2..3 && name.all { it.isLetter() && it.code < 128 }) return name.lowercase()
        return codes[name.lowercase()] ?: ""
    }
}
