package eu.kanade.tachiyomi.animesource.kototorofixture

import eu.kanade.tachiyomi.animesource.AnimeSource

// Test-only Aniyomi source under a package the Aniyomi class loader delegates to its parent.
class DedupFixtureAnimeSource : AnimeSource {
    override val id: Long = 11993L
    override val name: String = "dedup-fixture-anime"
}
