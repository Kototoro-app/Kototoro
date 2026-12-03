package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.source.SourceEcosystem
import org.skepsun.kototoro.core.source.SourceListing
import org.skepsun.kototoro.core.ui.suggestions.SuggestionSourceOption as SharedSuggestionSourceOption
import org.skepsun.kototoro.desktop.runtime.isNsfwSource

internal typealias SuggestionSourceOption = SharedSuggestionSourceOption<String, SourceEcosystem>

internal fun suggestionSourceOptions(
    sources: List<SourceListing>,
    overrides: SourceNsfwOverrideSet = SourceNsfwOverrideSet(),
): List<SuggestionSourceOption> = sources.distinctBy { it.source.name }.map {
    val contentType = it.source.contentType
    SuggestionSourceOption(
        id = it.source.name,
        title = it.displayName,
        contentType = contentType.removePrefix("HENTAI_"),
        sourceType = it.ecosystem,
        isAdult = it.isNsfwSource(overrides),
    )
}

private val CONTENT_TYPE_ORDER = listOf(
    "MANGA", "MANHWA", "MANHUA", "HENTAI", "COMICS", "NOVEL", "ONE_SHOT", "DOUJINSHI", "IMAGE_SET", "ARTIST_CG",
    "GAME_CG", "VIDEO", "OTHER",
)

internal fun availableContentTypes(options: List<SuggestionSourceOption>): List<String> = options
    .map { it.contentType }
    .distinct()
    .sortedWith(compareBy({ CONTENT_TYPE_ORDER.indexOf(it).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }, { it }))

internal fun availableEcosystems(options: List<SuggestionSourceOption>): List<SourceEcosystem> = options
    .map { it.sourceType }
    .distinct()
