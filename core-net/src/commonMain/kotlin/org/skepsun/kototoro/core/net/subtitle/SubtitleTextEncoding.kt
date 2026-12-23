package org.skepsun.kototoro.core.net.subtitle

private enum class SubtitleTextEncoding {
    UTF8, UTF16LE, UTF16BE, GB18030, BIG5,
}

/**
 * Validate and convert a standalone subtitle to canonical UTF-8 without lossy replacement.
 * Supports SRT, WebVTT, ASS and SSA. ASS/SSA text styles are kept; embedded fonts/graphics and
 * external media/command events are intentionally outside the standalone-text format boundary.
 */
fun normalizeSubtitleAsset(
    asset: SubtitleAsset,
    encoding: String? = null,
    languageHint: String? = null,
): SubtitleAsset {
    val bytes = asset.bytes
    checkSubtitleAssetSize(bytes)
    val bom = when {
        bytes.startsWithBytes(0xef, 0xbb, 0xbf) -> SubtitleTextEncoding.UTF8
        bytes.startsWithBytes(0xff, 0xfe) -> SubtitleTextEncoding.UTF16LE
        bytes.startsWithBytes(0xfe, 0xff) -> SubtitleTextEncoding.UTF16BE
        else -> null
    }
    val explicit = encoding?.trim()?.uppercase()?.let {
        when (it) {
            "UTF-8" -> SubtitleTextEncoding.UTF8
            "UTF-16LE" -> SubtitleTextEncoding.UTF16LE
            "UTF-16BE" -> SubtitleTextEncoding.UTF16BE
            "GB18030" -> SubtitleTextEncoding.GB18030
            "BIG5" -> SubtitleTextEncoding.BIG5
            else -> unsupportedSubtitle()
        }
    }
    if (explicit != null || bom != null) {
        if (explicit != null && bom != null && explicit != bom) unsupportedSubtitle()
        val text = decodeSubtitleText(bytes, explicit ?: checkNotNull(bom), bom != null) ?: unsupportedSubtitle()
        return normalizedSubtitleAsset(asset.fileName, text)
    }
    // Every subtitle format needs ASCII digits or keywords, so UTF-16 always contains NUL bytes here,
    // while no supported UTF-8 or legacy subtitle may. BOM-less UTF-16 is never guessed: a structurally
    // valid reading only sends the untouched bytes to the explicit encoding choice.
    if (bytes.any { it == 0.toByte() }) {
        var oversize = false
        for (utf16 in listOf(SubtitleTextEncoding.UTF16LE, SubtitleTextEncoding.UTF16BE)) {
            val text = decodeSubtitleText(bytes, utf16, false) ?: continue
            try {
                normalizedSubtitleAsset(asset.fileName, text)
            } catch (error: SubtitleProviderException) {
                // The wrong byte order and binary data may exceed the line limit too, as they have no
                // line breaks. Only believe a reading that starts as a subtitle.
                if (error.reason == SubtitleProviderFailure.OVERSIZE && startsLikeSubtitle(text)) oversize = true
                continue
            }
            subtitleFailure(SubtitleProviderFailure.ENCODING_REQUIRED)
        }
        subtitleFailure(if (oversize) SubtitleProviderFailure.OVERSIZE else SubtitleProviderFailure.UNSUPPORTED)
    }
    // A valid UTF-8 document must not be reinterpreted as a legacy charset if its format is invalid.
    decodeSubtitleText(bytes, SubtitleTextEncoding.UTF8, false)?.let {
        return normalizedSubtitleAsset(asset.fileName, it)
    }
    // A provider's language label is not proof of encoding. It only orders inspection; if both
    // strict decoders produce different plausible subtitles, ask the user instead of guessing.
    val encodings = if (normalizeSubtitleLanguage(languageHint) == "zh-Hant") {
        listOf(SubtitleTextEncoding.BIG5, SubtitleTextEncoding.GB18030)
    } else {
        listOf(SubtitleTextEncoding.GB18030, SubtitleTextEncoding.BIG5)
    }
    var viable: SubtitleAsset? = null
    for (legacy in encodings) {
        val text = decodeSubtitleText(bytes, legacy, false) ?: continue
        val decoded = try {
            normalizedSubtitleAsset(asset.fileName, text)
        } catch (error: SubtitleProviderException) {
            if (error.reason != SubtitleProviderFailure.UNSUPPORTED) throw error
            continue
        }
        val prior = viable
        if (prior != null && !prior.bytes.contentEquals(decoded.bytes)) {
            subtitleFailure(SubtitleProviderFailure.ENCODING_REQUIRED)
        }
        viable = decoded
    }
    return viable ?: unsupportedSubtitle()
}

internal fun checkSubtitleAssetSize(bytes: ByteArray) {
    if (bytes.isEmpty()) subtitleFailure(SubtitleProviderFailure.INVALID_RESPONSE)
    if (bytes.size > MAX_ONLINE_SUBTITLE_BYTES) subtitleFailure(SubtitleProviderFailure.OVERSIZE)
}

internal fun unsupportedSubtitle(): Nothing = subtitleFailure(SubtitleProviderFailure.UNSUPPORTED)

private fun ByteArray.startsWithBytes(vararg prefix: Int): Boolean =
    size >= prefix.size && prefix.indices.all { (this[it].toInt() and 255) == prefix[it] }

private fun decodeSubtitleText(bytes: ByteArray, encoding: SubtitleTextEncoding, hasBom: Boolean): String? =
    try {
        when (encoding) {
            SubtitleTextEncoding.UTF8 -> bytes.decodeToString(
                startIndex = if (hasBom) 3 else 0,
                throwOnInvalidSequence = true,
            )
            SubtitleTextEncoding.UTF16LE, SubtitleTextEncoding.UTF16BE -> {
                val first = if (hasBom) 2 else 0
                if (bytes.size % 2 != 0) null else buildString((bytes.size - first) / 2) {
                    val littleEndian = encoding == SubtitleTextEncoding.UTF16LE
                    for (i in first until bytes.size step 2) {
                        val a = bytes[i].toInt() and 255
                        val b = bytes[i + 1].toInt() and 255
                        append((if (littleEndian) a or (b shl 8) else (a shl 8) or b).toChar())
                    }
                }
            }
            SubtitleTextEncoding.GB18030, SubtitleTextEncoding.BIG5 -> {
                val gb18030 = encoding == SubtitleTextEncoding.GB18030
                if (!bytes.isLegacySubtitleByteSequence(gb18030)) null else {
                    decodeLegacySubtitleText(bytes, if (gb18030) "GB18030" else "Big5")
                        ?.takeUnless { '\uFFFD' in it }
                }
            }
        }
    } catch (_: Exception) {
        null
    }

/** Filter out malformed/truncated legacy streams even on system decoders with permissive defaults. */
private fun ByteArray.isLegacySubtitleByteSequence(gb18030: Boolean): Boolean {
    var pos = 0
    while (pos < size) {
        val first = this[pos++].toInt() and 255
        if (first <= 0x7f) continue
        if (first !in 0x81..0xfe || pos == size) return false
        val second = this[pos++].toInt() and 255
        if (gb18030 && second in 0x30..0x39) {
            if (pos + 1 >= size || (this[pos].toInt() and 255) !in 0x81..0xfe ||
                (this[pos + 1].toInt() and 255) !in 0x30..0x39
            ) return false
            pos += 2
        } else if (gb18030) {
            if (second !in 0x40..0xfe || second == 0x7f) return false
        } else if (second !in 0x40..0x7e && second !in 0xa1..0xfe) {
            return false
        }
    }
    return true
}

internal expect fun decodeLegacySubtitleText(bytes: ByteArray, encoding: String): String?
