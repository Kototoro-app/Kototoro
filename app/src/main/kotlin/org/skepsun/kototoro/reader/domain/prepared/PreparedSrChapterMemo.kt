package org.skepsun.kototoro.reader.domain.prepared

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A reader-local memo, never persisted. Only a non-null independently observed archive revision can
 * reuse a validated chapter. Concurrent cold requests for the same chapter share one validation;
 * unrelated chapter validation never holds a global IO lock.
 */
internal class PreparedSrChapterMemo<K : Any, V : Any, R : Any>(
    private val capacity: Int,
) {
    private class Slot<V, R> {
        val gate = Mutex()
        var users = 0
        var revision: R? = null
        var value: V? = null
    }

    private val slots = LinkedHashMap<K, Slot<V, R>>(capacity, 0.75f, true)
    private val lock = Any()

    init {
        require(capacity > 0)
    }

    suspend fun verified(key: K, revision: R?, load: suspend () -> V): V {
        // Unreliable metadata never authorizes a memo hit, even in the same reader session.
        if (revision == null) {
            synchronized(lock) { slots.remove(key) }
            return load()
        }
        val slot = synchronized(lock) {
            slots[key]?.let {
                it.users++
                it
            } ?: run {
                if (slots.size >= capacity) {
                    val idle = slots.entries.firstOrNull { it.value.users == 0 }
                    if (idle == null) return@synchronized null
                    slots.remove(idle.key)
                }
                Slot<V, R>().also {
                    it.users = 1
                    slots[key] = it
                }
            }
        } ?: return load()
        return try {
            slot.gate.withLock {
                val cached = slot.value
                if (slot.revision == revision && cached != null) cached else {
                    // Do not retain the previous revision if the new validation is cancelled/fails.
                    slot.value = null
                    slot.revision = null
                    load().also {
                        slot.value = it
                        slot.revision = revision
                    }
                }
            }
        } finally {
            synchronized(lock) { slot.users-- }
        }
    }
}
