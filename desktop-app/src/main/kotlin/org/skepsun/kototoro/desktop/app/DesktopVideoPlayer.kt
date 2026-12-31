package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sun.jna.Native
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderException
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderFailure
import org.skepsun.kototoro.core.net.subtitle.shiftSubtitleAsset
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.video.ui.compose.OnlineSubtitleEncodingPanel
import org.skepsun.kototoro.video.ui.compose.OnlineSubtitleTimingPanel
import org.skepsun.kototoro.video.ui.compose.subtitleProviderDisplayName
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.desktop.player.MpvEnhancement
import org.skepsun.kototoro.desktop.player.MpvEnhancementMode
import org.skepsun.kototoro.desktop.player.MpvInput
import org.skepsun.kototoro.desktop.player.MpvLocator
import org.skepsun.kototoro.desktop.player.MpvShaderLibrary
import org.skepsun.kototoro.desktop.player.MpvPlayer
import org.skepsun.kototoro.desktop.player.MpvState
import org.skepsun.kototoro.video.ui.compose.VideoPlayerMoreSection
import org.skepsun.kototoro.video.ui.compose.VideoSeekFeedback
import org.skepsun.kototoro.video.ui.compose.VideoPlayerAction
import org.skepsun.kototoro.video.ui.compose.VideoPlayerBottomControls
import org.skepsun.kototoro.video.ui.compose.VideoPlayerControlState
import org.skepsun.kototoro.video.ui.compose.VideoPlayerIcons
import org.skepsun.kototoro.video.ui.compose.VideoPlayerTopControls
import org.skepsun.kototoro.video.ui.compose.VideoSeekFeedbackState
import org.skepsun.kototoro.video.ui.compose.formatPlaybackTime
import org.skepsun.kototoro.video.ui.compose.videoSeekFeedbackState
import java.awt.Canvas
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.roundToInt

private val PlayerBackground = Color(0xFF0E1116)
private val PlayerPanel = Color(0xFF171B22)
private val PlayerText = Color(0xFFE8EBF0)
private val PlayerMuted = Color(0xFF9AA3B2)
private val Speeds = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)

/**
 * Android's `video_background`: the colour around the video, behind the letterbox bars and the panels. Android's default
 * resolves to the theme background, which is what [PlayerBackground] is on this always-dark player.
 */
@Composable
private fun rememberVideoBackdrop(state: DesktopAppState): Color {
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val appDark = when (state.appearance) {
        DesktopAppearance.LIGHT -> false
        DesktopAppearance.DARK -> true
        else -> systemDark
    }
    val background = state.videoSettings.background
    return remember(background, appDark) {
        if (background == DesktopReaderBackground.DEFAULT) PlayerBackground else background.color(appDark)
    }
}

/** A heavyweight canvas whose native window mpv renders into; [onWindow] gets the handle each time one exists. */
private class VideoCanvas(private val onWindow: (Long?) -> Unit) : Canvas() {
    init { background = java.awt.Color.BLACK }
    override fun addNotify() {
        super.addNotify()
        onWindow(Native.getComponentID(this))
    }
    override fun removeNotify() {
        onWindow(null)
        super.removeNotify()
    }
}

/** A lightweight AWT surface for libmpv render API frames; no Cocoa window pointer escapes into mpv. */
private class MacVideoPanel : javax.swing.JPanel() {
    @Volatile var frame: java.awt.image.BufferedImage? = null
    init { background = java.awt.Color.BLACK }
    override fun paintComponent(graphics: java.awt.Graphics) {
        super.paintComponent(graphics)
        frame?.let { graphics.drawImage(it, 0, 0, width, height, null) }
    }
}

private fun createVideoPlayer(library: Path, window: Long?, decoderMode: DesktopVideoDecoderMode,
    managedStream: Boolean): MpvPlayer {
    // Support aid: -Dkototoro.mpv.log=<file> keeps mpv's own verbose log.
    val diagnostics = System.getProperty("kototoro.mpv.log")?.takeIf(String::isNotBlank)
        ?.let { mapOf("log-file" to it, "msg-level" to "all=v") }.orEmpty()
    // and -Dkototoro.mpv.options=key=value;key=value adds mpv options (support / troubleshooting).
    val extra = System.getProperty("kototoro.mpv.options").orEmpty().split(';').filter { '=' in it }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
    // The playback preference chooses the decoder; an operator-supplied option still wins over it.
    val decoder = decoderMode.mpvOptions
    return MpvPlayer(library, window, diagnostics + decoder + extra + desktopManagedMpvOptions(managedStream),
        renderMode = MpvLocator.defaultRenderMode)
}

/**
 * The episode player: mpv draws into a native window inside the Compose layout, everything else is Compose. Native
 * calls that can wait on the window thread (creating and destroying the player) never run on the UI thread.
 */
@Composable
internal fun DesktopVideoPlayer(controller: DesktopController, state: DesktopAppState, closing: Boolean,
    fullscreen: Boolean = false, onToggleFullscreen: (() -> Unit)? = null) {
    val video = state.video ?: return
    val dataRoot = controller.session.storage.paths.root
    var library by remember { mutableStateOf(MpvLocator.find(dataRoot)) }
    val back: () -> Unit = {
        if (fullscreen) onToggleFullscreen?.invoke()
        controller.backToDetails()
    }
    Column(Modifier.fillMaxSize().background(rememberVideoBackdrop(state)).testTag("video-player")) {
        val found = library
        if (found == null || !MpvLocator.supportsEmbeddedPlayback) {
            MissingLibrary(video, state, dataRoot, onRetry = { library = MpvLocator.find(dataRoot) }, onBack = back)
        } else {
            // One native owner per proxy token. A direct stream uses the normal reusable window.
            key(video.stream.playbackLeaseId) {
                PlayerContent(controller, state, video, found, closing, fullscreen, onToggleFullscreen, back)
            }
        }
    }
}

@Composable
private fun PlayerContent(controller: DesktopController, state: DesktopAppState, video: DesktopVideo, library: Path,
    closing: Boolean, fullscreen: Boolean, onToggleFullscreen: (() -> Unit)?, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var windowResource by remember { mutableStateOf<DesktopPlaybackResource<MpvPlayer>?>(null) }
    val player = windowResource?.value
    fun openPlayer(window: Long?) = controller.session.playbackResources.create(
        controller.session.acquirePlaybackLease(video.stream),
    ) { createVideoPlayer(library, window, state.videoSettings.decoderMode, video.stream.playbackLeaseId != null) }
    var failure by remember { mutableStateOf<String?>(null) }
    // Where playback was when the native window went away, so a new window continues from there.
    var resumeAt by remember { mutableStateOf<Double?>(null) }
    val idle = remember { MutableStateFlow(MpvState()) }
    var canvasActive by remember { mutableStateOf(false) }
    val canvasGeneration = remember { java.util.concurrent.atomic.AtomicLong() }
    val canvas = remember {
        val onWindow: (Long?) -> Unit = { window ->
            val generation = canvasGeneration.incrementAndGet()
            canvasActive = window != null
            val previous = windowResource
            windowResource = null
            if (previous != null) {
                resumeAt = previous.value.state.value.position
                Thread({ runCatching { previous.close() } }, "mpv-close").start()
            }
            if (window != null) scope.launch(Dispatchers.IO) {
                try {
                    val created = openPlayer(window)
                    var accepted = false
                    try {
                        javax.swing.SwingUtilities.invokeAndWait {
                            if (canvasActive && canvasGeneration.get() == generation) {
                                windowResource = created
                                accepted = true
                            }
                        }
                    } finally { if (!accepted) created.close() }
                } catch (error: Throwable) {
                    failure = desktopText("video.playerStartFailed", error.message ?: error.javaClass.simpleName)
                }
            }
        }
        if (MpvLocator.usesRenderApi) MacVideoPanel() else VideoCanvas(onWindow)
    }
    LaunchedEffect(library) {
        if (!MpvLocator.usesRenderApi) return@LaunchedEffect
        var acquired: DesktopPlaybackResource<MpvPlayer>? = null
        try {
            withContext(Dispatchers.IO) { acquired = openPlayer(null) }
            windowResource = acquired
            kotlinx.coroutines.awaitCancellation()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = desktopText("video.playerStartFailed", error.message ?: error.javaClass.simpleName)
        } finally {
            windowResource = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { acquired?.close() }
        }
    }
    LaunchedEffect(player) {
        val current = player ?: return@LaunchedEffect
        val surface = canvas as? MacVideoPanel ?: return@LaunchedEffect
        try {
            while (true) {
                val surfaceWidth = surface.width.coerceAtLeast(1)
                val surfaceHeight = surface.height.coerceAtLeast(1)
                val scale = minOf(1.0, 1920.0 / surfaceWidth, 1080.0 / surfaceHeight)
                val width = (surfaceWidth * scale).toInt().coerceAtLeast(1)
                val height = (surfaceHeight * scale).toInt().coerceAtLeast(1)
                val image = withContext(Dispatchers.IO) { current.renderFrame(width, height) }
                surface.frame = image
                surface.repaint()
                delay(33)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = desktopText("video.playerStartFailed", error.message ?: error.javaClass.simpleName)
        } finally { surface.frame = null }
    }
    DisposableEffect(Unit) {
        onDispose {
            canvasActive = false
            canvasGeneration.incrementAndGet()
            val current = windowResource
            windowResource = null
            if (!MpvLocator.usesRenderApi && current != null) {
                Thread({ runCatching { current.close() } }, "mpv-close").start()
            }
        }
    }
    val mpv by (player?.state ?: idle).collectAsState()
    val title = listOfNotNull(state.content?.title, video.chapter.title).joinToString(" · ")
    // A decoder change applies to a running player where libmpv allows it; a new window picks it up regardless.
    LaunchedEffect(player, state.videoSettings.decoderMode) {
        val current = player ?: return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { current.setProperty("hwdec", state.videoSettings.decoderMode.mpvOptions.getValue("hwdec")) } }
    }
    LaunchedEffect(player, video.generation) {
        val current = player ?: return@LaunchedEffect
        val start = resumeAt ?: video.startSeconds
        resumeAt = null
        withContext(Dispatchers.IO) {
            runCatching { current.load(video.stream.toMpvStream(start, title), token = video.generation) }
                .onFailure { failure = desktopText("video.openFailed", it.message ?: it.javaClass.simpleName) }
        }
    }
    // Enhancement shaders follow the saved choice, for every stream this window plays.
    val shaders = remember { MpvShaderLibrary(controller.session.storage.paths.root.resolve("cache/mpv-shaders")) }
    var enhancementError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(player, state.videoEnhancement) {
        val current = player ?: return@LaunchedEffect
        enhancementError = withContext(Dispatchers.IO) {
            runCatching { current.setShaders(shaders.files(state.videoEnhancement)) }.exceptionOrNull()
                ?.let { desktopText("video.enhancementUnavailable", it.message ?: it.javaClass.simpleName) }
        }
    }
    LaunchedEffect(mpv.position.toInt(), mpv.duration.toInt(), mpv.loaded) {
        if (mpv.loaded && mpv.duration > 0) controller.videoProgress(video.chapter.id, mpv.position, mpv.duration)
    }
    val hasPrevious = state.adjacentChapter(false) != null
    val hasNext = state.adjacentChapter(true) != null
    // A finished episode continues with the next one, as on Android.
    LaunchedEffect(mpv.ended) {
        if (mpv.ended && mpv.loaded && hasNext && !closing) controller.changeVideoEpisode(true)
    }
    var episodesOpen by remember { mutableStateOf(false) }
    var castOpen by remember { mutableStateOf(false) }
    var castAnchor by remember { mutableStateOf(Rect.Zero) }
    val castMenu = remember { PlayerMenuToggle() }
    // While a renderer plays, this window stays paused; when the cast ends it continues from the renderer's position.
    LaunchedEffect(player, state.cast) { if (state.cast != null) player?.let { p -> withContext(Dispatchers.IO) { runCatching { p.setPaused(true) } } } }
    LaunchedEffect(player, state.castEndedAt) {
        val (generation, position) = state.castEndedAt ?: return@LaunchedEffect
        if (generation != video.generation) return@LaunchedEffect
        player?.let { p -> withContext(Dispatchers.IO) { runCatching { p.seek(position); p.setPaused(false) } } }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(video.chapter.id) { focus.requestFocus() }
    fun control(block: (MpvPlayer) -> Unit) {
        val current = player ?: return
        scope.launch(Dispatchers.IO) { runCatching { block(current) } }
    }
    // The seeking bubble of Android's player; a fixed jump seeks and reports itself, a longer one replaces the last.
    var seekFeedback by remember { mutableStateOf<VideoSeekFeedbackState?>(null) }
    // The playback-info dialog's rows; null while it is closed. Filled from mpv when it is opened, because mpv only
    // knows the codec of the file it has actually loaded.
    var diagnostics by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var seekFeedbackJob by remember { mutableStateOf<Job?>(null) }
    val jump: (Double) -> Unit = { offset ->
        desktopSeekFeedback(mpv.position, mpv.duration, offset)?.let { feedback ->
            control { it.seek(offset, relative = true) }
            seekFeedback = feedback
            seekFeedbackJob?.cancel()
            seekFeedbackJob = scope.launch { delay(1000); seekFeedback = null }
        }
    }
    // Android's player chrome: over the picture, shown by moving or clicking on it, gone after a while of playing.
    var chromeShown by remember { mutableStateOf(true) }
    var activity by remember { mutableStateOf(0) }
    var chromeHovered by remember { mutableStateOf(false) }
    val wake = { chromeShown = true; activity++ }
    // Windows reports a "move" to whatever window comes under a still pointer, as when the chrome hides; only a pointer
    // that really moved shows it again.
    val lastPointer = remember { arrayOfNulls<java.awt.Point>(1) }
    val pointerMoved = { at: java.awt.Point? ->
        if (at != null && at != lastPointer[0]) {
            val first = lastPointer[0] == null
            lastPointer[0] = at
            if (!first) wake()
        }
    }
    LaunchedEffect(chromeShown, activity, mpv.paused, mpv.loaded, chromeHovered, openPlayerMenus.value, episodesOpen,
        castOpen, state.cast) {
        if (chromeShown && mpv.loaded && !mpv.paused && !chromeHovered && openPlayerMenus.value == 0 && !episodesOpen &&
            !castOpen && state.cast == null) {
            delay(ChromeTimeoutMillis)
            chromeShown = false
        }
    }
    // A hidden window never reports the pointer leaving it.
    LaunchedEffect(chromeShown) { if (!chromeShown) chromeHovered = false }
    val toggleFullscreen: () -> Unit = { onToggleFullscreen?.invoke(); focus.requestFocus() }
    // mpv's window takes the mouse over the picture and reports it (MpvPlayer.input); the macOS panel is plain Swing.
    // One click shows or hides the chrome, a double click toggles fullscreen, the wheel sets the volume.
    LaunchedEffect(player) {
        val current = player ?: return@LaunchedEffect
        var pendingClick: Job? = null
        current.input.collect { input ->
            when (input) {
                MpvInput.MOVE -> pointerMoved(java.awt.MouseInfo.getPointerInfo()?.location)
                MpvInput.CLICK -> if (pendingClick?.isActive == true) pendingClick?.cancel() else {
                    pendingClick = launch {
                        delay(DoubleClickMillis)
                        if (chromeShown) chromeShown = false else wake()
                    }
                }
                MpvInput.DOUBLE_CLICK -> { pendingClick?.cancel(); toggleFullscreen() }
                MpvInput.WHEEL_UP -> { control { it.setVolume(mpv.volume + 5) }; wake() }
                MpvInput.WHEEL_DOWN -> { control { it.setVolume(mpv.volume - 5) }; wake() }
            }
            if (input != MpvInput.MOVE) focus.requestFocus()
        }
    }
    DisposableEffect(canvas) {
        val listener = object : java.awt.event.MouseAdapter() {
            override fun mouseMoved(event: java.awt.event.MouseEvent) { pointerMoved(event.locationOnScreen) }
            override fun mouseClicked(event: java.awt.event.MouseEvent) {
                if (event.clickCount >= 2) toggleFullscreen() else if (chromeShown) chromeShown = false else wake()
            }
        }
        canvas.addMouseListener(listener)
        canvas.addMouseMotionListener(listener)
        onDispose { canvas.removeMouseListener(listener); canvas.removeMouseMotionListener(listener) }
    }
    Box(Modifier.fillMaxSize().focusRequester(focus).focusable().onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed) return@onPreviewKeyEvent false
        wake()
        when (event.key) {
            Key.Spacebar, Key.K -> { control { it.togglePause() }; true }
            Key.DirectionLeft, Key.J -> { jump(if (event.isShiftPressed) -30.0 else -5.0); true }
            Key.DirectionRight, Key.L -> { jump(if (event.isShiftPressed) 30.0 else 5.0); true }
            Key.DirectionUp -> { control { it.setVolume(mpv.volume + 5) }; true }
            Key.DirectionDown -> { control { it.setVolume(mpv.volume - 5) }; true }
            Key.M -> { control { it.setMuted(!mpv.muted) }; true }
            Key.N -> { if (hasNext) controller.changeVideoEpisode(true); true }
            Key.F, Key.F11 -> { toggleFullscreen(); true }
            Key.Escape -> {
                when {
                    fullscreen -> toggleFullscreen()
                    episodesOpen -> episodesOpen = false
                    else -> back()
                }
                true
            }
            else -> false
        }
    }) {
        Row(Modifier.fillMaxSize()) {
            val backdrop = rememberVideoBackdrop(state)
            Box(Modifier.weight(1f).fillMaxHeight().background(backdrop)) {
                SwingPanel(background = backdrop, factory = { canvas }, modifier = Modifier.fillMaxSize().testTag("video-surface"))
            }
            if (episodesOpen) EpisodeList(controller, state, video, Modifier.width(300.dp).fillMaxHeight())
        }
    }
    val hover = { inside: Boolean -> chromeHovered = inside; if (inside) wake() }
    // Android's player chrome (core-ui VideoPlayerTopControls/VideoPlayerBottomControls) in the two windows over the
    // picture; the desktop adds its cast button, ten-second jumps, enhancement and volume through the slots.
    val enabled = !closing && player != null
    var menu by remember(player, video.generation, state.content?.id) { mutableStateOf<Pair<PlayerMenu, Rect>?>(null) }
    val subtitleCache = remember(player) { DesktopSubtitleCache(controller.session.storage.paths.root) }
    DisposableEffect(subtitleCache) { onDispose { subtitleCache.close() } }
    val subtitleTimingStore = remember { DesktopSubtitleTimingStore(controller.session.storage.paths.root) }
    val timedSubtitles = remember(player, video.generation) { mutableStateMapOf<Int, DesktopTimedSubtitle>() }
    val subtitleLoadGate = remember(player, video.generation) { Mutex() }
    var pendingSubtitleEncoding by remember(player, video.generation) { mutableStateOf<SubtitleAsset?>(null) }
    var subtitleEncodingMessage by remember(player, video.generation) { mutableStateOf<String?>(null) }
    var subtitleEncodingBusy by remember(player, video.generation) { mutableStateOf(false) }
    var subtitleImportJob by remember(player, video.generation) { mutableStateOf<Job?>(null) }
    DisposableEffect(player, video.generation) {
        onDispose { subtitleImportJob?.cancel() }
    }
    LaunchedEffect(menu?.first) {
        if (menu?.first != PlayerMenu.SUBTITLE_ENCODING && pendingSubtitleEncoding != null) {
            pendingSubtitleEncoding = null
            subtitleImportJob?.cancel()
        }
    }
    var subtitleTimingBusy by remember(player, video.generation) { mutableStateOf(false) }
    val latestClosing by rememberUpdatedState(closing)
    fun isCurrentSubtitleMedia(): Boolean {
        val now = controller.state.value
        return !latestClosing && player != null && windowResource?.value === player &&
            now.screen == DesktopScreen.VIDEO && now.content?.id == state.content?.id &&
            now.content?.source?.name == state.content?.source?.name &&
            now.video?.generation == video.generation && now.video?.chapter?.id == video.chapter.id
    }
    suspend fun loadLocalSubtitle(asset: DesktopValidatedSubtitle, label: String, language: String?): Boolean =
        subtitleLoadGate.withLock {
            if (!isCurrentSubtitleMedia()) return@withLock false
            // Normalized playback and exact original are both retained only for the loaded generation.
            if (timedSubtitles.values.sumOf { it.asset.retainedBytes } + asset.retainedBytes > 64L * 1024 * 1024) {
                return@withLock false
            }
            val key = desktopSubtitleOffsetKey(state.content?.id, state.content?.source?.name, video.chapter.id,
                video.chapter.source.name, video.stream.id, video.stream.source.name, video.selected, video.stream.url,
                asset, state.savesProgress && controller.state.value.savesProgress)
            val (file, offset) = withContext(Dispatchers.IO) {
                val savedOffset = subtitleTimingStore.read(key.takeIf { controller.state.value.savesProgress })
                subtitleCache.fileFor(asset.normalized) to asset.checkedRestoreOffset(savedOffset)
            }
            kotlin.coroutines.coroutineContext.ensureActive()
            if (!isCurrentSubtitleMedia()) return@withLock false
            val trackId = withContext(Dispatchers.IO) {
                ensureActive()
                if (!isCurrentSubtitleMedia()) return@withContext null
                player?.addLocalSubtitleTrack(file, video.generation, label, language,
                    if (controller.state.value.savesProgress) offset else 0L)
            } ?: return@withLock false
            if (!isCurrentSubtitleMedia()) return@withLock false
            timedSubtitles[trackId] = DesktopTimedSubtitle(asset, key)
            true
        }
    var subtitleNotice by remember(player, video.generation) { mutableStateOf<String?>(null) }

    fun adjustSubtitleTiming(trackId: Int, track: DesktopTimedSubtitle, delta: Long?) {
        if (subtitleTimingBusy || !isCurrentSubtitleMedia()) return
        subtitleTimingBusy = true
        scope.launch {
            try {
                val actual = withContext(Dispatchers.IO) {
                    val newValue = player?.adjustSubtitleDelay(video.generation, trackId, delta, track.asset::validateOffset)
                    if (newValue != null && controller.state.value.savesProgress && state.savesProgress &&
                        isCurrentSubtitleMedia()
                    ) subtitleTimingStore.save(track.offsetKey, newValue)
                    newValue
                }
                if (actual == null && isCurrentSubtitleMedia()) subtitleNotice = AndroidStrings["video_subtitle_timing_failed"]
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrentSubtitleMedia()) subtitleNotice = AndroidStrings["video_subtitle_timing_failed"]
            } finally { subtitleTimingBusy = false }
        }
    }
    fun saveTimedSubtitle(track: DesktopTimedSubtitle, adjusted: Boolean, offsetMillis: Long) {
        if (subtitleTimingBusy || !isCurrentSubtitleMedia()) return
        subtitleTimingBusy = true
        scope.launch {
            try {
                val shifted = if (adjusted) withContext(Dispatchers.IO) {
                    shiftSubtitleAsset(track.asset.normalized, offsetMillis)
                } else null
                if (!isCurrentSubtitleMedia()) return@launch
                val suggested = if (adjusted) desktopAdjustedSubtitleName(track.asset.normalized, offsetMillis)
                    else track.asset.originalName
                val title = AndroidStrings[if (adjusted) "video_subtitle_save_adjusted" else "video_subtitle_save_original"]
                val file = DesktopFileDialogs.saveFile(title, suggested,
                    track.asset.originalName.substringAfterLast('.')) ?: return@launch
                ensureActive()
                if (!isCurrentSubtitleMedia()) return@launch
                withContext(Dispatchers.IO) {
                    if (shifted != null) exportDesktopSubtitle(shifted, file.toPath())
                    else track.asset.exportOriginal(file.toPath())
                }
                if (isCurrentSubtitleMedia()) subtitleNotice = AndroidStrings["video_subtitle_online_saved"]
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrentSubtitleMedia()) subtitleNotice = AndroidStrings["video_subtitle_online_save_failed"]
            } finally { subtitleTimingBusy = false }
        }
    }
    LaunchedEffect(subtitleNotice) {
        if (subtitleNotice != null) {
            delay(4500)
            subtitleNotice = null
        }
    }
    val menuToggle = remember { PlayerMenuToggle() }
    val controlState = VideoPlayerControlState(
        title = state.content?.title.orEmpty(),
        subtitle = video.chapter.title ?: desktopText("common.episodeTitle", video.chapter.number),
        positionMs = (mpv.position * 1000).toLong(), durationMs = (mpv.duration * 1000).toLong(),
        isPlaying = mpv.loaded && !mpv.paused, canSeek = enabled && mpv.duration > 0,
        hasPreviousChapter = enabled && hasPrevious, hasNextChapter = enabled && hasNext,
        playbackSpeedLabel = "${trimSpeed(mpv.speed)}x",
        qualityLabel = video.label(video.selected).takeIf { video.streams.size > 1 },
        supportsNotes = false, supportsIntroOutroMarkers = false, supportsScreenLock = false, supportsMore = true,
        supportsAspectRatio = false,
        showsRotation = false, isFullscreen = fullscreen,
        controlsAlpha = state.videoSettings.controlsOpacity.coerceAtLeast(.2f),
        scrimAlpha = state.videoSettings.gradientOpacity,
    )
    @Composable
    fun onAction(): (VideoPlayerAction) -> Unit {
        val anchor = rememberScreenAnchor(canvas)
        return { action ->
            fun open(kind: PlayerMenu, bounds: androidx.compose.ui.unit.IntRect) {
                if (menuToggle.mayOpen()) menu = kind to anchor(bounds)
            }
            when (action) {
                VideoPlayerAction.NavigateBack -> back()
                VideoPlayerAction.TogglePlayback -> control { it.togglePause() }
                is VideoPlayerAction.SeekTo -> control { it.seek(action.positionMs / 1000.0) }
                is VideoPlayerAction.SkipForward -> control { it.seek(action.deltaMs / 1000.0, relative = true) }
                VideoPlayerAction.PreviousChapter -> controller.changeVideoEpisode(false)
                VideoPlayerAction.NextChapter -> controller.changeVideoEpisode(true)
                is VideoPlayerAction.OpenChapterSelection -> episodesOpen = !episodesOpen
                is VideoPlayerAction.OpenSubtitles -> if (enabled) open(PlayerMenu.SUBTITLES, action.anchorBounds)
                is VideoPlayerAction.OpenAudioTracks -> if (mpv.audio.size > 1) open(PlayerMenu.AUDIO, action.anchorBounds)
                is VideoPlayerAction.OpenPlaybackSpeed -> open(PlayerMenu.SPEED, action.anchorBounds)
                is VideoPlayerAction.OpenQuality -> open(PlayerMenu.QUALITY, action.anchorBounds)
                is VideoPlayerAction.OpenMore -> open(PlayerMenu.MORE, action.anchorBounds)
                VideoPlayerAction.ToggleFullscreen -> toggleFullscreen()
                else -> Unit
            }
        }
    }
    PlayerOverlayWindow(canvas, chromeShown, PlayerOverlayPlacement.TOP, 64.dp, hover) {
        VideoPlayerTopControls(controlState, onAction(), modifier = Modifier.fillMaxSize()) {
            PlayerIcon(if (state.cast != null) VideoPlayerIcons.CastConnected else VideoPlayerIcons.Cast,
                if (state.cast != null) desktopText("video.casting") else desktopText("video.cast"),
                player != null && video.stream.playbackLeaseId == null,
                Modifier.screenAnchor(canvas) { castAnchor = it }.testTag("video-cast")) {
                if (castMenu.mayOpen()) castOpen = true
            }
        }
    }
    PlayerOverlayWindow(canvas, chromeShown, PlayerOverlayPlacement.BOTTOM, 176.dp, hover) {
        val active = state.cast
        if (active != null) {
            CastControls(active, onEnd = { controller.endCast() })
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            val status = failure ?: enhancementError ?: mpv.error ?: subtitleNotice ?: when {
                mpv.loading -> desktopText("video.loading")
                mpv.buffering -> desktopText("video.buffering")
                else -> null
            }
            status?.let {
                Text(it, color = if (failure != null || enhancementError != null || mpv.error != null) Color(0xFFFF8A80)
                    else PlayerMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp).testTag("video-status"))
            }
            VideoPlayerBottomControls(controlState, onAction(),
                leadingActions = {
                    PlayerIcon(VideoPlayerIcons.Replay10, "-10s", enabled, Modifier.testTag("video-rewind")) { jump(-10.0) }
                    PlayerIcon(VideoPlayerIcons.Forward10, "+10s", enabled, Modifier.testTag("video-forward")) { jump(10.0) }
                },
                trailingActions = {
                    var enhancementAnchor by remember { mutableStateOf(Rect.Zero) }
                    PlayerIcon(VideoPlayerIcons.AutoAwesome, desktopText("video.enhancement"), enabled,
                        Modifier.screenAnchor(canvas) { enhancementAnchor = it }.testTag("video-enhancement"),
                        active = state.videoEnhancement.mode != MpvEnhancementMode.OFF) {
                        if (menuToggle.mayOpen()) menu = PlayerMenu.ENHANCEMENT to enhancementAnchor
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PlayerIcon(if (mpv.muted) VideoPlayerIcons.VolumeOff else VideoPlayerIcons.VolumeUp,
                            if (mpv.muted) desktopText("video.unmute") else desktopText("video.mute"), enabled,
                            Modifier.testTag("video-mute")) { control { it.setMuted(!mpv.muted) } }
                        Slider(mpv.volume.toFloat(), { volume -> control { it.setVolume(volume.toInt()) } },
                            valueRange = 0f..130f, enabled = enabled, modifier = Modifier.width(110.dp).testTag("video-volume"))
                    }
                })
        }
    }
    menu?.let { (kind, anchor) ->
        val close = { menu = null; menuToggle.closed() }
        when (kind) {
            PlayerMenu.ENHANCEMENT -> EnhancementMenuWindow(canvas, anchor, state.videoEnhancement,
                { controller.setVideoEnhancement(it) }, close)
            PlayerMenu.MORE -> {
                // The control row loses its trailing buttons once the window is narrow; this menu is how those
                // functions stay reachable instead of being dropped.
                val capabilities = DesktopPlayerMoreCapabilities(
                    streamCount = video.streams.size,
                    audioTrackCount = mpv.audio.size,
                    subtitleTrackCount = mpv.subtitles.size,
                )
                val items = desktopPlayerMoreItems(capabilities)
                PlayerMenuWindow(canvas, anchor, 240.dp,
                    (items.size * PlayerMenuRowHeight.value + 12).coerceAtMost(420f).dp, close) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(items) { index, item ->
                            // The diagnostics section starts below a hairline, so reading it is a decision rather than
                            // something that happens because it sat in the same grid as the everyday actions.
                            if (index > 0 && desktopPlayerMoreSection(item) == VideoPlayerMoreSection.DIAGNOSTICS &&
                                desktopPlayerMoreSection(items[index - 1]) != VideoPlayerMoreSection.DIAGNOSTICS
                            ) {
                                HorizontalDivider(Modifier.padding(horizontal = 12.dp),
                                    color = PlayerText.copy(alpha = .18f))
                            }
                            PlayerMenuRow(desktopPlayerMoreLabel(item), false, desktopPlayerMoreTag(item)) {
                                close()
                                when (item) {
                                    DesktopPlayerMoreItem.ENHANCEMENT ->
                                        menu = PlayerMenu.ENHANCEMENT to anchor
                                    DesktopPlayerMoreItem.QUALITY ->
                                        if (video.streams.size > 1) menu = PlayerMenu.QUALITY to anchor
                                    // The row gives up the speed label before anything else, so the same control has to
                                    // be reachable from here once the window is narrow.
                                    DesktopPlayerMoreItem.SPEED -> menu = PlayerMenu.SPEED to anchor
                                    DesktopPlayerMoreItem.AUDIO ->
                                        if (mpv.audio.size > 1) menu = PlayerMenu.AUDIO to anchor
                                    DesktopPlayerMoreItem.SUBTITLES ->
                                        if (enabled) menu = PlayerMenu.SUBTITLES to anchor
                                    DesktopPlayerMoreItem.PLAYBACK_INFO -> {
                                        // Show the rows straight away with dashes, then fill them from mpv: the window
                                        // is a menu and would otherwise appear empty for a frame.
                                        diagnostics = desktopPlayerDiagnosticsRows(emptyMap())
                                        menu = PlayerMenu.DIAGNOSTICS to anchor
                                        control { player ->
                                            diagnostics = desktopPlayerDiagnosticsRows(
                                                DiagnosticsProperties
                                                    .mapNotNull { name -> player.property(name)?.let { name to it } }
                                                    .toMap(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            PlayerMenu.DIAGNOSTICS -> {
                val rows = diagnostics ?: desktopPlayerDiagnosticsRows(emptyMap())
                PlayerMenuWindow(canvas, anchor, 300.dp,
                    (rows.size * PlayerMenuRowHeight.value + 12).coerceAtMost(360f).dp, close) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        rows.forEach { (label, value) -> item { PlayerMenuInfoRow(label, value) } }
                    }
                }
            }
            PlayerMenu.SUBTITLES -> {
                PlayerMenuWindow(canvas, anchor, 300.dp,
                    ((mpv.subtitles.size + 4) * PlayerMenuRowHeight.value + 12).coerceAtMost(420f).dp, close) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            PlayerMenuRow(AndroidStrings["video_subtitle_online_search"], false, "video-subtitle-online-search") {
                                close()
                                menu = PlayerMenu.ONLINE_SUBTITLES to anchor
                            }
                        }
                        item {
                            PlayerMenuRow(AndroidStrings["video_subtitle_pick_local"], false, "video-subtitle-import-local") {
                                close()
                                subtitleImportJob?.cancel()
                                subtitleImportJob = scope.launch(start = CoroutineStart.LAZY) {
                                    try {
                                        val file = DesktopFileDialogs.openFile(AndroidStrings["video_subtitle_pick_local"],
                                            "srt", "vtt", "ass", "ssa") ?: return@launch
                                        if (!isCurrentSubtitleMedia()) return@launch
                                        val raw = withContext(Dispatchers.IO) { readDesktopLocalSubtitleRaw(file.toPath()) }
                                        if (!isCurrentSubtitleMedia()) return@launch
                                        val asset = try {
                                            withContext(Dispatchers.IO) { DesktopValidatedSubtitle.decode(raw) }
                                        } catch (error: SubtitleProviderException) {
                                            if (error.reason != SubtitleProviderFailure.ENCODING_REQUIRED) throw error
                                            if (isCurrentSubtitleMedia()) {
                                                pendingSubtitleEncoding = raw
                                                subtitleEncodingMessage = null
                                                menu = PlayerMenu.SUBTITLE_ENCODING to anchor
                                            }
                                            return@launch
                                        }
                                        if (!loadLocalSubtitle(asset, asset.originalName, null) && isCurrentSubtitleMedia()) {
                                            subtitleNotice = AndroidStrings["video_subtitle_load_failed"]
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        if (isCurrentSubtitleMedia()) subtitleNotice = AndroidStrings["video_subtitle_load_failed"]
                                    }
                                }
                                subtitleImportJob?.start()
                            }
                        }
                        item {
                            PlayerMenuRow(AndroidStrings["video_subtitle_timing"], false, "video-subtitle-timing") {
                                close()
                                menu = PlayerMenu.SUBTITLE_TIMING to anchor
                            }
                        }
                        item {
                            PlayerMenuRow(AndroidStrings["video_subtitle_off"], mpv.subtitles.none { it.selected },
                                "video-subtitles:0") { close(); control { it.selectSubtitle(null, video.generation) } }
                        }
                        itemsIndexed(mpv.subtitles) { index, track ->
                            PlayerMenuRow(track.label, track.selected, "video-subtitles:" + (index + 1)) {
                                close()
                                control { it.selectSubtitle(track.id, video.generation) }
                            }
                        }
                    }
                }
            }
            PlayerMenu.SUBTITLE_ENCODING -> {
                val raw = pendingSubtitleEncoding
                val dismiss = {
                    pendingSubtitleEncoding = null
                    subtitleEncodingMessage = null
                    subtitleImportJob?.cancel()
                    close()
                }
                if (raw != null) PlayerMenuWindow(canvas, anchor, 360.dp, 420.dp, dismiss, dismissOnFocusLoss = false) {
                    CompositionLocalProvider(LocalUiStrings provides DesktopUiStrings) {
                        OnlineSubtitleEncodingPanel(
                            onChoose = { encoding ->
                                if (!subtitleEncodingBusy && isCurrentSubtitleMedia()) {
                                    subtitleEncodingBusy = true
                                    subtitleEncodingMessage = null
                                    subtitleImportJob?.cancel()
                                    subtitleImportJob = scope.launch(start = CoroutineStart.LAZY) {
                                        try {
                                            val asset = withContext(Dispatchers.IO) { DesktopValidatedSubtitle.decode(raw, encoding) }
                                            ensureActive()
                                            if (pendingSubtitleEncoding !== raw || !isCurrentSubtitleMedia()) return@launch
                                            if (loadLocalSubtitle(asset, asset.originalName, null)) {
                                                pendingSubtitleEncoding = null
                                                subtitleEncodingMessage = null
                                                close()
                                            } else subtitleEncodingMessage = AndroidStrings["video_subtitle_load_failed"]
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            if (pendingSubtitleEncoding === raw) subtitleEncodingMessage =
                                                AndroidStrings["video_subtitle_load_failed"]
                                        } finally { subtitleEncodingBusy = false }
                                    }
                                    subtitleImportJob?.start()
                                }
                            },
                            onCancel = dismiss,
                            modifier = Modifier.fillMaxSize(),
                            busy = subtitleEncodingBusy,
                            message = subtitleEncodingMessage,
                        )
                    }
                }
            }
            PlayerMenu.SUBTITLE_TIMING -> {
                val selectedId = mpv.subtitles.firstOrNull { it.selected }?.id
                val track = selectedId?.let(timedSubtitles::get)
                PlayerMenuWindow(canvas, anchor, 360.dp, if (track == null) 140.dp else 410.dp, close,
                    dismissOnFocusLoss = false) {
                    CompositionLocalProvider(LocalUiStrings provides DesktopUiStrings) {
                        OnlineSubtitleTimingPanel(
                            offsetMillis = mpv.subtitleDelayMillis.takeIf { track != null },
                            busy = subtitleTimingBusy,
                            onAdjust = { delta ->
                                if (track != null && selectedId != null) adjustSubtitleTiming(selectedId, track, delta)
                            },
                            onSaveOriginal = { if (track != null) saveTimedSubtitle(track, false, 0L) },
                            onSaveAdjusted = {
                                if (track != null) saveTimedSubtitle(track, true, mpv.subtitleDelayMillis)
                            },
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        )
                    }
                }
            }
            PlayerMenu.ONLINE_SUBTITLES -> {
                PlayerMenuWindow(canvas, anchor, 520.dp, 640.dp, close, dismissOnFocusLoss = false) {
                    DesktopOnlineSubtitleMenu(controller, state.content, video.chapter,
                        onLoad = { asset, candidate ->
                            loadLocalSubtitle(asset, subtitleProviderDisplayName(candidate.provider) + " · " + asset.originalName,
                                candidate.language)
                        }, isCurrent = ::isCurrentSubtitleMedia, onDismiss = close)
                }
            }
            else -> {
                val entries = when (kind) {
                    PlayerMenu.QUALITY -> video.streams.indices.map { video.label(it) to (it == video.selected) }
                    PlayerMenu.SPEED -> Speeds.map { "${trimSpeed(it)}x" to (it == mpv.speed) }
                    else -> mpv.audio.map { it.label to it.selected }
                }
                PlayerMenuWindow(canvas, anchor, 240.dp,
                    (entries.size * PlayerMenuRowHeight.value + 12).coerceAtMost(420f).dp, close) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(entries) { index, (title, selected) ->
                            PlayerMenuRow(title, selected, "${kind.tag}:$index") {
                                close()
                                when (kind) {
                                    PlayerMenu.QUALITY -> controller.selectVideoStream(index)
                                    PlayerMenu.SPEED -> control { it.setSpeed(Speeds[index]) }
                                    else -> control { it.selectAudio(mpv.audio[index].id) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // The seeking bubble sits in the middle of the picture, as on Android.
    PlayerOverlayWindow(canvas, seekFeedback != null, PlayerOverlayPlacement.CENTER, 120.dp, {}) {
        seekFeedback?.let { VideoSeekFeedback(it, Modifier.fillMaxSize()) }
    }
    if (castOpen) {
        CastDialog(canvas, castAnchor, onDismiss = { castOpen = false; castMenu.closed() }) { device ->
            castOpen = false
            castMenu.closed()
            controller.startCast(device)
        }
    }
}

@Composable
private fun EpisodeList(controller: DesktopController, state: DesktopAppState, video: DesktopVideo, modifier: Modifier) {
    val episodes = state.content?.chapters.orEmpty()
    LazyColumn(modifier.background(PlayerPanel).padding(8.dp).testTag("video-episode-list"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(episodes, key = { it.id }) { episode ->
            val current = episode.id == video.chapter.id
            Text(episode.title ?: desktopText("common.episodeTitle", episode.number), color = if (current) Color(0xFF7FD1B9) else PlayerText,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal, maxLines = 2,
                modifier = Modifier.fillMaxWidth().clickable(enabled = !current && !state.busy) { controller.read(episode) }
                    .padding(10.dp).testTag("video-episode:${episode.id}"))
        }
    }
}

/** The player's menus, each opened from its button at an anchor on screen. */
private enum class PlayerMenu(val tag: String) {
    QUALITY("video-quality"), SPEED("video-speed"), SUBTITLES("video-subtitles"), ONLINE_SUBTITLES("video-online-subtitles"),
    SUBTITLE_ENCODING("video-subtitle-encoding"), SUBTITLE_TIMING("video-subtitle-timing"), AUDIO("video-audio"),
    ENHANCEMENT("video-enhancement"), MORE("video-more"), DIAGNOSTICS("video-diagnostics"),
}

/** An icon button of the desktop's own controls, drawn like the shared player buttons. */
@Composable
private fun PlayerIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean,
    modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled, modifier = modifier.size(36.dp)) {
        Icon(icon, contentDescription = label, tint = when {
            !enabled -> PlayerMuted
            active -> PlayerMenuAccent
            else -> Color.White
        })
    }
}

/** Turns the shared controls' window-relative anchor into a screen rectangle for [PlayerMenuWindow]. */
@Composable
private fun rememberScreenAnchor(host: java.awt.Component): (androidx.compose.ui.unit.IntRect) -> Rect {
    val window = LocalPlayerWindow.current
    val density = LocalDensity.current.density
    return { bounds ->
        val root = (window ?: javax.swing.SwingUtilities.getWindowAncestor(host)) as? javax.swing.RootPaneContainer
        val origin = root?.contentPane?.takeIf { it.isShowing }?.locationOnScreen
        if (origin == null) Rect.Zero else Rect(origin.x + bounds.left / density, origin.y + bounds.top / density,
            origin.x + bounds.right / density, origin.y + bounds.bottom / density)
    }
}

/** Anime4K presets and FSR, as in the Android player's enhancement dialog; FSR adds its sharpness slider. */
@Composable
private fun EnhancementMenuWindow(host: java.awt.Component, anchor: Rect, enhancement: MpvEnhancement,
    onChange: (MpvEnhancement) -> Unit, close: () -> Unit) {
    // Sized for the FSR slider too, so choosing FSR does not have to resize the window.
    val height = MpvEnhancementMode.entries.size * PlayerMenuRowHeight.value + 150
        PlayerMenuWindow(host, anchor, 300.dp, height.coerceAtMost(520f).dp, close) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                MpvEnhancementMode.entries.forEach { mode ->
                    PlayerMenuRow(mode.title, mode == enhancement.mode, "video-enhancement:${mode.name}") {
                        onChange(enhancement.copy(mode = mode))
                        if (mode != MpvEnhancementMode.FSR) close()
                    }
                }
                if (enhancement.mode == MpvEnhancementMode.FSR) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(desktopText("video.fsrSharpness", (enhancement.fsrSharpness * 100).toInt()), color = PlayerText,
                            fontSize = 13.sp)
                        var draft by remember(enhancement.fsrSharpness) { mutableStateOf(enhancement.fsrSharpness) }
                        Slider(draft, { draft = it }, valueRange = 0f..1f,
                            onValueChangeFinished = { onChange(enhancement.copy(fsrSharpness = draft)) })
                    }
                }
                Text(desktopText("video.enhancementHint"), color = PlayerMuted, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
            }
        }
}

@Composable
private fun PlayerButton(label: String, enabled: Boolean, tag: String? = null, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled, modifier = if (tag != null) Modifier.testTag(tag) else Modifier) {
        Text(label, color = if (enabled) PlayerText else PlayerMuted)
    }
}

/** The mpv properties the playback-info dialog reads, in the order the rows appear. */
private val DiagnosticsProperties = listOf(
    "hwdec-current",
    "vo",
    "video-codec",
    "audio-codec-name",
    "width",
    "height",
    "container-fps",
    "mpv-version",
)

/** A read-only row of the playback-info window: the same shape as a menu row, with no click target. */
@Composable
private fun PlayerMenuInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = PlayerMenuRowHeight).padding(horizontal = 16.dp)
        .testTag("player-diagnostics-row"), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = PlayerMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = PlayerText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val PlayerMenuRowHeight = 44.dp
private val PlayerMenuAccent = Color(0xFF7FD1B9)

/** Android's player menu row (`VideoSelectionDialog`): the chosen entry in the accent colour with a check. */
@Composable
private fun PlayerMenuRow(title: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = PlayerMenuRowHeight).clickable(onClick = onClick)
        .padding(horizontal = 16.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = if (selected) PlayerMenuAccent else PlayerText, fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (selected) Icon(painterResource("icons/ic_check.svg"), null, tint = PlayerMenuAccent, modifier = Modifier.size(18.dp))
    }
}

/**
 * A menu window closes when it loses focus, which a click on its own button causes first; that click must not open
 * it again straight away.
 */
private class PlayerMenuToggle {
    private var closedAt = 0L
    fun closed() { closedAt = System.currentTimeMillis() }
    fun mayOpen() = System.currentTimeMillis() - closedAt > 300
}

/** Menus and their button live in different windows (the chrome is one, see [PlayerOverlayWindow]). */
private val LocalPlayerWindow = staticCompositionLocalOf<java.awt.Window?> { null }

/** The player menus open now: the chrome stays while one is open, since hiding it would close it too. */
private val openPlayerMenus = mutableStateOf(0)

private const val ChromeTimeoutMillis = 3000L
private const val DoubleClickMillis = 300L

/**
 * Reports where the element is on screen, in AWT's logical pixels: the window that draws it is the chrome
 * ([LocalPlayerWindow]) or, outside it, the window holding [host].
 */
@Composable
private fun Modifier.screenAnchor(host: java.awt.Component, onAnchor: (Rect) -> Unit): Modifier {
    val window = LocalPlayerWindow.current
    val density = LocalDensity.current.density
    return onGloballyPositioned { coordinates ->
        val root = (window ?: javax.swing.SwingUtilities.getWindowAncestor(host)) as? javax.swing.RootPaneContainer
        val origin = root?.contentPane?.takeIf { it.isShowing }?.locationOnScreen ?: return@onGloballyPositioned
        val bounds = coordinates.boundsInWindow()
        onAnchor(Rect(origin.x + bounds.left / density, origin.y + bounds.top / density,
            origin.x + bounds.right / density, origin.y + bounds.bottom / density))
    }
}

/**
 * A player menu floating over the picture, as Android's do. mpv draws into a heavyweight native window that stays above
 * every Compose layer of the main window, so the menu is a modeless undecorated window of its own, sized once next to
 * [anchor] (on screen, see [screenAnchor]). compose.layers.type=WINDOW gave every popup such a window, but those follow
 * their draw bounds and crashed skiko when one resized while drawing; this one never resizes. It closes on Escape and
 * when it loses focus, which also covers the main window moving under it.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PlayerMenuWindow(host: java.awt.Component, anchor: Rect, width: Dp, height: Dp, onDismiss: () -> Unit,
    dismissOnFocusLoss: Boolean = true, content: @Composable () -> Unit) {
    val dismiss by rememberUpdatedState(onDismiss)
    val body by rememberUpdatedState(content)
    DisposableEffect(host) {
        val owner = javax.swing.SwingUtilities.getWindowAncestor(host)
        if (owner == null || anchor == Rect.Zero) {
            dismiss()
            return@DisposableEffect onDispose { }
        }
        openPlayerMenus.value++
        val screen = owner.graphicsConfiguration.bounds
        val w = width.value.roundToInt().coerceIn(1, screen.width.coerceAtLeast(1))
        val h = height.value.roundToInt().coerceIn(1, screen.height.coerceAtLeast(1))
        // Right-aligned with its button; above it (the bar sits under the picture), below when there is no room.
        val x = (anchor.right - w).roundToInt()
        val above = anchor.top - h - 6
        val y = if (above >= screen.y) above else anchor.bottom + 6
        val dialog = ComposeDialog(owner, java.awt.Dialog.ModalityType.MODELESS)
        dialog.isUndecorated = true
        dialog.setBounds(x.coerceIn(screen.x, screen.x + screen.width - w),
            y.roundToInt().coerceIn(screen.y, screen.y + screen.height - h), w, h)
        dialog.setContent(onPreviewKeyEvent = { event ->
            (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) dismiss() }
        }, onKeyEvent = { false }) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(PlayerPanel).border(1.dp, Color(0xFF2A303A))
                    .padding(vertical = 6.dp)) { body() }
            }
        }
        if (dismissOnFocusLoss) dialog.addWindowFocusListener(object : java.awt.event.WindowAdapter() {
            override fun windowLostFocus(event: java.awt.event.WindowEvent) = dismiss()
        })
        dialog.isVisible = true
        onDispose {
            openPlayerMenus.value--
            dialog.dispose()
        }
    }
}

internal enum class PlayerOverlayPlacement { TOP, BOTTOM, CENTER }

/**
 * Part of the player's chrome over the picture: a transparent, non-focusable window of its own (for the reason in
 * [PlayerMenuWindow]) that follows [host] as it moves and resizes, [height] tall across its width ([CENTER] is a
 * 360-wide box in its middle). Hiding it keeps the window, so showing it again is immediate. Being non-focusable, a
 * click on it leaves the keyboard with the player.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PlayerOverlayWindow(host: java.awt.Component, visible: Boolean, placement: PlayerOverlayPlacement,
    height: Dp, onHover: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val body by rememberUpdatedState(content)
    val hover by rememberUpdatedState(onHover)
    val wanted by rememberUpdatedState(visible)
    // Brings the window in line with the picture and [visible]; set once the effect below runs.
    val sync = remember { arrayOf<() -> Unit>({}) }
    DisposableEffect(host) {
        var owner: java.awt.Window? = null
        var window: ComposeDialog? = null
        // The canvas joins a window only after composition, and can leave it and come back: (re)create on demand.
        fun create(into: java.awt.Window) = ComposeDialog(into, java.awt.Dialog.ModalityType.MODELESS).apply {
            isUndecorated = true
            isTransparent = true
            focusableWindowState = false
            val self = this
            setContent {
                CompositionLocalProvider(LocalPlayerWindow provides self) {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        Box(Modifier.fillMaxSize()
                            .onPointerEvent(PointerEventType.Enter) { hover(true) }
                            .onPointerEvent(PointerEventType.Exit) { hover(false) },
                            contentAlignment = when (placement) {
                                PlayerOverlayPlacement.TOP -> Alignment.TopCenter
                                PlayerOverlayPlacement.BOTTOM -> Alignment.BottomCenter
                                PlayerOverlayPlacement.CENTER -> Alignment.Center
                            }) { body() }
                    }
                }
            }
        }
        val follow = object : java.awt.event.ComponentAdapter() {
            override fun componentMoved(event: java.awt.event.ComponentEvent) = sync[0]()
            override fun componentResized(event: java.awt.event.ComponentEvent) = sync[0]()
        }
        sync[0] = sync@{
            val showing = host.isShowing
            val ancestor = javax.swing.SwingUtilities.getWindowAncestor(host)
            if (ancestor !== owner) {
                owner?.removeComponentListener(follow)
                window?.dispose()
                window = null
                owner = ancestor
                ancestor?.addComponentListener(follow)
            }
            if (!showing || ancestor == null) { window?.isVisible = false; return@sync }
            if (!wanted) { window?.isVisible = false; return@sync }
            val current = window ?: create(ancestor).also { window = it }
            val origin = host.locationOnScreen
            val h = height.value.roundToInt().coerceAtMost(host.height)
            when (placement) {
                PlayerOverlayPlacement.TOP -> current.setBounds(origin.x, origin.y, host.width, h)
                PlayerOverlayPlacement.BOTTOM -> current.setBounds(origin.x, origin.y + host.height - h, host.width, h)
                PlayerOverlayPlacement.CENTER -> {
                    val w = 360.coerceAtMost(host.width)
                    current.setBounds(origin.x + (host.width - w) / 2, origin.y + (host.height - h) / 2, w, h)
                }
            }
            if (!current.isVisible) current.isVisible = true
        }
        val hierarchy = java.awt.event.HierarchyListener { event ->
            if (event.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) sync[0]()
        }
        host.addComponentListener(follow)
        host.addHierarchyListener(hierarchy)
        sync[0]()
        onDispose {
            sync[0] = {}
            host.removeComponentListener(follow)
            host.removeHierarchyListener(hierarchy)
            owner?.removeComponentListener(follow)
            window?.dispose()
        }
    }
    LaunchedEffect(visible) { sync[0]() }
}
/** Shown instead of the player when no libmpv is installed: where to put it, and ways to watch meanwhile. */
@Composable
internal fun MissingLibrary(video: DesktopVideo, state: DesktopAppState, dataRoot: Path,
    onRetry: () -> Unit, onBack: () -> Unit, findExecutable: () -> Path? = { MpvLocator.findExecutable() },
    startExternal: (List<String>) -> Unit = { ProcessBuilder(it).start() }) {
    val folder = MpvLocator.suggestedDirectory(dataRoot)
    var external by remember { mutableStateOf(findExecutable()) }
    var notice by remember(video.generation) { mutableStateOf<String?>(null) }
    val transferable = video.stream.playbackLeaseId == null
    val executable = external.takeIf { transferable }
    fun openExternal(path: Path): Boolean {
        // Never transfer a host-owned playback lease to another process, even for the opt-in shortcut.
        if (!transferable) return false
        val stream = video.stream.toMpvStream(video.startSeconds,
            listOfNotNull(state.content?.title, video.chapter.title).joinToString(" · "))
        return runCatching { startExternal(MpvLocator.commandLine(path, stream)) }
            .onSuccess { notice = desktopText("video.externalOpened") }
            .onFailure { notice = desktopText("video.externalFailed", it.message ?: it.javaClass.simpleName) }
            .isSuccess
    }
    // One automatic attempt per episode opening. A launch failure leaves Retry, manual play and Back accessible.
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(video.chapter.id, video.generation) {
        if (state.videoSettings.autoExternalMpvOnMissingLibrary && executable != null && openExternal(executable)) back()
    }
    MissingLibraryPanel(folder.toString(), transferable, notice,
        onOpenFolder = {
            runCatching { Files.createDirectories(folder); java.awt.Desktop.getDesktop().open(folder.toFile()) }
                .onFailure { notice = desktopText("video.openFolderFailed", it.message ?: it.javaClass.simpleName) }
        },
        onRetry = { onRetry(); external = findExecutable() },
        onCopy = {
            if (transferable) {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(video.stream.url), null)
                notice = desktopText("video.urlCopied")
            }
        },
        onExternal = executable?.let { path -> { openExternal(path) } }, onBack = onBack)
}

@Composable
internal fun MissingLibraryPanel(folder: String, transferable: Boolean, notice: String?, onOpenFolder: () -> Unit,
    onRetry: () -> Unit, onCopy: () -> Unit, onExternal: (() -> Unit)?, onBack: () -> Unit) {
    val backFocus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val goBack = event.type == KeyEventType.KeyDown && (event.key == Key.Escape || event.key == Key.Backspace ||
            (event.key == Key.DirectionLeft && event.isAltPressed))
        if (goBack) onBack()
        goBack
    }, contentAlignment = Alignment.Center) {
        Surface(color = PlayerPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 720.dp)) {
            Column(Modifier.padding(16.dp).testTag("video-missing-library")) {
                // Keep navigation outside the scroll area. Focus it so shortcuts work before any mouse click.
                TextButton(onBack, modifier = Modifier.focusRequester(backFocus).testTag("video-missing-back"),
                    colors = ButtonDefaults.textButtonColors(contentColor = PlayerText)) {
                    Text(desktopText("video.backToDetails"))
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (MpvLocator.supportsEmbeddedPlayback) desktopText("video.libmpvMissing")
                        else desktopText("video.externalRequired"), color = PlayerText, fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold)
                    Text(if (MpvLocator.supportsEmbeddedPlayback) {
                        if (MpvLocator.packagedByDistribution) desktopText("video.libmpvHintLinux")
                        else desktopText("video.libmpvHint")
                    } else desktopText("video.externalHint"), color = PlayerMuted)
                    if (MpvLocator.supportsEmbeddedPlayback) Text(folder, color = PlayerText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (MpvLocator.supportsEmbeddedPlayback) Button(onOpenFolder) { Text(desktopText("video.openFolder")) }
                        val actionColors = ButtonDefaults.outlinedButtonColors(contentColor = PlayerText)
                        OutlinedButton(onRetry, modifier = Modifier.testTag("video-retry-library"), colors = actionColors) {
                            Text(desktopText("video.detectAgain"))
                        }
                        if (transferable) {
                            OutlinedButton(onCopy, colors = actionColors) { Text(desktopText("video.copyUrl")) }
                            if (onExternal != null) OutlinedButton(onExternal,
                                modifier = Modifier.testTag("video-play-external"), colors = actionColors) { Text(desktopText("video.playExternal")) }
                        }
                    }
                    if (!transferable) Text(desktopText("video.managedLocalOnly"), color = PlayerMuted)
                    notice?.let { Text(it, color = PlayerMuted) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { backFocus.requestFocus() }
}

/**
 * The bubble a fixed jump shows, or null while the length is unknown (nothing to seek in yet). The jump sentence is
 * Android's own wording, so both players say the same thing; [videoSeekFeedbackState] keeps the rest identical.
 */
internal fun desktopSeekFeedback(position: Double, duration: Double, offset: Double): VideoSeekFeedbackState? {
    if (!(duration > 0.0) || offset == 0.0) return null
    val seconds = kotlin.math.abs(offset).toInt()
    val delta = AndroidStrings.format(
        if (offset > 0) "video_fast_forward_time" else "video_rewind_time", seconds.toString())
    val target = (position + offset).coerceIn(0.0, duration)
    return videoSeekFeedbackState((target * 1000).toLong(), (duration * 1000).toLong(), delta)
}

private fun trimSpeed(speed: Double) = if (speed % 1.0 == 0.0) speed.toInt().toString() else speed.toString().trimEnd('0')

/**
 * One cast to a renderer: the relay that adds the stream's headers, the renderer, and its polled status.
 * Closing stops the renderer and the relay.
 */
class DesktopCast private constructor(
    val renderer: org.skepsun.kototoro.desktop.player.DlnaRenderer,
    private val proxy: org.skepsun.kototoro.desktop.player.DlnaStreamProxy,
) : AutoCloseable {
    val status = kotlinx.coroutines.flow.MutableStateFlow(org.skepsun.kototoro.desktop.player.DlnaStatus("TRANSITIONING", 0.0, 0.0))
    private val poller = Thread({
        while (!Thread.currentThread().isInterrupted) {
            runCatching { status.value = renderer.status() }
            try { Thread.sleep(1000) } catch (_: InterruptedException) { return@Thread }
        }
    }, "dlna-status").apply { isDaemon = true; start() }

    override fun close() {
        poller.interrupt()
        runCatching { renderer.stop() }
        proxy.close()
    }

    companion object {
        fun start(device: org.skepsun.kototoro.desktop.player.DlnaDevice, stream: org.skepsun.kototoro.core.source.SourcePage,
            title: String, position: Double): DesktopCast {
            require(stream.playbackLeaseId == null) { desktopText("video.managedLocalOnly") }
            val proxy = org.skepsun.kototoro.desktop.player.DlnaStreamProxy()
            try {
                val renderer = org.skepsun.kototoro.desktop.player.DlnaRenderer(device)
                val host = org.skepsun.kototoro.desktop.player.DlnaRenderer.localAddressFor(device)
                val url = proxy.register(stream.url, stream.headers.orEmpty(), host)
                renderer.load(url, title, org.skepsun.kototoro.desktop.player.DlnaRenderer.mimeOf(stream.url))
                renderer.play()
                if (position > 5) runCatching { renderer.seek(position) }
                return DesktopCast(renderer, proxy)
            } catch (error: Exception) {
                proxy.close()
                throw error
            }
        }
    }
}

/** Android's DLNA device dialog, as a player menu window under the cast button (a Compose dialog would sit under mpv). */
@Composable
private fun CastDialog(host: java.awt.Component, anchor: Rect, onDismiss: () -> Unit,
    onSelect: (org.skepsun.kototoro.desktop.player.DlnaDevice) -> Unit) {
    var devices by remember { mutableStateOf<List<org.skepsun.kototoro.desktop.player.DlnaDevice>?>(null) }
    var round by remember { mutableStateOf(0) }
    LaunchedEffect(round) {
        devices = null
        devices = withContext(Dispatchers.IO) { runCatching { org.skepsun.kototoro.desktop.player.DlnaDiscovery.discover() }.getOrDefault(emptyList()) }
    }
    PlayerMenuWindow(host, anchor, 380.dp, 320.dp, onDismiss) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp).testTag("cast-dialog"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(desktopText("video.castDialogTitle"), color = PlayerText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val found = devices
                when {
                    found == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(desktopText("video.castSearching"), color = PlayerText)
                    }
                    found.isEmpty() -> Text(desktopText("video.castNotFound"), color = PlayerMuted)
                    else -> found.forEach { device ->
                        OutlinedButton({ onSelect(device) }, modifier = Modifier.fillMaxWidth().testTag("cast-device:${device.name}")) {
                            Text(device.name)
                        }
                    }
                }
            }
            Row(Modifier.align(Alignment.End)) {
                TextButton({ round++ }) { Text(desktopText("video.castSearchAgain")) }
                TextButton(onDismiss) { Text(desktopText("common.cancel")) }
            }
        }
    }
}

@Composable
private fun CastControls(cast: DesktopCast, onEnd: () -> Unit) {
    val status by cast.status.collectAsState()
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf<Float?>(null) }
    fun remote(block: (org.skepsun.kototoro.desktop.player.DlnaRenderer) -> Unit) {
        scope.launch(Dispatchers.IO) { runCatching { block(cast.renderer) } }
    }
    Column(Modifier.fillMaxWidth().background(PlayerPanel).padding(horizontal = 16.dp, vertical = 8.dp).testTag("cast-controls")) {
        Text(desktopText("video.castTo", cast.renderer.device.name, castState(status.state)), color = PlayerText, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatPlaybackTime(((dragging?.toDouble() ?: status.position) * 1000).toLong(), padMinutes = true),
                color = PlayerText, fontSize = 13.sp)
            Slider((dragging ?: status.position.toFloat()).coerceIn(0f, status.duration.toFloat().coerceAtLeast(1f)),
                { dragging = it }, valueRange = 0f..status.duration.toFloat().coerceAtLeast(1f), enabled = status.duration > 0,
                onValueChangeFinished = { dragging?.let { target -> remote { it.seek(target.toDouble()) } }; dragging = null },
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            Text(formatPlaybackTime((status.duration * 1000).toLong(), padMinutes = true), color = PlayerText, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PlayerIcon(VideoPlayerIcons.Replay10, "-10s", true) { remote { it.seek((status.position - 10).coerceAtLeast(0.0)) } }
            val playing = status.state == "PLAYING"
            PlayerIcon(if (playing) VideoPlayerIcons.Pause else VideoPlayerIcons.PlayArrow,
                if (playing) desktopText("video.pause") else desktopText("video.play"), true, Modifier.testTag("cast-play")) {
                remote { if (playing) it.pause() else it.play() }
            }
            PlayerIcon(VideoPlayerIcons.Forward10, "+10s", true) { remote { it.seek(status.position + 10) } }
            Spacer(Modifier.weight(1f))
            PlayerButton(desktopText("video.castEnd"), true, "cast-end") { onEnd() }
        }
    }
}

private fun castState(state: String) = when (state) {
    "PLAYING" -> desktopText("video.castState.PLAYING"); "PAUSED_PLAYBACK" -> desktopText("video.castState.PAUSED_PLAYBACK"); "STOPPED" -> desktopText("video.castState.STOPPED"); "TRANSITIONING" -> desktopText("video.castState.TRANSITIONING")
    "NO_MEDIA_PRESENT" -> desktopText("video.castState.NO_MEDIA_PRESENT"); else -> state
}
