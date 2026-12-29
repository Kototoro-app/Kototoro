package org.skepsun.kototoro.core.parser.kotatsu

import org.koitharu.kotatsu.parsers.model.MangaSource as KTMangaSource
import org.skepsun.kototoro.core.extensions.PluginMangaSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.ContentSource

/**
 * Kotatsu 解析器源的包装，暴露为 Kototoro 的 ContentSource。
 */
data class KotatsuParserSource(
    val delegate: KTMangaSource,
) : ContentSource {
    /**
     * The source object the plugin declares, which is also what its parser holds as `source`.
     * Models handed to a parser must carry this one: parsers compare it with their own source, and a
     * [PluginMangaSource] never equals it, so a parser that delegates on a mismatch would recurse forever.
     */
    internal val parserSource: KTMangaSource
        get() = (delegate as? PluginMangaSource)?.originalSource ?: delegate

    override val name: String = delegate.name
    val title: String = try {
        parserSource.javaClass.getMethod("getTitle").invoke(parserSource) as? String
    } catch (_: Exception) {
        null
    } ?: delegate.name.lowercase().replaceFirstChar { it.uppercase() }
    override val locale: String = delegate.locale
    override val contentType: ContentType = delegate.contentType.toKototoro()
    val isBroken: Boolean
        get() = org.skepsun.kototoro.core.extensions.GlobalExtensionManager.mangaSources.value
            .find { it.originalSource.name == delegate.name }?.isBroken == true
}
