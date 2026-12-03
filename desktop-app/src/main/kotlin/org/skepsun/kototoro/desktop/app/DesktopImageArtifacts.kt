package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest

/** Validate immutable image blobs before publishing a persisted cache hit. */
/**
 * Blobs this process already hashed, with the size and modification time they had afterwards. A re-read page whose
 * file is unchanged since then skips the full SHA-256 pass: hashing every hit made page turns and chapter switches
 * cost a read of each image on top of the decode.
 */
private val verifiedBlobs = java.util.concurrent.ConcurrentHashMap<Path, Pair<Long, FileTime>>()
private const val VERIFIED_BLOB_LIMIT = 2048

internal suspend fun verifiedImagePath(directory: Path, relativePath: String, sha256: String, byteSize: Long): Path? {
    if (!sha256.matches(Regex("[0-9a-f]{64}")) || relativePath != "$sha256.img" || byteSize <= 0) return null
    val path = directory.resolve(relativePath)
    val context = currentCoroutineContext()
    try {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != byteSize) return null
        verifiedBlobs[path]?.let { (size, modified) ->
            if (size == byteSize && Files.getLastModifiedTime(path) == modified) {
                stampVerified(path, byteSize)
                return path
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        context.ensureActive()
        val valid = imageHex(digest.digest()) == sha256
        // Access time is unreliable on Windows, so a verified hit stamps the blob's modification time instead: the
        // image budget evicts by last modification and would otherwise treat a re-read page as the oldest one.
        if (valid) stampVerified(path, byteSize)
        return path.takeIf { valid }
    } catch (_: IOException) { return null }
}

private fun stampVerified(path: Path, byteSize: Long) {
    runCatching { Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis())) }
    runCatching {
        if (verifiedBlobs.size >= VERIFIED_BLOB_LIMIT) verifiedBlobs.clear()
        verifiedBlobs[path] = byteSize to Files.getLastModifiedTime(path)
    }
}

internal fun imageKey(bytes: ByteArray): String = imageHex(MessageDigest.getInstance("SHA-256").digest(bytes))
internal fun imageHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
