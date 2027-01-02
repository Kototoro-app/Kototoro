package org.skepsun.kototoro.reader.domain.prepared

import com.hippo.unifile.UniFile
import java.io.File
import java.nio.file.Files

/** Receipts capture the generation before the original is mutated. Only a successful physical
 * removal or a completed ZIP rewrite can redeem them. Never derive ownership from catalog labels. */
internal class PreparedSrOriginalDeletion(
    private val store: PreparedSrStore,
    private val tickets: List<PreparedSrStore.DeletionTicket>,
) {
    // Build this only for a ZIP rewrite. Bound notifications to entries of retained generations;
    // a big ZIP may omit unrelated entries too, and duplicate notifications are harmless.
    private val ownersByEntry by lazy {
        mutableMapOf<String, MutableList<PreparedSrStore.DeletionTicket>>().apply {
            for (ticket in tickets) for (name in ticket.entries) getOrPut(name) { mutableListOf() }.add(ticket)
        }
    }
    private val counts = mutableMapOf<PreparedSrStore.DeletionTicket, Int>()

    fun skippedEntry(name: String) {
        for (ticket in ownersByEntry.remove(name).orEmpty()) counts[ticket] = (counts[ticket] ?: 0) + 1
    }

    fun commit(whole: Boolean) {
        for (ticket in tickets) {
            if (!whole && counts[ticket] != ticket.entries.size) continue
            try { store.removeDeleted(ticket) } catch (_: Exception) {
                // Best effort: the original deletion already succeeded; a busy owner is retained.
            }
        }
    }

    companion object {
        fun capture(store: PreparedSrStore?, root: UniFile, tree: Boolean): PreparedSrOriginalDeletion? {
            if (store == null) return null
            return try {
                val tickets = mutableListOf<PreparedSrStore.DeletionTicket>()
                val pending = ArrayDeque<UniFile>()
                pending.add(root)
                var visited = 0
                val started = System.nanoTime()
                while (pending.isNotEmpty()) {
                    // Do not turn whole-work removal into an unbounded second directory scan.
                    // Anything not observed within the budget can still be cleared in settings.
                    if (++visited > 4096 || System.nanoTime() - started > 500_000_000L) break
                    val file = pending.removeLast()
                    val uri = file.uri
                    if (uri.scheme == "file" && Files.isSymbolicLink(File(uri.path ?: continue).toPath())) continue
                    if (file.isDirectory) {
                        if (tree) {
                            val children = file.listFiles() ?: continue
                            if (children.size > 4096 - visited - pending.size) continue
                            pending.addAll(children)
                        }
                    } else if (file.isFile) {
                        val descriptor = when (uri.scheme) {
                            "file" -> PreparedSrArchiveSource.LocalFile(File(uri.path ?: continue)).descriptor
                            "content" -> PreparedSrArchiveSource.ContentDocument(uri).descriptor
                            else -> continue
                        }
                        tickets.addAll(store.deletionTickets(PreparedSrIdentity.descriptorHash(descriptor)))
                    }
                }
                tickets.takeIf { it.isNotEmpty() }?.let { PreparedSrOriginalDeletion(store, it) }
            } catch (_: Exception) { null } // No evidence of deletion from loss of SAF permission.
        }
    }
}
