package org.skepsun.kototoro.reader.novel

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** A single user-selected font. Keep the file local, outside Android automatic backups. */
internal object LocalNovelFontStore {

    private const val FILENAME = "novel-reader-font"
    private const val MAX_BYTES = 64L * 1024 * 1024

    private fun file(context: Context) = File(context.noBackupFilesDir, FILENAME)

    fun exists(context: Context): Boolean = file(context).isFile

    fun load(context: Context): Typeface? = decode(file(context))

    fun import(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (replace(file(context), input, MAX_BYTES) { decode(it) != null }) {
                UUID.randomUUID().toString()
            } else {
                null
            }
        }
    }.getOrNull()

    private fun decode(file: File): Typeface? =
        file.takeIf(File::isFile)?.let { runCatching { Typeface.Builder(it).build() }.getOrNull() }

    internal fun replace(
        destination: File,
        input: InputStream,
        limit: Long,
        isReadable: (File) -> Boolean,
    ): Boolean = runCatching {
        val staged = File.createTempFile("$FILENAME-", ".tmp", destination.parentFile)
        try {
            val header = ByteArray(4)
            var offset = 0
            while (offset < header.size) {
                val read = input.read(header, offset, header.size - offset)
                if (read <= 0) return false
                offset += read
            }
            val isTrueType = header.contentEquals(byteArrayOf(0, 1, 0, 0))
            val isOpenType = header.contentEquals(byteArrayOf(0x4f, 0x54, 0x54, 0x4f))
            if ((!isTrueType && !isOpenType) || limit < header.size) return false

            staged.outputStream().use { output ->
                output.write(header)
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = header.size.toLong()
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0 || read > limit - total) return false
                    output.write(buffer, 0, read)
                    total += read
                }
            }
            if (!isReadable(staged)) return false
            Files.move(
                staged.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        } finally {
            staged.delete()
        }
    }.getOrDefault(false)
}
