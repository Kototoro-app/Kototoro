package org.skepsun.kototoro.main.ui

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.core.exceptions.EmptyHistoryException
import org.skepsun.kototoro.core.exceptions.ResumeUnavailableException
import org.skepsun.kototoro.core.background.BackgroundArtwork
import org.skepsun.kototoro.core.background.BackgroundArtworkRepository
import org.skepsun.kototoro.core.github.AppUpdateRepository
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.model.looksLikeVideoUrl
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.main.domain.ReadingResumeAvailability
import org.skepsun.kototoro.main.domain.ReadingResumeEnabledUseCase
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.tracker.domain.TrackingRepository
import javax.inject.Inject

data class MainReaderRequest(
    val content: Content,
    val state: ReaderState?,
    val localVideoUrl: String? = null,
)

@HiltViewModel
class MainViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val backgroundArtworkRepository: BackgroundArtworkRepository,
    private val appUpdateRepository: AppUpdateRepository,
    trackingRepository: TrackingRepository,
    private val settings: AppSettings,
    readingResumeEnabledUseCase: ReadingResumeEnabledUseCase,
    private val resumeAvailability: ReadingResumeAvailability,
    private val sourcesRepository: ContentSourcesRepository,
    private val contentDataRepository: ContentDataRepository,
) : BaseViewModel() {

    val onOpenReader = MutableEventFlow<MainReaderRequest>()
    val onFirstStart = MutableEventFlow<Unit>()

    private val _topBarHeightPx = MutableStateFlow(0)
    val topBarHeightPx = _topBarHeightPx.asStateFlow()

    private val _bottomNavHeightPx = MutableStateFlow(0)
    val bottomNavHeightPx = _bottomNavHeightPx.asStateFlow()

    private val _topContentInsetPx = MutableStateFlow(0)
    val topContentInsetPx = _topContentInsetPx.asStateFlow()

    private val _bottomContentInsetPx = MutableStateFlow(0)
    val bottomContentInsetPx = _bottomContentInsetPx.asStateFlow()

    fun setTopBarHeightPx(height: Int) {
        _topBarHeightPx.value = height
    }

    fun setBottomNavHeightPx(height: Int) {
        _bottomNavHeightPx.value = height
    }

    fun setContentInsetsPx(top: Int, bottom: Int) {
        _topContentInsetPx.value = top
        _bottomContentInsetPx.value = bottom
    }

    val isResumeEnabled = readingResumeEnabledUseCase()
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5000), false)

    val lastReadContent = settings.observeAsFlow(
        AppSettings.KEY_HISTORY_EXCLUDE_NSFW,
    ) { isHistoryExcludeNsfw }
        .flatMapLatest { excludeNsfw ->
            historyRepository.observeLast(excludeNsfw = excludeNsfw)
        }
        .withErrorHandling()
        .stateIn(
            scope = viewModelScope + Dispatchers.Default,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null,
        )

    val backgroundArtwork = backgroundArtworkRepository.observe()
        .catch { emit(BackgroundArtwork()) }
        .stateIn(
            scope = viewModelScope + Dispatchers.Default,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = BackgroundArtwork(),
        )

    val appUpdate = appUpdateRepository.observeAvailableUpdate()

    val feedCounter = trackingRepository.observeUnreadUpdatesCount()
        .withErrorHandling()
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, 0)

    val isBottomNavPinned = flowOf(true).flowOn(Dispatchers.Default)

    val isNavFloating = settings.observeAsFlow(
        AppSettings.KEY_NAV_FLOATING,
    ) {
        isNavFloating
    }.flowOn(Dispatchers.Default)

    val navHeight = settings.observe(
        AppSettings.KEY_NAV_HEIGHT,
        AppSettings.KEY_NAV_FLOATING_HEIGHT,
        AppSettings.KEY_NAV_FLOATING,
    ).map {
        val floating = settings.isNavFloating
        if (floating) {
            settings.navFloatingHeight
        } else {
            settings.navHeight
        }
    }.flowOn(Dispatchers.Default)

    val isIncognitoModeEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_INCOGNITO_MODE,
        valueProducer = { isIncognitoModeEnabled },
    )

    init {
        launchJob {
            appUpdateRepository.fetchUpdate()
        }
        launchJob(Dispatchers.Default) {
            if (sourcesRepository.isSetupRequired()) {
                onFirstStart.call(Unit)
            }
        }
    }

    fun openLastReader(): Job {
        return launchLoadingJob(Dispatchers.Default) {
            val rawContent = historyRepository.getLastOrNull(
                excludeNsfw = settings.isHistoryExcludeNsfw,
            ) ?: throw EmptyHistoryException()
            val history = historyRepository.getOne(rawContent)
            val destination = resumeAvailability.resolve(rawContent, history)
                ?: throw ResumeUnavailableException()
            val resolvedBase = rawContent
            val content = if (
                resolvedBase.isLocal && resolvedBase.looksLikeLocalVideoContent() &&
                resolvedBase.source.getContentType() != org.skepsun.kototoro.parsers.model.ContentType.VIDEO
            ) {
                resolvedBase.copy(
                    source = LocalVideoSource,
                    chapters = resolvedBase.chapters?.map { chapter ->
                        if (
                            chapter.source.getContentType() ==
                            org.skepsun.kototoro.parsers.model.ContentType.MANGA &&
                            chapter.url.looksLikeVideoUrl()
                        ) {
                            chapter.copy(source = LocalVideoSource)
                        } else {
                            chapter
                        }
                    },
                )
            } else {
                resolvedBase
            }
            onOpenReader.call(
                MainReaderRequest(
                    content = content,
                    state = destination.state,
                    localVideoUrl = destination.localVideoUrl,
                ),
            )
        }
    }

    fun setIncognitoMode(isEnabled: Boolean) {
        settings.isIncognitoModeEnabled = isEnabled
    }
}
