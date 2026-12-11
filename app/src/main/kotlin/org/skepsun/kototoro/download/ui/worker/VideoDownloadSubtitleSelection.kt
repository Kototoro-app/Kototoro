package org.skepsun.kototoro.download.ui.worker

/** null is the legacy behaviour (all external subtitles). Never silently fall back to all. */
internal object VideoDownloadSubtitleSelection {
    const val NONE = "none"

    /** Prefer a source language tag; some extensions only provide a human-readable label. */
    fun key(languageTag: String?, label: String): String? {
        val language = languageTag?.trim()?.lowercase()?.replace('_', '-').orEmpty()
        if (language.isNotEmpty() && language != "und") return "language:$language"
        val name = label.trim().lowercase()
        return name.takeIf(String::isNotEmpty)?.let { "label:$it" }
    }

    fun includes(selection: String?, languageTag: String?, label: String): Boolean =
        selection == null || (selection != NONE && selection == key(languageTag, label))
}
