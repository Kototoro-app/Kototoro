package org.skepsun.kototoro.sync.lan

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.sync.google.data.model.SyncHistory

/**
 * The LAN protocol deliberately does not accept a Drive snapshot. Transport adapters may call this
 * codec only after authenticating the peer. These identities refer to already-configured online
 * sources, and are never instructions to install a source, open a URL, or download a file.
 */
@Serializable
data class LanProgressBatch(
    val version: Int,
    val entries: List<LanProgressEntry>,
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

@Serializable
data class LanProgressEntry(
    val source: String,
    val publicUrl: String,
    val progress: SyncHistory,
)

object LanProgressCodec {
    const val MAX_BYTES = 512 * 1024
    const val MAX_ENTRIES = 1_000

    private val json = Json { encodeDefaults = true }
    // A URL is an identity hint, not a request destination. Do not accept local file URLs,
    // userinfo, queries or fragments in v1. Local/private providers are additionally excluded
    // by the domain adapter before export; the receiver resolves against its own sources.
    private val urlPattern = Regex("""https?://[A-Za-z0-9.-]+(?::[0-9]{1,5})?/(?:[^\s?#\\%]|%[a-fA-F0-9]{2})*""")
    private val sourcePattern = Regex("[A-Za-z0-9_.:-]{1,200}")

    fun isSupportedIdentity(source: String, publicUrl: String): Boolean =
        sourcePattern.matches(source) && publicUrl.length in 1..2048 &&
            urlPattern.matches(publicUrl) && publicUrl.all { it in '!'..'~' }

    fun isSupportedProgress(progress: SyncHistory): Boolean =
        progress.updatedAt > 0 && progress.createdAt >= 0 && progress.deletedAt >= 0 &&
            progress.page >= 0 && progress.chaptersCount >= 0 &&
            progress.scroll.isFinite() && progress.percent.isFinite()

    fun encode(batch: LanProgressBatch): ByteArray {
        validate(batch)
        return json.encodeToString(LanProgressBatch.serializer(), batch).encodeToByteArray()
            .also { require(it.size <= MAX_BYTES) }
    }

    fun decode(bytes: ByteArray): LanProgressBatch {
        require(bytes.size in 1..MAX_BYTES)
        return json.decodeFromString(LanProgressBatch.serializer(), bytes.decodeToString(throwOnInvalidSequence = true))
            .also(::validate)
    }

    private fun validate(batch: LanProgressBatch) {
        require(batch.version == LanProgressBatch.CURRENT_VERSION)
        require(batch.entries.size <= MAX_ENTRIES)
        val keys = HashSet<Pair<String, String>>()
        batch.entries.forEach { entry ->
            require(isSupportedIdentity(entry.source, entry.publicUrl))
            require(keys.add(entry.source to entry.publicUrl))
            require(isSupportedProgress(entry.progress))
        }
    }
}
