package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.net.subtitle.*
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.video.ui.compose.OnlineSubtitlePanel
import org.skepsun.kototoro.video.ui.compose.OnlineSubtitleEncodingPanel
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW

/** A separate HTTP client; it has no source/plugin cookies, headers, redirects or logging. */
internal class DesktopOnlineSubtitleSession(
    private val store: (SubtitleProviderId) -> DesktopDriveCredentialStore,
    private val http: HttpClient = HttpClient(Java) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            requestTimeoutMillis = 15_000L
        }
    },
) : Closeable {
    constructor(root: Path) : this({ desktopSubtitleCredentialStore(root, it) })

    fun configured(): Set<SubtitleProviderId> = SubtitleProviderId.entries.filterTo(mutableSetOf()) {
        !store(it).read().isNullOrBlank()
    }

    fun configure(provider: SubtitleProviderId, key: String) {
        val value = key.trim()
        require(value.isNotEmpty() && value.length <= 512 && value.none(Char::isISOControl))
        store(provider).write(value)
    }

    fun remove(provider: SubtitleProviderId) = store(provider).clear()

    fun service(): OnlineSubtitleService = OnlineSubtitleService(
        SubtitleProviderId.entries.mapNotNull { provider ->
            val key = store(provider).read()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            when (provider) {
                SubtitleProviderId.OPENSUBTITLES -> OpenSubtitlesProvider(http, key, "Kototoro Desktop v" + DesktopAppVersion.load().versionName.ifBlank { "development" })
                SubtitleProviderId.ASSRT -> AssrtSubtitleProvider(http, key)
                SubtitleProviderId.SUBDL -> SubDlSubtitleProvider(http, key)
            }
        },
    )

    override fun close() = http.close()
}

/** Only this player's validated local files are kept. The user can explicitly export a copy. */
internal class DesktopSubtitleCache(private val root: Path) : Closeable {
    private var directory: Path? = null
    private var closed = false
    private var bytesStored = 0L
    private val files = linkedSetOf<Path>()

    @Synchronized
    fun fileFor(asset: SubtitleAsset): Path {
        check(!closed)
        val checked = validateOnlineSubtitleAsset(asset)
        val folder = directory ?: Files.createTempDirectory(
            Files.createDirectories(root.resolve("cache/online-subtitles")), "playback-",
        ).also { directory = it }
        val file = folder.resolve(subtitleAssetCacheKey(checked) + "." + checked.fileName.substringAfterLast('.'))
        if (file in files) return file
        require(bytesStored + checked.bytes.size <= 64L * 1024 * 1024)
        Files.write(file, checked.bytes, CREATE_NEW)
        files.add(file)
        bytesStored += checked.bytes.size
        return file
    }

    @Synchronized
    override fun close() {
        closed = true
        files.forEach { file ->
            // Some mpv builds retain the local file until their native handle has closed.
            if (runCatching { Files.deleteIfExists(file) }.isFailure) file.toFile().deleteOnExit()
        }
        directory?.let { if (runCatching { Files.deleteIfExists(it) }.isFailure) it.toFile().deleteOnExit() }
        files.clear()
    }
}

internal fun readDesktopLocalSubtitleRaw(file: Path): SubtitleAsset =
    Files.newInputStream(file).use { input ->
        val bytes = input.readNBytes(MAX_ONLINE_SUBTITLE_BYTES + 1)
        if (bytes.size > MAX_ONLINE_SUBTITLE_BYTES) {
            throw SubtitleProviderException(SubtitleProviderFailure.OVERSIZE)
        }
        SubtitleAsset(file.fileName.toString(), bytes)
    }

internal fun readDesktopLocalSubtitle(file: Path): SubtitleAsset =
    DesktopValidatedSubtitle.decode(readDesktopLocalSubtitleRaw(file)).normalized

/** Only a successful, bounded structural decode may retain or export the exact input bytes. */
internal class DesktopValidatedSubtitle private constructor(
    val normalized: SubtitleAsset,
    private val originalBytes: ByteArray,
) {
    val originalName: String get() = normalized.fileName
    val originalHash: String = subtitleAssetCacheKey(SubtitleAsset(originalName, originalBytes))
    val retainedBytes: Long = normalized.bytes.size.toLong() +
        if (normalized.bytes === originalBytes) 0L else originalBytes.size.toLong()

    fun exportOriginal(file: Path) {
        requireDesktopSubtitleExtension(normalized, file)
        Files.write(file, originalBytes, CREATE_NEW)
    }

    fun validateOffset(offsetMillis: Long) {
        if (offsetMillis != 0L) shiftSubtitleAsset(normalized, offsetMillis)
    }

    fun checkedRestoreOffset(offsetMillis: Long): Long = try {
        validateOffset(offsetMillis)
        offsetMillis
    } catch (_: SubtitleProviderException) {
        // An old offset may no longer be valid. Do not apply a shift that erases every cue.
        0L
    }

    companion object {
        fun decode(raw: SubtitleAsset, encoding: String? = null, languageHint: String? = null): DesktopValidatedSubtitle {
            val normalized = normalizeSubtitleAsset(raw, encoding, languageHint)
            // Retain independently of the caller's potentially mutable ByteArray; playback uses only validated UTF-8.
            val exact = if (normalized.bytes.contentEquals(raw.bytes)) normalized.bytes else raw.bytes.copyOf()
            return DesktopValidatedSubtitle(normalized, exact)
        }
    }
}

internal fun desktopAdjustedSubtitleName(asset: SubtitleAsset, offsetMillis: Long): String {
    val base = asset.fileName.substringBeforeLast('.')
    val ext = asset.fileName.substringAfterLast('.')
    val sign = if (offsetMillis < 0) "-" else "+"
    return "$base (offset $sign${kotlin.math.abs(offsetMillis)}ms).$ext"
}

/** Never overwrite an existing file. The user chooses a new name if it already exists. */
internal fun exportDesktopSubtitle(asset: SubtitleAsset, file: Path) {
    val checked = validateOnlineSubtitleAsset(asset)
    requireDesktopSubtitleExtension(checked, file)
    Files.write(file, checked.bytes, CREATE_NEW)
}

private fun requireDesktopSubtitleExtension(asset: SubtitleAsset, file: Path) {
    require(file.fileName.toString().substringAfterLast('.', "").equals(
        asset.fileName.substringAfterLast('.'), ignoreCase = true,
    ))
}

internal fun desktopSubtitleQuery(
    content: SourceContent?,
    chapter: SourceChapter,
    encodedTmdbId: Long? = null,
    linkedYear: Int? = null,
    language: String = DesktopStrings.locale.toLanguageTag(),
): SubtitleSearchQuery {
    // Source chapter number may be an absolute anime episode. Only explicitly labelled season/episode is reliable.
    val explicitEpisode = Regex("""(?i)^\s*S(\d{1,4})\s*E(\d{1,5})\s*$""")
        .matchEntire(chapter.title.orEmpty())
    val tmdb = encodedTmdbId?.takeIf { it shr 1 > 0 }
    val kind = if (tmdb != null && tmdb and 1L == 0L) SubtitleMediaKind.MOVIE else SubtitleMediaKind.SERIES
    val preferredLanguage = normalizeSubtitleLanguage(language)?.let { tag ->
        if (tag.startsWith("zh")) tag else tag.substringBefore('-')
    }
    return SubtitleSearchQuery(
        title = content?.title.orEmpty().ifBlank { chapter.title.orEmpty() },
        kind = kind,
        year = linkedYear,
        tmdbId = tmdb?.shr(1),
        season = explicitEpisode?.groupValues?.get(1)?.toIntOrNull().takeIf { kind == SubtitleMediaKind.SERIES },
        episode = explicitEpisode?.groupValues?.get(2)?.toIntOrNull().takeIf { kind == SubtitleMediaKind.SERIES },
        languages = listOfNotNull(preferredLanguage),
    )
}

private fun onlineSubtitleFailure(error: Exception): String = when (error) {
    is SubtitleProviderException -> AndroidStrings["video_subtitle_online_failure_" + error.reason.name.lowercase()]
    else -> AndroidStrings["video_subtitle_online_failure_network"]
}

/** The shared Compose layout is hosted inside a real player menu window above the native video canvas. */
@Composable
internal fun DesktopOnlineSubtitleMenu(
    controller: DesktopController,
    content: SourceContent?,
    chapter: SourceChapter,
    onLoad: suspend (DesktopValidatedSubtitle, SubtitleCandidate) -> Boolean,
    isCurrent: () -> Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val session = remember { DesktopOnlineSubtitleSession(controller.session.storage.paths.root) }
    DisposableEffect(session) { onDispose { session.close() } }
    var query by remember { mutableStateOf<SubtitleSearchQuery?>(null) }
    var configured by remember { mutableStateOf<Set<SubtitleProviderId>>(emptySet()) }
    var results by remember { mutableStateOf<List<SubtitleProviderResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    data class EncodingRequest(val raw: SubtitleAsset, val candidate: SubtitleCandidate, val save: Boolean)
    var encodingRequest by remember { mutableStateOf<EncodingRequest?>(null) }
    var encodingJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(session) {
        // Only an explicit unique manual link is reliable; do not infer a TMDB ID from a site slug.
        val initial = withContext(Dispatchers.IO) {
            try {
                val dao = controller.session.storage.database.getTrackingSiteDao()
                val link = content?.let {
                    dao.findLinksByManga(PublicTrackingSite.TMDB.id, it.id).filter { it.isManual }.singleOrNull()
                }
                val item = link?.let { dao.findItem(it.service, it.remoteId) }
                desktopSubtitleQuery(content, chapter, link?.remoteId, item?.year)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                desktopSubtitleQuery(content, chapter)
            }
        }
        configured = try {
            withContext(Dispatchers.IO) { session.configured() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = desktopText("anilist.credentialFailure")
            emptySet()
        }
        query = initial
    }

    fun changeCredential(provider: SubtitleProviderId, key: String?) {
        if (searching || downloading) return
        downloading = true
        scope.launch {
            try {
                configured = withContext(Dispatchers.IO) {
                    if (key == null) session.remove(provider) else session.configure(provider, key)
                    session.configured()
                }
                // Existing search results may depend on the old key; require a new explicit search.
                results = emptyList()
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = desktopText("anilist.credentialFailure")
            } finally {
                downloading = false
            }
        }
    }

    suspend fun completeAsset(asset: DesktopValidatedSubtitle, candidate: SubtitleCandidate, save: Boolean) {
        kotlin.coroutines.coroutineContext.ensureActive()
        if (!isCurrent()) return
        if (save) {
            val file = DesktopFileDialogs.saveFile(AndroidStrings["save"], asset.originalName,
                asset.originalName.substringAfterLast('.')) ?: return
            kotlin.coroutines.coroutineContext.ensureActive()
            if (!isCurrent()) return
            withContext(Dispatchers.IO) { asset.exportOriginal(file.toPath()) }
            message = AndroidStrings["video_subtitle_online_saved"]
        } else if (onLoad(asset, candidate)) {
            onDismiss()
        } else {
            message = AndroidStrings["video_subtitle_online_no_media"]
        }
    }

    fun obtain(candidate: SubtitleCandidate, save: Boolean) {
        if (downloading || searching || encodingRequest != null || !isCurrent()) return
        downloading = true
        message = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { session.service().downloadRaw(candidate) }
                ensureActive()
                if (!isCurrent()) return@launch
                val asset = try {
                    withContext(Dispatchers.IO) { DesktopValidatedSubtitle.decode(raw, languageHint = candidate.language) }
                } catch (error: SubtitleProviderException) {
                    if (error.reason != SubtitleProviderFailure.ENCODING_REQUIRED) throw error
                    if (isCurrent()) encodingRequest = EncodingRequest(raw, candidate, save)
                    return@launch
                }
                completeAsset(asset, candidate, save)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = if (save && error !is SubtitleProviderException)
                    AndroidStrings["video_subtitle_online_save_failed"] else onlineSubtitleFailure(error)
            } finally {
                downloading = false
            }
        }
    }

    fun chooseEncoding(request: EncodingRequest, encoding: String) {
        if (downloading || encodingRequest !== request || !isCurrent()) return
        downloading = true
        message = null
        // Register before start, so cancellation also covers a synchronous native decode.
        encodingJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val asset = withContext(Dispatchers.IO) { DesktopValidatedSubtitle.decode(request.raw, encoding, request.candidate.language) }
                ensureActive()
                if (!isCurrent() || encodingRequest !== request) return@launch
                encodingRequest = null
                completeAsset(asset, request.candidate, request.save)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (encodingRequest === request || encodingRequest == null && isCurrent()) {
                    message = if (request.save && error !is SubtitleProviderException)
                        AndroidStrings["video_subtitle_online_save_failed"] else onlineSubtitleFailure(error)
                }
            } finally {
                downloading = false
            }
        }
        encodingJob?.start()
    }

    val initial = query
    if (initial == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else CompositionLocalProvider(LocalUiStrings provides DesktopUiStrings) {
        val request = encodingRequest
        if (request != null) {
            OnlineSubtitleEncodingPanel(
                onChoose = { chooseEncoding(request, it) },
                onCancel = {
                    encodingRequest = null
                    encodingJob?.cancel()
                    message = null
                },
                modifier = Modifier.fillMaxSize(),
                busy = downloading,
                message = message,
            )
        } else OnlineSubtitlePanel(
            initialQuery = initial,
            configuredProviders = configured,
            results = results,
            searching = searching,
            downloading = downloading,
            message = message,
            onSearch = { requested ->
                if (!searching && !downloading && isCurrent()) {
                    searching = true
                    results = emptyList()
                    message = null
                    scope.launch {
                        try {
                            val service = withContext(Dispatchers.IO) { session.service() }
                            service.search(requested).collect { result ->
                                if (isCurrent()) results = results + result
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            message = onlineSubtitleFailure(error)
                        } finally {
                            searching = false
                        }
                    }
                }
            },
            onConfigureProvider = { provider, key -> changeCredential(provider, key) },
            onRemoveProvider = { changeCredential(it, null) },
            onLoad = { obtain(it, false) },
            onSave = { obtain(it, true) },
            onDismiss = onDismiss,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
