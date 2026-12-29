package org.skepsun.kototoro.backups.data

/**
 * Merges backups that are not the latest word, oldest first. What is here stays, unless the backup has a newer time for
 * it; the rest is added. Pass one instance to all of them: it remembers what they brought, which the later ones, being
 * newer, may still change.
 */
class OlderBackupsMerge {
    internal val works = Rows<Long>()
    internal val tags = Rows<Long>()
    internal val history = Rows<Long>()

    /** Work and category. */
    internal val favourites = Rows<Pair<Long, Long>>()

    /** Ends a transaction. What it did not store must not count, or the user's own row of that key would be open. */
    internal fun endTransaction(isStored: Boolean) =
        listOf(works, tags, history, favourites).forEach { it.endTransaction(isStored) }

    internal class Rows<T> {
        private val stored = HashSet<T>()
        private val pending = HashSet<T>()

        operator fun contains(key: T) = key in stored || key in pending

        operator fun plusAssign(key: T) {
            pending += key
        }

        fun endTransaction(isStored: Boolean) {
            if (isStored) stored += pending
            pending.clear()
        }
    }
}
