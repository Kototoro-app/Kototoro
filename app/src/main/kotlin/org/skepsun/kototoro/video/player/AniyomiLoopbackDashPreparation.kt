package org.skepsun.kototoro.video.player

import androidx.media3.common.Player

/** Each MediaSource owns its qualification flag; a canceled parser cannot affect a different source. */
internal class AniyomiLoopbackDashPreparation(private val requestId: String) {
    @Volatile
    private var qualifyingManifest = false

    // Read and written only on the player application thread.
    var failureReported = false

    fun markQualifyingManifest() {
        qualifyingManifest = true
    }

    fun ownsMediaItem(mediaItemId: String?) = requestId == mediaItemId

    fun hasNoPlayableTracks(
        activeRequestId: String?,
        activeMediaItemId: String?,
        playbackState: Int,
        hasSelectedVideo: Boolean,
        hasSelectedAudio: Boolean,
    ): Boolean = qualifyingManifest && requestId == activeRequestId && ownsMediaItem(activeMediaItemId) &&
        (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) &&
        !hasSelectedVideo && !hasSelectedAudio
}
