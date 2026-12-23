package org.skepsun.kototoro.ios

import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.subtitleAssetCacheKey

/** A bounded, device-local history of nonzero offsets. Only opaque SHA-256 keys enter storage. */
class IosSubtitleOffsets private constructor() {
    private val records = LinkedHashMap<String, Long>()

    fun offset(key: String): Long = records[key] ?: 0L

    fun remember(key: String, offsetMillis: Long) {
        if (!keyPattern.matches(key) || offsetMillis !in -600_000L..600_000L) return
        records.remove(key)
        if (offsetMillis != 0L) records[key] = offsetMillis
        while (records.size > 128) records.remove(records.keys.first())
    }

    fun encode(): String = records.entries.joinToString("\n") { (key, value) -> "$key\t$value" }

    companion object {
        private val keyPattern = Regex("[0-9a-f]{64}")

        /** Length framing prevents ambiguity; identifiers and URLs are never persisted. */
        fun key(parts: List<String>): String? {
            if (parts.isEmpty() || parts.size > 16 || parts.any { it.isBlank() || it.length > 8192 }) return null
            val framed = buildString { parts.forEach { append(it.length).append(':').append(it) } }
            return subtitleAssetCacheKey(SubtitleAsset("identity", framed.encodeToByteArray()))
        }

        fun decode(text: String): IosSubtitleOffsets = IosSubtitleOffsets().apply {
            if (text.length > 16_384) return@apply
            for (line in text.lineSequence()) {
                val key = line.substringBefore('\t')
                val value = line.substringAfter('\t', "").toLongOrNull() ?: continue
                remember(key, value)
            }
        }
    }
}
