package org.skepsun.kototoro.core.net.subtitle

private const val MAX_LINES = 200_000
private const val MAX_LINE_LENGTH = 65_536
private const val MAX_CUES = 25_000
private const val MAX_TIMESTAMP = 3_599_999_999_999L // 999999:59:59.999
private const val MAX_OFFSET = 86_400_000L // one day in either direction

private enum class Format(val extension: String) {
    SRT("srt"), VTT("vtt"), ASS("ass"), SSA("ssa"),
}

private data class Cue(
    val firstLine: Int,
    val lastLine: Int,
    val timingLine: Int,
    val beginRange: IntRange,
    val endRange: IntRange,
    val begin: Long,
    val end: Long,
    val displayed: Boolean = true,
)

private data class SubtitleDocument(val format: Format, val lines: List<String>, val cues: List<Cue>)

/** Shift normalized UTF-8 media time. Positive offsets delay subtitles. The input is not mutated. */
fun shiftSubtitleAsset(asset: SubtitleAsset, offsetMillis: Long): SubtitleAsset {
    checkSubtitleAssetSize(asset.bytes)
    if (offsetMillis !in -MAX_OFFSET..MAX_OFFSET) unsupportedSubtitle()
    val text = try {
        asset.bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    } catch (_: Exception) {
        unsupportedSubtitle()
    }
    val document = parseSubtitle(text, asset.fileName)
    if (offsetMillis == 0L) return makeSubtitleAsset(asset.fileName, canonicalSubtitleText(text, document), document.format)
    val offset = when (document.format) {
        // ASS/SSA timestamps have centisecond precision. Round the offset once so cue lengths
        // remain unchanged (except when clipping at zero).
        Format.ASS, Format.SSA -> ((offsetMillis + if (offsetMillis > 0) 5 else -5) / 10) * 10
        else -> offsetMillis
    }
    if (offset == 0L) return makeSubtitleAsset(asset.fileName, text, document.format)
    val shifted = buildString(text.length) {
        var lineIndex = 0
        var visible = 0
        fun appendLineAt(index: Int, line: String) {
            append(line)
            if (index < document.lines.lastIndex) append('\n')
        }
        for (cue in document.cues) {
            while (lineIndex < cue.firstLine) {
                appendLineAt(lineIndex, document.lines[lineIndex])
                lineIndex++
            }
            val begin = (cue.begin + offset).coerceAtLeast(0)
            val end = cue.end + offset
            if (end > begin || !cue.displayed && end == begin) {
                if (end > MAX_TIMESTAMP) unsupportedSubtitle()
                if (cue.displayed) visible++
                for (index in cue.firstLine..cue.lastLine) {
                    val line = document.lines[index]
                    val output = when {
                        index == cue.timingLine -> line.replaceTimes(cue, begin, end, document.format)
                        document.format == Format.SRT && index == cue.firstLine -> visible.toString()
                        document.format == Format.VTT && index > cue.timingLine ->
                            shiftWebVttText(line, offset, begin, end)
                        else -> line
                    }
                    appendLineAt(index, output)
                }
            }
            lineIndex = cue.lastLine + 1
        }
        if (visible == 0) subtitleFailure(SubtitleProviderFailure.NOT_FOUND)
        while (lineIndex < document.lines.size) {
            appendLineAt(lineIndex, document.lines[lineIndex])
            lineIndex++
        }
    }
    // Check the expanded output too, rather than letting renumbering/timestamps exceed cache limits.
    return normalizedSubtitleAsset(asset.fileName, shifted)
}

internal fun normalizedSubtitleAsset(fileName: String, text: String): SubtitleAsset {
    val bytes = encodeSubtitle(text)
    val document = parseSubtitle(text, fileName)
    val canonical = canonicalSubtitleText(text, document)
    return SubtitleAsset(safeSubtitleName(fileName, document.format), if (canonical == text) bytes else encodeSubtitle(canonical))
}

private fun makeSubtitleAsset(fileName: String, text: String, format: Format): SubtitleAsset =
    SubtitleAsset(safeSubtitleName(fileName, format), encodeSubtitle(text))

private fun canonicalSubtitleText(text: String, document: SubtitleDocument): String {
    if (document.format != Format.SRT) return text
    // Media3 also accepts two-component SRT timestamps and omitted milliseconds. Write the
    // full portable form for downstream clients, only touching unusual timing rows. Players also
    // need an index before every timing row; if any is missing, number all cues consistently.
    val renumber = document.cues.any { it.timingLine == it.firstLine }
    var canonical: MutableList<String>? = null
    for ((number, cue) in document.cues.withIndex()) {
        val begin = formatSubtitleTime(cue.begin, Format.SRT)
        val end = formatSubtitleTime(cue.end, Format.SRT)
        val timing = "$begin --> $end"
        if (renumber || document.lines[cue.timingLine].trim() != timing) {
            val output = canonical ?: document.lines.toMutableList().also { canonical = it }
            output[cue.timingLine] = timing
            if (renumber) {
                val index = (number + 1).toString()
                if (cue.timingLine == cue.firstLine) {
                    output[cue.timingLine] = "$index\n$timing"
                } else {
                    output[cue.firstLine] = index
                }
            }
        }
    }
    if (renumber && document.lines.size + document.cues.count { it.timingLine == it.firstLine } > MAX_LINES) {
        subtitleFailure(SubtitleProviderFailure.OVERSIZE)
    }
    return canonical?.joinToString("\n") ?: text
}

private fun encodeSubtitle(text: String): ByteArray {
    if (text.length > MAX_ONLINE_SUBTITLE_BYTES) subtitleFailure(SubtitleProviderFailure.OVERSIZE)
    val bytes = try {
        text.encodeToByteArray(throwOnInvalidSequence = true)
    } catch (_: Exception) {
        unsupportedSubtitle()
    }
    if (bytes.size > MAX_ONLINE_SUBTITLE_BYTES) subtitleFailure(SubtitleProviderFailure.OVERSIZE)
    return bytes
}

private fun safeSubtitleName(fileName: String, format: Format): String {
    val label = fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        .take(300)
        .map { ch -> if (ch.isLetterOrDigit() || ch in " ._()-") ch else '_' }
        .joinToString("").trim().trim('.').take(100).trim().ifBlank { "Subtitle" }
    return "$label.${format.extension}"
}

private fun parseSubtitle(text: String, fileName: String): SubtitleDocument {
    if (text.isEmpty() || text.any { it.isISOControl() && it !in "\t\n\r" }) unsupportedSubtitle()
    val lines = text.lineSequence().take(MAX_LINES + 1).toList()
    if (lines.size > MAX_LINES || lines.any { it.length > MAX_LINE_LENGTH }) {
        subtitleFailure(SubtitleProviderFailure.OVERSIZE)
    }
    val first = lines.first().trimEnd()
    return when {
        first == "WEBVTT" || first.startsWith("WEBVTT ") || first.startsWith("WEBVTT\t") ->
            SubtitleDocument(Format.VTT, lines, parseBlocks(lines, vtt = true))
        lines.firstOrNull { it.isNotBlank() && !it.trimStart().startsWith(';') }
            ?.trim()?.lowercase() == "[script info]" -> parseAss(lines, fileName)
        else -> SubtitleDocument(Format.SRT, lines, parseBlocks(lines, vtt = false))
    }
}

private const val SRT_TIMESTAMP = "(?:[0-9]{1,6}:)?[0-9]{1,2}:[0-9]{1,2}(?:,[0-9]{3})?"
private val srtTiming = Regex("""^[ \t]*($SRT_TIMESTAMP)[ \t]*-->[ \t]*($SRT_TIMESTAMP)[ \t]*$""")
private const val FULL_SRT_TIMESTAMP = "[0-9]{1,6}:[0-9]{1,2}:[0-9]{1,2},[0-9]{3}"
private val fullSrtTiming = Regex("[ \t]*$FULL_SRT_TIMESTAMP[ \t]*-->[ \t]*$FULL_SRT_TIMESTAMP[ \t]*")
private const val VTT_TIMESTAMP = "(?:[0-9]{1,6}:)?[0-9]{2}:[0-9]{2}\\.[0-9]{3}"
private val vttTiming = Regex("""^[ \t]*($VTT_TIMESTAMP)[ \t]+-->[ \t]+($VTT_TIMESTAMP)(?:[ \t]+[^\r\n]*)?$""")
private val vttTextTiming = Regex("<($VTT_TIMESTAMP)>")

private fun parseBlocks(lines: List<String>, vtt: Boolean): List<Cue> {
    val result = mutableListOf<Cue>()
    val timing = if (vtt) vttTiming else srtTiming
    // WebVTT header metadata (e.g. X-TIMESTAMP-MAP) is not cue data.
    var i = if (vtt) lines.indexOfFirst(String::isBlank).takeIf { it >= 1 } ?: unsupportedSubtitle() else 0
    while (i < lines.size) {
        if (lines[i].isBlank()) {
            i++
            continue
        }
        val first = i
        while (i < lines.size && lines[i].isNotBlank()) i++
        val last = i - 1
        val head = lines[first].trim()
        if (vtt && (head == "NOTE" || head.startsWith("NOTE ") || head.startsWith("NOTE\t") ||
                    head == "STYLE" || head == "REGION")
        ) continue
        val direct = timing.matchEntire(lines[first])
        if (!vtt && direct == null && !head.isSubRipIndex()) unsupportedSubtitle()
        val timingLine = if (direct != null) first else first + 1
        if (timingLine >= last) unsupportedSubtitle()
        val match = direct ?: timing.matchEntire(lines[timingLine]) ?: unsupportedSubtitle()
        if (vtt && timingLine != first && "-->" in head) unsupportedSubtitle()
        val a = match.groupValues[1]
        val b = match.groupValues[2]
        val start = subtitleTimestamp(a)
        val end = subtitleTimestamp(b)
        val mergedCue = (timingLine + 1..last).any { line ->
            if (vtt) timing.matches(lines[line]) else isMergedSubRipCue(lines, first, timingLine, line)
        }
        if (end <= start || mergedCue) unsupportedSubtitle()
        val aIndex = lines[timingLine].indexOf(a)
        val bIndex = lines[timingLine].indexOf(b, aIndex + a.length)
        result.addCue(Cue(first, last, timingLine, aIndex until aIndex + a.length, bIndex until bIndex + b.length, start, end))
    }
    if (result.isEmpty()) unsupportedSubtitle()
    return result
}

private fun String.isSubRipIndex(): Boolean = length in 1..12 && all { it in '0'..'9' }

/**
 * Tell a cue whose blank separator is missing from dialogue such as `12:30 --> 13:00`. A complete
 * timestamp pair is always a cue (players split there too). An abbreviated pair is one only below
 * the next index in a cue that is itself abbreviated, so canonical output never becomes invalid.
 */
private fun isMergedSubRipCue(lines: List<String>, first: Int, timingLine: Int, line: Int): Boolean {
    if (fullSrtTiming.matches(lines[line])) return true
    if (first == timingLine || line - 1 <= timingLine || fullSrtTiming.matches(lines[timingLine])) return false
    val previous = lines[line - 1].trim()
    return previous.isSubRipIndex() && previous.toLong() == lines[first].trim().toLong() + 1 &&
        srtTiming.matches(lines[line])
}

private val assTiming = Regex("""[0-9]{1,6}:[0-9]{2}:[0-9]{2}\.[0-9]{2}""")
private val standardAssFields =
    listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")

private fun parseAss(lines: List<String>, fileName: String): SubtitleDocument {
    val result = mutableListOf<Cue>()
    var section = ""
    var format: Format? = null
    var fields = standardAssFields
    var startColumn = 1
    var endColumn = 2
    var textColumn = 9
    for ((index, line) in lines.withIndex()) {
        val trimmed = line.trim()
        if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
            section = trimmed.lowercase()
            when (section) {
                // Attachments are outside the standalone text-only import boundary.
                "[fonts]", "[graphics]" -> unsupportedSubtitle()
                "[v4 styles]" -> if (format == null) format = Format.SSA
                "[v4+ styles]", "[v4++ styles]" -> if (format == null) format = Format.ASS
            }
            continue
        }
        val colon = line.indexOf(':')
        if (colon < 1 || trimmed.startsWith(';')) continue
        val key = line.substring(0, colon).trim().lowercase()
        if (section == "[script info]" && key == "scripttype") {
            format = when (line.substring(colon + 1).trim().lowercase()) {
                "v4.00" -> Format.SSA
                "v4.00+", "v4.00++" -> Format.ASS
                else -> unsupportedSubtitle()
            }
        }
        if (section != "[events]") continue
        when (key) {
            "format" -> {
                fields = line.substring(colon + 1).split(',', limit = 33).map { it.trim().lowercase() }
                if (fields.size > 32 || fields.any(String::isEmpty) || fields.toSet().size != fields.size) unsupportedSubtitle()
                startColumn = fields.indexOf("start")
                endColumn = fields.indexOf("end")
                textColumn = fields.indexOf("text")
                if (minOf(startColumn, endColumn, textColumn) < 0) unsupportedSubtitle()
            }
            "picture", "sound", "movie", "command" -> unsupportedSubtitle()
            "dialogue", "comment" -> {
                val columns = assFieldRanges(line, colon + 1, fields.size, textColumn)
                val a = columns[startColumn].trimSpaces(line)
                val b = columns[endColumn].trimSpaces(line)
                val aText = line.substring(a)
                val bText = line.substring(b)
                if (!assTiming.matches(aText) || !assTiming.matches(bText)) unsupportedSubtitle()
                val start = subtitleTimestamp(aText, centiseconds = true)
                val end = subtitleTimestamp(bText, centiseconds = true)
                val dialogue = key == "dialogue"
                if (end < start || dialogue && (end == start || line.substring(columns[textColumn]).isBlank())) unsupportedSubtitle()
                result.addCue(Cue(index, index, index, a, b, start, end, dialogue))
            }
        }
    }
    if (result.none(Cue::displayed)) unsupportedSubtitle()
    return SubtitleDocument(format ?: if (fileName.endsWith(".ssa", true)) Format.SSA else Format.ASS, lines, result)
}

/** Split fixed fields on both sides of the text field so unescaped dialogue commas survive. */
private fun assFieldRanges(line: String, start: Int, count: Int, textColumn: Int): List<IntRange> {
    val fields = MutableList(count) { IntRange.EMPTY }
    var left = start
    for (column in 0 until textColumn) {
        val comma = line.indexOf(',', left).takeIf { it >= 0 } ?: unsupportedSubtitle()
        fields[column] = left until comma
        left = comma + 1
    }
    var right = line.length
    for (column in count - 1 downTo textColumn + 1) {
        val comma = line.lastIndexOf(',', right - 1).takeIf { it >= left } ?: unsupportedSubtitle()
        fields[column] = comma + 1 until right
        right = comma
    }
    fields[textColumn] = left until right
    return fields
}

private fun IntRange.trimSpaces(line: String): IntRange {
    var left = first
    var right = last
    while (left <= right && line[left].isWhitespace()) left++
    while (right >= left && line[right].isWhitespace()) right--
    return left..right
}

private fun MutableList<Cue>.addCue(cue: Cue) {
    if (size == MAX_CUES) subtitleFailure(SubtitleProviderFailure.OVERSIZE)
    add(cue)
}

private fun subtitleTimestamp(value: String, centiseconds: Boolean = false): Long {
    val parts = value.split(':')
    val hour = if (parts.size == 3) parts.first().toLongOrNull() else 0
    val minute = parts[parts.size - 2].toIntOrNull()
    val end = parts.last()
    val separator = if (',' in end) ',' else '.'
    val second = end.substringBefore(separator).toIntOrNull()
    val fraction = end.substringAfter(separator, "0").toIntOrNull()
    if (hour == null || minute == null || minute !in 0..59 ||
        second == null || second !in 0..59 || fraction == null
    ) unsupportedSubtitle()
    return ((hour * 60 + minute) * 60 + second) * 1000 + fraction * if (centiseconds) 10 else 1
}

private fun String.replaceTimes(cue: Cue, begin: Long, end: Long, format: Format): String {
    val a = formatSubtitleTime(begin, format)
    val b = formatSubtitleTime(end, format)
    return if (cue.beginRange.first < cue.endRange.first) {
        replaceRange(cue.endRange, b).replaceRange(cue.beginRange, a)
    } else {
        replaceRange(cue.beginRange, a).replaceRange(cue.endRange, b)
    }
}

private fun formatSubtitleTime(millis: Long, format: Format): String {
    val hours = (millis / 3_600_000).toString()
    val minutes = (millis / 60_000 % 60).toString().padStart(2, '0')
    val seconds = (millis / 1000 % 60).toString().padStart(2, '0')
    val fraction = (millis % 1000).toString().padStart(3, '0')
    return when (format) {
        Format.SRT -> "${hours.padStart(2, '0')}:$minutes:$seconds,$fraction"
        Format.VTT -> "${hours.padStart(2, '0')}:$minutes:$seconds.$fraction"
        Format.ASS, Format.SSA -> "$hours:$minutes:$seconds.${fraction.take(2)}"
    }
}

private fun shiftWebVttText(text: String, offset: Long, begin: Long, end: Long): String =
    vttTextTiming.replace(text) { marker ->
        val shifted = subtitleTimestamp(marker.groupValues[1]) + offset
        if (shifted > begin && shifted < end) "<${formatSubtitleTime(shifted, Format.VTT)}>" else ""
    }
