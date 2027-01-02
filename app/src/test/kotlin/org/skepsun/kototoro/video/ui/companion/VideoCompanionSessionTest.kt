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
    fun onlyTheCurrentTokenCanRevokeAnActuallyUnavailableDestination() {
        val previous = VideoCompanionSession(3) {}
        val current = VideoCompanionSession(4) {}
        try {
            VideoCompanionSessions.install(previous)
            VideoCompanionSessions.install(current)
            current.publish(snapshot())

            // A wrong/retired token cannot even probe the current display.
            assertFalse(VideoCompanionSessions.revokeUnavailableDestination(previous.token) {
                error("retired token must not check current destination")
            })
            assertFalse(VideoCompanionSessions.revokeUnavailableDestination("invalid") {
                error("invalid token must not check current destination")
            })
            assertFalse(VideoCompanionSessions.revokeUnavailableDestination(null) {
                error("missing token must not check current destination")
            })

            // Rotation, or a rejected launch on another display while the assigned
            // display is still present, does not close the live capability.
            assertNull(VideoCompanionSessions.find(current.token, 0))
            assertFalse(VideoCompanionSessions.revokeUnavailableDestination(current.token) { id ->
                assertEquals(4, id)
                false
            })
            assertSame(current, VideoCompanionSessions.find(current.token, 4))
            assertNotNull(current.state.value)

            // Actual hot removal of the assigned display does revoke the same token,
            // including from a recreated Activity which could not find/attach on display 0.
            assertTrue(VideoCompanionSessions.revokeUnavailableDestination(current.token) { id ->
                assertEquals(4, id)
                true
            })
            assertTrue(current.isClosed)
            assertNull(current.state.value)
            assertFalse(current.dispatch(VideoCompanionCommand.TogglePlayback(1)))
            assertNull(VideoCompanionSessions.find(current.token, 4))
            assertFalse(VideoCompanionSessions.revokeUnavailableDestination(current.token) {
                error("already revoked token must not check destination again")
            })
        } finally {
            VideoCompanionSessions.release(previous)
            VideoCompanionSessions.release(current)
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
