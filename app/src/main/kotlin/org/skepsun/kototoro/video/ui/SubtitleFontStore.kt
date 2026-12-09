package org.skepsun.kototoro.video.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import java.io.File

/** The one subtitle font the user imported, copied into app storage so it outlives the picker's permission. */
internal object SubtitleFontStore {
    private const val DIRECTORY = "subtitle_fonts"
    private const val MAX_BYTES = 64L * 1024 * 1024

    fun file(context: Context, name: String?): File? =
        name?.let { File(File(context.filesDir, DIRECTORY), it) }?.takeIf(File::isFile)

    /** Copies the font behind [uri] and returns its stored name, or null when it is not a readable font. */
    fun import(context: Context, uri: Uri): String? {
        val directory = File(context.filesDir, DIRECTORY).apply { mkdirs() }
        // A new name per import, so nothing keeps drawing a cached copy of the replaced font.
        val target = File(directory, "font-${System.currentTimeMillis()}")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= MAX_BYTES) { "Font file is too large" }
                        output.write(buffer, 0, read)
                    }
                }
                Typeface.Builder(target).build() != null
            } == true
        }.getOrDefault(false)
        if (!copied) {
            target.delete()
            return null
        }
        directory.listFiles()?.filter { it != target }?.forEach(File::delete)
        return target.name
    }
}
