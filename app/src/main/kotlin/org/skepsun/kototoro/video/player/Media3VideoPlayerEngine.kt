package org.skepsun.kototoro.video.player

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.VideoDecoderMode
import org.skepsun.kototoro.video.domain.PlaybackSubtitle
import org.skepsun.kototoro.video.domain.SubtitleOrigin
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient

@OptIn(UnstableApi::class)
class Media3VideoPlayerEngine(
    context: Context,
    private val httpClient: OkHttpClient,
    private val cache: Cache,
    decoderMode: VideoDecoderMode,
) : VideoPlayerEngine, Player.Listener, AnalyticsListener {
    private val appContext = context.applicationContext

    private data class TrackTarget(
        val type: Int,
        val group: Tracks.Group,
        val trackIndex: Int,
    )

    private data class PendingSeekDiagnostic(
        val targetPositionMs: Long,
        val originPositionMs: Long,
        val requestedAtMs: Long,
    )

    private val subtitleHttpClient by lazy { httpClient.forSubtitleLoading() }
    private val listeners = CopyOnWriteArraySet<VideoPlayerEngine.Listener>()
    private val handler = Handler(Looper.getMainLooper())
    private val trackSelector = DefaultTrackSelector(context)
    // libass renders ASS/SSA (embedded and external) as an overlay; other formats keep the Media3 text path.
    private val assHandler = AssHandler(AssRenderType.OVERLAY_OPEN_GL)
    private val subtitleParserFactory = AssSubtitleParserFactory(assHandler)
    // Only the default "hardware preferred" mode recovers by itself; the explicit modes keep what the user chose.
    private val decoderFallback = VideoDecoderFallback().takeIf { decoderMode == VideoDecoderMode.HARDWARE_PREFERRED }
    private val renderersFactory = createRenderersFactory(context, decoderMode).withAssSupport(assHandler)
    private val exoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setTrackSelector(trackSelector)
        .setSeekParameters(Media3PlaybackConfig.seekParameters())
        .setLoadControl(Media3PlaybackConfig.loadControl())
        .setLivePlaybackSpeedControl(Media3PlaybackConfig.livePlaybackSpeedControl())
        .build()
        .also(assHandler::init)
    private val trackTargets = LinkedHashMap<String, TrackTarget>()
    private val failedExternalSubtitleIds = CopyOnWriteArraySet<String>()
    private var currentRequest: PlaybackRequest? = null
    private var loopbackDashPreparation: AniyomiLoopbackDashPreparation? = null
    private var lastDuration = C.TIME_UNSET
    private var lastIsPlaying = false
    private var fileLoadedForRequest: String? = null
    private var currentStatus = VideoPlaybackStatus.IDLE
    private var currentError: String? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var volumeBoostEnabled = false
    private var playerView: PlayerView? = null
    private var videoDecoderName: String? = null
    private var droppedVideoFrameCount = 0
    private var pendingSeekDiagnostic: PendingSeekDiagnostic? = null

    private fun createRenderersFactory(context: Context, mode: VideoDecoderMode): RenderersFactory = when (mode) {
        VideoDecoderMode.HARDWARE_ONLY -> DefaultRenderersFactory(context)
        VideoDecoderMode.HARDWARE_PREFERRED -> CloudStreamCompatibleRenderersFactory(context, decoderFallback)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        VideoDecoderMode.SOFTWARE_PREFERRED -> CloudStreamCompatibleRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    }

    private val positionTicker = object : Runnable {
        override fun run() {
            if (currentRequest != null && loopbackDashPreparation?.failureReported != true) {
                val position = positionMs
                listeners.forEach { it.onPositionChanged(position) }
            }
            handler.postDelayed(this, POSITION_TICK_MS)
        }
    }

    init {
        exoPlayer.addListener(this)
        exoPlayer.addAnalyticsListener(this)
        handler.post(positionTicker)
    }

    override val player: Player
        get() = exoPlayer

    override val durationMs: Long
        get() = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it >= 0L } ?: 0L

    override val positionMs: Long
        get() = exoPlayer.currentPosition.coerceAtLeast(0L)

    override val isPlaying: Boolean
        get() = exoPlayer.isPlaying

    override val snapshot: VideoPlaybackSnapshot
        get() = VideoPlaybackSnapshot(
            requestId = currentRequest?.requestId,
            status = currentStatus,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            error = currentError,
        )

    override fun addListener(listener: VideoPlayerEngine.Listener) {
        listeners += listener
    }

    override fun removeListener(listener: VideoPlayerEngine.Listener) {
        listeners -= listener
    }

    override fun attachPlayerView(view: PlayerView) {
        playerView?.takeIf { it !== view }?.player = null
        playerView = view
        view.useController = false
        view.subtitleView?.visibility = View.GONE
        view.player = null
        view.player = exoPlayer
    }

    override fun attachAssSubtitleView(view: SubtitleView) {
        view.withAssSupport(assHandler)
    }

    override fun setVideoSurface(surface: Surface?) {
        if (surface == null) {
            exoPlayer.clearVideoSurface()
        } else {
            exoPlayer.setVideoSurface(surface)
        }
    }

    override fun clearVideoSurface() {
        exoPlayer.clearVideoSurface()
    }

    /** Preview uses only the active, seekable, unprotected primary video. */
    internal fun createScrubFrameSource(): VideoScrubFrameSource? {
        val request = currentRequest ?: return null
        if (exoPlayer.currentMediaItem?.mediaId != request.requestId || !exoPlayer.isCurrentMediaItemSeekable
            || exoPlayer.currentMediaItem?.localConfiguration?.drmConfiguration != null) return null
        val selectedVideo = exoPlayer.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
        if (selectedVideo.isEmpty() || selectedVideo.any { group ->
            (0 until group.length).any { group.isTrackSelected(it) && group.getTrackFormat(it).drmInitData != null }
        }) return null
        return createVideoScrubFrameSource(appContext, request, httpClient)
    }

    override fun load(request: PlaybackRequest) {
        currentRequest = request
        loopbackDashPreparation = null
        currentError = null
        currentStatus = VideoPlaybackStatus.PREPARING
        fileLoadedForRequest = null
        failedExternalSubtitleIds.clear()
        lastDuration = C.TIME_UNSET
        videoDecoderName = null
        droppedVideoFrameCount = 0
        pendingSeekDiagnostic = null
        decoderFallback?.reset()
        listeners.forEach { it.onSubtitleChanged(null) }
        limitVideoHeight(request.maxVideoHeight)
        val mediaSource = createMediaSource(request)
        exoPlayer.setMediaSource(mediaSource, request.startPositionMs.coerceAtLeast(0L))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        Log.d(TAG, "prepare request=${request.requestId} kind=${request.mediaKind} headers=${request.headers.keys}")
    }

    private fun limitVideoHeight(height: Int) {
        val builder = trackSelector.parameters.buildUpon()
        if (height > 0) {
            // A square bound on the 16:9 long side, so portrait videos are limited the same way as landscape ones.
            val longSide = (height * 16 + 8) / 9
            builder.setMaxVideoSize(longSide, longSide)
        } else {
            builder.clearVideoSizeConstraints()
        }
        trackSelector.parameters = builder.build()
    }

    private fun createMediaSource(request: PlaybackRequest): MediaSource {
        val interceptor = request.httpInterceptor
        val aniyomiLoopback = if (request.allowAniyomiLoopbackDashCodecProbe &&
            request.mediaKind == PlaybackMediaKind.DASH && interceptor == null
        ) AniyomiLoopbackDashLocation.parse(request.uri.toString()) else null
        val preparation = aniyomiLoopback?.let { AniyomiLoopbackDashPreparation(request.requestId) }
        loopbackDashPreparation = preparation
        return buildPlaybackMediaSource(
            request = request,
            createSubtitleSource = { track ->
                createSubtitleMediaSource(
                    track = track,
                    headers = mergePlaybackTrackHeaders(
                        primaryHeaders = request.headers,
                        trackHeaders = track.headers,
                        primaryUrl = request.uri.toString(),
                        trackUrl = track.uri?.toString(),
                    ),
                    httpInterceptor = interceptor,
                    requestId = request.requestId,
                )
            },
            createStreamSource = { item, headers ->
                // A merged external-audio child must neither use nor clear the primary's preparation.
                val primaryPreparation = preparation?.takeIf { it.ownsMediaItem(item.mediaId) }
                createStreamMediaSource(item, headers, interceptor, aniyomiLoopback, primaryPreparation)
            },
        )
    }

    private fun createStreamMediaSource(
        item: MediaItem,
        headers: Map<String, String>,
        httpInterceptor: Interceptor? = null,
        aniyomiLoopback: AniyomiLoopbackDashLocation? = null,
        preparation: AniyomiLoopbackDashPreparation? = null,
    ): MediaSource {
        val httpUpstream = OkHttpDataSource.Factory(httpClient.withPlaybackInterceptor(httpInterceptor))
            .setDefaultRequestProperties(headers)
        val defaultUpstream = DefaultDataSource.Factory(appContext, httpUpstream)
        val cachedFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(defaultUpstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val scheme = item.localConfiguration?.uri?.scheme
        val isNetworkUri = scheme.equals("http", true) || scheme.equals("https", true)
        // Plugin video interceptors may rewrite playlists, fetch dynamic keys, or deobfuscate
        // segments per request, so bypass the disk cache to ensure the interceptor always runs.
        val dataSourceFactory: DataSource.Factory = if (isNetworkUri && httpInterceptor == null) {
            cachedFactory
        } else {
            defaultUpstream
        }
        if (aniyomiLoopback != null && preparation != null) {
            return DashMediaSource.Factory(dataSourceFactory)
                .setManifestParser(
                    AniyomiLoopbackDashManifestParser.create(aniyomiLoopback, preparation::markQualifyingManifest),
                )
                .createMediaSource(item)
        }
        val extractorsFactory = DefaultExtractorsFactory()
            .setFragmentedMp4ExtractorFlags(FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX)
            .withAssMkvSupport(subtitleParserFactory, assHandler)
        return DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
            .setLiveTargetOffsetMs(Media3PlaybackConfig.PREFERRED_LIVE_OFFSET_MS)
            .createMediaSource(item)
    }

    private fun createSubtitleDataSourceFactory(
        headers: Map<String, String>,
        httpInterceptor: Interceptor? = null,
        onFailure: (Throwable) -> Unit,
    ): DataSource.Factory {
        val upstream = OkHttpDataSource.Factory(subtitleHttpClient.withPlaybackInterceptor(httpInterceptor))
            .setDefaultRequestProperties(headers.filterUnsafeRequestHeaders())
        val baseFactory = DefaultDataSource.Factory(appContext, upstream)
        return DataSource.Factory {
            FaultTolerantSubtitleDataSource(baseFactory.createDataSource(), onFailure)
        }
    }

    private fun createSubtitleMediaSource(
        track: PlaybackSubtitle,
        headers: Map<String, String>,
        httpInterceptor: Interceptor? = null,
        requestId: String,
    ): MediaSource {
        val configuration = subtitleConfiguration(track)
        val inputFormat = Format.Builder()
            .setId(configuration.id)
            .setSampleMimeType(configuration.mimeType)
            .setLanguage(configuration.language)
            .setLabel(configuration.label)
            .setSelectionFlags(configuration.selectionFlags)
            .setRoleFlags(configuration.roleFlags)
            .build()
        check(subtitleParserFactory.supportsFormat(inputFormat)) {
            "Unsupported external subtitle MIME type: ${configuration.mimeType}"
        }
        val reported = AtomicBoolean(false)
        val reportFailure: (Throwable) -> Unit = { error ->
            if (reported.compareAndSet(false, true)) {
                handleExternalSubtitleFailure(requestId, track, error)
            }
        }
        val extractorsFactory = ExtractorsFactory {
            arrayOf(
                FaultTolerantSubtitleExtractor(
                    delegate = SubtitleExtractor(subtitleParserFactory.create(inputFormat), inputFormat),
                    onFailure = reportFailure,
                ),
            )
        }
        return ProgressiveMediaSource.Factory(
            createSubtitleDataSourceFactory(headers, httpInterceptor, reportFailure),
            extractorsFactory,
        ).createMediaSource(MediaItem.fromUri(configuration.uri))
    }

    private fun handleExternalSubtitleFailure(requestId: String, track: PlaybackSubtitle, error: Throwable) {
        val detail = describeSubtitleLoadError(error)
        Log.w(
            TAG,
            "External subtitle load failed request=$requestId id=${track.id} " +
                "url=${sanitizeUrlForLog(track.uri?.toString())}: $detail",
            error,
        )
        handler.post {
            if (currentRequest?.requestId != requestId) return@post
            failedExternalSubtitleIds += track.id
            listeners.forEach { it.onExternalSubtitleLoadFailed(track.id, detail) }
            listeners.forEach { it.onSubtitleTracksChanged(getSubtitleTracks()) }
        }
    }

    private fun subtitleConfiguration(track: PlaybackSubtitle): MediaItem.SubtitleConfiguration {
        val uri = requireNotNull(track.uri) { "External subtitle ${track.id} has no URI" }
        return MediaItem.SubtitleConfiguration.Builder(uri)
            .setId(track.id)
            .setLanguage(track.languageTag?.takeIf(String::isNotBlank))
            .setLabel(track.label.takeIf(String::isNotBlank))
            .setMimeType(SubtitleMimeTypeResolver.resolve(track.mimeType, uri.toString()))
            .build()
    }

    override fun play() = exoPlayer.play()

    override fun pause() = exoPlayer.pause()

    override fun seekTo(positionMs: Long) {
        val targetPositionMs = positionMs.coerceAtLeast(0L)
        val diagnostic = PendingSeekDiagnostic(
            targetPositionMs = targetPositionMs,
            originPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            requestedAtMs = SystemClock.elapsedRealtime(),
        )
        pendingSeekDiagnostic = diagnostic
        Log.i(TAG, "seek requested ${diagnostic.describe()} ${playbackDiagnosticState()}")
        exoPlayer.seekTo(targetPositionMs)
        handler.postDelayed({ logMissingVideoFrameAfterSeek(diagnostic) }, SEEK_FRAME_DIAGNOSTIC_TIMEOUT_MS)
        listeners.forEach { it.onSeek(targetPositionMs) }
    }

    override fun setRate(speed: Double) {
        exoPlayer.setPlaybackSpeed(speed.toFloat().coerceIn(0.25f, 4f))
    }

    override fun setAspectRatio(type: Int) {
        playerView?.resizeMode = when (type) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            3 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            4 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    override fun setVolume(volume: Double) {
        exoPlayer.volume = (volume / 100.0).toFloat().coerceIn(0f, 1f)
    }

    override fun setVolumeBoost(enabled: Boolean) {
        volumeBoostEnabled = enabled
        applyLoudnessEnhancer()
    }

    private fun applyLoudnessEnhancer() {
        loudnessEnhancer?.release()
        loudnessEnhancer = null
        if (!volumeBoostEnabled || exoPlayer.audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        loudnessEnhancer = runCatching {
            LoudnessEnhancer(exoPlayer.audioSessionId).apply {
                setTargetGain(600)
                enabled = true
            }
        }.onFailure { Log.w(TAG, "Unable to enable volume boost", it) }.getOrNull()
    }

    override fun getSubtitleTracks(): List<VideoPlayerEngine.TrackInfo> = buildTracks(C.TRACK_TYPE_TEXT, "sub")

    override fun getAudioTracks(): List<VideoPlayerEngine.TrackInfo> = buildTracks(C.TRACK_TYPE_AUDIO, "audio")

    private fun buildTracks(trackType: Int, label: String): List<VideoPlayerEngine.TrackInfo> {
        trackTargets.entries.removeAll { it.value.type == trackType }
        val result = mutableListOf<VideoPlayerEngine.TrackInfo>()
        val externalSubtitleIds = currentRequest?.subtitles?.mapTo(HashSet(), PlaybackSubtitle::id).orEmpty()
        exoPlayer.currentTracks.groups.filter { it.type == trackType }.forEachIndexed { groupIndex, group ->
            for (index in 0 until group.length) {
                val format = group.getTrackFormat(index)
                // Separate audio files can use the same container track ID.
                val configuredId = if (trackType == C.TRACK_TYPE_AUDIO) {
                    null
                } else {
                    resolvePlaybackSubtitleTrackId(format.id, externalSubtitleIds)
                }
                val id = configuredId ?: "track:$trackType:${group.mediaTrackGroup.id}:$groupIndex:$index"
                if (trackType == C.TRACK_TYPE_TEXT && id in failedExternalSubtitleIds) continue
                trackTargets[id] = TrackTarget(trackType, group, index)
                result += VideoPlayerEngine.TrackInfo(
                    id = id,
                    type = label,
                    title = format.label,
                    language = format.language,
                    codec = format.codecs ?: format.sampleMimeType,
                    origin = if (trackType == C.TRACK_TYPE_TEXT) {
                        if (id in externalSubtitleIds) {
                            currentRequest?.subtitles?.firstOrNull { it.id == id }?.origin
                        } else {
                            SubtitleOrigin.EMBEDDED
                        }
                    } else {
                        null
                    },
                    isDefault = (format.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0,
                    isSelected = group.isTrackSelected(index),
                )
            }
        }
        return result
    }

    override fun setSubtitleTrack(id: String?) {
        val builder = trackSelector.parameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (id == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val target = trackTargets[id] ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            builder.addOverride(TrackSelectionOverride(target.group.mediaTrackGroup, target.trackIndex))
        }
        trackSelector.parameters = builder.build()
    }

    override fun setAudioTrack(id: String) {
        val target = trackTargets[id] ?: return
        trackSelector.parameters = trackSelector.parameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(target.group.mediaTrackGroup, target.trackIndex))
            .build()
    }

    override fun getPropertyString(name: String): String? {
        val video = exoPlayer.videoFormat
        val audio = exoPlayer.audioFormat
        return when (name) {
            "hwdec-current", "video-decoder" -> videoDecoderName ?: "MediaCodec"
            "vo", "video-out-params/vo" -> "Media3"
            "video-codec" -> video?.codecs ?: video?.sampleMimeType
            "audio-codec-name" -> audio?.codecs ?: audio?.sampleMimeType
            "video-params/w" -> video?.width?.takeIf { it > 0 }?.toString()
            "video-params/h" -> video?.height?.takeIf { it > 0 }?.toString()
            "video-profile" -> video?.let { format ->
                val depth = format.colorInfo?.lumaBitdepth?.takeIf { it > 0 }?.let { "${it}-bit" }
                val bitrate = format.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
                listOfNotNull(format.codecs, depth, bitrate).joinToString(" · ").ifBlank { null }
            }
            "dropped-frames" -> droppedVideoFrameCount.toString()
            "playback-state" -> "$currentStatus (playWhenReady=${exoPlayer.playWhenReady}, " +
                "buffered=${(exoPlayer.bufferedPosition - exoPlayer.currentPosition).coerceAtLeast(0L)}ms)"
            "estimated-vf-fps", "video-params/fps", "container-fps" ->
                video?.frameRate?.takeIf { it > 0f }?.toString()
            else -> null
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (!isCurrentRequestEvent()) return
        val preparation = loopbackDashPreparation
        if (preparation != null && fileLoadedForRequest != currentRequest?.requestId &&
            isMissingLoopbackDashTracks(preparation, playbackState)
        ) {
            // Don't report file-loaded or episode completion for a stream with no A/V.
            if (currentError == null) {
                // Don't mutate ExoPlayer during its state callback. Re-check ownership and tracks.
                handler.post {
                    if (loopbackDashPreparation === preparation && currentError == null &&
                        fileLoadedForRequest != currentRequest?.requestId &&
                        isMissingLoopbackDashTracks(preparation, exoPlayer.playbackState)
                    ) {
                        val message = appContext.getString(R.string.video_loopback_dash_no_playable_tracks)
                        preparation.failureReported = true
                        currentError = message
                        currentStatus = VideoPlaybackStatus.FAILED
                        exoPlayer.pause()
                        // Preserve the item's position, but don't let Play resume a trackless timeline.
                        exoPlayer.stop()
                        listeners.forEach { it.onLoopbackDashPreparationFailed(message) }
                    }
                }
            }
            return
        }
        currentStatus = when (playbackState) {
            Player.STATE_IDLE -> if (currentError == null) VideoPlaybackStatus.IDLE else VideoPlaybackStatus.FAILED
            Player.STATE_BUFFERING -> VideoPlaybackStatus.BUFFERING
            Player.STATE_READY -> VideoPlaybackStatus.READY
            Player.STATE_ENDED -> VideoPlaybackStatus.ENDED
            else -> VideoPlaybackStatus.IDLE
        }
        listeners.forEach { it.onBufferingChanged(currentStatus == VideoPlaybackStatus.BUFFERING) }
        if (playbackState == Player.STATE_READY) {
            val requestId = currentRequest?.requestId
            if (requestId != null && fileLoadedForRequest != requestId) {
                fileLoadedForRequest = requestId
                listeners.forEach { it.onFileLoaded() }
            }
            dispatchDuration()
        }
        if (playbackState == Player.STATE_ENDED) listeners.forEach { it.onPlaybackEnded() }
    }

    private fun isMissingLoopbackDashTracks(preparation: AniyomiLoopbackDashPreparation, playbackState: Int): Boolean {
        val tracks = exoPlayer.currentTracks
        return preparation.hasNoPlayableTracks(
            currentRequest?.requestId,
            exoPlayer.currentMediaItem?.mediaId,
            playbackState,
            tracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
            tracks.isTypeSelected(C.TRACK_TYPE_AUDIO),
        )
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (lastIsPlaying == isPlaying) return
        lastIsPlaying = isPlaying
        listeners.forEach { it.onIsPlayingChanged(isPlaying) }
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
        dispatchDuration()
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (!isCurrentRequestEvent()) return
        listeners.forEach { it.onSubtitleTracksChanged(getSubtitleTracks()) }
    }

    private fun dispatchDuration() {
        val duration = durationMs
        if (duration == lastDuration || duration <= 0L) return
        lastDuration = duration
        listeners.forEach { it.onDurationChanged(duration) }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (!isCurrentRequestEvent()) return
        val classified = Media3PlaybackErrorClassifier.classify(error)
        if (classified.category == Media3PlaybackErrorCategory.DECODER && retryVideoOnSoftwareDecoder(error)) return
        currentError = "${classified.category}: ${error.errorCodeName}: ${error.message.orEmpty()}".trim()
        currentStatus = VideoPlaybackStatus.FAILED
        val httpError = error.findHttpResponseError()
        val httpContext = httpError?.let {
            " httpCode=${it.responseCode} url=${sanitizeUrlForLog(it.dataSpec.uri.toString())}"
        }.orEmpty()
        Log.w(TAG, "Playback failed request=${currentRequest?.requestId}: $currentError$httpContext", error)
        listeners.forEach {
            it.onBufferingChanged(false)
            it.onPlaybackFailed(currentError)
        }
    }

    /**
     * A video decoder failed under the default mode: switch this video to FFmpeg-first once and re-prepare at the
     * same position. Encrypted streams are skipped (software decoders cannot decrypt them).
     */
    private fun retryVideoOnSoftwareDecoder(error: PlaybackException): Boolean {
        val fallback = decoderFallback ?: return false
        val renderer = error as? ExoPlaybackException ?: return false
        val format = renderer.rendererFormat
        if (renderer.type != ExoPlaybackException.TYPE_RENDERER || format == null) return false
        if (!MimeTypes.isVideo(format.sampleMimeType) || format.drmInitData != null) return false
        if (!fallback.switchToSoftware()) return false
        Log.w(TAG, "video decoder failed (${error.errorCodeName}); retrying with software decoders", error)
        exoPlayer.prepare()
        return true
    }

    override fun onCues(cueGroup: CueGroup) {
        if (!isCurrentRequestEvent()) return
        val text = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n").takeIf(String::isNotBlank)
        listeners.forEach { it.onSubtitleChanged(text) }
    }

    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
        val aspect = if (videoSize.width > 0 && videoSize.height > 0) {
            videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
        } else {
            0f
        }
        listeners.forEach { it.onVideoAspectChanged(aspect) }
    }

    override fun onRenderedFirstFrame() {
        if (!isCurrentRequestEvent()) return
        pendingSeekDiagnostic?.let { diagnostic ->
            val elapsedMs = SystemClock.elapsedRealtime() - diagnostic.requestedAtMs
            Log.i(
                TAG,
                "first video frame after seek elapsedMs=$elapsedMs " +
                    "${diagnostic.describe()} ${playbackDiagnosticState()}",
            )
            pendingSeekDiagnostic = null
        }
        listeners.forEach { it.onRenderedFirstFrame() }
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
    ) {
        if (!isCurrentRequestEvent()) return
        Log.i(
            TAG,
            "video format mime=${format.sampleMimeType} codecs=${format.codecs} " +
                "size=${format.width}x${format.height} fps=${format.frameRate} " +
                "decoderReuse=${decoderReuseEvaluation?.result}",
        )
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        videoDecoderName = decoderName
        Log.i(TAG, "video decoder initialized name=$decoderName durationMs=$initializationDurationMs")
    }

    override fun onDroppedVideoFrames(
        eventTime: AnalyticsListener.EventTime,
        droppedFrames: Int,
        elapsedMs: Long,
    ) {
        if (!isCurrentRequestEvent() || droppedFrames <= 0) return
        droppedVideoFrameCount += droppedFrames
        Log.w(
            TAG,
            "video frames dropped count=$droppedFrames total=$droppedVideoFrameCount windowMs=$elapsedMs " +
                playbackDiagnosticState(),
        )
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        applyLoudnessEnhancer()
    }

    override fun release() {
        handler.removeCallbacks(positionTicker)
        loopbackDashPreparation = null
        pendingSeekDiagnostic = null
        loudnessEnhancer?.release()
        loudnessEnhancer = null
        playerView?.player = null
        playerView = null
        exoPlayer.removeListener(this)
        exoPlayer.removeAnalyticsListener(this)
        exoPlayer.release()
        listeners.clear()
    }

    private fun isCurrentRequestEvent(): Boolean {
        val expected = currentRequest?.requestId ?: return false
        return exoPlayer.currentMediaItem?.mediaId == expected
    }

    private fun logMissingVideoFrameAfterSeek(diagnostic: PendingSeekDiagnostic) {
        if (pendingSeekDiagnostic !== diagnostic || !isCurrentRequestEvent()) return
        val elapsedMs = SystemClock.elapsedRealtime() - diagnostic.requestedAtMs
        Log.w(
            TAG,
            "no video frame after seek elapsedMs=$elapsedMs ${diagnostic.describe()} ${playbackDiagnosticState()}",
        )
    }

    private fun PendingSeekDiagnostic.describe(): String =
        "originMs=$originPositionMs targetMs=$targetPositionMs"

    private fun playbackDiagnosticState(): String =
        "request=${currentRequest?.requestId} state=${playbackStateLabel(exoPlayer.playbackState)} " +
            "isPlaying=${exoPlayer.isPlaying} playWhenReady=${exoPlayer.playWhenReady} " +
            "positionMs=${exoPlayer.currentPosition} bufferedMs=${exoPlayer.bufferedPosition} " +
            "decoder=${videoDecoderName ?: "unknown"} droppedFrames=$droppedVideoFrameCount"

    private fun playbackStateLabel(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> state.toString()
    }

    private companion object {
        const val TAG = "Media3Player"
        const val POSITION_TICK_MS = 250L
        const val SEEK_FRAME_DIAGNOSTIC_TIMEOUT_MS = 2_500L
    }
}

@OptIn(UnstableApi::class)
internal fun buildPlaybackMediaSource(
    request: PlaybackRequest,
    createSubtitleSource: (PlaybackSubtitle) -> MediaSource,
    createStreamSource: (MediaItem, Map<String, String>) -> MediaSource,
): MediaSource {
    val primaryItem = MediaItem.Builder()
        .setMediaId(request.requestId)
        .setUri(request.uri)
        .setMimeType(request.mediaKind.mimeType())
        .build()
    val primary = createStreamSource(primaryItem, request.headers.filterUnsafeRequestHeaders())
    if (request.subtitles.isEmpty() && request.externalAudio.isEmpty()) return primary

    val subtitles = request.subtitles.map(createSubtitleSource)
    val audio = request.externalAudio.mapIndexed { index, track ->
        val item = MediaItem.Builder()
            .setMediaId("${request.requestId}:audio:$index")
            .setUri(track.url)
            .build()
        // Aniyomi tracks lack their own headers. Cloudstream supplies a separate header map per track.
        createStreamSource(item, (track.headers ?: request.headers).filterUnsafeRequestHeaders())
    }
    return MergingMediaSource(*(listOf(primary) + subtitles + audio).toTypedArray())
}

private fun PlaybackMediaKind.mimeType(): String? = when (this) {
    PlaybackMediaKind.HLS -> MimeTypes.APPLICATION_M3U8
    PlaybackMediaKind.DASH -> MimeTypes.APPLICATION_MPD
    PlaybackMediaKind.PROGRESSIVE,
    PlaybackMediaKind.AUTO,
    PlaybackMediaKind.TORRENT,
    -> null
}

internal fun OkHttpClient.withPlaybackInterceptor(interceptor: Interceptor?): OkHttpClient =
    if (interceptor == null) {
        this
    } else {
        newBuilder()
            .addInterceptor(interceptor)
            .build()
    }

/**
 * Playback waits for every merged subtitle source to open, so subtitle requests get much shorter
 * timeouts than the video. The separate [Dispatcher] keeps hanging subtitle calls from queueing
 * behind each other (queue time is not covered by any timeout) or occupying the video's slots.
 */
internal fun OkHttpClient.forSubtitleLoading(
    connectTimeoutMs: Long = SUBTITLE_CONNECT_TIMEOUT_MS,
    readTimeoutMs: Long = SUBTITLE_READ_TIMEOUT_MS,
    callTimeoutMs: Long = SUBTITLE_CALL_TIMEOUT_MS,
): OkHttpClient = newBuilder()
    .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
    .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
    .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
    .dispatcher(
        Dispatcher().apply {
            maxRequests = SUBTITLE_MAX_CONCURRENT_REQUESTS
            maxRequestsPerHost = SUBTITLE_MAX_CONCURRENT_REQUESTS
        },
    )
    .build()

private const val SUBTITLE_CONNECT_TIMEOUT_MS = 5_000L
private const val SUBTITLE_READ_TIMEOUT_MS = 6_000L
private const val SUBTITLE_CALL_TIMEOUT_MS = 20_000L
private const val SUBTITLE_MAX_CONCURRENT_REQUESTS = 32

internal fun mergePlaybackTrackHeaders(
    primaryHeaders: Map<String, String>,
    trackHeaders: Map<String, String>?,
    primaryUrl: String? = null,
    trackUrl: String? = null,
): Map<String, String> {
    val inheritCredentials = isSameHost(primaryUrl, trackUrl)
    val safePrimary = primaryHeaders.filterUnsafeRequestHeaders().filterKeys { key ->
        inheritCredentials || !isCredentialRequestHeader(key)
    }
    if (trackHeaders.isNullOrEmpty()) return safePrimary
    val merged = LinkedHashMap<String, String>(safePrimary)
    trackHeaders.filterUnsafeRequestHeaders().forEach { (key, value) ->
        merged.keys.removeAll { it.equals(key, ignoreCase = true) }
        merged[key] = value
    }
    return merged
}

private fun isCredentialRequestHeader(key: String): Boolean =
    key.equals("Cookie", ignoreCase = true) ||
        key.equals("Authorization", ignoreCase = true) ||
        key.equals("Proxy-Authorization", ignoreCase = true)

private fun isSameHost(firstUrl: String?, secondUrl: String?): Boolean {
    val firstHost = extractHost(firstUrl) ?: return false
    val secondHost = extractHost(secondUrl) ?: return false
    return firstHost.equals(secondHost, ignoreCase = true)
}

private fun extractHost(rawUrl: String?): String? {
    if (rawUrl.isNullOrBlank()) return null
    return runCatching { URI(rawUrl).host?.takeIf(String::isNotBlank) }.getOrNull()
}

internal fun resolvePlaybackSubtitleTrackId(
    rawFormatId: String?,
    externalSubtitleIds: Set<String>,
): String? {
    val configured = rawFormatId?.takeIf(String::isNotBlank) ?: return null
    if (configured in externalSubtitleIds) return configured
    // MergingMediaSource prefixes child track IDs with "<childIndex>:" (e.g. "2:subtitle:<uuid>").
    val stripped = configured.substringAfter(':', missingDelimiterValue = "")
    if (stripped.isNotEmpty() && stripped in externalSubtitleIds) return stripped
    return configured
}

internal fun sanitizeUrlForLog(rawUrl: String?): String {
    if (rawUrl.isNullOrBlank()) return "<empty>"
    return rawUrl.substringBefore('?').substringBefore('#')
}

@OptIn(UnstableApi::class)
private fun Throwable.findHttpResponseError(): HttpDataSource.InvalidResponseCodeException? {
    var cursor: Throwable? = this
    var depth = 0
    while (cursor != null && depth++ < 8) {
        if (cursor is HttpDataSource.InvalidResponseCodeException) return cursor
        cursor = cursor.cause
    }
    return null
}

@OptIn(UnstableApi::class)
private fun describeSubtitleLoadError(error: Throwable): String {
    val httpError = error.findHttpResponseError()
    return if (httpError != null) {
        "HTTP ${httpError.responseCode}"
    } else {
        error.message?.takeIf(String::isNotBlank) ?: error::class.simpleName.orEmpty()
    }
}

/**
 * Wraps an external subtitle [DataSource] so network/HTTP errors on one subtitle track resolve
 * cleanly to an empty stream instead of failing the entire [MergingMediaSource], while preserving
 * load cancellation ([InterruptedIOException] / thread interruption) and bounded transient retries.
 * A retry is only started within [retryWindowMs] of the first attempt: quick failures are retried,
 * while an unresponsive server costs a single timeout.
 */
@OptIn(UnstableApi::class)
internal class FaultTolerantSubtitleDataSource(
    private val delegate: DataSource,
    private val onFailure: (Throwable) -> Unit,
    private val maxTransientRetries: Int = DEFAULT_SUBTITLE_TRANSIENT_RETRIES,
    private val retryDelayMs: Long = DEFAULT_SUBTITLE_RETRY_DELAY_MS,
    private val retryWindowMs: Long = DEFAULT_SUBTITLE_RETRY_WINDOW_MS,
) : DataSource {
    private var failed = false
    private var lastUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        failed = false
        lastUri = dataSpec.uri
        val startedAtNs = System.nanoTime()
        for (attempt in 0..maxTransientRetries) {
            try {
                return delegate.open(dataSpec)
            } catch (error: IOException) {
                runCatching { delegate.close() }
                if (error.isSubtitleLoadCancellation()) throw error
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNs)
                if (attempt < maxTransientRetries && elapsedMs < retryWindowMs && error.isRetryableSubtitleError()) {
                    if (retryDelayMs > 0L) {
                        try {
                            Thread.sleep(retryDelayMs)
                        } catch (interrupted: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw InterruptedIOException("Subtitle retry interrupted").apply {
                                initCause(interrupted)
                            }
                        }
                    }
                    continue
                }
                failed = true
                onFailure(error)
                return 0L
            }
        }
        return 0L
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (failed) return C.RESULT_END_OF_INPUT
        return try {
            delegate.read(buffer, offset, length)
        } catch (error: IOException) {
            if (error.isSubtitleLoadCancellation()) throw error
            failed = true
            onFailure(error)
            C.RESULT_END_OF_INPUT
        }
    }

    override fun getUri(): Uri? = delegate.uri ?: lastUri

    override fun close() {
        runCatching { delegate.close() }
    }

    private companion object {
        const val DEFAULT_SUBTITLE_TRANSIENT_RETRIES = 2
        const val DEFAULT_SUBTITLE_RETRY_DELAY_MS = 200L
        const val DEFAULT_SUBTITLE_RETRY_WINDOW_MS = 3_000L
    }
}

/**
 * Media3's OkHttpDataSource wraps every failure, and an interrupt during open() clears the thread's
 * interrupt flag, so the cause chain has to be searched. Socket and OkHttp/Okio deadline timeouts
 * are also [InterruptedIOException]s but are ordinary failures.
 */
private fun IOException.isSubtitleLoadCancellation(): Boolean {
    if (Thread.currentThread().isInterrupted) return true
    val interrupted = generateSequence<Throwable>(this) { it.cause }
        .take(8)
        .firstOrNull { it is InterruptedIOException }
        ?: return false
    return interrupted !is SocketTimeoutException &&
        interrupted.message != "timeout" &&
        interrupted.message != "deadline reached"
}

@OptIn(UnstableApi::class)
private fun IOException.isRetryableSubtitleError(): Boolean {
    val httpError = findHttpResponseError() ?: return true
    return httpError.responseCode !in 400..499
}

/**
 * Wraps [SubtitleExtractor] so malformed or empty-after-error external subtitle payloads finish
 * cleanly as an empty track instead of failing the parent [MergingMediaSource].
 */
@OptIn(UnstableApi::class)
internal class FaultTolerantSubtitleExtractor(
    private val delegate: Extractor,
    private val onFailure: (Throwable) -> Unit,
) : Extractor {
    private var initSucceeded = false
    private var failed = false

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        try {
            delegate.init(output)
            initSucceeded = true
        } catch (error: Throwable) {
            if (error is InterruptedException) throw error
            failed = true
            onFailure(error)
            output.seekMap(SeekMap.Unseekable(C.TIME_UNSET))
            output.endTracks()
        }
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (failed) return Extractor.RESULT_END_OF_INPUT
        return try {
            delegate.read(input, seekPosition)
        } catch (error: Throwable) {
            if (error is InterruptedException) throw error
            if (error is IOException && error.isSubtitleLoadCancellation()) throw error
            failed = true
            onFailure(error)
            Extractor.RESULT_END_OF_INPUT
        }
    }

    override fun seek(position: Long, timeUs: Long) {
        if (!failed && initSucceeded) delegate.seek(position, timeUs)
    }

    override fun release() {
        delegate.release()
    }
}

private fun Map<String, String>.filterUnsafeRequestHeaders(): Map<String, String> = filterKeys { key ->
    !key.equals("Host", true) &&
        !key.equals("Connection", true) &&
        !key.equals("Content-Length", true)
}
