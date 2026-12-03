package org.skepsun.kototoro.core.image

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Cover art stored inside a video file: an MP4/M4V/MOV `covr` atom (read by the platform) or a Matroska/WebM image
 * attachment such as `cover.jpg` (the platform does not expose attachments, so the container is read directly).
 */
object EmbeddedVideoCover {

    private const val MAX_COVER_BYTES = 16L * 1024 * 1024

    /** The raw image bytes of the embedded cover, or null when the file carries none. Blocking. */
    fun read(context: Context, uri: Uri): ByteArray? {
        return runCatching { readFromContainer(context, uri) }.getOrNull()
            ?: runCatching { readFromPlatform(context, uri) }.getOrNull()
    }

    private fun readFromPlatform(context: Context, uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture?.takeIf { it.isNotEmpty() && it.size <= MAX_COVER_BYTES }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readFromContainer(context: Context, uri: Uri): ByteArray? {
        val pfd = if (uri.scheme == "file") {
            android.os.ParcelFileDescriptor.open(
                java.io.File(requireNotNull(uri.path)),
                android.os.ParcelFileDescriptor.MODE_READ_ONLY,
            )
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")
        } ?: return null
        pfd.use {
            FileInputStream(it.fileDescriptor).use { stream ->
                return MatroskaAttachments.readCover(stream.channel)
            }
        }
    }
}

/** A minimal EBML walker that finds the image attachment of a Matroska/WebM file without reading its clusters. */
internal object MatroskaAttachments {

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_ATTACHMENTS = 0x1941A469L
    private const val ID_ATTACHED_FILE = 0x61A7L
    private const val ID_FILE_NAME = 0x466EL
    private const val ID_FILE_MIME = 0x4660L
    private const val ID_FILE_DATA = 0x465CL

    private const val MAX_TOP_LEVEL_ELEMENTS = 4096
    private const val MAX_ATTACHMENTS_BYTES = 32L * 1024 * 1024
    private const val MAX_COVER_BYTES = 16L * 1024 * 1024
    private const val UNKNOWN_SIZE = -1L

    private class Header(val id: Long, val headerLength: Int, val size: Long)

    fun readCover(channel: FileChannel): ByteArray? {
        val fileSize = channel.size()
        val head = readAt(channel, 0, 12) ?: return null
        val ebml = parseHeader(head, 0) ?: return null
        if (ebml.id != ID_EBML || ebml.size < 0) return null

        var position = ebml.headerLength + ebml.size
        // Find the Segment, then look for Attachments inside it.
        val segment = readHeaderAt(channel, position) ?: return null
        if (segment.id != ID_SEGMENT) return null
        val segmentStart = position + segment.headerLength
        val segmentEnd = if (segment.size == UNKNOWN_SIZE) fileSize else minOf(fileSize, segmentStart + segment.size)

        var attachmentsAt = -1L
        position = segmentStart
        var elements = 0
        while (position < segmentEnd && elements++ < MAX_TOP_LEVEL_ELEMENTS) {
            val header = readHeaderAt(channel, position) ?: break
            val bodyStart = position + header.headerLength
            when (header.id) {
                ID_ATTACHMENTS -> {
                    attachmentsAt = position
                    break
                }
                ID_SEEK_HEAD -> {
                    val seekTarget = findAttachmentsInSeekHead(channel, bodyStart, header.size)
                    if (seekTarget != null) {
                        attachmentsAt = segmentStart + seekTarget
                        break
                    }
                }
            }
            if (header.size == UNKNOWN_SIZE) break
            position = bodyStart + header.size
        }
        if (attachmentsAt < 0) return null
        val attachments = readHeaderAt(channel, attachmentsAt)?.takeIf { it.id == ID_ATTACHMENTS && it.size >= 0 }
            ?: return null
        if (attachments.size > MAX_ATTACHMENTS_BYTES) return null
        val body = readAt(channel, attachmentsAt + attachments.headerLength, attachments.size.toInt()) ?: return null
        return pickCover(body)
    }

    private fun findAttachmentsInSeekHead(channel: FileChannel, start: Long, size: Long): Long? {
        if (size <= 0 || size > 64 * 1024) return null
        val body = readAt(channel, start, size.toInt()) ?: return null
        var offset = 0
        while (offset < body.size) {
            val seek = parseHeader(body, offset) ?: return null
            val seekBodyStart = offset + seek.headerLength
            if (seek.id == ID_SEEK && seek.size >= 0) {
                var seekId = -1L
                var seekPosition = -1L
                var inner = seekBodyStart
                val innerEnd = (seekBodyStart + seek.size).toInt().coerceAtMost(body.size)
                while (inner < innerEnd) {
                    val field = parseHeader(body, inner) ?: break
                    val dataStart = inner + field.headerLength
                    val dataEnd = (dataStart + field.size).toInt()
                    if (field.size < 0 || dataEnd > body.size) break
                    when (field.id) {
                        ID_SEEK_ID -> seekId = readUnsigned(body, dataStart, dataEnd)
                        ID_SEEK_POSITION -> seekPosition = readUnsigned(body, dataStart, dataEnd)
                    }
                    inner = dataEnd
                }
                if (seekId == ID_ATTACHMENTS && seekPosition >= 0) return seekPosition
            }
            if (seek.size < 0) return null
            offset = (seekBodyStart + seek.size).toInt()
        }
        return null
    }

    private class Attached(val name: String, val mime: String, val data: ByteArray)

    private fun pickCover(attachments: ByteArray): ByteArray? {
        val images = ArrayList<Attached>()
        var offset = 0
        while (offset < attachments.size) {
            val file = parseHeader(attachments, offset) ?: break
            val bodyStart = offset + file.headerLength
            val bodyEnd = (bodyStart + file.size).toInt()
            if (file.size < 0 || bodyEnd > attachments.size) break
            if (file.id == ID_ATTACHED_FILE) parseAttachedFile(attachments, bodyStart, bodyEnd)?.let(images::add)
            offset = bodyEnd
        }
        if (images.isEmpty()) return null
        // The Matroska convention names the cover cover.* (or small_cover.*, cover_land.*); posters are common too.
        val preferred = images.firstOrNull { it.name.substringBeforeLast('.').lowercase() == "cover" }
            ?: images.firstOrNull { it.name.substringBeforeLast('.').lowercase() in setOf("poster", "folder", "thumb") }
            ?: images.firstOrNull { it.name.contains("cover", ignoreCase = true) }
        return preferred?.data
    }

    private fun parseAttachedFile(data: ByteArray, start: Int, end: Int): Attached? {
        var name = ""
        var mime = ""
        var payload: ByteArray? = null
        var offset = start
        while (offset < end) {
            val field = parseHeader(data, offset) ?: break
            val dataStart = offset + field.headerLength
            val dataEnd = (dataStart + field.size).toInt()
            if (field.size < 0 || dataEnd > end) break
            when (field.id) {
                ID_FILE_NAME -> name = String(data, dataStart, dataEnd - dataStart, Charsets.UTF_8).trimEnd('\u0000')
                ID_FILE_MIME -> mime = String(data, dataStart, dataEnd - dataStart, Charsets.US_ASCII).trimEnd('\u0000')
                ID_FILE_DATA -> if (field.size in 1..MAX_COVER_BYTES) payload = data.copyOfRange(dataStart, dataEnd)
            }
            offset = dataEnd
        }
        val isImage = mime.startsWith("image/", ignoreCase = true) ||
            name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp")
        return if (isImage && payload != null) Attached(name, mime, payload) else null
    }

    private fun readUnsigned(data: ByteArray, start: Int, end: Int): Long {
        var value = 0L
        for (i in start until end) value = (value shl 8) or (data[i].toLong() and 0xFF)
        return value
    }

    private fun readHeaderAt(channel: FileChannel, position: Long): Header? {
        val bytes = readAt(channel, position, 12, allowShort = true) ?: return null
        return parseHeader(bytes, 0)
    }

    /** Element id (marker bits kept) and size (marker bits removed; all ones means unknown). */
    private fun parseHeader(bytes: ByteArray, offset: Int): Header? {
        if (offset >= bytes.size) return null
        val first = bytes[offset].toInt() and 0xFF
        val idLength = Integer.numberOfLeadingZeros(first) - 23
        if (idLength !in 1..4 || offset + idLength >= bytes.size) return null
        var id = 0L
        for (i in 0 until idLength) id = (id shl 8) or (bytes[offset + i].toLong() and 0xFF)

        val sizeOffset = offset + idLength
        val sizeFirst = bytes[sizeOffset].toInt() and 0xFF
        val sizeLength = Integer.numberOfLeadingZeros(sizeFirst) - 23
        if (sizeLength !in 1..8 || sizeOffset + sizeLength > bytes.size) return null
        var size = (sizeFirst and (0xFF shr sizeLength)).toLong()
        var allOnes = size == (0xFF shr sizeLength).toLong()
        for (i in 1 until sizeLength) {
            val b = bytes[sizeOffset + i].toLong() and 0xFF
            size = (size shl 8) or b
            if (b != 0xFFL) allOnes = false
        }
        return Header(id, idLength + sizeLength, if (allOnes) UNKNOWN_SIZE else size)
    }

    private fun readAt(channel: FileChannel, position: Long, length: Int, allowShort: Boolean = false): ByteArray? {
        if (position < 0 || length <= 0) return null
        val buffer = ByteBuffer.allocate(length)
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position + buffer.position())
            if (read < 0) break
        }
        if (buffer.hasRemaining() && !allowShort) return null
        return buffer.array().copyOf(buffer.position()).takeIf { it.isNotEmpty() }
    }
}
