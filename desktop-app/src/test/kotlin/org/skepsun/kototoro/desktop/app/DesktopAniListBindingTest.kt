package org.skepsun.kototoro.desktop.app

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull

class DesktopAniListBindingTest {
    @Test fun acceptsAniListMangaAndNovelCatalogLinks() {
        assertEquals(42L, desktopAniListMangaId("https://anilist.co/manga/42/Title/?a=b"))
        assertEquals(42L, desktopAniListMangaId(" https://anilist.co/manga/42 "))
    }

    @Test fun rejectsOtherHostsTypesAndInvalidIds() {
        listOf(
            "http://anilist.co/manga/42", "https://anilist.co.evil.test/manga/42", "https://anilist.co@evil.test/manga/42",
            "https://anilist.co/anime/42", "https://anilist.co/manga/0", "https://anilist.co/manga/2147483648",
        ).forEach { assertNull(desktopAniListMangaId(it), it) }
    }
}
