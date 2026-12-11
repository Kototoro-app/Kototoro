package org.skepsun.kototoro.list.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContentCardBadgePlacementTest {

    @Test
    fun `default positions and ordering are unchanged`() {
        val badges = setOf("source", "language", "tracker", "score", "pin", "reading_status", "nsfw")
        assertEquals(listOf("source", "language", "tracker"), contentCardStartBadges(badges))
        assertEquals(listOf("reading_status", "pin", "score", "nsfw"), contentCardEndBadges(badges))
    }

    @Test
    fun `a badge moves to exactly one top corner and type is lowest priority`() {
        val badges = setOf("source", "score", "nsfw", "content_type", "unknown")
        val overrides = setOf("source:end", "content_type:end", "score:start", "nsfw:bottom")
        assertEquals(listOf("score"), contentCardStartBadges(badges, overrides))
        assertEquals(listOf("source", "nsfw", "content_type"), contentCardEndBadges(badges, overrides))
    }

    @Test
    fun `automatic resets an override and conflicting persisted values use the default`() {
        val bad = setOf("tracker:start", "tracker:end", "score:start")
        assertEquals(ContentCardBadgePosition.AUTO, configuredCardBadgePosition("tracker", bad))
        assertEquals(setOf("score:start"), withCardBadgePosition(bad, "tracker", ContentCardBadgePosition.AUTO))
        assertEquals(setOf("tracker:end", "score:start"), withCardBadgePosition(bad, "tracker", ContentCardBadgePosition.TOP_END))
    }

    @Test
    fun `type badge gives way before established badges on small covers`() {
        assertEquals(true, keepEndContentType(startWidth = 32, endWidth = 40, usableWidth = 76, gap = 4))
        assertEquals(false, keepEndContentType(startWidth = 32, endWidth = 40, usableWidth = 75, gap = 4))
        assertEquals(false, keepEndContentType(startWidth = 0, endWidth = 75, usableWidth = 75, gap = 4))
    }

    @Test
    fun `community can replace but never duplicate the provider score`() {
        assertEquals("8.4", selectContentCardScore(true, "8.4", "9.2"))
        assertEquals("9.2", selectContentCardScore(false, "8.4", "9.2"))
        assertEquals("9.2", selectContentCardScore(true, null, "9.2"))
        assertEquals(null, selectContentCardScore(true, null, null))
    }
}
