package org.skepsun.kototoro.sourcescore.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet

class SourceScoreEligibilityTest {

    @Test
    fun `public sources take part`() {
        val allowed = listOf(
            "MANGADEX", "ab", "a".repeat(64), "Manga_18", "MIHON", "LOCA", "JSONSITE",
            "MIHON_2499283573021220255", "MIHON_-9223372036854775808", "ANIYOMI_1", "IREADER_-42", "TSUNDOKU_1001",
            "CLOUDSTREAM_com.example_Foo-1", "CLOUDSTREAM_" + "x".repeat(80),
        )
        assertEquals(emptyList<String>(), allowed.filterNot(SourceScoreEligibility::isEligible))
    }

    @Test
    fun `private, reserved and malformed names do not`() {
        val refused = listOf(
            "", " ", "UNKNOWN", "TEST", "JSON_LEGADO_1", "JSON_", "LOCAL", "LOCAL_NOVEL", "LOCALHOST", "TRACKING_ANILIST",
            "content:com.example/authority",
            // Bare names: too short, too long, or characters a parser enum cannot have.
            "a", "a".repeat(65), "MANGA DEX", "MANGA-DEX", "漫画", "MANGADEX ", "MANGADEX\n", "é1",
            // A known prefix never falls back to the bare-name rule.
            "MIHON_", "MIHON_-", "MIHON_abc", "MIHON_--1", "MIHON_+1", "MIHON_1_2", "MIHON_12345678901234567890", "MIHON_１２",
            "ANIYOMI_x", "IREADER_1.0", "TSUNDOKU_ 1",
            "CLOUDSTREAM_", "CLOUDSTREAM_Foo Bar", "CLOUDSTREAM_Фильм", "CLOUDSTREAM_a/b", "CLOUDSTREAM_" + "x".repeat(81),
            "mihon_1.5",
        )
        assertEquals(emptyList<String>(), refused.filter(SourceScoreEligibility::isEligible))
    }

    @Test
    fun `adult is the union of the content type and the reader's mark`() {
        val overrides = SourceNsfwOverrideSet(nsfw = setOf("MARKED"), sfw = setOf("SAFE"))
        assertTrue(SourceScoreEligibility.isAdult("ANY", "HENTAI_MANGA"))
        assertTrue(SourceScoreEligibility.isAdult("MARKED", "MANGA", overrides))
        assertTrue(SourceScoreEligibility.isAdult("SAFE", "HENTAI_VIDEO", overrides), "marking as safe does not publish it")
        assertFalse(SourceScoreEligibility.isAdult("SAFE", "MANGA", overrides))
    }
}
