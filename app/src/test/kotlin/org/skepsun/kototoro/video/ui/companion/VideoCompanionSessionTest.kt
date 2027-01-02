package org.skepsun.kototoro.video.ui.companion

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VideoCompanionSessionTest {
    private fun snapshot(revision: Long = 1L) = VideoCompanionSnapshot(
        revision, "Title", "Episode", 10L, 100L, false, false, false,
        listOf(CompanionEpisode(10, "A"), CompanionEpisode(20, "B")), 10,
        listOf("A", "B"), 0,
    )

    @Test
    fun onlyMatchingOwnerDisplayTokenCanAttachAndReplacementRevokesPreviousOwner() {
        val first = VideoCompanionSession(3) {}
        val second = VideoCompanionSession(4) {}
        try {
            VideoCompanionSessions.install(first)
            first.publish(snapshot())
            assertSame(first, VideoCompanionSessions.find(first.token, 3))
            assertNull(VideoCompanionSessions.find(first.token, 4))
            assertNull(VideoCompanionSessions.find("invalid", 3))
            VideoCompanionSessions.install(second)
            assertNull(first.state.value)
            assertTrue(first.isClosed)
            assertFalse(first.dispatch(VideoCompanionCommand.TogglePlayback(1)))
            assertNull(VideoCompanionSessions.find(first.token, 3))
            VideoCompanionSessions.release(first)
            assertSame(second, VideoCompanionSessions.find(second.token, 4))
        } finally {
            VideoCompanionSessions.release(first)
            VideoCompanionSessions.release(second)
        }
    }

    @Test
    fun staleRevisionBoundsAndAlreadySelectedRowsAreIgnored() {
        val commands = mutableListOf<VideoCompanionCommand>()
        val session = VideoCompanionSession(3) { commands.add(it) }
        session.publish(snapshot())
        assertFalse(session.dispatch(VideoCompanionCommand.Episode(0, 20)))
        assertFalse(session.dispatch(VideoCompanionCommand.Episode(1, 10)))
        assertFalse(session.dispatch(VideoCompanionCommand.Episode(1, 42)))
        assertFalse(session.dispatch(VideoCompanionCommand.Stream(1, 0)))
        assertFalse(session.dispatch(VideoCompanionCommand.Stream(1, 5)))
        assertFalse(session.dispatch(VideoCompanionCommand.Seek(1, 101)))
        assertFalse(session.dispatch(VideoCompanionCommand.Seek(1, -1)))
        assertTrue(session.dispatch(VideoCompanionCommand.Episode(1, 20)))
        assertTrue(session.dispatch(VideoCompanionCommand.Stream(1, 1)))
        assertTrue(session.dispatch(VideoCompanionCommand.Seek(1, 70)))
        session.publish(snapshot(2))
        assertFalse(session.dispatch(VideoCompanionCommand.Stream(1, 1)))
        assertFalse(session.dispatch(VideoCompanionCommand.TogglePlayback(1)))
        assertFalse(session.dispatch(VideoCompanionCommand.Seek(1, 70)))
        assertEquals(3, commands.size)
    }

    @Test
    fun lockedLoadingAndClosedSessionsNeverExecuteCommands() {
        var executed = 0
        val session = VideoCompanionSession(3) { executed++ }
        assertFalse(session.dispatch(VideoCompanionCommand.TogglePlayback(1)))
        session.publish(snapshot().copy(locked = true))
        assertFalse(session.dispatch(VideoCompanionCommand.TogglePlayback(1)))
        session.publish(snapshot().copy(loading = true))
        assertFalse(session.dispatch(VideoCompanionCommand.TogglePlayback(1)))
        session.publish(snapshot())
        assertTrue(session.dispatch(VideoCompanionCommand.TogglePlayback(1)))
        session.close()
        session.publish(snapshot())
        assertNull(session.state.value)
        assertFalse(session.dispatch(VideoCompanionCommand.TogglePlayback(1)))
        assertEquals(1, executed)
    }

}
