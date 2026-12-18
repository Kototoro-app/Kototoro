package org.skepsun.kototoro.desktop.app

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull

class DesktopAniListBindingTest {
    @Test fun acceptsAniListMangaAndNovelCatalogLinks() {
        assertEquals(42L, desktopAniListCatalogId("https://anilist.co/manga/42/Title/?a=b"))
        assertEquals(42L, desktopAniListCatalogId(" https://anilist.co/manga/42 "))
        assertEquals(42L, desktopAniListCatalogId("https://anilist.co/anime/42", episodes = true))
        assertNull(desktopAniListCatalogId("https://anilist.co/manga/42", episodes = true))
    }

    @Test fun rejectsOtherHostsTypesAndInvalidIds() {
        listOf(
            "http://anilist.co/manga/42", "https://anilist.co.evil.test/manga/42", "https://anilist.co@evil.test/manga/42",
            "https://anilist.co/anime/42", "https://anilist.co/manga/0", "https://anilist.co/manga/2147483648",
        ).forEach { assertNull(desktopAniListCatalogId(it), it) }
    }
    @Test fun extractsOnlyAValidMyAnimeListCatalogIdentity() {
        assertEquals(42L, desktopMalCatalogId("https://myanimelist.net/manga/42/Title", episodes = false))
        assertEquals(42L, desktopMalCatalogId("https://www.myanimelist.net/anime/42", episodes = true))
        assertNull(desktopMalCatalogId("https://myanimelist.net/manga/42", episodes = true))
        assertNull(desktopMalCatalogId("https://myanimelist.net@external.example/manga/42", episodes = false))
        assertNull(desktopMalCatalogId("https://myanimelist.net.evil.example/manga/42", episodes = false))
    }
    @Test fun kitsuOnlyAcceptsCatalogHostsAndCorrectMediaPath() {
        assertEquals("cowboy-bebop", desktopKitsuCatalogKey("https://kitsu.app/anime/cowboy-bebop", true))
        assertNull(desktopKitsuCatalogKey("https://kitsu.app/anime/cowboy-bebop", false))
        assertNull(desktopKitsuCatalogKey("https://kitsu.app.evil.invalid/anime/cowboy-bebop", true))
    }

    @Test fun shikimoriRequiresMatchingPathAndExtractsOnlyTheNumericId() {
        assertEquals(42L, desktopShikimoriCatalogId("https://shikimori.io/ranobe/42-novel", "NOVEL"))
        assertNull(desktopShikimoriCatalogId("https://shikimori.io/ranobe/42-novel", "MANGA"))
        assertNull(desktopShikimoriCatalogId("https://shikimori.io.evil.invalid/ranobe/42", "NOVEL"))
    }
    @Test fun bangumiAcceptsOnlyOfficialCatalogLinksForVideo() {
        assertEquals(42L, desktopBangumiCatalogId("https://bgm.tv/subject/42", "VIDEO"))
        assertEquals(42L, desktopBangumiCatalogId("https://chii.in/subject/42?from=search", "VIDEO"))
        assertNull(desktopBangumiCatalogId("https://bgm.tv/subject/42", "NOVEL"))
        assertNull(desktopBangumiCatalogId("https://bgm.tv.evil.invalid/subject/42", "VIDEO"))
    }
}
