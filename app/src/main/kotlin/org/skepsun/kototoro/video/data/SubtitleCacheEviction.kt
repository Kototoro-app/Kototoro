package org.skepsun.kototoro.video.data

internal data class SubtitleCacheEntry(
    val path: String,
    val bytes: Long,
    val lastModified: Long,
    val evictable: Boolean,
)

/** Choose only known cache files not referenced by the player or pending rollback. No partial plan on failure. */
internal fun subtitleCacheEvictionPlan(
    entries: List<SubtitleCacheEntry>,
    retainedPaths: Set<String>,
    incomingBytes: Long,
    limitBytes: Long,
): List<String>? {
    var excess = entries.sumOf { it.bytes } + incomingBytes - limitBytes
    if (excess <= 0) return emptyList()
    val removed = mutableListOf<String>()
    for (entry in entries.filter { it.evictable && it.path !in retainedPaths }.sortedBy { it.lastModified }) {
        removed += entry.path
        excess -= entry.bytes
        if (excess <= 0) return removed
    }
    return null
}

/** Called under the process-wide timing-store lock so a delayed older write cannot win. */
internal class SubtitleTimingRevisionGate(private val maxEntries: Int = 256) {
    private val latest = linkedMapOf<String, Long>()

    fun accept(key: String, revision: Long): Boolean {
        if ((latest[key] ?: Long.MIN_VALUE) > revision) return false
        latest.remove(key)
        latest[key] = revision
        while (latest.size > maxEntries) latest.remove(latest.keys.first())
        return true
    }
}
