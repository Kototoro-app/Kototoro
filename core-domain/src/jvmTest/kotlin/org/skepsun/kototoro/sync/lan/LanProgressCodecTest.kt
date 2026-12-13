package org.skepsun.kototoro.sync.lan

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.skepsun.kototoro.sync.google.data.model.SyncHistory

class LanProgressCodecTest {
    private val original = LanProgressEntry(
        source = "EXAMPLE",
        publicUrl = "https://example.org/series/a",
        progress = SyncHistory(
            mangaId = Long.MAX_VALUE - 123,
            createdAt = 10,
            updatedAt = 30,
            chapterId = -873234234234234513L,
            page = 7,
            deletedAt = 30,
            furthestChapterId = 1234567890123456789L,
        ),
    )

    @Test
    fun roundTripPreservesIdentityTimestampsAndLongIdentifiers() {
        val output = LanProgressCodec.decode(LanProgressCodec.encode(LanProgressBatch(1, listOf(original))))
        val entry = output.entries.single()
        assertEquals(original.publicUrl, entry.publicUrl)
        assertEquals(original.source, entry.source)
        assertEquals(original.progress.mangaId, entry.progress.mangaId)
        assertEquals(original.progress.chapterId, entry.progress.chapterId)
        assertEquals(original.progress.furthestChapterId, entry.progress.furthestChapterId)
        assertEquals(30L, entry.progress.updatedAt)
        assertEquals(30L, entry.progress.deletedAt)
    }

    @Test
    fun refusesUnsupportedVersionsDrivePayloadsAndOversizeInputs() {
        assertThrows(IllegalArgumentException::class.java) {
            LanProgressCodec.encode(LanProgressBatch(2, emptyList()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LanProgressCodec.decode("""{"version":1,"entries":[],"repositories":[]}""".encodeToByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            LanProgressCodec.decode(ByteArray(LanProgressCodec.MAX_BYTES + 1))
        }
    }

    @Test
    fun refusesDuplicateOrCredentialBearingIdentities() {
        assertThrows(IllegalArgumentException::class.java) {
            LanProgressCodec.encode(LanProgressBatch(1, listOf(original, original)))
        }
        for (url in listOf("file:///local", "https://user@example.org/series", "https://example.org/a?token=x")) {
            assertThrows(IllegalArgumentException::class.java) {
                LanProgressCodec.encode(LanProgressBatch(1, listOf(original.copy(publicUrl = url))))
            }
        }
    }
}
