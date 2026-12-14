@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.ios

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.lan.LanProgressBatch
import org.skepsun.kototoro.sync.lan.LanProgressCodec
import org.skepsun.kototoro.sync.lan.LanProgressEntry
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.create
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosLanProgressSyncTest {
    @Test
    fun sendsLocalProgressAndAppliesOnlyAllowedOnlineRowsUnderLocalIds() = runBlocking {
        withLibrary { library ->
            library.database.getHistoryDao().upsertSync(SyncHistory(1, 10, 20, chapterId = 12).toEntity())
            val pipe = ScriptedPipe(listOf(readiness.data(), remotePacket.data(), null))
            val result = library.lanProgressSync.exchange(pipe, true, listOf("ONLINE", "OFFLINE"))
            assertEquals(1, result.changed)
            assertEquals(1, result.skipped)
            assertTrue(pipe.closed)
            assertEquals(3, pipe.sent.size)
            val data = requireNotNull(pipe.sent[1])
            val outgoing = LanProgressCodec.decode(requireNotNull(data.bytes).readBytes(data.length.toInt()))
            assertEquals(12L, outgoing.entries.single().progress.chapterId)
            assertNull(pipe.sent[2])
            assertEquals(19L, library.database.getHistoryDao().find(2)?.chapterId)
            assertNull(library.database.getHistoryDao().find(3))
            assertNull(library.database.getHistoryDao().find(91))
        }
    }

    @Test
    fun truncatedTransferNeverTouchesRoomEvenAfterAValidBatch() = runBlocking {
        withLibrary { library ->
            val pipe = ScriptedPipe(listOf(readiness.data(), remotePacket.data()))
            assertFailsWith<IllegalStateException> {
                library.lanProgressSync.exchange(pipe, false, listOf("ONLINE"))
            }
            assertNull(library.database.getHistoryDao().find(2))
            assertTrue(pipe.closed)
            assertEquals(1, pipe.sent.size) // Only readiness, no progress.
        }
    }

    private val readiness = byteArrayOf(0x4b, 0x4c, 0x50, 0x44, 1)

    private val remotePacket = LanProgressCodec.encode(LanProgressBatch(LanProgressBatch.CURRENT_VERSION, listOf(
        LanProgressEntry("ONLINE", "https://example.org/incoming", SyncHistory(91, 10, 55, chapterId = 19)),
        LanProgressEntry("OFFLINE", "https://example.org/disabled", SyncHistory(92, 10, 55, chapterId = 20)),
    )))

    private suspend fun withLibrary(block: suspend (IosLibrary) -> Unit) {
        val path = "${NSTemporaryDirectory()}lan-${NSUUID().UUIDString}"
        val manager = NSFileManager.defaultManager
        try {
            assertTrue(manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null))
            val library = IosLibrary("$path/library.sqlite")
            try {
                library.updateSources(listOf(
                    IosSource("ONLINE", "Online", "en", "MANGA", "kotatsu"),
                    IosSource("OFFLINE", "Disabled", "en", "MANGA", "kotatsu"),
                ))
                library.registerSourceCatalog(listOf("ONLINE", "OFFLINE"), listOf(true, false), 1, true)
                library.database.getMangaDao().upsert(work(1, "outgoing", "ONLINE"))
                library.database.getMangaDao().upsert(work(2, "incoming", "ONLINE"))
                library.database.getMangaDao().upsert(work(3, "disabled", "OFFLINE"))
                block(library)
            } finally {
                library.close()
            }
        } finally {
            manager.removeItemAtPath(path, error = null)
        }
    }

    private fun work(id: Long, name: String, source: String) = MangaEntity(
        id = id, title = name, altTitles = null, url = "/$name", publicUrl = "https://example.org/$name",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
        state = null, authors = null, source = source,
    )

    private fun ByteArray.data(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

    private class ScriptedPipe(frames: List<NSData?>) : IosLanProgressPipe {
        private val incoming = ArrayDeque(frames)
        val sent = mutableListOf<NSData?>()
        var closed = false
        override fun send(payload: NSData?, reply: IosLanFrameReply) {
            sent += payload
            reply.completed(null)
        }
        override fun receive(maxPayloadBytes: Int, reply: IosLanFrameReply) {
            if (incoming.isEmpty()) reply.failed() else reply.completed(incoming.removeFirst())
        }
        override fun cancel() { closed = true }
    }
}
