package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.HttpRequestTimeoutException
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.library.AniListAdvanceProposal
import org.skepsun.kototoro.core.library.AniListProgressBinding
import org.skepsun.kototoro.core.library.AniListProgressSync
import org.skepsun.kototoro.core.library.AniListSyncResult
import org.skepsun.kototoro.core.library.RoomAniListProgressStore
import org.skepsun.kototoro.core.library.CatalogueFavourite
import org.skepsun.kototoro.core.library.FavouritePersonalLibrary
import org.skepsun.kototoro.core.library.PersonalFavouriteMatch
import org.skepsun.kototoro.core.library.PersonalLibraryEntry
import org.skepsun.kototoro.core.library.SourceTracking
import org.skepsun.kototoro.core.library.TrackerTitleKind
import org.skepsun.kototoro.core.library.requireTrackingCatalogIdentity
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.tracking.discovery.*
import org.skepsun.kototoro.tracking.domain.TitleKeys
import org.skepsun.kototoro.tracking.domain.TrackingChapter
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason
import platform.Foundation.NSString
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorDataNotAllowed
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.precomposedStringWithCompatibilityMapping
import org.skepsun.kototoro.tracking.domain.resolveAbsoluteChapterNumber

/** Only the new manual progress exchange is experimental; ordinary tracking is unaffected. */
object IosTrackerProgressSettings {
    val enabledKey = "tracking.twoWayProgressEnabled"
    val isEnabled: Boolean get() = NSUserDefaults.standardUserDefaults.boolForKey(enabledKey)
}

class IosTrackingAccount internal constructor(
    val service: Int,
    val username: String,
    val userId: String,
    val avatarUrl: String? = null,
    val canWrite: Boolean = true,
) {
    /** False on TMDB: its account keeps only a watchlist and ratings. */
    val supportsProgress: Boolean
        get() = PublicTrackingSite.entries.firstOrNull { it.id == service && it != PublicTrackingSite.COMICK }?.supportsProgress == true
}

class IosTrackingProgress internal constructor(internal val value: TrackingEntry, val exists: Boolean) {
    val status: String get() = value.status
    val progress: Int get() = value.progress
    val rawProgress: String? get() = value.rawProgress
    val rawVolume: String? get() = value.rawVolume
    val score: Float get() = value.score
    val note: String get() = value.note
}

/** The Swift UI can present but cannot reconstruct or change an approval snapshot. */
class IosAniListProgressConsent internal constructor(
    internal val branch: String?,
    internal val episodes: Boolean,
    internal val value: AniListAdvanceProposal,
    internal val service: Int,
) {
    // Keep credential persistence tied to the same provider as the approved operation.
    val serviceId: Int get() = service
    val towardLocal: Boolean get() = value.direction == TrackingProgressDirection.TO_LOCAL
    val target: Int get() = value.target
}

class IosAniListProgressReport internal constructor(
    val state: String,
    val localCount: Int = -1,
    val remoteCount: Int = -1,
    val consent: IosAniListProgressConsent? = null,
)

/** A tracker the work is bound to with a connected account: somewhere the details page's one rating can go. */
class IosTrackingRatingTarget internal constructor(val service: Int, val title: String, val score: Float)

class IosTrackingCollectionPage(val items: List<IosTrackingCollectionItem>, val hasMore: Boolean)

class IosTrackingCollectionItem internal constructor(value: TrackingCollectionItem) {
    val item = IosTrackingItem(value.item)
    val progress = value.entry.progress
    val rawProgress = value.entry.rawProgress
    val rawVolume = value.entry.rawVolume
    val status = value.entry.status
    val score = value.entry.score
}

class IosPersonalFavouritePreview internal constructor(
    val service: Int,
    internal val accountId: String,
    internal val candidates: List<PersonalFavouriteMatch>,
) {
    val matches = candidates.map { IosFavouriteMatch(it.candidate, it.viaSiteLink) }
}

/** Swift persists only session JSON in Keychain; passwords and authorization codes are never retained. */
class IosTrackingAccounts internal constructor(private val library: IosLibrary, client: HttpClient) {
    private val mangaBakaId = PublicTrackingSite.MANGABAKA.id
    private val comickId = PublicTrackingSite.COMICK.id
    private val api = TrackingAccountApi(client, trackingClients,
        mangaBakaClientId = "vCGYJtdnDzunRzShmuaKlkjwVKkMIwcA", mangaBakaRedirect = "kototoro://mangabaka-auth", titleLanguage = ::iosTrackerRequestLanguage)
    private var mangaBakaStore: IosMangaBakaKeychainStore? = null
    private var mangaBakaSession: MangaBakaSessionCoordinator? = null
    private var comickStore: IosComickKeychainStore? = null

    /** A dedicated device-only Keychain slot also durably records pending token rotations. */
    fun setComickKeychain(read: () -> String?, write: (String?) -> String?) {
        comickStore = IosComickKeychainStore(read, write)
    }

    @Throws(Exception::class)
    suspend fun authorizeComick(callback: String, state: String, verifier: String) = mutex.withLock {
        val store = requireNotNull(comickStore)
        val session = friendly { api.authorizeComickCallback(callback, state, verifier) }
        // Reconnecting after an interrupted token rotation is not an account switch.
        val previous = store.lastAccount()
        if (previous != null && previous != session.userId) library.database.getScrobblingDao().deleteByScrobbler(comickId)
        store.save(session)
    }

    /** Only the platform's device-only Keychain callbacks are installed here; never use defaults or file storage. */
    fun setMangaBakaKeychain(read: () -> String?, write: (String?) -> String?) {
        val store = IosMangaBakaKeychainStore(read, write)
        mangaBakaStore = store
        mangaBakaSession = MangaBakaSessionCoordinator(store, api::refresh)
    }

    @Throws(Exception::class)
    suspend fun authorizeMangaBaka(callback: String, state: String, verifier: String) = mutex.withLock {
        val store = requireNotNull(mangaBakaStore)
        val session = api.authorizeMangaBakaCallback(callback, state, verifier)
        // Account rows do not store an account ID. Retain no possibly stale auto-sync target across account changes.
        if (store.load()?.userId != session.userId) library.database.getScrobblingDao().deleteByScrobbler(mangaBakaId)
        store.save(session)
    }
    private val sessions = mutableMapOf<Int, TrackingSession>()
    private val mutex = Mutex()

    @Throws(Exception::class)
    suspend fun restore(serialized: String) = mutex.withLock {
        val session = Json.decodeFromString<TrackingSession>(serialized)
        require(session.service !in listOf(mangaBakaId, comickId) && supportsAccount(session.service) && session.accessToken.isNotBlank()
            && session.userId.toLongOrNull()?.let { it > 0 } == true)
        sessions[session.service] = session
    }

    @Throws(Exception::class)
    suspend fun serialized(service: Int): String? = mutex.withLock {
        if (service in listOf(mangaBakaId, comickId) || !supportsAccount(service)) return@withLock null
        sessions[service]?.let { Json.encodeToString(it) }
    }

    @Throws(Exception::class)
    suspend fun accounts(): List<IosTrackingAccount> = mutex.withLock {
        (sessions.values + listOfNotNull(runCatching { mangaBakaStore?.load() }.getOrNull(),
            runCatching { comickStore?.load() }.getOrNull()))
            .map { IosTrackingAccount(it.service, it.username, it.userId, it.avatarUrl,
                it.service != comickId || it.canWriteComick) }
    }

    /**
     * Sessions saved before avatars were stored, or whose first lookup failed, never show one. Reads each such
     * profile once and returns the services whose session changed so the caller can persist them.
     */
    @Throws(Exception::class)
    suspend fun backfillProfiles(): List<Int> {
        val missing = mutex.withLock { sessions.values.filter { it.avatarUrl.isNullOrBlank() } }
        val updated = mutableListOf<Int>()
        for (stale in missing) {
            val fresh = try {
                api.profile(stale)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            if (fresh.avatarUrl.isNullOrBlank()) continue
            mutex.withLock {
                // Skip when the account was replaced or refreshed while the lookup ran.
                if (sessions[stale.service]?.accessToken == stale.accessToken) {
                    sessions[stale.service] = fresh
                    updated += stale.service
                }
            }
        }
        return updated
    }

    /** Suspends: TMDB fetches a request token before its sign-in page exists. Its redirect returns `request_token`. */
    @Throws(Exception::class)
    suspend fun authorizationUrl(service: Int, state: String, verifier: String): String {
        requireAccountSupport(service)
        return friendly { api.authorizationUrl(service, state, verifier) }
    }

    @Throws(Exception::class)
    suspend fun authorize(service: Int, code: String, verifier: String) = mutex.withLock {
        requireAccountSupport(service)
        require(service !in listOf(mangaBakaId, comickId))
        sessions[service] = friendly { api.authorize(service, code, verifier) }
    }

    @Throws(Exception::class)
    suspend fun login(service: Int, username: String, password: String) = mutex.withLock {
        requireAccountSupport(service)
        sessions[service] = friendly { api.login(service, username, password) }
    }

    @Throws(Exception::class)
    suspend fun connectToken(service: Int, token: String) = mutex.withLock {
        requireAccountSupport(service)
        require(service !in listOf(mangaBakaId, comickId))
        sessions[service] = friendly { api.connectToken(service, token) }
    }

    @Throws(Exception::class)
    suspend fun disconnect(service: Int) = mutex.withLock {
        if (service == mangaBakaId) {
            val store = requireNotNull(mangaBakaStore)
            // Disable progress writes first. Keep credentials if revocation fails, so disconnect can be retried.
            library.database.getScrobblingDao().deleteByScrobbler(service)
            store.load()?.let { api.revokeMangaBaka(it) }
            store.clear()
        } else if (service == comickId) {
            val store = requireNotNull(comickStore)
            // A user's disconnect must retire local credentials even when the server revocation fails.
            try {
                library.database.getScrobblingDao().deleteByScrobbler(service)
                store.load()?.let { friendly { api.revokeComick(it) } }
            } finally {
                store.clear()
            }
        } else sessions.remove(service)
        Unit
    }

    @Throws(Exception::class)
    suspend fun progress(content: IosSourceContent, item: IosTrackingItem): IosTrackingProgress {
        if (!supportsAccount(item.service)) return IosTrackingProgress(TrackingEntry(item.value.remoteId), false)
        return authenticated(item.service) { session ->
            val entry = api.entry(session, item.value.remoteId, accountKind(content.mediaKind, item.remoteType))
            IosTrackingProgress(entry ?: TrackingEntry(item.value.remoteId), entry != null)
        }
    }

    @Throws(Exception::class)
    suspend fun collection(service: Int, mediaKind: String, status: String, page: Int): List<IosTrackingCollectionItem> {
        if (!supportsAccount(service)) return emptyList()
        return authenticated(service) { api.collection(it, mediaKind, status, page).map(::IosTrackingCollectionItem) }
    }

    @Throws(Exception::class)
    suspend fun collectionPage(service: Int, mediaKind: String, status: String, page: Int): IosTrackingCollectionPage {
        if (service == mangaBakaId) return authenticated(service) { session ->
            val result = api.mangaBakaCollectionPage(session, mediaKind, status, page)
            IosTrackingCollectionPage(result.items.map(::IosTrackingCollectionItem), result.hasMore)
        }
        if (service == comickId) return authenticated(service) { session ->
            val result = api.comickCollectionPage(session, mediaKind, status, page)
            IosTrackingCollectionPage(result.items.map(::IosTrackingCollectionItem), result.hasMore)
        }
        val items = collection(service, mediaKind, status, page)
        return IosTrackingCollectionPage(items, items.size >= 20)
    }

    /**
     * Reuse the authenticated collection reader, not [link]: the latter can create remote entries.
     * Lists stay in memory for this preview and never replace the existing local library.
     */
    @OptIn(kotlinx.cinterop.BetaInteropApi::class)
    @Throws(Exception::class)
    suspend fun previewPersonalFavourites(service: Int, contents: List<IosSourceContent>): IosPersonalFavouritePreview {
        requireAccountSupport(service)
        val provider = PublicTrackingSite.entries.first { it.id == service }
        val works = contents.filter { provider.supports(it.mediaKind) }.map {
            val work = it.value
            CatalogueFavourite(work.id, work.source.name, work.url, work.title, work.altTitles, it.mediaKind)
        }
        return withTimeoutOrNull(90_000) {
            authenticated(service) { session ->
                val kinds = buildList {
                    if (works.any { if (provider in listOf(PublicTrackingSite.MANGABAKA, PublicTrackingSite.COMICK)) it.kind == "MANGA" else it.kind != "VIDEO" }) add("MANGA")
                    if (provider == PublicTrackingSite.MANGABAKA && works.any { it.kind == "NOVEL" }) add("NOVEL")
                    if (works.any { it.kind == "VIDEO" }) {
                        if (provider != PublicTrackingSite.TMDB) add("VIDEO")
                        if (provider in listOf(PublicTrackingSite.SIMKL, PublicTrackingSite.TMDB)) {
                            add("VIDEO_TV")
                            add("VIDEO_MOVIE")
                        }
                    }
                }
                val statuses = when (provider) {
                    PublicTrackingSite.TMDB -> listOf("PLANNED", "COMPLETED")
                    else -> listOf("PLANNED", "READING", "COMPLETED", "ON_HOLD", "DROPPED") +
                        if (provider in listOf(PublicTrackingSite.SHIKIMORI, PublicTrackingSite.ANILIST, PublicTrackingSite.MANGABAKA)) listOf("RE_READING") else emptyList()
                }
                val rows = LinkedHashMap<Pair<String, Long>, PersonalLibraryEntry>()
                var requests = 0
                for (kind in kinds) for (status in statuses) {
                    var page = 1
                    var previous = emptyList<Long>()
                    while (true) {
                        check(++requests <= 120) { localized("作品库太大，暂时无法完成匹配。") }
                        val nativePage = when (provider) {
                            PublicTrackingSite.MANGABAKA -> api.mangaBakaCollectionPage(session, kind, status, page++)
                            PublicTrackingSite.COMICK -> api.comickCollectionPage(session, kind, status, page++)
                            else -> null
                        }
                        val slice = nativePage?.items ?: api.collection(session, kind, status, page++)
                        if (slice.isEmpty()) {
                            if (nativePage?.hasMore == true) continue
                            break
                        }
                        val ids = slice.map { it.item.remoteId }
                        check(ids != previous) { localized("网站返回了重复的作品库页面，请重试。") }
                        previous = ids
                        slice.forEach { (item, entry) ->
                            val video = kind.startsWith("VIDEO")
                            val type = when (provider) {
                                PublicTrackingSite.SIMKL -> item.remoteType?.takeIf { it in listOf("anime", "tv", "movies") } ?: "anime"
                                PublicTrackingSite.TMDB -> if (kind == "VIDEO_TV") "tv" else "movie"
                                else -> if (video) "anime" else "manga"
                            }
                            if (item.remoteId <= 0 || item.title.isBlank()) return@forEach
                            // This preview row is never stored with owner 0; applying it supplies the local owner.
                            // For ComicK, the compound owner/service/type key needs no truncation of the title HID.
                            val row = ScrobblingEntity(
                                service, if (service == comickId) 0 else entry.entryId.toInt(), 0L, item.remoteId,
                                entry.remoteStatus ?: api.wireStatus(service, entry.status, kind),
                                if (service == comickId) 0 else entry.progress, entry.note, entry.score / 10f,
                                type, item.title, item.coverUrl, item.url,
                                remoteHid = entry.rawHid, rawProgress = entry.rawProgress, rawVolume = entry.rawVolume,
                            )
                            val key = type to item.remoteId
                            val existing = rows[key]
                            if (existing == null) {
                                rows[key] = PersonalLibraryEntry(item.toEntity(), row,
                                    if (video) TrackerTitleKind.WATCH else TrackerTitleKind.READ)
                            } else if (provider == PublicTrackingSite.TMDB && row.rating > existing.accountRow.rating) {
                                rows[key] = existing.copy(accountRow = existing.accountRow.copy(rating = row.rating))
                            }
                        }
                        if (nativePage?.hasMore == false) break
                    }
                }
                val matches = FavouritePersonalLibrary(library.database).preview(service, works, rows.values.toList()) {
                    TitleKeys.normalize(NSString.create(string = it).precomposedStringWithCompatibilityMapping)
                }
                IosPersonalFavouritePreview(service, session.userId, matches)
            }
        } ?: error(localized("读取作品库超时，请重试。"))
    }

    @Throws(Exception::class)
    suspend fun applyPersonalFavouriteLinks(preview: IosPersonalFavouritePreview, keys: List<String>): Int =
        mutex.withLock {
            check(accountSession(preview.service)?.userId == preview.accountId) {
                localized("账号已变更，请重新读取作品库。")
            }
            val selected = keys.toSet()
            FavouritePersonalLibrary(library.database).apply(preview.candidates.filter {
                it.candidate.key in selected
            })
        }

    /** Whether [recommendations] can serve this site and media kind; it still needs a connected account. */
    fun supportsRecommendations(service: Int, mediaKind: String): Boolean =
        supportsAccount(service) && api.supportsPersonalizedRecommendations(service, mediaKind)

    /** Recommendations from the connected account's own list (AniList, MyAnimeList, TMDB). */
    @Throws(Exception::class)
    suspend fun recommendations(service: Int, mediaKind: String, page: Int): IosTrackingPage {
        require(supportsRecommendations(service, mediaKind)) { localized("此网站暂不支持账号推荐") }
        return authenticated(service) { IosTrackingPage(api.personalizedRecommendations(it, mediaKind, page)) }
    }

    @Throws(Exception::class)
    suspend fun isTracked(content: IosSourceContent, item: IosTrackingItem): Boolean {
        if (!supportsAccount(item.service)) return false
        return library.database.getScrobblingDao().findByLocalManga(item.service, content.value.id)?.targetId == item.value.remoteId
    }

    @Throws(Exception::class)
    suspend fun stopTracking(content: IosSourceContent, service: Int) {
        if (!supportsAccount(service)) return
        library.database.getScrobblingDao().deleteByLocalManga(service, content.value.id)
    }

    /** Explicit user action: preserve the source and independently enable account tracking. */
    @Throws(Exception::class)
    suspend fun update(content: IosSourceContent, item: IosTrackingItem, status: String, progress: Int,
        score: Float, note: String): IosTrackingProgress {
        requireAccountSupport(item.service)
        require(item.service != comickId) { "Use the lossless ComicK editor" }
        return authenticated(item.service) { session ->
            require(item.mediaKind == content.mediaKind) { localized("作品类型不匹配") }
            requireTrackingCatalogIdentity(library.database.getTrackingSiteDao().findItem(item.service, item.value.remoteId),
                item.value.toEntity())
            val kind = accountKind(content.mediaKind, item.remoteType)
            val old = api.entry(session, item.value.remoteId, kind)
            if (item.service == 7 && kind != "VIDEO_MOVIE") require(progress >= (old?.progress ?: 0)) { localized("SIMKL 当前只支持增加已看集数") }
            val updated = api.update(session, kind,
                (old ?: TrackingEntry(item.value.remoteId)).copy(status = status, progress = progress, score = score, note = note), old != null)
            library.saveDetails(content)
            SourceTracking(library.database).bind(content.value, item.value.toEntity(), useMetadata = false)
            save(content, item.service, updated)
            IosTrackingProgress(updated, true)
        }
    }

    /** Explicit ComicK editing. Null fields are omitted rather than replacing an unknown or unchanged value. */
    @Throws(Exception::class)
    suspend fun updateComick(content: IosSourceContent, item: IosTrackingItem, status: String?,
        progress: String?, volume: String?, score: Float?): IosTrackingProgress = authenticated(comickId) { session ->
        require(item.service == comickId && item.mediaKind == content.mediaKind) { localized("作品类型不匹配") }
        require(item.value.rawHid == ComicKTitleId.decode(item.value.remoteId))
        require(session.canWriteComick) { localized("授权无效或已过期，请重新连接账号") }
        requireTrackingCatalogIdentity(library.database.getTrackingSiteDao().findItem(item.service, item.value.remoteId),
            item.value.toEntity())
        val kind = accountKind(content.mediaKind, item.remoteType)
        val old = api.entry(session, item.value.remoteId, kind)
        val updated = if (old != null && status == null && progress == null && score == null) old else
            requireNotNull(api.editComick(session, item.value.remoteId, status = status ?: if (old == null) "PLANNED" else null,
                progress = progress, volume = volume, score = score, existing = old != null,
                expectedEntry = old, checkExpected = true))
        library.saveDetails(content)
        SourceTracking(library.database).bind(content.value, item.value.toEntity(), useMetadata = false)
        save(content, comickId, updated)
        IosTrackingProgress(updated, true)
    }

    /**
     * One-step binding: when the account is connected, attach its list entry to this work so reading syncs from
     * now on. An existing entry keeps its status, score and progress; a missing one is created as planned (or
     * reading when the work has local progress). Returns false, changing nothing, without a connected account.
     */
    @Throws(Exception::class)
    suspend fun link(content: IosSourceContent, item: IosTrackingItem): Boolean {
        if (!supportsAccount(item.service)) return false
        if (mutex.withLock { accountSession(item.service) } == null) return false
        return authenticated(item.service) { session ->
            require(item.mediaKind == content.mediaKind) { localized("作品类型不匹配") }
            if (item.service == comickId) require(item.value.rawHid == ComicKTitleId.decode(item.value.remoteId))
            val kind = accountKind(content.mediaKind, item.remoteType)
            val entry = api.entry(session, item.value.remoteId, kind) ?: run {
                if (item.service == comickId) {
                    if (!session.canWriteComick) return@authenticated false
                    // Do not infer an exact remote chapter from the local integer count.
                    requireNotNull(api.editComick(session, item.value.remoteId, status = "PLANNED", existing = false))
                } else {
                    val local = if (kind == "VIDEO_MOVIE" || !supportsProgress(item.service)) 0 else localProgress(content)
                    api.update(session, kind, TrackingEntry(item.value.remoteId)
                        .copy(status = if (local > 0) "READING" else "PLANNED", progress = local), false)
                }
            }
            save(content, item.service, entry)
            true
        }
    }

    /** The trackers this work is bound to on an account the reader has connected, with the score last saved (0–10). */
    @Throws(Exception::class)
    suspend fun ratingTargets(content: IosSourceContent): List<IosTrackingRatingTarget> {
        val services = mutex.withLock { (sessions.keys + listOfNotNull(accountSession(mangaBakaId)?.service,
            accountSession(comickId)?.takeIf { it.canWriteComick }?.service)).sorted() }
        return services.mapNotNull { service ->
            library.database.getScrobblingDao().findByLocalManga(service, content.value.id)?.let { stored ->
                IosTrackingRatingTarget(service, trackingSiteTitle(service), stored.rating * 10f)
            }
        }
    }

    /** Sets only the score (0–10, 0 clears it) on the bound entry; its status, progress and note stay as they are. */
    @Throws(Exception::class)
    suspend fun rate(content: IosSourceContent, service: Int, score: Float): Boolean {
        if (!supportsAccount(service)) return false
        return authenticated(service) { session ->
            val stored = library.database.getScrobblingDao().findByLocalManga(service, content.value.id)
                ?: return@authenticated false
            if (service == comickId) require(stored.remoteHid == ComicKTitleId.decode(stored.targetId))
            val kind = accountKind(content.mediaKind, stored.mediaType)
            val remote = api.entry(session, stored.targetId, kind) ?: return@authenticated false
            val updated = if (service == comickId) api.editComick(session, stored.targetId, score = score.coerceIn(0f, 10f))
                ?: return@authenticated false else if (service == mangaBakaId) api.rateMangaBaka(session, stored.targetId, score.coerceIn(0f, 10f))
                ?: return@authenticated false else api.update(session, kind, remote.copy(score = score.coerceIn(0f, 10f)), true)
            save(content, service, updated)
            true
        }
    }

    /** Read from the same stored chapter identity as the reader; never infer progress from a title string. */
    @Throws(Exception::class)
    suspend fun localProgress(content: IosSourceContent): Int {
        val history = library.records.progress(content.value.id) ?: return 0
        val chapters = content.value.chapters.orEmpty().map { TrackingChapter(it.id, it.number, it.branch, it.title, it.url) }
        val chapter = chapters.firstOrNull { it.id == history.chapterId } ?: return 0
        return resolveAbsoluteChapterNumber(chapters, chapter)
    }

    /** Deliberately manual: existing automatic uploads do not call this coordinator. */
    @Throws(Exception::class)
    suspend fun syncAniListProgress(content: IosSourceContent, item: IosTrackingItem): IosAniListProgressReport {
        if (!IosTrackerProgressSettings.isEnabled) return IosAniListProgressReport("unavailable")
        require(supportsProgressComparison(item.service, content.mediaKind) && content.mediaKind in listOf("MANGA", "NOVEL", "VIDEO") &&
            item.mediaKind == content.mediaKind)
        return authenticated(item.service) { session ->
            if (!IosTrackerProgressSettings.isEnabled) return@authenticated IosAniListProgressReport("unavailable")
            val (store, binding, branch) = aniListBinding(content, item, session)
                ?: return@authenticated IosAniListProgressReport("unavailable")
            AniListProgressSync(api, store).sync(binding, session).iosReport(branch.value, content.mediaKind == "VIDEO", item.service)
        }
    }

    /** Local preview does not fetch the tracker or change reading history. Minus one means unknown. */
    @Throws(Exception::class)
    suspend fun aniListCompletedChapters(content: IosSourceContent, item: IosTrackingItem): Int = mutex.withLock {
        if (!IosTrackerProgressSettings.isEnabled) return@withLock -1
        val session = sessions[item.service] ?: return@withLock -1
        val (store, binding) = aniListBinding(content, item, session) ?: return@withLock -1
        store.observe(binding)?.count ?: -1
    }

    private data class AniListBranch(val value: String?)

    private suspend fun aniListBranch(workId: Long): AniListBranch? {
        val history = library.database.getHistoryDao().findIncludingDeleted(workId)
        val chapters = library.database.getChaptersDao().findAll(workId)
        val part = history?.let { it.parentChapterId ?: it.chapterId }
        if (part != null) return chapters.firstOrNull { it.chapterId == part }?.let { AniListBranch(it.branch) }
        val branches = chapters.map { it.branch }.distinct()
        return if (branches.size == 1) AniListBranch(branches.single()) else null
    }

    private suspend fun aniListBinding(content: IosSourceContent, item: IosTrackingItem, session: TrackingSession):
        Triple<RoomAniListProgressStore, AniListProgressBinding, AniListBranch>? {
        if (!supportsProgressComparison(item.service, content.mediaKind) || item.service != session.service || item.mediaKind != content.mediaKind ||
            content.mediaKind !in listOf("MANGA", "NOVEL", "VIDEO")) return null
        val branch = aniListBranch(content.value.id) ?: return null
        val account = session.userId.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val remote = item.value.remoteId.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt() ?: return null
        val store = aniListStore(branch.value, content.mediaKind == "VIDEO", item.service)
        return Triple(store, AniListProgressBinding(content.value.id, account, remote, store.mappingScope, item.service, content.mediaKind), branch)
    }

    @Throws(Exception::class)
    suspend fun confirmAniListProgress(consent: IosAniListProgressConsent): IosAniListProgressReport {
        if (!IosTrackerProgressSettings.isEnabled) return IosAniListProgressReport("unavailable")
        return authenticated(consent.service) { session ->
            if (!IosTrackerProgressSettings.isEnabled) return@authenticated IosAniListProgressReport("unavailable")
            AniListProgressSync(api, aniListStore(consent.branch, consent.episodes, consent.service))
                .confirmAdvance(consent.value, session).iosReport(consent.branch, consent.episodes, consent.service)
        }
    }

    fun supportsProgressComparison(service: Int, mediaKind: String): Boolean =
        supportsTrackerProgress(service, mediaKind)

    private fun aniListStore(branch: String?, episodes: Boolean, service: Int) =
        RoomAniListProgressStore(library.database, branch, episodes, service) {
            sessions[service]?.userId?.toIntOrNull()?.takeIf { IosTrackerProgressSettings.isEnabled }
        }

    private fun AniListSyncResult.iosReport(branch: String?, episodes: Boolean, service: Int): IosAniListProgressReport = when (this) {
        AniListSyncResult.Stale -> IosAniListProgressReport("stale")
        is AniListSyncResult.InSync -> IosAniListProgressReport("same", progress, progress)
        is AniListSyncResult.Advanced -> IosAniListProgressReport(
            if (direction == TrackingProgressDirection.TO_LOCAL) "imported" else "uploaded", progress, progress,
        )
        is AniListSyncResult.Held -> IosAniListProgressReport(
            when (reason) {
                TrackingProgressHoldReason.PROGRESS_REDUCED -> "reset"
                TrackingProgressHoldReason.FIRST_SYNC_MISMATCH, TrackingProgressHoldReason.CHANGED_ON_BOTH_SIDES,
                TrackingProgressHoldReason.CONFIRMATION_REQUIRED ->
                    if (proposal != null) "review" else "unavailable"
                else -> "unavailable"
            }, observed.local ?: -1, observed.remote ?: -1, proposal?.let { IosAniListProgressConsent(branch, episodes, it, service) },
        )
    }

    /** Called after reading only for sites explicitly opted into automatic progress updates. */
    @Throws(Exception::class)
    suspend fun syncProgress(content: IosSourceContent, service: Int): Boolean {
        if (service == comickId || !supportsProgress(service)) return false
        return authenticated(service) { session ->
            val local = localProgress(content)
            if (local <= 0) return@authenticated false
            val stored = library.database.getScrobblingDao().findByLocalManga(service, content.value.id) ?: return@authenticated false
            val kind = accountKind(content.mediaKind, stored.mediaType)
            val target = if (kind == "VIDEO_MOVIE") 1 else local
            if (target <= stored.chapter) return@authenticated false
            val remote = api.entry(session, stored.targetId, kind) ?: return@authenticated false
            if (target <= remote.progress) return@authenticated false
            // Progress-only writes preserve the remote status, score and notes.
            val updated = api.advance(session, kind, remote, target)
            save(content, service, updated)
            true
        }
    }

    fun supportsCommunityPosting(service: Int): Boolean = api.supportsCommunityPosting(service)

    @Throws(Exception::class)
    suspend fun postCommunityComment(
        service: Int,
        mediaKind: String,
        remoteId: Long?,
        text: String,
        score: Float? = null,
    ): Boolean = authenticated(service) { session ->
        api.postCommunityComment(session, mediaKind, remoteId, text, score)
        true
    }

    @Throws(Exception::class)
    suspend fun replyToCommunityThread(
        service: Int,
        targetId: String,
        isForumThread: Boolean,
        text: String,
    ): Boolean = authenticated(service) { session ->
        api.replyToCommunityThread(session, targetId, isForumThread, text)
        true
    }

    private fun supportsAccount(service: Int): Boolean =
        PublicTrackingSite.entries.firstOrNull { it.id == service }?.supportsAccount == true

    private fun supportsProgress(service: Int): Boolean =
        PublicTrackingSite.entries.firstOrNull { it.id == service }?.supportsProgress == true

    private fun requireAccountSupport(service: Int) {
        require(supportsAccount(service)) { localized("此网站暂不支持账号登录") }
    }

    private suspend fun save(content: IosSourceContent, service: Int, entry: TrackingEntry) {
        val item = SourceTracking(library.database).bindings(content.value.id)
            .firstOrNull { it.service == service && it.remoteId == entry.remoteId }
        val entity = ScrobblingEntity(service, if (service == comickId) 0 else entry.entryId.toInt(), content.value.id,
            entry.remoteId, api.wireStatus(service, entry.status, content.mediaKind),
            if (service == comickId) 0 else entry.progress, entry.note, entry.score / 10f,
            if (service == 7) when { item?.siteUrl?.contains("/movies/") == true -> "movies"
                item?.siteUrl?.contains("/tv/") == true -> "tv"; else -> "anime" }
            // Android's TMDB media type; odd ids are shows.
            else if (service == 9) if (entry.remoteId and 1L == 1L) "tv" else "movie"
            else if (content.mediaKind == "VIDEO") "anime" else "manga", item?.title, item?.coverUrl, item?.siteUrl,
            remoteHid = entry.rawHid, rawProgress = entry.rawProgress, rawVolume = entry.rawVolume)
        library.database.useWriterConnection { connection -> connection.immediateTransaction {
            library.database.getScrobblingDao().deleteByLocalManga(service, content.value.id)
            library.database.getScrobblingDao().upsert(entity)
        } }
    }

    private fun accountKind(kind: String, remoteType: String?): String = when (remoteType) {
        "tv" -> "VIDEO_TV"; "movies", "movie" -> "VIDEO_MOVIE"; else -> kind
    }

    private suspend fun accountSession(service: Int): TrackingSession? =
        when (service) {
            mangaBakaId -> mangaBakaStore?.load()
            comickId -> comickStore?.load()
            else -> sessions[service]
        }

    /**
     * A crash must never cause the retired refresh token to be replayed, and leaving the page must not interrupt
     * the exchange. The old pair is kept only when the request was never processed.
     */
    private suspend fun rotateComick(store: IosComickKeychainStore, session: TrackingSession): TrackingSession {
        store.beginRotation(session)
        try {
            val replacement = api.refresh(session)
            require(replacement.service == session.service && replacement.userId == session.userId &&
                !replacement.accessToken.isBlank() && !replacement.refreshToken.isNullOrBlank() &&
                replacement.refreshToken != session.refreshToken)
            store.finishRotation(replacement)
            return replacement
        } catch (error: Exception) {
            if (isComicKRefreshUnsent(error, ::isConnectFailure)) store.cancelRotation(session)
            throw error
        }
    }

    private fun isConnectFailure(error: Throwable) = error is DarwinHttpRequestException && error.origin.code in listOf(
        NSURLErrorNotConnectedToInternet, NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed,
        NSURLErrorCannotConnectToHost, NSURLErrorDataNotAllowed, NSURLErrorSecureConnectionFailed)

    private suspend fun <T> authenticated(service: Int, action: suspend (TrackingSession) -> T): T = friendly { mutex.withLock {
        if (service == mangaBakaId) return@withLock requireNotNull(mangaBakaSession).withSession(action)
        if (service == comickId) {
            val store = requireNotNull(comickStore)
            val session = store.load() ?: error(localized("请先连接 %@ 账号", trackingSiteTitle(service)))
            return@withLock try {
                action(session)
            } catch (error: ResponseException) {
                if (error.response.status.value != 401 || session.refreshToken.isNullOrBlank()) throw error
                action(withContext(NonCancellable) { rotateComick(store, session) })
            }
        }
        val session = sessions[service] ?: error(localized("请先连接 %@ 账号", trackingSiteTitle(service)))
        try {
            action(session)
        } catch (error: ResponseException) {
            if (error.response.status.value != 401) throw error
            if (session.refreshToken == null) throw IllegalStateException(localized("授权已过期，请重新连接账号"), error)
            val refreshed = api.refresh(session)
            sessions[service] = refreshed
            action(refreshed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
    } }

    private suspend fun <T> friendly(action: suspend () -> T): T = try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: HttpRequestTimeoutException) {
        throw IllegalStateException(localized("连接超时，请检查网络后重试"), error)
    } catch (error: MangaBakaAccountHttpException) {
        throw IllegalStateException(localized("网站暂时无法响应（HTTP %@），请稍后重试", error.status), error)
    } catch (error: ResponseException) {
        val status = error.response.status.value
        throw IllegalStateException(when (status) {
            400, 422 -> localized("网站未接受当前信息，请检查账号或追踪内容后重试")
            401, 403 -> localized("授权无效或已过期，请重新连接账号")
            429 -> localized("请求过于频繁，请稍后重试")
            else -> localized("网站暂时无法响应（HTTP %@），请稍后重试", status)
        }, error)
    }
}

/** A single Keychain item holds either a usable session or a marker that forces browser reconnect. */
private class IosMangaBakaKeychainStore(private val read: () -> String?, private val write: (String?) -> String?) :
    MangaBakaRotationStore {
    override suspend fun load(): TrackingSession? = read()?.takeUnless { it == PENDING }?.let {
        Json.decodeFromString<TrackingSession>(it).also { session ->
            require(session.service == PublicTrackingSite.MANGABAKA.id && session.userId.toLongOrNull()
                ?.let { id -> id > 0 } == true && session.accessToken.isNotBlank())
        }
    }

    override suspend fun beginRotation(expected: TrackingSession) {
        check(load() == expected)
        replace(PENDING)
    }

    override suspend fun finishRotation(replacement: TrackingSession) {
        check(read() == PENDING)
        save(replacement)
    }

    fun save(session: TrackingSession) = replace(Json.encodeToString(session))
    fun clear() = replace(null)
    private fun replace(value: String?) { write(value)?.let { error(it) } }

    private companion object { const val PENDING = "mangabaka-reauthorization-required" }
}


/** Durable rotation state for ComicK, kept separately from the MangaBaka credential slot. */
internal class IosComickKeychainStore(private val read: () -> String?, private val write: (String?) -> String?) {
    fun load(): TrackingSession? = read()?.takeUnless { it.startsWith(PENDING) }?.let {
        Json.decodeFromString<TrackingSession>(it).also { session ->
            require(session.service == PublicTrackingSite.COMICK.id)
            require(session.userId.matches(uuidPattern))
            require(session.accessToken.isNotBlank())
            check("library:read" in session.grantedScopes.orEmpty().split(' '))
        }
    }

    fun beginRotation(expected: TrackingSession) {
        check(load() == expected)
        // The marker carries no credential, only which account has to reconnect.
        replace("$PENDING:${expected.userId}")
    }

    /** Only for an exchange that never reached the server. */
    fun cancelRotation(expected: TrackingSession) {
        check(read() == "$PENDING:${expected.userId}")
        save(expected)
    }

    fun lastAccount(): String? {
        val value = read() ?: return null
        if (value.startsWith(PENDING)) return value.substringAfter(':', "").takeIf { it.matches(uuidPattern) }
        return runCatching { load() }.getOrNull()?.userId
    }

    fun finishRotation(replacement: TrackingSession) {
        check(read() == "$PENDING:${replacement.userId}")
        save(replacement)
    }

    fun save(session: TrackingSession) = replace(Json.encodeToString(session))
    fun clear() = replace(null)
    private fun replace(value: String?) { write(value)?.let { error(it) } }

    private companion object {
        const val PENDING = "comick-reauthorization-required"
        val uuidPattern = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    }
}
