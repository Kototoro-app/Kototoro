package org.skepsun.kototoro.sourcescore.domain

import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** What this device saw of one source. [samples] is decayed, like the service's. */
data class LocalSourceScore(val stability: Double, val samples: Double)

data class CommunitySourceScore(
    val stability: Double,
    val popularity: Double,
    val samples: Double,
    /** Effective samples from the snapshot's own region. Limits what may be told to the reader, not the ranking. */
    val regionSamples: Int = 0,
)

data class SourceScoreKey(val source: String, val medium: SourceMedium)

/** The last downloaded snapshot. [includeAdult] is the reader's switch for scores of adult sources. */
data class CommunitySourceScores(
    /** Unix seconds. */
    val generatedAt: Long,
    val priors: Map<SourceMedium, Double>,
    val sources: Map<SourceScoreKey, CommunitySourceScore>,
    val includeAdult: Boolean = false,
) {
    internal fun ageMillis(nowMillis: Long): Long = nowMillis - generatedAt * 1000

    /** False for an empty snapshot (the service just started) and for one too old to say anything. */
    fun isUsable(nowMillis: Long): Boolean =
        sources.isNotEmpty() && ageMillis(nowMillis) <= SourceScoring.EXPIRED_AFTER_MILLIS

    /**
     * The one way to read a source's community score, for ranking and for the health notice alike: an expired snapshot,
     * another medium of the same source and an adult source without the reader's switch all have none. That the reader
     * wants public scores, and that the entries belong to their region and to the snapshot of [generatedAt], is settled
     * before there is an instance at all, by `SourceScoreService.community`.
     *
     * It does not look at [CommunitySourceScore.regionSamples], on purpose (design 3.4 and 4.6):
     * - [SourceScoring.rank] uses entries with few regional samples too. The service has already pulled those towards
     *   the global score and the prior (K = 20), and the rank gives them no more than their samples' weight (at most
     *   40). Leaving them out would keep a small community from ever getting past its cold start.
     * - The notice about a failing source states as a fact how others fare, and a handful of readers must not mislead
     *   there. `SourceHealthUseCase` asks for [SourceScoring.MIN_REGION_SAMPLES] in addition.
     */
    fun effectiveEntry(source: String, medium: SourceMedium, isAdult: Boolean, nowMillis: Long): CommunitySourceScore? =
        if (!isUsable(nowMillis) || (isAdult && !includeAdult)) null else sources[SourceScoreKey(source, medium)]
}

/** A source's place among others: higher [rank] first. */
data class SourceRank(
    val rank: Double,
    val stability: Double,
    val popularity: Double,
    /** Everything known about the source, here and in the snapshot; few samples make it a candidate for exploration. */
    val samples: Double,
)

/** The rules that turn counts into an order. Pure functions; every platform uses these. */
object SourceScoring {

    const val WINDOW_DAYS = 30
    const val DEFAULT_PRIOR = 0.70
    const val MILLIS_PER_DAY = 86_400_000L

    private const val HALF_LIFE_DAYS = 7.0
    private const val WILSON_Z = 1.96
    private const val CHALLENGE_PENALTY = 0.60
    private const val EMPTY_PENALTY = 0.40

    /** The snapshot outweighs this device only until the reader has used a source about this often. */
    private const val MAX_COMMUNITY_SAMPLES = 40.0
    private const val PRIOR_SAMPLES = 5.0
    private const val STABILITY_WEIGHT = 0.80
    private const val POPULARITY_WEIGHT = 0.20
    internal const val STALE_AFTER_MILLIS = 14 * MILLIS_PER_DAY
    internal const val EXPIRED_AFTER_MILLIS = 30 * MILLIS_PER_DAY

    /**
     * Below this many effective samples of the region the reader is not told how a source does for others. Only for
     * such statements; [rank] deliberately does without, see [CommunitySourceScores.effectiveEntry].
     */
    const val MIN_REGION_SAMPLES = 30

    private const val EXPLORATION_FIRST_INDEX = 7
    private const val EXPLORATION_STEP = 10
    private const val EXPLORATION_MAX_SAMPLES = 20.0

    /** Days since the Unix epoch, UTC. */
    fun dayOf(epochMillis: Long): Long = epochMillis.floorDiv(MILLIS_PER_DAY)

    /**
     * The service's formula without its latency part, over one source's [rows]: slow answers here say more about the
     * reader's network than about the source. Null when nothing was measured in the window.
     */
    fun local(rows: Iterable<SourceProbeEntity>, today: Long): LocalSourceScore? {
        var weighted = 0.0
        var weights = 0.0
        var samples = 0.0
        for ((opName, days) in rows.groupBy { it.op }) {
            val op = SourceOp.ofWire(opName) ?: continue
            var ok = 0.0
            var fail = 0.0
            var empty = 0.0
            var challenge = 0.0
            for (row in days) {
                val age = today - row.day
                if (age !in 0 until WINDOW_DAYS) continue
                val decay = 0.5.pow(age / HALF_LIFE_DAYS)
                ok += decay * row.ok
                fail += decay * row.fail
                empty += decay * row.empty
                challenge += decay * row.challenge
            }
            val total = ok + fail + challenge
            if (total <= 0.0) continue
            val score = wilsonLower(ok, ok + fail) *
                (1 - CHALLENGE_PENALTY * challenge / total) * (1 - EMPTY_PENALTY * empty / max(ok, 1.0))
            weighted += op.weight * score
            weights += op.weight
            samples += total
        }
        return if (weights > 0.0) LocalSourceScore(weighted / weights, samples) else null
    }

    /**
     * Joins what this device saw with the snapshot, which counts half after 14 days and not at all after 30.
     *
     * Without a usable snapshot (none, expired, or empty because the service just started) the rank is the local
     * stability alone. It still leans on [DEFAULT_PRIOR]: otherwise a source used once, successfully, would rank below
     * all those never tried.
     *
     * An entry counts here however few samples its region has: see [CommunitySourceScores.effectiveEntry].
     */
    fun rank(
        source: String,
        medium: SourceMedium,
        isAdult: Boolean,
        local: LocalSourceScore?,
        community: CommunitySourceScores?,
        nowMillis: Long,
    ): SourceRank {
        val usable = community?.takeIf { it.isUsable(nowMillis) }
        val age = usable?.ageMillis(nowMillis) ?: 0L
        val entry = usable?.effectiveEntry(source, medium, isAdult, nowMillis)
        val prior = usable?.priors?.get(medium) ?: DEFAULT_PRIOR

        val localSamples = local?.samples ?: 0.0
        val freshness = if (usable != null && age > STALE_AFTER_MILLIS) 0.5 else 1.0
        // Never zero, so the average below is always defined.
        val communitySamples = freshness * if (entry != null) min(entry.samples, MAX_COMMUNITY_SAMPLES).coerceAtLeast(1.0) else PRIOR_SAMPLES
        val stability = (localSamples * (local?.stability ?: 0.0) + communitySamples * (entry?.stability ?: prior)) /
            (localSamples + communitySamples)
        val popularity = entry?.popularity ?: 0.0
        return SourceRank(
            rank = if (usable == null) stability else STABILITY_WEIGHT * stability + POPULARITY_WEIGHT * popularity,
            stability = stability,
            popularity = popularity,
            samples = localSamples + (entry?.samples ?: 0.0),
        )
    }

    /**
     * Pinned items first, all equal to each other, then by descending rank. Meant for a stable sort, which keeps the
     * reader's own order among pinned items and among equal ranks.
     */
    fun <T> comparator(isPinned: (T) -> Boolean, rankOf: (T) -> Double): Comparator<T> = Comparator { a, b ->
        val pinnedA = isPinned(a)
        val pinnedB = isPinned(b)
        when {
            pinnedA != pinnedB -> if (pinnedA) -1 else 1
            pinnedA -> 0
            else -> rankOf(b).compareTo(rankOf(a))
        }
    }

    /**
     * The "recommended" order: [comparator] applied to the reader's own order. While nothing is known about any of the
     * items that are not pinned, their order stays as it is. No exploration here: search, alternatives and migration
     * wait for an answer and want the best source first; a browsing page adds [exploreRecommended].
     */
    fun <T> recommend(items: List<T>, isPinned: (T) -> Boolean, rankOf: (T) -> SourceRank): List<T> {
        val (pinned, others) = items.partition(isPinned)
        val ranked = others.map { it to rankOf(it) }
        if (ranked.none { (_, rank) -> rank.samples > 0.0 }) return pinned + others
        return pinned + ranked.sortedByDescending { (_, rank) -> rank.rank }.map { it.first }
    }

    /**
     * Adds exploration to a list from [recommend], for the browsing page only and on exactly the list it shows. Pinned
     * items neither move nor take an exploration place, and nothing moves while no item has a score.
     */
    fun <T> exploreRecommended(
        recommended: List<T>,
        day: Long,
        sourceOf: (T) -> String,
        isPinned: (T) -> Boolean,
        rankOf: (T) -> SourceRank,
    ): List<T> {
        val (pinned, others) = recommended.partition(isPinned)
        val samples = others.associate { sourceOf(it) to rankOf(it).samples }
        if (samples.values.none { it > 0.0 }) return recommended
        return pinned + explore(others, day, sourceOf) { samples.getValue(sourceOf(it)) }
    }

    /**
     * Gives the 8th place, and every 10th after it, to a source hardly anyone has tried, so that new sources can earn
     * a score. The choice depends on the day and the source only: the list does not move while it is being used. For
     * browsing pages only; where the reader waits for an answer the best sources go first.
     */
    fun <T> explore(ranked: List<T>, day: Long, sourceOf: (T) -> String, samplesOf: (T) -> Double): List<T> {
        val candidates = ranked.indices.drop(EXPLORATION_FIRST_INDEX)
            .filter { samplesOf(ranked[it]) < EXPLORATION_MAX_SAMPLES }
            .sortedWith(compareBy({ dailyHash(day, sourceOf(ranked[it])) }, { sourceOf(ranked[it]) }))
            .iterator()
        if (!candidates.hasNext()) return ranked
        val placed = BooleanArray(ranked.size)
        val natural = ranked.indices.iterator()
        fun Iterator<Int>.nextUnplaced(): Int? {
            while (hasNext()) next().let { if (!placed[it]) return it }
            return null
        }
        return List(ranked.size) { position ->
            val isSlot = position % EXPLORATION_STEP == EXPLORATION_FIRST_INDEX
            val index = (if (isSlot) candidates.nextUnplaced() else null) ?: checkNotNull(natural.nextUnplaced())
            placed[index] = true
            ranked[index]
        }
    }

    internal fun wilsonLower(ok: Double, total: Double): Double {
        if (total <= 0.0) return 0.0
        val p = ok / total
        val z2 = WILSON_Z * WILSON_Z
        val center = p + z2 / (2 * total)
        val margin = WILSON_Z * sqrt(p * (1 - p) / total + z2 / (4 * total * total))
        return ((center - margin) / (1 + z2 / total)).coerceIn(0.0, 1.0)
    }

    /** FNV-1a with a final mix; `hashCode` is not promised to agree across platforms and barely differs by day. */
    private fun dailyHash(day: Long, source: String): ULong {
        var hash = 0xcbf29ce484222325uL
        for (byte in "$day|$source".encodeToByteArray()) {
            hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
        }
        hash = (hash xor (hash shr 33)) * 0xff51afd7ed558ccduL
        return hash xor (hash shr 33)
    }
}

/** Community metrics describe the region. Only the recommendation blends in local observations. */
data class SourceQuality internal constructor(
    val recommended: Double,
    val popularity: Double,
    val stability: Double,
) {
    // High normalized interest merits a label. Reliability is a stronger claim, well above the 0.70 prior.
    val popular: Boolean get() = popularity >= 0.75
    val stable: Boolean get() = stability >= 0.90
}

enum class SourceQualityOrder {
    RECOMMENDED, COMMUNITY_POPULARITY, STABILITY;

    private fun score(quality: SourceQuality): Double = when (this) {
        RECOMMENDED -> quality.recommended
        COMMUNITY_POPULARITY -> quality.popularity
        STABILITY -> quality.stability
    }

    /** Start in manual order. Stable sorting retains it for pins, ties and unknowns, including all-unknown. */
    fun <T> sorted(items: List<T>, pinned: (T) -> Boolean, quality: (T) -> SourceQuality?): List<T> {
        val (pins, others) = items.partition(pinned)
        return pins + others.map { it to quality(it)?.let(::score) }
            .sortedByDescending { it.second }
            .map { it.first }
    }
}

/** Every rank at one moment, computed once per visit so that a list does not move under the reader's finger. */
class SourceScoreBoard private constructor(
    private val local: Map<Pair<String, String>, LocalSourceScore?>,
    private val community: CommunitySourceScores?,
    private val nowMillis: Long,
) {
    constructor(probes: List<SourceProbeEntity>, community: CommunitySourceScores?, nowMillis: Long) : this(
        local = probes.groupBy { it.source to it.medium }
            .mapValues { (_, rows) -> SourceScoring.local(rows, SourceScoring.dayOf(nowMillis)) },
        community = community,
        nowMillis = nowMillis,
    )

    val day: Long = SourceScoring.dayOf(nowMillis)

    /** Discovery makes public claims. Do not fall back to the prior, local-only data or a half-weight snapshot. */
    fun quality(source: String, medium: SourceMedium, isAdult: Boolean, atMillis: Long = nowMillis): SourceQuality? {
        val snapshot = community ?: return null
        if (snapshot.ageMillis(atMillis) !in 0..SourceScoring.STALE_AFTER_MILLIS) return null
        val entry = snapshot.effectiveEntry(source, medium, isAdult, atMillis) ?: return null
        if (entry.regionSamples < SourceScoring.MIN_REGION_SAMPLES || !SourceScoreEligibility.isEligible(source) ||
            entry.stability !in 0.0..1.0 || entry.popularity !in 0.0..1.0 || !(entry.samples > 0.0)
        ) return null
        val rank = SourceScoring.rank(source, medium, isAdult, local[source to medium.wire], snapshot, atMillis)
        return SourceQuality(rank.rank, entry.popularity, entry.stability)
    }

    val hasCommunity: Boolean get() = community != null

    /** The same moment without the snapshot, for when the reader has just turned it off. */
    fun localOnly(): SourceScoreBoard = if (community == null) this else SourceScoreBoard(local, null, nowMillis)

    fun rank(source: String, medium: SourceMedium, isAdult: Boolean): SourceRank =
        SourceScoring.rank(source, medium, isAdult, local[source to medium.wire], community, nowMillis)
}
