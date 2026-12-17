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
}
