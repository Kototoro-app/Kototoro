package org.skepsun.kototoro.details.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DetailsCoverChoiceTest {
    private val source = DetailsCoverImage("https://source.example/large", "https://source.example/small")
    private val metadata = DetailsCoverImage("https://metadata.example/cover")
    private val custom = DetailsCoverImage("file:///cover")
    private val options = DetailsCoverOptions(1, custom, source, metadata, DetailsCoverChoice.AUTOMATIC)

    @Test
    fun automaticLeavesExistingCustomAndMetadataPriorityAlone() {
        assertNull(options.selectedImage)
        assertEquals(custom, options.automatic)
        assertEquals(DetailsCoverChoice.AUTOMATIC, DetailsCoverChoice.fromStored(null))
        assertEquals(DetailsCoverChoice.AUTOMATIC, DetailsCoverChoice.fromStored("unknown"))
    }

    @Test
    fun sourceAndProviderAreIndependentAndHaveTheirOwnFallbacks() {
        assertTrue(options.canChoose)
        assertEquals(source, options.copy(choice = DetailsCoverChoice.READING_SOURCE).selectedImage)
        assertEquals(metadata, options.copy(choice = DetailsCoverChoice.METADATA_PROVIDER).selectedImage)
        assertNull(metadata.fallback)
        assertEquals(DetailsCoverChoice.READING_SOURCE, DetailsCoverChoice.fromStored("READING_SOURCE"))
    }

    @Test
    fun missingProviderFallsBackToAutomaticWithoutLosingTheSavedChoice() {
        val missing = options.copy(metadataProvider = null, choice = DetailsCoverChoice.METADATA_PROVIDER)
        assertTrue(missing.canChoose)
        assertFalse(missing.supports(DetailsCoverChoice.METADATA_PROVIDER))
        assertNull(missing.selectedImage)
        assertEquals(metadata, missing.copy(metadataProvider = metadata).selectedImage)
    }

    @Test
    fun chooserIsHiddenWhenThereIsNothingDifferentToPick() {
        assertFalse(options.copy(metadataProvider = null).canChoose)
        assertFalse(options.copy(metadataProvider = source, automatic = source).canChoose)
        assertTrue(options.copy(metadataProvider = source).canChoose) // Can temporarily hide a custom cover.
    }

    @Test
    fun blankCandidatesHaveNoPreviewAndEqualUrlsDoNotRetry() {
        assertNull(DetailsCoverImage.from(" ", ""))
        assertEquals(DetailsCoverImage("small"), DetailsCoverImage.from(null, "small"))
        assertEquals(DetailsCoverImage("same"), DetailsCoverImage.from("same", "same"))
    }
}
