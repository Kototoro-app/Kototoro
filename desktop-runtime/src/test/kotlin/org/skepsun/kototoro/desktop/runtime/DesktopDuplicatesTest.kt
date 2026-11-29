package org.skepsun.kototoro.desktop.runtime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.migration.data.LibraryRow
import org.skepsun.kototoro.migration.domain.DuplicateGroupingRules

/** The platform half of the duplicates finder: title keys, families and the saved matching setting. */
class DesktopDuplicatesTest {

    @Test
    fun `title keys fold case punctuation width and traditional Chinese`() {
        val keys = desktopDuplicateTitleKeys("海賊王！ ONE piece", listOf("ＯＮＥ　ＰＩＥＣＥ"))
        assertEquals(setOf("海贼王onepiece", "onepiece"), keys)
    }

    @Test
    fun `adult sources group with their plain kind`() {
        assertEquals("MANGA", desktopDuplicateFamily("HENTAI_MANGA"))
        assertEquals("MANGA", desktopDuplicateFamily("COMICS"))
        assertEquals("NOVEL", desktopDuplicateFamily("HENTAI_NOVEL"))
        assertEquals("VIDEO", desktopDuplicateFamily("VIDEO"))
    }

    @Test
    fun `settings default to exact matching at 80 percent and survive a round trip`() {
        val defaults = DesktopDuplicateSettings.from(emptyMap())
        assertFalse(defaults.fuzzy)
        assertEquals(0.8f, defaults.threshold)
        assertNull(defaults.fuzzyThreshold)

        val saved = DesktopDuplicateSettings(fuzzy = true, threshold = 0.65f, ignored = setOf("1,2"))
        val restored = DesktopDuplicateSettings.from(saved.toPreferences())
        assertEquals(saved, restored)
        assertEquals(0.65, restored.fuzzyThreshold!!, 1e-6)
    }

    @Test
    fun `a stored threshold outside the slider range is clamped`() {
        val low = DesktopDuplicateSettings.from(DesktopDuplicateSettings(threshold = 0.1f).toPreferences())
        val high = DesktopDuplicateSettings.from(DesktopDuplicateSettings(threshold = 2f).toPreferences())
        assertEquals(DesktopDuplicateSettings.MIN_THRESHOLD, low.threshold)
        assertEquals(DesktopDuplicateSettings.MAX_THRESHOLD, high.threshold)
    }

    @Test
    fun `the fuzzy threshold joins near titles that exact matching keeps apart`() {
        fun row(id: Long, title: String) = LibraryRow(id, title, null, "S$id", "MANGA", "", 10, null, null,
            null, null, null)
        val rows = listOf(row(1, "Kaguya sama wa Kokurasetai"), row(2, "Kaguya-sama wa Kokurasetai!"),
            row(3, "Kaguya sama no Kokurasetai"))
        fun groups(threshold: Double?) = DuplicateGroupingRules.group(rows, emptySet(), emptySet(),
            ::desktopDuplicateTitleKeys, ::desktopDuplicateFamily, threshold)
        // Punctuation folds away, so 1 and 2 are exact duplicates; 3 differs by one word and needs the fuzzy mode.
        assertEquals(listOf(listOf(1L, 2L)), groups(null).map { g -> g.entries.map { it.row.id }.sorted() })
        assertEquals(listOf(listOf(1L, 2L, 3L)), groups(0.8).map { g -> g.entries.map { it.row.id }.sorted() })
    }
}
