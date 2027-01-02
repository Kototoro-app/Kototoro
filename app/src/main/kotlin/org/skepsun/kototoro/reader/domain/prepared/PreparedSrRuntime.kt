package org.skepsun.kototoro.reader.domain.prepared

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import androidx.core.net.toUri
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.local.data.input.LocalContentParser
import kotlinx.coroutines.withContext

/**
 * Device-local prepared SR. No caller can allocate a persistent generation until an explicit
 * nonzero quota is configured. Existing temporary preparation uses its unchanged task kind.
 */
@Singleton
class PreparedSrRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
    private val manager: ReaderSuperResolutionManager,
) {
    internal enum class Status { NOT_PREPARED, READY, STALE, MISSING_OUTPUT, UNAVAILABLE }
    internal data class State(val status: Status, val eligible: Boolean, val retained: Boolean)
    internal data class Space(val quotaMb: Int, val occupied: Long, val reserved: Long, val available: Long)
    private val budget = PreparedSrQuota(File(context.noBackupFilesDir, "prepared-sr-quota-mb"))
    private val root = File(context.noBackupFilesDir, STORE_PATH)
    private val store by lazy {
        PreparedSrStore(root, ::quotaBytes, FREE_SPACE_FLOOR)
    }

    private val coordinator by lazy {
        PreparedSrArchiveCoordinator(context.contentResolver, store, "${context.packageName}.files")
    }

    private val hadRootAtStartup by lazy { root.isDirectory }
    @Volatile private var preparedThisSession = false
    private val changes = java.util.concurrent.atomic.AtomicLong()
    internal val revision: Long get() = changes.get()
    private fun quotaBytes() = budget.get() * 1024L * 1024L
    internal val readable: Boolean get() = !EditionProfile.isPure && (enabled || preparedThisSession || hadRootAtStartup)

    internal suspend fun space(): Space = withContext(Dispatchers.IO) {
        val usage = if (root.isDirectory) store.usage() else PreparedSrStore.Usage(0, 0, quotaBytes())
        Space(budget.get(), usage.onDiskBytes, usage.reservedBytes, minOf(
            usage.quotaBytes - usage.onDiskBytes - usage.reservedBytes,
            context.noBackupFilesDir.usableSpace - FREE_SPACE_FLOOR - usage.reservedBytes,
        ).coerceAtLeast(0))
    }

    internal suspend fun setQuota(mb: Int) = withContext(Dispatchers.IO) {
        budget.set(mb)
        changes.incrementAndGet()
        Unit
    }

    internal suspend fun removeOwners(owners: Collection<String>): Int = withContext(Dispatchers.IO) {
        if (!root.isDirectory) 0 else try { owners.distinct().count { store.remove(it) } }
        finally { changes.incrementAndGet() }
    }

    internal suspend fun clearPrepared(): Int = withContext(Dispatchers.IO) {
        if (!root.isDirectory) 0 else try { store.clearCommitted() } finally { changes.incrementAndGet() }
    }

    /** Explicit inspection only, never hash all pages during ordinary lists or scrolling. */
    internal suspend fun inspect(owner: String, chapter: ContentChapter): State = withContext(Dispatchers.IO) {
        val key = if (root.isDirectory) store.committedKey(owner) else null
        val retained = key != null
        if (!chapter.url.isLocalChapterUrl()) return@withContext State(Status.UNAVAILABLE, false, retained)
        try {
            val uri = chapter.url.toUri()
            val pages = LocalContentParser(uri).getSeekableArchivePages(chapter).map { it.url.toUri() }
            val original = PreparedSrArchiveSource.chapter(pages)
                ?: return@withContext State(Status.UNAVAILABLE, false, retained)
            val snapshot = original.archive.read(context.contentResolver, original.names)
            val model = if (settings.readerSuperResolutionEngine == "ANIME4K") settings.readerSuperResolutionAnime4kMode
                else settings.readerSuperResolutionModel
            val recipe = manager.preparedRecipe(model, settings.readerSuperResolutionNoiseLevel, settings.readerSuperResolutionOutputQuality)
            if (recipe == null) return@withContext State(Status.UNAVAILABLE, false, retained)
            if (key == null) return@withContext State(Status.NOT_PREPARED, true, false)
            if (snapshot.fingerprint != key.archiveFingerprint || recipe != key.recipe)
                return@withContext State(Status.STALE, true, retained)
            val valid = store.open(key)?.use { lease ->
                snapshot.orderedPageIds.all { id -> currentCoroutineContext().ensureActive(); lease.page(id) != null }
            } == true
            State(if (valid) Status.READY else Status.MISSING_OUTPUT, true, true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            State(Status.UNAVAILABLE, false, retained)
        }
    }
    internal val enabled: Boolean get() = !EditionProfile.isPure && quotaBytes() > 0

    internal suspend fun prepare(
        owner: String,
        originalPages: List<Uri>,
        modelId: String,
        noise: Int,
        quality: Int,
        onPage: suspend (Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        check(enabled) { "Set a dedicated offline super-resolution storage limit first" }
        val recipe = checkNotNull(manager.preparedRecipe(modelId, noise, quality)) { "No verified local super-resolution model" }
        val usage = store.usage()
        val remaining = minOf(
            usage.quotaBytes - usage.onDiskBytes - usage.reservedBytes,
            root.usableSpace - FREE_SPACE_FLOOR - usage.reservedBytes,
        )
        if (remaining <= 0) throw PreparedSrStore.NoSpaceException()
        var index = 0
        preparedThisSession = true
        coordinator.prepare(owner, recipe, originalPages, remaining) { uri, id, transaction ->
            onPage(index++)
            check(manager.prepareImage(originalUri = uri, modelId = modelId, noiseLevel = noise,
                outputQuality = quality, transaction = transaction, pageId = id, recipe = recipe)) {
                "Cannot produce a prepared super-resolution image"
            }
        }
        changes.incrementAndGet()
        Unit
    }

    internal fun originalDeletionStore(): PreparedSrStore? =
        if (!EditionProfile.isPure && root.isDirectory && store.hasPublishedArchives()) store else null

    internal fun openReadSession(): PreparedSrArchiveCoordinator.ReadSession? =
        if (readable) coordinator.openReadSession() else null

    companion object {
        private const val STORE_PATH = "prepared_sr/v1"

        internal fun hasOriginalDeletionStore(context: Context): Boolean =
            !EditionProfile.isPure && File(context.noBackupFilesDir, STORE_PATH).isDirectory

        private const val FREE_SPACE_FLOOR = 64L * 1024L * 1024L
    }
}


@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface PreparedSrControlsEntryPoint {
    fun preparedSrRuntime(): PreparedSrRuntime
}
