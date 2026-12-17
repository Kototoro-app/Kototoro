package org.skepsun.kototoro.details.data

internal enum class DetailsCoverChoice {
    AUTOMATIC,
    READING_SOURCE,
    METADATA_PROVIDER,
    ;

    companion object {
        fun fromStored(value: String?): DetailsCoverChoice = entries.firstOrNull { it.name == value } ?: AUTOMATIC
    }
}

internal data class DetailsCoverImage(val primary: String, val fallback: String? = null) {
    companion object {
        fun from(large: String?, regular: String?): DetailsCoverImage? {
            val usableRegular = regular?.takeIf(String::isNotBlank)
            val primary = large?.takeIf(String::isNotBlank) ?: usableRegular ?: return null
            return DetailsCoverImage(primary, usableRegular?.takeUnless { it == primary })
        }
    }
}

internal data class DetailsCoverOptions(
    val workId: Long,
    val automatic: DetailsCoverImage?,
    val readingSource: DetailsCoverImage?,
    val metadataProvider: DetailsCoverImage?,
    val choice: DetailsCoverChoice,
) {
    val canChoose: Boolean
        get() = choice != DetailsCoverChoice.AUTOMATIC ||
            (readingSource != null && metadataProvider != null &&
                (readingSource != metadataProvider || automatic != readingSource))

    fun supports(choice: DetailsCoverChoice): Boolean = when (choice) {
        DetailsCoverChoice.AUTOMATIC -> true
        DetailsCoverChoice.READING_SOURCE -> readingSource != null
        DetailsCoverChoice.METADATA_PROVIDER -> metadataProvider != null
    }

    val selectedImage: DetailsCoverImage?
        get() = when (choice) {
            DetailsCoverChoice.AUTOMATIC -> null // Let the existing automatic pipeline resolve the cover.
            DetailsCoverChoice.READING_SOURCE -> readingSource
            DetailsCoverChoice.METADATA_PROVIDER -> metadataProvider
        }
}
