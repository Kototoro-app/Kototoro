package org.skepsun.kototoro.space.ui

import androidx.lifecycle.viewModelScope
import dagger.Reusable
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.core.exceptions.ResumeUnavailableException
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.model.looksLikeVideoUrl
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.main.domain.ReadingResumeAvailability
import org.skepsun.kototoro.main.domain.ResumeDestination
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.space.domain.SpaceCatalogRepository
import org.skepsun.kototoro.space.domain.SpaceFeatureFlagsRepository
import org.skepsun.kototoro.space.domain.SpaceKind
import org.skepsun.kototoro.space.domain.SpaceRepository
import javax.inject.Inject

data class SpaceResumeItem(
    val spaceId: SpaceId,
    val title: String,
    val content: Content,
    val canResume: Boolean,
)

data class SpaceResumeUiState(
    val items: Map<SpaceId, SpaceResumeItem> = emptyMap(),
)

data class SpaceResumeRequest(
    val content: Content,
    val contentType: ContentType?,
    val state: ReaderState?,
    val localVideoUrl: String? = null,
)

@Reusable
class SpaceResumeStateSource @Inject constructor(
    private val historyRepository: HistoryRepository,
    catalogRepository: SpaceCatalogRepository,
    featureFlagsRepository: SpaceFeatureFlagsRepository,
    private val resumeAvailability: ReadingResumeAvailability,
    private val settings: AppSettings,
) {
    private val activeContexts = combine(
        catalogRepository.spaces,
        featureFlagsRepository.flags,
    ) { contexts, flags ->
        contexts.takeIf { flags.effectiveSwitcherEnabled }.orEmpty()
    }

    fun observe() = combine(
        activeContexts,
        settings.observeAsFlow(AppSettings.KEY_HISTORY_EXCLUDE_NSFW) { isHistoryExcludeNsfw },
    ) { contexts, excludeNsfw ->
        contexts to excludeNsfw
    }.flatMapLatest { (contexts, excludeNsfw) ->
        if (contexts.isEmpty()) {
            flowOf(SpaceResumeUiState())
        } else {
            combine(contexts.map { context ->
                historyRepository.observeLast(
                    spaceId = context.id,
                    excludeNsfw = excludeNsfw,
                ).flatMapLatest { content ->
                    if (content == null) {
                        flowOf(null)
                    } else {
                        resumeAvailability.observe(content).map { canResume ->
                            SpaceResumeItem(context.id, content.title, content, canResume)
                        }
                    }
                }
            }) { entries ->
                SpaceResumeUiState(entries.filterNotNull().associateBy(SpaceResumeItem::spaceId))
            }
        }
    }.distinctUntilChanged()

    suspend fun resolve(content: Content, history: ContentHistory?): ResumeDestination? =
        resumeAvailability.resolve(content, history)
}

@HiltViewModel
class SpaceResumeViewModel @Inject constructor(
    private val stateSource: SpaceResumeStateSource,
    private val spaceRepository: SpaceRepository,
    private val catalogRepository: SpaceCatalogRepository,
    private val historyRepository: HistoryRepository,
) : BaseViewModel() {

    val onOpenReader = MutableEventFlow<SpaceResumeRequest>()

    val uiState = stateSource.observe().stateIn(
        scope = viewModelScope + Dispatchers.Default,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SpaceResumeUiState(),
    )

    fun resume(spaceId: SpaceId): Job {
        return launchLoadingJob(Dispatchers.Default) {
            val item = uiState.value.items[spaceId]?.takeIf(SpaceResumeItem::canResume)
                ?: withTimeoutOrNull(2_000L) {
                    uiState.map { state ->
                        state.items[spaceId]?.takeIf(SpaceResumeItem::canResume)
                    }.first { it != null }
                }
                ?: return@launchLoadingJob
            val history = historyRepository.getOne(item.content)
            val destination = stateSource.resolve(item.content, history)
                ?: throw ResumeUnavailableException()
            spaceRepository.activate(spaceId)
            onOpenReader.call(
                SpaceResumeRequest(
                    content = item.content.normalizeLocalVideoSource(),
                    contentType = catalogRepository.find(spaceId)?.kind?.toContentType(),
                    state = destination.state,
                    localVideoUrl = destination.localVideoUrl,
                ),
            )
        }
    }

    private fun Content.normalizeLocalVideoSource(): Content {
        if (!isLocal || !looksLikeLocalVideoContent() || source.getContentType() == ContentType.VIDEO) return this
        return copy(
            source = LocalVideoSource,
            chapters = chapters?.map { chapter ->
                if (chapter.source.getContentType() == ContentType.MANGA && chapter.url.looksLikeVideoUrl()) {
                    chapter.copy(source = LocalVideoSource)
                } else {
                    chapter
                }
            },
        )
    }
}

private fun SpaceKind.toContentType(): ContentType? = when (this) {
    SpaceKind.MANGA -> ContentType.MANGA
    SpaceKind.NOVEL -> ContentType.NOVEL
    SpaceKind.ANIME -> ContentType.VIDEO
    SpaceKind.ALL -> null
}
