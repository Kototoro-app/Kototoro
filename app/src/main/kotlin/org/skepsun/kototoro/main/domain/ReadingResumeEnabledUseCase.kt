package org.skepsun.kototoro.main.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.history.data.HistoryRepository
import javax.inject.Inject

class ReadingResumeEnabledUseCase @Inject constructor(
    private val availability: ReadingResumeAvailability,
    private val historyRepository: HistoryRepository,
    private val settings: AppSettings,
) {

    operator fun invoke(): Flow<Boolean> =
        settings.observeAsFlow(AppSettings.KEY_HISTORY_EXCLUDE_NSFW) { isHistoryExcludeNsfw }
            .flatMapLatest { excludeNsfw -> historyRepository.observeLast(excludeNsfw = excludeNsfw) }
            .flatMapLatest { last -> last?.let(availability::observe) ?: flowOf(false) }
            .distinctUntilChanged()
}
