package org.skepsun.kototoro.backups.data.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity

class ComicKScrobblingBackupTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `ComicK raw identity and progress round trip exactly and null differs from zero`() {
        val original = ScrobblingEntity(11, 17, 34, 123456789, "READING", 0, null, 8.5f, "MANGA",
            remoteHid = "A8b_C0d-", rawProgress = "12.5", rawVolume = "Part 2")
        for (number in listOf("12.5", "0", "Prologue", null)) {
            val value = original.copy(rawProgress = number)
            val encoded = json.encodeToString(ScrobblingBackup.serializer(), ScrobblingBackup(value))
            assertEquals(value, json.decodeFromString<ScrobblingBackup>(encoded).toEntity())
        }
        val legacy = json.decodeFromString<ScrobblingBackup>(
            """{"scrobbler":2,"id":1,"manga_id":2,"target_id":3,"status":"READING","chapter":12,"comment":null,"rating":8.5}""",
        ).toEntity()
        assertEquals(12, legacy.chapter)
        assertNull(legacy.remoteHid)
        assertNull(legacy.rawProgress)
        assertNull(legacy.rawVolume)
    }
}
