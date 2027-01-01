package org.skepsun.kototoro.sourcescore.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.SourceScoring.MILLIS_PER_DAY

class SourceScoringTest {

    private val today = 20_000L
    private val now = today * MILLIS_PER_DAY

    private fun row(day: Long = today, op: String = "details", ok: Int = 0, fail: Int = 0, empty: Int = 0, challenge: Int = 0) =
        SourceProbeEntity(day, "A", "manga", op, false, ok, fail, empty, challenge, "")

    private fun snapshot(
        ageDays: Long = 0,
        entry: CommunitySourceScore? = CommunitySourceScore(0.9, 0.5, 400.0),
        includeAdult: Boolean = false,
    ) = CommunitySourceScores(
        generatedAt = (now - ageDays * MILLIS_PER_DAY) / 1000,
        priors = mapOf(SourceMedium.MANGA to 0.6),
        sources = buildMap {
            put(SourceScoreKey("OTHER", SourceMedium.MANGA), CommunitySourceScore(0.5, 1.0, 100.0))
            entry?.let { put(SourceScoreKey("A", SourceMedium.MANGA), it) }
        },
        includeAdult = includeAdult,
    )

    private fun rank(local: LocalSourceScore? = null, community: CommunitySourceScores? = null, isAdult: Boolean = false) =
        SourceScoring.rank("A", SourceMedium.MANGA, isAdult, local, community, now)

    @Test
    fun `the local score is the service's formula without latency`() {
        assertNull(SourceScoring.local(emptyList(), today))
        assertNull(SourceScoring.local(listOf(row(op = "unknown", ok = 3)), today))
        // Wilson lower bound of 96 out of 100 at z = 1.96.
        val healthy = SourceScoring.local(listOf(row(ok = 96, fail = 4)), today)!!
        assertEquals(0.9016, healthy.stability, 0.0005)
        assertEquals(100.0, healthy.samples)
        // 20 answers, 2 failures, 18 verifications; and 80 of 100 answers empty (design 3.4, before latency).
        assertEquals(0.7219 * (1 - 0.6 * 18 / 40), SourceScoring.local(listOf(row(ok = 20, fail = 2, challenge = 18)), today)!!.stability, 0.001)
        assertEquals(0.9630 * (1 - 0.4 * 0.8), SourceScoring.local(listOf(row(ok = 100, empty = 80)), today)!!.stability, 0.0005)
        assertEquals(0.0, SourceScoring.local(listOf(row(fail = 40)), today)!!.stability)
        // Operations are weighted, missing ones left out: details 0.30 against search 0.25.
        val mixed = SourceScoring.local(listOf(row(ok = 96, fail = 4), row(op = "search", fail = 10)), today)!!
        assertEquals(0.9016 * 0.30 / 0.55, mixed.stability, 0.0005)
    }

    @Test
    fun `old days count half per week and leave after thirty`() {
        assertEquals(5.0, SourceScoring.local(listOf(row(day = today - 7, ok = 10)), today)!!.samples, 1e-9)
        assertTrue(SourceScoring.local(listOf(row(day = today - 29, ok = 10)), today)!!.samples > 0)
        assertNull(SourceScoring.local(listOf(row(day = today - 30, ok = 10)), today))
        assertNull(SourceScoring.local(listOf(row(day = today + 1, ok = 10)), today))
        // A source that broke this week is judged by this week.
        val broken = SourceScoring.local(listOf(row(day = today - 21, ok = 20), row(fail = 20)), today)!!
        assertTrue(broken.stability < 0.1)
    }

    @Test
    fun `local and community scores join by sample size`() {
        val joined = rank(LocalSourceScore(0.3, 40.0), snapshot())
        assertEquals((40 * 0.3 + 40 * 0.9) / 80, joined.stability, 1e-9)
        assertEquals(0.8 * joined.stability + 0.2 * 0.5, joined.rank, 1e-9)
        assertEquals(440.0, joined.samples)
        assertEquals((120 * 0.3 + 40 * 0.9) / 160, rank(LocalSourceScore(0.3, 120.0), snapshot()).stability, 1e-9)
        // Fewer community samples than the cap count as they are.
        val few = snapshot(entry = CommunitySourceScore(0.9, 0.5, 10.0))
        assertEquals((10 * 0.3 + 10 * 0.9) / 20, rank(LocalSourceScore(0.3, 10.0), few).stability, 1e-9)
    }

    @Test
    fun `a source the snapshot does not list starts from its medium's prior`() {
        val unlisted = rank(LocalSourceScore(0.9, 5.0), snapshot(entry = null))
        assertEquals((5 * 0.9 + 5 * 0.6) / 10, unlisted.stability, 1e-9)
        assertEquals(0.8 * unlisted.stability, unlisted.rank, 1e-9)
        val video = SourceScoring.rank("A", SourceMedium.VIDEO, false, null, snapshot(), now)
        assertEquals(SourceScoring.DEFAULT_PRIOR, video.stability, 1e-9)
    }

    @Test
    fun `a snapshot counts half after 14 days and not at all after 30`() {
        val local = LocalSourceScore(0.3, 40.0)
        assertEquals(rank(local, snapshot(0)), rank(local, snapshot(14)))
        assertEquals((40 * 0.3 + 20 * 0.9) / 60, rank(local, snapshot(15)).stability, 1e-9)
        assertEquals((40 * 0.3 + 20 * 0.9) / 60, rank(local, snapshot(30)).stability, 1e-9)
        assertEquals((5 * 0.9 + 2.5 * 0.6) / 7.5, rank(LocalSourceScore(0.9, 5.0), snapshot(20, entry = null)).stability, 1e-9)
        assertEquals(rank(local, null), rank(local, snapshot(31)))
        // A clock that runs behind does not make a snapshot stale.
        assertEquals(rank(local, snapshot(0)), rank(local, snapshot(-3)))
    }

    @Test
    fun `without a snapshot, or with an empty one, only this device decides`() {
        val empty = snapshot().copy(sources = emptyMap())
        val local = LocalSourceScore(0.95, 50.0)
        assertEquals(rank(local, null), rank(local, empty))
        rank(local, null).let { assertEquals(it.stability, it.rank) }
        assertEquals(SourceScoring.DEFAULT_PRIOR, rank(null, empty).rank, 1e-9)
        // Used and good, then never used, then used and broken.
        assertTrue(rank(local).rank > rank().rank)
        assertTrue(rank().rank > rank(LocalSourceScore(0.0, 10.0)).rank)
        // Nothing known about any source: the reader's order stays.
        val items = listOf("C", "A", "B")
        assertEquals(items, items.sortedWith(SourceScoring.comparator({ false }, { rank().rank })))
    }

    @Test
    fun `scores of adult sources need the reader's switch`() {
        assertEquals(rank(null, snapshot(entry = null)), rank(null, snapshot(), isAdult = true))
        assertEquals(rank(null, snapshot()), rank(null, snapshot(includeAdult = true), isAdult = true))
    }

    @Test
    fun `a board ranks by source and medium`() {
        val probes = listOf(row(ok = 50), row(fail = 50).copy(medium = "video"))
        val board = SourceScoreBoard(probes, null, now)
        assertTrue(board.rank("A", SourceMedium.MANGA, false).rank > 0.8)
        assertTrue(board.rank("A", SourceMedium.VIDEO, false).rank < 0.1)
        assertEquals(0.0, board.rank("A", SourceMedium.NOVEL, false).samples)
        assertEquals(today, board.day)
    }

    @Test
    fun discoveryRequiresFreshRegionalEvidenceForTheExactEligibleSource() {
        val entry = CommunitySourceScore(0.90, 0.75, 500.0, 30)
        fun board(score: CommunitySourceScore = entry, adult: Boolean = false) = SourceScoreBoard(
            listOf(row(ok = 100).copy(source = "SITE")),
            snapshot(includeAdult = adult).copy(sources = listOf("SITE", "JSON_SITE", "LOCAL", "MIHON_bad")
                .associate { SourceScoreKey(it, SourceMedium.MANGA) to score }),
            now,
        )
        fun SourceScoreBoard.read(at: Long = now) = quality("SITE", SourceMedium.MANGA, false, at)
        val quality = board().read()!!
        assertTrue(quality.popular && quality.stable)
        assertEquals(board().rank("SITE", SourceMedium.MANGA, false).rank, quality.recommended)
        assertEquals(0.90, quality.stability)
        assertTrue(!board(entry.copy(popularity = 0.749)).read()!!.popular)
        assertTrue(!board(entry.copy(stability = 0.899)).read()!!.stable)
        assertNull(board(entry.copy(regionSamples = 29)).read())
        assertNull(board(entry.copy(regionSamples = 0)).read())
        assertNull(board().localOnly().read())
        assertNull(board().read(now - 1))
        assertEquals(quality, board().read(now + 14 * MILLIS_PER_DAY))
        assertNull(board().read(now + 14 * MILLIS_PER_DAY + 1))
        assertNull(board().quality("SITE", SourceMedium.VIDEO, false))
        assertNull(board().quality("SITE", SourceMedium.MANGA, true))
        assertEquals(quality, board(adult = true).quality("SITE", SourceMedium.MANGA, true))
        for (name in listOf("JSON_SITE", "LOCAL", "MIHON_bad", "ABSENT")) {
            assertNull(board().quality(name, SourceMedium.MANGA, false))
        }
    }

    @Test
    fun discoveryPreservesPinsTiesAndUnknownOrderInEachMode() {
        val items = listOf("?", "P2", "A", "P1", "B", "C", "!")
        val data = mapOf("A" to SourceQuality(0.7, 0.9, 0.5), "B" to SourceQuality(0.8, 0.1, 0.95),
            "C" to SourceQuality(0.8, 0.1, 0.99))
        val pinned = { name: String -> name.startsWith("P") }
        fun check(order: SourceQualityOrder, expected: String) {
            assertEquals("P2P1" + expected + "?!", order.sorted(items, pinned, data::get).joinToString(""))
            assertEquals("P2P1?ABC!", order.sorted(items, pinned) { null }.joinToString(""))
        }
        check(SourceQualityOrder.RECOMMENDED, "BCA")
        check(SourceQualityOrder.COMMUNITY_POPULARITY, "ABC")
        check(SourceQualityOrder.STABILITY, "CBA")
    }

    private fun known(rank: Double) = SourceRank(rank, rank, 0.0, 100.0)

    @Test
    fun `pinned sources stay first in their own order whatever they score`() {
        val ranks = mapOf("P1" to 0.1, "P2" to 0.9, "P3" to 0.5, "x" to 0.2, "y" to 0.8, "z" to 0.8)
        val items = listOf("x", "P1", "y", "P2", "z", "P3")
        val pinned = { it: String -> it.startsWith("P") }
        val expected = listOf("P1", "P2", "P3", "y", "z", "x")
        assertEquals(expected, items.sortedWith(SourceScoring.comparator(pinned, ranks::getValue)))
        assertEquals(expected, SourceScoring.recommend(items, pinned) { known(ranks.getValue(it)) })

        // Pinned sources take no exploration place, even untried ones.
        val untried = SourceRank(0.7, 0.7, 0.0, 0.0)
        val manyPinned = List(12) { "P$it" }
        val mixed = manyPinned + List(12) { "T$it" } + List(12) { "s$it" }
        val result = SourceScoring.exploreRecommended(mixed, today, { it }, pinned) { if (it[0] == 'T') known(0.9) else untried }
        assertEquals(manyPinned, result.take(12))
        assertTrue(result[12 + 7].startsWith("s"), "the 8th place of what is not pinned")
        assertEquals(mixed.toSet(), result.toSet())
    }

    @Test
    fun `while nothing is known the reader's order stays and nothing is explored`() {
        // Priors differ between media, but a prior is not a score.
        val items = List(30) { "N$it" } + "P"
        val rankOf = { it: String -> SourceRank(it.hashCode().toDouble(), 0.7, 0.0, 0.0) }
        val expected = listOf("P") + items.dropLast(1)
        assertEquals(expected, SourceScoring.recommend(items, { it == "P" }, rankOf))
        assertEquals(expected, SourceScoring.exploreRecommended(expected, today, { it }, { it == "P" }, rankOf))
    }

    @Test
    fun `the recommended order itself never explores`() {
        val ranks = List(30) { "T%02d".format(it) }.associateWith { known(0.9 - it.drop(1).toInt() / 100.0) } +
            ("NEW" to SourceRank(0.1, 0.1, 0.0, 0.0))
        assertEquals("NEW", SourceScoring.recommend(ranks.keys.toList().reversed(), { false }, ranks::getValue).last())
    }

    @Test
    fun `an entry needs a fresh snapshot, its own medium and the adult switch`() {
        fun of(entry: CommunitySourceScore = CommunitySourceScore(0.2, 0.5, 400.0, regionSamples = 30), age: Long = 0, adult: Boolean = false) =
            snapshot(age, entry, adult)
        assertEquals(0.2, of().effectiveEntry("A", SourceMedium.MANGA, false, now)?.stability)
        assertNull(of().effectiveEntry("A", SourceMedium.NOVEL, false, now), "the same name in another medium")
        assertNull(of().effectiveEntry("A", SourceMedium.MANGA, true, now))
        assertEquals(0.2, of(adult = true).effectiveEntry("A", SourceMedium.MANGA, true, now)?.stability)
        assertEquals(0.2, of(age = 30).effectiveEntry("A", SourceMedium.MANGA, false, now)?.stability)
        assertNull(of(age = 31).effectiveEntry("A", SourceMedium.MANGA, false, now))
        val few = of(CommunitySourceScore(0.2, 0.5, 400.0, regionSamples = 29))
        assertEquals(0.2, few.effectiveEntry("A", SourceMedium.MANGA, false, now)?.stability, "the notice asks for more itself")
    }

    @Test
    fun `few samples of the region do not keep a score out of the ranking`() {
        // Design 3.4 and 4.6: such a score is already pulled towards the prior, and counts by its samples.
        fun of(regionSamples: Int) = snapshot(entry = CommunitySourceScore(0.9, 0.5, 100.0, regionSamples))
        assertEquals(rank(null, of(30)), rank(null, of(29)))
        assertEquals(rank(null, of(30)), rank(null, of(0)))
        assertTrue(rank(null, of(0)).rank > rank(null, snapshot(entry = null)).rank)
    }

    @Test
    fun `a board without the snapshot keeps what this device saw`() {
        val board = SourceScoreBoard(listOf(row(ok = 50)), snapshot(), now)
        assertTrue(board.hasCommunity)
        val local = board.localOnly()
        assertEquals(false, local.hasCommunity)
        assertEquals(SourceScoreBoard(listOf(row(ok = 50)), null, now).rank("A", SourceMedium.MANGA, false), local.rank("A", SourceMedium.MANGA, false))
    }

    @Test
    fun `exploration fills the 8th and every 10th place after it`() {
        val tried = List(30) { "T%02d".format(it) }
        val untried = List(6) { "N$it" }
        val ranked = tried + untried
        fun explore(day: Long) = SourceScoring.explore(ranked, day, { it }, { if (it.startsWith("N")) 19.0 else 20.0 })
        val result = explore(today)
        assertEquals(ranked.toSet(), result.toSet())
        assertEquals(ranked.size, result.size)
        assertEquals(listOf(7, 17, 27), result.take(30).indices.filter { result[it].startsWith("N") })
        assertEquals(tried, result.filter { it.startsWith("T") }, "the others keep their order")
    }

    @Test
    fun `exploration holds for a day and changes with it`() {
        val ranked = List(20) { "T$it" } + List(40) { "N$it" }
        fun explore(day: Long, input: List<String> = ranked) =
            SourceScoring.explore(input, day, { it }, { if (it.startsWith("N")) 0.0 else 50.0 })
        assertEquals(explore(today), explore(today))
        // The choice does not depend on how the candidates currently rank.
        assertEquals(explore(today)[7], explore(today, List(20) { "T$it" } + List(40) { "N${39 - it}" })[7])
        assertTrue((0L until 10L).map { explore(today + it)[7] }.distinct().size > 3)
        assertNotEquals(ranked, explore(today))
    }

    @Test
    fun `exploration leaves short and well-known lists alone`() {
        val short = List(7) { "N$it" }
        assertEquals(short, SourceScoring.explore(short, today, { it }, { 0.0 }))
        val known = List(40) { "T$it" }
        assertEquals(known, SourceScoring.explore(known, today, { it }, { 20.0 }))
    }
}
