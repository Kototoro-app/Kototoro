package org.skepsun.kototoro.scrobbling.common.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Job
import org.jsoup.internal.StringUtil.StringJoiner
import org.skepsun.kototoro.parsers.util.nullIfEmpty
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser

private const val KEY_ACCESS_TOKEN = "access_token"
private const val KEY_REFRESH_TOKEN = "refresh_token"
private const val KEY_USER = "user"

class ScrobblerStorage(context: Context, service: ScrobblerService) {

    private val prefs = context.getSharedPreferences(service.name, Context.MODE_PRIVATE)

    // The storage is a per-service singleton. Even logging back in with the same token starts a new generation.
    @Volatile
    internal var generation: Job = Job()
        private set

    /** The generation that the current one continues with a renewed token. None after a login or logout. */
    private var renewedGeneration: Job? = null

    private fun invalidateReports() {
        generation.cancel()
        generation = Job()
        renewedGeneration = null
    }

    /** A late OAuth refresh must not restore credentials after logout or replace a subsequent login. */
    @Synchronized
    internal fun replaceTokens(expected: Job, access: String, refresh: String?, isRefresh: Boolean) {
        check(expected === generation) { "Tracker account changed during authorization" }
        invalidateReports()
        if (isRefresh) renewedGeneration = expected
        prefs.edit(commit = true) {
            putString(KEY_ACCESS_TOKEN, access)
            putString(KEY_REFRESH_TOKEN, refresh)
            if (!isRefresh) remove(KEY_USER)
        }
    }

    @Synchronized
    internal fun reportSession(service: ScrobblerService): ReportSession? {
        val token = accessToken?.takeIf { it.isNotBlank() } ?: return null
        val account = user?.takeIf { it.service == service } ?: return null
        return ReportSession(account.id, token, generation)
    }

    /** Whether the login of that time still holds. Renewing its token does not end it, a logout or another login does. */
    @Synchronized
    internal fun isSameLogin(since: Job): Boolean = since === generation || since === renewedGeneration

    /** The login of [session] with its new token, null if it was not renewed or has ended. */
    @Synchronized
    internal fun renewed(service: ScrobblerService, session: ReportSession): ReportSession? =
        reportSession(service)?.takeIf { renewedGeneration === session.generation && it.userId == session.userId }

    @Synchronized
    internal fun matches(session: ReportSession): Boolean =
        session.generation === generation && session.token == accessToken && session.userId == user?.id

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        @Synchronized set(value) {
            invalidateReports()
            prefs.edit(commit = true) { putString(KEY_ACCESS_TOKEN, value) }
        }

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) = prefs.edit(commit = true) { putString(KEY_REFRESH_TOKEN, value) }

    var user: ScrobblerUser?
        get() = prefs.getString(KEY_USER, null)?.let {
            val lines = it.lines()
            if (lines.size != 4) {
                return@let null
            }
            ScrobblerUser(
                id = lines[0].toLong(),
                nickname = lines[1],
                avatar = lines[2].nullIfEmpty(),
                service = ScrobblerService.valueOf(lines[3]),
            )
        }
        @Synchronized set(value) {
            if (user?.id != value?.id) invalidateReports()
            prefs.edit {
                if (value == null) {
                    remove(KEY_USER)
                    return@edit
                }
                val str = StringJoiner("\n")
                    .add(value.id)
                    .add(value.nickname)
                    .add(value.avatar.orEmpty())
                    .add(value.service.name)
                    .complete()
                putString(KEY_USER, str)
            }
        }

    operator fun get(key: String): String? = prefs.getString(key, null)

    operator fun set(key: String, value: String?) = prefs.edit { putString(key, value) }

    /** Persist related rotating credentials together in one atomic preference entry. */
    fun setSync(key: String, value: String?) {
        check(prefs.edit().putString(key, value).commit()) { "Could not persist tracker session" }
    }

    @Synchronized
    fun clear() {
        invalidateReports()
        prefs.edit { clear() }
    }
}
