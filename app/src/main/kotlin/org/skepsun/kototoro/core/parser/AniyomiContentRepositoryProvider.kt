package org.skepsun.kototoro.core.parser

import org.skepsun.kototoro.aniyomi.AniyomiAnimeRepository
import org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.parsers.model.ContentSource
import javax.inject.Inject
import org.skepsun.kototoro.sourcescore.SourceProbeTracker

class AniyomiContentRepositoryProvider @Inject constructor(
    private val contentCache: MemoryContentCache,
    private val probes: SourceProbeTracker,
) : ContentRepositoryProvider {

    override fun supports(source: ContentSource): Boolean = !EditionProfile.isPure && source is AniyomiAnimeSource

    override fun create(source: ContentSource): ContentRepository? {
        if (EditionProfile.isPure || source !is AniyomiAnimeSource) return null
        return AniyomiAnimeRepository(
            source = source,
            cache = contentCache,
            probes = probes,
        )
    }
}
