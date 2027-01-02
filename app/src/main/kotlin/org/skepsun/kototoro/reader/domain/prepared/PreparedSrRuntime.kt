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
import kotlinx.coroutines.Dispatchers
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
    private val root = File(context.noBackupFilesDir, "prepared_sr/v1")
    private val store by lazy {
        PreparedSrStore(root, ::quotaBytes, FREE_SPACE_FLOOR)
    }

    private val coordinator by lazy {
        PreparedSrArchiveCoordinator(context.contentResolver, store, "${context.packageName}.files")
    }

    private fun quotaBytes() = settings.readerPreparedSuperResolutionQuotaMb * 1024L * 1024L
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
        coordinator.prepare(owner, recipe, originalPages, remaining) { uri, id, transaction ->
            onPage(index++)
            check(manager.prepareImage(originalUri = uri, modelId = modelId, noiseLevel = noise,
                outputQuality = quality, transaction = transaction, pageId = id, recipe = recipe)) {
                "Cannot produce a prepared super-resolution image"
            }
        }
    }

    internal fun openReadSession(): PreparedSrArchiveCoordinator.ReadSession? =
        if (enabled) coordinator.openReadSession() else null

    companion object {
        private const val FREE_SPACE_FLOOR = 64L * 1024L * 1024L
    }
}
