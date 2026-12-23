package org.skepsun.kototoro.lnreader

import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Replays a real plugin recorded by the JVM online probe (`-PlnreaderRecord=/tmp/kototoro-lnreader-recording.json`)
 * on this platform's engine and expects the same results; does nothing when there is no recording.
 */
class LNReaderReplayTest {
    @Test
    fun replaysRecordedPlugin() = runBlockingTest {
        val text = readRecording() ?: return@runBlockingTest
        val recording = recordingJson.decodeFromString(LNReaderRecording.serializer(), text)
        val plugin = LNReaderInstalledPlugin(recording.sourceId, recording.name, recording.code)
        val runtime = LNReaderSourceRuntime(::createTestEngine, ReplayHttp(recording), InMemoryLNReaderStorage(), { listOf(plugin) })
        val list = runtime.getList(plugin.id, 0, null, null)
        assertEquals(recording.expectedWorks, list.map { it.title })
        val chapters = runtime.getDetails(list.first(), SourceDetailsFetchMode.FORCE_REFRESH).chapters.orEmpty()
        assertEquals(recording.expectedChapters, chapters.size)
        val chapter = runtime.getChapterContent(chapters.first(), null)?.html.orEmpty()
        println("[replay ${recording.name}] ${list.size} works, ${chapters.size} chapters, chapter ${chapter.length} chars")
        assertEquals(recording.expectedTextLength, chapter.length)
    }
}

const val RECORDING_PATH = "/tmp/kototoro-lnreader-recording.json"

expect fun readRecording(): String?
