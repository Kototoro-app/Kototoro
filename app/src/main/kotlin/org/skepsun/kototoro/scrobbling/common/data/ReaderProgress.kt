package org.skepsun.kototoro.scrobbling.common.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Never stringify credentials in queue diagnostics. */
internal class ReportSession(val userId: Long, val token: String, val generation: Job)

internal class PendingProgress(
    val binding: ProgressBinding,
    val session: ReportSession,
) {
    val active get() = binding.revision.isActive && session.generation.isActive
}

internal class ProgressRequest(
    val entry: ScrobblingEntity,
    val chapter: Int,
    private val pending: PendingProgress,
    private val storage: ScrobblerStorage,
    private val dao: ScrobblingDao,
) {
    val session get() = pending.session

    suspend fun isCurrent(): Boolean {
        currentCoroutineContext().ensureActive()
        val current = dao.findByLocalManga(entry.scrobbler, entry.mangaId) ?: return false
        return current.progressTarget() == entry.progressTarget() && pending.active && storage.matches(session)
    }

    /** Pin at the last interceptor too. The account may change while OkHttp waits for a connection. */
    fun tokenFor(storage: ScrobblerStorage): String {
        if (!pending.active || !storage.matches(session)) throw IOException("Expired tracker report")
        return session.token
    }
}

internal fun Request.readerToken(storage: ScrobblerStorage): String? =
    tag(ProgressRequest::class.java)?.tokenFor(storage) ?: storage.accessToken

internal const val REPORT_TIMEOUT_MS = 30_000L

/** Never replay a queued mutation with the current authenticator or the mutable account cookie jar. */
internal fun OkHttpClient.forReaderProgress() = newBuilder()
    .callTimeout(REPORT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .authenticator(Authenticator.NONE)
    .cookieJar(CookieJar.NO_COOKIES)
    .retryOnConnectionFailure(false)
    .followRedirects(false)
    .build()

internal class ConfirmedProgress(val chapter: Int, val status: String? = null)

/** Each singleton repository owns one lock. Neither history saving nor a Room transaction waits on it. */
class ReaderProgress internal constructor(
    private val db: MangaDatabase,
    private val storage: ScrobblerStorage,
    internal val service: ScrobblerService,
    private val send: suspend (ProgressRequest) -> ConfirmedProgress?,
) {
    private val mutations = Mutex()

    internal fun session() = storage.reportSession(service)

    internal suspend inline fun manual(workId: Long, block: () -> Unit) {
        if (mutations.tryLock()) {
            try {
                block()
            } finally {
                mutations.unlock()
            }
            return
        }
        // Waiting behind a report must not move an explicit edit to another account or link.
        val generation = storage.generation
        val binding = db.getScrobblingDao().progressBindings(workId).single { it.entry.scrobbler == service.id }
        mutations.withLock {
            check(generation.isActive && binding.revision.isActive) { "Tracker changed while waiting for progress" }
            block()
        }
    }

    internal suspend fun dispatch(pending: PendingProgress, chapter: Int) = coroutineScope {
        val job = coroutineContext.job
        val account = pending.session.generation.invokeOnCompletion { job.cancel() }
        val link = pending.binding.revision.invokeOnCompletion { job.cancel() }
        try {
            mutations.withLock {
                val original = pending.binding.entry
                val dao = db.getScrobblingDao()
                val entry = dao.findByLocalManga(service.id, original.mangaId) ?: return@withLock
                // A previous report may have advanced this revision while we waited.
                if (entry.progressTarget() != original.copy(chapter = entry.chapter)) return@withLock
                if (chapter <= original.chapter) return@withLock
                // Simkl records individual episodes. An older pending episode can still be missing remotely
                // even after a later episode advanced this revision. Room will keep the higher count.
                if (entry.chapter >= chapter && service != ScrobblerService.SIMKL) return@withLock
                val request = ProgressRequest(entry, chapter, pending, storage, dao)
                if (!request.isCurrent()) return@withLock
                val confirmed = send(request) ?: return@withLock
                if (confirmed.chapter > entry.chapter && request.isCurrent()) {
                    dao.updateCachedChapter(entry, confirmed.chapter, confirmed.status, pending.binding.revision)
                }
            }
        } finally {
            link.dispose()
            account.dispose()
        }
    }
}
