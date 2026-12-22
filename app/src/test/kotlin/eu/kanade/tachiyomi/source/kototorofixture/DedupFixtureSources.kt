package eu.kanade.tachiyomi.source.kototorofixture

import eu.kanade.tachiyomi.source.Source

// Test-only extension sources. They live under a package the extension class loader delegates to
// its parent, so the real Mihon/Tsundoku loaders resolve them from the test classpath without a dex.

class DedupFixtureMangaSource : Source {
    override val id: Long = 11991L
    override val name: String = "dedup-fixture-manga"
}

class DedupFixtureNovelSource : Source {
    override val id: Long = 11992L
    override val name: String = "dedup-fixture-novel"
    override fun isNovelSource(): Boolean = true
}
