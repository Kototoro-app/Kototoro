package org.skepsun.kototoro.backups.ui.periodical
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import dagger.hilt.android.AndroidEntryPoint
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.ui.BaseBackupRestoreService
import org.skepsun.kototoro.core.ErrorReporterReceiver
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.ui.CoroutineIntentService
import org.skepsun.kototoro.core.util.ext.checkNotificationPermission
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import javax.inject.Inject

@AndroidEntryPoint
class PeriodicalBackupService : CoroutineIntentService() {

    @Inject
    lateinit var runner: PeriodicalBackupRunner

    override suspend fun IntentJobContext.processIntent(intent: Intent) = runner.run()

    override fun IntentJobContext.onError(error: Throwable) {
        if (!applicationContext.checkNotificationPermission(CHANNEL_ID)) {
            return
        }
        BaseBackupRestoreService.createNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(0)
            .setSilent(true)
            .setAutoCancel(true)
        val title = getString(R.string.periodic_backups)
        val message = getString(
            R.string.inline_preference_pattern,
            getString(R.string.packup_creation_failed),
            error.getDisplayMessage(resources),
        )
        notification
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(message)
                    .setSummaryText(getString(R.string.packup_creation_failed))
                    .setBigContentTitle(title),
            )
        ErrorReporterReceiver.getNotificationAction(applicationContext, error, startId, TAG)?.let { action ->
            notification.addAction(action)
        }
        notification.setContentIntent(
            PendingIntentCompat.getActivity(
                applicationContext,
                0,
                AppRouter.periodicBackupSettingsIntent(applicationContext),
                0,
                false,
            ),
        )
        NotificationManagerCompat.from(applicationContext).notify(TAG, startId, notification.build())
    }

    private companion object {

        const val CHANNEL_ID = BaseBackupRestoreService.CHANNEL_ID
        const val TAG = "periodical_backup"
    }
}
