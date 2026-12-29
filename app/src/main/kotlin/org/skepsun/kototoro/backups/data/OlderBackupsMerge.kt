package org.skepsun.kototoro.backups.data

/**
 * Merges backups that are not the latest word, oldest first. What is here stays, unless the backup has a newer time for
 * it; the rest is added. Pass one instance to all of them: it remembers what they brought, which the later ones, being
 * newer, may still change.
 */
class OlderBackupsMerge {
    internal val works = HashSet<Long>()
    internal val tags = HashSet<Long>()
    internal val history = HashSet<Long>()

    /** Work and category. */
    internal val favourites = HashSet<Pair<Long, Long>>()
}
