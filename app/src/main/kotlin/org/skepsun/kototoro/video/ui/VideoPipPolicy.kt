package org.skepsun.kototoro.video.ui

internal enum class VideoPipCommand { PREVIOUS, PLAY, PAUSE, NEXT }

internal data class VideoPipActionState(
    val playing: Boolean,
    val canControlPlayback: Boolean,
    val episodeIndex: Int,
    val episodeCount: Int,
    val autoEnter: Boolean = false,
) {
    fun commands(): List<VideoPipCommand> = listOf(
        VideoPipCommand.PREVIOUS,
        if (playing) VideoPipCommand.PAUSE else VideoPipCommand.PLAY,
        VideoPipCommand.NEXT,
    )

    fun isEnabled(command: VideoPipCommand): Boolean = when (command) {
        VideoPipCommand.PREVIOUS -> episodeIndex in 1 until episodeCount
        VideoPipCommand.PLAY -> canControlPlayback && !playing
        VideoPipCommand.PAUSE -> canControlPlayback && playing
        VideoPipCommand.NEXT -> episodeIndex in 0 until (episodeCount - 1)
    }
}

internal data class VideoPipSubtitleGeometry(
    val fontSizeSp: Float,
    val bottomDp: Int,
    val horizontalDp: Int,
)

internal fun videoPipSubtitleGeometry(fontSizeSp: Float, bottomDp: Int, inPip: Boolean): VideoPipSubtitleGeometry =
    if (inPip) {
        VideoPipSubtitleGeometry((fontSizeSp * 0.6f).coerceIn(8f, 24f), (bottomDp / 4).coerceIn(0, 16), 8)
    } else {
        VideoPipSubtitleGeometry(fontSizeSp, bottomDp, 32)
    }

internal fun shouldAutoEnterVideoPip(
    enabled: Boolean,
    supported: Boolean,
    playing: Boolean,
    alreadyInPip: Boolean,
    finishing: Boolean,
): Boolean = enabled && supported && playing && !alreadyInPip && !finishing
