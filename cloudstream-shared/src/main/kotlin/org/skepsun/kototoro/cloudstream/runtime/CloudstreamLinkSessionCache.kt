package org.skepsun.kototoro.cloudstream.runtime

import java.util.concurrent.atomic.AtomicBoolean

class CloudstreamLinkSessionCache<K, L, S>(
    private val ttlMillis: Long,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val sessions = HashMap<K, Session<L, S>>()

    /** Starts one use of [key], which has to end with [release]; everything the use needs to know is in the answer. */
    @Synchronized
    fun prepare(key: K, clearCache: Boolean): Snapshot<L, S> {
        val now = nowMillis()
        val session = sessions.getOrPut(key) { Session(lastCachedTimestamp = now) }
        if (clearCache || now - session.lastCachedTimestamp > ttlMillis) {
            session.links.clear()
            session.subtitles.clear()
            session.saturated = false
        }
        return Snapshot(
            links = session.links.values.toList(),
            subtitles = session.subtitles.values.toList(),
            saturated = session.saturated,
            isLoading = session.uses++ > 0,
        )
    }

    /**
     * Like the other one, but clears for the first use that asks with the same [clearOnce]. The flag is taken under the
     * lock that clears: no other use can see it taken while the old values are still there.
     */
    @Synchronized
    fun prepare(key: K, clearOnce: AtomicBoolean): Snapshot<L, S> = prepare(key, clearOnce.getAndSet(false))

    @Synchronized
    fun release(key: K) {
        sessions[key]?.let { it.uses-- }
    }

    @Synchronized
    fun addLink(key: K, identity: String, link: L): Boolean {
        val now = nowMillis()
        val session = sessions.getOrPut(key) { Session(lastCachedTimestamp = now) }
        if (session.links.putIfAbsent(identity, link) != null) return false
        session.lastCachedTimestamp = now
        return true
    }

    @Synchronized
    fun addSubtitle(key: K, identity: String, subtitle: S): Boolean {
        val now = nowMillis()
        val session = sessions.getOrPut(key) { Session(lastCachedTimestamp = now) }
        if (session.subtitles.putIfAbsent(identity, subtitle) != null) return false
        session.lastCachedTimestamp = now
        return true
    }

    @Synchronized
    fun finish(key: K) {
        val now = nowMillis()
        val session = sessions.getOrPut(key) { Session(lastCachedTimestamp = now) }
        session.saturated = session.links.isNotEmpty()
        session.lastCachedTimestamp = now
    }

    private data class Session<L, S>(
        val links: LinkedHashMap<String, L> = LinkedHashMap(),
        val subtitles: LinkedHashMap<String, S> = LinkedHashMap(),
        var lastCachedTimestamp: Long,
        var saturated: Boolean = false,
        var uses: Int = 0,
    )

    data class Snapshot<L, S>(
        val links: List<L>,
        val subtitles: List<S>,
        val saturated: Boolean,
        /** Another use of the same key has not ended yet. */
        val isLoading: Boolean = false,
    )
}
