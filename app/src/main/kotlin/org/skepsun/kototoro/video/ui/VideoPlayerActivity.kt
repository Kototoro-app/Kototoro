package org.skepsun.kototoro.video.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.net.toFile
import androidx.media3.common.MimeTypes
import io.ktor.client.HttpClient
import org.skepsun.kototoro.core.net.subtitle.OnlineSubtitleService
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleCandidate
import org.skepsun.kototoro.core.net.subtitle.SubtitleMediaKind
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderException
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderId
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderResult
import org.skepsun.kototoro.core.net.subtitle.SubtitleSearchQuery
import org.skepsun.kototoro.core.net.subtitle.normalizeSubtitleLanguage
import org.skepsun.kototoro.core.net.subtitle.normalizeSubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderFailure
import org.skepsun.kototoro.video.ui.compose.OnlineSubtitleEncodingPanel
import org.skepsun.kototoro.video.data.AndroidOnlineSubtitleStore
import org.skepsun.kototoro.video.ui.compose.OnlineSubtitlePanel
import androidx.activity.result.contract.ActivityResultContracts
import org.skepsun.kototoro.video.ui.compose.SubtitleEdgeStyle
import android.os.Bundle
import android.view.View
import android.view.KeyEvent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.content.ContentValues
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.ContentProbeOperation
import org.skepsun.kototoro.scrobbling.discord.ui.VideoRpcState
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.view.GestureDetector
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.util.UUID
import android.provider.MediaStore
import android.util.Rational
import android.util.Base64
import android.view.PixelCopy
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import android.util.Log
import org.skepsun.kototoro.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.aniyomi.AniyomiAnimeRepository
import org.skepsun.kototoro.aniyomi.AniyomiHostedStream
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.core.network.webview.WebViewExecutor
import org.skepsun.kototoro.core.parser.tvbox.TVBoxPlayback
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.BaseComposeFullscreenActivity
import org.skepsun.kototoro.core.ui.adaptive.DualScreenCoordinator
import org.skepsun.kototoro.video.ui.companion.CompanionEpisode
import org.skepsun.kototoro.video.ui.companion.CompanionMetadata
import org.skepsun.kototoro.video.ui.companion.CompanionMetadataCache
import org.skepsun.kototoro.video.ui.companion.CompanionMetadataInputs
import org.skepsun.kototoro.video.ui.companion.safeCompanionMetadataLabel
import org.skepsun.kototoro.video.ui.companion.VideoCompanionActivity
import org.skepsun.kototoro.video.ui.companion.VideoCompanionCommand
import org.skepsun.kototoro.video.ui.companion.VideoCompanionSession
import org.skepsun.kototoro.video.ui.companion.VideoCompanionSessions
import org.skepsun.kototoro.video.ui.companion.VideoCompanionSnapshot
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.resolveUiPresentationConfig
import org.skepsun.kototoro.core.ui.compose.KototoroSnackbarHost
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.getParcelableExtraCompat
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.nav.ReaderIntent
import androidx.core.net.toUri
import androidx.media3.ui.PlayerView
import org.skepsun.kototoro.video.ui.compose.LocalFloatingPlayerControls
import org.skepsun.kototoro.video.ui.compose.LocalPlayerGlass
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import org.skepsun.kototoro.video.ui.compose.AssVideoGeometry
import org.skepsun.kototoro.list.domain.videoEpisodeProgress
import org.skepsun.kototoro.local.data.ContentIndex
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource as ParsersContentSource
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamContentRepository
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamMissingNewPipeException
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamPlaybackEvent
import org.skepsun.kototoro.cloudstream.runtime.resolveCloudstreamEpisodeTitle
import org.skepsun.kototoro.cloudstream.runtime.shouldResolveCloudstreamPlaybackLocator
import javax.inject.Inject
import org.skepsun.kototoro.reader.ui.ScreenOrientationHelper
import org.skepsun.kototoro.core.util.FoldableUtils
import org.skepsun.kototoro.download.ui.worker.DownloadWorker
import org.skepsun.kototoro.download.ui.worker.DownloadTask
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.net.Uri
import java.net.URLDecoder
import android.media.AudioManager
import android.view.ScaleGestureDetector
import android.provider.Settings
import android.content.Context
import java.io.File
import java.net.URI
import kotlin.math.abs
import okhttp3.Headers
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.domain.HistoryUpdateUseCase
import org.skepsun.kototoro.readingrecord.data.ReadingRecordRepository
import org.skepsun.kototoro.reader.ui.ReaderNavigationCallback
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentExternalTrack
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.bookmarks.domain.Bookmark
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.prefs.Anime4KPreset
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.VideoEnhancementAlgorithm
import org.skepsun.kototoro.video.player.Media3VideoPlayerEngine
import org.skepsun.kototoro.video.player.EnhancedVideoSurfaceView
import org.skepsun.kototoro.video.player.VideoEnhancementConfig
import org.skepsun.kototoro.video.player.PlaybackMediaKind
import org.skepsun.kototoro.video.player.PlaybackRequest
import org.skepsun.kototoro.video.ui.compose.VideoTimelineScrub
import org.skepsun.kototoro.video.player.PlaybackRequestNormalizer
import org.skepsun.kototoro.video.player.HlsManifestProbe
import org.skepsun.kototoro.video.player.VideoStreamSizeProbe
import org.skepsun.kototoro.video.player.withPlaybackInterceptor
import org.skepsun.kototoro.video.player.isAniyomiLocalHlsProxyUrl
import org.skepsun.kototoro.video.player.VideoPlayerEngine
import org.skepsun.kototoro.video.player.LocalSubtitleFileLoader
import org.skepsun.kototoro.video.player.LocalSubtitleImportResult
import org.skepsun.kototoro.video.data.VideoLocalCacheProxy
import org.skepsun.kototoro.video.data.VideoCache
import org.skepsun.kototoro.video.data.VideoEpisodeTimingStore
import org.skepsun.kototoro.video.data.ExternalPlayerHelper
import org.skepsun.kototoro.video.data.TorrentStreamService
import org.skepsun.kototoro.video.data.isTorrentLocator
import org.skepsun.kototoro.video.data.unwrapPngPrefixedStream
import org.skepsun.kototoro.video.performance.DevicePerformanceClassifier
import org.skepsun.kototoro.video.performance.DevicePerformanceInfo
import org.skepsun.kototoro.video.performance.EffectiveVideoPlaybackConfig
import org.skepsun.kototoro.video.performance.PlaybackFailureCategory
import org.skepsun.kototoro.video.performance.PlaybackFallbackController
import org.skepsun.kototoro.video.performance.PlaybackFallbackReason
import org.skepsun.kototoro.video.performance.PlaybackSessionDiagnostics
import org.skepsun.kototoro.video.performance.VideoPlaybackPolicy
import org.skepsun.kototoro.video.domain.PlaybackVideoCatalog
import org.skepsun.kototoro.video.domain.formatVideoSize
import org.skepsun.kototoro.video.domain.parseVideoSizeHint
import org.skepsun.kototoro.video.domain.isSuspiciousCloudstreamPlaybackDuration
import org.skepsun.kototoro.video.domain.nextCloudstreamMirror
import org.skepsun.kototoro.video.domain.isStalledCloudstreamPlayback
import org.skepsun.kototoro.video.domain.shouldProbeCloudstreamAsHls
import org.skepsun.kototoro.video.domain.sortedCloudstreamVideos
import org.skepsun.kototoro.video.domain.DefaultSubtitleSessionController
import org.skepsun.kototoro.video.domain.PlaybackSubtitle
import org.skepsun.kototoro.video.domain.SubtitleOrigin
import org.skepsun.kototoro.video.domain.SubtitleSelectionExecutor
import org.skepsun.kototoro.video.domain.SubtitleSelectionResult
import org.skepsun.kototoro.video.domain.SubtitleSessionController
import org.skepsun.kototoro.video.domain.SubtitleTraits
import org.skepsun.kototoro.video.domain.buildSubtitleDisplayNames
import org.skepsun.kototoro.video.domain.findLateSubtitle
import org.skepsun.kototoro.video.domain.findPreferredSubtitle
import org.skepsun.kototoro.video.domain.keepsReloadedSubtitle
import org.skepsun.kototoro.video.domain.resolveSubtitleLineByUniqueHost
import org.skepsun.kototoro.video.domain.mergeLocalSubtitleTracks
import org.skepsun.kototoro.video.domain.toCloudstreamPlaybackSubtitle
import org.skepsun.kototoro.video.domain.toPlaybackSubtitle
import org.skepsun.kototoro.video.domain.toPlaybackSubtitles
import org.skepsun.kototoro.video.danmaku.VideoDanmakuController
import org.skepsun.kototoro.video.danmaku.DanmakuSettings
import org.skepsun.kototoro.video.danmaku.DanmakuSourceManager
import org.skepsun.kototoro.video.dlna.DlnaController
import org.skepsun.kototoro.video.dlna.DlnaDevice
import org.skepsun.kototoro.video.dlna.SsdpDiscovery
import org.skepsun.kototoro.space.domain.SpaceProgressFlusher
import org.skepsun.kototoro.space.domain.SpaceSwitchAvailability
import org.skepsun.kototoro.space.domain.SpaceSwitchOrigin
import org.skepsun.kototoro.space.ui.SpaceSwitcherDelegate
import org.skepsun.kototoro.space.domain.awaitCompletion
import com.bytedance.danmaku.render.engine.DanmakuView
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import org.skepsun.kototoro.video.player.RememberedVideoStream
import org.skepsun.kototoro.video.player.fitsStreamingQuality
import org.skepsun.kototoro.video.player.indexOfPreferredQuality
import org.skepsun.kototoro.video.player.streamingHeightLimit
import org.skepsun.kototoro.video.player.indexOfRemembered
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.roundToInt
import androidx.activity.viewModels
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.video.ui.compose.VideoPlayerAction
import org.skepsun.kototoro.video.ui.compose.videoMarkerTime
import org.skepsun.kototoro.video.ui.compose.formatPlaybackTime
import org.skepsun.kototoro.video.ui.compose.videoSeekFeedbackState
import org.skepsun.kototoro.video.ui.compose.VideoPlayerControlState
import org.skepsun.kototoro.video.ui.compose.SubtitleBackgroundStyle
import org.skepsun.kototoro.video.ui.compose.SubtitleFontFamily
import org.skepsun.kototoro.video.ui.compose.VideoGestureOverlayState
import org.skepsun.kototoro.video.ui.compose.VideoGestureOverlays
import org.skepsun.kototoro.video.ui.compose.VideoSubtitleOverlay
import org.skepsun.kototoro.video.ui.compose.VideoSubtitleOverlayState
import org.skepsun.kototoro.video.ui.compose.VideoScreenLockOverlay
import org.skepsun.kototoro.video.ui.compose.VideoSeekFeedback
import org.skepsun.kototoro.video.ui.compose.VideoSeekFeedbackState
import org.skepsun.kototoro.video.ui.compose.VideoActionDialog
import org.skepsun.kototoro.video.ui.compose.VideoActionDialogItem
import org.skepsun.kototoro.video.ui.compose.VideoActionDialogState
import org.skepsun.kototoro.video.ui.compose.VideoPlayerMoreSection
import org.skepsun.kototoro.video.ui.compose.orderVideoPlayerMoreItems
import org.skepsun.kototoro.video.ui.compose.VideoSubtitleSettingsDialog
import org.skepsun.kototoro.video.ui.compose.VideoSubtitleSettingsDialogState
import org.skepsun.kototoro.video.ui.compose.VideoChapterDialog
import org.skepsun.kototoro.video.ui.compose.VideoChapterDialogState
import org.skepsun.kototoro.video.ui.compose.VideoPlayerControls
import org.skepsun.kototoro.video.ui.compose.VideoPlayerTvKeyAction
import org.skepsun.kototoro.video.ui.compose.VideoPlayerTvKeyDispatcher
import org.skepsun.kototoro.video.ui.compose.resolveVideoPlayerTvKeyAction
import org.skepsun.kototoro.video.ui.compose.VideoPlayerInfoDialog
import org.skepsun.kototoro.video.ui.compose.VideoPlayerNativeInitErrorDialog
import org.skepsun.kototoro.video.ui.compose.PlayerMenuPlacement
import org.skepsun.kototoro.video.ui.compose.VideoSelectionDialog
import org.skepsun.kototoro.video.ui.compose.VideoSelectionDialogState
import org.skepsun.kototoro.video.ui.compose.VideoSuperResolutionDialog
import org.skepsun.kototoro.video.ui.compose.VideoSuperResolutionDialogState
import org.skepsun.kototoro.video.ui.compose.DlnaDeviceDialog
import org.skepsun.kototoro.video.ui.compose.DlnaDeviceDialogState
import org.skepsun.kototoro.video.ui.compose.VideoPlaybackLayout
import org.skepsun.kototoro.video.ui.compose.VideoPlayerRenderLayer
import org.skepsun.kototoro.video.ui.compose.VideoAnnotationDialog
import org.skepsun.kototoro.video.ui.compose.VideoAnnotationState
import org.skepsun.kototoro.notes.domain.BookNotesRepository
import java.io.FileOutputStream

@AndroidEntryPoint
class VideoPlayerActivity : BaseComposeFullscreenActivity(), ReaderNavigationCallback {

    private val pipBroadcastAction by lazy { "$packageName.video.PIP.${UUID.randomUUID()}" }
    private var pipReceiverRegistered = false
    private var lastPipParams: Pair<VideoPipActionState, Float>? = null
    private var inVideoPip by mutableStateOf(false)
    private var chapterSelectionJob: Job? = null
    private val supportsVideoPip by lazy {
        packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isInPictureInPictureMode ||
                intent.action != pipBroadcastAction
            ) return

            val command = VideoPipCommand.entries.getOrNull(intent.getIntExtra("command", -1)) ?: return
            if (!currentPipActionState().isEnabled(command)) return
            when (command) {
                VideoPipCommand.PREVIOUS -> navigateChapter(-1)
                VideoPipCommand.PLAY -> videoPlayer?.play()
                VideoPipCommand.PAUSE -> videoPlayer?.pause()
                VideoPipCommand.NEXT -> navigateChapter(1)
            }
            refreshPipParams()
        }
    }

    companion object {
        private const val CLOUDSTREAM_PLAYBACK_HEALTH_CHECK_DELAY_MS = 5_000L
        private const val CLOUDSTREAM_HLS_PROBE_TIMEOUT_MS = 10_000L
        private const val CLOUDSTREAM_PREFERRED_QUALITY_WAIT_MS = 8_000L
        private const val VIDEO_SIZE_PROBE_TIMEOUT_MS = 6_000L
        private const val VIDEO_SIZE_MEASURE_TIMEOUT_MS = 10_000L
        private const val VIDEO_SIZE_PROBE_CONCURRENCY = 3
        private const val ENABLE_M3U8_PROXY_CACHE = false
        private const val TORRENT_VIDEO_MARKER = "kototoro:torrent"
        private const val HLS_VIDEO_MARKER = "kototoro:hls"

        /** Frames spent re-asking for the player chrome focus after a dialog window closes. */
        private const val TV_FOCUS_RESTORE_FRAME_ATTEMPTS = 6
    }

    private data class PlayerSettingsAction(
        val title: String,
        val subtitle: String? = null,
        val iconRes: Int,
        val isChecked: Boolean? = null,
        val onClick: () -> Unit,
    )

    private data class PendingSubtitleReload(
        val trackId: String,
        val shouldResumePlayback: Boolean,
        val playbackSpeed: Float,
        val completion: CompletableDeferred<SubtitleSelectionResult>,
    )

    private data class LocalSubtitlePickerRequest(
        val mediaUrl: String?,
        val chapterId: Long?,
        val wasPlaying: Boolean,
        val playbackSpeed: Float,
        val previousManualSelection: ManualSubtitleSelection?,
        val previousSelectedTrackId: String?,
        val streamKey: String?,
    )

    private sealed interface LocalSubtitlePhase {
        data object Idle : LocalSubtitlePhase
        data class Picking(val request: LocalSubtitlePickerRequest) : LocalSubtitlePhase
        data class Loading(val request: LocalSubtitlePickerRequest) : LocalSubtitlePhase
        data class Applying(
            val request: LocalSubtitlePickerRequest,
            val track: PlaybackSubtitle,
        ) : LocalSubtitlePhase
    }

    private data class LocalSubtitleState(
        val selectedTrack: PlaybackSubtitle? = null,
        val timing: LocalSubtitleTiming? = null,
        val phase: LocalSubtitlePhase = LocalSubtitlePhase.Idle,
    ) {
        val request: LocalSubtitlePickerRequest?
            get() = when (val current = phase) {
                LocalSubtitlePhase.Idle -> null
                is LocalSubtitlePhase.Picking -> current.request
                is LocalSubtitlePhase.Loading -> current.request
                is LocalSubtitlePhase.Applying -> current.request
            }

        val pendingTrack: PlaybackSubtitle?
            get() = (phase as? LocalSubtitlePhase.Applying)?.track

        val inFlight: Boolean get() = phase != LocalSubtitlePhase.Idle
    }

    private enum class PlayerUiState {
        Hidden,
        ControlsVisible,
        Locked,
    }

    private val chaptersViewModel: VideoChaptersViewModel by viewModels()

    @Inject
    lateinit var appSettings: AppSettings

    private fun canProbeUserRequest(source: org.skepsun.kototoro.parsers.model.ContentSource?): Boolean {
        if (source == null) return false
        if (intent.getBooleanExtra(org.skepsun.kototoro.core.nav.ReaderIntent.EXTRA_INCOGNITO, false)) return false
        return org.skepsun.kototoro.sourcescore.SourceProbeGate.canMarkUserRequest(
            settings = appSettings,
            isNsfw = source.isNsfw() || currentMangaContent()?.isNsfw() == true,
            sessionIncognito = null,
            readerSession = false,
        )
    }

    private suspend fun <T> withUserProbe(
        source: org.skepsun.kototoro.parsers.model.ContentSource?,
        block: suspend () -> T,
    ): T = org.skepsun.kototoro.sourcescore.withUserProbeOrigin(canProbeUserRequest(source)) { block() }

    private lateinit var devicePerformanceInfo: DevicePerformanceInfo
    private lateinit var effectivePlaybackConfig: EffectiveVideoPlaybackConfig
    private var playbackConfigOverride: EffectiveVideoPlaybackConfig? = null
    private val shownFallbackHints = mutableSetOf<PlaybackFallbackReason>()
    private val shownPlaybackErrorHints = mutableSetOf<PlaybackFailureCategory>()
    private val playbackDiagnostics = PlaybackSessionDiagnostics()
    private var showStartupIndicator by mutableStateOf(false)
    private val startup = VideoStartupIndicator { showStartupIndicator = it }
    private var hasCurrentMediaLoaded = false
    private var playbackHealthCheckGeneration = 0L
    private var suspiciousAdRetryCount = 0

    private var videoPlayer: VideoPlayerEngine? = null
    private var isUiVisible: Boolean = false
    private var playerUiState: PlayerUiState = PlayerUiState.Hidden
    private var tvPresentationEnabled by mutableStateOf(false)
    private var autoNextTriggered: Boolean = false
    // Screen lock state
    private var isScreenLocked by mutableStateOf(false)
    // Intro/outro skip state (loaded per manga)
    private var currentMangaId: Long = 0L
    private var introEndMs: Long = 0L
    private var outroStartMs: Long = 0L
    private var hasSkippedIntro: Boolean = false
    private var hasTriggeredOutro: Boolean = false
    private var isFoldUnfolded: Boolean = false
    private var isHorizontalScrubbing: Boolean = false
    private var verticalAdjustMode: Int = 0 // 0: none, 1: brightness, 2: volume
    private var initialTouchX: Float = 0f
    private var initialScrubPositionStart: Long = 0L
    private var lastScrubPosition: Long = 0L
    private var videoCatalog = PlaybackVideoCatalog.other()
    private var aniyomiHostedStream: AniyomiHostedStream? = null
    private var aniyomiHostedStartupJob: Job? = null
    private var availableVideos: List<Video>
        get() = videoCatalog.videos
        set(value) { videoCatalog = PlaybackVideoCatalog.other(value) }
    // Best-effort stream sizes for the quality list: cached per url, probed once per session.
    private val videoSizeCache = HashMap<String, Long>()
    private val probedVideoSizeUrls = HashSet<String>()
    private var videoSizeProbeJob: Job? = null
    private var downloadSizeJob: Job? = null
    private var qualityDialogVideos: List<Video>? = null
    private var cloudstreamLinkJob: Job? = null
    private var cloudstreamFallbackJob: Job? = null
    private val failedCloudstreamMirrors = mutableSetOf<String>()
    private val cloudstreamPlaybackLinks = HashMap<String, CloudstreamPlaybackEvent.Link>()
    private var isPlaybackKeepingScreenOn = false
    private var screenOnCloudstreamPlaybackInstance: Long? = null
    private var externalTrackLoadingJob: Job? = null
    private var torrentResolutionJob: Job? = null
    private var torrentConsent: Boolean? = null
    private var cloudstreamPlaybackInstance: Long = 0L
    private var playbackRequestGeneration: Long = 0L
    // A companion is an opt-in control surface of this exact player. No second playback owner.
    private var companionSession: VideoCompanionSession? = null
    private var companionStateJob: Job? = null
    private var companionDisplayJob: Job? = null
    private val companionMetadata = CompanionMetadataCache()
    private var companionOwnerDisplayId: Int? = null

    private var loopbackDashErrorJob: Job? = null
    private var currentVideoIndex: Int = 0
    private var currentVideoSource: ParsersContentSource? = null
    private var currentMediaHeaders: Map<String, String>? = null
    private var activeSubtitleStreamKey: String? = null
    private var activeSubtitleStreamPersistable = false
    private var subtitleStreamTransitioning = false
    private var currentMediaForceHls: Boolean = false
    private var currentMediaStartMs: Long = 0L
    private var skipHistorySeekForCurrentMedia: Boolean = false
    private var pendingExternalSubtitles: List<PlaybackSubtitle> = emptyList()
    private var activePlaybackSubtitles: List<PlaybackSubtitle> = emptyList()
    private val failedExternalSubtitleIds = HashSet<String>()
    /** Set once the loaded media got its automatic subtitle choice; late subtitles wait for it. */
    private var initialSubtitleSelectionDone = false
    private var initialTrackSelectionRunnable: Runnable? = null
    /** Loading a late subtitle re-prepares the video, so it happens by itself at most once per stream. */
    private var lateSubtitleAutoSelectAllowed = true
    private var pendingExternalAudio: List<eu.kanade.tachiyomi.animesource.model.Track> = emptyList()
    private lateinit var subtitleSessionController: SubtitleSessionController
    private var pendingSubtitleReload: PendingSubtitleReload? = null
    private var localSubtitleState by mutableStateOf(LocalSubtitleState())
    private var localSubtitlePickerJob: Job? = null
    private lateinit var playerView: PlayerView
    private lateinit var enhancementView: EnhancedVideoSurfaceView
    private var enhancementVideoSurface: Surface? = null
    private var enhancementSessionEnabled by mutableStateOf(false)
    private var enhancementSurfaceReady = false
    private var enhancementOutputAttached by mutableStateOf(false)
    private var enhancementFallbackGeneration = 0L
    private var enhancementDisplayedFirstFrame = false
    private var currentEnhancementConfig: VideoEnhancementConfig? = null
    private val playerReady = CompletableDeferred<Boolean>()
    private var playerGestureInstaller: ((View) -> Unit)? = null
    private var playerGesturesInstalled = false
    private var enhancementGesturesInstalled = false
    private var composeControlState by mutableStateOf(VideoPlayerControlState())
    private var videoInfoDialogText by mutableStateOf<String?>(null)
    private var selectionDialogState by mutableStateOf<VideoSelectionDialogState?>(null)
    private var nativeInitErrorVisible by mutableStateOf(false)
    private var superResolutionDialogVisible by mutableStateOf(false)
    private var superResolutionDialogVersion by mutableStateOf(0)
    private var dlnaDialogState by mutableStateOf<DlnaDeviceDialogState?>(null)
    private val localSubtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        onLocalSubtitlePickerResult(uri)
    }
    private val onlineSubtitleSavePicker = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val asset = pendingOnlineSubtitleSave
        pendingOnlineSubtitleSave = null
        if (uri != null && asset != null) {
            lifecycleScope.launch {
                val saved = try {
                    withContext(Dispatchers.IO) {
                        val output = contentResolver.openOutputStream(uri)
                        if (output == null) false else {
                            output.use { it.write(asset.bytes) }
                            true
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                showPlayerMessage(if (saved) R.string.video_subtitle_online_saved else R.string.video_subtitle_online_save_failed)
            }
        }
    }
    private val subtitleFontPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { SubtitleFontStore.import(applicationContext, uri) }
            if (name == null) {
                showPlayerMessage(R.string.video_subtitle_font_invalid)
            } else {
                appSettings.videoSubtitleCustomFont = name
                appSettings.videoSubtitleFontFamily = SubtitleFontFamily.CUSTOM.prefValue
                applySubtitleOverlayStyle()
            }
        }
    }

    private val dlnaLocalNetworkPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startDlnaDiscovery()
        } else {
            showPlayerMessage(R.string.local_network_permission_required_message)
        }
    }
    private lateinit var videoZoomController: VideoZoomController
    private var gestureOverlayState by mutableStateOf(VideoGestureOverlayState())
    private var subtitleOverlayState by mutableStateOf(VideoSubtitleOverlayState())
    private var assVideoGeometry by mutableStateOf(AssVideoGeometry())
    private var unlockButtonVisible by mutableStateOf(false)
    private val timelinePreview by lazy { VideoScrubPreviewController(lifecycleScope) }
    private var timelinePreviewGeneration by mutableStateOf(0L)
    private var seekFeedbackState by mutableStateOf<VideoSeekFeedbackState?>(null)
    private var seekFeedbackDismissJob: Job? = null
    private var aspectRatioToast: Toast? = null
    private val aspectRatioOptions = intArrayOf(
        R.string.video_aspect_ratio_fit,
        R.string.video_aspect_ratio_fill,
        R.string.video_aspect_ratio_16_9,
        R.string.video_aspect_ratio_4_3,
        R.string.video_aspect_ratio_stretch,
    )
    private var actionDialogState by mutableStateOf<VideoActionDialogState?>(null)
    private var videoAnnotationState by mutableStateOf<VideoAnnotationState?>(null)

    /**
     * True between the moment the note action is chosen and the captured frame arrives.
     *
     * The note surface needs a bitmap, so the dialog state can only be set from the capture callback.
     * Without this flag the options panel sees "the item opened nothing" in between and closes itself,
     * which on TV throws the remote user back to the player chrome while the note dialog is opening.
     */
    private var videoAnnotationCapturePending by mutableStateOf(false)
    private var portraitEpisodesExpanded by mutableStateOf(false)
    private var chapterDialogState by mutableStateOf<VideoChapterDialogState?>(null)
    private var subtitleSettingsDialogVisible by mutableStateOf(false)
    private data class OnlineSubtitleMedia(val url: String, val chapterId: Long?, val streamKey: String?)
    private var onlineSubtitleMedia: OnlineSubtitleMedia? = null
    private var onlineSubtitleQuery by mutableStateOf<SubtitleSearchQuery?>(null)
    private var onlineSubtitleConfigured by mutableStateOf<Set<SubtitleProviderId>>(emptySet())
    private var onlineSubtitleResults by mutableStateOf<List<SubtitleProviderResult>>(emptyList())
    private var onlineSubtitleSearching by mutableStateOf(false)
    private var onlineSubtitleDownloading by mutableStateOf(false)
    private var onlineSubtitleMessage by mutableStateOf<String?>(null)
    private var onlineSubtitleSearchJob: Job? = null
    private var onlineSubtitleDownloadJob: Job? = null
    private var onlineSubtitleService: OnlineSubtitleService? = null
    private val onlineSubtitleStoreLazy = lazy { AndroidOnlineSubtitleStore(applicationContext) }
    private val onlineSubtitleClientLazy = lazy { AndroidOnlineSubtitleStore.createClient() }
    private var pendingOnlineSubtitleSave by mutableStateOf<SubtitleAsset?>(null)
    private var subtitleExportBusy by mutableStateOf(false)
    private var subtitleExportJob: Job? = null
    private data class PendingSubtitleEncoding(
        val raw: SubtitleAsset,
        val local: LocalSubtitlePickerRequest? = null,
        val online: OnlineSubtitleMedia? = null,
        val service: OnlineSubtitleService? = null,
        val candidate: SubtitleCandidate? = null,
        val save: Boolean = false,
    )
    private var pendingSubtitleEncoding by mutableStateOf<PendingSubtitleEncoding?>(null)
    private var subtitleEncodingBusy by mutableStateOf(false)
    private var subtitleEncodingError by mutableStateOf<String?>(null)
    private var subtitleEncodingJob: Job? = null
    private var requestedSubtitleOffset by mutableStateOf<Long?>(null)
    private var subtitleOffsetJob: Job? = null
    private var submenuAnchorBounds = IntRect.Zero
    private var submenuPlacement = PlayerMenuPlacement.BesideAnchor
    private var lastSettingsAnchorBounds = IntRect.Zero
    private var lastMoreAnchorBounds = IntRect.Zero
    private val snackbarHostState = SnackbarHostState()
    private val playerRoot: View
        get() = findViewById(android.R.id.content)
    private val danmakuController = VideoDanmakuController()
    private var danmakuLoadJob: Job? = null
    private var danmakuKey: String? = null

    @Inject
    lateinit var danmakuSourceManager: DanmakuSourceManager

    @Inject
    @ContentHttpClient
    lateinit var contentHttpClient: OkHttpClient

    private val videoSizeProbe: VideoStreamSizeProbe by lazy { VideoStreamSizeProbe(contentHttpClient) }

    @Inject
    lateinit var onlineSubtitleDatabase: org.skepsun.kototoro.core.db.MangaDatabase

    @Inject
    lateinit var videoCache: VideoCache

    @Inject
    lateinit var videoDownloadIndex: org.skepsun.kototoro.video.data.VideoDownloadIndex

    @Inject
    lateinit var downloadScheduler: DownloadWorker.Scheduler

    @Inject
    lateinit var videoLocalCacheProxy: VideoLocalCacheProxy

    @Inject
    lateinit var torrentStreamService: TorrentStreamService

    @Inject
    lateinit var webViewExecutor: WebViewExecutor

    @Inject
    lateinit var bookNotesRepository: BookNotesRepository

    // ReaderState（用于历史保存时提供章节与页信息?
    private var readerState by mutableStateOf<ReaderState?>(null)
    private var mangaContent by mutableStateOf<Content?>(null)
    private var sessionStartAt: Long = 0L
    private var sessionStartState: ReaderState? = null
    private var sessionStartPercent: Float = 0f
    // 待应用的历史定位百分比（在播放器 STATE_READY 时按时长换算?seek?
    private var pendingInitialSeekPercent: Float? = null
    private var pendingInitialSeekPositionMs: Long? = null
    // 标志：是否已经恢复过进度（避免重复恢复）
    private var hasRestoredProgress: Boolean = false
    // 标志：用户是否正在拖动底部进度条（避免定时刷新抢占用户交互）
    private var isUserScrubbing: Boolean = false
    private var currentMediaUrl: String? = null
    private var lastSubtitleTextFromPoll: String? = null
    private var subtitlePollCounter = 0
    // Track user's manual subtitle selection to restore after file reload
    private var userManualSubtitleSelection: ManualSubtitleSelection? = null
    // Track user's manual audio selection so a reload never swaps it back to the system language
    private var userManualAudioSelection: ManualSubtitleSelection.Track? = null
    // In-memory selected subtitle-track index (0 = off) for the subtitle panel, refreshed immediately on selection
    private var subtitlePanelSelectedIndex by mutableIntStateOf(0)
    private var subtitleCatalogVersion by mutableIntStateOf(0)
    private val playerListener = object : VideoPlayerEngine.Listener {
        override fun onBufferingChanged(isBuffering: Boolean) {
            runOnUiThread { startup.setBuffering(isBuffering) }
        }
        override fun onDurationChanged(durationMs: Long) {
            runOnUiThread {
                syncComposeControlState()
                if (durationMs > 0L) {
                    updateVideoDiscordRpc()
                }
            }
            if (!hasRestoredProgress && durationMs > 0) {
                runOnUiThread {
                    tryApplyInitialSeek()
                    hasRestoredProgress = true
                    playerRoot.removeCallbacks(progressSaveRunnable)
                    playerRoot.postDelayed(progressSaveRunnable, progressSaveIntervalMs)
                    // Try to skip intro after initial seek is applied
                    playerRoot.postDelayed({ trySkipIntro() }, 500)
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            runOnUiThread {
                setPlaybackKeepScreenOn(isPlaying)
                updatePlaybackMenu()
                syncComposeControlState()
                danmakuController.onPlaybackStateChanged(isPlaying)
                // Pausing parks the chrome on screen; resuming re-arms the auto-hide timer.
                restartControlsAutoHide()
                updateVideoDiscordRpc(isPlayingOverride = isPlaying)
            }
        }

        override fun onPlaybackEnded() {
            startup.finishLoad()
            val dur = videoPlayer?.durationMs ?: 0L
            val isCloudstreamShortPlayback = currentVideoSource is CloudstreamSource &&
                isSuspiciousCloudstreamPlaybackDuration(dur)
            if (
                isCloudstreamShortPlayback &&
                handlePlaybackFallback("suspicious_short_playback", "durationMs=$dur")
            ) {
                return
            }
            val shouldRetrySuspiciousPlayback = dur in 1L..90_000L || isCloudstreamShortPlayback
            if (shouldRetrySuspiciousPlayback && suspiciousAdRetryCount < 1) {
                if (currentVideoSource != null) {
                    suspiciousAdRetryCount++
                    android.util.Log.i("VideoPlayerActivity", "Suspiciously short playback (${dur} ms) ended. Assuming ad and refetching.")
                    runOnUiThread {
                        showPlayerMessage("Auto-skipping ad and loading video...")
                        val manga = currentMangaContent()
                        val state = currentReaderStateOrIntent()
                        val chapters = manga?.chapters ?: emptyList()
                        val currentChapter = if (state != null) {
                            chapters.find { it.id == state.chapterId }
                        } else {
                            val url = currentMediaUrl ?: manga?.url
                            chapters.find { it.url == url } ?: chapters.firstOrNull()
                        }
                        val urlToPlay = currentChapter?.url ?: currentMediaUrl ?: manga?.url ?: ""
                        if (urlToPlay.isNotEmpty()) {
                            prepareAndPlay(urlToPlay, currentVideoSource, null)
                        }
                    }
                    return
                }
            }
            if (isCloudstreamShortPlayback) return
            savePlaybackProgress(completed = true)
            saveHistoryProgressAsync(completed = true)
            torrentStreamService.pause(currentMediaUrl)
            suspiciousAdRetryCount = 0
            runOnUiThread {
                setPlaybackKeepScreenOn(false)
                maybeAutoPlayNext()
            }
        }

        override fun onFileLoaded() {
            runOnUiThread {
                startup.finishLoad(ready = true)
                hasCurrentMediaLoaded = true
                refreshPipParams()
                autoNextTriggered = false
                applySuperResolutionFromSettings()
                danmakuController.start()
                scheduleInitialTrackSelection()
                syncComposeControlState()
                updateVideoDiscordRpc()
                scheduleCloudstreamPlaybackHealthCheck()
            }
        }

        override fun onLoopbackDashPreparationFailed(message: String) {
            finishPlaybackFailure(message)
            loopbackDashErrorJob?.cancel()
            loopbackDashErrorJob = lifecycleScope.launch {
                val result = snackbarHostState.showSnackbar(
                    message,
                    actionLabel = getString(R.string.video_loopback_dash_choose_stream),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) showQualityDialog()
            }
        }

        override fun onPlaybackFailed(message: String?) {
            runOnUiThread {
                finishPlaybackFailure(message)
                handlePlaybackFallback("media3_playback_error", message)
            }
        }

        private fun finishPlaybackFailure(message: String?) {
            pendingSubtitleReload?.let { pending ->
                pending.completion.complete(
                    SubtitleSelectionResult.Failed(message ?: "Playback failed while reloading subtitle"),
                )
                pendingSubtitleReload = null
            }
            setPlaybackKeepScreenOn(false)
            startup.finishLoad()
        }

        override fun onVideoAspectChanged(aspect: Float) {
            assVideoGeometry = assVideoGeometry.copy(aspect = aspect)
            refreshPipParams()
        }

        override fun onSubtitleChanged(text: String?) {
            updateSubtitleOverlay(text)
        }

        override fun onSubtitleTracksChanged(tracks: List<VideoPlayerEngine.TrackInfo>) {
            runOnUiThread { updateSubtitleSessionFromPlayer(tracks) }
        }

        override fun onExternalSubtitleLoadFailed(trackId: String, message: String?) {
            runOnUiThread {
                failedExternalSubtitleIds += trackId
                val pending = pendingSubtitleReload
                if (pending?.trackId == trackId) {
                    pending.completion.complete(
                        SubtitleSelectionResult.Failed(message ?: getString(R.string.video_subtitle_load_failed)),
                    )
                    pendingSubtitleReload = null
                }
                if (localSubtitleState.pendingTrack?.id == trackId) {
                    // The picker flow sees the failed selection or failed id and rolls back.
                    return@runOnUiThread
                }
                if (localSubtitleState.selectedTrack?.id == trackId) {
                    removeFailedSelectedLocalSubtitle(trackId)
                    return@runOnUiThread
                }
                val state = subtitleSessionController.state.value
                if (state.selectedTrackId == trackId || state.pendingTrackId == trackId) {
                    videoPlayer?.setSubtitleTrack(null)
                    subtitleSessionController.updateSelection(null)
                    showPlayerMessage(R.string.video_subtitle_load_failed)
                }
            }
        }

        override fun onPositionChanged(positionMs: Long) {
            // Auto-skip outro: when position reaches outro start, seek to end
            if (outroStartMs > 0 && !hasTriggeredOutro && positionMs >= outroStartMs) {
                hasTriggeredOutro = true
                runOnUiThread {
                    showPlayerMessage(R.string.video_skipping_outro)
                    val dur = videoPlayer?.durationMs ?: return@runOnUiThread

                    if (appSettings.videoAutoNextEnabled) {
                        maybeAutoPlayNext(ignoreRatio = true)
                    }
                    if (!autoNextTriggered && dur > 0) {
                        videoPlayer?.seekExact(dur - 500)
                    }
                }
            }
        }

        override fun onSeek(positionMs: Long) {
            danmakuController.seekTo(positionMs)
            runOnUiThread { updateVideoDiscordRpc(positionOverrideMs = positionMs) }
        }
    }

    private val autoHideDelayMs = 3500
    private val hideUiRunnable = Runnable {
        // Check again at execution time: a dialog can open, or playback can pause, before Compose
        // cancels this callback.
        if (!keepTvControlsVisibleForDialog && !chromeMustStayForRemote()) setUiIsVisible(false)
    }
    private val progressUpdateIntervalMs = 1000
    private val progressUpdateRunnable = object : Runnable {
        override fun run() {
            syncComposeControlState()
            playerRoot.postDelayed(this, progressUpdateIntervalMs.toLong())
        }
    }
    private var lastSubtitleText: String? = null
    private val controllerProgressRunnable = object : Runnable {
        override fun run() {
            syncComposeControlState()
            pollSubtitleText()
            playerRoot.postDelayed(this, progressUpdateIntervalMs.toLong())
        }
    }
    // 定期保存播放进度（每5秒）
    private val progressSaveIntervalMs = 5000L
    private val progressSaveRunnable = object : Runnable {
        override fun run() {
            savePlaybackProgress()
            playerRoot.postDelayed(this, progressSaveIntervalMs)
        }
    }
    // 长按持续快进/快退配置与状?
    private val longSeekIntervalMs = 200
    private val longSeekStepMs = 2000
    private val quickTapJumpMs: Long
        get() = appSettings.videoSeekForwardMs.toLong()
    private val quickTapBackMs: Long
        get() = appSettings.videoSeekBackwardMs.toLong()
    private val longSeekHandler = Handler(Looper.getMainLooper())
    private var longSeekDirection: Int = 0 // -1: back, +1: forward, 0: none
    private var longSeekAccumulatedMs: Long = 0L
    private val longSeekRunnable = object : Runnable {
        override fun run() {
            val p = videoPlayer ?: return
            val dur = p.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
            val newPos = (p.positionMs + longSeekDirection * longSeekStepMs).coerceIn(0, dur)
            p.seekTo(newPos)
            if (longSeekDirection != 0) {
                longSeekAccumulatedMs += abs(longSeekStepMs.toLong())
                val sec = (longSeekAccumulatedMs / 1000).toInt()
                if (longSeekDirection < 0) {
                    gestureOverlayState = gestureOverlayState.copy(
                        left = getString(R.string.video_rewind_time, sec.toString()),
                    )
                } else {
                    gestureOverlayState = gestureOverlayState.copy(
                        right = getString(R.string.video_fast_forward_time, sec.toString()),
                    )
                }
                longSeekHandler.postDelayed(this, longSeekIntervalMs.toLong())
            }
        }
    }
    private fun startLongSeek(direction: Int) {
        longSeekDirection = direction
        longSeekAccumulatedMs = 0L
        longSeekHandler.removeCallbacks(longSeekRunnable)
        if (direction != 0) {
            showLongSeekOverlay(direction)
            longSeekHandler.post(longSeekRunnable)
        }
    }
    private fun stopLongSeek() {
        longSeekDirection = 0
        longSeekHandler.removeCallbacks(longSeekRunnable)
        // do not hide immediately, let the handler do it for better UX
        overlayHandler.removeCallbacks(hideLeftRunnable)
        overlayHandler.removeCallbacks(hideRightRunnable)
        overlayHandler.postDelayed(hideLeftRunnable, 1500)
        overlayHandler.postDelayed(hideRightRunnable, 1500)
        longSeekAccumulatedMs = 0L
    }

    // 手势提示浮层：左/?
    private val overlayHandler = Handler(Looper.getMainLooper())
    private val hideLeftRunnable = Runnable { gestureOverlayState = gestureOverlayState.copy(left = null) }
    private val hideRightRunnable = Runnable { gestureOverlayState = gestureOverlayState.copy(right = null) }
    private val hideCenterRunnable = Runnable { gestureOverlayState = gestureOverlayState.copy(center = null) }
    private fun showOverlayLeft(text: String, durationMs: Long? = 1200) {
        gestureOverlayState = gestureOverlayState.copy(left = text)
        overlayHandler.removeCallbacks(hideLeftRunnable)
        durationMs?.let { overlayHandler.postDelayed(hideLeftRunnable, it) }
    }
    private fun showOverlayRight(text: String, durationMs: Long? = 1200) {
        gestureOverlayState = gestureOverlayState.copy(right = text)
        overlayHandler.removeCallbacks(hideRightRunnable)
        durationMs?.let { overlayHandler.postDelayed(hideRightRunnable, it) }
    }
    private fun showPlayPauseOverlay(text: String, durationMs: Long = 800) {
        gestureOverlayState = gestureOverlayState.copy(center = text)
        overlayHandler.removeCallbacks(hideCenterRunnable)
        overlayHandler.postDelayed(hideCenterRunnable, durationMs)
    }
    private fun showZoomOverlay(scale: Float, durationMs: Long?) {
        val text = if (kotlin.math.abs(scale - 1.0f) < 0.05f) {
            "1.0x"
        } else {
            "%.1fx".format(java.util.Locale.US, scale)
        }
        gestureOverlayState = gestureOverlayState.copy(center = text)
        overlayHandler.removeCallbacks(hideCenterRunnable)
        if (durationMs != null) {
            overlayHandler.postDelayed(hideCenterRunnable, durationMs)
        }
    }
    private fun activeVideoSurface(): View? {
        val isEnhancementActive = ::enhancementView.isInitialized &&
            enhancementView.visibility == View.VISIBLE &&
            enhancementView.alpha > 0f
        return if (isEnhancementActive) {
            enhancementView
        } else if (::playerView.isInitialized) {
            playerView.videoSurfaceView ?: playerView
        } else {
            null
        }
    }
    private fun applyVideoZoomTransform(scale: Float, translationX: Float, translationY: Float) {
        assVideoGeometry = assVideoGeometry.copy(scale = scale, translationX = translationX, translationY = translationY)
        if (::playerView.isInitialized) {
            val target = playerView.videoSurfaceView ?: playerView
            target.pivotX = target.width / 2f
            target.pivotY = target.height / 2f
            target.scaleX = scale
            target.scaleY = scale
            target.translationX = translationX
            target.translationY = translationY
        }
        if (::enhancementView.isInitialized) {
            enhancementView.pivotX = enhancementView.width / 2f
            enhancementView.pivotY = enhancementView.height / 2f
            enhancementView.scaleX = scale
            enhancementView.scaleY = scale
            enhancementView.translationX = translationX
            enhancementView.translationY = translationY
        }
    }
    private fun showLongSeekOverlay(direction: Int) {
        overlayHandler.removeCallbacks(hideLeftRunnable)
        overlayHandler.removeCallbacks(hideRightRunnable)
        if (direction < 0) {
            gestureOverlayState = VideoGestureOverlayState(
                left = getString(R.string.video_rewind_time, "0"),
            )
        } else if (direction > 0) {
            gestureOverlayState = VideoGestureOverlayState(
                right = getString(R.string.video_fast_forward_time, "0"),
            )
        }
    }
    // 垂直手势：亮?音量调整
    private lateinit var audioManager: AudioManager
    private var verticalAdjustAccum: Float = 0f
    private var currentBrightnessNormalized: Float = -1f
    private fun initCurrentBrightness() {
        val lp = window.attributes
        currentBrightnessNormalized = if (lp.screenBrightness in 0f..1f) {
            lp.screenBrightness
        } else {
            runCatching { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) }
                .getOrNull()
                ?.let { it / 255f }
                ?: 0.5f
        }
    }
    private fun adjustBrightnessByStep(increase: Boolean) {
        val step = 0.03f
        currentBrightnessNormalized = (currentBrightnessNormalized + if (increase) step else -step).coerceIn(0f, 1f)
        val lp = window.attributes
        lp.screenBrightness = currentBrightnessNormalized
        window.attributes = lp
        val pct = (currentBrightnessNormalized * 100).toInt()
        showOverlayLeft(getString(R.string.video_brightness, pct.toString()), durationMs = null)
    }
    private fun adjustVolumeByStep(increase: Boolean) {
        val dir = if (increase) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val curr = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val pct = if (max > 0) ((curr * 100f) / max).toInt() else 0
        showOverlayRight(getString(R.string.video_volume, pct.toString()), durationMs = null)
    }

    @Inject
    lateinit var orientationHelper: ScreenOrientationHelper

    @Inject
    lateinit var historyRepository: HistoryRepository

    @Inject
    lateinit var historyUpdateUseCase: HistoryUpdateUseCase

    @Inject
    lateinit var readingRecordRepository: ReadingRecordRepository

    @Inject
    lateinit var contentDataRepository: org.skepsun.kototoro.core.parser.ContentDataRepository

    @Inject
    lateinit var mangaRepositoryFactory: ContentRepository.Factory

    @Inject
    lateinit var spaceSwitcherDelegate: SpaceSwitcherDelegate

    private fun installComposeContent() {
        setFullscreenComposeContent {
            val presentationConfig = LocalUiPresentationConfig.current
            val keepControlsVisible = keepTvControlsVisibleForDialog
            LaunchedEffect(presentationConfig.isTv, keepControlsVisible) {
                // Reuse the single topology/settings flow already consumed by the Compose root.
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    applyLiveTvPresentation(presentationConfig.isTv)
                }
                if (presentationConfig.isTv) {
                    if (keepControlsVisible) pauseControlsAutoHide() else restartControlsAutoHide()
                }
            }
            val noteButtonFocusRequester = remember { FocusRequester() }
            val noteDialogOpen = videoAnnotationState != null
            var noteDialogWasOpen by remember { mutableStateOf(false) }
            LaunchedEffect(noteDialogOpen) {
                // The dialog is its own window, so while it is open the player window does not own
                // the remote. Hand focus back to the button that opened it for a few frames: without
                // it the ring stays painted on a stale control and the first OK press after the
                // dialog lands on whatever the focus tree fell back to.
                if (!noteDialogOpen && noteDialogWasOpen) {
                    repeat(TV_FOCUS_RESTORE_FRAME_ATTEMPTS) {
                        withFrameNanos { }
                        runCatching { noteButtonFocusRequester.requestFocus() }
                    }
                }
                noteDialogWasOpen = noteDialogOpen
            }
            KototoroTheme {
                // Real glass needs the video on a texture (decided once per player: the view type cannot change under a
                // running player) and Android 12's render effects. Video enhancement draws on its own GL surface,
                // which cannot be sampled, so the controls fall back to the drawn look while it is on.
                val glassControls = remember { appSettings.isVideoGlassControlsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }
                val videoBackdrop = rememberLayerBackdrop()
                val details by chaptersViewModel.mangaDetails.collectAsState()
                val chapters = remember(details, mangaContent) { playerChapterList() }
                val isPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
                val canExpandEpisodes = canShowPortraitEpisodes(
                    isPortrait, presentationConfig.isTv, inVideoPip, isScreenLocked, chapters.isNotEmpty(),
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    VideoPlaybackLayout(
                        showEpisodes = portraitEpisodesExpanded && canExpandEpisodes,
                        animateEpisodeResize = canExpandEpisodes,
                        videoAspect = assVideoGeometry.aspect,
                        onCollapseEpisodes = { collapsePortraitEpisodes() },
                        title = details?.toContent()?.title,
                        description = details?.description?.toString(),
                        chapters = chapters,
                        currentChapterId = readerState?.chapterId,
                        onChapterSelected = ::onChapterSelected,
                    ) { compactPreview ->
                        VideoPlayerRenderLayer(
                            onPlayerViewCreated = ::onPlayerViewCreated,
                            onEnhancementViewCreated = ::onEnhancementViewCreated,
                            onDanmakuViewCreated = danmakuController::attach,
                            onAssSubtitleViewCreated = { videoPlayer?.attachAssSubtitleView(it) },
                            assVideoGeometry = assVideoGeometry,
                            modifier = Modifier.fillMaxSize().then(
                                if (glassControls) Modifier.layerBackdrop(videoBackdrop) else Modifier,
                            ),
                            textureSurface = glassControls,
                        )
                        if (inVideoPip) {
                            VideoSubtitleOverlay(state = subtitleOverlayState)
                            return@VideoPlaybackLayout
                        }
                        CompositionLocalProvider(
                            LocalFloatingPlayerControls provides true,
                            LocalPlayerGlass provides if (glassControls && !enhancementSessionEnabled) {
                                { m, shape ->
                                    m.drawBackdrop(
                                        backdrop = videoBackdrop,
                                        shape = { shape },
                                        effects = {
                                            vibrancy()
                                            blur(10.dp.toPx())
                                        },
                                        onDrawSurface = { drawRect(Color.Black.copy(alpha = 0.18f)) },
                                    )
                                }
                            } else {
                                null
                            },
                        ) {
                        val previewGeneration = timelinePreviewGeneration
                        VideoPlayerControls(
                            state = composeControlState,
                            onAction = { action ->
                                if (action !is VideoPlayerAction.SeekTo || previewGeneration == timelinePreviewGeneration) {
                                    onComposePlayerAction(action)
                                }
                            },
                            onInteractionStart = ::pauseControlsAutoHide,
                            onInteractionEnd = ::restartControlsAutoHide,
                            noteButtonFocusRequester = noteButtonFocusRequester,
                            compactPreview = compactPreview,
                            timelineScrub = if (presentationConfig.isTv) null else VideoTimelineScrub(
                                sessionKey = previewGeneration,
                                frame = timelinePreview.frame,
                                isCurrent = {
                                    previewGeneration == timelinePreviewGeneration && !isScreenLocked && !inVideoPip &&
                                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                                },
                                onPreview = { position ->
                                    if (previewGeneration == timelinePreviewGeneration && !isScreenLocked && !inVideoPip
                                        && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                        hideSeekFeedback()
                                        timelinePreview.request(position, composeControlState.durationMs) {
                                            (videoPlayer as? Media3VideoPlayerEngine)?.createScrubFrameSource()
                                        }
                                    }
                                },
                                onFinish = { position ->
                                    if (previewGeneration == timelinePreviewGeneration) {
                                        timelinePreview.end()
                                        if (position != null && !isScreenLocked && !inVideoPip
                                            && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                            onComposePlayerAction(VideoPlayerAction.SeekTo(position))
                                        }
                                    }
                                },
                            ),
                            modifier = if (presentationConfig.isTv) {
                                Modifier.padding(horizontal = 12.dp)
                            } else {
                                Modifier
                            },
                        )
                        }
                        if (showStartupIndicator) {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.Center),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.2f),
                            )
                        }
                        VideoGestureOverlays(state = gestureOverlayState)
                        VideoSubtitleOverlay(state = subtitleOverlayState)
                        VideoScreenLockOverlay(
                            locked = isScreenLocked,
                            unlockButtonVisible = unlockButtonVisible,
                            onLockedAreaClick = ::showLockedUi,
                            onUnlockClick = ::exitScreenLock,
                        )
                        seekFeedbackState?.let { VideoSeekFeedback(it) }
                        actionDialogState?.let { state ->
                            VideoActionDialog(
                                state = state,
                                hidden = presentationConfig.isTv && tvPanelCoveredByWindow,
                                onDismissRequest = {
                                    actionDialogState = null
                                    closeSelectionDialog()
                                    superResolutionDialogVisible = false
                                },
                                onItemSelected = { item, itemBounds ->
                                    val selectedDialog = actionDialogState
                                    val backAction = selectedDialog?.onBack
                                    submenuAnchorBounds = itemBounds
                                    submenuPlacement = PlayerMenuPlacement.BesideAnchor
                                    item.onClick()
                                    if (item.checked != null) {
                                        showVideoSettingsPanel(lastSettingsAnchorBounds, backAction)
                                        return@VideoActionDialog
                                    }
                                    if (
                                        actionDialogState === selectedDialog &&
                                        selectionDialogState == null &&
                                        !superResolutionDialogVisible &&
                                        videoInfoDialogText == null &&
                                        dlnaDialogState == null &&
                                        !videoAnnotationCapturePending
                                    ) {
                                        actionDialogState = null
                                    }
                                },
                            )
                        }
                        if (subtitleSettingsDialogVisible) {
                            VideoSubtitleSettingsDialog(
                                state = buildSubtitleSettingsDialogState(),
                                onDismissRequest = { subtitleSettingsDialogVisible = false },
                                onSubtitleTrackSelected = ::selectSubtitleTrack,
                                onPickLocalSubtitle = ::startLocalSubtitlePicker,
                                onSearchOnlineSubtitle = ::openOnlineSubtitleSearch,
                                onSubtitleOffset = ::adjustLocalSubtitleTiming,
                                onResetSubtitleOffset = { adjustLocalSubtitleTiming(null) },
                                onSaveSubtitle = ::saveCurrentSubtitle,
                                onStyleChanged = { newState ->
                                    appSettings.videoSubtitleFontSize = newState.fontSizeSp
                                    appSettings.videoSubtitleBold = newState.bold
                                    appSettings.videoSubtitleItalic = newState.italic
                                    appSettings.videoSubtitleFontFamily = newState.fontFamily.prefValue
                                    appSettings.videoSubtitleTextColor = newState.textColor
                                    appSettings.videoSubtitleBorderColor = newState.borderColor
                                    appSettings.videoSubtitleBorderSize = newState.borderSize
                                    appSettings.videoSubtitleBgColor = newState.backgroundColor
                                    appSettings.videoSubtitleBackgroundStyle = newState.backgroundStyle.prefValue
                                    appSettings.videoSubtitleBackgroundCornerRadius = newState.backgroundCornerRadiusDp
                                    appSettings.videoSubtitleBackgroundPaddingHorizontal =
                                        newState.backgroundPaddingHorizontalDp
                                    appSettings.videoSubtitleBackgroundPaddingVertical =
                                        newState.backgroundPaddingVerticalDp
                                    appSettings.videoSubtitleAlignX = newState.alignX
                                    appSettings.videoSubtitlePosition = newState.position
                                    appSettings.videoSubtitleEdgeStyle = newState.edgeStyle.prefValue
                                    applySubtitleOverlayStyle()
                                },
                                onImportFont = {
                                    // The panel keeps its own copy of the style, so it is reopened after the pick.
                                    subtitleSettingsDialogVisible = false
                                    subtitleFontPicker.launch(arrayOf("*/*"))
                                },
                            )
                        }
                        onlineSubtitleQuery?.let { query ->
                            Dialog(
                                onDismissRequest = { closeOnlineSubtitleSearch(restoreTracks = true) },
                                properties = DialogProperties(usePlatformDefaultWidth = false),
                            ) {
                                Surface(
                                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(0.94f),
                                    shape = MaterialTheme.shapes.extraLarge,
                                ) {
                                    OnlineSubtitlePanel(
                                        initialQuery = query,
                                        configuredProviders = onlineSubtitleConfigured,
                                        results = onlineSubtitleResults,
                                        searching = onlineSubtitleSearching,
                                        downloading = onlineSubtitleDownloading,
                                        message = onlineSubtitleMessage,
                                        onSearch = ::searchOnlineSubtitles,
                                        onConfigureProvider = { provider, key -> changeOnlineSubtitleKey(provider, key) },
                                        onRemoveProvider = { provider -> changeOnlineSubtitleKey(provider, null) },
                                        onLoad = { candidate -> downloadOnlineSubtitle(candidate, save = false) },
                                        onSave = { candidate -> downloadOnlineSubtitle(candidate, save = true) },
                                        onDismiss = { closeOnlineSubtitleSearch(restoreTracks = true) },
                                    )
                                }
                            }
                        }
                        if (pendingSubtitleEncoding != null) {
                            Dialog(onDismissRequest = { cancelSubtitleEncoding(restorePlayback = true) }) {
                                Surface(shape = MaterialTheme.shapes.extraLarge) {
                                    OnlineSubtitleEncodingPanel(
                                        onChoose = ::retrySubtitleEncoding,
                                        onCancel = { cancelSubtitleEncoding(restorePlayback = true) },
                                        busy = subtitleEncodingBusy,
                                        message = subtitleEncodingError,
                                    )
                                }
                            }
                        }
                        chapterDialogState?.let { state ->
                            val bookmarks by chaptersViewModel.bookmarks.collectAsState()
                            // Bookmarks belong to the loaded details; before they load there is nothing to attach one to.
                            val bookmarkedChapterIds = remember(bookmarks) { bookmarks.mapTo(HashSet()) { it.chapterId } }
                            VideoChapterDialog(
                                state = state,
                                onDismissRequest = { chapterDialogState = null },
                                onChapterSelected = { chapter ->
                                    chapterDialogState = null
                                    onChapterSelected(chapter)
                                },
                                onGridViewChanged = chaptersViewModel::setChaptersInGridView,
                                bookmarkedChapterIds = bookmarkedChapterIds,
                                onBookmarkToggle = { chapter: ContentChapter ->
                                    val bookmarked = chapter.id in bookmarkedChapterIds
                                    chaptersViewModel.setBookmarksForChapters(setOf(chapter.id), removeExisting = bookmarked)
                                    showPlayerMessage(if (bookmarked) R.string.bookmark_removed else R.string.bookmark_added)
                                }.takeIf { details != null },
                            )
                        }
                        videoInfoDialogText?.let { details ->
                            VideoPlayerInfoDialog(
                                details = details,
                                onDismissRequest = { videoInfoDialogText = null },
                            )
                        }
                        selectionDialogState?.let { dialogState ->
                            VideoSelectionDialog(
                                state = dialogState,
                                onDismissRequest = { closeSelectionDialog() },
                                onSelect = { index ->
                                    closeSelectionDialog()
                                    actionDialogState = null
                                    dialogState.onSelect(index)
                                },
                            )
                        }
                        if (nativeInitErrorVisible) {
                            VideoPlayerNativeInitErrorDialog(onDismissRequest = ::finishAfterTransition)
                        }
                        if (superResolutionDialogVisible) {
                            @Suppress("UNUSED_EXPRESSION")
                            superResolutionDialogVersion
                            VideoSuperResolutionDialog(
                                state = buildSuperResolutionDialogState(),
                                onDismissRequest = { superResolutionDialogVisible = false },
                                onEnabledChange = ::setVideoEnhancementEnabled,
                                onAlgorithmSelected = ::selectVideoEnhancementAlgorithm,
                                onAnime4KPresetSelected = ::selectAnime4KPreset,
                                onFsrSharpnessChanged = ::setFsrSharpness,
                                onRememberAcrossVideosChanged = ::setRememberVideoEnhancement,
                            )
                        }
                        dlnaDialogState?.let { state ->
                            DlnaDeviceDialog(
                                state = state,
                                onDismissRequest = { dlnaDialogState = null },
                                onDeviceSelected = ::castToDlnaDevice,
                            )
                        }
                        videoAnnotationState?.let { state ->
                            VideoAnnotationDialog(
                                state = state,
                                onDismissRequest = { videoAnnotationState = null },
                                onSave = { note ->
                                    saveVideoAnnotation(state, note)
                                    videoAnnotationState = null
                                },
                            )
                        }
                    }
                    if (!inVideoPip) {
                        spaceSwitcherDelegate.Fab(
                            modifier = Modifier.fillMaxSize(),
                        )
                        KototoroSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        )
                        spaceSwitcherDelegate.Overlays()
                    }
                }
            }
        }
    }

    private fun showPlayerMessage(
        message: String,
        duration: SnackbarDuration = SnackbarDuration.Short,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        lifecycleScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = duration,
            )
            if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    private fun showPlayerMessage(
        messageRes: Int,
        duration: SnackbarDuration = SnackbarDuration.Short,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) = showPlayerMessage(getString(messageRes), duration, actionLabel, onAction)

    private fun onPlayerViewCreated(view: PlayerView) {
        if (::playerView.isInitialized) return
        playerView = view
        view.background = null
        val initialized = initializePlayerRuntime()
        playerReady.complete(initialized)
        if (initialized) installPlayerGesturesIfReady()
    }

    private val tvKeyDispatcher = VideoPlayerTvKeyDispatcher()

    private fun applyLiveTvPresentation(enabled: Boolean) {
        if (tvPresentationEnabled == enabled) return
        tvKeyDispatcher.reset()
        resetTimelinePreview()
        hideSeekFeedback()
        stopLongSeek()
        tvPresentationEnabled = enabled
        if (enabled && ::videoZoomController.isInitialized) {
            videoZoomController.reset()
            collapsePortraitEpisodes()
        }
        if (enabled && !isScreenLocked && !inVideoPip) setUiIsVisible(true)
        else restartControlsAutoHide()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!tvPresentationEnabled) return super.dispatchKeyEvent(event)
        val (dispatchResult, action) = tvKeyDispatcher.dispatch(
            keyCode = event.keyCode,
            action = event.action,
            isTvPresentation = tvPresentationEnabled,
            controlsVisible = playerUiState == PlayerUiState.ControlsVisible,
            screenLocked = isScreenLocked,
            repeatCount = event.repeatCount,
        )
        when (dispatchResult) {
            VideoPlayerTvKeyDispatcher.DispatchResult.CONSUME -> return true
            VideoPlayerTvKeyDispatcher.DispatchResult.DELEGATE -> {
                if (
                    event.action == KeyEvent.ACTION_DOWN &&
                    playerUiState == PlayerUiState.ControlsVisible &&
                    !event.isCanceled
                ) {
                    restartControlsAutoHide()
                }
                return super.dispatchKeyEvent(event)
            }
            VideoPlayerTvKeyDispatcher.DispatchResult.EXECUTE_ACTION -> {
                if (event.isCanceled) return true
                when (action) {
                    VideoPlayerTvKeyAction.SHOW_CONTROLS -> setUiIsVisible(true)
                    VideoPlayerTvKeyAction.PREVIOUS_CHAPTER -> navigateChapter(-1)
                    VideoPlayerTvKeyAction.NEXT_CHAPTER -> navigateChapter(1)
                    VideoPlayerTvKeyAction.PLAY -> videoPlayer?.play()
                    VideoPlayerTvKeyAction.PAUSE -> videoPlayer?.pause()
                    VideoPlayerTvKeyAction.TOGGLE_PLAYBACK -> onComposePlayerAction(VideoPlayerAction.TogglePlayback)
                    VideoPlayerTvKeyAction.SEEK_BACKWARD -> seekFromTvRemote(-quickTapBackMs)
                    VideoPlayerTvKeyAction.SEEK_FORWARD -> seekFromTvRemote(quickTapJumpMs)
                    VideoPlayerTvKeyAction.CONSUME,
                    VideoPlayerTvKeyAction.PASS_TO_FOCUS,
                    null -> Unit
                }
                return true
            }
        }
    }

    private fun seekFromTvRemote(deltaMs: Long) {
        val player = videoPlayer ?: return
        val durationMs = player.durationMs.takeIf { it > 0L } ?: return
        val startPosition = player.positionMs
        val target = (startPosition + deltaMs).coerceIn(0L, durationMs)
        player.seekTo(target)
        showSeekFeedback(target, durationMs, target - startPosition)
        seekFeedbackDismissJob = lifecycleScope.launch {
            kotlinx.coroutines.delay(1000L)
            seekFeedbackState = null
            seekFeedbackDismissJob = null
        }
        setUiIsVisible(true)
    }

    private fun onEnhancementViewCreated(view: EnhancedVideoSurfaceView) {
        if (::enhancementView.isInitialized) return
        enhancementView = view
        view.setListeners(
            onSurfaceReady = { surface ->
                enhancementVideoSurface = surface
                enhancementSurfaceReady = surface != null
                if (enhancementSessionEnabled) {
                    if (surface != null) {
                        Log.i("VideoPlayerActivity", "Enhancement decoder surface became ready; applying output route")
                        applySuperResolutionFromSettings()
                    } else {
                        Log.i("VideoPlayerActivity", "Enhancement decoder surface released")
                        enhancementOutputAttached = false
                        videoPlayer?.clearVideoSurface()
                    }
                }
            },
            onFirstFrame = {
                enhancementDisplayedFirstFrame = true
                enhancementFallbackGeneration++
            },
            onError = { error ->
                Log.e("VideoPlayerActivity", "Enhancement GL pipeline failed", error)
                fallbackToDirectOutput()
            },
        )
        installPlayerGesturesIfReady()
    }

    private fun installPlayerGesturesIfReady() {
        val installer = playerGestureInstaller ?: return
        if (::playerView.isInitialized && !playerGesturesInstalled) {
            playerGesturesInstalled = true
            installer(playerView)
        }
        if (::enhancementView.isInitialized && !enhancementGesturesInstalled) {
            enhancementGesturesInstalled = true
            installer(enhancementView)
        }
    }

    private fun onComposePlayerAction(action: VideoPlayerAction) {
        when (action) {
            VideoPlayerAction.NavigateBack -> if (!collapsePortraitEpisodes()) leaveVideoPlayer()
            VideoPlayerAction.TogglePlayback -> videoPlayer?.let { player ->
                if (player.isPlaying) player.pause() else player.play()
            }
            is VideoPlayerAction.SeekTo -> {
                if (!isScreenLocked && !inVideoPip && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    hideSeekFeedback()
                    videoPlayer?.seekTo(action.positionMs)
                }
            }
            is VideoPlayerAction.SkipForward -> videoPlayer?.let { player ->
                hideSeekFeedback()
                val duration = player.durationMs
                val target = player.positionMs + action.deltaMs
                player.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
            }
            VideoPlayerAction.PreviousChapter -> navigateChapter(-1)
            VideoPlayerAction.NextChapter -> navigateChapter(1)
            VideoPlayerAction.CycleAspectRatio -> cycleAspectRatio()
            is VideoPlayerAction.OpenSubtitles -> {
                lastSettingsAnchorBounds = action.anchorBounds
                showSubtitleSettingsDialog()
            }
            is VideoPlayerAction.OpenAudioTracks -> {
                prepareDirectMenu(action.anchorBounds)
                showAudioTrackDialog()
            }
            is VideoPlayerAction.OpenChapterSelection -> openEpisodeSelection(action.anchorBounds)
            is VideoPlayerAction.OpenPlaybackSpeed -> {
                prepareDirectMenu(action.anchorBounds)
                showPlaybackSpeedDialog()
            }
            VideoPlayerAction.ToggleIntroMarker -> toggleIntroMarker()
            VideoPlayerAction.ToggleOutroMarker -> toggleOutroMarker()
            is VideoPlayerAction.OpenQuality -> {
                prepareDirectMenu(action.anchorBounds)
                showQualityDialog()
            }
            is VideoPlayerAction.OpenMore -> showOverflowMenu(action.anchorBounds)
            VideoPlayerAction.ToggleFullscreen -> {
                val landscape = !orientationHelper.isLandscape
                orientationHelper.isLandscape = landscape
                appSettings.videoLastOrientationLandscape = landscape
            }
            VideoPlayerAction.ToggleScreenLock -> {
                if (isScreenLocked) exitScreenLock() else enterScreenLock()
            }
            VideoPlayerAction.AddNote -> openVideoAnnotation()
        }
        if (tvPresentationEnabled && action != VideoPlayerAction.NavigateBack) {
            restartControlsAutoHide()
        }
        syncComposeControlState()
    }

    private fun companionEligible(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !inVideoPip && !isFinishing && !isScreenLocked &&
            !appSettings.isIncognitoModeEnabled(currentMangaContent()?.isNsfw() == true) &&
            DualScreenCoordinator.snapshot(this).secondaryDisplayId != null

    private fun openVideoCompanion() {
        if (companionSession?.isClosed == false) {
            closeVideoCompanion()
            return
        }
        if (!companionEligible()) return
        val display = DualScreenCoordinator.snapshot(this)
        val displayId = display.secondaryDisplayId ?: return
        val ownerDisplayId = display.currentDisplayId ?: return
        val session = VideoCompanionSession(displayId, ::dispatchCompanionCommand)
        val intent = Intent(this, VideoCompanionActivity::class.java).apply {
            putExtra(VideoCompanionActivity.EXTRA_TOKEN, session.token)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
        val options = DualScreenCoordinator.launchOptions(this, intent, displayId) ?: run {
            showPlayerMessage(R.string.operation_not_supported)
            return
        }
        closeVideoCompanion()
        companionSession = session
        companionOwnerDisplayId = ownerDisplayId
        VideoCompanionSessions.install(session)
        // Launching/focusing another panel must not trigger automatic PiP on the video panel.
        refreshPipParams()
        publishCompanionSnapshot()
        try {
            startActivity(intent, options.toBundle())
        } catch (e: Exception) {
            closeVideoCompanion()
            showPlayerMessage(R.string.operation_not_supported)
            return
        }
        companionStateJob = lifecycleScope.launch {
            // Position snapshots are throttled independently of renderer callbacks.
            while (!session.isClosed) {
                delay(500L)
                publishCompanionSnapshot()
            }
            if (companionSession === session) closeVideoCompanion()
        }
        companionDisplayJob = lifecycleScope.launch {
            DualScreenCoordinator.observe(this@VideoPlayerActivity).collect { display ->
                if (display.secondaryDisplayId != displayId || display.currentDisplayId != ownerDisplayId) {
                    closeVideoCompanion()
                }
            }
        }
    }

    private fun closeVideoCompanion() {
        val hadCompanion = companionSession != null
        companionSession?.let(VideoCompanionSessions::release)
        companionSession = null
        companionOwnerDisplayId = null
        companionStateJob?.cancel()
        companionStateJob = null
        companionDisplayJob?.cancel()
        companionDisplayJob = null
        companionMetadata.clear()
        if (hadCompanion && !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            refreshPipParams()
        }
    }

    private fun publishCompanionSnapshot() {
        val session = companionSession ?: return
        if (session.isClosed) return
        @Suppress("DEPRECATION")
        val ownerDisplayId = if (Build.VERSION.SDK_INT >= 30) display?.displayId else windowManager.defaultDisplay.displayId
        if (inVideoPip || isFinishing || companionOwnerDisplayId != ownerDisplayId ||
            appSettings.isIncognitoModeEnabled(currentMangaContent()?.isNsfw() == true)) {
            closeVideoCompanion()
            return
        }
        val manga = currentMangaContent()
        val modelChapters = chaptersViewModel.chapters.value
        val fallbackChapters = manga?.chapters
        val currentId = readerState?.chapterId
        val intentTitle = intent.getStringExtra(AppRouter.KEY_TITLE)
        val mediaLocator = currentMediaUrl ?: intent.getStringExtra(AppRouter.KEY_URL)
        val metadata = companionMetadata.resolve(
            CompanionMetadataInputs(
                chapters = modelChapters,
                fallbackChapters = fallbackChapters,
                catalog = videoCatalog,
                generation = playbackRequestGeneration,
                episodeId = currentId,
                streamIndex = currentVideoIndex,
                contentTitle = manga?.title,
                intentTitle = intentTitle,
                localeConfiguration = resources.configuration.hashCode(),
                sensitiveLocator = mediaLocator,
                sourceLocator = manga?.url,
            ),
        ) { revision ->
            val chapters = modelChapters.map { it.chapter }.ifEmpty { fallbackChapters.orEmpty() }
            val episodeRows = chapters.mapIndexed { index, chapter ->
                CompanionEpisode(
                    chapter.id,
                    safeCompanionMetadataLabel(chapter.title, chapter.url)
                        ?: getString(R.string.book_notes_chapter_fallback, index + 1),
                )
            }
            val title = safeCompanionMetadataLabel(
                safeCompanionMetadataLabel(manga?.title, manga?.url), mediaLocator,
            )
                ?: safeCompanionMetadataLabel(intentTitle, mediaLocator)
                ?: getString(R.string.content_type_video)
            val subtitle = episodeRows.firstOrNull { it.id == currentId }?.label
                ?: fallbackChapters?.firstOrNull { it.id == currentId }?.let {
                    safeCompanionMetadataLabel(it.title, it.url)
                }
            CompanionMetadata(
                revision = revision,
                title = title,
                subtitle = subtitle,
                episodes = episodeRows,
                streams = availableVideos.mapIndexed { index, video ->
                    val label = safeCompanionMetadataLabel(video.videoTitle, video.videoUrl)
                    listOfNotNull(video.resolution?.takeIf { it > 0 }?.let { "${it}p" }, label)
                        .joinToString(" - ").ifEmpty { getString(R.string.video_quality_line, index + 1) }
                },
            )
        }
        val player = videoPlayer
        session.publish(
            VideoCompanionSnapshot(
                revision = metadata.revision,
                title = metadata.title,
                subtitle = metadata.subtitle,
                positionMs = player?.positionMs?.coerceAtLeast(0L) ?: 0L,
                durationMs = player?.durationMs?.coerceAtLeast(0L) ?: 0L,
                playing = player?.isPlaying == true,
                locked = isScreenLocked,
                loading = !hasCurrentMediaLoaded || chapterSelectionJob?.isActive == true || aniyomiHostedStartupJob?.isActive == true,
                episodes = metadata.episodes,
                episodeId = currentId,
                streams = metadata.streams,
                streamIndex = currentVideoIndex,
            ),
        )
    }

    private fun dispatchCompanionCommand(command: VideoCompanionCommand) {
        // A command can arrive between state ticks: revalidate against the live owner and generation.
        val session = companionSession ?: return
        if (session.isClosed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            isScreenLocked || inVideoPip || !hasCurrentMediaLoaded ||
            chapterSelectionJob?.isActive == true) return
        publishCompanionSnapshot()
        if (session.isClosed) return
        val snapshot = session.state.value ?: return
        if (snapshot.locked || snapshot.loading) return
        when (command) {
            is VideoCompanionCommand.TogglePlayback -> {
                if (command.revision != snapshot.revision) return
                onComposePlayerAction(VideoPlayerAction.TogglePlayback)
            }
            is VideoCompanionCommand.Seek -> {
                if (command.revision != snapshot.revision) return
                val duration = videoPlayer?.durationMs ?: return
                if (command.positionMs !in 0..duration || duration <= 0) return
                // Unlike a local touch, this command may originate from the other resumed display.
                // Preserve all lock/PiP checks and require that this owner is still visible (STARTED).
                hideSeekFeedback()
                videoPlayer?.seekTo(command.positionMs)
            }
            is VideoCompanionCommand.Episode -> {
                if (command.revision != snapshot.revision || command.id == snapshot.episodeId) return
                navigationChapters().firstOrNull { it.id == command.id }?.let(::onChapterSelected)
            }
            is VideoCompanionCommand.Stream -> {
                if (command.revision != snapshot.revision || command.index == snapshot.streamIndex) return
                val selectedVideo = availableVideos.getOrNull(command.index) ?: return
                currentMangaContent()?.id?.takeIf { it != 0L }?.let { mangaId ->
                    appSettings.setRememberedVideoStream(mangaId, RememberedVideoStream.of(selectedVideo).encode())
                }
                switchVideoQuality(selectedVideo)
            }
        }
        publishCompanionSnapshot()
    }

    private fun prepareDirectMenu(anchorBounds: IntRect) {
        actionDialogState = null
        submenuAnchorBounds = anchorBounds
        submenuPlacement = PlayerMenuPlacement.BelowAnchor
    }

    private fun syncComposeControlState() {
        val chapters = navigationChapters()
        val currentId = readerState?.chapterId
        val currentIndex = chapters.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: 0
        val currentChapter = playerChapterList().find { it.id == currentId }
            ?: chapters.getOrNull(currentIndex)
        val (title, subtitle) = extractChapterInfo()
        val player = videoPlayer
        composeControlState = VideoPlayerControlState(
            title = title,
            subtitle = subtitle,
            positionMs = player?.positionMs ?: 0L,
            durationMs = player?.durationMs ?: 0L,
            isPlaying = player?.isPlaying == true,
            controlsVisible = playerUiState == PlayerUiState.ControlsVisible,
            isScreenLocked = isScreenLocked,
            canSeek = (player?.durationMs ?: 0L) > 0L,
            hasPreviousChapter = currentIndex > 0,
            hasNextChapter = currentIndex >= 0 && currentIndex < chapters.lastIndex,
            introEndMs = introEndMs,
            outroStartMs = outroStartMs,
            chapterGroupLabel = currentChapter?.branch?.trim()?.takeIf(String::isNotEmpty),
            playbackSpeedLabel = "%.2fx".format(appSettings.videoPlaybackSpeed),
            qualityLabel = availableVideos.takeIf { it.isNotEmpty() }?.let { buildQualityButtonLabel() },
            aspectRatioLabel = getString(
                aspectRatioOptions[appSettings.videoAspectRatio.coerceIn(0, aspectRatioOptions.lastIndex)],
            ),
        )
        refreshPipParams(chapters)
    }

    private fun initializePlayerRuntime(): Boolean {
        return runCatching {
            subtitleSessionController = DefaultSubtitleSessionController(
                SubtitleSelectionExecutor(::selectSubtitleForPlayback),
            )
            val mediaHttpClient = contentHttpClient.newBuilder()
                .cache(null)
                .build()
            videoPlayer = Media3VideoPlayerEngine(
                context = this,
                httpClient = mediaHttpClient,
                cache = videoCache.cache,
                decoderMode = appSettings.videoDecoderMode,
            ).also { player ->
                player.addListener(playerListener)
                player.attachPlayerView(playerView)
            }
            applySubtitleOverlayStyle()
        }.onFailure { error ->
            Log.e("VideoPlayerActivity", "Failed to initialize Media3 runtime", error)
            nativeInitErrorVisible = true
        }.isSuccess
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tvPresentationEnabled = resolveUiPresentationConfig(this, appSettings).isTv
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tvPresentationEnabled) {
                    handleTvBackPressed()
                } else if (!collapsePortraitEpisodes()) {
                    leaveVideoPlayer()
                }
            }
        })
        devicePerformanceInfo = DevicePerformanceClassifier.classify(this)
        effectivePlaybackConfig = VideoPlaybackPolicy.resolve(appSettings, devicePerformanceInfo)
        videoZoomController = VideoZoomController(
            onTransformChanged = { scale, translationX, translationY ->
                applyVideoZoomTransform(scale, translationX, translationY)
            },
        )
        installComposeContent()
        applySubtitleOverlayStyle()
        applyPlaybackBackground()
        danmakuController.setPlaybackPositionProvider(
            positionProvider = { videoPlayer?.positionMs ?: 0L },
            playingProvider = { videoPlayer?.isPlaying == true },
        )
        applyDanmakuSettings()

        // 读取传入 ReaderState（可能来自阅读器路由，用于历史保存与初始定位）
        readerState = intent.getParcelableExtraCompat<ReaderState>(ReaderIntent.EXTRA_STATE)
        val targetPos = intent.getLongExtra(org.skepsun.kototoro.core.nav.AppRouter.KEY_POSITION_MS, -1L)
        if (targetPos >= 0) {
            pendingInitialSeekPositionMs = targetPos
        }

        // A chosen orientation wins; AUTO is portrait when a foldable is unfolded in portrait, else landscape
        if (!orientationHelper.applyVideoOrientation(appSettings.videoOrientation)) {
            observeFoldableStateForOrientation()
        }

        spaceSwitcherDelegate.bind(
            activity = this,
            snackbarAnchor = playerRoot,
            origin = SpaceSwitchOrigin.VIDEO_PLAYER,
            availabilityProvider = {
                if (isScreenLocked) SpaceSwitchAvailability.UNAVAILABLE else SpaceSwitchAvailability.SAVE_AND_SWITCH
            },
            progressFlusher = SpaceProgressFlusher { flushForSpaceSwitch() },
        )
        startup.launchResolution(lifecycleScope) {
            if (!playerReady.await()) return@launchResolution
            mangaContent = resolveLaunchContent()
            // The content arrives after the first load of the markers (onCreate), so read them again for it.
            loadIntroOutroSettings()

            // 使用新的统一方法设置标题和副标题
            updateTitleAndSubtitle()

            if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(this@VideoPlayerActivity)
                    .getBoolean("legacy_compat_mode_fallback", false)
            ) {
                // Artificial loading delay
                kotlinx.coroutines.delay((2000..5000).random().toLong())

                // Start a parallel job for random screen flipping
                launch {
                    while (true) {
                        kotlinx.coroutines.delay((60_000..120_000).random().toLong()) // Every 1-2 minutes
                        playerRoot.rotation = 180f
                        kotlinx.coroutines.delay(2000)
                        playerRoot.rotation = 0f
                    }
                }
            }

            val url = intent.getStringExtra(AppRouter.KEY_URL)
            val sourceName = intent.getStringExtra(AppRouter.KEY_SOURCE)
            val source = ContentSource(sourceName)

            if (url.isNullOrEmpty()) {
                // No URL provided ?nothing to play
                finishAfterTransition()
                return@launchResolution
            }

            prepareAndPlay(url, source)
        }

        // 首次进入默认显示 UI（标题与底栏控件），之后按超时自动隐?
        setUiIsVisible(true)
        applyControlsAlpha()

        // 初始化音量与亮度上下?
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        initCurrentBrightness()

        // Hook player view gestures: 双击播放/暂停；单击显隐UI；长按左右持续快?快退
        playerGestureInstaller = { pv ->
            pv.isClickable = true

            // State variables for gestures
            var isHorizontalScrubbing = false
            var isLongPressSpeeding = false
            var initialScrubPositionStart = 0L
            var initialTouchX = 0f
            var lastScrubPosition = 0L

            fun isAdjustmentGestureStartAllowed(startY: Float): Boolean {
                val density = pv.resources.displayMetrics.density
                val minimumSystemBarInset = (24f * density).roundToInt()
                val touchMargin = (12f * density).roundToInt()
                val insets = ViewCompat.getRootWindowInsets(pv)
                    ?.getInsetsIgnoringVisibility(
                        WindowInsetsCompat.Type.statusBars() or
                            WindowInsetsCompat.Type.navigationBars() or
                            WindowInsetsCompat.Type.displayCutout(),
                    )
                val topExclusion = maxOf(insets?.top ?: 0, minimumSystemBarInset) + touchMargin
                val bottomExclusion = maxOf(insets?.bottom ?: 0, minimumSystemBarInset) + touchMargin
                return isPlayerAdjustmentGestureStartAllowed(
                    startY = startY,
                    viewHeight = pv.height,
                    topExclusion = topExclusion,
                    bottomExclusion = bottomExclusion,
                )
            }

            val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    isHorizontalScrubbing = false
                    isLongPressSpeeding = false
                    return true
                }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (isScreenLocked) return true // no-op when locked
                    if (::videoZoomController.isInitialized && videoZoomController.isZoomed) {
                        videoZoomController.animateReset {
                            showZoomOverlay(1.0f, durationMs = 600L)
                        }
                        return true
                    }
                    val w = pv.width.takeIf { it > 0 } ?: -1
                    val x = e.x
                    val p = videoPlayer
                    val allowDoubleTapSeek = appSettings.videoDoubleTapSeekEnabled
                    if (w > 0 && p != null) {
                        val left = w * 0.33f
                        val right = w * 0.67f
                        when {
                            allowDoubleTapSeek && x < left -> {
                                val newPos = (p.positionMs - quickTapBackMs).coerceAtLeast(0)
                                p.seekTo(newPos)
                                val sec = (appSettings.videoSeekBackwardMs / 1000).coerceAtLeast(1)
                                showOverlayLeft(getString(R.string.video_rewind_time, sec.toString()))
                            }
                            allowDoubleTapSeek && x > right -> {
                                val dur = p.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
                                val newPos = (p.positionMs + quickTapJumpMs).coerceAtMost(dur)
                                p.seekTo(newPos)
                                val sec = (appSettings.videoSeekForwardMs / 1000).coerceAtLeast(1)
                                showOverlayRight(getString(R.string.video_fast_forward_time, sec.toString()))
                            }
                            else -> {
                                val wasPlaying = p.isPlaying
                                if (wasPlaying) p.pause() else p.play()
                                showPlayPauseOverlay(getString(if (wasPlaying) R.string.video_pause else R.string.video_play))
                            }
                        }
                        updatePlaybackMenu()
                        return true
                    }
                    videoPlayer?.let { p ->
                        val wasPlaying = p.isPlaying
                        if (wasPlaying) p.pause() else p.play()
                        showPlayPauseOverlay(getString(if (wasPlaying) R.string.video_pause else R.string.video_play))
                        updatePlaybackMenu()
                    }
                    return true
                }

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (isScreenLocked) return true // no-op when locked
                    toggleUiVisibility()
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    if (isScreenLocked) return // no-op when locked
                    val p = videoPlayer ?: return
                    isLongPressSpeeding = true
                    p.setRate(2.0)
                    showPlayPauseOverlay("2.0x", 2000)
                }

                override fun onScroll(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    distanceX: Float,
                    distanceY: Float
                ): Boolean {
                    val w = pv.width.takeIf { it > 0 } ?: return false
                    val h = pv.height.takeIf { it > 0 } ?: return false

                    if (isScreenLocked) return false // no-op when locked
                    if (isLongPressSpeeding) return false

                    if (::videoZoomController.isInitialized && videoZoomController.isZoomed) {
                        val content = activeVideoSurface()
                        videoZoomController.panBy(
                            dx = -distanceX,
                            dy = -distanceY,
                            viewportWidth = w,
                            viewportHeight = h,
                            contentWidth = content?.width ?: w,
                            contentHeight = content?.height ?: h,
                        )
                        return true
                    }

                    // 首次判定：竖向位移显著大于横向位移时进入垂直调整模式，反之进入水平进度调整模?
                    if (verticalAdjustMode == 0 && !isHorizontalScrubbing) {
                        val startY = e1?.y ?: e2.y
                        if (!isAdjustmentGestureStartAllowed(startY)) return false
                        if (kotlin.math.abs(distanceX) > kotlin.math.abs(distanceY)) {
                            isHorizontalScrubbing = true
                            isUserScrubbing = true
                            // Capture actual start position and touch X when horizontal drag is confirmed
                            initialScrubPositionStart = videoPlayer?.positionMs ?: 0L
                            initialTouchX = e2.x
                            lastScrubPosition = initialScrubPositionStart
                            // Auto-show controller when scrubbing starts
                            setUiIsVisible(true)
                        } else if (kotlin.math.abs(distanceY) > kotlin.math.abs(distanceX)) {
                            val startX = e1?.x ?: e2.x
                            verticalAdjustMode = if (startX < w / 2f) -1 else +1
                            verticalAdjustAccum = 0f
                            // 初始提示
                            if (verticalAdjustMode < 0) {
                                val pct = (currentBrightnessNormalized.coerceIn(0f, 1f) * 100).toInt()
                                showOverlayLeft(getString(R.string.video_brightness, pct.toString()), durationMs = null)
                            } else {
                                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                val curr = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val pct = if (max > 0) ((curr * 100f) / max).toInt() else 0
                                showOverlayRight(getString(R.string.video_volume, pct.toString()), durationMs = null)
                            }
                        }
                    }

                    if (isHorizontalScrubbing) {
                        val duration = videoPlayer?.durationMs ?: return true
                        if (duration <= 0) return true

                        // One screen width covers the configured range (the whole video by default)
                        val deltaX = e2.x - initialTouchX
                        val seekOffset = VideoSwipeSeek.offsetMs(
                            deltaX = deltaX,
                            widthPx = w,
                            durationMs = duration,
                            rangeSec = appSettings.videoSwipeSeekRangeSec,
                        )
                        lastScrubPosition = (initialScrubPositionStart + seekOffset).coerceIn(0L, duration)

                        showSeekFeedback(lastScrubPosition, duration, seekOffset)

                        return true
                    }

                    if (verticalAdjustMode != 0) {
                        val ratioChange = (distanceY) / h.toFloat()
                        verticalAdjustAccum += ratioChange
                        val unit = 0.02f
                        while (kotlin.math.abs(verticalAdjustAccum) >= unit) {
                            val increase = verticalAdjustAccum > 0
                            if (verticalAdjustMode < 0) adjustBrightnessByStep(increase) else adjustVolumeByStep(increase)
                            verticalAdjustAccum += if (increase) -unit else unit
                        }
                        return true
                    }
                    return false
                }
            })

            // Keep one detector installed so changing presentation cannot strand touch zoom off.
            val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    if (isScreenLocked || tvPresentationEnabled) return false
                    setUiIsVisible(false)
                    videoZoomController.onScaleBegin(detector.focusX, detector.focusY)
                    showZoomOverlay(videoZoomController.scale, durationMs = null)
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (isScreenLocked || tvPresentationEnabled) return false
                    val content = activeVideoSurface()
                    videoZoomController.onScale(
                        scaleFactor = detector.scaleFactor,
                        focusX = detector.focusX,
                        focusY = detector.focusY,
                        viewportWidth = pv.width,
                        viewportHeight = pv.height,
                        contentWidth = content?.width ?: pv.width,
                        contentHeight = content?.height ?: pv.height,
                    )
                    showZoomOverlay(videoZoomController.scale, durationMs = null)
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    if (tvPresentationEnabled) return
                    val content = activeVideoSurface()
                    videoZoomController.onScaleEnd(
                        viewportWidth = pv.width,
                        viewportHeight = pv.height,
                        contentWidth = content?.width ?: pv.width,
                        contentHeight = content?.height ?: pv.height,
                        onResetEnd = {
                            showZoomOverlay(1.0f, durationMs = 600L)
                        },
                    )
                    if (videoZoomController.isZoomed) {
                        showZoomOverlay(videoZoomController.scale, durationMs = 600L)
                    }
                }
            })

            pv.setOnTouchListener { v, event ->
                if (!tvPresentationEnabled && !isScreenLocked) {
                    if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                        val cancelEvent = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        detector.onTouchEvent(cancelEvent)
                        cancelEvent.recycle()

                        if (isLongPressSpeeding) {
                            val originalSpeed = appSettings.videoPlaybackSpeed.toDouble()
                            videoPlayer?.setRate(originalSpeed)
                            isLongPressSpeeding = false
                        }
                        if (isHorizontalScrubbing) {
                            isHorizontalScrubbing = false
                            isUserScrubbing = false
                            hideSeekFeedback()
                        }
                        if (longSeekDirection != 0) {
                            stopLongSeek()
                        }
                        verticalAdjustMode = 0
                        verticalAdjustAccum = 0f
                    }
                    scaleDetector.onTouchEvent(event)
                }

                val isZoomPinching = ::videoZoomController.isInitialized && videoZoomController.isPinching
                val handled = if (!isZoomPinching && event.pointerCount == 1) {
                    detector.onTouchEvent(event)
                } else {
                    false
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasVerticalAdjusting = verticalAdjustMode != 0
                        // Restore from long press speed
                        if (isLongPressSpeeding) {
                            val originalSpeed = appSettings.videoPlaybackSpeed.toDouble()
                            videoPlayer?.setRate(originalSpeed)
                            isLongPressSpeeding = false
                        }

                        // Action final horizontal scrub seek
                        if (isHorizontalScrubbing) {
                            videoPlayer?.seekTo(lastScrubPosition)
                            isHorizontalScrubbing = false
                            isUserScrubbing = false
                            hideSeekFeedback()
                            // Auto-hide controller after scrubbing ends
                            setUiIsVisible(false)
                        }

                        if (longSeekDirection != 0) {
                            stopLongSeek()
                        }
                        verticalAdjustMode = 0
                        verticalAdjustAccum = 0f
                        v.performClick()

                        if (wasVerticalAdjusting) {
                            // Keep the last brightness/volume feedback visible briefly after finger release.
                            overlayHandler.removeCallbacks(hideLeftRunnable)
                            overlayHandler.removeCallbacks(hideRightRunnable)
                            overlayHandler.postDelayed(hideLeftRunnable, 1500)
                            overlayHandler.postDelayed(hideRightRunnable, 1500)
                        }
                    }
                }
                handled || true
            }
        }
        installPlayerGesturesIfReady()

        // 兜底点击区域：当控制器隐藏时，任何空白处点击也可唤回 UI
        // 同步系统导航栏颜色为底栏背景色，实现与小白条区域的视觉合?
        runCatching {
            val navColor = android.graphics.Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = navColor
        }

        // Load intro/outro skip settings for the current manga
        loadIntroOutroSettings()

        // 外部控制器初始由 Activity 管理显隐；不直接改动 DockedToolbar 的可见?
    }

    private suspend fun resolveLaunchContent(): Content? {
        val intentContent = intent.getParcelableExtraCompat<ParcelableContent>(AppRouter.KEY_MANGA)?.manga
        val mangaId = intent.getLongExtra(AppRouter.KEY_ID, -1L)
        if (mangaId > 0L) {
            contentDataRepository.findPreferredLocalContentById(mangaId, withChapters = true)?.let { current ->
                return preferCompleteLaunchContent(current, intentContent)
            }
            contentDataRepository.findContentById(mangaId, withChapters = true)?.let { current ->
                return preferCompleteLaunchContent(current, intentContent)
            }
        }
        return intentContent
    }

    override fun finishAfterTransition() {
        finish()
    }

    private fun handleTvBackPressed() {
        if (isScreenLocked) {
            exitScreenLock()
            return
        }
        when {
            selectionDialogState != null -> closeSelectionDialog()
            pendingSubtitleEncoding != null -> cancelSubtitleEncoding(restorePlayback = true)
            onlineSubtitleQuery != null -> closeOnlineSubtitleSearch(restoreTracks = true)
            subtitleSettingsDialogVisible -> subtitleSettingsDialogVisible = false
            chapterDialogState != null -> chapterDialogState = null
            videoAnnotationState != null -> videoAnnotationState = null
            videoInfoDialogText != null -> videoInfoDialogText = null
            dlnaDialogState != null -> dlnaDialogState = null
            superResolutionDialogVisible -> superResolutionDialogVisible = false
            nativeInitErrorVisible -> finishAfterTransition()
            actionDialogState != null -> {
                val onBack = actionDialogState?.onBack
                if (onBack != null) {
                    onBack()
                } else {
                    actionDialogState = null
                }
            }
            playerUiState == PlayerUiState.ControlsVisible -> setUiIsVisible(false)
            else -> leaveVideoPlayer()
        }
        syncComposeControlState()
    }

    override fun finish() {
        super.finish()
        // Skip the closing window animation so the host screen chrome does not flash during player teardown.
        overridePendingTransition(0, 0)
    }

    private fun updateQualityButtonVisibility() {
        syncComposeControlState()
    }

    private fun updateQualityButtonLabel() {
        syncComposeControlState()
    }

    private fun buildQualityButtonLabel(): String {
        val qualityLabel = availableVideos.getOrNull(currentVideoIndex)?.qualityDisplayLabel(currentVideoIndex)
            ?: if (availableVideos.isNotEmpty()) {
                getString(org.skepsun.kototoro.R.string.video_quality_line, currentVideoIndex + 1)
            } else {
                getString(org.skepsun.kototoro.R.string.video_quality)
            }
        return listOfNotNull(qualityLabel, currentTorrentSeederLabel()).joinToString(" · ")
    }

    private fun Video.qualityDisplayLabel(index: Int): String {
        resolution?.takeIf { it > 0 }?.let {
            return "${it}p"
        }
        val title = videoTitle.trim()
        if (title.isNotEmpty()) {
            val resolution = Regex("""\b(\d{3,4}p)\b""", RegexOption.IGNORE_CASE).find(title)?.groupValues?.get(1)
            if (!resolution.isNullOrBlank()) {
                return resolution.lowercase()
            }
            return title.take(10)
        }
        return getString(org.skepsun.kototoro.R.string.video_quality_line, index + 1)
    }

    private fun Video.sourceDisplayLabel(index: Int, sizeLabel: String? = null): String {
        val title = videoTitle.trim()
        val quality = resolution?.takeIf { it > 0 }?.let { "${it}p" }
        return listOfNotNull(quality, sizeLabel, currentTorrentSeederLabel(), title.takeIf { it.isNotEmpty() })
            .joinToString(" - ")
            .ifEmpty { qualityDisplayLabel(index) }
    }

    private fun currentTorrentSeederLabel(): String? {
        val streamUrl = currentMediaUrl ?: return null
        val stats = torrentStreamService.peerStats(streamUrl) ?: return null
        return stats.totalSeeds?.let { getString(R.string.torrent_seeders_total, it) }
            ?: getString(R.string.torrent_seeders_connected, stats.connectedSeeds)
    }

    private fun observeFoldableStateForOrientation() {
        val flow = FoldableUtils.observeFoldableState(this, this)
        lifecycleScope.launch {
            flow.collect { unfolded ->
                isFoldUnfolded = unfolded
                // 动态应用：折叠屏状态变化时自动调整，若已锁定则尊重用户设置
                if (!orientationHelper.isLocked) {
                    val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                    val shouldPortrait = unfolded && isPortrait
                    orientationHelper.isLandscape = !shouldPortrait
                }
            }
        }
    }

    private fun prepareAndPlay(
        url: String,
        source: ParsersContentSource?,
        headers: Map<String, String>? = null,
        startMs: Long? = null,
    ) {
        val normalizedUrl = TVBoxPlayback.normalizeLocator(url.trim())
        extractTvBoxChapterPlaybackUrl(normalizedUrl)?.let { playbackUrl ->
            Log.d("VideoPlayerActivity", "Resolved TVBox chapter playback URL from locator: $playbackUrl")
            prepareAndPlay(
                url = playbackUrl,
                source = source,
                headers = headers,
                startMs = startMs,
            )
            return
        }
        val manga = currentMangaContent()
        val isCloudstreamChapterLocator = manga?.source is CloudstreamSource && manga.chapters.orEmpty().any { chapter ->
            TVBoxPlayback.normalizeLocator(chapter.url) == normalizedUrl
        }
        val requiresCloudstreamResolution =
            (source is CloudstreamSource || manga?.source is CloudstreamSource) &&
                shouldResolveCloudstreamPlaybackLocator(
                    value = normalizedUrl,
                    isKnownChapterLocator = isCloudstreamChapterLocator,
                )
        val lastSegment = runCatching { Uri.parse(normalizedUrl).lastPathSegment }.getOrNull() ?: normalizedUrl
        val lowerUrl = normalizedUrl.lowercase()
        val isHttpLike = lowerUrl.startsWith("http://") || lowerUrl.startsWith("https://")
        val isHtmlPlaybackPage = isHttpLike && TVBoxPlayback.looksLikeHtmlPlaybackPage(normalizedUrl)
        val isDirectPlaybackUrl = !requiresCloudstreamResolution &&
            TVBoxPlayback.looksLikeDirectPlaybackUrl(normalizedUrl)
        val isDirectStream = !requiresCloudstreamResolution && (
            lastSegment.endsWith(".m3u8", ignoreCase = true) ||
                lastSegment.endsWith(".mp4", ignoreCase = true) ||
                isDirectPlaybackUrl
            )
        val isDirectLocator = lowerUrl.startsWith("magnet:") ||
            lowerUrl.startsWith("thunder:") ||
            lowerUrl.startsWith("ed2k:") ||
            lowerUrl.startsWith("ftp://") ||
            lowerUrl.startsWith("rtsp://") ||
            lowerUrl.startsWith("rtmp://") ||
            lowerUrl.startsWith("mms://")
        val isResolvedPlaybackUrl = isDirectStream || isDirectLocator || (isHttpLike && headers != null && !isHtmlPlaybackPage)
        val currentState = currentReaderStateOrIntent()
        val shouldResolveAniyomiVideoList = manga?.source?.name?.startsWith("ANIYOMI_") == true &&
            !manga.chapters.isNullOrEmpty() &&
            currentState != null
        val indexedLocalUrl = resolveIndexedLocalVideoUrl(normalizedUrl, currentState)
        val explicitLocalUrl = normalizedUrl.takeIf {
            it.startsWith("file://", ignoreCase = true) &&
                Uri.parse(it).path?.let(::File)?.isFile == true
        } ?: normalizedUrl.takeIf {
            it.startsWith("content://", ignoreCase = true)
        }
        val localUrl = indexedLocalUrl ?: explicitLocalUrl ?: resolveLocalVideoUrl(manga, currentState, url)
        if (localUrl != null) {
            runCatching {
                val localUri = Uri.parse(localUrl)
                val videoFile = File(localUri.path!!)
                val parentDir = videoFile.parentFile
                val baseName = videoFile.nameWithoutExtension
                if (parentDir != null && parentDir.exists()) {
                    val tracks = parentDir.listFiles { file ->
                        file.isFile && file.name.startsWith("${baseName}_") && file.name != videoFile.name
                    }
                    if (tracks != null && tracks.isNotEmpty()) {
                        val subtitles = mutableListOf<eu.kanade.tachiyomi.animesource.model.Track>()
                        val audios = mutableListOf<eu.kanade.tachiyomi.animesource.model.Track>()
                        tracks.forEach { file ->
                            val name = file.nameWithoutExtension.removePrefix("${baseName}_")
                            val type = name.substringBefore("_", "")
                            val lang = name.substringAfter("_", "Unknown")
                            if (type == "sub") {
                                subtitles.add(eu.kanade.tachiyomi.animesource.model.Track(file.absolutePath, lang))
                            } else if (type == "aud") {
                                audios.add(eu.kanade.tachiyomi.animesource.model.Track(file.absolutePath, lang))
                            }
                        }
                        updateExternalSubtitleCatalog(
                            subtitles.map { it.toPlaybackSubtitle(SubtitleOrigin.LOCAL_FILE) },
                        )
                        pendingExternalAudio = audios
                    } else {
                        updateExternalSubtitleCatalog(emptyList())
                        pendingExternalAudio = emptyList()
                    }
                }
            }.onFailure { e ->
                Log.w("VideoPlayerActivity", "Failed to resolve local external tracks for $localUrl", e)
                updateExternalSubtitleCatalog(emptyList())
                pendingExternalAudio = emptyList()
            }
            currentVideoSource = manga?.source ?: source
            availableVideos = emptyList()
            currentVideoIndex = 0
            updateQualityButtonVisibility()
            startPlayback(localUrl, manga?.source ?: source, headers = null, startMs = startMs)
            return
        }

        android.util.Log.d("VideoPlayer", "prepareAndPlay: url=$normalizedUrl, manga=${manga?.title}, chapters=${manga?.chapters?.size}, state=$currentState, isDirectStream=$isDirectStream")

        if (isHtmlPlaybackPage && !isCloudstreamChapterLocator) {
            resolvePlaybackPageAndPlay(
                url = normalizedUrl,
                source = source,
                headers = headers,
            )
            return
        }

        if (isResolvedPlaybackUrl && !shouldResolveAniyomiVideoList) {
            currentVideoSource = source
            availableVideos = emptyList()
            currentVideoIndex = 0
            updateQualityButtonVisibility()
            val mergedHeaders = if (headers.isNullOrEmpty() && source != null) {
                runCatching { mangaRepositoryFactory.create(source).getRequestHeaders() }.getOrDefault(emptyMap())
            } else {
                headers
            }
            if (lowerUrl.startsWith("thunder:") || lowerUrl.startsWith("ed2k:")) {
                android.util.Log.w("VideoPlayer", "Unsupported direct playback scheme: $url")
                showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
                return
            }
            startPlayback(normalizedUrl, source, mergedHeaders, startMs = startMs)
            return
        }

        if (manga != null) {
            startup.launchResolution(lifecycleScope) {
                try {
                    val effectiveManga = if (!manga.chapters.isNullOrEmpty()) {
                        manga
                    } else {
                        runCatchingCancellable {
                            val details = withUserProbe(manga.source) {
                                mangaRepositoryFactory.create(manga.source).getDetails(manga)
                            }
                            mangaContent = details
                            loadIntroOutroSettings()
                            updateTitleAndSubtitle()
                            details
                        }.getOrNull() ?: manga
                    }
                    val chapters = effectiveManga.chapters ?: emptyList()
                    if (chapters.isEmpty()) {
                        android.util.Log.e("VideoPlayer", "Cannot resolve non-direct URL without chapters")
                        showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
                        return@launchResolution
                    }
                    val repo = mangaRepositoryFactory.create(effectiveManga.source)
                    android.util.Log.d("VideoPlayer", "repo=${repo::class.simpleName} chapters=${chapters.size} source=${effectiveManga.source.name}")
                    val currentChapter = if (currentState != null) {
                        chapters.find { it.id == currentState.chapterId }
                            ?: chapters.find { it.url == url }
                    } else {
                        chapters.find { it.url == url }
                    } ?: chapters.firstOrNull()

                    if (currentChapter != null) {
                        android.util.Log.d("VideoPlayer", "Loading current chapter: ${currentChapter.title} (id=${currentChapter.id})")
                        val resolved = try {
                            if (currentChapter.url.startsWith("file://") || currentChapter.url.startsWith("content://") || currentChapter.url.endsWith(".cbz", ignoreCase = true) || currentChapter.url.endsWith(".zip", ignoreCase = true)) {
                                throw IllegalStateException("Local downloaded video format is unsupported or corrupted (possibly downloaded as .cbz). Please delete the download and re-download it.")
                            }
                            // However many hosts are tried, the source either played this episode or it did not.
                            ContentProbeOperation.run {
                                when (repo) {
                                    is AniyomiAnimeRepository -> {
                                        val videos = withUserProbe(manga.source) {
                                            repo.getVideoListForChapter(currentChapter)
                                        }
                                            .filter { it.videoUrl.isNotBlank() }
                                        if (videos.isNotEmpty()) {
                                            if (BuildConfig.DEBUG) {
                                                Log.d(
                                                    "VideoPlayerActivity",
                                                    "Resolved ${videos.size} Aniyomi video(s): " +
                                                        videos.joinToString { it.videoTitle.ifBlank { "<untitled>" } },
                                                )
                                            }
                                            videoCatalog = PlaybackVideoCatalog.fromAniyomi(videos, repo.aniyomiSource as? AnimeHttpSource)
                                            updateQualityButtonVisibility()
                                            currentVideoSource = manga.source
                                            currentVideoIndex = initialVideoIndex(videos, manga.id)
                                            val selected = videos[currentVideoIndex]
                                            val mergedHeaders = mergeHeaders(repo.getRequestHeaders(), headersToMap(selected.headers))
                                            updateExternalSubtitleCatalog(
                                                selected.toPlaybackSubtitles(
                                                    origin = SubtitleOrigin.ANIYOMI_EXTERNAL,
                                                    inheritedHeaders = mergedHeaders,
                                                ),
                                            )
                                            pendingExternalAudio = selected.audioTracks
                                            startPlayback(
                                                selected.videoUrl,
                                                manga.source,
                                                mergedHeaders,
                                                startMs = startMs,
                                            )
                                            true
                                        } else {
                                            null
                                        }
                                    }
                                    is CloudstreamContentRepository -> {
                                        val started = loadAndPlayCloudstreamChapter(
                                            repo = repo,
                                            chapter = currentChapter,
                                            source = manga.source,
                                            startMs = startMs,
                                            onFirstVideo = {
                                                readerState = ReaderState(currentChapter.id, 0, 0)
                                                updateChapterNavButtons()
                                            },
                                        )
                                        if (!started) {
                                            Log.w(
                                                "VideoPlayerActivity",
                                                "Cloudstream returned no playable links chapter=${currentChapter.id} " +
                                                    "source=${manga.source.name}",
                                            )
                                            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
                                        }
                                        // Cloudstream already performed its complete link resolution. Mark the
                                        // request as handled so the generic fallback does not invoke loadLinks twice.
                                        true
                                    }
                                    else -> null
                                } ?: run {
                                    val pages = withUserProbe(manga.source) { repo.getPages(currentChapter) }
                                    val fallbackVideos = pages.toFallbackVideos(repo)
                                    if (fallbackVideos.isNotEmpty()) {
                                        availableVideos = fallbackVideos
                                        updateQualityButtonVisibility()
                                        currentVideoSource = manga.source
                                        currentVideoIndex = initialVideoIndex(fallbackVideos, manga.id)
                                        val selected = fallbackVideos[currentVideoIndex]
                                        val mergedHeaders = mergeHeaders(repo.getRequestHeaders(), headersToMap(selected.headers))
                                        updateExternalSubtitleCatalog(
                                            selected.toPlaybackSubtitles(
                                                origin = SubtitleOrigin.ANIYOMI_EXTERNAL,
                                                inheritedHeaders = mergedHeaders,
                                            ),
                                        )
                                        pendingExternalAudio = selected.audioTracks
                                        Log.d(
                                            "VideoPlayerActivity",
                                            "Selected fallback video for chapter=${currentChapter.id} url=${selected.videoUrl} title=${selected.videoTitle} source=${manga.source.name} subtitles=${selected.subtitleTracks.size}",
                                        )
                                        startPlayback(
                                            selected.videoUrl,
                                            manga.source,
                                            mergedHeaders,
                                            startMs = startMs,
                                        )
                                        true
                                    } else {
                                        val page = pages.firstOrNull()
                                        if (page != null) {
                                            val streamUrl = repo.getPageUrl(page)
                                            val streamHeaders = mergeHeaders(repo.getRequestHeaders(), page.headers)
                                            updateExternalSubtitleCatalog(emptyList())
                                            pendingExternalAudio = emptyList()
                                            Log.d(
                                                "VideoPlayerActivity",
                                                "Selected fallback page for chapter=${currentChapter.id} url=$streamUrl headers=${streamHeaders.keys} source=${manga.source.name}",
                                            )
                                            availableVideos = emptyList()
                                            currentVideoIndex = 0
                                            updateQualityButtonVisibility()
                                            currentVideoSource = manga.source
                                            if (streamUrl.isTorrentLocator()) {
                                                startPlayback(
                                                    url = streamUrl,
                                                    source = manga.source,
                                                    headers = streamHeaders,
                                                    startMs = startMs,
                                                )
                                            } else {
                                                prepareAndPlay(streamUrl, manga.source, streamHeaders, startMs = startMs)
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.e("VideoPlayer", "Failed to get stream URL", e)
                            if (resolvePlaybackException(e, normalizedUrl, source, headers, startMs)) {
                                return@launchResolution
                            }
                            false
                        }

                        if (resolved) {
                            readerState = ReaderState(currentChapter.id, 0, 0)
                            updateChapterNavButtons()
                            android.util.Log.d("VideoPlayer", "Playing chapter: ${currentChapter.title}")
                        } else {
                            android.util.Log.e("VideoPlayer", "Failed to resolve stream URL for current chapter")
                            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
                        }
                    } else {
                        android.util.Log.e("VideoPlayer", "Current chapter not found")
                        showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("VideoPlayer", "Failed to load video", e)
                    if (resolvePlaybackException(e, normalizedUrl, source, headers, startMs)) {
                        return@launchResolution
                    }
                    showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
                }
            }
        } else {
            android.util.Log.e("VideoPlayer", "Cannot resolve non-direct URL without manga info")
            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
        }
    }

    private suspend fun resolvePlaybackException(
        error: Throwable,
        retryUrl: String,
        source: ParsersContentSource?,
        headers: Map<String, String>?,
        startMs: Long?,
    ): Boolean {
        if (!ExceptionResolver.canResolve(error)) {
            return false
        }
        val resolved = exceptionResolver.resolve(error, tryAutoResolve = true)
        if (resolved) {
            prepareAndPlay(retryUrl, source, headers, startMs)
        }
        return resolved
    }

    private fun extractTvBoxChapterPlaybackUrl(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (uri.scheme != "tvbox" || uri.host != "chapter") {
            return null
        }
        return uri.getQueryParameter("play")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun resolvePlaybackPageAndPlay(
        url: String,
        source: ParsersContentSource?,
        headers: Map<String, String>?,
    ) {
        startup.launchResolution(lifecycleScope) {
            val sniffed = runCatching {
                webViewExecutor.sniffMediaUrl(
                    url = url,
                    headers = headers,
                )
            }.onFailure {
                Log.w("VideoPlayer", "Failed to sniff playback page: $url", it)
            }.getOrNull()

            if (sniffed != null) {
                Log.d("VideoPlayer", "Sniffed playable media from web page: ${sniffed.url}")
                currentVideoSource = source
                availableVideos = emptyList()
                currentVideoIndex = 0
                updateQualityButtonVisibility()
                startPlayback(
                    url = sniffed.url,
                    source = source,
                    headers = mergeHeaders(headers, sniffed.headers),
                )
                return@launchResolution
            }

            Log.d("VideoPlayer", "No playable media sniffed from web page, fallback to browser: $url")
            AppRouter(this@VideoPlayerActivity).openBrowser(
                url = url,
                source = source,
                title = currentMangaContent()?.title,
            )
            finish()
        }
    }

    private fun resolveLocalVideoUrl(
        manga: org.skepsun.kototoro.parsers.model.Content?,
        state: ReaderState?,
        url: String,
    ): String? {
        val chapters = manga?.chapters ?: return null
        val currentChapter = if (state != null) {
            chapters.find { it.id == state.chapterId }
        } else {
            chapters.find { it.url == url }
        } ?: return null
        val chapterUrl = currentChapter.url
        if (chapterUrl.startsWith("file://") || chapterUrl.startsWith("content://")) {
            return resolveIndexedLocalVideoUrl(chapterUrl, ReaderState(currentChapter.id, 0, 0)) ?: chapterUrl
        }
        val uri = videoDownloadIndex.getUri(manga.id, currentChapter.id) ?: return null
        return uri.toString()
    }

    private fun resolveIndexedLocalVideoUrl(url: String, state: ReaderState?): String? {
        val chapterId = state?.chapterId ?: return null
        val file = runCatching {
            val parsed = Uri.parse(url)
            val path = when {
                parsed.scheme.equals("file", ignoreCase = true) -> parsed.path
                parsed.scheme.isNullOrBlank() -> url
                else -> null
            } ?: return null
            val inputFile = File(path)
            val directory = inputFile.takeIf { it.isDirectory } ?: inputFile.parentFile?.takeIf { it.isDirectory }
            directory?.let { dir ->
                val fileName = ContentIndex.read(File(dir, "index.json"))?.getChapterFileName(chapterId)
                    ?: return@let null
                File(dir, fileName).takeIf { it.exists() && it.isFile }
            }
        }.getOrNull() ?: return null
        return file.toUri().toString()
    }

    private fun startPlayback(
        url: String,
        source: ParsersContentSource?,
        headers: Map<String, String>? = null,
        startMs: Long? = null,
        isTorrent: Boolean = url.isTorrentLocator(),
        forceHls: Boolean = false,
        attachExternalSubtitles: Boolean = true,
    ) {
        val streamKey = subtitleStreamIdentity(source?.name, url, currentVideoIndex, headers, forceHls, isTorrent)
        if (activeSubtitleStreamKey != streamKey) {
            invalidateLocalSubtitleStateForNewMedia()
            resetSubtitleLoadState()
            activeSubtitleStreamKey = streamKey
            subtitleStreamTransitioning = true
        }
        activeSubtitleStreamPersistable = !isTorrent && source != null &&
            availableVideos.getOrNull(currentVideoIndex)?.videoUrl == url
        aniyomiHostedStartupJob?.cancel()
        aniyomiHostedStartupJob = null
        val needsServer = AniyomiHostedStream.needsServer(
            url,
            pendingExternalSubtitles.mapNotNull { it.uri?.toString() } + pendingExternalAudio.map { it.url },
        )
        if (!needsServer) {
            startPlaybackWithHost(url, source, headers, startMs, isTorrent, forceHls, attachExternalSubtitles, null)
            return
        }
        // Only the exact source object that produced the selected catalog can open this listener.
        val selectedCatalog = videoCatalog
        val hostedSource = selectedCatalog.hostedSource
        if (hostedSource == null || source?.name != "ANIYOMI_${hostedSource.id}" ||
            selectedCatalog.videos.getOrNull(currentVideoIndex)?.videoUrl != url
        ) {
            showPlayerMessage(R.string.error_occurred, SnackbarDuration.Long)
            return
        }
        aniyomiHostedStartupJob = lifecycleScope.launch {
            var opened: AniyomiHostedStream? = null
            try {
                val listener = aniyomiHostedStream?.takeIf { it.source === hostedSource }
                    ?: withContext(Dispatchers.IO) { AniyomiHostedStream.open(hostedSource).also { opened = it } }
                if (videoCatalog !== selectedCatalog || availableVideos.getOrNull(currentVideoIndex)?.videoUrl != url) {
                    return@launch
                }
                startPlaybackWithHost(url, source, headers, startMs, false, forceHls, attachExternalSubtitles, listener)
                if (aniyomiHostedStream === listener) opened = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("VideoPlayerActivity", "Could not open Aniyomi stream listener", error)
                showPlayerMessage(R.string.error_occurred, SnackbarDuration.Long)
            } finally {
                opened?.close()
            }
        }
    }

    private fun startPlaybackWithHost(
        url: String,
        source: ParsersContentSource?,
        headers: Map<String, String>?,
        startMs: Long?,
        isTorrent: Boolean,
        forceHls: Boolean,
        attachExternalSubtitles: Boolean,
        hostedStream: AniyomiHostedStream?,
    ) {
        hideSeekFeedback()
        cancelInitialTrackSelection()
        externalTrackLoadingJob?.cancel()
        playbackHealthCheckGeneration++
        if (isTorrent) {
            invalidateLocalSubtitleStateForNewMedia()
            subtitleStreamTransitioning = true
            startTorrentPlayback(url, source, headers, startMs)
            return
        }
        if (currentMediaUrl != url) {
            torrentStreamService.release(currentMediaUrl)
            resetSubtitleLoadState()
        }
        // This retry drops the subtitles on purpose, only the viewer may bring them back.
        if (!attachExternalSubtitles) lateSubtitleAutoSelectAllowed = false
        hasRestoredProgress = false
        hasCurrentMediaLoaded = false
        initialSubtitleSelectionDone = false
        currentMediaUrl = url
        subtitleStreamTransitioning = false
        if (source is CloudstreamSource) failedCloudstreamMirrors.remove(url)
        currentVideoSource = source
        currentMediaHeaders = headers
        currentMediaForceHls = forceHls
        maybeLoadDanmaku()
        val cloudstreamLink = cloudstreamPlaybackLinks[url]?.takeIf { it.page.source == source }
        val videoInterceptor = cloudstreamLink?.videoInterceptor
        val declaredKind = when {
            isTorrent -> PlaybackMediaKind.TORRENT
            forceHls -> PlaybackMediaKind.HLS
            cloudstreamLink?.type == com.lagradost.cloudstream3.utils.ExtractorLinkType.M3U8 -> PlaybackMediaKind.HLS
            cloudstreamLink?.type == com.lagradost.cloudstream3.utils.ExtractorLinkType.DASH -> PlaybackMediaKind.DASH
            else -> PlaybackMediaKind.AUTO
        }
        val streamUrl = hostedStream?.rewrite(url) ?: url
        val normalized = PlaybackRequestNormalizer.normalize(
            url = streamUrl,
            declaredKind = declaredKind,
            originalHeaders = headers.orEmpty(),
            isCloudstream = source is CloudstreamSource,
        )
        val mergedHeaders = normalized.headers
        videoLocalCacheProxy.resetSessionStats("startPlayback")
        val initialStartMs = startMs ?: resolveSavedPlaybackProgress(url)
        currentMediaStartMs = initialStartMs ?: 0L
        skipHistorySeekForCurrentMedia = initialStartMs != null
        effectivePlaybackConfig = playbackConfigOverride ?: VideoPlaybackPolicy.resolve(appSettings, devicePerformanceInfo)
        logEffectivePlaybackConfig()
        applyPlaybackOptions()
        applyAspectRatio()
        val defaultSpeed = appSettings.videoDefaultSpeed
        appSettings.videoPlaybackSpeed = defaultSpeed
        videoPlayer?.setRate(defaultSpeed.toDouble())

        Log.d(
            "VideoPlayerActivity",
            "Loading media. URL: $url, Headers: ${mergedHeaders.keys}",
        )
        val isHttpSource = streamUrl.startsWith("http://", ignoreCase = true) ||
            streamUrl.startsWith("https://", ignoreCase = true)
        val useProxy = hostedStream == null && shouldUseLocalProxy(streamUrl, isHttpSource, source)
        val aniyomiPlaylistProxyUrl = if (
            hostedStream == null && source !is CloudstreamSource && isAniyomiLocalHlsProxyUrl(streamUrl)
        ) {
            runCatching {
                videoLocalCacheProxy.getProxyUrl(
                    url = url,
                    headers = mergedHeaders,
                    source = source,
                    sanitizeHls = true,
                )
            }.onFailure { error ->
                Log.w("VideoPlayerActivity", "Aniyomi HLS compatibility proxy unavailable", error)
            }.getOrNull()
        } else {
            null
        }
        val dynamicCloudstreamPlaylistUrl = if (videoInterceptor != null) {
            // Let the plugin's getVideoInterceptor see original playlist/key/segment URLs directly.
            null
        } else {
            createCloudstreamPlaylistProxyUrl(
                url = url,
                headers = mergedHeaders,
                source = source,
                forceHls = forceHls,
            )
        }
        val (playUrl, playHeaders) = if (aniyomiPlaylistProxyUrl != null) {
            Log.d("VideoPlayerActivity", "Using Aniyomi HLS compatibility proxy for URL: $url")
            aniyomiPlaylistProxyUrl to emptyMap<String, String>()
        } else if (dynamicCloudstreamPlaylistUrl != null) {
            Log.d("VideoPlayerActivity", "Using rewritten Cloudstream playlist proxy for URL: $url")
            dynamicCloudstreamPlaylistUrl to emptyMap<String, String>()
        } else if (useProxy) {
            runCatching {
                val proxyUrl = videoLocalCacheProxy.getProxyUrl(url, mergedHeaders, source)
                proxyUrl to emptyMap<String, String>()
            }.getOrElse {
                Log.d("VideoPlayerActivity", "Proxy cache unavailable, fallback to origin URL", it)
                url to mergedHeaders
            }
        } else {
            Log.d("VideoPlayerActivity", "Bypass local proxy for URL: $url")
            streamUrl to mergedHeaders
        }
        Log.d(
            "VideoPlayerActivity",
            "Resolved playback URL: $playUrl, useProxy=$useProxy " +
                "aniyomiCompat=${aniyomiPlaylistProxyUrl != null}",
        )

        loopbackDashErrorJob?.cancel()
        loopbackDashErrorJob = null
        val requestId = "${++playbackRequestGeneration}:${playUrl.hashCode()}"
        val mediaKind = normalized.mediaKind.takeUnless { dynamicCloudstreamPlaylistUrl != null }
            ?: PlaybackMediaKind.HLS
        val externalTracks = if (attachExternalSubtitles) {
            mergeLocalSubtitleTracks(
                pendingExternalSubtitles,
                currentUserLocalSubtitleTracks(),
            )
        } else {
            pendingExternalSubtitles
        }
        val selectedSubtitles = externalTracks.map { track ->
            val uri = track.uri?.toString()
            if (hostedStream != null && uri != null && AniyomiHostedStream.isPlaceholder(uri)) {
                track.copy(uri = Uri.parse(hostedStream.rewrite(uri)))
            } else {
                track
            }
        }
        // Failed subtitles stay listed so the viewer can retry them, but do not delay this load again.
        activePlaybackSubtitles = if (attachExternalSubtitles) {
            selectedSubtitles.filter { it.id !in failedExternalSubtitleIds }
        } else {
            emptyList()
        }
        if (::subtitleSessionController.isInitialized) {
            subtitleSessionController.setActivePlaybackLine(url)
            subtitleSessionController.updateExternalTracks(
                resolveSubtitleLineByUniqueHost(
                    selectedSubtitles,
                    availableVideos.map { it.videoUrl to it.videoTitle },
                ),
            )
            subtitleSessionController.updateEmbeddedTracks(emptyList())
        }
        if (::videoZoomController.isInitialized) {
            videoZoomController.reset()
        }
        val player = videoPlayer ?: return
        resetTimelinePreview()
        val scrubPreviewOrigin = videoLocalCacheProxy.scrubPreviewOrigin(playUrl)
        startup.load {
            player.load(
                PlaybackRequest(
                    requestId = requestId,
                    uri = Uri.parse(playUrl),
                    mediaKind = mediaKind,
                    headers = playHeaders,
                    subtitles = activePlaybackSubtitles,
                    externalAudio = cloudstreamLink?.audioTracks
                        ?: pendingExternalAudio.map {
                            ContentExternalTrack(hostedStream?.rewrite(it.url) ?: it.url, it.lang)
                        },
                    startPositionMs = initialStartMs ?: 0L,
                    httpInterceptor = videoInterceptor,
                    // Avoid previewing through dynamic extension servers or the caching proxy's
                    // unrelated upstream request. Preserve the exact registered origin where known.
                    scrubPreviewOrigin = scrubPreviewOrigin,
                    allowScrubPreview = hostedStream == null &&
                        (!useProxy || playUrl == url || scrubPreviewOrigin != null),
                    maxVideoHeight = streamingHeightLimit(
                        appSettings.videoStreamingQuality,
                        currentMangaContent()?.id?.let { id ->
                            RememberedVideoStream.decode(appSettings.getRememberedVideoStream(id))
                        },
                    ),
                    allowAniyomiLoopbackDashCodecProbe =
                        videoCatalog.allowsAniyomiLoopbackProbe(source, currentVideoIndex, url, playUrl),
                ),
            )
        }
        val previousListener = aniyomiHostedStream
        aniyomiHostedStream = hostedStream
        if (previousListener !== hostedStream) previousListener?.close()
        pendingExternalSubtitles = emptyList()
        pendingExternalAudio = emptyList()
        updateTitleAndSubtitle()
        updatePlaybackMenu()
        if (!skipHistorySeekForCurrentMedia) {
            lifecycleScope.launch {
                restoreInitialSeekPercentFromHistory()
            }
        }
    }

    private fun startTorrentPlayback(
        locator: String,
        source: ParsersContentSource?,
        headers: Map<String, String>?,
        startMs: Long?,
    ) {
        val resolveAndPlay = {
            torrentResolutionJob?.cancel()
            torrentResolutionJob = startup.launchResolution(lifecycleScope) {
                runCatching {
                    torrentStreamService.resolve(locator, headers.orEmpty())
                }.onSuccess { streamUrl ->
                    Log.i("VideoPlayerActivity", "Resolved torrent locator to local stream")
                    startPlayback(
                        url = streamUrl,
                        source = source,
                        headers = headers,
                        startMs = startMs,
                        isTorrent = false,
                    )
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    Log.e("VideoPlayerActivity", "Failed to resolve torrent stream", error)
                    showPlayerMessage(R.string.torrent_stream_failed, SnackbarDuration.Long)
                }
            }
        }
        when (torrentConsent) {
            true -> resolveAndPlay()
            false -> showPlayerMessage(R.string.torrent_stream_rejected, SnackbarDuration.Long)
            null -> MaterialAlertDialogBuilder(this)
                .setTitle(R.string.torrent_stream_title)
                .setMessage(R.string.torrent_stream_warning)
                .setCancelable(false)
                .setPositiveButton(R.string.confirm) { _, _ ->
                    torrentConsent = true
                    resolveAndPlay()
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    torrentConsent = false
                    showPlayerMessage(R.string.torrent_stream_rejected, SnackbarDuration.Long)
                }
                .show()
        }
    }

    private fun shouldUseLocalProxy(
        url: String,
        isHttpSource: Boolean,
        source: ParsersContentSource?,
    ): Boolean {
        if (!isHttpSource) return false
        if (source is CloudstreamSource) {
            Log.d("VideoPlayerActivity", "Bypass local proxy for Cloudstream source: $url")
            return false
        }
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (host == "127.0.0.1" || host == "localhost") {
            Log.d("VideoPlayerActivity", "Bypass local proxy for loopback URL: $url")
            return false
        }
        val lower = url.lowercase()
        val isMpd = lower.contains(".mpd")
        if (isMpd) return false
        val isM3u8 = lower.contains(".m3u8")
        if (isM3u8 && !ENABLE_M3U8_PROXY_CACHE) {
            Log.d(
                "VideoPlayerActivity",
                "Bypass local proxy for HLS; Media3 cache=${appSettings.videoCacheSizeMb}MB: $url",
            )
            return false
        }
        return true
    }

    private fun createCloudstreamPlaylistProxyUrl(
        url: String,
        headers: Map<String, String>,
        source: ParsersContentSource?,
        forceHls: Boolean,
    ): String? {
        if (source !is CloudstreamSource) return null
        val path = url.substringBefore('?').substringBefore('#')
        val hasStandardHlsSuffix = path.endsWith(".m3u8", ignoreCase = true)
        val requiresNonstandardHlsProxy = forceHls && !hasStandardHlsSuffix
        if (
            !requiresNonstandardHlsProxy &&
            !url.contains("/config-", ignoreCase = true)
        ) {
            return null
        }
        val identitySeed = buildString {
            append(url)
            headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (key, value) ->
                append('|').append(key).append('=').append(value)
            }
        }
        return videoLocalCacheProxy.getDynamicProxyUrl(
            id = "cloudstream-config:${identitySeed.hashCode()}",
        ) { request ->
            val proxyBaseUrl = buildDynamicProxyBaseUrl(request)
            val targetUrl = request.queryParameters["target64"]
                ?.takeUnless(String::isBlank)
                ?.let(::decodeCloudstreamProxyTarget)
                ?: request.queryParameters["target"].takeUnless { it.isNullOrBlank() }
                ?: url
            val upstreamResponse = executeCloudstreamProxyRequest(targetUrl, headers)
            if (!upstreamResponse.isSuccessful) {
                upstreamResponse.close()
                return@getDynamicProxyUrl VideoLocalCacheProxy.DynamicResponse(
                    statusCode = upstreamResponse.code,
                    contentType = "text/plain; charset=utf-8",
                    body = "Cloudstream upstream failed: ${upstreamResponse.code}".toByteArray(Charsets.UTF_8),
                )
            }
            val body = upstreamResponse.body
            val contentType = upstreamResponse.header("Content-Type").orEmpty()
            if (body == null) {
                upstreamResponse.close()
                return@getDynamicProxyUrl VideoLocalCacheProxy.DynamicResponse(
                    statusCode = 500,
                    contentType = "text/plain; charset=utf-8",
                    body = "Cloudstream upstream body is null".toByteArray(Charsets.UTF_8),
                )
            }
            if (
                (requiresNonstandardHlsProxy && targetUrl == url) ||
                isCloudstreamPlaylistResponse(targetUrl, contentType)
            ) {
                val playlist = body.string()
                val playlistUrl = upstreamResponse.request.url.toString()
                upstreamResponse.close()
                val rewritten = rewriteCloudstreamPlaylistForProxy(
                    playlist = playlist,
                    baseUrl = playlistUrl,
                    proxyBaseUrl = proxyBaseUrl,
                )
                if (BuildConfig.DEBUG) {
                    Log.d(
                        "VideoPlayerActivity",
                        "Cloudstream playlist preview:\n${rewritten.lineSequence().take(8).joinToString("\n")}",
                    )
                }
                return@getDynamicProxyUrl VideoLocalCacheProxy.DynamicResponse(
                    statusCode = 200,
                    contentType = "application/vnd.apple.mpegurl; charset=utf-8",
                    headers = mapOf("Cache-Control" to "no-cache"),
                    body = rewritten.toByteArray(Charsets.UTF_8),
                )
            }
            if (forceHls && contentType.startsWith("image/", ignoreCase = true)) {
                val unwrapped = unwrapPngPrefixedStream(body.byteStream())
                if (unwrapped.wasUnwrapped || unwrapped.isTransportStream) {
                    Log.d(
                        "VideoPlayerActivity",
                        "Normalized image-labelled Cloudstream HLS segment target=$targetUrl " +
                            "contentType=$contentType unwrapped=${unwrapped.wasUnwrapped}",
                    )
                    return@getDynamicProxyUrl VideoLocalCacheProxy.DynamicResponse(
                        statusCode = upstreamResponse.code,
                        contentType = "video/mp2t",
                        headers = buildCloudstreamProxyHeaders(upstreamResponse)
                            .filterKeys { key ->
                                key.equals("Cache-Control", ignoreCase = true) ||
                                    (!unwrapped.wasUnwrapped && key.equals("Content-Length", ignoreCase = true))
                            },
                        bodyStream = unwrapped.stream,
                    )
                }
            }
            Log.d(
                "VideoPlayerActivity",
                "Cloudstream proxy passthrough target=$targetUrl contentType=$contentType",
            )
            VideoLocalCacheProxy.DynamicResponse(
                statusCode = upstreamResponse.code,
                contentType = contentType.ifBlank { "application/octet-stream" },
                headers = buildCloudstreamProxyHeaders(upstreamResponse),
                bodyStream = body.byteStream(),
            )
        }
    }

    private fun buildDynamicProxyBaseUrl(request: VideoLocalCacheProxy.DynamicRequest): String {
        val host = request.headers["host"].orEmpty().ifBlank { "127.0.0.1" }
        val dynamicIndex = request.pathSegments.indexOf("dynamic")
        val key = request.pathSegments.getOrNull(dynamicIndex + 1).orEmpty()
        return "http://$host/dynamic/$key"
    }

    private fun executeCloudstreamProxyRequest(
        url: String,
        headers: Map<String, String>,
    ): Response {
        val request = Request.Builder()
            .url(url)
            .apply {
                headers.forEach { (key, value) -> header(key, value) }
            }
            .get()
            .build()
        return runCatching {
            contentHttpClient.newCall(request).execute()
        }.getOrElse { error ->
            throw IllegalStateException("Failed to proxy Cloudstream request: $url", error)
        }
    }

    private fun isCloudstreamPlaylistResponse(
        targetUrl: String,
        contentType: String,
    ): Boolean {
        val lowerUrl = targetUrl.lowercase()
        val lowerContentType = contentType.lowercase()
        return lowerUrl.contains(".m3u8") ||
            lowerUrl.contains("/config-") ||
            lowerUrl.contains("/data-") ||
            lowerContentType.contains("mpegurl") ||
            lowerContentType.contains("application/x-mpegurl")
    }

    private fun rewriteCloudstreamPlaylistForProxy(
        playlist: String,
        baseUrl: String,
        proxyBaseUrl: String,
    ): String {
        val currentToken = Uri.parse(baseUrl).getQueryParameter("t").orEmpty()
        return playlist.lineSequence()
            .map { line ->
                if (line.startsWith("#")) {
                    rewritePlaylistDirective(line, baseUrl, proxyBaseUrl, currentToken)
                } else {
                    rewritePlaylistDataLine(line, baseUrl, proxyBaseUrl, currentToken)
                }
            }
            .joinToString("\n")
    }

    private fun rewritePlaylistDirective(
        line: String,
        baseUrl: String,
        proxyBaseUrl: String,
        currentToken: String,
    ): String {
        return Regex("""URI="([^"]+)"""").replace(line) { match ->
            val rewritten = rewritePlaylistUrl(match.groupValues[1], baseUrl, proxyBaseUrl, currentToken)
            "URI=\"$rewritten\""
        }
    }

    private fun rewritePlaylistDataLine(
        line: String,
        baseUrl: String,
        proxyBaseUrl: String,
        currentToken: String,
    ): String {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return line
        return rewritePlaylistUrl(trimmed, baseUrl, proxyBaseUrl, currentToken)
    }

    private fun rewritePlaylistUrl(
        rawUrl: String,
        baseUrl: String,
        proxyBaseUrl: String,
        currentToken: String,
    ): String {
        val normalized = rawUrl.trim()
        if (normalized.isEmpty()) return rawUrl
        val absoluteUrl = runCatching {
            val parsed = URI(normalized)
            if (parsed.scheme.isNullOrBlank()) {
                URI(baseUrl).resolve(normalized).toString()
            } else {
                normalized
            }
        }.getOrDefault(normalized)
        val resolved = runCatching { URI(absoluteUrl) }.getOrNull() ?: return rawUrl
        if (resolved.scheme != "https" && resolved.scheme != "http") {
            return rawUrl
        }
        val normalizedTargetUrl = if (currentToken.isNotBlank()) {
            Uri.parse(absoluteUrl).buildUpon()
                .clearQuery()
                .appendQueryParameter("t", currentToken)
                .build()
                .toString()
        } else {
            absoluteUrl
        }
        val proxyUrlBuilder = Uri.parse(proxyBaseUrl).buildUpon()
        if (isImageLabelledHlsSegment(normalizedTargetUrl)) {
            // FFmpeg also considers the URL suffix when selecting the demuxer for an HLS segment.
            // Keep the upstream URL in the query while exposing the actual MPEG-TS container locally.
            proxyUrlBuilder.appendPath("segment.ts")
        }
        return proxyUrlBuilder
            .appendQueryParameter("target64", encodeCloudstreamProxyTarget(normalizedTargetUrl))
            .build()
            .toString()
    }

    private fun encodeCloudstreamProxyTarget(url: String): String {
        return Base64.encodeToString(
            url.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

    private fun decodeCloudstreamProxyTarget(value: String): String? {
        return runCatching {
            Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun isImageLabelledHlsSegment(url: String): Boolean {
        return when (Uri.parse(url).lastPathSegment?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()) {
            "jpg", "jpeg", "png", "webp", "avif", "jxl" -> true
            else -> false
        }
    }

    private fun buildCloudstreamProxyHeaders(response: Response): Map<String, String> {
        return buildMap {
            response.header("Content-Length")?.let { put("Content-Length", it) }
            response.header("Accept-Ranges")?.let { put("Accept-Ranges", it) }
            response.header("Content-Range")?.let { put("Content-Range", it) }
            response.header("Cache-Control")?.let { put("Cache-Control", it) }
        }
    }

    private fun headersToMap(headers: okhttp3.Headers?): Map<String, String> {
        if (headers == null) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (i in 0 until headers.size) {
            map[headers.name(i)] = headers.value(i)
        }
        return map
    }

    private suspend fun List<ContentPage>.toFallbackVideos(repo: ContentRepository): List<Video> {
        return mapNotNull { page ->
            val streamUrl = runCatching { repo.getPageUrl(page) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            Video(
                videoUrl = streamUrl,
                videoTitle = page.playbackLabel.orEmpty(),
                resolution = page.playbackQuality,
                headers = page.headers
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { headers ->
                        Headers.headersOf(*headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
                    },
                subtitleTracks = page.externalSubtitleTracks.map {
                    eu.kanade.tachiyomi.animesource.model.Track(it.url, it.lang)
                },
            )
        }
    }

    /**
     * Collects the episode's Cloudstream links and starts the first one. True when playback started, or when the
     * failure was already reported to the viewer, so callers do not cover it with a generic error.
     */
    private suspend fun loadAndPlayCloudstreamChapter(
        repo: CloudstreamContentRepository,
        chapter: ContentChapter,
        source: ParsersContentSource,
        startMs: Long? = null,
        clearCache: Boolean = false,
        onFirstVideo: () -> Unit = {},
    ): Boolean {
        val loadingJob = currentCoroutineContext().job
        val playbackInstance = ++cloudstreamPlaybackInstance
        if (cloudstreamLinkJob !== loadingJob) {
            cloudstreamLinkJob?.cancel()
            cloudstreamLinkJob = loadingJob
        }
        cloudstreamFallbackJob?.cancel()
        cloudstreamFallbackJob = null
        closeSelectionDialog()
        actionDialogState = null
        if (::videoZoomController.isInitialized) {
            videoZoomController.reset()
        }
        currentVideoSource = source
        availableVideos = emptyList()
        resetSubtitleLoadState()
        failedCloudstreamMirrors.clear()
        cloudstreamPlaybackLinks.clear()
        currentVideoIndex = 0
        pendingExternalSubtitles = mergeLocalSubtitleTracks(
            emptyList(),
            currentUserLocalSubtitleTracks(),
        )
        pendingExternalAudio = emptyList()
        updateQualityButtonVisibility()
        val videosByUrl = LinkedHashMap<String, Video>()
        val subtitlesByUrl = LinkedHashMap<String, PlaybackSubtitle>()
        var startedVideoUrl: String? = null

        fun refreshVideos(): List<Video> {
            val sortedVideos = videosByUrl.values
                .toList()
                .sortedCloudstreamVideos()
                .sortedBy { video -> video.internalData == TORRENT_VIDEO_MARKER }
            availableVideos = sortedVideos
            val activeVideoUrl = currentMediaUrl.takeIf { startedVideoUrl != null } ?: startedVideoUrl
            currentVideoIndex = activeVideoUrl
                ?.let { url -> sortedVideos.indexOfFirst { it.videoUrl == url } }
                ?.takeIf { it >= 0 }
                ?: 0
            updateQualityButtonVisibility()
            return sortedVideos
        }

        var preferenceWaitJob: Job? = null

        // With a preferred quality, a link that exceeds it waits for a better fit until [waitForPreferred] is off.
        fun startPlayerFromAvailableLink(waitForPreferred: Boolean = false): Boolean {
            if (startedVideoUrl != null) return true
            val videos = refreshVideos()
            val quality = appSettings.videoStreamingQuality
            val selected = if (quality <= 0) {
                videos.firstOrNull()
            } else {
                val mangaId = currentMangaContent()?.id ?: 0L
                val direct = videos.filterNot { it.internalData == TORRENT_VIDEO_MARKER }.ifEmpty { videos }
                val remembered = RememberedVideoStream.decode(appSettings.getRememberedVideoStream(mangaId))
                val fits = if (remembered != null) {
                    direct.indexOfRemembered(remembered) != null
                } else {
                    direct.any { it.fitsStreamingQuality(quality, adaptive = it.internalData == HLS_VIDEO_MARKER) }
                }
                if (waitForPreferred && !fits) return false
                direct.getOrNull(initialVideoIndex(direct, mangaId))
            } ?: return false
            preferenceWaitJob?.takeIf { waitForPreferred }?.cancel()
            startedVideoUrl = selected.videoUrl
            currentVideoIndex = availableVideos.indexOfFirst { it.videoUrl == selected.videoUrl }
                .takeIf { it >= 0 }
                ?: 0
            updateExternalSubtitleCatalog(subtitlesByUrl.values.toList())
            Log.d(
                "VideoPlayerActivity",
                "Starting Cloudstream playback after link collection url=${selected.videoUrl} " +
                    "available=${availableVideos.size}",
            )
            onFirstVideo()
            startPlayback(
                selected.videoUrl,
                source,
                headersToMap(selected.headers),
                startMs,
                isTorrent = selected.internalData == TORRENT_VIDEO_MARKER || selected.videoUrl.isTorrentLocator(),
                forceHls = selected.internalData == HLS_VIDEO_MARKER,
            )
            return true
        }

        // Some Cloudstream extensions host an AppCompat DialogFragment directly from loadLinks
        // (for example, a Turnstile challenge). Register this activity explicitly because the
        // plugin callback can outlive normal activity lifecycle callback ordering.
        com.lagradost.cloudstream3.CommonActivity.INSTANCE.setActivityInstance(this)
        Log.d(
            "VideoPlayerActivity",
            "Cloudstream activity bridge registered chapter=${chapter.id} activity=${javaClass.simpleName}",
        )
        var missingNewPipe: CloudstreamMissingNewPipeException? = null
        val playbackEvents = repo.getPlaybackEvents(chapter, clearCache)
            .let { if (canProbeUserRequest(repo.source)) it.flowOn(org.skepsun.kototoro.sourcescore.domain.ProbeOrigin.User) else it }
            .onStart { setCloudstreamLinkResolutionActive(playbackInstance, true) }
            .onCompletion { setCloudstreamLinkResolutionActive(playbackInstance, false) }
            .catch { error -> missingNewPipe = error as? CloudstreamMissingNewPipeException ?: throw error }
        playbackEvents.collect { event ->
            if (playbackInstance != cloudstreamPlaybackInstance) return@collect
            when (event) {
                is CloudstreamPlaybackEvent.Link -> {
                    event.page.externalSubtitleTracks.forEach { sourceTrack ->
                        subtitlesByUrl.putIfAbsent(
                            sourceTrack.url,
                            sourceTrack.toCloudstreamPlaybackSubtitle(),
                        )
                    }
                    val video = listOf(event.page).toFallbackVideos(repo).firstOrNull() ?: return@collect
                    val updatedVideo = video.copy(
                        videoTitle = video.videoTitle,
                        subtitleTracks = subtitlesByUrl.values.map { subtitle ->
                            eu.kanade.tachiyomi.animesource.model.Track(
                                url = subtitle.uri.toString(),
                                lang = subtitle.label,
                            )
                        },
                        internalData = when (event.type) {
                            com.lagradost.cloudstream3.utils.ExtractorLinkType.MAGNET,
                            com.lagradost.cloudstream3.utils.ExtractorLinkType.TORRENT -> TORRENT_VIDEO_MARKER
                            com.lagradost.cloudstream3.utils.ExtractorLinkType.M3U8 -> HLS_VIDEO_MARKER
                            else -> video.internalData
                        },
                    )
                    if (videosByUrl.putIfAbsent(video.videoUrl, updatedVideo) != null) return@collect
                    cloudstreamPlaybackLinks[video.videoUrl] = event
                    refreshVideos()
                    // Match Cloudstream's generator behavior: publish and consume links as callbacks
                    // arrive instead of waiting for every extractor to finish.
                    if (startedVideoUrl != null && currentMediaUrl in failedCloudstreamMirrors &&
                        cloudstreamFallbackJob?.isActive != true
                    ) {
                        tryNextCloudstreamMirror("new_mirror_available", null)
                    } else if (!startPlayerFromAvailableLink(waitForPreferred = true) && preferenceWaitJob == null) {
                        // A slow extractor must not hold the episode back indefinitely.
                        preferenceWaitJob = lifecycleScope.launch {
                            delay(CLOUDSTREAM_PREFERRED_QUALITY_WAIT_MS)
                            if (playbackInstance == cloudstreamPlaybackInstance) startPlayerFromAvailableLink()
                        }
                    }
                }
                is CloudstreamPlaybackEvent.Subtitle -> {
                    if (!event.track.url.startsWith("http://") && !event.track.url.startsWith("https://")) {
                        Log.d(
                            "VideoPlayerActivity",
                            "Ignoring Cloudstream subtitle with unsupported URL",
                        )
                        return@collect
                    }
                    val track = event.track.toCloudstreamPlaybackSubtitle()
                    if (subtitlesByUrl.putIfAbsent(event.track.url, track) != null) return@collect
                    val updatedVideos = videosByUrl.values.map { video ->
                        video.copy(
                            videoTitle = video.videoTitle,
                            subtitleTracks = subtitlesByUrl.values.map { subtitle ->
                                eu.kanade.tachiyomi.animesource.model.Track(
                                    url = subtitle.uri.toString(),
                                    lang = subtitle.label,
                                )
                            },
                        )
                    }
                    videosByUrl.clear()
                    updatedVideos.forEach { videosByUrl[it.videoUrl] = it }
                    updateExternalSubtitleCatalog(subtitlesByUrl.values.toList())
                    refreshVideos()
                    autoSelectLateSubtitle()
                }
            }
        }
        preferenceWaitJob?.cancel()
        if (playbackInstance != cloudstreamPlaybackInstance) return false
        missingNewPipe?.let { error ->
            // Links collected before the failure are still playable.
            if (videosByUrl.isNotEmpty()) startPlayerFromAvailableLink()
            Log.w("VideoPlayerActivity", "Cloudstream plugin needs NewPipe source=${source.name}", error)
            showPlayerMessage(error.getDisplayMessage(resources), SnackbarDuration.Long)
            return true
        }
        refreshVideos()
        return startPlayerFromAvailableLink()
    }

    private fun mergeHeaders(
        base: Map<String, String>?,
        extra: Map<String, String>?,
    ): Map<String, String> {
        if (base.isNullOrEmpty()) return extra.orEmpty()
        if (extra.isNullOrEmpty()) return base
        return base.toMutableMap().apply { putAll(extra) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        resetTimelinePreview()
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != Configuration.ORIENTATION_PORTRAIT) collapsePortraitEpisodes()
        applyPlayerUiState(playerUiState)
        applyControlsAlpha()
        applySubtitleOverlayStyle()
        updateTitleAndSubtitle()
    }

    private fun toggleUiVisibility() {
        if (isScreenLocked) return // no-op when locked
        setUiIsVisible(!isUiVisible)
    }

    private fun applyControlsAlpha() {
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, playerRoot).setAppearanceLightStatusBars(false)
    }

    private fun setUiIsVisible(visible: Boolean) {
        applyPlayerUiState(if (visible) PlayerUiState.ControlsVisible else PlayerUiState.Hidden)
    }

    private val keepTvControlsVisibleForDialog: Boolean
        get() = tvPresentationEnabled && (
            actionDialogState != null || selectionDialogState != null || chapterDialogState != null ||
                subtitleSettingsDialogVisible || pendingSubtitleEncoding != null || onlineSubtitleQuery != null || superResolutionDialogVisible || dlnaDialogState != null ||
                videoAnnotationState != null || videoInfoDialogText != null || nativeInitErrorVisible
            )

    /**
     * On a television every menu is a focusable popup window of its own, so leaving the panel that
     * opened a sub-surface composed paints two stacked cards: the sub-surface covers the center while
     * the parent's other rows peek out around it. The panel state is kept, only its rendering is
     * suppressed, so the panel comes back by itself when the sub-surface closes.
     */
    private val tvPanelCoveredByWindow: Boolean
        get() = tvPresentationEnabled && (
            selectionDialogState != null || chapterDialogState != null || subtitleSettingsDialogVisible || pendingSubtitleEncoding != null || onlineSubtitleQuery != null ||
                superResolutionDialogVisible || dlnaDialogState != null || videoAnnotationState != null ||
                videoInfoDialogText != null || nativeInitErrorVisible
            )

    private fun pauseControlsAutoHide() {
        playerRoot.removeCallbacks(hideUiRunnable)
    }

    /**
     * A paused player keeps the chrome on TV. The remote user parks on a control (a note, a track,
     * the speed label) while reading it, and an auto-hide tick would delete that control from the
     * tree under the focus ring: the next OK press would then only re-show the chrome with focus
     * re-homed on play/pause, which reads as "the remote dropped my press".
     */
    private fun chromeMustStayForRemote(): Boolean = tvPresentationEnabled && videoPlayer?.isPlaying != true

    private fun restartControlsAutoHide() {
        playerRoot.removeCallbacks(hideUiRunnable)
        if (
            playerUiState == PlayerUiState.ControlsVisible &&
            !keepTvControlsVisibleForDialog &&
            !chromeMustStayForRemote()
        ) {
            playerRoot.postDelayed(hideUiRunnable, autoHideDelayMs.toLong())
        }
    }

    private fun applyPlayerUiState(state: PlayerUiState) {
        playerUiState = state
        isUiVisible = state == PlayerUiState.ControlsVisible

        val controlsVisible = state == PlayerUiState.ControlsVisible
        systemUiController.setSystemUiVisible(false)

        if (state != PlayerUiState.Locked) unlockButtonVisible = false

        playerRoot.removeCallbacks(hideUiRunnable)
        playerRoot.removeCallbacks(progressUpdateRunnable)
        playerRoot.removeCallbacks(hideLockUiRunnable)
        playerRoot.removeCallbacks(controllerProgressRunnable)

        if (controlsVisible) {
            if (!isHorizontalScrubbing && !isUserScrubbing && verticalAdjustMode == 0) {
                restartControlsAutoHide()
            }
            playerRoot.postDelayed(progressUpdateRunnable, progressUpdateIntervalMs.toLong())
            playerRoot.postDelayed(controllerProgressRunnable, progressUpdateIntervalMs.toLong())
        }
        syncComposeControlState()
        spaceSwitcherDelegate.setControlsVisible(playerUiState == PlayerUiState.ControlsVisible)
    }

    // ==================== Screen Lock ====================

    private val lockAutoHideDelayMs = 3000L
    private val hideLockUiRunnable = Runnable { unlockButtonVisible = false }

    private fun enterScreenLock() {
        resetTimelinePreview()
        collapsePortraitEpisodes()
        isScreenLocked = true
        spaceSwitcherDelegate.invalidateAvailability()
        updateScreenLockButtonState()
        applyPlayerUiState(PlayerUiState.Locked)
    }

    private fun exitScreenLock() {
        isScreenLocked = false
        spaceSwitcherDelegate.invalidateAvailability()
        updateScreenLockButtonState()
        playerRoot.removeCallbacks(hideLockUiRunnable)
        unlockButtonVisible = false
        applyPlayerUiState(PlayerUiState.ControlsVisible)
    }

    private fun showLockedUi() {
        playerRoot.removeCallbacks(hideLockUiRunnable)
        unlockButtonVisible = true
        playerRoot.postDelayed(hideLockUiRunnable, lockAutoHideDelayMs)
    }

    // ==================== Intro/Outro Skip ====================

    private fun loadIntroOutroSettings() {
        val manga = currentMangaContent()
        currentMangaId = manga?.id ?: 0L
        introEndMs = if (currentMangaId != 0L) appSettings.getIntroEndMs(currentMangaId) else 0L
        outroStartMs = if (currentMangaId != 0L) appSettings.getOutroStartMs(currentMangaId) else 0L
        hasSkippedIntro = false
        hasTriggeredOutro = false
        updateIntroOutroButtonState()
    }

    private fun trySkipIntro() {
        if (introEndMs > 0 && !hasSkippedIntro) {
            val pos = videoPlayer?.positionMs ?: return
            if (pos < introEndMs) {
                hasSkippedIntro = true
                videoPlayer?.seekTo(introEndMs)
                showPlayerMessage(R.string.video_skipping_intro)
            }
        }
    }

    private fun updateIntroOutroButtonState() {
        syncComposeControlState()
    }

    private fun updateScreenLockButtonState() {
        syncComposeControlState()
    }

    // The compact/TV overflow hides subtitles. Keep the timestamp in the visible action title.
    private fun markerTitle(titleRes: Int, positionMs: Long): String {
        val label = getString(titleRes)
        return videoMarkerTime(positionMs)?.let { "$label $it" } ?: label
    }

    private fun showOverflowMenu(anchorBounds: IntRect = lastMoreAnchorBounds) {
        if (anchorBounds != IntRect.Zero) {
            lastMoreAnchorBounds = anchorBounds
        }
        // Ordered by section: the diagnostic entry is last even though it is declared in the middle of the list, so the
        // menu never puts a codec dump between "save to library" and "settings".
        actionDialogState = VideoActionDialogState(
            title = getString(R.string.options),
            items = orderVideoPlayerMoreItems(listOfNotNull(
                VideoActionDialogItem(
                    title = getString(R.string.video_quality),
                    iconRes = R.drawable.ic_settings,
                    onClick = { onComposePlayerAction(VideoPlayerAction.OpenQuality(lastMoreAnchorBounds)) },
                ).takeIf { availableVideos.isNotEmpty() },
                // The row drops the speed label at the narrowest tier, and the note button below it, so both controls
                // have to stay reachable from this menu.
                VideoActionDialogItem(
                    title = getString(R.string.video_playback_speed),
                    subtitle = composeControlState.playbackSpeedLabel,
                    iconRes = R.drawable.ic_timelapse,
                    onClick = { onComposePlayerAction(VideoPlayerAction.OpenPlaybackSpeed(lastMoreAnchorBounds)) },
                ),
                VideoActionDialogItem(
                    title = markerTitle(R.string.video_mark_intro, introEndMs),
                    iconRes = R.drawable.ic_mark_intro,
                    onClick = { onComposePlayerAction(VideoPlayerAction.ToggleIntroMarker) },
                ),
                VideoActionDialogItem(
                    title = markerTitle(R.string.video_mark_outro, outroStartMs),
                    iconRes = R.drawable.ic_mark_outro,
                    onClick = { onComposePlayerAction(VideoPlayerAction.ToggleOutroMarker) },
                ),
                VideoActionDialogItem(
                    title = getString(R.string.video_reload),
                    iconRes = R.drawable.ic_retry,
                    onClick = ::reloadPlayback,
                ),
                VideoActionDialogItem(
                    title = getString(if (companionSession?.isClosed == false) R.string.video_companion_close else R.string.video_companion_open),
                    iconRes = R.drawable.ic_picture_in_picture,
                    onClick = ::openVideoCompanion,
                ).takeIf { companionSession?.isClosed == false || companionEligible() },
                VideoActionDialogItem(
                    title = getString(R.string.open_external_player),
                    iconRes = R.drawable.ic_open_external,
                    onClick = ::openInExternalPlayer,
                ).takeIf { aniyomiHostedStream == null },
                VideoActionDialogItem(
                    title = getString(R.string.cast_to_device),
                    iconRes = R.drawable.ic_cast,
                    onClick = ::showDlnaDeviceSheet,
                ).takeIf { aniyomiHostedStream == null },
                VideoActionDialogItem(
                    title = getString(R.string.video_picture_in_picture),
                    iconRes = R.drawable.ic_picture_in_picture,
                    onClick = { enterPictureInPicture(showUnsupported = true) },
                ),
                VideoActionDialogItem(
                    title = getString(R.string.ai_video_enhancement_settings),
                    iconRes = R.drawable.ic_auto_fix,
                    onClick = ::showVideoSuperResolutionSheet,
                ),
                VideoActionDialogItem(
                    title = getString(R.string.video_screenshot),
                    iconRes = R.drawable.ic_save,
                    onClick = ::takeScreenshot,
                ),
                VideoActionDialogItem(
                    title = getString(R.string.video_add_note),
                    iconRes = R.drawable.ic_comment,
                    onClick = ::openVideoAnnotation,
                ),
                VideoActionDialogItem(
                    title = getString(R.string.save_manga_video),
                    iconRes = R.drawable.ic_download,
                    onClick = ::downloadCurrentChapter,
                ),
                VideoActionDialogItem(
                    title = getString(R.string.video_detail),
                    iconRes = R.drawable.ic_info_outline,
                    section = VideoPlayerMoreSection.DIAGNOSTICS,
                    onClick = ::openVideoDetails,
                ),
                VideoActionDialogItem(
                    title = getString(R.string.settings),
                    iconRes = R.drawable.ic_settings,
                    onClick = {
                        showVideoSettingsPanel(
                            anchorBounds = lastMoreAnchorBounds,
                            onBack = { showOverflowMenu(lastMoreAnchorBounds) },
                        )
                    },
                ),
            )) { it.section },
            anchorBounds = lastMoreAnchorBounds,
            columns = 2,
        )
    }

    private fun buildPlayerSettingsActions(): List<PlayerSettingsAction> {
        val enabledText = getString(R.string.enabled)
        val disabledText = getString(R.string.disabled)
        return listOf(
            PlayerSettingsAction(
                title = getString(R.string.video_default_speed),
                subtitle = "%.2fx".format(appSettings.videoDefaultSpeed),
                iconRes = org.skepsun.kototoro.R.drawable.ic_timelapse,
                onClick = ::showDefaultPlaybackSpeedDialog,
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_seek_forward_time),
                subtitle = "${appSettings.videoSeekForwardMs / 1000}s",
                iconRes = org.skepsun.kototoro.R.drawable.ic_fast_forward,
                onClick = {
                    showSeekIntervalDialog(
                        titleRes = R.string.video_seek_forward_time,
                        currentMs = appSettings.videoSeekForwardMs,
                    ) { appSettings.videoSeekForwardMs = it }
                },
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_seek_backward_time),
                subtitle = "${appSettings.videoSeekBackwardMs / 1000}s",
                iconRes = org.skepsun.kototoro.R.drawable.ic_fast_rewind,
                onClick = {
                    showSeekIntervalDialog(
                        titleRes = R.string.video_seek_backward_time,
                        currentMs = appSettings.videoSeekBackwardMs,
                    ) { appSettings.videoSeekBackwardMs = it }
                },
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_swipe_seek_range),
                subtitle = swipeSeekRangeLabel(appSettings.videoSwipeSeekRangeSec),
                iconRes = org.skepsun.kototoro.R.drawable.ic_timelapse,
                onClick = ::showSwipeSeekRangeDialog,
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_danmaku_enabled),
                subtitle = if (appSettings.videoDanmakuEnabled) enabledText else disabledText,
                iconRes = org.skepsun.kototoro.R.drawable.ic_danmaku,
                isChecked = appSettings.videoDanmakuEnabled,
                onClick = {
                    appSettings.videoDanmakuEnabled = !appSettings.videoDanmakuEnabled
                    applyDanmakuSettings()
                },
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_double_tap_seek),
                subtitle = if (appSettings.videoDoubleTapSeekEnabled) enabledText else disabledText,
                iconRes = org.skepsun.kototoro.R.drawable.ic_gesture_double_tap,
                isChecked = appSettings.videoDoubleTapSeekEnabled,
                onClick = {
                    appSettings.videoDoubleTapSeekEnabled = !appSettings.videoDoubleTapSeekEnabled
                },
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_volume_boost),
                subtitle = if (appSettings.videoVolumeBoostEnabled) enabledText else disabledText,
                iconRes = org.skepsun.kototoro.R.drawable.ic_settings,
                isChecked = appSettings.videoVolumeBoostEnabled,
                onClick = {
                    appSettings.videoVolumeBoostEnabled = !appSettings.videoVolumeBoostEnabled
                    applyPlaybackOptions()
                },
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_auto_next),
                subtitle = if (appSettings.videoAutoNextEnabled) enabledText else disabledText,
                iconRes = org.skepsun.kototoro.R.drawable.ic_action_resume,
                isChecked = appSettings.videoAutoNextEnabled,
                onClick = {
                    appSettings.videoAutoNextEnabled = !appSettings.videoAutoNextEnabled
                },
            ),
            PlayerSettingsAction(
                title = getString(R.string.video_auto_picture_in_picture),
                subtitle = if (appSettings.videoAutoPictureInPicture) enabledText else disabledText,
                iconRes = R.drawable.ic_picture_in_picture,
                isChecked = appSettings.videoAutoPictureInPicture,
                onClick = {
                    appSettings.videoAutoPictureInPicture = !appSettings.videoAutoPictureInPicture
                    refreshPipParams()
                },
            ).takeIf { supportsVideoPip },
        ).filterNotNull()
    }

    private fun collapsePortraitEpisodes(): Boolean {
        if (!portraitEpisodesExpanded) return false
        portraitEpisodesExpanded = false
        return true
    }

    private fun openEpisodeSelection(anchorBounds: IntRect) {
        if (canShowPortraitEpisodes(
                resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT,
                tvPresentationEnabled,
                inVideoPip,
                isScreenLocked,
                playerChapterList().isNotEmpty(),
            )
        ) {
            actionDialogState = null
            chapterDialogState = null
            portraitEpisodesExpanded = !portraitEpisodesExpanded
        } else {
            showChapterSelectionPanel(anchorBounds)
        }
    }

    private fun showChapterSelectionPanel(anchorBounds: IntRect) {
        val chapters = playerChapterList()
        if (chapters.isEmpty()) return

        val currentId = readerState?.chapterId
        val groups = groupPlayerChapters(chapters)
        actionDialogState = null
        chapterDialogState = VideoChapterDialogState(
            title = getString(R.string.chapters),
            groups = groups,
            currentChapterId = currentId,
            initialPage = findPlayerChapterGroupIndex(groups, currentId),
            initialGridView = chaptersViewModel.isChaptersInGridView.value,
            ungroupedTitle = getString(R.string.video_chapter_group_ungrouped),
            anchorBounds = anchorBounds,
        )
    }

    private fun playerChapterList(): List<ContentChapter> {
        return chaptersViewModel.getAllChapters().ifEmpty {
            currentMangaContent()?.chapters.orEmpty()
        }
    }

    private fun downloadCurrentChapter() {
        val manga = mangaContent ?: run {
            showPlayerMessage(R.string.operation_not_supported)
            return
        }
        val chapterId = readerState?.chapterId ?: run {
            showPlayerMessage(R.string.operation_not_supported)
            return
        }
        val url = currentMediaUrl
        val headers = currentMediaHeaders.orEmpty()
        downloadSizeJob?.cancel()
        downloadSizeJob = lifecycleScope.launch {
            val size = url
                ?.takeIf { it.isNotBlank() }
                ?.let { withTimeoutOrNull(VIDEO_SIZE_MEASURE_TIMEOUT_MS) { videoSizeProbe.measure(it, headers) } }
                ?.takeIf { it.bytes > 0 }
                ?.let { (if (it.isEstimated) "~" else "") + formatVideoSize(it.bytes) }
            when {
                size == null -> startChapterDownload(manga, chapterId)
                else -> MaterialAlertDialogBuilder(this@VideoPlayerActivity)
                    .setTitle(R.string.save_manga_video)
                    .setMessage(getString(R.string.size_s, size))
                    .setPositiveButton(R.string.confirm) { _, _ -> startChapterDownload(manga, chapterId) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun startChapterDownload(manga: Content, chapterId: Long) {
        val task = DownloadTask(
            mangaId = manga.id,
            displayMangaId = manga.id,
            isPaused = false,
            isSilent = false,
            chaptersIds = longArrayOf(chapterId),
            destination = null,
            format = null,
            allowMeteredNetwork = true,
        )
        lifecycleScope.launch {
            downloadScheduler.schedule(setOf(manga to task))
            showPlayerMessage(R.string.download_started)
        }
    }

    /** The work the markers belong to; the content can arrive after the first load, so it is resolved again here. */
    private fun markerTargetId(): Long {
        if (currentMangaId == 0L) currentMangaId = currentMangaContent()?.id ?: 0L
        if (currentMangaId == 0L) showPlayerMessage(R.string.video_skip_marker_unavailable)
        return currentMangaId
    }

    private fun toggleIntroMarker() {
        if (markerTargetId() == 0L) return
        if (introEndMs > 0) {
            introEndMs = 0L
            appSettings.clearIntroEndMs(currentMangaId)
            showPlayerMessage(R.string.video_skip_intro_cleared)
        } else {
            val pos = videoPlayer?.positionMs ?: return
            introEndMs = pos
            appSettings.setIntroEndMs(currentMangaId, pos)
            showPlayerMessage(getString(R.string.video_skip_intro_set, formatPlaybackTime(pos, padMinutes = true)))
        }
        updateIntroOutroButtonState()
    }

    private fun toggleOutroMarker() {
        if (markerTargetId() == 0L) return
        if (outroStartMs > 0) {
            outroStartMs = 0L
            appSettings.clearOutroStartMs(currentMangaId)
            showPlayerMessage(R.string.video_skip_outro_cleared)
        } else {
            val pos = videoPlayer?.positionMs ?: return
            outroStartMs = pos
            appSettings.setOutroStartMs(currentMangaId, pos)
            showPlayerMessage(getString(R.string.video_skip_outro_set, formatPlaybackTime(pos, padMinutes = true)))
        }
        updateIntroOutroButtonState()
    }

    private fun updatePlaybackMenu() {
        syncComposeControlState()
    }

    private fun applyPlaybackBackground() {
        playerRoot.setBackgroundColor(android.graphics.Color.BLACK)
    }

    private fun deriveEpisodeTitle(url: String): String {
        return runCatching {
            val uri = Uri.parse(url)
            val raw = uri.lastPathSegment ?: url
            URLDecoder.decode(raw, "UTF-8")
        }.getOrElse { url }
    }

    private fun currentReaderStateOrIntent(): ReaderState? {
        return readerState
    }

    private fun extractChapterInfo(): Pair<String, String> {
        // Extract manga and state from intent
        val manga = currentMangaContent()
        val state = currentReaderStateOrIntent()
        val fallbackUrl = currentMediaUrl ?: intent.getStringExtra(AppRouter.KEY_URL)

        // Extract title: prioritize manga.title, then KEY_TITLE, then URL-derived
        val title = manga?.title
            ?: intent.getStringExtra(AppRouter.KEY_TITLE).takeUnless { it.isNullOrBlank() }
            ?: fallbackUrl?.let { deriveEpisodeTitle(it) }
            ?: ""

        // Extract chapter name: prioritize chapter.name from manga.chapters, then URL-derived
        val chapterName = if (manga != null && state != null) {
            val chapter = manga.chapters?.find { it.id == state.chapterId }
            if (manga.source is CloudstreamSource && chapter != null) {
                resolveCloudstreamEpisodeTitle(chapter.title, chapter.number.toInt())
            } else {
                chapter?.title?.takeIf { it.isNotBlank() }
                    ?: fallbackUrl?.let { deriveEpisodeTitle(it) }
                    ?: ""
            }
        } else {
            fallbackUrl?.let { deriveEpisodeTitle(it) }
                ?: ""
        }

        return Pair(title, chapterName)
    }

    private fun updateTitleAndSubtitle() {
        syncComposeControlState()
    }

    private fun loadPendingExternalTracks() {
        autoSelectTracksByLanguage()
    }

    private fun currentUserLocalSubtitleTracks(): List<PlaybackSubtitle> =
        listOfNotNull(localSubtitleState.pendingTrack, localSubtitleState.selectedTrack)

    private fun subtitlePanelIndexFor(trackId: String?, tracks: List<PlaybackSubtitle>): Int {
        if (trackId == null) return 0
        return tracks.indexOfFirst { it.id == trackId }.takeIf { it >= 0 }?.plus(1) ?: 0
    }

    private fun updateExternalSubtitleCatalog(tracks: List<PlaybackSubtitle>) {
        val associated = resolveSubtitleLineByUniqueHost(
            tracks.distinctBy(PlaybackSubtitle::id),
            availableVideos.map { it.videoUrl to it.videoTitle },
        )
        pendingExternalSubtitles = mergeLocalSubtitleTracks(
            associated,
            currentUserLocalSubtitleTracks(),
        )
        if (::subtitleSessionController.isInitialized) {
            subtitleSessionController.setActivePlaybackLine(currentMediaUrl)
            subtitleSessionController.updateExternalTracks(
                pendingExternalSubtitles.filterNot { track ->
                    track.uri?.toString()?.let { AniyomiHostedStream.isPlaceholder(it) } == true
                },
            )
        }
        subtitleCatalogVersion++
    }

    private fun isOnlineSubtitleMediaCurrent(media: OnlineSubtitleMedia): Boolean =
        onlineSubtitleMedia === media && currentMediaUrl == media.url && activeSubtitleStreamKey == media.streamKey &&
            currentReaderStateOrIntent()?.chapterId == media.chapterId && !isFinishing && !isDestroyed

    private fun openOnlineSubtitleSearch() {
        if (subtitleStreamTransitioning || subtitleExportBusy || pendingOnlineSubtitleSave != null) return
        cancelPendingSubtitleOffset()
        val mediaUrl = currentMediaUrl
        if (mediaUrl.isNullOrBlank() || videoPlayer == null || localSubtitleState.inFlight) {
            showPlayerMessage(R.string.video_subtitle_online_no_media)
            return
        }
        if (mediaUrl.isTorrentLocator()) {
            showPlayerMessage(R.string.video_subtitle_local_torrent_unsupported)
            return
        }
        closeOnlineSubtitleSearch(restoreTracks = false)
        val media = OnlineSubtitleMedia(mediaUrl, currentReaderStateOrIntent()?.chapterId, activeSubtitleStreamKey)
        onlineSubtitleMedia = media
        val content = currentMangaContent()
        // Episode or season labels are not guaranteed to be TMDB numbering. Require user confirmation.
        // Do not derive a query from a stream URL (which could contain private media tokens).
        val initial = SubtitleSearchQuery(
            title = content?.title.orEmpty().ifBlank { intent.getStringExtra(AppRouter.KEY_TITLE).orEmpty() },
            kind = SubtitleMediaKind.SERIES,
            languages = listOfNotNull(normalizeSubtitleLanguage(java.util.Locale.getDefault().toLanguageTag())),
        )
        lifecycleScope.launch {
            val (configured, query) = withContext(Dispatchers.IO) {
                val configured = onlineSubtitleStoreLazy.value.configuredProviders()
                val query = content?.id?.let { id ->
                    try {
                        val dao = onlineSubtitleDatabase.getTrackingSiteDao()
                        val provider = org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService.TMDB.id
                        val link = dao.findLinksByManga(provider, id).filter { it.isManual }.singleOrNull()
                        val item = link?.let { dao.findItem(provider, it.remoteId) }
                        val url = item?.siteUrl?.let { java.net.URI(it) }
                        val match = url?.takeIf {
                            it.scheme == "https" && it.host in setOf("www.themoviedb.org", "themoviedb.org")
                        }?.path?.let { Regex("^/(movie|tv)/([0-9]+)(?:-[^/]+)?/?$").matchEntire(it) }
                        val tmdbId = match?.groupValues?.get(2)?.toLongOrNull()?.takeIf { it > 0 }
                        if (tmdbId == null) initial else initial.copy(
                            kind = if (match?.groupValues?.get(1) == "movie") SubtitleMediaKind.MOVIE else SubtitleMediaKind.SERIES,
                            tmdbId = tmdbId,
                            year = item?.year?.takeIf { it in 1870..2200 },
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        initial
                    }
                } ?: initial
                configured to query
            }
            if (!isOnlineSubtitleMediaCurrent(media)) return@launch
            if (!subtitleSettingsDialogVisible) {
                closeOnlineSubtitleSearch(restoreTracks = false)
                return@launch
            }
            onlineSubtitleConfigured = configured
            onlineSubtitleQuery = query
            subtitleSettingsDialogVisible = false
            pauseControlsAutoHide()
            syncComposeControlState()
        }
    }

    private fun cancelOnlineSubtitleRequests() {
        onlineSubtitleSearchJob?.cancel()
        onlineSubtitleDownloadJob?.cancel()
        onlineSubtitleSearchJob = null
        onlineSubtitleDownloadJob = null
        onlineSubtitleService = null
        onlineSubtitleResults = emptyList()
        onlineSubtitleSearching = false
        onlineSubtitleDownloading = false
        onlineSubtitleMessage = null
    }

    private fun closeOnlineSubtitleSearch(restoreTracks: Boolean) {
        val media = onlineSubtitleMedia ?: return
        val current = isOnlineSubtitleMediaCurrent(media)
        if (pendingSubtitleEncoding?.online === media) cancelSubtitleEncoding(restorePlayback = false)
        cancelOnlineSubtitleRequests()
        onlineSubtitleQuery = null
        onlineSubtitleMedia = null
        if (restoreTracks && current) showSubtitleSettingsDialog()
        syncComposeControlState()
    }

    private fun changeOnlineSubtitleKey(provider: SubtitleProviderId, key: String?) {
        val media = onlineSubtitleMedia ?: return
        if (onlineSubtitleSearching || onlineSubtitleDownloading) return
        cancelOnlineSubtitleRequests()
        onlineSubtitleSearching = true
        lifecycleScope.launch {
            try {
                val configured = withContext(Dispatchers.IO) {
                    val store = onlineSubtitleStoreLazy.value
                    if (key == null) store.remove(provider) else store.write(provider, key)
                    store.configuredProviders()
                }
                if (isOnlineSubtitleMediaCurrent(media)) onlineSubtitleConfigured = configured
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isOnlineSubtitleMediaCurrent(media)) {
                    onlineSubtitleMessage = getString(R.string.video_subtitle_online_failure_authentication)
                }
            } finally {
                if (isOnlineSubtitleMediaCurrent(media)) onlineSubtitleSearching = false
            }
        }
    }

    private fun searchOnlineSubtitles(query: SubtitleSearchQuery) {
        val media = onlineSubtitleMedia ?: return
        if (!isOnlineSubtitleMediaCurrent(media) || onlineSubtitleSearching || onlineSubtitleDownloading || pendingSubtitleEncoding != null) return
        cancelOnlineSubtitleRequests()
        onlineSubtitleSearching = true
        lifecycleScope.launchOnlineSubtitleRequest(register = { onlineSubtitleSearchJob = it }) request@{
            try {
                val service = withContext(Dispatchers.IO) {
                    onlineSubtitleStoreLazy.value.service(
                        onlineSubtitleClientLazy.value, "Kototoro v" + BuildConfig.VERSION_NAME,
                    )
                }
                if (!isOnlineSubtitleMediaCurrent(media)) return@request
                onlineSubtitleService = service
                service.search(query).collect { result ->
                    if (isOnlineSubtitleMediaCurrent(media) && onlineSubtitleService === service) {
                        onlineSubtitleResults = onlineSubtitleResults.filterNot { it.provider == result.provider } + result
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isOnlineSubtitleMediaCurrent(media)) {
                    onlineSubtitleMessage = getString(R.string.video_subtitle_online_failure_invalid_response)
                }
            } finally {
                // A new search can replace this one; don't reset the new operation's spinner.
                if (isOnlineSubtitleMediaCurrent(media) && onlineSubtitleSearchJob === currentCoroutineContext().job) {
                    onlineSubtitleSearching = false
                }
            }
        }
    }

    private fun downloadOnlineSubtitle(candidate: SubtitleCandidate, save: Boolean) {
        val media = onlineSubtitleMedia ?: return
        val service = onlineSubtitleService ?: return
        if (!isOnlineSubtitleMediaCurrent(media) || onlineSubtitleDownloading || pendingSubtitleEncoding != null ||
            pendingOnlineSubtitleSave != null || localSubtitleState.inFlight ||
            onlineSubtitleResults.none { candidate in it.candidates }
        ) return
        onlineSubtitleDownloading = true
        onlineSubtitleMessage = null
        lifecycleScope.launchOnlineSubtitleRequest(register = { onlineSubtitleDownloadJob = it }) request@{
            try {
                val raw = service.downloadRaw(candidate)
                if (!isOnlineSubtitleMediaCurrent(media) || onlineSubtitleService !== service) return@request
                val asset = try {
                    withContext(Dispatchers.Default) { normalizeSubtitleAsset(raw, languageHint = candidate.language) }
                } catch (failure: SubtitleProviderException) {
                    if (failure.reason != SubtitleProviderFailure.ENCODING_REQUIRED) throw failure
                    pendingSubtitleEncoding = PendingSubtitleEncoding(raw, online = media, service = service, candidate = candidate, save = save)
                    subtitleEncodingError = null
                    return@request
                }
                applyOnlineSubtitleAsset(media, service, candidate, asset, raw, save)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isOnlineSubtitleMediaCurrent(media)) {
                    // Only a known enum name may select an error string; no provider response, URL, key, or error body.
                    val reason = (failure as? SubtitleProviderException)?.reason
                    val res = when (reason?.name) {
                        "AUTHENTICATION" -> R.string.video_subtitle_online_failure_authentication
                        "RATE_LIMIT" -> R.string.video_subtitle_online_failure_rate_limit
                        "UNSUPPORTED" -> R.string.video_subtitle_online_failure_unsupported
                        "NOT_FOUND" -> R.string.video_subtitle_online_failure_not_found
                        "NETWORK" -> R.string.video_subtitle_online_failure_network
                        "INVALID_RESPONSE" -> R.string.video_subtitle_online_failure_invalid_response
                        "OVERSIZE" -> R.string.video_subtitle_online_failure_oversize
                        "ENCODING_REQUIRED" -> R.string.video_subtitle_online_failure_encoding_required
                        else -> R.string.video_subtitle_load_failed
                    }
                    onlineSubtitleMessage = getString(res)
                } else {
                    val request = localSubtitleState.request
                    val pending = localSubtitleState.pendingTrack
                    if (request != null && request.mediaUrl == media.url && isActiveLocalSubtitleRequest(request)) {
                        if (pending != null) rollbackLocalSubtitleAttempt(pending, request, R.string.video_subtitle_load_failed)
                        else failLocalSubtitlePicker(request, R.string.video_subtitle_load_failed)
                    }
                }
            } finally {
                if (isOnlineSubtitleMediaCurrent(media) && onlineSubtitleDownloadJob === currentCoroutineContext().job) {
                    onlineSubtitleDownloading = false
                }
            }
        }
    }

    private suspend fun applyOnlineSubtitleAsset(
        media: OnlineSubtitleMedia,
        service: OnlineSubtitleService,
        candidate: SubtitleCandidate,
        asset: SubtitleAsset,
        raw: SubtitleAsset,
        save: Boolean,
    ) {
        if (!isOnlineSubtitleMediaCurrent(media) || onlineSubtitleService !== service) return
        if (save) {
            pendingOnlineSubtitleSave = asset.copy(bytes = raw.bytes)
            try {
                onlineSubtitleSavePicker.launch(asset.fileName)
            } catch (_: Exception) {
                pendingOnlineSubtitleSave = null
                onlineSubtitleMessage = getString(R.string.video_subtitle_online_save_failed)
            }
            return
        }
        val timing = initialLocalSubtitleTiming(asset, raw, media.url, media.chapterId)
        val playback = withContext(Dispatchers.Default) { timing.playbackAsset() }
        val localFile = cacheLocalSubtitleAsset(playback)
        if (!isOnlineSubtitleMediaCurrent(media) || onlineSubtitleService !== service) return
        val player = videoPlayer ?: return
        // Capture the intent and time only now, not when search was opened. The video has kept playing.
        val request = LocalSubtitlePickerRequest(
            mediaUrl = media.url, chapterId = media.chapterId,
            wasPlaying = player.player.playWhenReady,
            playbackSpeed = player.player.playbackParameters.speed,
            previousManualSelection = userManualSubtitleSelection,
            previousSelectedTrackId = subtitleSessionController.state.value.selectedTrackId
                ?: player.getSubtitleTracks().firstOrNull { it.isSelected }?.id,
            streamKey = activeSubtitleStreamKey,
        )
        onlineSubtitleSearchJob?.cancel()
        onlineSubtitleSearchJob = null
        onlineSubtitleDownloadJob = null // don't cancel this coroutine during the existing local loader
        onlineSubtitleService = null
        onlineSubtitleQuery = null
        onlineSubtitleMedia = null
        onlineSubtitleResults = emptyList()
        onlineSubtitleSearching = false
        onlineSubtitleDownloading = false
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Loading(request))
        localSubtitlePickerJob = currentCoroutineContext().job
        startLocalSubtitleAttempt(
            Uri.fromFile(localFile),
            LocalSubtitleImportResult.Valid(
                subtitleAssetMimeType(asset),
                asset.fileName.substringBeforeLast('.'),
            ),
            request,
            candidate.language,
            timing,
        )
    }

    private fun retainedLocalSubtitleCachePaths(): Set<String> {
        val catalog = activePlaybackSubtitles + pendingExternalSubtitles + currentUserLocalSubtitleTracks()
        val configured = videoPlayer?.player?.currentMediaItem?.localConfiguration?.subtitleConfigurations.orEmpty()
        return (catalog.mapNotNull { it.uri } + configured.map { it.uri })
            .filter { it.scheme == "file" }.mapNotNull { it.path }.toSet()
    }

    private suspend fun cacheLocalSubtitleAsset(asset: SubtitleAsset): java.io.File {
        val retained = retainedLocalSubtitleCachePaths()
        return withContext(Dispatchers.IO) { onlineSubtitleStoreLazy.value.cache(asset, retained) }
    }

    private fun subtitleAssetMimeType(asset: SubtitleAsset): String = when (asset.fileName.substringAfterLast('.').lowercase()) {
        "vtt" -> MimeTypes.TEXT_VTT
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        else -> error("Unsupported subtitle format")
    }

    private fun subtitleFailureMessage(error: Exception): Int = when ((error as? SubtitleProviderException)?.reason) {
        SubtitleProviderFailure.ENCODING_REQUIRED -> R.string.video_subtitle_online_failure_encoding_required
        SubtitleProviderFailure.OVERSIZE -> R.string.video_subtitle_online_failure_oversize
        SubtitleProviderFailure.NOT_FOUND -> R.string.video_subtitle_online_failure_not_found
        SubtitleProviderFailure.AUTHENTICATION -> R.string.video_subtitle_online_failure_authentication
        SubtitleProviderFailure.RATE_LIMIT -> R.string.video_subtitle_online_failure_rate_limit
        SubtitleProviderFailure.NETWORK -> R.string.video_subtitle_online_failure_network
        SubtitleProviderFailure.UNSUPPORTED, SubtitleProviderFailure.INVALID_RESPONSE -> R.string.video_subtitle_unsupported_file
        else -> R.string.video_subtitle_load_failed
    }

    private fun isPendingSubtitleEncodingCurrent(pending: PendingSubtitleEncoding): Boolean =
        pendingSubtitleEncoding === pending && (
            pending.local?.let(::isActiveLocalSubtitleRequest)
                ?: (pending.online?.let(::isOnlineSubtitleMediaCurrent) == true && pending.service === onlineSubtitleService)
        )

    private fun cancelSubtitleEncoding(restorePlayback: Boolean) {
        val pending = pendingSubtitleEncoding ?: return
        pendingSubtitleEncoding = null
        subtitleEncodingJob?.cancel()
        subtitleEncodingJob = null
        subtitleEncodingBusy = false
        subtitleEncodingError = null
        val local = pending.local
        if (local != null && isActiveLocalSubtitleRequest(local)) {
            if (restorePlayback) restorePlaybackAfterLocalSubtitlePicker(local, restoreSpeed = true)
            clearLocalSubtitleInFlight()
        }
        syncComposeControlState()
    }

    private fun retrySubtitleEncoding(encoding: String) {
        val pending = pendingSubtitleEncoding ?: return
        if (!isPendingSubtitleEncodingCurrent(pending) || subtitleEncodingBusy) return
        subtitleEncodingBusy = true
        subtitleEncodingError = null
        lifecycleScope.launchOnlineSubtitleRequest(register = { subtitleEncodingJob = it }) request@{
            val asset = try {
                withContext(Dispatchers.Default) { normalizeSubtitleAsset(pending.raw, encoding, pending.candidate?.language) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isPendingSubtitleEncodingCurrent(pending)) {
                    subtitleEncodingError = getString(subtitleFailureMessage(failure))
                    subtitleEncodingBusy = false
                }
                return@request
            }
            if (!isPendingSubtitleEncodingCurrent(pending)) return@request
            pendingSubtitleEncoding = null
            subtitleEncodingJob = null
            subtitleEncodingBusy = false
            try {
                val local = pending.local
                if (local != null) {
                    localSubtitlePickerJob = currentCoroutineContext().job
                    applyLocalSubtitleAsset(local, asset, pending.raw)
                } else {
                    val media = requireNotNull(pending.online)
                    val service = requireNotNull(pending.service)
                    val candidate = requireNotNull(pending.candidate)
                    onlineSubtitleDownloadJob = currentCoroutineContext().job
                    onlineSubtitleDownloading = true
                    applyOnlineSubtitleAsset(media, service, candidate, asset, pending.raw, pending.save)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val local = localSubtitleState.request
                if (local != null && isActiveLocalSubtitleRequest(local)) {
                    val track = localSubtitleState.pendingTrack
                    if (track != null) rollbackLocalSubtitleAttempt(track, local, subtitleFailureMessage(failure))
                    else failLocalSubtitlePicker(local, subtitleFailureMessage(failure))
                } else if (pending.online?.let(::isOnlineSubtitleMediaCurrent) == true) {
                    onlineSubtitleMessage = getString(subtitleFailureMessage(failure))
                }
            } finally {
                if (onlineSubtitleDownloadJob === currentCoroutineContext().job) onlineSubtitleDownloading = false
            }
        }
    }

    private suspend fun initialLocalSubtitleTiming(
        asset: SubtitleAsset,
        raw: SubtitleAsset,
        mediaUrl: String?,
        chapterId: Long?,
    ): LocalSubtitleTiming {
        val content = currentMangaContent()
        val privateViewing = intent.getBooleanExtra(ReaderIntent.EXTRA_INCOGNITO, false) ||
            appSettings.isIncognitoModeEnabled(content?.isNsfw() == true)
        val key = if (privateViewing) null else localSubtitleTimingKey(content?.source?.name ?: currentVideoSource?.name, content?.id, chapterId, activeSubtitleStreamKey.takeIf { activeSubtitleStreamPersistable }, asset)
        val baseline = LocalSubtitleTiming(asset, originalExport = asset.copy(bytes = raw.bytes), persistenceKey = key)
        if (key == null) return baseline
        val offset = withContext(Dispatchers.IO) { onlineSubtitleStoreLazy.value.timingOffset(key) }
        if (offset == 0L) return baseline
        val timing = baseline.at(offset)
        // A saved negative shift can become invalid when validation rules change. Fall back safely.
        return try {
            withContext(Dispatchers.Default) { timing.playbackAsset() }
            timing
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            baseline
        }
    }

    private suspend fun applyLocalSubtitleAsset(request: LocalSubtitlePickerRequest, asset: SubtitleAsset, raw: SubtitleAsset) {
        val timing = initialLocalSubtitleTiming(asset, raw, request.mediaUrl, request.chapterId)
        val playback = withContext(Dispatchers.Default) { timing.playbackAsset() }
        val file = cacheLocalSubtitleAsset(playback)
        if (!isActiveLocalSubtitleRequest(request)) return
        startLocalSubtitleAttempt(
            Uri.fromFile(file),
            LocalSubtitleImportResult.Valid(subtitleAssetMimeType(asset), asset.fileName.substringBeforeLast('.')),
            request,
            timing = timing,
        )
    }

    private fun persistLocalSubtitleOffset(timing: LocalSubtitleTiming?, offset: Long?) {
        val key = timing?.persistenceKey ?: return
        if (offset == null || intent.getBooleanExtra(ReaderIntent.EXTRA_INCOGNITO, false) ||
            appSettings.isIncognitoModeEnabled(currentMangaContent()?.isNsfw() == true)
        ) return
        val revision = System.nanoTime()
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { onlineSubtitleStoreLazy.value.writeTimingOffset(key, offset, revision) }
        }
    }

    private fun currentLocalSubtitleTiming(): LocalSubtitleTiming? {
        val selected = localSubtitleState.selectedTrack ?: return null
        val state = subtitleSessionController.state.value
        return localSubtitleState.timing?.takeIf {
            state.selectedTrackId == selected.id && state.pendingTrackId == null
        }
    }

    private fun cancelPendingSubtitleOffset() {
        subtitleOffsetJob?.cancel()
        subtitleOffsetJob = null
        requestedSubtitleOffset = null
    }

    /** Combine rapid clicks before committing a single reload; every shift starts from original timing. */
    private fun adjustLocalSubtitleTiming(delta: Long?) {
        val timing = currentLocalSubtitleTiming() ?: return
        val track = localSubtitleState.selectedTrack ?: return
        if (localSubtitleState.inFlight || subtitleExportBusy) return
        val target = LocalSubtitleTiming.target(timing.offsetMillis, requestedSubtitleOffset, delta)
        cancelPendingSubtitleOffset()
        if (target == timing.offsetMillis) return
        requestedSubtitleOffset = target
        val mediaUrl = currentMediaUrl
        val chapterId = currentReaderStateOrIntent()?.chapterId
        lifecycleScope.launchOnlineSubtitleRequest(register = { subtitleOffsetJob = it }) offset@{
            kotlinx.coroutines.delay(220)
            if (currentMediaUrl != mediaUrl || currentReaderStateOrIntent()?.chapterId != chapterId ||
                currentLocalSubtitleTiming() !== timing || localSubtitleState.selectedTrack?.id != track.id ||
                localSubtitleState.inFlight
            ) {
                requestedSubtitleOffset = null
                return@offset
            }
            val player = videoPlayer ?: run { requestedSubtitleOffset = null; return@offset }
            val request = LocalSubtitlePickerRequest(
                mediaUrl, chapterId, player.player.playWhenReady, player.player.playbackParameters.speed,
                userManualSubtitleSelection, track.id, activeSubtitleStreamKey,
            )
            subtitleOffsetJob = null
            requestedSubtitleOffset = null
            localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Loading(request))
            localSubtitlePickerJob = currentCoroutineContext().job
            try {
                val next = timing.at(target)
                val shifted = withContext(Dispatchers.Default) { next.playbackAsset() }
                val file = cacheLocalSubtitleAsset(shifted)
                if (!isActiveLocalSubtitleRequest(request)) return@offset
                startLocalSubtitleAttempt(
                    Uri.fromFile(file),
                    LocalSubtitleImportResult.Valid(subtitleAssetMimeType(shifted), track.label),
                    request,
                    track.languageTag,
                    next,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActiveLocalSubtitleRequest(request)) {
                    val pending = localSubtitleState.pendingTrack
                    if (pending != null) rollbackLocalSubtitleAttempt(pending, request, R.string.video_subtitle_timing_failed)
                    else failLocalSubtitlePicker(request, R.string.video_subtitle_timing_failed)
                }
            }
        }
    }

    private fun saveCurrentSubtitle(adjusted: Boolean) {
        val timing = currentLocalSubtitleTiming() ?: return
        val track = localSubtitleState.selectedTrack ?: return
        if (localSubtitleState.inFlight || requestedSubtitleOffset != null || subtitleExportBusy || pendingOnlineSubtitleSave != null) return
        val url = currentMediaUrl
        val chapterId = currentReaderStateOrIntent()?.chapterId
        subtitleExportBusy = true
        lifecycleScope.launchOnlineSubtitleRequest(register = { subtitleExportJob = it }) export@{
            try {
                val asset = withContext(Dispatchers.Default) { timing.exportAsset(adjusted) }
                if (currentMediaUrl != url || currentReaderStateOrIntent()?.chapterId != chapterId ||
                    currentLocalSubtitleTiming() !== timing || localSubtitleState.selectedTrack?.id != track.id
                ) return@export
                pendingOnlineSubtitleSave = asset
                onlineSubtitleSavePicker.launch(asset.fileName)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pendingOnlineSubtitleSave = null
                showPlayerMessage(R.string.video_subtitle_online_save_failed)
            } finally {
                if (subtitleExportJob === currentCoroutineContext().job) subtitleExportBusy = false
            }
        }
    }

    private fun startLocalSubtitlePicker() {
        if (subtitleStreamTransitioning || subtitleExportBusy || pendingOnlineSubtitleSave != null) return
        cancelPendingSubtitleOffset()
        if (localSubtitleState.inFlight) return
        val player = videoPlayer ?: run {
            showPlayerMessage(R.string.video_subtitle_load_failed)
            return
        }
        val mediaUrl = currentMediaUrl
        if (mediaUrl.isNullOrBlank()) {
            showPlayerMessage(R.string.video_subtitle_load_failed)
            return
        }
        if (mediaUrl.isTorrentLocator()) {
            showPlayerMessage(R.string.video_subtitle_local_torrent_unsupported)
            return
        }
        val request = LocalSubtitlePickerRequest(
            mediaUrl = mediaUrl,
            chapterId = currentReaderStateOrIntent()?.chapterId,
            wasPlaying = player.player.playWhenReady,
            playbackSpeed = player.player.playbackParameters.speed,
            previousManualSelection = userManualSubtitleSelection,
            previousSelectedTrackId = subtitleSessionController.state.value.selectedTrackId
                ?: player.getSubtitleTracks().firstOrNull { it.isSelected }?.id,
            streamKey = activeSubtitleStreamKey,
        )
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Picking(request))
        subtitleSettingsDialogVisible = false
        lastPipParams = null
        refreshPipParams()
        try {
            localSubtitlePicker.launch(arrayOf("*/*"))
        } catch (error: Exception) {
            Log.w("VideoPlayerActivity", "Could not launch local subtitle picker", error)
            clearLocalSubtitleInFlight()
            showPlayerMessage(R.string.video_subtitle_file_unreadable)
        }
    }

    private fun onLocalSubtitlePickerResult(uri: Uri?) {
        val request = (localSubtitleState.phase as? LocalSubtitlePhase.Picking)?.request ?: return
        if (!isActiveLocalSubtitleRequest(request)) {
            if (localSubtitleState.request === request) clearLocalSubtitleInFlight()
            return
        }
        if (uri == null) {
            restorePlaybackAfterLocalSubtitlePicker(request, restoreSpeed = false)
            clearLocalSubtitleInFlight()
            return
        }
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Loading(request))
        val fallbackLabel = getString(R.string.video_subtitle_local_fallback)
        localSubtitlePickerJob?.cancel()
        localSubtitlePickerJob = lifecycleScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    LocalSubtitleFileLoader.loadRaw(applicationContext, uri, fallbackLabel)
                }
                if (!isActiveLocalSubtitleRequest(request) ||
                    localSubtitleState.phase != LocalSubtitlePhase.Loading(request)
                ) return@launch
                if (raw == null) {
                    failLocalSubtitlePicker(request, R.string.video_subtitle_file_unreadable)
                    return@launch
                }
                if (raw.bytes.isEmpty()) {
                    failLocalSubtitlePicker(request, R.string.video_subtitle_file_empty)
                    return@launch
                }
                val asset = try {
                    withContext(Dispatchers.Default) { normalizeSubtitleAsset(raw) }
                } catch (failure: SubtitleProviderException) {
                    if (failure.reason == SubtitleProviderFailure.ENCODING_REQUIRED) {
                        pendingSubtitleEncoding = PendingSubtitleEncoding(raw, local = request)
                        subtitleEncodingError = null
                        return@launch
                    }
                    failLocalSubtitlePicker(request, subtitleFailureMessage(failure))
                    return@launch
                }
                applyLocalSubtitleAsset(request, asset, raw)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("VideoPlayerActivity", "Local subtitle picker failed", error)
                if (isActiveLocalSubtitleRequest(request)) {
                    val pending = localSubtitleState.pendingTrack
                    if (pending != null) rollbackLocalSubtitleAttempt(pending, request, R.string.video_subtitle_load_failed)
                    else failLocalSubtitlePicker(request, R.string.video_subtitle_file_unreadable)
                }
            }
        }
    }

    private suspend fun startLocalSubtitleAttempt(
        uri: Uri,
        result: LocalSubtitleImportResult.Valid,
        request: LocalSubtitlePickerRequest,
        languageTag: String? = null,
        timing: LocalSubtitleTiming? = null,
    ) {
        if (!isActiveLocalSubtitleRequest(request) ||
            localSubtitleState.phase != LocalSubtitlePhase.Loading(request)
        ) {
            return
        }
        val track = PlaybackSubtitle.external(
            url = uri.toString(),
            label = result.label,
            languageTag = languageTag,
            origin = SubtitleOrigin.LOCAL_FILE,
            mimeType = result.mimeType,
            headers = emptyMap(),
        )
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Applying(request, track))
        failedExternalSubtitleIds.remove(track.id)
        val base = subtitleSessionController.state.value.tracks.filter { it.origin != SubtitleOrigin.EMBEDDED }
        val merged = mergeLocalSubtitleTracks(
            base,
            listOfNotNull(track, localSubtitleState.selectedTrack),
        )
        pendingExternalSubtitles = merged
        subtitleSessionController.setActivePlaybackLine(currentMediaUrl)
        subtitleSessionController.updateExternalTracks(merged)
        subtitleCatalogVersion++
        userManualSubtitleSelection = ManualSubtitleSelection.Track(
            language = languageTag,
            title = track.label,
            id = track.id,
        )
        val selectionResult = try {
            subtitleSessionController.select(track.id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("VideoPlayerActivity", "Local subtitle selection failed", error)
            SubtitleSelectionResult.Failed(error.message ?: "Local subtitle selection failed")
        }
        val applying = localSubtitleState.phase as? LocalSubtitlePhase.Applying
        if (!isActiveLocalSubtitleRequest(request) ||
            applying?.request !== request ||
            applying.track.id != track.id
        ) {
            return
        }
        if (selectionResult is SubtitleSelectionResult.Selected && track.id !in failedExternalSubtitleIds) {
            val previousSelected = localSubtitleState.selectedTrack
            val previousTiming = localSubtitleState.timing
            val committedTiming = timing?.copy(previousOffsetMillis =
                previousTiming?.takeIf { it.persistenceKey != null && it.persistenceKey == timing.persistenceKey }?.offsetMillis
                    ?: timing.offsetMillis,
            )
            localSubtitleState = LocalSubtitleState(selectedTrack = track, timing = committedTiming)
            val remaining = subtitleSessionController.state.value.tracks
                .filter { it.origin != SubtitleOrigin.EMBEDDED && it.id != previousSelected?.id }
            val committed = mergeLocalSubtitleTracks(remaining, listOf(track))
            pendingExternalSubtitles = committed
            subtitleSessionController.setActivePlaybackLine(currentMediaUrl)
            subtitleSessionController.updateExternalTracks(committed)
            subtitleCatalogVersion++
            subtitlePanelSelectedIndex = subtitlePanelIndexFor(track.id, subtitleSessionController.state.value.tracks)
            userManualSubtitleSelection = ManualSubtitleSelection.Track(
                language = languageTag,
                title = track.label,
                id = track.id,
            )
            restorePlaybackAfterLocalSubtitlePicker(request, restoreSpeed = true)
            refreshPipParams()
            persistLocalSubtitleOffset(committedTiming, committedTiming?.offsetMillis)
        } else {
            rollbackLocalSubtitleAttempt(
                track = track,
                request = request,
                messageRes = R.string.video_subtitle_load_failed,
            )
        }
    }

    private fun failLocalSubtitlePicker(request: LocalSubtitlePickerRequest, messageRes: Int) {
        if (!isActiveLocalSubtitleRequest(request)) return
        restorePlaybackAfterLocalSubtitlePicker(request, restoreSpeed = true)
        clearLocalSubtitleInFlight()
        showPlayerMessage(messageRes)
    }

    private fun rollbackLocalSubtitleAttempt(
        track: PlaybackSubtitle,
        request: LocalSubtitlePickerRequest,
        messageRes: Int,
    ) {
        val applying = localSubtitleState.phase as? LocalSubtitlePhase.Applying
        if (applying?.request !== request || applying.track.id != track.id) return
        if (!isActiveLocalSubtitleRequest(request)) {
            abortLocalSubtitleRequestForMediaChange()
            return
        }
        val previousLocal = localSubtitleState.selectedTrack
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Idle)
        failedExternalSubtitleIds.remove(track.id)
        val base = subtitleSessionController.state.value.tracks
            .filter { it.origin != SubtitleOrigin.EMBEDDED && it.id != track.id }
        val restored = mergeLocalSubtitleTracks(base, listOfNotNull(previousLocal))
        pendingExternalSubtitles = restored
        subtitleSessionController.setActivePlaybackLine(currentMediaUrl)
        subtitleSessionController.updateExternalTracks(restored)
        subtitleCatalogVersion++
        userManualSubtitleSelection = request.previousManualSelection
            ?: request.previousSelectedTrackId?.let { previousId ->
                ManualSubtitleSelection.Track(language = null, title = null, id = previousId)
            }
        subtitlePanelSelectedIndex = subtitlePanelIndexFor(
            request.previousSelectedTrackId,
            subtitleSessionController.state.value.tracks,
        )
        restorePreviousSubtitleSelection(request)
        restorePlaybackAfterLocalSubtitlePicker(request, restoreSpeed = true)
        refreshPipParams()
        showPlayerMessage(messageRes)
    }

    private fun removeFailedSelectedLocalSubtitle(trackId: String) {
        if (localSubtitleState.selectedTrack?.id != trackId) return
        val stateBefore = subtitleSessionController.state.value
        val wasCurrent = stateBefore.selectedTrackId == trackId || stateBefore.pendingTrackId == trackId
        val failedTiming = localSubtitleState.timing
        localSubtitleState = localSubtitleState.copy(selectedTrack = null, timing = null)
        persistLocalSubtitleOffset(failedTiming, failedTiming?.previousOffsetMillis)
        failedExternalSubtitleIds.remove(trackId)
        val base = stateBefore.tracks
            .filter { it.origin != SubtitleOrigin.EMBEDDED && it.id != trackId }
        val restored = mergeLocalSubtitleTracks(base, emptyList())
        pendingExternalSubtitles = restored
        subtitleSessionController.setActivePlaybackLine(currentMediaUrl)
        subtitleSessionController.updateExternalTracks(restored)
        subtitleCatalogVersion++
        val manual = userManualSubtitleSelection
        if (manual is ManualSubtitleSelection.Track && manual.id == trackId) {
            userManualSubtitleSelection = null
        }
        if (wasCurrent) {
            videoPlayer?.setSubtitleTrack(null)
            subtitleSessionController.updateSelection(null)
            subtitlePanelSelectedIndex = 0
        }
        showPlayerMessage(R.string.video_subtitle_load_failed)
    }

    private fun restorePreviousSubtitleSelection(request: LocalSubtitlePickerRequest) {
        val player = videoPlayer ?: return
        val previousId = request.previousSelectedTrackId
        val available = player.getSubtitleTracks().mapTo(HashSet()) { it.id }
        when {
            previousId != null && previousId in available -> {
                player.setSubtitleTrack(previousId)
                subtitleSessionController.updateSelection(previousId)
            }
            request.previousManualSelection is ManualSubtitleSelection.Off -> {
                player.setSubtitleTrack(null)
                subtitleSessionController.updateSelection(null)
            }
            previousId != null -> {
                subtitleSessionController.updateSelection(previousId)
            }
            else -> {
                player.setSubtitleTrack(null)
                subtitleSessionController.updateSelection(null)
            }
        }
    }

    private fun isSameLocalSubtitleMedia(request: LocalSubtitlePickerRequest): Boolean =
        currentMediaUrl == request.mediaUrl && activeSubtitleStreamKey == request.streamKey &&
            currentReaderStateOrIntent()?.chapterId == request.chapterId &&
            !isFinishing &&
            !isDestroyed

    private fun isActiveLocalSubtitleRequest(request: LocalSubtitlePickerRequest): Boolean =
        localSubtitleState.request === request && isSameLocalSubtitleMedia(request)

    private fun restorePlaybackAfterLocalSubtitlePicker(
        request: LocalSubtitlePickerRequest,
        restoreSpeed: Boolean,
    ) {
        if (!isSameLocalSubtitleMedia(request)) return
        val player = videoPlayer ?: return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (restoreSpeed) {
            player.setRate(request.playbackSpeed.toDouble())
        }
        if (request.wasPlaying) player.play() else player.pause()
    }

    private fun clearLocalSubtitleInFlight() {
        if (!localSubtitleState.inFlight) return
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Idle)
        refreshPipParams()
    }

    private fun abortLocalSubtitleRequestForMediaChange() {
        val phase = localSubtitleState.phase
        if (phase == LocalSubtitlePhase.Idle) return
        val request = localSubtitleState.request
        val pending = localSubtitleState.pendingTrack
        localSubtitlePickerJob?.cancel()
        localSubtitlePickerJob = null
        if (pending != null && request != null) {
            failedExternalSubtitleIds.remove(pending.id)
            val base = subtitleSessionController.state.value.tracks
                .filter { it.origin != SubtitleOrigin.EMBEDDED && it.id != pending.id }
            val restored = mergeLocalSubtitleTracks(
                base,
                listOfNotNull(localSubtitleState.selectedTrack),
            )
            pendingExternalSubtitles = restored
            subtitleSessionController.setActivePlaybackLine(currentMediaUrl)
            subtitleSessionController.updateExternalTracks(restored)
            subtitleSessionController.updateSelection(request.previousSelectedTrackId)
            subtitleCatalogVersion++
            userManualSubtitleSelection = request.previousManualSelection
                ?: request.previousSelectedTrackId?.let { previousId ->
                    ManualSubtitleSelection.Track(language = null, title = null, id = previousId)
                }
            subtitlePanelSelectedIndex = subtitlePanelIndexFor(
                request.previousSelectedTrackId,
                subtitleSessionController.state.value.tracks,
            )
        }
        pendingSubtitleReload?.let { pendingReload ->
            pendingReload.completion.complete(SubtitleSelectionResult.Failed("Media changed"))
            pendingSubtitleReload = null
        }
        localSubtitleState = localSubtitleState.copy(phase = LocalSubtitlePhase.Idle)
        refreshPipParams()
    }

    private fun invalidateLocalSubtitleStateForNewMedia() {
        cancelPendingSubtitleOffset()
        subtitleExportJob?.cancel()
        subtitleExportJob = null
        subtitleExportBusy = false
        cancelSubtitleEncoding(restorePlayback = false)
        closeOnlineSubtitleSearch(restoreTracks = false)
        localSubtitlePickerJob?.cancel()
        localSubtitlePickerJob = null
        val localIds = listOfNotNull(
            localSubtitleState.selectedTrack?.id,
            localSubtitleState.pendingTrack?.id,
        ).toSet()
        val manual = userManualSubtitleSelection
        if (manual is ManualSubtitleSelection.Track && manual.id in localIds) {
            userManualSubtitleSelection = null
        }
        val wasInFlight = localSubtitleState.inFlight
        localSubtitleState = LocalSubtitleState()
        pendingExternalSubtitles = pendingExternalSubtitles.filterNot { it.id in localIds }
        pendingSubtitleReload?.let { pending ->
            pending.completion.complete(SubtitleSelectionResult.Failed("Media changed"))
            pendingSubtitleReload = null
        }
        subtitlePanelSelectedIndex = 0
        if (wasInFlight) refreshPipParams()
    }

    private fun updateSubtitleSessionFromPlayer(tracks: List<VideoPlayerEngine.TrackInfo>) {
        if (!::subtitleSessionController.isInitialized) return
        val embedded = tracks.filter { it.origin == SubtitleOrigin.EMBEDDED }.map { track ->
            PlaybackSubtitle(
                id = track.id,
                uri = null,
                label = track.displayName(),
                languageTag = track.language,
                origin = SubtitleOrigin.EMBEDDED,
                mimeType = track.codec,
                headers = emptyMap(),
            )
        }
        subtitleSessionController.updateEmbeddedTracks(embedded)
        subtitleSessionController.updateSelection(tracks.firstOrNull { it.isSelected }?.id)
        subtitleCatalogVersion++
    }

    private suspend fun selectSubtitleForPlayback(track: PlaybackSubtitle?): SubtitleSelectionResult {
        val player = videoPlayer ?: return SubtitleSelectionResult.Failed("Player is not available")
        if (track == null) {
            player.setSubtitleTrack(null)
            return SubtitleSelectionResult.Selected
        }
        val availableTrack = player.getSubtitleTracks().firstOrNull { it.id == track.id }
        if (availableTrack != null) {
            player.setSubtitleTrack(availableTrack.id)
            return SubtitleSelectionResult.Selected
        }
        if (track.origin == SubtitleOrigin.EMBEDDED || track.uri == null) {
            return SubtitleSelectionResult.Failed("Subtitle track is not available in the current media")
        }
        // Picking a subtitle that failed earlier is a retry: the failure may have been a passing network error.
        failedExternalSubtitleIds.remove(track.id)
        val existingReload = pendingSubtitleReload
        if (existingReload?.trackId == track.id) return existingReload.completion.await()
        val mediaUrl = currentMediaUrl
            ?: return SubtitleSelectionResult.Failed("Current media URL is unavailable")
        if (mediaUrl.isTorrentLocator()) {
            return SubtitleSelectionResult.Failed("Late subtitle reload is not available for torrent playback")
        }
        val completion = CompletableDeferred<SubtitleSelectionResult>()
        val pickerRequest = (localSubtitleState.phase as? LocalSubtitlePhase.Applying)
            ?.takeIf { it.track.id == track.id }
            ?.request
        pendingSubtitleReload = PendingSubtitleReload(
            trackId = track.id,
            shouldResumePlayback = pickerRequest?.wasPlaying ?: player.player.playWhenReady,
            playbackSpeed = pickerRequest?.playbackSpeed ?: player.player.playbackParameters.speed,
            completion = completion,
        )
        pendingExternalSubtitles = subtitleSessionController.state.value.tracks
            .filter { it.origin != SubtitleOrigin.EMBEDDED }
        startPlayback(
            url = mediaUrl,
            source = currentVideoSource,
            headers = currentMediaHeaders,
            startMs = player.positionMs,
            forceHls = currentMediaForceHls,
        )
        val result = withTimeoutOrNull(10_000L) { completion.await() }
        if (result != null) return result
        if (pendingSubtitleReload?.completion === completion) pendingSubtitleReload = null
        return SubtitleSelectionResult.Failed("Timed out while reloading subtitle")
    }

    /** Selects tracks shortly after the media is loaded, unless another load or the end of the screen comes first. */
    private fun scheduleInitialTrackSelection() {
        cancelInitialTrackSelection()
        val generation = playbackRequestGeneration
        val runnable = Runnable {
            initialTrackSelectionRunnable = null
            if (generation != playbackRequestGeneration || !hasCurrentMediaLoaded || isFinishing || isDestroyed) {
                return@Runnable
            }
            val reloadedId = finishPendingSubtitleReload()
            autoSelectTracksByLanguage(reloadedSubtitleId = reloadedId)
            initialSubtitleSelectionDone = true
            autoSelectLateSubtitle()
        }
        initialTrackSelectionRunnable = runnable
        playerRoot.postDelayed(runnable, 250L)
    }

    private fun cancelInitialTrackSelection() {
        initialTrackSelectionRunnable?.let(playerRoot::removeCallbacks)
        initialTrackSelectionRunnable = null
    }

    /** Returns the ID of the reloaded subtitle when it was applied, or null when there was none to apply. */
    private fun finishPendingSubtitleReload(): String? {
        val pending = pendingSubtitleReload ?: return null
        val player = videoPlayer ?: return null
        val target = player.getSubtitleTracks().firstOrNull { it.id == pending.trackId }
        if (target == null) {
            pending.completion.complete(SubtitleSelectionResult.Failed("Reloaded subtitle track was not found"))
        } else {
            player.setSubtitleTrack(target.id)
            player.setRate(pending.playbackSpeed.toDouble())
            if (!pending.shouldResumePlayback || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                player.pause()
            } else if (localSubtitleState.pendingTrack?.id == pending.trackId) {
                player.play()
            }
            pending.completion.complete(SubtitleSelectionResult.Selected)
        }
        pendingSubtitleReload = null
        return target?.id
    }

    private fun pollSubtitleText() {
        // Media3 pushes CueGroup updates through VideoPlayerEngine.Listener.
    }

    fun applySubtitleOverlayStyle() {
        val settings = appSettings
        val geometry = videoPipSubtitleGeometry(
            settings.videoSubtitleFontSize, settings.videoSubtitlePosition, inVideoPip,
        )
        subtitleOverlayState = subtitleOverlayState.copy(
            fontSizeSp = geometry.fontSizeSp,
            bold = settings.videoSubtitleBold,
            italic = settings.videoSubtitleItalic,
            fontFamily = SubtitleFontFamily.fromPrefValue(settings.videoSubtitleFontFamily),
            textColor = settings.videoSubtitleTextColor,
            borderColor = settings.videoSubtitleBorderColor,
            borderSize = settings.videoSubtitleBorderSize,
            backgroundColor = settings.videoSubtitleBgColor,
            backgroundStyle = SubtitleBackgroundStyle.fromPrefValue(settings.videoSubtitleBackgroundStyle),
            backgroundCornerRadiusDp = settings.videoSubtitleBackgroundCornerRadius,
            backgroundPaddingHorizontalDp = settings.videoSubtitleBackgroundPaddingHorizontal,
            backgroundPaddingVerticalDp = settings.videoSubtitleBackgroundPaddingVertical,
            alignX = settings.videoSubtitleAlignX,
            bottomPositionDp = geometry.bottomDp,
            horizontalMarginDp = geometry.horizontalDp,
            edgeStyle = SubtitleEdgeStyle.fromPrefValue(settings.videoSubtitleEdgeStyle),
            customFontPath = SubtitleFontStore.file(this, settings.videoSubtitleCustomFont)?.absolutePath,
        )
    }

    private fun updateSubtitleOverlay(text: String?) {
        runOnUiThread {
            applySubtitleOverlayStyle()
            subtitleOverlayState = subtitleOverlayState.copy(text = text)
        }
    }

    /**
     * Auto-select subtitle and audio tracks matching the system language.
     * Called after file is loaded and tracks are available. A subtitle that was just reloaded
     * ([reloadedSubtitleId]) stays selected unless the user has chosen otherwise meanwhile.
     */
    private fun autoSelectTracksByLanguage(reloadedSubtitleId: String? = null) {
        val player = videoPlayer ?: return
        val manualSelection = userManualSubtitleSelection
        Log.d("VideoPlayerActivity", "autoSelectTracksByLanguage: manualSelection=$manualSelection")

        // Auto-select subtitle track: prefer user's manual selection, fall back to system language
        val subTracks = player.getSubtitleTracks()
        val keepReloaded = keepsReloadedSubtitle(
            reloadedId = reloadedSubtitleId,
            turnedOff = manualSelection is ManualSubtitleSelection.Off,
            manualId = manualSelection.traits()?.id,
            availableIds = subTracks.mapTo(HashSet()) { it.id },
        )
        if (subTracks.isNotEmpty() && !keepReloaded) {
            when (manualSelection) {
                is ManualSubtitleSelection.Off -> {
                    // User explicitly turned off subtitles
                    player.setSubtitleTrack(null)
                    Log.d("VideoPlayerActivity", "Restored manual selection: subtitles off")
                }
                else -> {
                    val match = subTracks.findPreferredSubtitle(
                        preferred = manualSelection.traits(),
                        systemLanguage = java.util.Locale.getDefault().language,
                    ) { SubtitleTraits(it.id, it.language, it.title) }
                    if (match != null && !match.isSelected) {
                        player.setSubtitleTrack(match.id)
                        Log.d("VideoPlayerActivity", "Auto-selected subtitle: ${match.displayName()}")
                    }
                }
            }
        }

        // Audio: restore the user's manual choice; only without one fall back to the system language
        val audioTracks = player.getAudioTracks()
        if (audioTracks.size > 1) {
            val manualAudio = userManualAudioSelection
            val manualMatch = manualAudio?.let { selection ->
                audioTracks.find { track ->
                    (!selection.language.isNullOrBlank() && track.language?.equals(selection.language, ignoreCase = true) == true) ||
                    (!selection.title.isNullOrBlank() && track.title?.equals(selection.title, ignoreCase = true) == true)
                }
            }
            val systemLang = java.util.Locale.getDefault().language
            val match = manualMatch ?: audioTracks.takeIf { manualAudio == null }
                ?.find { it.language?.startsWith(systemLang, ignoreCase = true) == true }
            if (match != null && !match.isSelected) {
                player.setAudioTrack(match.id)
                Log.d("VideoPlayerActivity", "Auto-selected audio: ${match.displayName()} manual=${manualMatch != null}")
            }
        }
    }

    /** Applies the automatic choice to a subtitle that arrived after the media was loaded without it. */
    private fun autoSelectLateSubtitle() {
        if (!::subtitleSessionController.isInitialized) return
        if (!initialSubtitleSelectionDone || !lateSubtitleAutoSelectAllowed || localSubtitleState.inFlight) return
        val manualSelection = userManualSubtitleSelection
        if (manualSelection is ManualSubtitleSelection.Off) return
        val track = findLateSubtitle(
            state = subtitleSessionController.state.value,
            loadedIds = activePlaybackSubtitles.mapTo(HashSet(), PlaybackSubtitle::id),
            failedIds = failedExternalSubtitleIds,
            preferred = manualSelection.traits(),
            systemLanguage = java.util.Locale.getDefault().language,
        ) ?: return
        lateSubtitleAutoSelectAllowed = false
        Log.d("VideoPlayerActivity", "Loading late subtitle: ${track.label}")
        lifecycleScope.launch { subtitleSessionController.select(track.id) }
    }

    private fun resetSubtitleLoadState() {
        failedExternalSubtitleIds.clear()
        // The next episode's subtitles can arrive while the previous video is still loaded.
        initialSubtitleSelectionDone = false
        lateSubtitleAutoSelectAllowed = true
    }

    private fun ManualSubtitleSelection?.traits(): SubtitleTraits? =
        (this as? ManualSubtitleSelection.Track)?.let { SubtitleTraits(it.id, it.language, it.title) }

    private sealed class ManualSubtitleSelection {
        data object Off : ManualSubtitleSelection()
        data class Track(val language: String?, val title: String?, val id: String? = null) : ManualSubtitleSelection()
    }

    fun applySuperResolutionFromSettings() {
        effectivePlaybackConfig = playbackConfigOverride ?: VideoPlaybackPolicy.resolve(appSettings, devicePerformanceInfo)
        val remembered = appSettings.videoEnhancementRememberAcrossVideos &&
            appSettings.videoEnhancementRememberedEnabled
        val shouldEnable = enhancementSessionEnabled || remembered
        if (!shouldEnable || !effectivePlaybackConfig.allowShaderPipeline || isInPictureInPictureMode) {
            Log.i(
                "VideoPlayerActivity",
                "Enhancement route bypassed shouldEnable=$shouldEnable " +
                    "allowShader=${effectivePlaybackConfig.allowShaderPipeline} pip=$isInPictureInPictureMode",
            )
            fallbackToDirectOutput()
            return
        }
        if (!::enhancementView.isInitialized || !enhancementSurfaceReady) {
            if (::enhancementView.isInitialized) {
                enhancementView.visibility = View.VISIBLE
                enhancementView.alpha = 0f
            }
            Log.w(
                "VideoPlayerActivity",
                "Enhancement requested but surface unavailable viewReady=${::enhancementView.isInitialized} " +
                    "surfaceReady=$enhancementSurfaceReady",
            )
            return
        }
        val wasEnabled = enhancementSessionEnabled
        enhancementSessionEnabled = true
        val config = VideoEnhancementConfig(
            algorithm = appSettings.videoEnhancementAlgorithm,
            anime4KPreset = appSettings.videoAnime4KPreset,
            fsrSharpness = appSettings.videoFsrSharpness,
            sourceWidth = videoPlayer?.getPropertyString("video-params/w")?.toIntOrNull() ?: 1,
            sourceHeight = videoPlayer?.getPropertyString("video-params/h")?.toIntOrNull() ?: 1,
        )
        val previousConfig = currentEnhancementConfig
        val pipelineChanged = !wasEnabled || previousConfig == null ||
            previousConfig.algorithm != config.algorithm ||
            previousConfig.anime4KPreset != config.anime4KPreset ||
            previousConfig.sourceWidth != config.sourceWidth ||
            previousConfig.sourceHeight != config.sourceHeight
        currentEnhancementConfig = config
        enhancementView.configure(config)
        enhancementView.visibility = View.VISIBLE
        enhancementView.alpha = 1f
        if (!enhancementOutputAttached) {
            playerView.player = null
            playerView.visibility = View.GONE
            videoPlayer?.setVideoSurface(enhancementVideoSurface)
            enhancementOutputAttached = true
            Log.i(
                "VideoPlayerActivity",
                "Enhancement output attached algorithm=${appSettings.videoEnhancementAlgorithm} " +
                    "preset=${appSettings.videoAnime4KPreset} sharpness=${appSettings.videoFsrSharpness}",
            )
        } else {
            Log.i(
                "VideoPlayerActivity",
                "Enhancement config updated algorithm=${appSettings.videoEnhancementAlgorithm} " +
                    "preset=${appSettings.videoAnime4KPreset} sharpness=${appSettings.videoFsrSharpness}",
            )
        }
        if (pipelineChanged) scheduleEnhancementFirstFrameFallback()
    }

    private fun scheduleEnhancementFirstFrameFallback() {
        enhancementDisplayedFirstFrame = false
        val generation = ++enhancementFallbackGeneration
        var playbackIntentStartedAtMs: Long? = null
        fun checkFirstFrame() {
            if (generation != enhancementFallbackGeneration || !enhancementSessionEnabled ||
                enhancementDisplayedFirstFrame
            ) return
            val player = videoPlayer?.player ?: return
            val hasPlaybackIntent = player.playWhenReady && player.mediaItemCount > 0
            if (!hasPlaybackIntent) {
                playbackIntentStartedAtMs = null
            } else {
                val now = android.os.SystemClock.elapsedRealtime()
                val startedAt = playbackIntentStartedAtMs ?: now.also { playbackIntentStartedAtMs = it }
                if (now - startedAt >= 3_000L) {
                    Log.w("VideoPlayerActivity", "No enhanced GL first frame after 3s of playback intent; falling back")
                    fallbackToDirectOutput()
                    return
                }
            }
            playerRoot.postDelayed(::checkFirstFrame, 120L)
        }
        playerRoot.post(::checkFirstFrame)
    }

    private fun fallbackToDirectOutput() {
        val wasEnhancementOutputAttached = enhancementOutputAttached
        if (::videoZoomController.isInitialized) {
            videoZoomController.reset()
        }
        enhancementSessionEnabled = false
        enhancementOutputAttached = false
        enhancementDisplayedFirstFrame = false
        enhancementFallbackGeneration++
        if (wasEnhancementOutputAttached) {
            // setVideoSurface() installs an explicit decoder target. Clear it before PlayerView
            // installs its SurfaceView, otherwise Media3 can keep rendering to the hidden GL surface.
            videoPlayer?.clearVideoSurface()
        }
        if (::enhancementView.isInitialized) {
            if (wasEnhancementOutputAttached) enhancementView.pauseVideoSurface()
            // GLSurfaceView owns an independent SurfaceControl layer. Keeping it VISIBLE with
            // alpha=0 can leave its last rendered frame above PlayerView on some devices.
            enhancementView.visibility = View.GONE
            enhancementView.alpha = 0f
        }
        if (::playerView.isInitialized) {
            playerView.visibility = View.VISIBLE
            videoPlayer?.attachPlayerView(playerView)
        }
    }

    private fun logEffectivePlaybackConfig() {
        Log.i(
            "VideoPlayerActivity",
            "Playback policy: tier=${devicePerformanceInfo.tier} score=${devicePerformanceInfo.score} " +
                "ramMb=${devicePerformanceInfo.totalRamMb} cpu=${devicePerformanceInfo.cpuCores} " +
                "superRes=${effectivePlaybackConfig.superResolutionMode} shaders=${effectivePlaybackConfig.allowShaderPipeline}"
        )
    }

    private fun handlePlaybackFallback(trigger: String, detail: String?): Boolean {
        if (currentVideoSource !is CloudstreamSource) return false
        if (cloudstreamFallbackJob?.isActive == true) return true
        // A failed external subtitle is also reported as a Media3 source error.
        // Retry the same stream alone before discarding a working mirror.
        if (trigger == "media3_playback_error" && activePlaybackSubtitles.isNotEmpty()) {
            val url = currentMediaUrl ?: return false
            pendingExternalSubtitles = subtitleSessionController.state.value.tracks.filter { it.uri != null }
            startPlayback(
                url, currentVideoSource, currentMediaHeaders, videoPlayer?.positionMs ?: currentMediaStartMs,
                forceHls = currentMediaForceHls,
                attachExternalSubtitles = false,
            )
            return true
        }
        if (
            shouldProbeCloudstreamAsHls(
                trigger = trigger,
                detail = detail,
                alreadyHls = currentMediaForceHls,
            )
        ) {
            val url = currentMediaUrl ?: return false
            val source = currentVideoSource
            val headers = currentMediaHeaders
            val startMs = currentMediaStartMs
            val safeHeaders = PlaybackRequestNormalizer.normalize(
                url = url,
                originalHeaders = headers.orEmpty(),
                isCloudstream = true,
            ).headers
            val probeClient = contentHttpClient.withPlaybackInterceptor(
                cloudstreamPlaybackLinks[url]?.takeIf { it.page.source == source }?.videoInterceptor,
            )
            cloudstreamFallbackJob = startup.launchResolution(lifecycleScope) {
                val isHls = runCatching {
                    withTimeoutOrNull(CLOUDSTREAM_HLS_PROBE_TIMEOUT_MS) {
                        HlsManifestProbe(probeClient).isHls(url, safeHeaders)
                    } == true
                }.getOrElse { error ->
                    Log.d("VideoPlayer", "Cloudstream HLS probe failed url=$url", error)
                    false
                }
                if (currentMediaUrl != url || currentVideoSource !== source) return@launchResolution
                if (isHls) {
                    Log.d(
                        "VideoPlayer",
                        "Cloudstream HLS manifest confirmed, retrying with explicit HLS MIME url=$url",
                    )
                    startPlayback(
                        url = url,
                        source = source,
                        headers = headers,
                        startMs = startMs,
                        forceHls = true,
                    )
                } else {
                    tryNextCloudstreamMirror(trigger, detail)
                }
            }.also { job ->
                job.invokeOnCompletion {
                    if (cloudstreamFallbackJob === job) cloudstreamFallbackJob = null
                }
            }
            return true
        }
        return launchNextCloudstreamMirror(trigger, detail)
    }

    private fun launchNextCloudstreamMirror(trigger: String, detail: String?): Boolean {
        currentMediaUrl?.let(failedCloudstreamMirrors::add)
        if (nextCloudstreamMirror() == null) {
            logMissingCloudstreamMirror(trigger, detail)
            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
            return false
        }
        cloudstreamFallbackJob = startup.launchResolution(lifecycleScope) {
            tryNextCloudstreamMirror(trigger, detail)
        }.also { job ->
            job.invokeOnCompletion {
                if (cloudstreamFallbackJob === job) cloudstreamFallbackJob = null
            }
        }
        return true
    }

    private fun nextCloudstreamMirror(): Video? = availableVideos.nextCloudstreamMirror(currentMediaUrl, failedCloudstreamMirrors)

    private fun tryNextCloudstreamMirror(trigger: String, detail: String?) {
        currentMediaUrl?.let(failedCloudstreamMirrors::add)
        val activeVideoIndex = currentVideoIndex
        val firstCandidate = nextCloudstreamMirror() ?: run {
            logMissingCloudstreamMirror(trigger, detail)
            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred, SnackbarDuration.Long)
            return
        }
        val candidateIndex = availableVideos.indexOf(firstCandidate)
        Log.d(
            "VideoPlayer",
            "Cloudstream playback failed, trying next mirror trigger=$trigger " +
                "from=$activeVideoIndex to=$candidateIndex " +
                "available=${availableVideos.size} detail=$detail",
        )
        switchVideoQuality(firstCandidate, currentMediaStartMs)
    }

    private fun logMissingCloudstreamMirror(
        trigger: String,
        detail: String?,
        activeVideoIndex: Int = currentVideoIndex,
    ) {
        Log.d(
            "VideoPlayer",
            "Cloudstream playback failed without another mirror trigger=$trigger " +
                "index=$activeVideoIndex available=${availableVideos.size} detail=$detail",
        )
    }

    private fun scheduleCloudstreamPlaybackHealthCheck() {
        if (currentVideoSource !is CloudstreamSource) return
        val generation = playbackHealthCheckGeneration
        val initialPositionMs = videoPlayer?.positionMs ?: return
        playerRoot.postDelayed({
            if (generation != playbackHealthCheckGeneration || currentVideoSource !is CloudstreamSource) {
                return@postDelayed
            }
            val player = videoPlayer ?: return@postDelayed
            if (
                isStalledCloudstreamPlayback(
                    durationMs = player.durationMs,
                    initialPositionMs = initialPositionMs,
                    currentPositionMs = player.positionMs,
                )
            ) {
                handlePlaybackFallback(
                    trigger = "stalled_after_file_loaded",
                    detail = "durationMs=${player.durationMs} positionMs=${player.positionMs}",
                )
            }
        }, CLOUDSTREAM_PLAYBACK_HEALTH_CHECK_DELAY_MS)
    }

    private fun showFallbackHintOnce(reason: PlaybackFallbackReason) {
        if (!shownFallbackHints.add(reason)) return
        val messageRes = when (reason) {
            PlaybackFallbackReason.SUPER_RES_DISABLED -> R.string.video_fallback_super_res_disabled
            PlaybackFallbackReason.RENDERER_DOWNGRADED -> R.string.video_fallback_renderer_downgraded
            PlaybackFallbackReason.CONSERVATIVE_MODE -> R.string.video_fallback_conservative_mode
        }
        showPlayerMessage(
            messageRes = messageRes,
            duration = SnackbarDuration.Long,
            actionLabel = getString(R.string.settings),
            onAction = { showVideoSettingsPanel() },
        )
    }

    private fun showPlaybackErrorHintOnce(category: PlaybackFailureCategory) {
        if (!shownPlaybackErrorHints.add(category)) return
        val messageRes = when (category) {
            PlaybackFailureCategory.NETWORK_OR_SOURCE -> R.string.network_error
            PlaybackFailureCategory.COMPATIBILITY -> R.string.error_occurred
            PlaybackFailureCategory.UNKNOWN -> R.string.error_occurred
        }
        showPlayerMessage(
            messageRes = messageRes,
            duration = SnackbarDuration.Long,
            actionLabel = getString(R.string.settings),
            onAction = { showVideoSettingsPanel() },
        )
    }

    private fun showVideoSettingsPanel(
        anchorBounds: IntRect = lastSettingsAnchorBounds,
        onBack: (() -> Unit)? = null,
    ) {
        if (anchorBounds != IntRect.Zero) {
            lastSettingsAnchorBounds = anchorBounds
        }
        actionDialogState = VideoActionDialogState(
            title = getString(R.string.settings),
            items = buildPlayerSettingsActions().map { action ->
                VideoActionDialogItem(
                    title = action.title,
                    subtitle = action.subtitle,
                    iconRes = action.iconRes,
                    checked = action.isChecked,
                    onClick = action.onClick,
                )
            },
            anchorBounds = lastSettingsAnchorBounds,
            onBack = onBack,
        )
    }

    private fun buildSubtitleSettingsDialogState(): VideoSubtitleSettingsDialogState {
        @Suppress("UNUSED_EXPRESSION")
        subtitleCatalogVersion
        val state = subtitleSessionController.state.value
        val tracks = state.tracks
        val trackOptions = arrayOf(getString(org.skepsun.kototoro.R.string.video_subtitle_off)) +
            buildSubtitleDisplayNames(
                tracks = tracks,
                embeddedOriginLabel = getString(R.string.video_subtitle_embedded),
                externalOriginLabel = getString(R.string.video_subtitle_external),
                localOriginLabel = getString(R.string.video_subtitle_local),
            ).toTypedArray()
        return VideoSubtitleSettingsDialogState(
            fontSizeSp = appSettings.videoSubtitleFontSize,
            bold = appSettings.videoSubtitleBold,
            italic = appSettings.videoSubtitleItalic,
            fontFamily = SubtitleFontFamily.fromPrefValue(appSettings.videoSubtitleFontFamily),
            textColor = appSettings.videoSubtitleTextColor,
            borderColor = appSettings.videoSubtitleBorderColor,
            borderSize = appSettings.videoSubtitleBorderSize,
            backgroundColor = appSettings.videoSubtitleBgColor,
            backgroundStyle = SubtitleBackgroundStyle.fromPrefValue(appSettings.videoSubtitleBackgroundStyle),
            backgroundCornerRadiusDp = appSettings.videoSubtitleBackgroundCornerRadius,
            backgroundPaddingHorizontalDp = appSettings.videoSubtitleBackgroundPaddingHorizontal,
            backgroundPaddingVerticalDp = appSettings.videoSubtitleBackgroundPaddingVertical,
            alignX = appSettings.videoSubtitleAlignX,
            position = appSettings.videoSubtitlePosition,
            edgeStyle = SubtitleEdgeStyle.fromPrefValue(appSettings.videoSubtitleEdgeStyle),
            hasCustomFont = SubtitleFontStore.file(this, appSettings.videoSubtitleCustomFont) != null,
            subtitleTrackOptions = if (tracks.isEmpty()) emptyList() else trackOptions.toList(),
            subtitleTrackSelectedIndex = subtitlePanelSelectedIndex,
            timingMillis = (currentLocalSubtitleTiming() ?: localSubtitleState.timing?.takeIf {
                localSubtitleState.inFlight && localSubtitleState.request?.previousSelectedTrackId == localSubtitleState.selectedTrack?.id
            })?.offsetMillis,
            requestedTimingMillis = requestedSubtitleOffset,
            subtitleRequestBusy = localSubtitleState.inFlight || subtitleEncodingBusy || subtitleExportBusy,
            subtitleSaveBusy = pendingOnlineSubtitleSave != null || subtitleExportBusy,
            anchorBounds = lastSettingsAnchorBounds,
        )
    }

    private fun showSubtitleSettingsDialog() {
        val state = subtitleSessionController.state.value
        val selectedId = state.pendingTrackId ?: state.selectedTrackId
        subtitlePanelSelectedIndex = state.tracks
            .indexOfFirst { it.id == selectedId }
            .takeIf { it >= 0 }
            ?.let { it + 1 }
            ?: 0
        subtitleSettingsDialogVisible = true
    }

    private fun selectSubtitleTrack(which: Int) {
        if (localSubtitleState.inFlight) return
        cancelPendingSubtitleOffset()
        subtitlePanelSelectedIndex = which
        val tracks = subtitleSessionController.state.value.tracks
        if (which == 0) {
            userManualSubtitleSelection = ManualSubtitleSelection.Off
            lifecycleScope.launch { subtitleSessionController.select(null) }
        } else {
            val track = tracks.getOrNull(which - 1) ?: return
            userManualSubtitleSelection = ManualSubtitleSelection.Track(
                language = track.languageTag,
                title = track.label,
                id = track.id,
            )
            lifecycleScope.launch {
                val result = try {
                    subtitleSessionController.select(track.id)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("VideoPlayerActivity", "Subtitle selection failed", error)
                    SubtitleSelectionResult.Failed(error.message ?: "Subtitle selection failed")
                }
                if (result is SubtitleSelectionResult.Failed) {
                    showPlayerMessage(R.string.video_subtitle_load_failed)
                }
            }
        }
    }

    private fun showAudioTrackDialog() {
        val player = videoPlayer ?: return
        val tracks = player.getAudioTracks()
        if (tracks.isEmpty()) {
            showPlayerMessage(org.skepsun.kototoro.R.string.video_no_audio_tracks)
            return
        }
        val labels = tracks.map { it.displayName() }.toTypedArray()
        val checked = tracks.indexOfFirst { it.isSelected }.coerceAtLeast(0)
        showSelectionDialog(R.string.video_audio_track, labels.asList(), checked) { which ->
            val track = tracks[which]
            userManualAudioSelection = ManualSubtitleSelection.Track(language = track.language, title = track.title)
            player.setAudioTrack(track.id)
        }
    }


    fun showQualityDialog() {
        val videoSnapshot = availableVideos
        if (videoSnapshot.isEmpty()) {
            showPlayerMessage(org.skepsun.kototoro.R.string.operation_not_supported)
            return
        }
        qualityDialogVideos = videoSnapshot
        val titles = buildQualityDialogTitles(videoSnapshot).toTypedArray()
        val selected = currentVideoIndex.coerceIn(0, titles.lastIndex)
        showSelectionDialog(R.string.video_quality, titles.asList(), selected) { which ->
            val selectedVideo = videoSnapshot.getOrNull(which) ?: return@showSelectionDialog
            currentMangaContent()?.id?.takeIf { it != 0L }?.let { mangaId ->
                appSettings.setRememberedVideoStream(mangaId, RememberedVideoStream.of(selectedVideo).encode())
            }
            switchVideoQuality(selectedVideo)
        }
        probeVideoSizes(videoSnapshot)
    }

    private fun buildQualityDialogTitles(videos: List<Video>): List<String> {
        return videos.mapIndexed { index, video -> video.sourceDisplayLabel(index, videoSizeLabel(video)) }
    }

    /**
     * Byte size is best-effort: title hints and one bounded probe per url. `null` simply means
     * the size stays hidden for that quality.
     */
    private fun videoSizeLabel(video: Video): String? {
        val url = video.videoUrl
        val bytes = videoSizeCache[url]
            ?: parseVideoSizeHint(video.videoTitle)?.also { videoSizeCache[url] = it }
        return bytes?.let(::formatVideoSize)?.takeIf { it.isNotEmpty() }
    }

    private fun probeVideoSizes(videos: List<Video>) {
        videoSizeProbeJob?.cancel()
        videoSizeProbeJob = null
        val pending = videos
            .filter { video ->
                val url = video.videoUrl
                url.isNotBlank() &&
                    url !in videoSizeCache &&
                    url !in probedVideoSizeUrls &&
                    !AniyomiHostedStream.isPlaceholder(url) &&
                    video.internalData != HLS_VIDEO_MARKER &&
                    video.internalData != TORRENT_VIDEO_MARKER
            }
            .distinctBy { it.videoUrl }
        if (pending.isEmpty()) return
        val isCloudstream = currentVideoSource is CloudstreamSource
        videoSizeProbeJob = lifecycleScope.launch {
            pending.chunked(VIDEO_SIZE_PROBE_CONCURRENCY).forEach { batch ->
                val results = coroutineScope {
                    batch.map { video ->
                        async { video.videoUrl to probeVideoSize(video, isCloudstream) }
                    }.awaitAll()
                }
                var updated = false
                results.forEach { (url, bytes) ->
                    probedVideoSizeUrls += url
                    if (bytes != null && bytes > 0) {
                        videoSizeCache[url] = bytes
                        updated = true
                    }
                }
                if (updated) refreshOpenQualityDialog()
            }
        }
    }

    private suspend fun probeVideoSize(video: Video, isCloudstream: Boolean): Long? {
        val headers = PlaybackRequestNormalizer.normalize(
            url = video.videoUrl,
            originalHeaders = headersToMap(video.headers),
            isCloudstream = isCloudstream,
        ).headers
        return withTimeoutOrNull(VIDEO_SIZE_PROBE_TIMEOUT_MS) {
            videoSizeProbe.probe(video.videoUrl, headers)
        }
    }

    private fun refreshOpenQualityDialog() {
        val videos = qualityDialogVideos ?: return
        val state = selectionDialogState ?: return
        selectionDialogState = state.copy(options = buildQualityDialogTitles(videos))
    }

    private fun closeSelectionDialog() {
        selectionDialogState = null
        qualityDialogVideos = null
        videoSizeProbeJob?.cancel()
        videoSizeProbeJob = null
    }

    private fun cycleAspectRatio() {
        val next = (appSettings.videoAspectRatio.coerceIn(0, aspectRatioOptions.lastIndex) + 1) % aspectRatioOptions.size
        appSettings.videoAspectRatio = next
        applyAspectRatio()
        aspectRatioToast?.cancel()
        aspectRatioToast = Toast.makeText(this, getString(aspectRatioOptions[next]), Toast.LENGTH_SHORT).also(Toast::show)
    }

    private fun showPlaybackSpeedDialog() {
        val options = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = options.map { "%.2fx".format(it) }.toTypedArray()
        val current = appSettings.videoPlaybackSpeed
        val checked = options.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
            .takeIf { it >= 0 } ?: 2
        showSelectionDialog(R.string.video_playback_speed, labels.asList(), checked) { which ->
            val speed = options[which]
            appSettings.videoPlaybackSpeed = speed
            applyPlaybackSpeed(speed)
            updatePlaybackSpeedButton()
            updateVideoDiscordRpc()
        }
    }

    private fun showDefaultPlaybackSpeedDialog() {
        val options = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = options.map { "%.2fx".format(it) }.toTypedArray()
        val current = appSettings.videoDefaultSpeed
        val checked = options.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
            .takeIf { it >= 0 } ?: 2
        showSelectionDialog(R.string.video_default_speed, labels.asList(), checked) { which ->
            appSettings.videoDefaultSpeed = options[which]
        }
    }

    private fun showSeekIntervalDialog(
        titleRes: Int,
        currentMs: Int,
        onSelect: (Int) -> Unit,
    ) {
        val options = listOf(5, 10, 15, 30)
        val labels = options.map { "${it}s" }.toTypedArray()
        val checked = options.indexOfFirst { it * 1000 == currentMs }
            .takeIf { it >= 0 } ?: 1
        showSelectionDialog(titleRes, labels.asList(), checked) { which ->
            onSelect(options[which] * 1000)
        }
    }

    private fun showSwipeSeekRangeDialog() {
        val options = VideoSwipeSeek.RANGE_OPTIONS_SEC
        val checked = options.indexOf(appSettings.videoSwipeSeekRangeSec).takeIf { it >= 0 } ?: 0
        showSelectionDialog(R.string.video_swipe_seek_range, options.map(::swipeSeekRangeLabel), checked) { which ->
            appSettings.videoSwipeSeekRangeSec = options[which]
        }
    }

    private fun swipeSeekRangeLabel(rangeSec: Int): String = when {
        rangeSec <= VideoSwipeSeek.FULL_LENGTH -> getString(R.string.video_swipe_seek_range_full)
        rangeSec % 60 == 0 -> getString(R.string.video_swipe_seek_range_minutes, rangeSec / 60)
        else -> "${rangeSec}s"
    }

    private fun showSelectionDialog(
        titleRes: Int,
        options: List<String>,
        selectedIndex: Int,
        onSelect: (Int) -> Unit,
    ) {
        selectionDialogState = VideoSelectionDialogState(
            title = getString(titleRes),
            options = options,
            selectedIndex = selectedIndex,
            anchorBounds = submenuAnchorBounds,
            placement = submenuPlacement,
            onSelect = onSelect,
        )
    }

    /**
     * The stream to start with: the one picked by hand for this title earlier, else the preferred streaming quality,
     * else the source's preferred, else first.
     */
    private fun initialVideoIndex(videos: List<Video>, mangaId: Long): Int =
        videos.indexOfRemembered(RememberedVideoStream.decode(appSettings.getRememberedVideoStream(mangaId)))
            ?: videos.indexOfPreferredQuality(appSettings.videoStreamingQuality)
            ?: videos.indexOfFirst { it.preferred }.takeIf { it >= 0 }
            ?: 0

    private fun switchVideoQuality(
        selection: Video,
        resumeMs: Long = videoPlayer?.positionMs ?: 0L,
    ) {
        val resolved = videoCatalog.resolveSelection(selection)
        if (resolved == null) {
            Log.d("VideoPlayer", "Ignoring stale video selection url=${selection.videoUrl}")
            return
        }
        val video = resolved.value
        if (currentVideoIndex != resolved.index) {
            invalidateLocalSubtitleStateForNewMedia()
            activeSubtitleStreamKey = null
            subtitleStreamTransitioning = true
        }
        currentVideoIndex = resolved.index
        updateQualityButtonLabel()
        pendingExternalAudio = video.audioTracks
        val repo = currentVideoSource?.let { src -> mangaRepositoryFactory.create(src) }
        val mergedHeaders = if (currentVideoSource is CloudstreamSource) {
            headersToMap(video.headers)
        } else {
            mergeHeaders(repo?.getRequestHeaders(), headersToMap(video.headers))
        }
        val subtitles = if (currentVideoSource is CloudstreamSource) {
            subtitleSessionController.state.value.tracks.filter { it.origin == SubtitleOrigin.CLOUDSTREAM_EXTERNAL }
        } else {
            video.toPlaybackSubtitles(
                origin = SubtitleOrigin.ANIYOMI_EXTERNAL,
                inheritedHeaders = mergedHeaders,
            )
        }
        updateExternalSubtitleCatalog(subtitles)
        startPlayback(
            url = video.videoUrl,
            source = currentVideoSource,
            headers = mergedHeaders,
            startMs = resumeMs,
            isTorrent = video.internalData == TORRENT_VIDEO_MARKER || video.videoUrl.isTorrentLocator(),
            forceHls = video.internalData == HLS_VIDEO_MARKER,
        )
    }

    private fun showVideoSuperResolutionSheet() {
        superResolutionDialogVisible = true
    }

    private fun buildSuperResolutionDialogState(): VideoSuperResolutionDialogState {
        return VideoSuperResolutionDialogState(
            enabled = enhancementSessionEnabled,
            algorithm = appSettings.videoEnhancementAlgorithm,
            anime4KPreset = appSettings.videoAnime4KPreset,
            fsrSharpnessPercent = (appSettings.videoFsrSharpness * 100f).roundToInt(),
            rememberAcrossVideos = appSettings.videoEnhancementRememberAcrossVideos,
            anchorBounds = submenuAnchorBounds,
        )
    }

    private fun setVideoEnhancementEnabled(enabled: Boolean) {
        Log.i(
            "VideoPlayerActivity",
            "Video enhancement toggled enabled=$enabled surfaceReady=$enhancementSurfaceReady " +
                "viewReady=${::enhancementView.isInitialized}",
        )
        enhancementSessionEnabled = enabled
        if (appSettings.videoEnhancementRememberAcrossVideos) {
            appSettings.videoEnhancementRememberedEnabled = enabled
        }
        if (enabled) {
            if (::enhancementView.isInitialized) {
                // Make the GLSurfaceView visible before resuming so Surface creation can complete.
                // applySuperResolutionFromSettings() will attach the decoder from onSurfaceReady.
                enhancementView.visibility = View.VISIBLE
                enhancementView.alpha = 0f
                enhancementView.resumeVideoSurface()
            }
            applySuperResolutionFromSettings()
        } else {
            fallbackToDirectOutput()
        }
        superResolutionDialogVersion++
    }

    private fun selectVideoEnhancementAlgorithm(algorithm: VideoEnhancementAlgorithm) {
        if (appSettings.videoEnhancementAlgorithm == algorithm) return
        appSettings.videoEnhancementAlgorithm = algorithm
        applySuperResolutionFromSettings()
        superResolutionDialogVersion++
    }

    private fun selectAnime4KPreset(preset: Anime4KPreset) {
        if (appSettings.videoAnime4KPreset == preset) return
        appSettings.videoAnime4KPreset = preset
        applySuperResolutionFromSettings()
        superResolutionDialogVersion++
    }

    private fun setFsrSharpness(percent: Int) {
        val sharpness = percent.coerceIn(0, 100) / 100f
        if (appSettings.videoFsrSharpness == sharpness) return
        appSettings.videoFsrSharpness = sharpness
        applySuperResolutionFromSettings()
        superResolutionDialogVersion++
    }

    private fun setRememberVideoEnhancement(remember: Boolean) {
        appSettings.videoEnhancementRememberAcrossVideos = remember
        appSettings.videoEnhancementRememberedEnabled = remember && enhancementSessionEnabled
        superResolutionDialogVersion++
    }

    private fun updatePlaybackSpeedButton() {
        syncComposeControlState()
    }

    private fun setPlaybackKeepScreenOn(enabled: Boolean) {
        isPlaybackKeepingScreenOn = enabled
        updateKeepScreenOn()
    }

    private fun setCloudstreamLinkResolutionActive(playbackInstance: Long, active: Boolean) {
        if (active) {
            screenOnCloudstreamPlaybackInstance = playbackInstance
        } else if (screenOnCloudstreamPlaybackInstance == playbackInstance) {
            screenOnCloudstreamPlaybackInstance = null
        }
        updateKeepScreenOn()
    }

    private fun clearCloudstreamLinkResolution() {
        screenOnCloudstreamPlaybackInstance = null
        updateKeepScreenOn()
    }

    private fun updateKeepScreenOn() {
        val enabled = isPlaybackKeepingScreenOn || screenOnCloudstreamPlaybackInstance != null
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onStart() {
        super.onStart()
        // Composition may have changed while STOPPED; re-resolve just once on visible re-entry.
        applyLiveTvPresentation(resolveUiPresentationConfig(this, appSettings).isTv)
        torrentStreamService.resume(currentMediaUrl)
        if (hasCurrentMediaLoaded) {
            updateVideoDiscordRpc()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::enhancementView.isInitialized) enhancementView.resumeVideoSurface()
        refreshPipParams()
    }

    override fun onPause() {
        resetTimelinePreview()
        hideSeekFeedback()
        tvKeyDispatcher.reset()
        super.onPause()
    }

    override fun onStop() {
        closeVideoCompanion()
        playerRoot.removeCallbacks(hideUiRunnable)
        playerRoot.removeCallbacks(progressUpdateRunnable)
        playerRoot.removeCallbacks(controllerProgressRunnable)
        playerRoot.removeCallbacks(progressSaveRunnable)
        stopLongSeek()
        super.onStop()
        // 保存当前播放进度（本地与历史?
        savePlaybackProgress()
        saveHistoryProgressAsync()
        finishReadingSession()
        videoLocalCacheProxy.logSessionStats("onStop")
        videoPlayer?.pause()
        if (::enhancementView.isInitialized) enhancementView.pauseVideoSurface()
        torrentStreamService.pause(currentMediaUrl)
        setPlaybackKeepScreenOn(false)
        danmakuController.pause()
        chaptersViewModel.clearDiscordRpc()
    }

    private fun updateVideoDiscordRpc(
        isPlayingOverride: Boolean? = null,
        positionOverrideMs: Long? = null,
    ) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            return
        }
        val content = currentMangaContent()
        if (appSettings.isIncognitoModeEnabled(content?.isNsfw() == true)) {
            chaptersViewModel.clearDiscordRpc()
            return
        }
        val (title, episodeTitle) = extractChapterInfo()
        val resolvedTitle = content?.title?.takeIf { it.isNotBlank() } ?: title
        if (resolvedTitle.isBlank()) {
            return
        }
        val chapters = chaptersViewModel.chapters.value.map { it.chapter }.ifEmpty {
            content?.chapters.orEmpty()
        }
        val currentId = currentReaderStateOrIntent()?.chapterId
        val currentIndex = if (currentId != null) {
            chapters.indexOfFirst { it.id == currentId }
        } else {
            -1
        }
        val player = videoPlayer
        val isPlaying = isPlayingOverride ?: (player?.isPlaying == true)
        val positionMs = (positionOverrideMs ?: player?.positionMs ?: 0L).coerceAtLeast(0L)
        val durationMs = (player?.durationMs ?: 0L).coerceAtLeast(0L)
        chaptersViewModel.updateDiscordRpc(
            content = content,
            state = VideoRpcState(
                title = resolvedTitle,
                episodeTitle = episodeTitle.takeIf { it.isNotBlank() },
                episodeNumber = if (currentIndex >= 0) currentIndex + 1 else 0,
                episodesTotal = chapters.size,
                positionMs = positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
                playbackSpeed = appSettings.videoPlaybackSpeed,
            ),
        )
    }

    override fun onDestroy() {
        closeVideoCompanion()
        closeOnlineSubtitleSearch(restoreTracks = false)
        cancelPendingSubtitleOffset()
        subtitleExportJob?.cancel()
        subtitleExportJob = null
        subtitleExportBusy = false
        cancelSubtitleEncoding(restorePlayback = false)
        pendingOnlineSubtitleSave = null
        if (onlineSubtitleClientLazy.isInitialized()) onlineSubtitleClientLazy.value.close()
        localSubtitlePickerJob?.cancel()
        localSubtitlePickerJob = null
        if (pipReceiverRegistered) {
            unregisterReceiver(pipActionReceiver)
            pipReceiverRegistered = false
        }
        hideSeekFeedback()
        clearCloudstreamLinkResolution()
        setPlaybackKeepScreenOn(false)
        cloudstreamPlaybackInstance++
        cloudstreamLinkJob?.cancel()
        cloudstreamLinkJob = null
        cloudstreamFallbackJob?.cancel()
        cloudstreamFallbackJob = null
        externalTrackLoadingJob?.cancel()
        externalTrackLoadingJob = null
        torrentResolutionJob?.cancel()
        torrentResolutionJob = null
        cancelInitialTrackSelection()
        playerRoot.removeCallbacks(hideUiRunnable)
        playerRoot.removeCallbacks(progressUpdateRunnable)
        playerRoot.removeCallbacks(controllerProgressRunnable)
        playerRoot.removeCallbacks(progressSaveRunnable)
        stopLongSeek()
        // 兜底保存进度（本地与历史?
        savePlaybackProgress()
        saveHistoryProgressAsync()
        finishReadingSession()
        aniyomiHostedStartupJob?.cancel()
        videoPlayer?.release()
        videoPlayer = null
        if (onlineSubtitleStoreLazy.isInitialized()) onlineSubtitleStoreLazy.value.close()
        aniyomiHostedStream?.close()
        aniyomiHostedStream = null
        torrentStreamService.release(currentMediaUrl)
        playerView.player = null
        if (::enhancementView.isInitialized) enhancementView.releaseVideoSurface()
        enhancementVideoSurface = null
        danmakuController.release()
        super.onDestroy()
    }

    fun applyDanmakuSettings() {
        val settings = DanmakuSettings(
            enabled = appSettings.videoDanmakuEnabled,
            sizePercent = appSettings.videoDanmakuSizePercent,
            speedPercent = appSettings.videoDanmakuSpeedPercent,
            opacityPercent = appSettings.videoDanmakuOpacityPercent,
            strokePercent = appSettings.videoDanmakuStrokePercent,
            showScroll = appSettings.videoDanmakuShowScroll,
            showTop = appSettings.videoDanmakuShowTop,
            showBottom = appSettings.videoDanmakuShowBottom,
            maxScrollLines = appSettings.videoDanmakuMaxScrollLines,
            maxTopLines = appSettings.videoDanmakuMaxTopLines,
            maxBottomLines = appSettings.videoDanmakuMaxBottomLines,
            maxScreenNum = appSettings.videoDanmakuMaxScreenNum,
        )
        danmakuController.applySettings(settings)
        if (!settings.enabled) {
            danmakuController.setVisible(false)
        } else {
            if (danmakuController.isPrepared()) {
                danmakuController.setVisible(true)
            } else {
                danmakuKey = null
                maybeLoadDanmaku()
            }
        }
    }

    fun applyPlaybackSpeed(speed: Float) {
        videoPlayer?.setRate(speed.toDouble())
    }

    fun applyPlaybackOptions() {
        videoPlayer?.setVolume(100.0)
        videoPlayer?.setVolumeBoost(appSettings.videoVolumeBoostEnabled)
    }

    fun applyAspectRatio() {
        if (::videoZoomController.isInitialized) {
            videoZoomController.reset()
        }
        assVideoGeometry = assVideoGeometry.copy(aspectMode = appSettings.videoAspectRatio)
        videoPlayer?.setAspectRatio(appSettings.videoAspectRatio)
    }

    fun reloadPlayback() {
        val manga = currentMangaContent()
        val chapter = manga?.chapters?.find { it.id == currentReaderStateOrIntent()?.chapterId }
        if (manga?.source is CloudstreamSource && chapter != null) {
            val resumeMs = videoPlayer?.positionMs ?: 0L
            lifecycleScope.launch {
                val repo = mangaRepositoryFactory.create(manga.source) as? CloudstreamContentRepository
                val started = repo?.let {
                    loadAndPlayCloudstreamChapter(
                        repo = it,
                        chapter = chapter,
                        source = manga.source,
                        startMs = resumeMs,
                        clearCache = true,
                    )
                } == true
                if (!started) showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
            }
            return
        }
        val url = currentMediaUrl
        if (url.isNullOrBlank()) {
            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
            return
        }
        val resumeMs = videoPlayer?.positionMs ?: 0L
        // Starting playback consumes the pending subtitles, so hand the current ones over again.
        if (::subtitleSessionController.isInitialized) {
            pendingExternalSubtitles = subtitleSessionController.state.value.tracks
                .filter { it.origin != SubtitleOrigin.EMBEDDED }
        }
        resetSubtitleLoadState()
        startPlayback(
            url = url,
            source = currentVideoSource,
            headers = currentMediaHeaders,
            startMs = resumeMs,
            forceHls = currentMediaForceHls,
        )
    }

    private fun openVideoDetails() {
        videoInfoDialogText = buildVideoDetailsText()
    }

    private fun buildVideoDetailsText(): String {
        fun String?.orDash(): String = this?.takeIf { it.isNotBlank() } ?: "-"

        val (title, chapter) = extractChapterInfo()
        val decoderSetting = "MediaCodec (fallback enabled)"
        val rendererSetting = if (enhancementSessionEnabled) "Media3 + GLES" else "Media3 PlayerView"
        val hwdecCurrent = videoPlayer?.getPropertyString("hwdec-current").orDash()
        val voCurrent = videoPlayer?.getPropertyString("vo").orDash()
        val videoCodec = videoPlayer?.getPropertyString("video-codec").orDash()
        val audioCodec = videoPlayer?.getPropertyString("audio-codec-name").orDash()
        val videoWidth = videoPlayer?.getPropertyString("video-params/w").orDash()
        val videoHeight = videoPlayer?.getPropertyString("video-params/h").orDash()
        val fps = (
            videoPlayer?.getPropertyString("estimated-vf-fps")
                ?: videoPlayer?.getPropertyString("video-params/fps")
                ?: videoPlayer?.getPropertyString("container-fps")
            ).orDash()
        val videoProfile = videoPlayer?.getPropertyString("video-profile").orDash()
        val droppedFrames = videoPlayer?.getPropertyString("dropped-frames").orDash()
        val playbackState = videoPlayer?.getPropertyString("playback-state").orDash()
        val sourceName = currentVideoSource?.name.orDash()
        val proxyStats = videoLocalCacheProxy.getSessionStatsSnapshot()
        val diagnostics = playbackDiagnostics.snapshot()
        val effectiveRendererSetting = rendererSetting
        val lastFailureCategory = diagnostics.lastFailureCategory?.name.orDash()
        val lastFallbackReason = diagnostics.lastFallbackReason?.name.orDash()

        val resolution = if (videoWidth != "-" && videoHeight != "-") {
            "${videoWidth}x${videoHeight}"
        } else {
            "-"
        }

        return buildString {
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_title, title.ifBlank { "-" }))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_chapter, chapter.ifBlank { "-" }))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_source, sourceName))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_url, currentMediaUrl.orDash()))
            appendLine()
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_decoding_setting, decoderSetting))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_current_decoder, hwdecCurrent))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_renderer_setting, rendererSetting))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_current_renderer, voCurrent))
            appendLine()
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_video_codec, videoCodec))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_audio_codec, audioCodec))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_resolution, resolution))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_fps, fps))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_video_profile, videoProfile))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_dropped_frames, droppedFrames))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_playback_state, playbackState))
            appendLine()
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_proxy_stats))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_hits, proxyStats.hit))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_misses, proxyStats.miss))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_writes, proxyStats.writeCount))
            appendLine(
                getString(
                    org.skepsun.kototoro.R.string.video_info_write_bytes,
                    formatVideoSize(proxyStats.writeBytes),
                ),
            )
            appendLine()
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_playback_diagnostics))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_device_tier, devicePerformanceInfo.tier.name))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_effective_renderer, effectiveRendererSetting))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_effective_super_res, effectivePlaybackConfig.superResolutionMode.name))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_startup_timeouts, diagnostics.startupTimeoutCount))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_fallback_count, diagnostics.fallbackCount))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_network_error_count, diagnostics.networkOrSourceErrorCount))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_compat_error_count, diagnostics.compatibilityErrorCount))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_unknown_error_count, diagnostics.unknownErrorCount))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_last_failure_category, lastFailureCategory))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_last_failure_trigger, diagnostics.lastFailureTrigger.orDash()))
            appendLine(getString(org.skepsun.kototoro.R.string.video_info_last_fallback_reason, lastFallbackReason))
            append(getString(org.skepsun.kototoro.R.string.video_info_last_failure_detail, diagnostics.lastFailureDetail.orDash()))
        }
    }

    private fun leaveVideoPlayer() {
        closeVideoCompanion()
        if (!shouldAutoEnterPip() || !enterPictureInPicture()) {
            finishAfterTransition()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && shouldAutoEnterPip()) {
            enterPictureInPicture()
        }
    }

    private fun shouldAutoEnterPip(): Boolean = companionSession?.isClosed != false &&
        !localSubtitleState.inFlight && onlineSubtitleMedia == null &&
        pendingOnlineSubtitleSave == null && shouldAutoEnterVideoPip(
        enabled = appSettings.videoAutoPictureInPicture,
        supported = supportsVideoPip,
        playing = videoPlayer?.isPlaying == true,
        alreadyInPip = isInPictureInPictureMode,
        finishing = isFinishing,
    )

    private fun ensurePipReceiver() {
        if (pipReceiverRegistered) return
        ContextCompat.registerReceiver(
            this, pipActionReceiver, IntentFilter(pipBroadcastAction), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        pipReceiverRegistered = true
    }

    private fun enterPictureInPicture(showUnsupported: Boolean = false): Boolean {
        if (!supportsVideoPip) {
            if (showUnsupported) showPlayerMessage(R.string.operation_not_supported)
            return false
        }
        closeVideoCompanion()
        ensurePipReceiver()
        val state = currentPipActionState()
        val entered = try {
            enterPictureInPictureMode(buildPipParams(state))
        } catch (e: IllegalStateException) {
            Log.w("VideoPlayerActivity", "Picture-in-picture entry was rejected", e)
            false
        }
        if (!entered && showUnsupported) showPlayerMessage(R.string.operation_not_supported)
        return entered
    }

    private fun currentPipActionState(chapters: List<ContentChapter> = navigationChapters()): VideoPipActionState {
        val currentId = readerState?.chapterId ?: chapters.firstOrNull()?.id
        return VideoPipActionState(
            playing = videoPlayer?.isPlaying == true,
            canControlPlayback = videoPlayer != null && hasCurrentMediaLoaded,
            autoEnter = shouldAutoEnterPip(),
            episodeIndex = if (chapterSelectionJob?.isActive == true) {
                -1
            } else {
                chapters.indexOfFirst { it.id == currentId }
            },
            episodeCount = chapters.size,
        )
    }

    private fun refreshPipParams(chapters: List<ContentChapter>? = null) {
        if (!supportsVideoPip || isFinishing || isDestroyed) return
        if (!inVideoPip && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        // API 31+ needs parameters before the Home gesture, including when the setting is disabled again.
        if (!inVideoPip && lastPipParams == null && !shouldAutoEnterPip() && !localSubtitleState.inFlight) return
        val state = currentPipActionState(chapters ?: navigationChapters())
        val paramsKey = state to assVideoGeometry.aspect
        if (paramsKey == lastPipParams) return
        ensurePipReceiver()
        setPictureInPictureParams(buildPipParams(state))
        lastPipParams = paramsKey
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(state: VideoPipActionState): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        val aspect = assVideoGeometry.aspect
        if (aspect > 0f && aspect.isFinite()) {
            // Android only accepts PiP ratios between 1:2.39 and 2.39:1.
            builder.setAspectRatio(Rational((aspect.coerceIn(0.419f, 2.386f) * 1_000).toInt(), 1_000))
        }
        activeVideoSurface()?.let { surface ->
            val bounds = android.graphics.Rect()
            if (surface.getGlobalVisibleRect(bounds)) builder.setSourceRectHint(bounds)
        }
        val controls = state.commands()
        builder.setActions(controls.map { command ->
            val (icon, title) = when (command) {
                VideoPipCommand.PREVIOUS -> android.R.drawable.ic_media_previous to R.string.prev_chapter
                VideoPipCommand.PLAY -> android.R.drawable.ic_media_play to R.string.video_play
                VideoPipCommand.PAUSE -> android.R.drawable.ic_media_pause to R.string.video_pause
                VideoPipCommand.NEXT -> android.R.drawable.ic_media_next to R.string.next_chapter
            }
            val label = getString(title)
            val intent = Intent(pipBroadcastAction).setPackage(packageName).putExtra("command", command.ordinal)
            val pendingIntent = PendingIntent.getBroadcast(this, command.ordinal, intent, PendingIntent.FLAG_IMMUTABLE)
            RemoteAction(Icon.createWithResource(this, icon), label, label, pendingIntent).apply {
                isEnabled = state.isEnabled(command)
            }
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(state.autoEnter)
            builder.setSeamlessResizeEnabled(false)
        }
        return builder.build()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inVideoPip = isInPictureInPictureMode
        if (inVideoPip) closeVideoCompanion()
        resetTimelinePreview()
        if (inVideoPip) collapsePortraitEpisodes()
        danmakuController.setPipMode(inVideoPip)
        lastPipParams = null
        applySubtitleOverlayStyle()
        if (isInPictureInPictureMode) {
            setUiIsVisible(false)
            if (::videoZoomController.isInitialized) {
                videoZoomController.reset()
            }
        }
        refreshPipParams()
    }

    private fun captureCurrentFrame(callback: (Bitmap?) -> Unit) {
        // With glass controls the video is on a texture, which PixelCopy cannot read; it hands its frame over directly.
        val enhancementShowing = ::enhancementView.isInitialized &&
            enhancementView.visibility == View.VISIBLE && enhancementView.alpha > 0f
        val textureView = if (!enhancementShowing && ::playerView.isInitialized) {
            playerView.videoSurfaceView as? android.view.TextureView
        } else {
            null
        }
        if (textureView != null) {
            val frame = if (textureView.isAvailable && textureView.width > 0 && textureView.height > 0) {
                runCatching { textureView.getBitmap(textureView.width, textureView.height) }.getOrNull()
            } else {
                null
            }
            callback(frame)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            callback(null)
            return
        }
        val targetSurface: android.view.SurfaceView? = if (::enhancementView.isInitialized && enhancementView.visibility == View.VISIBLE && enhancementView.alpha > 0f) {
            enhancementView
        } else if (::playerView.isInitialized) {
            playerView.videoSurfaceView as? android.view.SurfaceView
        } else {
            null
        }
        if (targetSurface == null || targetSurface.width <= 0 || targetSurface.height <= 0) {
            callback(null)
            return
        }
        val bitmap = Bitmap.createBitmap(targetSurface.width, targetSurface.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(
            targetSurface,
            bitmap,
            { result ->
                if (result == PixelCopy.SUCCESS) {
                    callback(bitmap)
                } else {
                    callback(null)
                }
            },
            Handler(Looper.getMainLooper()),
        )
    }

    fun takeScreenshot() {
        captureCurrentFrame { bitmap ->
            if (bitmap != null) {
                saveBitmapToGallery(bitmap)
            } else {
                showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
            }
        }
    }

    fun openVideoAnnotation() {
        videoPlayer?.pause()
        if (tvPresentationEnabled) {
            videoAnnotationCapturePending = true
        }
        captureCurrentFrame { bitmap ->
            videoAnnotationCapturePending = false
            if (bitmap == null) {
                showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
                return@captureCurrentFrame
            }
            val manga = currentMangaContent()
            val chapters = chaptersViewModel.chapters.value.map { it.chapter }.ifEmpty {
                manga?.chapters.orEmpty()
            }
            val currentId = readerState?.chapterId ?: chapters.firstOrNull()?.id ?: 0L
            val currentIndex = chapters.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: 0
            val currentChapter = playerChapterList().find { it.id == currentId } ?: chapters.find { it.id == currentId }
            val chapterTitle = currentChapter?.title ?: getString(org.skepsun.kototoro.R.string.book_notes_chapter_fallback, currentIndex + 1)
            val pos = videoPlayer?.positionMs ?: 0L
            val dur = videoPlayer?.durationMs ?: 0L
            val activeSubtitle = subtitleOverlayState.text

            videoAnnotationState = VideoAnnotationState(
                mangaId = manga?.id ?: intent.getLongExtra(org.skepsun.kototoro.core.nav.AppRouter.KEY_ID, 0L),
                chapterId = currentId,
                chapterIndex = currentIndex,
                chapterTitle = chapterTitle,
                positionMs = pos,
                durationMs = dur,
                bitmap = bitmap,
                subtitleText = activeSubtitle,
            )
        }
    }

    private fun saveVideoAnnotation(state: VideoAnnotationState, noteText: String?) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val notesDir = File(filesDir, "notes").apply { mkdirs() }
                val target = File(notesDir, "video_${state.mangaId}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(target).use { out ->
                    state.bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                target
            }
            bookNotesRepository.saveVideoNote(
                mangaId = state.mangaId,
                chapterId = state.chapterId,
                chapterIndex = state.chapterIndex,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                imagePath = file.toURI().toString(),
                quoteText = state.subtitleText?.takeIf { it.isNotBlank() },
                note = noteText?.takeIf { it.isNotBlank() },
            )
            showPlayerMessage(org.skepsun.kototoro.R.string.video_note_saved)
        }
    }

    private fun saveBitmapToGallery(bitmap: Bitmap) {
        val filename = "kototoro_${System.currentTimeMillis()}.png"
        val resolver = contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Kototoro")
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
            return
        }
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        showPlayerMessage(org.skepsun.kototoro.R.string.saved)
    }

    private fun maybeLoadDanmaku() {
        if (!appSettings.videoDanmakuEnabled) {
            android.util.Log.d("Danmaku", "Danmaku disabled by settings; keep loading in background")
        }
        val manga = currentMangaContent()
        val title = manga?.title?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra(AppRouter.KEY_TITLE)
            ?: run {
                android.util.Log.d("Danmaku", "Danmaku skipped: missing title")
                return
            }
        val cacheKey = buildDanmakuCacheKey(manga?.id, title)
        val keywords = buildDanmakuKeywords(manga, title)
        val episode = resolveEpisodeNumber(manga?.chapters.orEmpty())
        if (episode <= 0) {
            android.util.Log.d("Danmaku", "Danmaku skipped: episode=$episode title=$title")
            return
        }
        val url = currentMediaUrl ?: ""
        val key = "$title#$episode#$url"
        if (key == danmakuKey) {
            android.util.Log.d("Danmaku", "Danmaku cache hit: key=$key")
            return
        }
        danmakuKey = key
        danmakuController.clear()
        danmakuLoadJob?.cancel()
        danmakuLoadJob = lifecycleScope.launch {
            android.util.Log.d(
                "Danmaku",
                "Load start: title=$title episode=$episode url=$url filters=dandan:${appSettings.videoDanmakuSourceDanDan} bili:${appSettings.videoDanmakuSourceBilibili} qq:${appSettings.videoDanmakuSourceQq}",
            )
            val items = loadDanmakuFromSources(title, episode, url, cacheKey, keywords)
            if (items.isEmpty()) {
                android.util.Log.d("Danmaku", "Load result: empty")
                danmakuController.setVisible(false)
                return@launch
            }
            android.util.Log.d("Danmaku", "Load result: ${items.size} items")
            val autoShow = appSettings.videoDanmakuEnabled
            danmakuController.loadDanmaku(
                items = items,
                autoShow = autoShow,
                isPlaying = videoPlayer?.isPlaying == true,
            )
            danmakuController.setVisible(autoShow)
        }
    }

    private suspend fun loadDanmakuFromSources(
        title: String,
        episode: Int,
        url: String,
        cacheKey: String,
        keywords: List<String>,
    ): List<org.skepsun.kototoro.video.danmaku.DanmakuItem> {
        return danmakuSourceManager.loadFromSources(
            title = title,
            episode = episode,
            url = url,
            cacheKey = cacheKey,
            keywords = keywords,
            enableDanDan = appSettings.videoDanmakuSourceDanDan,
            enableBilibili = appSettings.videoDanmakuSourceBilibili,
            enableQq = appSettings.videoDanmakuSourceQq,
        )
    }

    private fun buildDanmakuCacheKey(mangaId: Long?, title: String): String {
        val idPart = mangaId?.takeIf { it > 0 }?.toString()
        return idPart ?: title.trim()
    }

    private fun currentMangaContent(): org.skepsun.kototoro.parsers.model.Content? {
        return mangaContent
    }

    private fun buildDanmakuKeywords(
        manga: org.skepsun.kototoro.parsers.model.Content?,
        title: String,
    ): List<String> {
        val candidates = LinkedHashSet<String>()
        candidates.add(title)
        manga?.altTitles?.forEach { alt: String ->
            if (alt.isNotBlank()) candidates.add(alt)
        }
        val sanitized = candidates.flatMap { keywordVariants(it) }
        return sanitized.distinct().filter { it.isNotBlank() }
    }

    private fun keywordVariants(title: String): List<String> {
        val trimmed = title.trim()
        if (trimmed.isBlank()) return emptyList()
        val removeBrackets = trimmed.replace(Regex("[\\[\\(（【].*?[\\]）】]"), "")
        val noPunct = removeBrackets.replace(Regex("[\\s\\p{Punct}！？。、《》“”‘’·]"), "")
        return listOf(trimmed, removeBrackets, noPunct).distinct()
    }

    private fun resolveEpisodeNumber(chapters: List<ContentChapter>): Int {
        val chapter = if (chapters.isNotEmpty()) {
            val currentId = readerState?.chapterId ?: chapters.first().id
            chapters.firstOrNull { it.id == currentId } ?: chapters.first()
        } else {
            null
        }
        val number = chapter?.number ?: 0f
        if (number > 0f) {
            return number.roundToInt()
        }
        val title = chapter?.title
            ?: extractChapterInfo().second.takeIf { it.isNotBlank() }
            ?: return 0
        val match = Regex("(\\d+)").find(title) ?: return 0
        return match.groupValues[1].toIntOrNull() ?: 0
    }

    private fun sendLocalDanmaku(message: String) {
        if (!appSettings.videoDanmakuEnabled) {
            showPlayerMessage(org.skepsun.kototoro.R.string.video_danmaku_enabled)
            return
        }
        val timeMs = videoPlayer?.positionMs ?: return
        danmakuController.addLiveDanmaku(message, timeMs)
    }

    private fun savePlaybackProgress(
        completed: Boolean = false,
        propagateFailure: Boolean = false,
    ) {
        val currentUrl = currentMediaUrl
        val player = videoPlayer
        val dur = videoPlayer?.durationMs
        if (currentUrl == null || player == null || dur == null) {
            if (propagateFailure) error("Playback state is not ready")
            return
        }
        val pos = if (completed && dur > 0L) dur else player.positionMs
        val result = runCatching {
            val editor = getSharedPreferences("video_progress", MODE_PRIVATE)
                .edit()
                .putLong(currentUrl, pos)
                .putLong("${currentUrl}_duration", dur)
                .putLong("${currentUrl}_timestamp", System.currentTimeMillis())
            // The periodic saver runs on the main thread while video is decoding; only the callers
            // that must observe a failure pay for a synchronous commit (StrictMode: diskWrite).
            if (propagateFailure) check(editor.commit()) else editor.apply()
        }.onFailure { e ->
            android.util.Log.e("VideoPlayer", "Failed to save progress", e)
        }
        if (propagateFailure) result.getOrThrow()
    }

    private fun restorePlaybackProgress() {
        val currentUrl = currentMediaUrl ?: return
        val prefs = getSharedPreferences("video_progress", MODE_PRIVATE)
        val pos = prefs.getLong(currentUrl, 0L)
        val dur = prefs.getLong("${currentUrl}_duration", 0L)
        if (pos <= 0L) return
        if (dur > 0L && pos >= (dur - 2_000L)) {
            android.util.Log.d("VideoPlayer", "Skip restore: near end pos=$pos dur=$dur")
            return
        }
        videoPlayer?.seekTo(pos)
    }

    private fun resolveSavedPlaybackProgress(url: String): Long? {
        val prefs = getSharedPreferences("video_progress", MODE_PRIVATE)
        val pos = prefs.getLong(url, 0L)
        val dur = prefs.getLong("${url}_duration", 0L)
        if (pos <= 0L) return null
        if (dur > 0L && pos >= (dur - 2_000L)) return null
        return pos
    }

    private suspend fun restoreInitialSeekPercentFromHistory() {
        val manga = currentMangaContent() ?: return
        val history = runCatching { historyRepository.getOne(manga) }.getOrNull() ?: return
        android.util.Log.d("VideoPlayer", "Restore history: chapterId=${history.chapterId}, percent=${history.percent}")

        // Get current chapter ID from ReaderState or intent
        val currentState = currentReaderStateOrIntent()
        val currentChapterId = currentState?.chapterId

        android.util.Log.d("VideoPlayer", "Current chapter ID from intent/state: $currentChapterId")

        // Verify chapter ID matches current playing chapter
        if (currentChapterId != null && currentChapterId != history.chapterId) {
            android.util.Log.d("VideoPlayer", "Chapter mismatch: history has ${history.chapterId}, but playing ${currentChapterId}. Not restoring position.")
            // Don't restore position when chapter doesn't match
            return
        }

        val overall = history.percent
        if (overall !in 0f..1f) {
            android.util.Log.d("VideoPlayer", "Invalid history percent: $overall")
            return
        }
        // The saved playback position; `percent` already counts a nearly finished episode as whole.
        val savedFraction = (history.scroll / 10000f).takeIf { it > 0f && it <= 1f }
        if (savedFraction != null) {
            pendingInitialSeekPercent = savedFraction
            return
        }
        if (overall >= 0.98f) {
            android.util.Log.d("VideoPlayer", "Skip history seek: overall=$overall")
            return
        }

        val chapters = manga.chapters ?: run {
            // 无章节信息时无法拆分整体百分比，直接使用整体值（退化为单集?
            android.util.Log.d("VideoPlayer", "No chapters, using overall percent: $overall")
            pendingInitialSeekPercent = overall
            return
        }

        val chapter = chapters.find { it.id == history.chapterId } ?: run {
            android.util.Log.d("VideoPlayer", "Chapter not found for id=${history.chapterId}, using overall percent")
            pendingInitialSeekPercent = overall
            return
        }

        android.util.Log.d("VideoPlayer", "Found chapter: ${chapter.title} (id=${chapter.id})")

        val branchChapters = chapters.filter { it.branch == chapter.branch }
        val count = branchChapters.size
        if (count <= 0) {
            android.util.Log.d("VideoPlayer", "No chapters in branch '${chapter.branch}'")
            pendingInitialSeekPercent = overall
            return
        }
        val idx = branchChapters.indexOfFirst { it.id == chapter.id }.coerceAtLeast(0)
        // 单集百分?= 整体百分?* 总集?- 当前集索?
        val episodePercent = (overall * count - idx).coerceIn(0f, 1f)
        android.util.Log.d("VideoPlayer", "Calculated episode percent: $episodePercent (idx=$idx, count=$count, overall=$overall)")
        pendingInitialSeekPercent = episodePercent
    }

    private fun tryApplyInitialSeek() {
        val targetPos = pendingInitialSeekPositionMs
        if (targetPos != null && targetPos >= 0L) {
            videoPlayer?.seekTo(targetPos)
            pendingInitialSeekPositionMs = null
            pendingInitialSeekPercent = null
            return
        }
        val p = pendingInitialSeekPercent ?: return
        if (p >= 0.98f) {
            android.util.Log.d("VideoPlayer", "Skip initial seek: percent=$p")
            pendingInitialSeekPercent = null
            return
        }
        val pos = videoPlayer?.positionMs ?: 0L
        if (pos > 0L) {
            pendingInitialSeekPercent = null
            return
        }
        val dur = videoPlayer?.durationMs ?: 0L
        if (dur > 0) {
            videoPlayer?.seekTo((p * dur).toLong())
            pendingInitialSeekPercent = null
        }
    }

    private fun saveHistoryProgressAsync(
        completed: Boolean = false,
        requireHistory: Boolean = false,
    ): Job? {
        val exo = videoPlayer ?: return null
        val mangaSeed = currentMangaContent() ?: return null
        val dur = exo.durationMs
        val pos = exo.positionMs
        val canCaptureEpisodeTiming = hasCurrentMediaLoaded &&
            !intent.getBooleanExtra(ReaderIntent.EXTRA_INCOGNITO, false) &&
            !appSettings.isIncognitoModeEnabled(mangaSeed.isNsfw())
        // 当时长未知（直播或刚开始播放）时，也保存一个有效百分比以建立历史记?
        // Where playback actually is: history keeps it in `scroll` so that resuming is unaffected by the snap below.
        val playedFraction = when {
            completed -> 1f
            dur > 0 -> (pos.toFloat() / dur).coerceIn(0f, 1f)
            else -> 0f
        }
        // What counts as watched. A suspiciously short Cloudstream stream is likely an ad, so it is not snapped.
        val isLikelyAd = currentVideoSource is CloudstreamSource && isSuspiciousCloudstreamPlaybackDuration(dur)
        val episodePercent = if (completed || isLikelyAd) playedFraction else {
            videoEpisodeProgress(pos, dur, appSettings.videoWatchedThreshold)
        }

        android.util.Log.d("VideoPlayer", "Save progress: pos=$pos, dur=$dur, episodePercent=$episodePercent")

        // Ensure ReaderState reflects current chapter before saving
        val state = readerState
        android.util.Log.d("VideoPlayer", "ReaderState before save: chapterId=${state?.chapterId}, page=${state?.page}")

        if (state == null) {
            android.util.Log.d("VideoPlayer", "ReaderState is null, cannot save accurate chapter progress")
        }

        fun computeSeriesPercent(m: org.skepsun.kototoro.parsers.model.Content, s: ReaderState, ep: Float): Float {
            val chapters = m.chapters ?: run {
                android.util.Log.d("VideoPlayer", "No chapters available for series percent calculation")
                return ep
            }
            val curr = chapters.find { it.id == s.chapterId } ?: run {
                android.util.Log.d("VideoPlayer", "Current chapter (id=${s.chapterId}) not found in chapters list")
                return ep
            }
            val branchChapters = chapters.filter { it.branch == curr.branch }
            val count = branchChapters.size
            if (count <= 0) {
                android.util.Log.d("VideoPlayer", "No chapters in branch '${curr.branch}'")
                return ep
            }
            val idx = branchChapters.indexOfFirst { it.id == curr.id }.coerceAtLeast(0)
            val ppc = 1f / count
            val seriesPercent = (ppc * idx + ppc * ep).coerceIn(0f, 1f)
            android.util.Log.d("VideoPlayer", "Series percent calculation: chapter=${curr.title}, idx=$idx, count=$count, episodePercent=$ep, seriesPercent=$seriesPercent")
            return seriesPercent
        }

        // 其余部分需要加载详情以确保 chapters 非空
        return lifecycleScope.launch(CoroutineExceptionHandler { _, error ->
            android.util.Log.e("VideoPlayer", "History save job failed", error)
        }) {
            // 先确保漫画详情含章节
            // 防御性拦截：如果 mangaSeed ?URL 是本地文件协议，绝对不能交给在线解析器，否则必定抛错
                val manga = if (mangaSeed.chapters.isNullOrEmpty()) {
                    if (mangaSeed.url.startsWith("file://")) {
                        android.util.Log.d("VideoPlayer", "Cannot load details from source for local file URL: ${mangaSeed.url}")
                        val dbContent = contentDataRepository.findPreferredLocalContentById(mangaSeed.id, withChapters = true)
                            ?: contentDataRepository.findContentById(mangaSeed.id, withChapters = true)
                        dbContent ?: mangaSeed
                    } else {
                    val repo = mangaRepositoryFactory.create(mangaSeed.source)
                    runCatchingCancellable { repo.getDetails(mangaSeed) }.getOrDefault(mangaSeed)
                }
            } else {
                mangaSeed
            }

            // 若仍无章节信息（网络/源不可用），避免保存触发断言失败
            if (manga.chapters.isNullOrEmpty()) {
                android.util.Log.d("VideoPlayer", "Cannot save history: manga has no chapters")
                if (requireHistory) error("Cannot save history without chapters")
                return@launch
            }

            if (state != null) {
                // Verify ReaderState chapter ID exists in manga chapters
                val chapterExists = manga.chapters?.any { it.id == state.chapterId } == true
                if (!chapterExists) {
                    android.util.Log.e("VideoPlayer", "ReaderState chapter ID ${state.chapterId} does not exist in manga chapters!")
                }

                // ReaderState 已提供：直接计算整体百分比并保存
                val overall = computeSeriesPercent(manga, state, episodePercent)
                android.util.Log.d("VideoPlayer", "Saving history with ReaderState: chapterId=${state.chapterId}, overall=$overall")
                val timedState = state.copy(
                    page = (if (completed && dur > 0L) dur else pos).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    scroll = episodePercentToScroll(playedFraction),
                )
                if (chapterExists && canCaptureEpisodeTiming && pos in 0L..Int.MAX_VALUE.toLong()) {
                    // A URL-level media checkpoint can be an ad or another episode. Store timing
                    // alongside the exact episode/position written as history, never by stream URL.
                    VideoEpisodeTimingStore.save(
                        this@VideoPlayerActivity, manga, timedState, if (isLikelyAd) 0L else dur,
                    )
                }
                ensureReadingSession(timedState, overall)
                if (requireHistory) {
                    historyUpdateUseCase(manga, timedState, overall)
                } else {
                    historyUpdateUseCase.invokeAsync(manga, timedState, overall)
                }
            } else {
                // ?ReaderState：优先使用已有历史，否则用首章构?
                val history = runCatching { historyRepository.getOne(manga) }.getOrNull()
                val fallbackState = history
                    ?.takeIf { hist -> manga.chapters?.any { it.id == hist.chapterId } == true }
                    ?.let { ReaderState(it) }
                    ?: runCatching { ReaderState(manga, null) }.getOrNull()
                if (fallbackState != null) {
                    android.util.Log.d("VideoPlayer", "Using fallback ReaderState: chapterId=${fallbackState.chapterId}")
                    val overall = computeSeriesPercent(manga, fallbackState, episodePercent)
                    val timedState = fallbackState.copy(
                        page = (if (completed && dur > 0L) dur else pos).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        scroll = episodePercentToScroll(playedFraction),
                    )
                    ensureReadingSession(timedState, overall)
                    if (requireHistory) {
                        historyUpdateUseCase(manga, timedState, overall)
                    } else {
                        historyUpdateUseCase.invokeAsync(manga, timedState, overall)
                    }
                } else {
                    android.util.Log.d("VideoPlayer", "Cannot create fallback ReaderState")
                    if (requireHistory) error("Cannot create history state")
                }
            }
        }
    }

    private suspend fun flushForSpaceSwitch() {
        savePlaybackProgress(propagateFailure = true)
        val historyJob = saveHistoryProgressAsync(requireHistory = true)
            ?: error("Playback history is not ready")
        historyJob.awaitCompletion()
        finishReadingSession(allowShort = true, continueFromEnd = false)?.awaitCompletion()
        videoPlayer?.pause()
        danmakuController.pause()
    }

    private fun episodePercentToScroll(percent: Float): Int {
        return (percent.coerceIn(0f, 1f) * 10000).toInt()
    }

    private fun currentVideoRecordState(): ReaderState? {
        val state = readerState ?: return null
        val pos = videoPlayer?.positionMs ?: 0L
        val dur = videoPlayer?.durationMs ?: 0L
        val episodePercent = if (dur > 0L) {
            (pos.toFloat() / dur).coerceIn(0f, 1f)
        } else {
            0f
        }
        return state.copy(
            page = pos.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            scroll = episodePercentToScroll(episodePercent),
        )
    }

    private fun ensureReadingSession(state: ReaderState, percent: Float) {
        if (sessionStartState != null) return
        sessionStartAt = System.currentTimeMillis()
        sessionStartState = state
        sessionStartPercent = percent
    }

    private fun finishReadingSession(
        allowShort: Boolean = false,
        continueFromEnd: Boolean = true,
    ): Job? {
        val manga = currentMangaContent() ?: return null
        if (readingRecordRepository.shouldSkip(manga)) return null
        val startState = sessionStartState ?: currentVideoRecordState() ?: return null
        val endState = currentVideoRecordState() ?: startState
        val startAt = sessionStartAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        val endAt = System.currentTimeMillis()
        val startPercent = sessionStartPercent
        val endPercent = computeVideoSeriesPercent(manga, endState)
        if (continueFromEnd) {
            sessionStartAt = endAt
            sessionStartState = endState
            sessionStartPercent = endPercent
        } else {
            sessionStartAt = 0L
            sessionStartState = null
            sessionStartPercent = 0f
        }
        return lifecycleScope.launch(
            Dispatchers.Default + CoroutineExceptionHandler { _, error ->
                android.util.Log.e("VideoPlayer", "Reading record save failed", error)
            },
        ) {
            readingRecordRepository.recordSession(
                manga = manga,
                startAt = startAt,
                endAt = endAt,
                startState = startState,
                startPercent = startPercent,
                endState = endState,
                endPercent = endPercent,
                allowShort = allowShort,
            )
        }
    }

    private fun recordVideoJumpPoint(
        fromState: ReaderState?,
        toState: ReaderState,
        source: String,
        force: Boolean = false,
    ) {
        val manga = currentMangaContent() ?: return
        val from = fromState ?: return
        if (readingRecordRepository.shouldSkip(manga)) return
        if (!force && from.chapterId == toState.chapterId && kotlin.math.abs(from.page - toState.page) < 5_000) return
        lifecycleScope.launch(Dispatchers.Default) {
            readingRecordRepository.recordJumpPoint(
                manga = manga,
                fromState = from,
                fromPercent = computeVideoSeriesPercent(manga, from),
                toState = toState,
                toPercent = computeVideoSeriesPercent(manga, toState),
                source = source,
            )
        }
    }

    private fun computeVideoSeriesPercent(manga: Content, state: ReaderState): Float {
        val chapters = manga.chapters.orEmpty()
        val episodePercent = (state.scroll / 10000f).coerceIn(0f, 1f)
        if (chapters.isEmpty()) return episodePercent
        val current = chapters.find { it.id == state.chapterId } ?: return episodePercent
        val branchChapters = chapters.filter { it.branch == current.branch }
        if (branchChapters.isEmpty()) return episodePercent
        val index = branchChapters.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        val perChapter = 1f / branchChapters.size
        return (perChapter * index + perChapter * episodePercent).coerceIn(0f, 1f)
    }

    // ReaderNavigationCallback implementation
    override fun onPageSelected(page: ReaderPage): Boolean {
        // Video player doesn't support page-level navigation
        return false
    }

    override fun onChapterSelected(chapter: ContentChapter): Boolean {
        // Handle chapter selection from the shared chapters/pages Compose content.
        val manga = currentMangaContent()
            ?: return false

        invalidateLocalSubtitleStateForNewMedia()
        hideSeekFeedback()

        android.util.Log.d("VideoPlayer", "Chapter selected: ${chapter.title} (id=${chapter.id})")
        cloudstreamPlaybackInstance++
        cloudstreamLinkJob?.cancel()
        cloudstreamLinkJob = null

        // Save current progress before switching
        val previousState = currentVideoRecordState()
        savePlaybackProgress()
        saveHistoryProgressAsync()

        // Find the new chapter's video URL asynchronously
        chapterSelectionJob?.cancel()
        chapterSelectionJob = startup.launchResolution(lifecycleScope) {
            try {
                // However many hosts are tried, the source either played this episode or it did not.
                ContentProbeOperation.run {
                    val repo = mangaRepositoryFactory.create(manga.source)
                    var resolved = false
                    val resetChapterState = {
                        finishReadingSession(allowShort = true, continueFromEnd = false)
                        readerState = ReaderState(chapter.id, 0, 0)
                        recordVideoJumpPoint(previousState, ReaderState(chapter.id, 0, 0), "chapter_list", force = true)
                        chaptersViewModel.setCurrentChapter(chapter)
                        hasSkippedIntro = false
                        hasTriggeredOutro = false
                        hasRestoredProgress = false
                        updateChapterNavButtons()
                    }

                    val localUrl = resolveLocalVideoUrl(manga, ReaderState(chapter.id, 0, 0), chapter.url)
                    if (localUrl != null) {
                        availableVideos = emptyList()
                        currentVideoIndex = 0
                        updateQualityButtonVisibility()
                        currentVideoSource = manga.source
                        updateExternalSubtitleCatalog(emptyList())
                        pendingExternalAudio = emptyList()
                        resetChapterState()
                        prepareAndPlay(localUrl, manga.source, headers = null)
                        updateTitleAndSubtitle()
                        resolved = true
                    }

                    // Try AniyomiAnimeRepository first (most video sources)
                    if (!resolved && repo is AniyomiAnimeRepository) {
                        val videos = runCatchingCancellable {
                            withUserProbe(manga.source) { repo.getVideoListForChapter(chapter) }
                                .filter { it.videoUrl.isNotBlank() }
                        }.getOrNull()

                        if (!videos.isNullOrEmpty()) {
                            videoCatalog = PlaybackVideoCatalog.fromAniyomi(videos, repo.aniyomiSource as? AnimeHttpSource)
                            updateQualityButtonVisibility()
                            currentVideoSource = manga.source
                            currentVideoIndex = initialVideoIndex(videos, manga.id)
                            val selected = videos[currentVideoIndex]
                            val mergedHeaders = mergeHeaders(repo.getRequestHeaders(), headersToMap(selected.headers))
                            updateExternalSubtitleCatalog(
                                selected.toPlaybackSubtitles(
                                    origin = SubtitleOrigin.ANIYOMI_EXTERNAL,
                                    inheritedHeaders = mergedHeaders,
                                ),
                            )
                            pendingExternalAudio = selected.audioTracks

                            resetChapterState()

                            startPlayback(selected.videoUrl, manga.source, mergedHeaders)
                            updateTitleAndSubtitle()
                            resolved = true
                        }
                    }

                    if (!resolved && repo is CloudstreamContentRepository) {
                        resolved = loadAndPlayCloudstreamChapter(
                            repo = repo,
                            chapter = chapter,
                            source = manga.source,
                            onFirstVideo = resetChapterState,
                        )
                        if (resolved) updateTitleAndSubtitle()
                    }

                    // Fallback to getPages for non-Aniyomi sources
                    if (!resolved && repo !is CloudstreamContentRepository) {
                        val pages = withUserProbe(manga.source) { repo.getPages(chapter) }
                        val fallbackVideos = pages.toFallbackVideos(repo)
                        if (fallbackVideos.isNotEmpty()) {
                            availableVideos = fallbackVideos
                            currentVideoIndex = initialVideoIndex(fallbackVideos, manga.id)
                            updateQualityButtonVisibility()
                            currentVideoSource = manga.source
                            val selected = fallbackVideos[currentVideoIndex]
                            val mergedHeaders = mergeHeaders(repo.getRequestHeaders(), headersToMap(selected.headers))
                            updateExternalSubtitleCatalog(
                                selected.toPlaybackSubtitles(
                                    origin = SubtitleOrigin.ANIYOMI_EXTERNAL,
                                    inheritedHeaders = mergedHeaders,
                                ),
                            )
                            pendingExternalAudio = selected.audioTracks

                            resetChapterState()

                            startPlayback(selected.videoUrl, manga.source, mergedHeaders)
                            updateTitleAndSubtitle()
                            resolved = true
                        }
                        val page = pages.firstOrNull()
                        val streamUrl = if (!resolved) page?.let { repo.getPageUrl(it) } else null
                        val streamHeaders = if (!resolved) page?.let { mergeHeaders(repo.getRequestHeaders(), it.headers) } else null

                        if (streamUrl != null) {
                            Log.d(
                                "VideoPlayerActivity",
                                "Selected chapter page chapter=${chapter.id} url=$streamUrl headers=${streamHeaders?.keys} source=${manga.source.name}",
                            )
                            availableVideos = emptyList()
                            currentVideoIndex = 0
                            updateQualityButtonVisibility()
                            currentVideoSource = manga.source

                            resetChapterState()

                            prepareAndPlay(streamUrl, manga.source, streamHeaders)
                            updateTitleAndSubtitle()
                            resolved = true
                        }
                    }

                    if (!resolved) {
                        android.util.Log.w("VideoPlayer", "Failed to resolve stream URL for chapter ${chapter.id}")
                        showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("VideoPlayer", "Error loading chapter", e)
                showPlayerMessage(org.skepsun.kototoro.R.string.error_occurred)
            }
        }

        chapterSelectionJob?.invokeOnCompletion {
            // Refresh after the job finishes so the PiP actions are available again on success or failure.
            playerRoot.post { refreshPipParams() }
        }
        refreshPipParams()

        return true // Indicate we handled the selection
    }

    private fun updateChapterNavButtons() {
        syncComposeControlState()
    }

    private fun navigationChapters(): List<ContentChapter> =
        chaptersViewModel.chapters.value.map { it.chapter }.ifEmpty { currentMangaContent()?.chapters.orEmpty() }

    private fun navigateChapter(offset: Int) {
        val chapters = navigationChapters()
        if (chapters.isEmpty()) return
        val currentId = readerState?.chapterId ?: chapters.first().id
        val currentIndex = chapters.indexOfFirst { it.id == currentId }
        if (currentIndex == -1) return
        val targetIndex = (currentIndex + offset).coerceIn(0, chapters.size - 1)
        if (targetIndex == currentIndex) return
        val targetChapter = chapters[targetIndex]
        onChapterSelected(targetChapter)
    }

    private fun maybeAutoPlayNext(ignoreRatio: Boolean = false) {
        if (!appSettings.videoAutoNextEnabled || autoNextTriggered) return
        val duration = videoPlayer?.durationMs ?: 0L
        val position = videoPlayer?.positionMs ?: 0L
        if (duration <= 0L) {
            android.util.Log.d("VideoPlayer", "AutoNext skipped: duration=0")
            return
        }
        val ratio = position.toDouble() / duration.toDouble()
        if (!ignoreRatio && ratio < 0.98) {
            android.util.Log.d("VideoPlayer", "AutoNext skipped: ratio=$ratio pos=$position dur=$duration")
            return
        }
        val manga = currentMangaContent() ?: return
        val chapters = manga.chapters ?: return
        if (chapters.isEmpty()) return
        val currentId = readerState?.chapterId ?: chapters.first().id
        val currentIndex = chapters.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: return
        if (currentIndex < chapters.lastIndex) {
            android.util.Log.i("VideoPlayerActivity", "AutoNext successfully triggered. Navigating to index ${currentIndex + 1}.")
            autoNextTriggered = true
            navigateChapter(+1)
        }
    }

    override fun onBookmarkSelected(bookmark: Bookmark): Boolean {
        // Video player doesn't support bookmarks
        return false
    }

    private fun showSeekFeedback(posMs: Long, durationMs: Long, seekOffsetMs: Long) {
        seekFeedbackDismissJob?.cancel()
        seekFeedbackDismissJob = null
        val offsetSec = (kotlin.math.abs(seekOffsetMs) / 1000).toInt()
        val delta = if (seekOffsetMs > 0) {
            getString(org.skepsun.kototoro.R.string.video_fast_forward_time, offsetSec.toString())
        } else if (seekOffsetMs < 0) {
            getString(org.skepsun.kototoro.R.string.video_rewind_time, offsetSec.toString())
        } else {
            ""
        }
        // The bubble's shape (jump sentence, padded clock, hour digits taken from the length) is shared with desktop.
        seekFeedbackState = videoSeekFeedbackState(posMs, durationMs, delta)
    }

    private fun resetTimelinePreview() {
        timelinePreviewGeneration++
        timelinePreview.reset()
    }

    private fun hideSeekFeedback() {
        seekFeedbackDismissJob?.cancel()
        seekFeedbackDismissJob = null
        seekFeedbackState = null
    }

    private fun openInExternalPlayer() {
        // The listener is owned by this player, not a remote device or another app.
        if (aniyomiHostedStream != null) {
            showPlayerMessage(R.string.operation_not_supported, SnackbarDuration.Long)
            return
        }
        val url = currentMediaUrl
        if (url.isNullOrBlank()) {
            showPlayerMessage(R.string.no_video_loaded)
            return
        }
        // The proxy only forwards http(s); downloaded files are shared with the other app directly (#1118).
        val uri = Uri.parse(url)
        val playableUri = when (uri.scheme?.lowercase()) {
            "file" -> FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.files", uri.toFile())
            "content" -> uri
            else -> Uri.parse(
                videoLocalCacheProxy.getProxyUrl(url, currentMediaHeaders.orEmpty(), currentVideoSource),
            )
        }
        val title = composeControlState.title
        if (!ExternalPlayerHelper.openInExternalPlayer(this, playableUri, title)) {
            showPlayerMessage(R.string.no_external_player)
        } else {
            closeVideoCompanion()
        }
    }

    private fun showDlnaDeviceSheet() {
        // The listener is owned by this player, not a remote device or another app.
        if (aniyomiHostedStream != null) {
            showPlayerMessage(R.string.operation_not_supported, SnackbarDuration.Long)
            return
        }
        val url = currentMediaUrl
        if (url.isNullOrBlank()) {
            showPlayerMessage(R.string.no_video_loaded)
            return
        }
        if (org.skepsun.kototoro.core.network.LocalNetworkPermissionHelper.needsPermission(this)) {
            dlnaLocalNetworkPermissionLauncher.launch(
                org.skepsun.kototoro.core.network.LocalNetworkPermissionHelper.PERMISSION,
            )
            return
        }
        startDlnaDiscovery()
    }

    private fun startDlnaDiscovery() {
        dlnaDialogState = DlnaDeviceDialogState.Loading
        lifecycleScope.launch {
            val devices = SsdpDiscovery.discover(this@VideoPlayerActivity, contentHttpClient)
            if (dlnaDialogState != null) {
                dlnaDialogState = DlnaDeviceDialogState.Devices(devices)
            }
        }
    }

    private fun castToDlnaDevice(device: DlnaDevice) {
        // The listener is owned by this player, not a remote device or another app.
        if (aniyomiHostedStream != null) {
            showPlayerMessage(R.string.operation_not_supported, SnackbarDuration.Long)
            return
        }
        val url = currentMediaUrl ?: return
        val headers = currentMediaHeaders.orEmpty()
        val positionMs = videoPlayer?.positionMs ?: 0L
        dlnaDialogState = DlnaDeviceDialogState.Casting(device)
        lifecycleScope.launch {
            val lanUrl = videoLocalCacheProxy.getLanProxyUrl(url, headers)
            if (lanUrl == null) {
                showPlayerMessage(R.string.cast_no_wifi)
                dlnaDialogState = null
                return@launch
            }
            val setOk = DlnaController.setAVTransportURI(contentHttpClient, device, lanUrl)
            if (setOk) {
                closeVideoCompanion()
                DlnaController.play(contentHttpClient, device)
                if (positionMs > 5000L) {
                    DlnaController.seek(contentHttpClient, device, positionMs)
                }
                showPlayerMessage(getString(R.string.casting_to, device.name))
                videoPlayer?.pause()
            } else {
                showPlayerMessage(R.string.cast_failed)
            }
            dlnaDialogState = null
        }
    }
}

internal fun isPlayerAdjustmentGestureStartAllowed(
    startY: Float,
    viewHeight: Int,
    topExclusion: Int,
    bottomExclusion: Int,
): Boolean {
    if (viewHeight <= 0) return false
    val top = topExclusion.coerceAtLeast(0)
    val bottom = viewHeight - bottomExclusion.coerceAtLeast(0)
    if (bottom <= top) return false
    return startY >= top && startY <= bottom
}
