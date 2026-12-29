package org.skepsun.kototoro.reader.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderModeOrigin
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/**
 * The reading mode of one open reader: what is shown, whether it follows automatic detection, and what gets stored.
 *
 * Detection reads a page and may take long, so every request takes a number first and a detection result is dropped
 * once a newer request exists. Writes go one after another, so a choice made by hand always ends up last.
 */
class ReaderModeSession @Inject constructor(
    private val detectReaderMode: DetectReaderModeUseCase,
    private val dataRepository: ContentDataRepository,
    private val settings: AppSettings,
) {

    private val requests = AtomicLong()
    private val commitMutex = Mutex()
    private val _mode = MutableStateFlow<ReaderMode?>(null)
    private val _isAutomatic = MutableStateFlow(true)

    val mode: StateFlow<ReaderMode?> = _mode.asStateFlow()

    /**
     * Whether the mode comes from detection or, with nothing stored, from the default. False for a manual choice and
     * for a mode stored before origins were recorded.
     */
    val isAutomatic: StateFlow<Boolean> = _isAutomatic.asStateFlow()

    /**
     * Shows the stored mode of [manga]. With nothing stored, the mode is detected from [loadedPages], or is the default
     * as long as there are none: the source is never asked for them. [mode] is set when this returns.
     */
    suspend fun open(manga: Content, loadedPages: List<ContentPage> = emptyList()) {
        val request = requests.get()
        // A mode may be chosen by hand while the pages load: wait until it is written, so that it is found here.
        val stored = runCatchingCancellable {
            commitMutex.withLock { dataRepository.getReaderMode(manga.id) }
        }.getOrElse {
            // What is stored is not known, so do not detect: that would overwrite it.
            it.printStackTraceDebug()
            showUnlessSuperseded(request, settings.defaultReaderMode, isAutomatic = true)
            return
        }
        if (stored != null) {
            showUnlessSuperseded(request, stored.mode, stored.origin == ReaderModeOrigin.AUTO)
            return
        }
        val defaultMode = settings.defaultReaderMode
        val isDetectionEnabled = settings.isReaderModeDetectionEnabled && defaultMode != ReaderMode.WEBTOON
        val detected = if (isDetectionEnabled && loadedPages.isNotEmpty()) {
            detect(manga, null, loadedPages, defaultMode)
        } else {
            null
        }
        commitMutex.withLock {
            if (detected != null && request == requests.get()) {
                runCatchingCancellable {
                    dataRepository.saveReaderMode(manga, detected, ReaderModeOrigin.AUTO)
                }.onFailure { it.printStackTraceDebug() }
            }
            publishUnlessSuperseded(request, detected ?: defaultMode, isAutomatic = true)
        }
    }

    /** Stores and shows a [mode] chosen by hand. */
    suspend fun select(manga: Content, mode: ReaderMode) {
        requests.incrementAndGet()
        commitMutex.withLock {
            dataRepository.saveReaderMode(manga, mode, ReaderModeOrigin.MANUAL)
            publish(mode, isAutomatic = false)
        }
    }

    /**
     * Detects the mode again, whatever is stored. Unless the result is [Redetection.CHANGED], the reader stays as is.
     *
     * With webtoon as the default no page is looked at. That is the default at work and not something known about the
     * title, so the stored mode is cleared: once the default changes, the title is detected like any other.
     */
    suspend fun redetect(manga: Content, chapterId: Long?, loadedPages: List<ContentPage>): Redetection {
        val request = requests.incrementAndGet()
        val defaultMode = settings.defaultReaderMode
        val isDetectionSkipped = defaultMode == ReaderMode.WEBTOON
        val detected = if (isDetectionSkipped) {
            defaultMode
        } else {
            detect(manga, chapterId, loadedPages, defaultMode)
        }
        return commitMutex.withLock {
            if (request != requests.get()) return Redetection.SUPERSEDED
            if (detected == null) return Redetection.FAILED
            if (isDetectionSkipped) {
                dataRepository.clearReaderMode(manga.id)
            } else {
                dataRepository.saveReaderMode(manga, detected, ReaderModeOrigin.AUTO)
            }
            // A manual choice made during the write is waiting for the lock and will replace the stored mode.
            if (request != requests.get()) return Redetection.SUPERSEDED
            val isChanged = _mode.value != detected
            publish(detected, isAutomatic = true)
            if (isChanged) Redetection.CHANGED else Redetection.UNCHANGED
        }
    }

    private suspend fun detect(
        manga: Content,
        chapterId: Long?,
        loadedPages: List<ContentPage>,
        defaultMode: ReaderMode,
    ): ReaderMode? = when (detectReaderMode(manga, chapterId, loadedPages)) {
        DetectReaderModeUseCase.Verdict.WEBTOON -> ReaderMode.WEBTOON
        DetectReaderModeUseCase.Verdict.PAGED -> defaultMode
        DetectReaderModeUseCase.Verdict.UNKNOWN -> null
    }

    private suspend fun showUnlessSuperseded(request: Long, mode: ReaderMode, isAutomatic: Boolean) =
        commitMutex.withLock { publishUnlessSuperseded(request, mode, isAutomatic) }

    private fun publishUnlessSuperseded(request: Long, mode: ReaderMode, isAutomatic: Boolean) {
        // The reader cannot start without a mode, so show this one until the newer request delivers its own.
        if (request == requests.get() || _mode.value == null) publish(mode, isAutomatic)
    }

    private fun publish(mode: ReaderMode, isAutomatic: Boolean) {
        _isAutomatic.value = isAutomatic
        _mode.value = mode
    }

    enum class Redetection {
        CHANGED,
        UNCHANGED,

        /** No page could be read; nothing was stored. */
        FAILED,

        /** A newer request took over; nothing of this one is shown. */
        SUPERSEDED,
    }
}
