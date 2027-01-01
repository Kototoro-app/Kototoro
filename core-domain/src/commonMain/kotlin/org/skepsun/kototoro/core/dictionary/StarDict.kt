package org.skepsun.kototoro.core.dictionary

/** A stable snapshot. Implementations must return exactly [length] bytes or fail. */
interface DictionaryFile {
    val size: Long
    fun read(offset: Long, length: Int): ByteArray
}

data class StarDictInfo(val name: String, val words: Int, val indexSize: Int, val types: String?)

/** StarDict 2.4.2/3.0.0, 32-bit offsets, UTF-8 text, phonetics and HTML. All offsets are big endian. */
object StarDict {
    const val MAX_INFO = 64 * 1024
    const val MAX_INDEX = 32 * 1024 * 1024
    const val MAX_DATA = 256 * 1024 * 1024
    const val MAX_WORD_BYTES = 255
    private const val MAX_WORDS = 1_000_000
    private const val MAX_ARTICLE = 64 * 1024

    fun info(bytes: ByteArray): StarDictInfo {
        require(bytes.size in 1..MAX_INFO)
        val header = bytes.utf8()
        require(header.none { it.isISOControl() && it !in "\r\n\t" })
        val lines = header.lineSequence().iterator()
        require(lines.next() == "StarDict's dict ifo file")
        require(lines.hasNext() && lines.next() in listOf("version=2.4.2", "version=3.0.0"))
        val fields = mutableMapOf<String, String>()
        for (line in lines) {
            if (line.isEmpty()) continue
            val split = line.indexOf('=')
            require(split > 0 && fields.size < 128)
            val key = line.substring(0, split)
            require(key != "version" && fields.put(key, line.substring(split + 1)) == null)
        }
        require(fields["idxoffsetbits"] in listOf(null, "32"))
        val name = fields["bookname"].orEmpty()
        require(name.isNotBlank() && name.length <= 256 && name.none { it.isISOControl() })
        fun number(key: String): Int {
            val value = requireNotNull(fields[key])
            require(value.length in 1..10 && value.all { it in '0'..'9' })
            return value.toInt()
        }
        val words = number("wordcount")
        val size = number("idxfilesize")
        require(words in 1..MAX_WORDS && size in words * 10..MAX_INDEX)
        val types = fields["sametypesequence"]
        require(types == null || (types.length in 1..16 && types.all { it in "mth" }))
        return StarDictInfo(name, words, size, types)
    }

    /** Build a four-byte position per headword. Read each bounded article before publishing an import. */
    fun validate(
        info: StarDictInfo, index: DictionaryFile, data: DictionaryFile,
        checkActive: () -> Unit, writePosition: (Int) -> Unit,
    ) {
        require(index.size == info.indexSize.toLong() && data.size in 1..MAX_DATA.toLong())
        var position = 0
        var previous = byteArrayOf()
        var total = 0L
        repeat(info.words) {
            checkActive()
            val entry = entry(index, position, data.size)
            require(compare(previous, entry.key) < 0) { "Duplicate or unsorted headword" }
            previous = entry.key
            total += entry.length
            require(total <= MAX_DATA) // overlapping references cannot amplify work without bound
            article(data.read(entry.offset, entry.length), info.types) { _, _ -> }
            writePosition(position)
            position += entry.key.size + 9
        }
        require(position == info.indexSize)
    }

    /** Exact, case-sensitive lookup. The companion positions file is generated from this immutable index. */
    fun lookup(
        info: StarDictInfo, index: DictionaryFile, data: DictionaryFile, positions: DictionaryFile,
        word: String, htmlToText: (String) -> String,
    ): String? {
        if (word.length !in 1..MAX_WORD_BYTES) return null
        val key = word.encodeToByteArray()
        if (key.size > MAX_WORD_BYTES) return null
        require(index.size == info.indexSize.toLong() && positions.size == info.words * 4L)
        var low = 0
        var high = info.words
        while (low < high) {
            val mid = (low + high) ushr 1
            val offset = positions.read(mid * 4L, 4).uint(0)
            require(offset < index.size)
            val entry = entry(index, offset.toInt(), data.size)
            val cmp = compare(entry.key, key)
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid
                else -> return buildList {
                    article(data.read(entry.offset, entry.length), info.types) { type, value ->
                        add(if (type == 'h') htmlToText(value) else value)
                    }
                }.joinToString("\n").trim()
            }
        }
        return null
    }

    private data class Entry(val key: ByteArray, val offset: Long, val length: Int)

    private fun entry(index: DictionaryFile, position: Int, dataSize: Long): Entry {
        val remaining = index.size - position
        require(remaining >= 10 && position >= 0)
        val bytes = index.read(position.toLong(), minOf(remaining, MAX_WORD_BYTES + 9L).toInt())
        val end = bytes.indexOf(0)
        require(end in 1..MAX_WORD_BYTES && end + 9 <= bytes.size)
        val key = bytes.copyOf(end)
        require(key.utf8().none { it.isISOControl() })
        val offset = bytes.uint(end + 1)
        val length = bytes.uint(end + 5)
        require(length in 1..MAX_ARTICLE.toLong() && offset + length <= dataSize)
        return Entry(key, offset, length.toInt())
    }

    private inline fun article(bytes: ByteArray, types: String?, emit: (Char, String) -> Unit) {
        var position = 0
        var field = 0
        do {
            require(field < 16)
            val type = if (types == null) bytes[position++].toInt().toChar() else types[field]
            require(type in "mth")
            val start = position
            while (position < bytes.size && bytes[position] != 0.toByte()) position++
            val lastImplicit = types != null && field == types.lastIndex
            require(if (lastImplicit) position == bytes.size else position < bytes.size)
            val text = bytes.decodeToString(start, position, throwOnInvalidSequence = true)
            require(text.none { it.isISOControl() && it !in "\t\r\n" })
            emit(type, text)
            if (!lastImplicit) position++
            field++
        } while (if (types == null) position < bytes.size else field < types.length)
        require(position == bytes.size)
    }

    // StarDict sorts by ASCII case-insensitive bytes first, then strcmp to break ties.
    private fun compare(left: ByteArray, right: ByteArray): Int {
        var tie = 0
        for (i in 0 until minOf(left.size, right.size)) {
            val a = left[i].toInt() and 255
            val b = right[i].toInt() and 255
            val diff = foldAscii(a) - foldAscii(b)
            if (diff != 0) return diff
            if (tie == 0) tie = a - b
        }
        return if (left.size == right.size) tie else left.size - right.size
    }

    private fun foldAscii(value: Int) = if (value in 65..90) value + 32 else value
    private fun ByteArray.utf8() = decodeToString(throwOnInvalidSequence = true)
    private fun ByteArray.uint(start: Int): Long {
        var value = 0L
        repeat(4) { value = value * 256 + (this[start + it].toInt() and 255) }
        return value
    }
}
