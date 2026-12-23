package org.skepsun.kototoro.core.net.subtitle

enum class SubtitleProviderId { OPENSUBTITLES, ASSRT, SUBDL }

enum class SubtitleMediaKind { MOVIE, SERIES }

/** The series episode must be explicit. Do not infer season 1 from an absolute episode number. */
data class SubtitleSearchQuery(
    val title: String,
    val kind: SubtitleMediaKind,
    val year: Int? = null,
    val imdbId: String? = null,
    val tmdbId: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val languages: List<String> = emptyList(),
)

data class SubtitleCandidate(
    val provider: SubtitleProviderId,
    val id: String,
    val title: String,
    val language: String? = null,
    val release: String? = null,
    val format: String? = null,
    val fileName: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val hearingImpaired: Boolean? = null,
    val machineTranslated: Boolean? = null,
    val downloadCount: Int? = null,
    /** Ephemeral provider-specific handle. Never store in a backup or print to logs. */
    val downloadHandle: String? = null,
) {
    override fun toString(): String = "SubtitleCandidate(provider=$provider, id=$id, language=$language)"
}

/** Bytes received from a provider for exactly one explicit file selection. */
data class SubtitleAsset(val fileName: String, val bytes: ByteArray) {
    override fun toString(): String = "SubtitleAsset(" + bytes.size + " bytes)"
}

interface SubtitleProvider {
    val id: SubtitleProviderId
    suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate>
    suspend fun download(candidate: SubtitleCandidate): SubtitleAsset
}

/** Normalize provider language codes without losing the important Chinese script / bilingual distinction. */
fun normalizeSubtitleLanguage(value: String?): String? {
    val tag = value?.trim()?.lowercase()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
    return when (tag) {
        "en", "eng", "english" -> "en"
        "ar", "ara", "arabic" -> "ar"
        "ja", "jpn", "japanese" -> "ja"
        "ko", "kor", "korean" -> "ko"
        "id", "ind", "indonesian" -> "id"
        "zh-cn", "zh-hans", "chs", "chinese (simplified)", "simplified chinese", "简体", "简体中文" -> "zh-Hans"
        "zh-tw", "zh-hant", "zh-hk", "cht", "chinese (traditional)", "traditional chinese", "繁体", "繁體", "繁體中文" -> "zh-Hant"
        "ze", "zh+en", "zh-en", "en+zh", "chinese bilingual", "chinese-english", "中英双语", "中英雙語" -> "zh+en"
        "zh", "chi", "zho", "cn", "chinese", "中文" -> "zh"
        "pt-br", "pob", "brazilian portuguese" -> "pt-BR"
        "und", "unknown", "other", "all" -> null
        else -> when {
            tag.startsWith("zh-hans-") -> "zh-Hans"
            tag.startsWith("zh-hant-") -> "zh-Hant"
            tag.matches(Regex("[a-z]{2,3}(-[a-z0-9]{2,8})*")) -> tag.substringBefore('-')
            else -> null
        }
    }
}
