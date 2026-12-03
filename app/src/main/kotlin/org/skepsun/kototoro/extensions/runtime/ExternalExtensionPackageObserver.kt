package org.skepsun.kototoro.extensions.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

fun registerExternalExtensionPackageObserver(
    context: Context,
    onPackageChanged: () -> Unit,
): BroadcastReceiver {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // An update sends REMOVED(replacing) before ADDED/REPLACED; only the latter changes anything.
            if (intent?.action == Intent.ACTION_PACKAGE_REMOVED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            ) {
                return
            }
            onPackageChanged()
        }
    }
    ContextCompat.registerReceiver(
        context,
        receiver,
        IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
            addDataScheme("package")
        },
        // Package broadcasts can originate from privileged OEM package manager processes.
        ContextCompat.RECEIVER_EXPORTED,
    )
    return receiver
}
