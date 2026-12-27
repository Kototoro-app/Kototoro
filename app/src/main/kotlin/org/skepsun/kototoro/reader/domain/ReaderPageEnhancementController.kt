package org.skepsun.kototoro.reader.domain

import android.net.Uri
import android.util.Log
import androidx.collection.LongSparseArray
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.reader.translate.data.TWO_STAGE_PIPELINE_ID
import org.skepsun.kototoro.reader.translate.data.resolveEffectiveTranslationBackend
import org.skepsun.kototoro.reader.translate.domain.ReaderPageTranslationProcessor
import org.skepsun.kototoro.reader.translate.domain.ReviewFrame
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentDecision
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentPolicy
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentRequest
import org.skepsun.kototoro.reader.translate.domain.evaluateRemoteTranslationConsent
import org.skepsun.kototoro.reader.translate.domain.readerRenderSignature
import org.skepsun.kototoro.reader.translate.domain.resolveAutomaticReaderOcrLanguage
import org.skepsun.kototoro.reader.translate.domain.resolveReaderOcrLanguage
import javax.inject.Inject

@ActivityRetainedScoped
class ReaderPageEnhancementController @Inject constructor(
    private val settings: AppSettings,
    private val translationProcessor: ReaderPageTranslationProcessor,
) {

    private val translationUpdates = MutableSharedFlow<Long>(extraBufferCapacity = 64)
    private val translationStatusUpdates = MutableSharedFlow<TranslationLayerStateEvent>(extraBufferCapacity = 128)
    private val translationStateSnapshot = MutableStateFlow(TranslationLayerStateSnapshot())
    // Global monotonic sequence so invalidating a page and re-rendering it later never rolls back versions or causes ABA.
    private var reloadVersionSeq = 0L
    private val remoteConsentRequiredUpdates = MutableSharedFlow<RemoteTranslationConsentRequest>(extraBufferCapacity = 16)
    private val translationLock = Any()
    private val translationJobs = LongSparseArray<Job>()
    @Volatile
    private var translatedLanguage: String? = null
    @Volatile
    private var sourceLanguage: String? = null
    @Volatile
    private var branch: String? = null
    @Volatile
    private var bookKey: String? = null

    /**
     * Resolved once per context: matching the branch name against every language takes tens of milliseconds, and
     * [currentWorkSignature] needs the result for each page load, on the main thread or under the loader's locks.
     */
    @Volatile
    private var autoRecognizerLanguage: String? = null

    fun setTranslationLanguageContext(
        translatedLanguage: String?,
        sourceLanguage: String?,
        branch: String?,
        bookKey: String? = this.bookKey,
    ) {
        this.translatedLanguage = translatedLanguage
        this.sourceLanguage = sourceLanguage
        this.branch = branch
        this.bookKey = bookKey
        autoRecognizerLanguage = resolveAutomaticReaderOcrLanguage(
            translatedLanguage = translatedLanguage,
            sourceLanguage = sourceLanguage,
            branch = branch,
        )
    }

    data class PreparedPage(
        val displayUri: Uri,
        val translationSourceUri: Uri,
        val state: TranslationLayerState,
        val shouldScheduleTranslation: Boolean,
    )

    fun currentWorkSignature(): String {
        val backend = settings.resolveEffectiveTranslationBackend()
        val ocrLanguage = resolveReaderOcrLanguage(settings.readerTranslationSourceLanguage, autoRecognizerLanguage)
        return buildString {
            append(settings.isReaderTranslationEnabled)
            append('|')
            append(settings.readerTranslationSourceLanguage)
            append('|')
            append(settings.readerTranslationTargetLanguage)
            append('|')
            append(settings.readerRenderSignature)
            append('|')
            append(settings.readerTranslationOcrEngine.name)
            append('|')
            append(TWO_STAGE_PIPELINE_ID)
            append('|')
            append("page_det_rec")
            append('|')
            append(backend.modeName)
            append('|')
            append(backend.apiProviderPreset)
            append('|')
            append(backend.apiEndpoint)
            append('|')
            append(backend.apiModel)
            append('|')
            append(settings.remoteTranslationConsentedEndpoints.sorted().joinToString(","))
            append('|')
            append(backend.onnxModelId)
            append('|')
            append(settings.readerTranslationRecModelId(ocrLanguage))
            append('|')
            append(settings.readerTranslationDetModelId(ocrLanguage))
            append('|')
            append(translatedLanguage.orEmpty())
            append('|')
            append(sourceLanguage.orEmpty())
            append('|')
            append(branch.orEmpty())
            append('|')
            append(bookKey.orEmpty())
            append('|')
            append(settings.readerTranslationOcrDetectionMaxSide)
            append('|')
            append(settings.readerTranslationOcrDetectionThreshold)
            append('|')
            append(settings.readerTranslationOcrMinBoxSize)
            append('|')
            append(settings.readerTranslationOcrRecognitionThreshold)
            append('|')
            append(settings.readerTranslationOcrRecognitionMaxWidth)
            append('|')
            append(settings.readerTranslationOcrRecognitionBatchSize)
            append('|')
            append(settings.readerTranslationPaddleRecModelUrl)
            append('|')
            append(settings.readerTranslationPaddleRecModelVersion)
            append('|')
            append(settings.readerTranslationPaddleRecModelSha256)
        }
    }

    fun observeTranslationUpdates(): Flow<Long> = translationUpdates

    /** Authoritative conflated per-page translation state; never drops IDLE transitions under backpressure. */
    fun observeTranslationStateSnapshot(): StateFlow<TranslationLayerStateSnapshot> = translationStateSnapshot.asStateFlow()

    /** Legacy event stream kept for lightweight observers; authoritative UI consumers should use [observeTranslationStateSnapshot]. */
    fun observeTranslationStatusUpdates(): Flow<TranslationLayerStateEvent> = translationStatusUpdates

    fun observeRemoteTranslationConsentRequired(): Flow<RemoteTranslationConsentRequest> = remoteConsentRequiredUpdates

    fun observeTranslationDebugLogUpdates(): Flow<Long> = translationProcessor.observeDebugLogUpdates()

    fun getTranslationDebugLog(pageId: Long): String = translationProcessor.getPageDebugLog(pageId)

    internal suspend fun editableBubbleTexts(pageId: Long): List<String> = translationProcessor.editableBubbleTexts(pageId)

    internal suspend fun openNameReview(page: ContentPage, key: String, frame: ReviewFrame, focused: () -> Boolean) =
        translationProcessor.openNameReview(page, key, autoRecognizerLanguage, frame) {
            bookKey == key && focused()
        }

    internal suspend fun retranslateBubble(pageId: Long, index: Int, expectedText: String, originalText: String): Boolean {
        val decision = evaluateMangaConsent()
        if (decision is RemoteTranslationConsentDecision.RequiresConsent) {
            remoteConsentRequiredUpdates.tryEmit(decision.request)
            return false
        }
        return translationProcessor.retranslateBubble(pageId, index, expectedText, originalText, bookKey = bookKey)
    }

    suspend fun resolveDisplayVariant(
        page: ContentPage,
        currentUri: Uri,
        showTranslated: Boolean,
    ): Uri? {
        return if (showTranslated) {
            translationProcessor.peekRendered(page, currentUri, autoRecognizerLanguage, bookKey = bookKey)
        } else {
            translationProcessor.peekSourceOfRendered(currentUri) ?: currentUri
        }
    }

    /** @see ReaderPageTranslationProcessor.redrawOnUpscaledPage */
    suspend fun redrawOnUpscaledPage(
        page: ContentPage,
        preparedPage: PreparedPage,
        background: suspend () -> Uri?,
    ): Uri? = translationProcessor.redrawOnUpscaledPage(
        pageId = page.id,
        renderedUri = preparedPage.displayUri,
        sourceUri = preparedPage.translationSourceUri,
        background = background,
    )

    suspend fun preparePage(
        page: ContentPage,
        sourceUri: Uri,
        convertZipBitmap: suspend (Uri) -> Uri,
    ): PreparedPage {
        val isArchivePage = sourceUri.isZipUri() || sourceUri.isContentZipUri()
        val readyUri = if (settings.isReaderTranslationEnabled && isArchivePage) {
            convertZipBitmap(sourceUri)
        } else {
            sourceUri
        }

        if (!settings.isReaderTranslationEnabled) {
            Log.d("ReaderTranslate", "PageLoader debug: translation disabled page=${page.id}")
            emitState(page.id, TranslationLayerState.IDLE)
            return PreparedPage(
                displayUri = readyUri,
                translationSourceUri = readyUri,
                state = TranslationLayerState.IDLE,
                shouldScheduleTranslation = false,
            )
        }

        val cachedRecord = translationProcessor.peekRendered(
            page = page,
            sourceUri = readyUri,
            autoRecognizerLanguage = autoRecognizerLanguage,
            bookKey = bookKey,
        )
        if (cachedRecord != null) {
            Log.d("ReaderTranslate", "PageLoader debug: cached record found page=${page.id}")
            emitState(page.id, TranslationLayerState.READY)
            return PreparedPage(
                displayUri = if (settings.isReaderTranslationShowTranslated) cachedRecord else readyUri,
                translationSourceUri = readyUri,
                state = TranslationLayerState.READY,
                shouldScheduleTranslation = false,
            )
        }

        val consentDecision = evaluateMangaConsent()
        if (consentDecision is RemoteTranslationConsentDecision.RequiresConsent) {
            Log.d("ReaderTranslate", "PageLoader debug: remote translation consent required page=${page.id}")
            emitState(page.id, TranslationLayerState.IDLE)
            remoteConsentRequiredUpdates.tryEmit(consentDecision.request)
            return PreparedPage(
                displayUri = readyUri,
                translationSourceUri = readyUri,
                state = TranslationLayerState.IDLE,
                shouldScheduleTranslation = false,
            )
        }

        return PreparedPage(
            displayUri = readyUri,
            translationSourceUri = readyUri,
            state = TranslationLayerState.GENERATING,
            shouldScheduleTranslation = true,
        )
    }

    fun scheduleTranslation(
        page: ContentPage,
        scope: CoroutineScope,
        forceRefresh: Boolean = false,
        source: suspend () -> Uri,
        onRendered: () -> Unit,
    ): Job? {
        val consentDecision = evaluateMangaConsent()
        if (consentDecision is RemoteTranslationConsentDecision.RequiresConsent) {
            emitState(page.id, TranslationLayerState.IDLE)
            remoteConsentRequiredUpdates.tryEmit(consentDecision.request)
            return null
        }
        val job = synchronized(translationLock) {
            val existing = translationJobs[page.id]
            if (existing != null && !existing.isCompleted && !existing.isCancelled && !forceRefresh) return existing
            val jobRef = arrayOfNulls<Job>(1)
            val created = scope.launch(start = CoroutineStart.LAZY) {
                if (!emitIfCurrent(page.id, jobRef[0], TranslationLayerState.GENERATING)) return@launch
                val success = try {
                    val uri = source()
                    ensureActive()
                    if (forceRefresh) translationProcessor.clearPageCaches(page.id)
                    translationProcessor.process(
                        page = page,
                        sourceUri = uri,
                        forceRefresh = forceRefresh,
                        autoRecognizerLanguage = autoRecognizerLanguage,
                        bookKey = bookKey,
                    ) != uri
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.printStackTraceDebug()
                    false
                }
                ensureActive()
                if (success) {
                    val isCurrent = synchronized(translationLock) {
                        translationJobs[page.id] === jobRef[0]
                    }
                    if (!isCurrent) return@launch
                    onRendered()
                    if (emitIfCurrent(page.id, jobRef[0], TranslationLayerState.READY, producedNewImage = true)) {
                        translationUpdates.tryEmit(page.id)
                    }
                } else {
                    emitIfCurrent(page.id, jobRef[0], TranslationLayerState.FAILED)
                }
            }
            jobRef[0] = created
            translationJobs.put(page.id, created)
            // Cancel after replacing the entry so the old completion callback sees a different identity.
            existing?.cancel()
            created
        }
        job.invokeOnCompletion { cause ->
            synchronized(translationLock) {
                if (translationJobs[page.id] === job) {
                    translationJobs.remove(page.id)
                    if (cause is CancellationException) emitStateLocked(page.id, TranslationLayerState.IDLE)
                }
            }
        }
        job.start()
        return job
    }

    private fun evaluateMangaConsent(): RemoteTranslationConsentDecision = settings.evaluateRemoteTranslationConsent(
        isNovel = false,
        customProviderLabel = RemoteTranslationConsentPolicy.DEFAULT_PROVIDER_ID,
    )

    fun cancelAllTranslationTasks() {
        val toCancel = synchronized(translationLock) {
            val current = translationStateSnapshot.value
            val nextStates = LinkedHashMap(current.states)
            val nextUpdatedAt = LinkedHashMap(current.updatedAtMs)
            val now = System.currentTimeMillis()
            var changed = false
            val jobs = buildList(translationJobs.size()) {
                for (i in 0 until translationJobs.size()) {
                    val pageId = translationJobs.keyAt(i)
                    add(translationJobs.valueAt(i))
                    val idleEvent = TranslationLayerStateEvent(pageId, TranslationLayerState.IDLE)
                    nextStates[pageId] = idleEvent
                    nextUpdatedAt[pageId] = now
                    translationStatusUpdates.tryEmit(idleEvent)
                    changed = true
                }
                translationJobs.clear()
            }
            // Also normalize any page still marked GENERATING without an active job.
            for ((pageId, event) in current.states) {
                if (event.state == TranslationLayerState.GENERATING && nextStates[pageId]?.state != TranslationLayerState.IDLE) {
                    val idleEvent = TranslationLayerStateEvent(pageId, TranslationLayerState.IDLE)
                    nextStates[pageId] = idleEvent
                    nextUpdatedAt[pageId] = now
                    translationStatusUpdates.tryEmit(idleEvent)
                    changed = true
                }
            }
            if (changed) {
                translationStateSnapshot.value = TranslationLayerStateSnapshot(
                    states = nextStates,
                    reloadVersions = current.reloadVersions,
                    updatedAtMs = nextUpdatedAt,
                    version = current.version + 1L,
                )
            }
            jobs
        }
        toCancel.forEach(Job::cancel)
    }

    suspend fun invalidateTranslationCaches() {
        translationProcessor.clearAllCaches()
        synchronized(translationLock) {
            val current = translationStateSnapshot.value
            if (current.states.isEmpty()) return@synchronized
            val activeStates = LinkedHashMap<Long, TranslationLayerStateEvent>()
            val activeUpdatedAt = LinkedHashMap<Long, Long>()
            for (i in 0 until translationJobs.size()) {
                val pageId = translationJobs.keyAt(i)
                current.states[pageId]?.let { activeStates[pageId] = it }
                current.updatedAtMs[pageId]?.let { activeUpdatedAt[pageId] = it }
            }
            translationStateSnapshot.value = TranslationLayerStateSnapshot(
                states = activeStates,
                reloadVersions = current.reloadVersions,
                updatedAtMs = activeUpdatedAt,
                version = current.version + 1L,
            )
        }
    }

    private fun emitIfCurrent(
        pageId: Long,
        job: Job?,
        state: TranslationLayerState,
        producedNewImage: Boolean = false,
    ): Boolean = synchronized(translationLock) {
        if (job == null || translationJobs[pageId] !== job) return@synchronized false
        emitStateLocked(pageId, state, producedNewImage)
        true
    }

    private fun emitState(pageId: Long, state: TranslationLayerState, producedNewImage: Boolean = false) {
        synchronized(translationLock) {
            emitStateLocked(pageId, state, producedNewImage)
        }
    }

    private fun emitStateLocked(pageId: Long, state: TranslationLayerState, producedNewImage: Boolean = false) {
        val current = translationStateSnapshot.value
        if (state == TranslationLayerState.IDLE && !producedNewImage) {
            val existing = current.states[pageId]
            if (existing == null || existing.state == TranslationLayerState.IDLE) {
                // Skip redundant IDLE churn (for example when translation is disabled across a whole chapter).
                return
            }
        }
        val event = TranslationLayerStateEvent(pageId, state, producedNewImage)
        val nextStates = LinkedHashMap(current.states).apply { put(pageId, event) }
        val nextReloadVersions = if (event.needsPageReload()) {
            LinkedHashMap(current.reloadVersions).apply {
                put(pageId, ++reloadVersionSeq)
            }
        } else {
            current.reloadVersions
        }
        val nextUpdatedAt = LinkedHashMap(current.updatedAtMs).apply {
            put(pageId, System.currentTimeMillis())
        }
        translationStateSnapshot.value = TranslationLayerStateSnapshot(
            states = nextStates,
            reloadVersions = nextReloadVersions,
            updatedAtMs = nextUpdatedAt,
            version = current.version + 1L,
        )
        translationStatusUpdates.tryEmit(event)
    }
}
