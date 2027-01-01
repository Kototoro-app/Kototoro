package org.skepsun.kototoro.search.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.main.ui.compose.countActiveFilters
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.core.prefs.AppSettings

class SearchScopePrefsTest {

    private val prefs = InMemorySharedPreferences()
    private val scope = SearchScopePrefs(prefs)

    @Test
    fun `old mixed preferences keep supported restrictions without changing the browsing preset`() {
        prefs.edit()
            .putStringSet(AppSettings.KEY_SEARCH_SCOPE_SOURCE_TYPES, setOf("MIHON", "JSON_TVBOX", "UNKNOWN"))
            .putStringSet(AppSettings.KEY_SEARCH_SCOPE_CONTENT_KINDS, setOf("VIDEO", "NOVEL"))
            .putBoolean(AppSettings.KEY_SEARCH_SCOPE_ALL_TVBOX_REPOS, true)
            .putBoolean(AppSettings.KEY_SEARCH_SCOPE_PINNED_ONLY, true)
            .putBoolean(AppSettings.KEY_SEARCH_SCOPE_HIDE_EMPTY, true)
            .putLong(AppSettings.KEY_SEARCH_SCOPE_LANGUAGE_PRESET_ID, 7L)
            .putLong(AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID, 9L)
            .commit()

        val loaded = scope.load()
        val expected = SearchFilters(
            sourceTypes = if (EditionProfile.isPure) setOf(SourceType.MIHON)
                else setOf(SourceType.MIHON, SourceType.JSON_TVBOX),
            contentKinds = if (EditionProfile.isPure) setOf(SearchContentKind.MANGA)
                else setOf(SearchContentKind.VIDEO, SearchContentKind.NOVEL),
            pinnedOnly = true,
            hideEmpty = true,
            languagePresetId = 7L,
            allTvBoxRepositories = !EditionProfile.isPure,
        )
        loaded shouldBe expected
        loaded.countActiveFilters() shouldBe if (EditionProfile.isPure) 4 else 6
        scope.save(loaded)
        scope.load() shouldBe expected
        prefs.getLong(AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID, -1L) shouldBe 9L
    }

    @Test
    fun `nothing stored means defaults that follow the global preset`() {
        scope.isStored shouldBe false
        scope.loadOrNull() shouldBe null

        val filters = scope.load()
        filters.sourceTypes shouldBe searchSourceTypes
        filters.contentKinds shouldBe searchContentKinds
        filters.allTvBoxRepositories shouldBe false
        filters.pinnedOnly shouldBe false
        filters.hideEmpty shouldBe false
        filters.languagePresetId shouldBe SearchFilters.PRESET_FOLLOW_GLOBAL
    }

    @Test
    fun `a saved scope round-trips, including an explicit All preset`() {
        val filters = SearchFilters(
            sourceTypes = setOf(SourceType.NATIVE, SourceType.MIHON),
            contentKinds = setOf(SearchContentKind.NOVEL),
            pinnedOnly = true,
            allTvBoxRepositories = true,
            hideEmpty = true,
            languagePresetId = SearchFilters.PRESET_ALL,
        )
        scope.save(filters)

        scope.isStored shouldBe true
        scope.load() shouldBe if (EditionProfile.isPure) {
            filters.copy(contentKinds = setOf(SearchContentKind.MANGA), allTvBoxRepositories = false)
        } else filters
    }

    @Test
    fun `a concrete preset id survives a round-trip`() {
        scope.save(SearchFilters(languagePresetId = 42L))

        scope.load().languagePresetId shouldBe 42L
    }

    @Test
    fun `follow-global is the stored default rather than a pinned preset`() {
        scope.save(SearchFilters())

        prefs.getLong(AppSettings.KEY_SEARCH_SCOPE_LANGUAGE_PRESET_ID, Long.MIN_VALUE) shouldBe
            SearchFilters.PRESET_FOLLOW_GLOBAL
        scope.load().languagePresetId shouldBe SearchFilters.PRESET_FOLLOW_GLOBAL
    }

    @Test
    fun `empty sets are stored as the full set so the scope can never be empty`() {
        scope.save(SearchFilters(sourceTypes = emptySet(), contentKinds = emptySet()))

        val stored = prefs.getStringSet(AppSettings.KEY_SEARCH_SCOPE_SOURCE_TYPES, null).orEmpty()
        stored shouldBe searchSourceTypes.mapTo(mutableSetOf()) { it.name }
        scope.load().sourceTypes shouldBe searchSourceTypes
    }

    @Test
    fun `hide empty migrates from the legacy global switch when nothing was stored yet`() {
        prefs.edit().putBoolean(AppSettings.KEY_SEARCH_HIDE_EMPTY_SOURCES, true).commit()

        scope.load().hideEmpty shouldBe true
    }

    @Test
    fun `the stored scope wins over the legacy switch`() {
        prefs.edit().putBoolean(AppSettings.KEY_SEARCH_HIDE_EMPTY_SOURCES, true).commit()
        scope.save(SearchFilters(hideEmpty = false))

        scope.load().hideEmpty shouldBe false
    }

    @Test
    fun `reset restores every default`() {
        scope.save(
            SearchFilters(
                sourceTypes = setOf(SourceType.JSON_LEGADO),
                contentKinds = setOf(SearchContentKind.VIDEO),
                pinnedOnly = true,
                hideEmpty = true,
                languagePresetId = 7L,
            ),
        )
        scope.reset()

        scope.load() shouldBe SearchFilters()
        scope.load().languagePresetId shouldBe SearchFilters.PRESET_FOLLOW_GLOBAL
    }

    @Test
    fun `a pinned search preset saved as an Int by a legacy restore keeps its id`() {
        val key = AppSettings.KEY_SEARCH_SCOPE_LANGUAGE_PRESET_ID
        prefs.edit().putInt(key, 4).commit()

        scope.load().languagePresetId shouldBe 4L
        prefs.getLong(key, -2L) shouldBe 4L
    }

    @Test
    fun `a language preset stored under another type is read as follow-global`() {
        // Older or foreign writers may have used a string here; a cast failure must not break the search screen.
        prefs.edit().putString(AppSettings.KEY_SEARCH_SCOPE_LANGUAGE_PRESET_ID, "7").commit()

        scope.load().languagePresetId shouldBe SearchFilters.PRESET_FOLLOW_GLOBAL
    }
}

class SearchFiltersTest {

    @Test
    fun `edition defaults and a stale TvBox only draft have accurate badges`() {
        val draft = SearchFilters(
            sourceTypes = setOf(SourceType.JSON_TVBOX),
            contentKinds = setOf(SearchContentKind.VIDEO),
            allTvBoxRepositories = true,
        )
        SearchFilters().countActiveFilters() shouldBe 0
        if (EditionProfile.isPure) {
            SOURCE_TYPE_OPTIONS.map { it.type } shouldBe listOf(SourceType.NATIVE, SourceType.MIHON)
            SEARCH_CONTENT_KIND_OPTIONS.map { it.kind } shouldBe listOf(SearchContentKind.MANGA)
            draft.normalized() shouldBe SearchFilters()
            draft.supportsTvBoxScope shouldBe false
            draft.normalized().countActiveFilters() shouldBe 0
        } else {
            SOURCE_TYPE_OPTIONS.map { it.type }.toSet() shouldBe ALL_SOURCE_TYPES
            SEARCH_CONTENT_KIND_OPTIONS.map { it.kind }.toSet() shouldBe ALL_SEARCH_CONTENT_KINDS
            draft.normalized() shouldBe draft
            draft.searchesAllTvBoxRepositories shouldBe true
            draft.countActiveFilters() shouldBe 3
        }
    }

    @Test
    fun `Explore retains metadata search and local library keeps priority`() {
        fun initial(service: ScrobblerService, library: LibrarySearchScope? = null) =
            resolveInitialSearchOverlayScope(library, true, true, true, service)
        initial(ScrobblerService.ANILIST) shouldBe SearchOverlayScope.Metadata(ScrobblerService.ANILIST)
        initial(ScrobblerService.TMDB) shouldBe SearchOverlayScope.Metadata(
            if (EditionProfile.isPure) ScrobblerService.BANGUMI else ScrobblerService.TMDB,
        )
        initial(ScrobblerService.TMDB, LibrarySearchScope.LOCAL) shouldBe
            SearchOverlayScope.Library(LibrarySearchScope.LOCAL)
    }

    @Test
    fun `a fresh filter set follows the global preset and means no restriction`() {
        val filters = SearchFilters()

        filters.languagePresetId shouldBe SearchFilters.PRESET_FOLLOW_GLOBAL
        filters.sourceTypes shouldBe searchSourceTypes
        filters.contentKinds shouldBe searchContentKinds
    }

    @Test
    fun `follow-global resolves to whatever the global browsing preset is at call time`() {
        val filters = SearchFilters()

        filters.resolveLanguagePresetId(5L) shouldBe 5L
        filters.resolveLanguagePresetId(SearchFilters.PRESET_ALL) shouldBe SearchFilters.PRESET_ALL
    }

    @Test
    fun `an explicitly pinned preset ignores the global one`() {
        SearchFilters(languagePresetId = 3L).resolveLanguagePresetId(5L) shouldBe 3L
        SearchFilters(languagePresetId = SearchFilters.PRESET_ALL).resolveLanguagePresetId(5L) shouldBe
            SearchFilters.PRESET_ALL
    }

    @Test
    fun `normalizing keeps follow-global and All but folds unknown negative ids`() {
        SearchFilters(languagePresetId = -7L).normalized().languagePresetId shouldBe
            SearchFilters.PRESET_FOLLOW_GLOBAL
        SearchFilters(languagePresetId = SearchFilters.PRESET_ALL).normalized().languagePresetId shouldBe
            SearchFilters.PRESET_ALL
        SearchFilters(languagePresetId = SearchFilters.PRESET_FOLLOW_GLOBAL).normalized().languagePresetId shouldBe
            SearchFilters.PRESET_FOLLOW_GLOBAL
        SearchFilters(languagePresetId = 8L).normalized().languagePresetId shouldBe 8L
    }

    @Test
    fun `normalizing fills an empty selection back to all`() {
        val normalized = SearchFilters(sourceTypes = emptySet(), contentKinds = emptySet()).normalized()

        normalized.sourceTypes shouldBe searchSourceTypes
        normalized.contentKinds shouldBe searchContentKinds
    }

    @Test
    fun `hide empty does not count as a scope change, the preset does`() {
        val base = SearchFilters()

        base.hasSameSearchScope(base.copy(hideEmpty = true)) shouldBe true
        base.hasSameSearchScope(base.copy(languagePresetId = 4L)) shouldBe false
        base.hasSameSearchScope(base.copy(pinnedOnly = true)) shouldBe false
    }
}
