package org.skepsun.kototoro.video.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.MimeTypes
import java.io.InputStream
import java.nio.charset.StandardCharsets
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.MAX_ONLINE_SUBTITLE_BYTES

/**
 * Pure validation/name rules for user-picked local subtitle files.
 * Content sniffing wins over the provider-supplied MIME type: providers commonly report
 * .srt/.vtt documents as text/plain or application/octet-stream.
 *
 * Alignment with Media3 1.9.3 parsers:
 * - WebVTT accepts UTF-8 (optionally with a UTF-8 BOM) whose first line is a valid WEBVTT header;
 *   leading whitespace/blank lines and UTF-16 bytes fail in Media3.
 * - SubRip accepts UTF-8 or UTF-16 with a BOM, requires a standalone numeric cue index followed by
 *   a timing line, and only supports comma milliseconds with exactly three digits.
 * - BOM-less UTF-16/UTF-32 cannot be parsed by Media3 and is rejected.
 *
 * Bytes are decoded only for inspection; the original file is never transcoded.
 */
internal object LocalSubtitleInspector {
    const val MAX_SNIFF_BYTES = 64 * 1024

    private val srtIndexLine = Regex("""\d+""")
    private val srtTimingLine = Regex(
        """[ \t]*(?:(?:\d+):)?\d+:\d+(?:,\d{3})?[ \t]*-->[ \t]*(?:(?:\d+):)?\d+:\d+(?:,\d{3})?[ \t]*""",
    )
    private val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    sealed interface Inspection {
        data class Valid(val mimeType: String) : Inspection
        data object Empty : Inspection
        data object Unsupported : Inspection
    }

    fun inspect(bytes: ByteArray): Inspection {
        if (bytes.isEmpty()) return Inspection.Empty
        if (bytes.startsWith(utf16LeBom)) {
            return inspectUtf16Subrip(bytes, 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.startsWith(utf16BeBom)) {
            return inspectUtf16Subrip(bytes, 2, StandardCharsets.UTF_16BE)
        }
        // NUL never appears in valid UTF-8 text; it indicates BOM-less UTF-16/32, which Media3
        // either rejects or parses as zero cues.
        if (bytes.any { it == 0.toByte() }) return Inspection.Unsupported
        val offset = if (bytes.startsWith(utf8Bom)) utf8Bom.size else 0
        val text = String(bytes, offset, bytes.size - offset, StandardCharsets.UTF_8)
        if (text.isBlank()) return Inspection.Empty
        if (hasValidWebvttHeader(text)) {
            return Inspection.Valid(MimeTypes.TEXT_VTT)
        }
        if (hasSrtCue(text)) {
            return Inspection.Valid(MimeTypes.APPLICATION_SUBRIP)
        }
        return Inspection.Unsupported
    }

    private fun inspectUtf16Subrip(bytes: ByteArray, offset: Int, charset: java.nio.charset.Charset): Inspection {
        val text = String(bytes, offset, bytes.size - offset, charset)
        if (text.isBlank()) return Inspection.Empty
        // Media3's WebVTT parser is UTF-8 only, while SubRip detects the UTF-16 BOM itself.
        return if (hasSrtCue(text)) {
            Inspection.Valid(MimeTypes.APPLICATION_SUBRIP)
        } else {
            Inspection.Unsupported
        }
    }

    private fun hasValidWebvttHeader(text: String): Boolean {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        return firstLine == "WEBVTT" ||
            firstLine.startsWith("WEBVTT ") ||
            firstLine.startsWith("WEBVTT\t")
    }

    private fun hasSrtCue(text: String): Boolean {
        val lines = text.lineSequence().toList()
        var index = 0
        while (index < lines.size) {
            val line = lines[index++]
            if (line.isEmpty()) continue
            if (!srtIndexLine.matches(line) || line.toIntOrNull() == null) continue
            if (index >= lines.size) return false
            val timingLine = lines[index++]
            if (srtTimingLine.matches(timingLine)) {
                return true
            }
        }
        return false
    }

    fun displayLabel(displayName: String?, fallback: String): String {
        val raw = displayName?.trim()?.takeIf(String::isNotEmpty)
        val base = raw
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: return fallback
        val withoutExtension = listOf(".vtt", ".srt", ".ass", ".ssa").firstOrNull { base.endsWith(it, ignoreCase = true) }
            ?.let { base.dropLast(it.length) }
            ?: base
        return withoutExtension.trim().takeIf(String::isNotEmpty) ?: fallback
    }

    fun hasSupportedExtension(fileName: String?): Boolean {
        val name = fileName?.trim() ?: return false
        return listOf(".vtt", ".srt", ".ass", ".ssa").any { name.endsWith(it, ignoreCase = true) }
    }

    fun readPrefix(input: InputStream, limit: Int = MAX_SNIFF_BYTES): ByteArray {
        require(limit > 0)
        val buffer = ByteArray(limit)
        var total = 0
        while (total < limit) {
            val read = input.read(buffer, total, limit - total)
            if (read < 0) break
            if (read == 0) {
                val next = input.read()
                if (next < 0) break
                buffer[total++] = next.toByte()
            } else total += read
        }
        return if (total == buffer.size) buffer else buffer.copyOf(total)
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) {
            if (this[i] != prefix[i]) return false
        }
        return true
    }
}

internal sealed interface LocalSubtitleImportResult {
    data class Valid(val mimeType: String, val label: String) : LocalSubtitleImportResult
    data object Empty : LocalSubtitleImportResult
    data object Unsupported : LocalSubtitleImportResult
    data object Unreadable : LocalSubtitleImportResult
}

internal object LocalSubtitleFileLoader {
    /** The original provider/file bytes are read once, bounded, and held only until validation/encoding selection. */
    fun loadRaw(context: Context, uri: Uri, fallbackLabel: String): SubtitleAsset? {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(resolver, uri)
            ?: runCatching { uri.lastPathSegment?.let(Uri::decode) }.getOrNull()
            ?: fallbackLabel
        val bytes = resolver.openInputStream(uri)?.use {
            LocalSubtitleInspector.readPrefix(it, MAX_ONLINE_SUBTITLE_BYTES + 1)
        } ?: return null
        return SubtitleAsset(displayName.substringAfterLast('/').substringAfterLast('\\'), bytes)
    }

    fun load(context: Context, uri: Uri, fallbackLabel: String): LocalSubtitleImportResult {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(resolver, uri)
        val uriName = runCatching { uri.lastPathSegment?.let(Uri::decode) }.getOrNull()
            ?.takeIf(LocalSubtitleInspector::hasSupportedExtension)
        val label = LocalSubtitleInspector.displayLabel(displayName ?: uriName, fallbackLabel)
        val prefix = try {
            resolver.openInputStream(uri)?.use { input -> LocalSubtitleInspector.readPrefix(input) }
                ?: return LocalSubtitleImportResult.Unreadable
        } catch (error: Exception) {
            return LocalSubtitleImportResult.Unreadable
        }
        return when (val inspection = LocalSubtitleInspector.inspect(prefix)) {
            is LocalSubtitleInspector.Inspection.Valid -> LocalSubtitleImportResult.Valid(inspection.mimeType, label)
            LocalSubtitleInspector.Inspection.Empty -> LocalSubtitleImportResult.Empty
            LocalSubtitleInspector.Inspection.Unsupported -> LocalSubtitleImportResult.Unsupported
        }
    }

    private fun queryDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? =
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0) null else cursor.getString(column)
            }
        }.getOrNull()?.trim()?.takeIf(String::isNotEmpty)
}
