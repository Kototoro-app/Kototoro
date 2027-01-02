package org.skepsun.kototoro.video.ui.companion

import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.rememberUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvGamepadConfirm
import org.skepsun.kototoro.core.ui.applyKototoroActivityTheme
import org.skepsun.kototoro.core.ui.configureKototoroEdgeToEdge
import org.skepsun.kototoro.core.ui.theme.KototoroTheme

/** A separate local display/task. It must never create a media engine or persist reading state. */
class VideoCompanionActivity : AppCompatActivity() {
    private var session: VideoCompanionSession? = null
    private var displayListener: DisplayManager.DisplayListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val settings = AppSettings(applicationContext)
        applyKototoroActivityTheme(settings)
        super.onCreate(savedInstanceState)
        configureKototoroEdgeToEdge()
        // Android can recreate a removed-display Activity on the default display.
        // Reject that launch, but revoke its exact capability only if its destination is gone.
        if (revokeMissingDestination()) {
            finish()
            return
        }
        val attached = VideoCompanionSessions.find(intent.getStringExtra(EXTRA_TOKEN), currentDisplayId())
        if (attached == null) {
            finish()
            return
        }
        session = attached
        observeDestinationRemoval(attached.displayId)
        // Even normal sessions might render a private title. No task snapshot or screen recording.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        lifecycleScope.launch {
            attached.state.collect { if (it == null) finish() }
        }
        setContent {
            // Resolve using this Activity's actual display, including the user's explicit
            // Standard/TV override. Do not infer TV from the mere existence of a companion.
            val presentation = rememberUiPresentationConfig(settings)
            CompositionLocalProvider(LocalUiPresentationConfig provides presentation) {
                KototoroTheme {
                    val snapshot by attached.state.collectAsState()
                    Surface(modifier = Modifier.fillMaxSize()) {
                        snapshot?.let { VideoCompanionContent(it, attached::dispatch, ::finish) }
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayId(): Int =
        if (android.os.Build.VERSION.SDK_INT >= 30) display?.displayId ?: -1 else windowManager.defaultDisplay.displayId

    private fun revokeMissingDestination(): Boolean {
        val manager = getSystemService(DisplayManager::class.java) ?: return false
        return VideoCompanionSessions.revokeUnavailableDestination(intent.getStringExtra(EXTRA_TOKEN)) { id ->
            // A missing service or failed query is not evidence of removal. The normal owner
            // topology observer remains independent of this companion-side safety check.
            runCatching { manager.getDisplay(id)?.isValid != true }.getOrDefault(false)
        }
    }

    private fun observeDestinationRemoval(expectedDisplayId: Int) {
        val manager = getSystemService(DisplayManager::class.java) ?: return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) {
                if (displayId == expectedDisplayId && revokeMissingDestination()) finish()
            }
        }
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        displayListener = listener
    }

    private fun releaseAttachedSession() {
        val attached = session ?: return
        val actual = currentDisplayId()
        // A window relocated to a different, still-available display has no authority there.
        // Do not revoke the capability of a correctly placed Activity solely on that mismatch.
        if (actual < 0 || actual == attached.displayId) VideoCompanionSessions.release(attached)
        session = null
    }

    override fun onResume() {
        super.onResume()
        if (revokeMissingDestination() || session?.displayId != currentDisplayId()) {
            if (session?.displayId != currentDisplayId()) session = null
            finish()
        }
    }

    override fun onStop() {
        // Configuration recreation on a valid display is safe; disappearing displays are not.
        val removed = revokeMissingDestination()
        if (removed || !isChangingConfigurations) {
            releaseAttachedSession()
            finish()
        }
        super.onStop()
    }

    override fun onDestroy() {
        displayListener?.let { getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(it) }
        displayListener = null
        revokeMissingDestination()
        if (isFinishing) releaseAttachedSession()
        session = null
        super.onDestroy()
    }

    companion object {
        internal const val EXTRA_TOKEN = "video-companion-token"
    }
}

@Composable
private fun VideoCompanionContent(
    state: VideoCompanionSnapshot,
    dispatch: (VideoCompanionCommand) -> Boolean,
    close: () -> Unit,
) {
    var streams by remember { mutableStateOf(false) }
    var scrub by remember(state.revision) { mutableStateOf<Float?>(null) }
    val enabled = !state.locked && !state.loading
    val selectedEpisode = state.episodes.indexOfFirst { it.id == state.episodeId }
    val duration = state.durationMs.coerceAtLeast(1L).toFloat()
    val isTv = LocalUiPresentationConfig.current.isTv
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val playbackFocusRequester = remember { FocusRequester() }
    var initialFocusDone by remember { mutableStateOf(false) }
    var groupHasFocus by remember { mutableStateOf(false) }
    val focusGroupModifier = if (isTv) {
        Modifier.onFocusChanged {
            groupHasFocus = it.hasFocus
            if (it.hasFocus) initialFocusDone = true
        }.focusGroup()
    } else Modifier
    LaunchedEffect(isTv, windowFocused, enabled) {
        if (!isTv || !windowFocused || !enabled || initialFocusDone || groupHasFocus) return@LaunchedEffect
        // Let the actual secondary window place its focus target. If focus is already
        // anywhere in the pane, leave it there; never re-home it on progress or title updates.
        repeat(8) {
            withFrameNanos { }
            if (initialFocusDone || groupHasFocus) return@LaunchedEffect
            runCatching { playbackFocusRequester.requestFocus() }
        }
    }
    val buttonShape = ButtonDefaults.shape
    val filledFocusColor = MaterialTheme.colorScheme.onPrimary
    val previousEnabled = enabled && selectedEpisode > 0
    val nextEnabled = enabled && selectedEpisode >= 0 && selectedEpisode < state.episodes.lastIndex
    val previous: () -> Unit = {
        state.episodes.getOrNull(selectedEpisode - 1)?.let {
            dispatch(VideoCompanionCommand.Episode(state.revision, it.id))
        }
    }
    val next: () -> Unit = {
        state.episodes.getOrNull(selectedEpisode + 1)?.let {
            dispatch(VideoCompanionCommand.Episode(state.revision, it.id))
        }
    }
    val toggle: () -> Unit = { dispatch(VideoCompanionCommand.TogglePlayback(state.revision)) }
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).then(focusGroupModifier),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(state.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            TvTextButton(onClick = close, modifier = Modifier.tvGamepadConfirm(true, close)) {
                Text(stringResource(R.string.close))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatCompanionTime((scrub ?: state.positionMs.toFloat()).toLong()))
            Slider(
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).tvFocusable(
                    enabled = enabled && state.durationMs > 0L,
                    shape = RoundedCornerShape(8.dp),
                    addFocusTarget = false,
                ),
                value = (scrub ?: state.positionMs.toFloat()).coerceIn(0f, duration),
                onValueChange = { scrub = it },
                onValueChangeFinished = {
                    scrub?.let { dispatch(VideoCompanionCommand.Seek(state.revision, it.toLong().coerceIn(0, state.durationMs))) }
                    scrub = null
                },
                valueRange = 0f..duration,
                enabled = enabled && state.durationMs > 0L,
            )
            Text(formatCompanionTime(state.durationMs))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = previous,
                modifier = Modifier.weight(1f)
                    .tvFocusable(previousEnabled, buttonShape, addFocusTarget = false, ringColor = filledFocusColor)
                    .tvGamepadConfirm(previousEnabled, previous),
                enabled = previousEnabled,
                shape = buttonShape,
            ) {
                Text(stringResource(R.string.reader_a11y_previous_chapter))
            }
            Button(
                onClick = toggle,
                modifier = Modifier.weight(1f)
                    .then(if (isTv) Modifier.focusRequester(playbackFocusRequester) else Modifier)
                    .tvFocusable(enabled, buttonShape, addFocusTarget = false, ringColor = filledFocusColor)
                    .tvGamepadConfirm(enabled, toggle),
                enabled = enabled,
                shape = buttonShape,
            ) {
                Text(stringResource(if (state.playing) R.string.video_pause else R.string.video_play))
            }
            Button(
                onClick = next,
                modifier = Modifier.weight(1f)
                    .tvFocusable(nextEnabled, buttonShape, addFocusTarget = false, ringColor = filledFocusColor)
                    .tvGamepadConfirm(nextEnabled, next),
                enabled = nextEnabled,
                shape = buttonShape,
            ) {
                Text(stringResource(R.string.reader_a11y_next_chapter))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompanionChoiceChip(selected = !streams, onClick = { streams = false }, label = stringResource(R.string.chapters))
            CompanionChoiceChip(selected = streams, onClick = { streams = true }, label = stringResource(R.string.video_quality))
            Spacer(Modifier.weight(1f))
            if (state.locked) Text(stringResource(R.string.video_screen_lock))
        }
        LazyColumn(Modifier.weight(1f)) {
            if (streams) {
                itemsIndexed(state.streams) { index, title ->
                    CompanionChoiceChip(
                        modifier = Modifier.fillMaxWidth(),
                        selected = index == state.streamIndex,
                        enabled = enabled,
                        onClick = { dispatch(VideoCompanionCommand.Stream(state.revision, index)) },
                        label = title,
                    )
                }
            } else {
                itemsIndexed(state.episodes) { _, episode ->
                    CompanionChoiceChip(
                        modifier = Modifier.fillMaxWidth(),
                        selected = episode.id == state.episodeId,
                        enabled = enabled,
                        onClick = { dispatch(VideoCompanionCommand.Episode(state.revision, episode.id)) },
                        label = episode.label,
                    )
                }
            }
        }
    }
}

/** Keep the existing compact Material3 chip and add only the shared TV affordances. */
@Composable
private fun CompanionChoiceChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = FilterChipDefaults.shape
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier.tvFocusable(enabled, shape, addFocusTarget = false).tvGamepadConfirm(enabled, onClick),
        enabled = enabled,
        shape = shape,
        label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    )
}

private fun formatCompanionTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / 1000L
    return java.lang.String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
