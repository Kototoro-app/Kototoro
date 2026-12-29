package org.skepsun.kototoro.sourcescore.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.community.domain.CommunityMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion.*

class SourceScoreModelsTest {

    @Test
    fun `reads the service's response and ignores what it does not know`() {
        val snapshot = SourceScoreSnapshot.parse(
            """{"schema":1,"algo":1,"region":"APAC","generated_at":1798416000,"window_days":30,"future":{"x":[1]},
            "priors":{"manga":{"st":0.742,"p50":1450},"novel":{"st":0.7},"video":{"st":0.655,"p50":2900}},
            "sources":[{"id":"MIHON_2499283573021220255","m":"manga","st":0.874,"pop":0.612,"n":412,"nr":96,"p50":1240,
            "ch":0.02,"ops":[0.91,0.9,null,0.85],"new":true},
            {"id":"ANIYOMI_-1","m":"video","st":0.5,"pop":0.0,"n":3,"nr":0,"ch":0.0,"ops":[null,null,null,0.5],"a":1}]}""",
        )!!
        assertEquals(1798416000L, snapshot.generatedAt)
        assertEquals(SourceScorePrior(0.7, null), snapshot.priors["novel"])
        assertEquals(
            SourceScoreEntry("MIHON_2499283573021220255", "manga", 0.874, 0.612, 412.0, 96.0, 1240, 0.02, listOf(0.91, 0.9, null, 0.85)),
            snapshot.sources[0],
        )
        assertEquals(1, snapshot.sources[1].adult)
        assertNull(snapshot.sources[1].p50Millis)
    }

    @Test
    fun `refuses another schema and broken JSON`() {
        fun body(schema: Int) = """{"schema":$schema,"algo":1,"region":"CN","generated_at":1,"window_days":30,"priors":{},"sources":[]}"""
        assertEquals(emptyList<SourceScoreEntry>(), SourceScoreSnapshot.parse(body(1))!!.sources)
        assertNull(SourceScoreSnapshot.parse(body(2)))
        assertNull(SourceScoreSnapshot.parse(body(1).dropLast(3)))
        assertNull(SourceScoreSnapshot.parse("""{"schema":1}"""))
        assertNull(SourceScoreSnapshot.parse("<html>"))
    }

    @Test
    fun `media map to the community's and content types without a medium are not scored`() {
        assertEquals("manga", CommunityMedium.COMIC.toSourceMedium()!!.wire)
        SourceMedium.entries.forEach { assertEquals(it, it.toCommunityMedium().toSourceMedium()) }
        assertNull(CommunityMedium.OTHER.toSourceMedium())
        assertEquals(SourceMedium.NOVEL, sourceMediumOf("HENTAI_NOVEL"))
        assertNull(sourceMediumOf("OTHER"))
    }

    @Test
    fun `the histogram keeps percentiles and survives a round trip`() {
        val empty = LatencyHistogram()
        assertNull(empty.p50)
        val one = empty.plus(900)
        assertEquals("0,0,0,0,1,0,0,0,0,0,0,0", one.encode())
        assertEquals(1000L, one.p50)
        assertEquals(1160L, one.p90)
        // Limits are inclusive; slower than the last one still counts.
        assertEquals(listOf(1, 1), empty.plus(100).plus(101).counts.take(2))
        assertEquals(1, empty.plus(500_000).counts.last())

        var many = empty
        repeat(8) { many = many.plus(50) }
        repeat(2) { many = many.plus(2500) }
        assertEquals(62L, many.p50)
        assertEquals(2500L, many.p90)
        assertEquals(many, LatencyHistogram.decode(many.encode()))
        listOf("", "1,2", "a,0,0,0,0,0,0,0,0,0,0,0", "-1,0,0,0,0,0,0,0,0,0,0,0").forEach {
            assertEquals(empty, LatencyHistogram.decode(it), it)
        }
    }

    @Test
    fun `a time zone names the region`() {
        val expected = mapOf(
            "Asia/Shanghai" to CN, "Asia/Urumqi" to CN, "PRC" to CN,
            "Asia/Hong_Kong" to APAC, "Asia/Taipei" to APAC, "Asia/Tokyo" to APAC, "Australia/Sydney" to APAC, "Pacific/Auckland" to APAC,
            "Asia/Kolkata" to SOUTH_ASIA, "Asia/Karachi" to SOUTH_ASIA,
            "Asia/Dubai" to MENA, "Africa/Cairo" to MENA, "Africa/Lagos" to AFRICA, "Indian/Mauritius" to AFRICA,
            "Europe/Paris" to EU, "Asia/Yekaterinburg" to EU, "Atlantic/Reykjavik" to EU,
            "America/New_York" to NA, "America/Indiana/Knox" to NA, "America/Toronto" to NA, "US/Pacific" to NA, "Pacific/Honolulu" to NA,
            "America/Sao_Paulo" to LATAM, "America/Argentina/Buenos_Aires" to LATAM, "America/Mexico_City" to LATAM,
            "UTC" to OTHER, "Etc/GMT+8" to OTHER, "" to OTHER, "GMT+08:00" to OTHER,
        )
        assertEquals(expected, expected.mapValues { SourceScoreRegion.ofTimeZone(it.key) })
        // Every zone this JVM knows gets an answer, and no zone is reported as the worldwide pseudo-region.
        assertEquals(false, java.time.ZoneId.getAvailableZoneIds().any { SourceScoreRegion.ofTimeZone(it) == GLOBAL })
        assertEquals(listOf("GLOBAL", "CN", "APAC", "SOUTH_ASIA", "MENA", "AFRICA", "EU", "NA", "LATAM", "OTHER"), entries.map { it.name })
        assertNull(SourceScoreRegion.of("MARS"))
    }

    @Test
    fun `an unreadable sync state starts over`() {
        val state = SourceScoreSyncState(region = "CN", etag = "W/\"1\"", generatedAt = 5, priors = mapOf("manga" to 0.7), rows = 2)
        assertEquals(state, SourceScoreSyncState.decode(state.encode()))
        assertEquals(SourceScoreSyncState(), SourceScoreSyncState.decode("{"))
        assertEquals(SourceScoreSyncState(), SourceScoreSyncState.decode(null))
    }
}
