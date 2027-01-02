package org.skepsun.kototoro.video.ui.companion

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No transport URLs, headers, engine, or history/tracker objects cross this boundary. */
internal data class CompanionEpisode(val id: Long, val label: String)
internal data class VideoCompanionSnapshot(
    val revision: Long,
    val title: String,
    val subtitle: String?,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    val locked: Boolean,
    val loading: Boolean,
    val episodes: List<CompanionEpisode>,
    val episodeId: Long?,
    val streams: List<String>,
    val streamIndex: Int,
)

internal sealed interface VideoCompanionCommand {
    data class TogglePlayback(val revision: Long) : VideoCompanionCommand
    data class Seek(val revision: Long, val positionMs: Long) : VideoCompanionCommand
    data class Episode(val revision: Long, val id: Long) : VideoCompanionCommand
    data class Stream(val revision: Long, val index: Int) : VideoCompanionCommand
}

/**
 * Main-thread confined process-local capability. Only the player owns commands.
 * Closing clears both the snapshot and callback even if an orphan Activity still holds this object.
 */
internal class VideoCompanionSession(
    val displayId: Int,
    commandHandler: (VideoCompanionCommand) -> Unit,
) {
    val token: String = UUID.randomUUID().toString()
    private var handler: ((VideoCompanionCommand) -> Unit)? = commandHandler
    private val mutableState = MutableStateFlow<VideoCompanionSnapshot?>(null)
    val state = mutableState.asStateFlow()
    val isClosed: Boolean get() = handler == null

    fun publish(value: VideoCompanionSnapshot) {
        if (!isClosed) mutableState.value = value
    }

    fun dispatch(command: VideoCompanionCommand): Boolean {
        val current = mutableState.value ?: return false
        val callback = handler ?: return false
        if (current.locked || current.loading) return false
        val valid = when (command) {
            is VideoCompanionCommand.TogglePlayback -> command.revision == current.revision
            is VideoCompanionCommand.Seek ->
                command.revision == current.revision && current.durationMs > 0 &&
                    command.positionMs in 0..current.durationMs
            is VideoCompanionCommand.Episode ->
                command.revision == current.revision && current.episodes.any { it.id == command.id } &&
                    current.episodeId != command.id
            is VideoCompanionCommand.Stream ->
                command.revision == current.revision && command.index in current.streams.indices &&
                    command.index != current.streamIndex
        }
        if (valid) callback(command)
        return valid
    }

    fun close() {
        handler = null
        mutableState.value = null
    }
}

/** A second player owner invalidates the previous capability; process death preserves none. */
internal object VideoCompanionSessions {
    private var active: VideoCompanionSession? = null

    fun install(session: VideoCompanionSession) {
        active?.close()
        active = session
    }

    fun find(token: String?, displayId: Int): VideoCompanionSession? =
        active?.takeIf { !it.isClosed && it.token == token && it.displayId == displayId }

    /**
     * A system display removal can recreate the control Activity on another display.
     * Only the exact active capability may revoke itself, and only when the original
     * destination has actually disappeared. A wrong token/display or normal rotation
     * must not revoke a session that can still live on its assigned display.
     */
    fun revokeUnavailableDestination(token: String?, isUnavailable: (Int) -> Boolean): Boolean {
        val session = active?.takeIf { !it.isClosed && it.token == token } ?: return false
        if (!isUnavailable(session.displayId)) return false
        release(session)
        return true
    }

    fun release(session: VideoCompanionSession) {
        session.close()
        if (active === session) active = null
    }
}
