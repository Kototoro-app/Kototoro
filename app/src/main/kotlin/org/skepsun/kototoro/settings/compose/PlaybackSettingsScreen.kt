package org.skepsun.kototoro.settings.compose

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.video.player.STREAMING_QUALITY_CHOICES
import org.skepsun.kototoro.core.prefs.ReaderBackground
import org.skepsun.kototoro.core.prefs.VideoDecoderMode
import org.skepsun.kototoro.core.prefs.VideoOrientation
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsAction
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsChoice
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsContent
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsRowIcons
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsThreshold
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsToggle
import org.skepsun.kototoro.core.ui.settings.PlaybackSettingsUiState
import org.skepsun.kototoro.core.ui.settings.PreferenceChoice
import org.skepsun.kototoro.list.domain.VIDEO_WATCHED_THRESHOLD_RANGE

/** Android observes/persists preferences; the page and its choice editors are shared with desktop. */
@Composable
fun PlaybackSettingsScreen(
    settings: AppSettings,
    onAiSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background by settings.observeAsState(AppSettings.KEY_VIDEO_BACKGROUND) { videoBackground }
    val decoderMode by settings.observeAsState(AppSettings.KEY_VIDEO_DECODER_MODE) { videoDecoderMode }
    val controlsAlpha by settings.observeAsState(AppSettings.KEY_VIDEO_CONTROLS_ALPHA) { videoControlsAlpha }
    val gradientAlpha by settings.observeAsState(AppSettings.KEY_VIDEO_GRADIENT_ALPHA) { videoGradientAlpha }
    val glassControls by settings.observeAsState(AppSettings.KEY_VIDEO_GLASS_CONTROLS) { isVideoGlassControlsEnabled }
    val orientation by settings.observeAsState(AppSettings.KEY_VIDEO_ORIENTATION) { videoOrientation }
    val watchedThreshold by settings.observeAsState(AppSettings.KEY_VIDEO_WATCHED_THRESHOLD) { videoWatchedThreshold }
    val streamingQuality by settings.observeAsState(AppSettings.KEY_VIDEO_STREAMING_QUALITY) { videoStreamingQuality }

    // The array order matches ReaderBackground/VideoDecoderMode/VideoOrientation; the values stay the persisted enum names.
    val backgroundOptions = stringArrayResource(R.array.video_backgrounds).mapIndexed { index, label ->
        PreferenceChoice(ReaderBackground.entries[index].name, label)
    }
    val decoderOptions = stringArrayResource(R.array.video_decoder_modes).mapIndexed { index, label ->
        PreferenceChoice(VideoDecoderMode.entries[index].name, label)
    }
    val orientationOptions = stringArrayResource(R.array.video_orientations).mapIndexed { index, label ->
        PreferenceChoice(VideoOrientation.entries[index].name, label)
    }
    val sourceDefault = stringResource(R.string.video_streaming_quality_default)
    val qualityOptions = STREAMING_QUALITY_CHOICES.map { height ->
        PreferenceChoice(height.toString(), if (height == 0) sourceDefault else "${height}p")
    }

    PlaybackSettingsContent(
        state = PlaybackSettingsUiState(
            background = background.name,
            decoderMode = decoderMode.name,
            controlsAlpha = (controlsAlpha * 100f).toInt(),
            gradientAlpha = (gradientAlpha * 100f).toInt(),
        ),
        backgroundOptions = backgroundOptions,
        decoderOptions = decoderOptions,
        onBackgroundChange = { settings.videoBackground = ReaderBackground.valueOf(it) },
        onDecoderChange = { settings.videoDecoderMode = VideoDecoderMode.valueOf(it) },
        onControlsAlphaChange = { settings.videoControlsAlpha = it / 100f },
        onGradientAlphaChange = { settings.videoGradientAlpha = it / 100f },
        modifier = modifier.fillMaxSize()
            .padding(top = settingsContentTopInset())
            .padding(horizontal = SettingsContentHorizontalPadding, vertical = 20.dp),
        enabled = true,
        icons = PlaybackSettingsRowIcons(
            background = painterResource(R.drawable.ic_images),
            decoderMode = painterResource(R.drawable.ic_services),
            controlsAlpha = painterResource(R.drawable.ic_eye),
            gradientAlpha = painterResource(R.drawable.ic_bar_chart),
            aiSettings = painterResource(R.drawable.ic_auto_fix),
            orientation = painterResource(R.drawable.ic_screen_rotation),
            watchedThreshold = painterResource(R.drawable.ic_eye_check),
            glassControls = painterResource(R.drawable.ic_images),
            streamingQuality = painterResource(R.drawable.ic_content_video),
        ),
        glassControls = PlaybackSettingsToggle(
            title = stringResource(R.string.video_glass_controls),
            summary = stringResource(R.string.video_glass_controls_summary),
            checked = glassControls,
            onChange = { settings.isVideoGlassControlsEnabled = it },
        ),
        aiSettings = PlaybackSettingsAction(
            title = stringResource(R.string.ai_settings),
            summary = stringResource(R.string.ai_settings_entry_summary),
            onClick = onAiSettingsClick,
        ),
        orientation = PlaybackSettingsChoice(
            title = stringResource(R.string.video_orientation),
            selected = orientation.name,
            options = orientationOptions,
            onSelect = { settings.videoOrientation = VideoOrientation.valueOf(it) },
        ),
        streamingQuality = PlaybackSettingsChoice(
            title = stringResource(R.string.video_streaming_quality),
            selected = streamingQuality.toString(),
            options = qualityOptions,
            onSelect = { settings.videoStreamingQuality = it.toInt() },
        ),
        watchedThreshold = PlaybackSettingsThreshold(
            value = watchedThreshold,
            range = VIDEO_WATCHED_THRESHOLD_RANGE,
            onChange = { settings.videoWatchedThreshold = it },
        ),
        renderDialog = { AndroidPreferenceDialog(it) },
    )
}
