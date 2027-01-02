package org.skepsun.kototoro.core.dictionary

import okio.Buffer
import okio.ForwardingSource
import okio.GzipSource
import okio.buffer
import okio.source
import java.io.InputStream

/** Dictzip is a single gzip member with a random-access extra field. We only need sequential inflation. */
internal fun dictionaryGzip(input: InputStream, outputLimit: Long, checkActive: () -> Unit): InputStream {
    require(outputLimit >= 0)
    var remaining = StarDict.MAX_DATA + 1024L * 1024
    val compressed = object : ForwardingSource(input.source()) {
        override fun read(sink: Buffer, byteCount: Long): Long {
            checkActive()
            val read = super.read(sink, minOf(byteCount, remaining + 1))
            if (read > 0) {
                remaining -= read
                require(remaining >= 0) { "Compressed dictionary too large" }
            }
            return read
        }
    }.buffer()
    // Avoid an unterminated FNAME/FCOMMENT inducing an unbounded search in a gzip header.
    compressed.peek().use { header ->
        var count = 0
        fun next(): Int {
            require(++count <= 128 * 1024) { "Gzip header too large" }
            return header.readByte().toInt() and 255
        }
        require(next() == 31 && next() == 139 && next() == 8)
        val flags = next()
        require(flags and 0xe0 == 0)
        repeat(6) { next() }
        if (flags and 4 != 0) {
            val extraSize = next() or (next() shl 8)
            repeat(extraSize) { next() }
        }
        if (flags and 8 != 0) while (next() != 0) { /* skip bounded, NUL-terminated header field */ }
        if (flags and 16 != 0) while (next() != 0) { /* skip bounded, NUL-terminated header field */ }
        if (flags and 2 != 0) repeat(2) { next() }
    }
    // GzipSource verifies trailer CRC32, ISIZE and EOF, rejecting trailing bytes and concatenated members.
    var outputRemaining = outputLimit
    return object : ForwardingSource(GzipSource(compressed)) {
        override fun read(sink: Buffer, byteCount: Long): Long {
            checkActive()
            val count = super.read(sink, minOf(byteCount, outputRemaining + 1))
            if (count > 0) {
                outputRemaining -= count
                require(outputRemaining >= 0) { "Expanded dictionary too large" }
            }
            return count
        }
    }.buffer().inputStream()
}
