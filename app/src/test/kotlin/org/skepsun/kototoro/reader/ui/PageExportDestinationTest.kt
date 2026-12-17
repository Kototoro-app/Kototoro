package org.skepsun.kototoro.reader.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageExportDestinationTest {

    @Test fun prefersOriginalNameAndDoesNotTreatOtherFormatsAsCollisions() {
        assertEquals("page.v2.jpg", availablePageExportName("page.v2.jpg", listOf("page.v2.png")))
    }

    @Test fun preservesExtensionAndSelectsFirstFreeSuffixIgnoringCase() {
        assertEquals(
            "page.v2 (2).jpg",
            availablePageExportName("page.v2.jpg", listOf("PAGE.V2.JPG", "page.v2 (1).jpg", "page.v2 (3).jpg")),
        )
    }

    @Test fun limitsSuffixSearchAndCanFallBackToPicker() {
        val occupied = listOf("page.png") + (1..10_000).map { "page ($it).png" }
        assertNull(availablePageExportName("page.png", occupied))
    }

    @Test fun rejectsAnExistingProviderIdEvenWhenItsNameDoesNotMatch() {
        val entries = listOf(PageExportEntry("old", "unrelated.png"))
        assertFalse(pageExportResultIsNew("old", "folder", entries))
        assertFalse(pageExportResultIsNew("folder", "folder", entries))
        assertFalse(pageExportResultIsNew("", "folder", entries))
        assertTrue(pageExportResultIsNew("new", "folder", entries))
    }
}
