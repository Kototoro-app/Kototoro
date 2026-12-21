package org.skepsun.kototoro.rust.platform

import android.content.Context
import android.content.Intent

/**
 * Minimal Kotlin bridge exposing ONLY Android OS APIs where NativeActivity has no direct wrapper:
 * - Share sheet (`ACTION_SEND`)
 * - Foreground download notification control
 * - Future Storage Access Framework & WindowInsets forwarding
 *
 * No manga logic, networking, database, or UI lives here.
 */
object KototoroPlatformBridge {

    @JvmStatic
    fun shareText(context: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(send, "Share manga").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @JvmStatic
    fun updateDownloadNotification(context: Context, title: String, progress: Int, total: Int) {
        val intent = Intent(context, DownloadForegroundService::class.java).apply {
            putExtra(DownloadForegroundService.EXTRA_TITLE, title)
            putExtra(DownloadForegroundService.EXTRA_PROGRESS, progress)
            putExtra(DownloadForegroundService.EXTRA_TOTAL, total)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    @JvmStatic
    fun stopDownloadNotification(context: Context) {
        val intent = Intent(context, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_STOP
        }
        context.startService(intent)
    }
}
