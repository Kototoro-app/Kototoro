package org.skepsun.kototoro.video.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.ktor.client.HttpClient
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.net.subtitle.AssrtSubtitleProvider
import org.skepsun.kototoro.core.net.subtitle.OnlineSubtitleService
import org.skepsun.kototoro.core.net.subtitle.OpenSubtitlesProvider
import org.skepsun.kototoro.core.net.subtitle.SubDlSubtitleProvider
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderId
import org.skepsun.kototoro.core.net.subtitle.subtitleAssetCacheKey
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Provider keys are device-bound ciphertext in noBackupFilesDir, never regular settings or backups. */
internal class AndroidOnlineSubtitleStore(context: Context) {
    private val context = context.applicationContext
    private val keyDirectory = File(this.context.noBackupFilesDir, "online-subtitle-credentials")
    private var sessionDirectory: File? = null
    private val timingFile = AtomicFile(File(this.context.noBackupFilesDir, "subtitle-timing-offsets"))
    private val timingKeyPattern = Regex("[0-9a-f]{64}")

    @Synchronized
    fun timingOffset(key: String): Long = synchronized(TIMING_LOCK) { readTimingOffsets()[key] ?: 0L }

    /** Only opaque SHA-256 keys and bounded nonzero offsets; no media URL, subtitle name or sync data. */
    @Synchronized
    fun writeTimingOffset(key: String, offset: Long, revision: Long) = synchronized(TIMING_LOCK) {
        require(timingKeyPattern.matches(key) && offset in -600_000L..600_000L)
        if (!TIMING_REVISIONS.accept(key, revision)) return@synchronized
        val offsets = readTimingOffsets()
        offsets.remove(key)
        if (offset != 0L) offsets[key] = offset
        while (offsets.size > 128) offsets.remove(offsets.keys.first())
        val output = timingFile.startWrite()
        try {
            output.write(offsets.entries.joinToString("\n") { it.key + "\t" + it.value }.toByteArray(Charsets.US_ASCII))
            timingFile.finishWrite(output)
        } catch (error: Exception) {
            timingFile.failWrite(output)
            throw error
        }
    }

    private fun readTimingOffsets(): LinkedHashMap<String, Long> = runCatching {
        if (timingFile.baseFile.length() > 16_384) return linkedMapOf()
        val result = linkedMapOf<String, Long>()
        timingFile.openRead().bufferedReader(Charsets.US_ASCII).useLines { lines ->
            lines.take(128).forEach { line ->
                val key = line.substringBefore('\t')
                val value = line.substringAfter('\t', "").toLongOrNull()
                if (timingKeyPattern.matches(key) && value != null && value != 0L && value in -600_000L..600_000L) {
                    result[key] = value
                }
            }
        }
        result
    }.getOrDefault(linkedMapOf())

    @Synchronized
    fun configuredProviders(): Set<SubtitleProviderId> =
        SubtitleProviderId.entries.filterTo(linkedSetOf()) { read(it) != null }

    @Synchronized
    fun service(client: HttpClient, userAgent: String): OnlineSubtitleService = OnlineSubtitleService(
        buildList {
            read(SubtitleProviderId.OPENSUBTITLES)?.let { add(OpenSubtitlesProvider(client, it, userAgent)) }
            read(SubtitleProviderId.ASSRT)?.let { add(AssrtSubtitleProvider(client, it)) }
            read(SubtitleProviderId.SUBDL)?.let { add(SubDlSubtitleProvider(client, it)) }
        },
    )

    @Synchronized
    fun write(provider: SubtitleProviderId, key: String) {
        require(key.isNotBlank() && key.length <= MAX_KEY_CHARS)
        check(keyDirectory.isDirectory || keyDirectory.mkdirs())
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: createKey())
        cipher.updateAAD(provider.name.toByteArray(Charsets.US_ASCII))
        check(cipher.iv.size == IV_BYTES)
        val sealed = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        val file = keyFile(provider)
        val stream = file.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(sealed)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    @Synchronized
    fun remove(provider: SubtitleProviderId) = keyFile(provider).delete()

    private fun read(provider: SubtitleProviderId): String? = runCatching {
        val encrypted = keyFile(provider).readFully()
        if (encrypted.size !in IV_BYTES + TAG_BYTES..MAX_KEY_BYTES) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, existingKey() ?: return null, GCMParameterSpec(TAG_BITS, encrypted, 0, IV_BYTES))
        cipher.updateAAD(provider.name.toByteArray(Charsets.US_ASCII))
        String(cipher.doFinal(encrypted, IV_BYTES, encrypted.size - IV_BYTES), Charsets.UTF_8)
            .takeIf { it.isNotBlank() && it.length <= MAX_KEY_CHARS }
    }.getOrNull()

    private fun keyFile(provider: SubtitleProviderId) = AtomicFile(File(keyDirectory, provider.name))

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun existingKey(): SecretKey? =
        (keyStore().getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(
        KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
    ).apply {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
    }.generateKey()

    /** Assets are already validated by OnlineSubtitleService; no remote filename is interpreted as a path. */
    @Synchronized
    fun cache(asset: SubtitleAsset, retainedPaths: Set<String>): File {
        val directory = sessionDirectory ?: File(
            File(context.cacheDir, "online-subtitles"), UUID.randomUUID().toString(),
        ).also {
            check(it.mkdirs())
            sessionDirectory = it
        }
        val extension = asset.fileName.substringAfterLast('.')
        require(extension in setOf("srt", "vtt", "ass", "ssa"))
        val file = File(directory, subtitleAssetCacheKey(asset) + "." + extension)
        if (!file.isFile) {
            // Never evict a file still referenced by Media3's current media item, a new pending
            // selection, or the track that may be restored on failure. Old unreferenced shifted
            // assets may be evicted only when necessary to honor the session bound.
            val files = directory.listFiles().orEmpty()
            val known = Regex("[0-9a-f]{64}\\.(srt|vtt|ass|ssa)")
            val plan = checkNotNull(subtitleCacheEvictionPlan(
                files.map { SubtitleCacheEntry(it.absolutePath, it.length(), it.lastModified(), it.isFile && known.matches(it.name)) },
                retainedPaths, asset.bytes.size.toLong(), MAX_CACHE_BYTES,
            ))
            val evictions = plan.toSet()
            files.filter { it.absolutePath in evictions }.forEach { check(it.delete()) }
            check(directory.listFiles().orEmpty().sumOf(File::length) + asset.bytes.size <= MAX_CACHE_BYTES)
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                stream.write(asset.bytes)
                atomic.finishWrite(stream)
            } catch (error: Exception) {
                atomic.failWrite(stream)
                throw error
            }
        }
        return file
    }

    @Synchronized
    fun close() {
        // Only remove files in this instance's freshly generated directory.
        sessionDirectory?.let { dir ->
            dir.listFiles()?.forEach { file -> if (file.isFile) file.delete() }
            dir.delete()
        }
        sessionDirectory = null
    }

    companion object {
        private val TIMING_LOCK = Any()
        private val TIMING_REVISIONS = SubtitleTimingRevisionGate()
        private const val KEY_ALIAS = "kototoro_online_subtitle_credentials"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private const val TAG_BITS = 128
        private const val MAX_KEY_CHARS = 512
        private const val MAX_KEY_BYTES = 4096
        private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L

        /** No content-source cookies, headers, extension interceptors, or redirects. */
        fun createClient(): HttpClient = createKtorOkHttpClient(
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build(),
        )
    }
}
