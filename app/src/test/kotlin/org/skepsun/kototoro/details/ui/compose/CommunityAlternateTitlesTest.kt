package org.skepsun.kototoro.details.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CommunityAlternateTitlesTest {
    @Test fun canonicalAndAliasesRetainExactPunctuationAndOrder() {
        assertEquals(listOf("原名", "One / Two", "Otro título"),
            detailsAlternateTitles("Shown", "原名", listOf(" Shown ", "One / Two", "", "原名", "Otro título")))
    }
    @Test fun noAliasesOrOriginalWhenMainTitleMatches() {
        assertEquals(emptyList<String>(), detailsAlternateTitles("Title", null, listOf("Title", "  ")))
    }
}
