package org.skepsun.kototoro.core.dictionary

/** A stable snapshot. Implementations must return exactly [length] bytes or fail. */
interface DictionaryFile {
    val size: Long
    fun read(offset: Long, length: Int): ByteArray
}

data class StarDictInfo(val name: String, val words: Int, val indexSize: Int, val types: String?, val aliases: Int = 0)

/** The chosen metadata declares synonyms but their matching file was not selected. */
class MissingStarDictSynonymsException : IllegalArgumentException("Select the matching .syn file")

/** StarDict 2.4.2/3.0.0, 32-bit offsets, UTF-8 text, phonetics and HTML. All offsets are big endian. */
object StarDict {
    const val MAX_INFO = 64 * 1024
    const val MAX_INDEX = 32 * 1024 * 1024
    const val MAX_DATA = 256 * 1024 * 1024
    // Some JMdict composite headwords exceed 255 UTF-8 bytes, despite having few characters.
    const val MAX_WORD_BYTES = 1024
    private const val MAX_WORDS = 1_000_000
    private const val MAX_ARTICLE = 64 * 1024

    fun info(bytes: ByteArray, readAliases: Boolean = true): StarDictInfo {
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
        val aliases = if (readAliases && "synwordcount" in fields) number("synwordcount") else 0
        require(aliases in 0..MAX_WORDS)
        return StarDictInfo(name, words, size, types, aliases)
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
            require(compare(previous, entry.key) <= 0) { "Unsorted headword" }
            previous = entry.key
            total += entry.length
            require(total <= MAX_DATA) // overlapping references cannot amplify work without bound
            article(data.read(entry.offset, entry.length), info.types) { _, _ -> }
            writePosition(position)
            position += entry.key.size + 9
        }
        require(position == info.indexSize)
    }

    /** .syn references the zero-based raw .idx ordinal, including duplicate headwords. */
    fun validateAliases(info: StarDictInfo, file: DictionaryFile, checkActive: () -> Unit, writePosition: (Int) -> Unit) {
        require(file.size in info.aliases * 6L..MAX_INDEX.toLong())
        var position = 0
        var previous = byteArrayOf()
        repeat(info.aliases) {
            checkActive()
            val alias = alias(file, position, info.words)
            require(compare(previous, alias.key) <= 0) { "Unsorted synonym" }
            previous = alias.key
            writePosition(position)
            position += alias.key.size + 5
        }
        require(position.toLong() == file.size)
    }

    /** Case-sensitive exact lookup; preserve primary order, then append distinct alias targets. */
    fun lookup(
        info: StarDictInfo, index: DictionaryFile, data: DictionaryFile, positions: DictionaryFile,
        word: String, aliases: DictionaryFile? = null, aliasPositions: DictionaryFile? = null,
        htmlToText: (String) -> String,
    ): String? {
        if (word.length !in 1..MAX_WORD_BYTES) return null
        val key = word.encodeToByteArray()
        if (key.size > MAX_WORD_BYTES) return null
        require(index.size == info.indexSize.toLong() && positions.size == info.words * 4L)
        fun offset(table: DictionaryFile, ordinal: Int, file: DictionaryFile): Int =
            table.read(ordinal * 4L, 4).uint(0).also { require(it < file.size) }.toInt()
        fun primary(i: Int) = entry(index, offset(positions, i, index), data.size)
        val found = linkedSetOf<String>()
        val visited = mutableSetOf<Int>()
        var length = 0
        var scanned = 0
        var truncated = false
        fun append(ordinal: Int) {
            if (!visited.add(ordinal)) return
            val record = primary(ordinal)
            val text = buildList {
                article(data.read(record.offset, record.length), info.types) { type, value ->
                    add(if (type == 'h') htmlToText(value) else value)
                }
            }.joinToString("\n").trim()
            if (text.isEmpty() || text in found) return
            if (found.size >= 32 || length + text.length + 2 > 128 * 1024) truncated = true
            else { found.add(text); length += text.length + 2 }
        }
        fun matches(count: Int, keyAt: (Int) -> ByteArray, target: (Int) -> Int) {
            var lo = 0
            var hi = count
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compare(keyAt(mid), key) < 0) lo = mid + 1 else hi = mid
            }
            while (!truncated && lo < count && compare(keyAt(lo), key) == 0) {
                if (++scanned > 256) { truncated = true; break }
                append(target(lo++))
            }
        }
        matches(info.words, { primary(it).key }, { it })
        if (aliases != null && !truncated) {
            require(aliasPositions != null && aliasPositions.size == info.aliases * 4L)
            fun synonym(i: Int) = alias(aliases, offset(aliasPositions, i, aliases), info.words)
            matches(info.aliases, { synonym(it).key }, { synonym(it).ordinal })
        }
        if (truncated) found.add("…")
        return found.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    private data class Alias(val key: ByteArray, val ordinal: Int)

    private fun alias(file: DictionaryFile, position: Int, words: Int): Alias {
        val remaining = file.size - position
        require(position >= 0 && remaining >= 6)
        val bytes = keyRecord(file, position, remaining, 5)
        val end = bytes.indexOf(0)
        require(end in 1..MAX_WORD_BYTES && end + 5 <= bytes.size)
        val key = bytes.copyOf(end)
        require(key.utf8().none { it.isISOControl() })
        val reference = bytes.uint(end + 1)
        require(reference < words) { "Invalid synonym ordinal" }
        return Alias(key, reference.toInt())
    }

    private data class Entry(val key: ByteArray, val offset: Long, val length: Int)

    private fun entry(index: DictionaryFile, position: Int, dataSize: Long): Entry {
        val remaining = index.size - position
        require(remaining >= 10 && position >= 0)
        val bytes = keyRecord(index, position, remaining, 9)
        val end = bytes.indexOf(0)
        require(end in 1..MAX_WORD_BYTES && end + 9 <= bytes.size)
        val key = bytes.copyOf(end)
        require(key.utf8().none { it.isISOControl() })
        val offset = bytes.uint(end + 1)
        val length = bytes.uint(end + 5)
        require(length in 1..MAX_ARTICLE.toLong() && offset + length <= dataSize)
        return Entry(key, offset, length.toInt())
    }

    // Short keys dominate: do not copy 1 KiB per index/alias record while scanning a real pack.
    private fun keyRecord(file: DictionaryFile, position: Int, remaining: Long, trailer: Int): ByteArray {
        val small = file.read(position.toLong(), minOf(remaining, 256L + trailer).toInt())
        val end = small.indexOf(0)
        if (remaining == small.size.toLong() || (end >= 0 && end + trailer <= small.size)) return small
        return file.read(position.toLong(), minOf(remaining, MAX_WORD_BYTES.toLong() + trailer).toInt())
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
