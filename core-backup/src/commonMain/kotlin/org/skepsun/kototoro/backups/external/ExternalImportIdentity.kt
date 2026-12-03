/*
 * Two ids, two scopes (#789).
 *
 * `generateContentId` is the *persisted* id — Android's backup compatibility, kept bit for bit — while
 * `MihonModelRules.contentId` is the id *derived from a source* when a work is loaded. They diverge by design, so
 * deciding which stored row an imported record belongs to needs a third notion: the remote identity, `source` plus
 * url. That decision lives here instead of growing another branch in the importer.
 */
package org.skepsun.kototoro.backups.external

/**
 * Decides which library row an imported backup record belongs to (issue #789).
 *
 * The id an import computes for a work (`generateContentId`) is Android's original hash, kept bit for bit, while a
 * work loaded from its source gets the id from `MihonModelRules.contentId`. The two never agree, so restoring a
 * Mihon backup over a library that already holds the same work inserted a second row next to the existing one and
 * split favourites, history and settings across both.
 *
 * The row is now looked up by remote identity —`source` plus the remote url, the same keys
 * `MangaDao.findBySourceAndUrl` and `findBySourceAndPublicUrl` use— before inserting. When it exists, its id is
 * reused and the backup data is written onto it; when it does not, the computed id stays, so backups imported before
 * this change keep resolving to the same rows. No schema change, no migration, and the identity formula is untouched.
 */
object ExternalImportIdentity {

    /** The columns of an already stored work that identify it remotely. */
    data class StoredWork(val id: Long, val source: String, val url: String?, val publicUrl: String?)

    /**
     * The stored works a backup could collide with, keyed by remote identity. Built from one query per source
     * involved in the backup instead of one lookup per exported record.
     */
    class Index private constructor(
        private val byUrl: Map<Pair<String, String>, Long>,
        private val byPublicUrl: Map<Pair<String, String>, Long>,
    ) {

        fun find(source: String, url: String?, publicUrl: String? = null): Long? {
            return url?.takeIf { it.isNotBlank() }?.let { remoteUrl ->
                byUrl[source to remoteUrl] ?: byPublicUrl[source to remoteUrl]
            } ?: publicUrl?.takeIf { it.isNotBlank() }?.let { fallback ->
                byPublicUrl[source to fallback] ?: byUrl[source to fallback]
            }
        }

        companion object {
            val EMPTY = Index(emptyMap(), emptyMap())

            fun of(rows: Iterable<StoredWork>): Index {
                val urls = HashMap<Pair<String, String>, Long>()
                val publicUrls = HashMap<Pair<String, String>, Long>()
                for (row in rows) {
                    putKeepLowest(urls, row.source, row.url, row.id)
                    putKeepLowest(publicUrls, row.source, row.publicUrl, row.id)
                }
                return Index(urls, publicUrls)
            }

            private fun putKeepLowest(
                map: MutableMap<Pair<String, String>, Long>,
                source: String,
                url: String?,
                id: Long,
            ) {
                if (url.isNullOrBlank()) return
                val key = source to url
                map[key] = minOf(map[key] ?: id, id)
            }
        }
    }

    /**
     * The id the record must be written under: the stored row when the work is already in the library, the computed
     * id otherwise.
     */
    fun resolveId(record: ExternalBackupContentRecord, index: Index): Long =
        index.find(record.sourceName, record.url, record.publicUrl) ?: ExternalLibraryImport.generateContentId(record)
}
