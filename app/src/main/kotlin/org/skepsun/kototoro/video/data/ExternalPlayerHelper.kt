package org.skepsun.kototoro.video.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.skepsun.kototoro.R

object ExternalPlayerHelper {

    fun openInExternalPlayer(context: Context, videoUri: Uri, title: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(videoUri, "video/*")
            title?.let { putExtra(Intent.EXTRA_TITLE, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (videoUri.scheme == "content") addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, context.getString(R.string.open_external_player))
        if (chooser.resolveActivity(context.packageManager) != null || intent.resolveActivity(context.packageManager) != null) {
            context.startActivity(chooser)
            return true
        } else {
            return false
        }
    }
}
