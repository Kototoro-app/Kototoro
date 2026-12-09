package org.skepsun.kototoro.reader.ui

import android.os.SystemClock
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.reader.domain.ReadingBreakClock

private const val TICK_MILLIS = 30_000L

/** Shared by the manga and novel readers so switching between them does not restart the count. */
private val readingBreakClock = ReadingBreakClock()

/** Suggests resting the eyes after each hour of reading, while the reader setting is on. */
fun FragmentActivity.remindToTakeReadingBreaks(settings: AppSettings) {
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            readingBreakClock.resume(SystemClock.elapsedRealtime())
            try {
                while (true) {
                    delay(TICK_MILLIS)
                    val now = SystemClock.elapsedRealtime()
                    if (!settings.isReadingBreakReminderEnabled) {
                        readingBreakClock.reset(now)
                    } else if (readingBreakClock.takeIfDue(now)) {
                        MaterialAlertDialogBuilder(this@remindToTakeReadingBreaks)
                            .setTitle(R.string.reading_break_reminder)
                            .setMessage(R.string.reading_break_message)
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
            } finally {
                readingBreakClock.pause(SystemClock.elapsedRealtime())
            }
        }
    }
}
