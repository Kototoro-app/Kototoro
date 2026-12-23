package org.skepsun.kototoro.tracking.domain

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrackingTitleLanguageTest {
    private val titles = mapOf("en-us" to "E", "native" to "N", "romaji" to "R", "zh-hant" to "繁", "zh-cn" to "简")
    @Test fun explicitAndSystemModesLeaveMissingAndLegacyTitlesAlone() {
        assertEquals("D",trackingDisplayTitle("D",titles,null))
        assertEquals("D",trackingDisplayTitle("D",titles,"future-option"))
        assertEquals("E",trackingDisplayTitle("D",titles,"en"))
        assertEquals("R",trackingDisplayTitle("D",titles,"romaji"))
        assertEquals("N",trackingDisplayTitle("D",titles,"native"))
        assertEquals("繁",trackingDisplayTitle("D",titles,"system","zh_TW"))
        assertEquals("简",trackingDisplayTitle("D",titles,"system","zh-Hans-CN"))
        assertEquals("D",trackingDisplayTitle("D",titles,"system","fr-CA"))
        assertEquals("D",trackingDisplayTitle("D",mapOf("ja-latn" to "R"),"system","ja"))
        assertEquals("D",trackingDisplayTitle("D",decodeTrackerTitles(null),"en"))
        assertEquals("D",trackingDisplayTitle("D",decodeTrackerTitles("""["unlabelled"]"""),"en"))
        assertEquals(titles,decodeTrackerTitles(encodeTrackerTitles(titles)))
    }

    @Test fun serverParametersOnlyForActualTranslationModes() {
        assertNull(trackerRequestLanguage("native","en-US"))
        assertNull(trackerRequestLanguage("romaji","ja"))
        assertNull(trackerRequestLanguage("system","BAD/LOCALE"))
        assertEquals("zh-TW",trackerRequestLanguage("system","zh-Hant-HK"))
        assertEquals("zh-TW", trackerRequestLanguage("zh", "zh_MO"))
        assertEquals("D", trackingDisplayTitle("D", mapOf("native" to "N", "romaji" to "R"), "system", "ja"))
        assertEquals("pt-BR",trackerRequestLanguage("system","pt_BR"))
    }
}
