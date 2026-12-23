package org.skepsun.kototoro.video.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.R
import org.skepsun.kototoro.aniyomi.AniyomiHostedStream
import org.skepsun.kototoro.core.util.ext.toExportFileName
import org.skepsun.kototoro.video.domain.VideoCandidate
import org.skepsun.kototoro.video.player.PlaybackMediaKind

/** What another app is given to download a video. Request headers and cookies are deliberately not part of it. */
data class ExternalVideoDownload(
    val url: String,
    val title: String,
    /** The file name in the link, cleaned, when it names a video; otherwise the title. */
    val fileName: String = title,
    val mimeType: String = ANY_VIDEO,
)

/** An installed app that accepts video links. */
data class ExternalDownloadApp(val packageName: String, val label: String)

private const val ANY_VIDEO = "video/*"
private const val HLS_PLAYLIST = "application/vnd.apple.mpegurl"
private const val HLS_EXTENSION = "m3u8"

private const val MAX_FILE_NAME_LENGTH = 120

private val VIDEO_MIME_TYPES = mapOf(
    "mp4" to "video/mp4",
    "m4v" to "video/mp4",
    "webm" to "video/webm",
    "mkv" to "video/x-matroska",
    "ts" to "video/mp2t",
    "avi" to ANY_VIDEO,
    "mov" to ANY_VIDEO,
)

/** Playlist names that say nothing about the video; the title is the better file name then. */
private val GENERIC_PLAYLIST_NAMES = setOf(
    "index", "master", "playlist", "manifest", "main", "media", "video", "stream", "chunklist", "hls", "prog_index",
)

/** Invisible formatting characters, such as the bidi overrides that can disguise a file's extension. */
private val INVISIBLE_CHARS = Regex("\\p{Cf}")

private val CREDENTIAL_NAMES = setOf(
    "auth", "authorization", "proxyauthorization", "cookie", "setcookie", "password", "passwd", "pwd",
    "apikey", "xapikey", "accesskey", "secret", "clientsecret", "session", "sessionid", "sid", "jwt",
)

private val LOCAL_HOSTS = setOf("localhost", "::1", "::", "0.0.0.0")

/**
 * The stream as a download for another app, or `null` when it must stay in the app: torrents, streams served
 * by the app itself, and streams that need credentials, which would either leak or fail without them.
 */
internal fun VideoCandidate.toExternalDownload(title: String): ExternalVideoDownload? {
    if (isTorrent || AniyomiHostedStream.isPlaceholder(url)) return null
    val link = url.trim().toHttpUrlOrNull() ?: return null
    if (isLocalHost(link.host) || link.username.isNotEmpty() || link.password.isNotEmpty()) return null
    if (link.queryParameterNames.any(::isCredentialName) || headers.orEmpty().keys.any(::isCredentialName)) return null
    // A segment may hold an encoded path; only its last part is a file name.
    val originalName = link.pathSegments.last().split('/', '\\').last().replace(INVISIBLE_CHARS, "").trim()
    val extension = originalName.substringAfterLast('.', "").lowercase()
    val isPlaylist = extension == HLS_EXTENSION
    val mimeType = when {
        isPlaylist || mediaKind == PlaybackMediaKind.HLS -> HLS_PLAYLIST
        else -> VIDEO_MIME_TYPES[extension] ?: ANY_VIDEO
    }
    val nameInLink = originalName.substringBeforeLast('.')
    val isNamed = if (isPlaylist) {
        nameInLink.isNotBlank() && nameInLink.lowercase() !in GENERIC_PLAYLIST_NAMES
    } else {
        // The last part of a playlist link without the extension is not the name of a video file.
        extension in VIDEO_MIME_TYPES && mimeType != HLS_PLAYLIST
    }
    val visibleTitle = title.replace(INVISIBLE_CHARS, "")
    val fileName = if (isNamed) {
        nameInLink.toExportFileName(MAX_FILE_NAME_LENGTH) + ".$extension"
    } else {
        visibleTitle.toExportFileName(MAX_FILE_NAME_LENGTH)
    }
    return ExternalVideoDownload(link.toString(), visibleTitle, fileName, mimeType)
}

private fun isLocalHost(host: String): Boolean = host in LOCAL_HOSTS || host.startsWith("127.")

private fun isCredentialName(name: String): Boolean {
    val normalized = name.lowercase().filter(Char::isLetterOrDigit)
    return normalized in CREDENTIAL_NAMES || normalized.contains("token")
}

object ExternalDownloadHelper {

    /** The other installed apps that accept video links: download managers, but also players. */
    fun findApps(context: Context): List<ExternalDownloadApp> {
        val packages = context.packageManager
        return listOf(ANY_VIDEO, HLS_PLAYLIST)
            .flatMap { type ->
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://example.org/video"), type)
                packages.queryIntentActivities(intent, 0)
            }
            .filter { it.activityInfo.exported && it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { ExternalDownloadApp(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * Hands [download] to [preferredPackage], or lets the user pick an app when none is preferred or the
     * preferred one is gone or does not take this link. Returns `false`, having done nothing, when there is
     * nothing to share or no app accepts it; the caller then uses the built-in downloader.
     *
     * An HLS playlist is offered with its own type first. Many download managers only declare `video/`, so they get
     * it as a video, both as the preferred app and in the chooser.
     */
    fun open(context: Context, download: ExternalVideoDownload?, preferredPackage: String? = null): Boolean {
        if (download == null) return false
        val types = listOfNotNull(download.mimeType, ANY_VIDEO.takeIf { download.mimeType == HLS_PLAYLIST })
        val offers = types.mapNotNull { type ->
            val intent = viewIntent(download, type)
            val receivers = context.packageManager.queryIntentActivities(intent, 0)
            if (receivers.isEmpty()) return@mapNotNull null
            val isPreferred = preferredPackage != null &&
                receivers.any { it.activityInfo.packageName == preferredPackage }
            if (isPreferred && context.tryStart(viewIntent(download, type).setPackage(preferredPackage))) return true
            intent
        }
        if (offers.isEmpty()) return false
        val chooser = Intent.createChooser(offers.first(), context.getString(R.string.external_download))
        if (offers.size > 1) {
            // Adds the apps that only match the other type to the same chooser.
            chooser.putExtra(Intent.EXTRA_ALTERNATE_INTENTS, offers.drop(1).toTypedArray())
        }
        return context.tryStart(chooser)
    }

    private fun viewIntent(download: ExternalVideoDownload, type: String) = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(download.url), type)
        putExtra(Intent.EXTRA_TITLE, download.fileName)
        putExtra(Intent.EXTRA_SUBJECT, download.title)
    }

    private fun Context.tryStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        // The app does not let others start this activity.
        false
    }
}
