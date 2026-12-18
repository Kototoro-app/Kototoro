package org.skepsun.kototoro.details.domain

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import java.io.FileDescriptor
import kotlin.coroutines.resume

/** Metadata only, from a seekable local file descriptor. Never submit a playback URL to the platform retriever. */
internal class LocalVideoDurationReader(private val context: Context) {

    suspend fun read(uri: Uri): Long? {
        if (!isLocalVideoMetadataScheme(uri.scheme)) return null
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { runCatching { signal.cancel() } }
                val result = runCatchingCancellable {
                    signal.throwIfCanceled()
                    when (uri.scheme) {
                        "file" -> uri.path?.let(::File)?.takeIf { it.isFile }?.let { file ->
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                                readDuration(descriptor.fileDescriptor, offset = 0L, declaredLength = -1L, signal)
                            }
                        }

                        "content" -> context.contentResolver.openAssetFileDescriptor(uri, "r", signal)?.use { asset ->
                            readDuration(asset.fileDescriptor, asset.startOffset, asset.declaredLength, signal)
                        }

                        else -> null
                    }
                }.getOrNull()
                continuation.resume(result)
            }
        }
    }

    private fun readDuration(
        descriptor: FileDescriptor,
        offset: Long,
        declaredLength: Long,
        signal: CancellationSignal,
    ): Long? {
        signal.throwIfCanceled()
        val stat = Os.fstat(descriptor)
        if (!OsConstants.S_ISREG(stat.st_mode)) return null
        val length = localVideoDescriptorLength(stat.st_size, offset, declaredLength) ?: return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(descriptor, offset, length)
            signal.throwIfCanceled()
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return null
            parseLocalVideoDurationMillis(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION))
        } finally {
            // The native retriever can't be interrupted mid-call. Release it after the call returns even on cancellation.
            runCatching { retriever.release() }
        }
    }
}

internal fun isLocalVideoMetadataScheme(scheme: String?): Boolean = scheme == "file" || scheme == "content"

/** The available range comes from fstat, not the provider alone. Subtraction avoids offset+length overflow. */
internal fun localVideoDescriptorLength(fileSize: Long, offset: Long, declaredLength: Long): Long? {
    if (offset < 0L || offset >= fileSize) return null
    val remaining = fileSize - offset
    return when (declaredLength) {
        -1L -> remaining
        in 1L..remaining -> declaredLength
        else -> null
    }
}

internal fun parseLocalVideoDurationMillis(value: String?): Long? = value?.toLongOrNull()?.takeIf { it > 0L }
