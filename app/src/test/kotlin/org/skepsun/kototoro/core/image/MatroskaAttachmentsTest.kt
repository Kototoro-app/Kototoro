package org.skepsun.kototoro.core.image

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

class MatroskaAttachmentsTest {

    @TempDir
    lateinit var dir: File

    private fun idBytes(id: Long): ByteArray {
        val len = when {
            id > 0xFFFFFF -> 4
            id > 0xFFFF -> 3
            id > 0xFF -> 2
            else -> 1
        }
        return ByteArray(len) { (id shr (8 * (len - 1 - it))).toByte() }
    }

    /** Size as a fixed 4-byte vint. */
    private fun sizeBytes(size: Int) = byteArrayOf(
        (0x10 or ((size shr 24) and 0x0F)).toByte(),
        (size shr 16).toByte(),
        (size shr 8).toByte(),
        size.toByte(),
    )

    private fun element(id: Long, body: ByteArray) = idBytes(id) + sizeBytes(body.size) + body

    private fun attachedFile(name: String, mime: String, data: ByteArray) = element(
        0x61A7,
        element(0x466E, name.toByteArray()) + element(0x4660, mime.toByteArray()) + element(0x465C, data),
    )

    private fun mkv(attachments: ByteArray, withSeekHead: Boolean): File {
        val clusters = element(0x1F43B675, ByteArray(300) { 7 }) + element(0x1F43B675, ByteArray(300) { 9 })
        val info = element(0x1549A966, ByteArray(10))
        // Positions are relative to the first byte after the Segment header.
        val seekHeadSize = if (withSeekHead) {
            element(0x114D9B74, element(0x4DBB, element(0x53AB, idBytes(0x1941A469)) + element(0x53AC, byteArrayOf(0, 0)))).size
        } else {
            0
        }
        val attachmentsPosition = seekHeadSize + info.size + clusters.size
        val seekHead = if (withSeekHead) {
            element(
                0x114D9B74,
                element(
                    0x4DBB,
                    element(0x53AB, idBytes(0x1941A469)) +
                        element(0x53AC, byteArrayOf((attachmentsPosition shr 8).toByte(), attachmentsPosition.toByte())),
                ),
            )
        } else {
            ByteArray(0)
        }
        val segmentBody = seekHead + info + clusters + element(0x1941A469, attachments)
        val out = ByteArrayOutputStream()
        out.write(element(0x1A45DFA3, ByteArray(8)))
        out.write(element(0x18538067, segmentBody))
        return File(dir, "t${System.nanoTime()}.mkv").also { it.writeBytes(out.toByteArray()) }
    }

    private fun read(file: File) = RandomAccessFile(file, "r").use { MatroskaAttachments.readCover(it.channel) }

    @Test
    fun `finds cover after clusters through the seek head`() {
        val cover = ByteArray(40) { it.toByte() }
        val file = mkv(
            attachedFile("font.ttf", "application/x-truetype-font", ByteArray(20)) +
                attachedFile("small_cover.jpg", "image/jpeg", ByteArray(5)) +
                attachedFile("cover.jpg", "image/jpeg", cover),
            withSeekHead = true,
        )
        assertArrayEquals(cover, read(file))
    }

    @Test
    fun `finds cover by scanning when there is no seek head`() {
        val cover = ByteArray(16) { 3 }
        assertArrayEquals(cover, read(mkv(attachedFile("cover.png", "image/png", cover), withSeekHead = false)))
    }

    @Test
    fun `no image attachment gives null`() {
        assertNull(read(mkv(attachedFile("font.otf", "application/vnd.ms-opentype", ByteArray(8)), withSeekHead = true)))
    }

    @Test
    fun `not a matroska file gives null`() {
        val file = File(dir, "x.mp4").also { it.writeBytes(ByteArray(64) { 1 }) }
        assertNull(read(file))
    }
}
