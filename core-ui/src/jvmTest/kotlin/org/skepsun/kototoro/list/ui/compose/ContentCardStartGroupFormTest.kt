package org.skepsun.kototoro.list.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContentCardStartGroupFormTest {
    @Test
    fun fullGroupIsKeptWhileItFitsExactly() {
        assertEquals(ContentCardStartGroupForm.FULL, contentCardStartGroupForm(60, 20, 60))
    }

    @Test
    fun narrowCoverKeepsOnlyTheIcons() {
        assertEquals(ContentCardStartGroupForm.ICONS, contentCardStartGroupForm(60, 20, 59))
        assertEquals(ContentCardStartGroupForm.ICONS, contentCardStartGroupForm(60, 20, 20))
    }

    @Test
    fun nothingIsShownWhenEvenTheIconsDoNotFit() {
        assertEquals(ContentCardStartGroupForm.HIDDEN, contentCardStartGroupForm(60, 20, 19))
        assertEquals(ContentCardStartGroupForm.HIDDEN, contentCardStartGroupForm(60, 20, 0))
    }
}
