package org.skepsun.kototoro.core.network.webview.adblock

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.annotation.WorkerThread
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.sink
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.ext.isNotEmpty
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.util.await
import org.skepsun.kototoro.parsers.util.requireBody
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import java.net.HttpURLConnection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AdBlock @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
) {

    val isEnabled: Boolean
        get() = settings.isAdBlockEnabled

    @WorkerThread
    fun shouldLoadUrl(url: String, baseUrl: String?): Boolean {
        if (!settings.isAdBlockEnabled) {
            return true
        }
        return shouldLoadUrl(
            url.lowercase().toHttpUrlOrNull() ?: return true,
            baseUrl?.lowercase()?.toHttpUrlOrNull(),
        )
    }

    @WorkerThread
    fun shouldLoadUrl(url: HttpUrl, baseUrl: HttpUrl?): Boolean {
        if (!settings.isAdBlockEnabled) {
            return true
        }
        if (isCloudflareChallengeInfrastructure(url)) {
            return true
        }
        val loadedRules = loadOrParseRules()
        val rule = loadedRules[url, baseUrl]
        if (rule != null) {
            Log.i(TAG, "Blocked $url by $rule")
        }
        return rule == null
    }

    private fun isCloudflareChallengeInfrastructure(url: HttpUrl): Boolean {
        val host = url.host
        return host == "challenges.cloudflare.com" ||
            host.endsWith(".challenges.cloudflare.com") ||
            url.encodedPath.startsWith("/cdn-cgi/")
    }

    @WorkerThread
    private fun loadOrParseRules(): RulesList {
        val path = listFile(context).absolutePath
        cachedRules?.takeIf { it.path == path }?.let { return it.rules }
        return synchronized(rulesLock) {
            cachedRules?.takeIf { it.path == path }?.rules
                ?: parseRules().also { cachedRules = CachedRules(path, it) }.let { it }
        }
    }

    @WorkerThread
    private fun parseRules(): RulesList {
        val file = listFile(context)
        if (!file.isFile || file.length() == 0L) {
            return EMPTY_RULES
        }
        return runCatchingCancellable {
            file.useLines { lines ->
                val rules = RulesList()
                lines.forEach { line -> rules.add(line) }
                rules.trimToSize()
                rules
            }
        }.onFailure { e ->
            e.printStackTraceDebug()
        }.getOrDefault(EMPTY_RULES)
    }

    class Updater @Inject constructor(
        @ApplicationContext private val context: Context,
        @BaseHttpClient private val okHttpClient: OkHttpClient,
    ) {

        suspend fun updateList() {
            val file = listFile(context)
            val dateFormat = SimpleDateFormat(CommonHeaders.DATE_FORMAT, Locale.ENGLISH)
            val requestBuilder = Request.Builder()
                .url(EASYLIST_URL)
                .get()
            if (file.exists() && file.isNotEmpty()) {
                val lastModified = file.lastModified()
                requestBuilder.header(CommonHeaders.IF_MODIFIED_SINCE, dateFormat.format(Date(lastModified)))
            }
            okHttpClient.newCall(
                requestBuilder.build(),
            ).await().use { response ->
                if (response.code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return
                }
                val lastModified = response.header(CommonHeaders.LAST_MODIFIED)?.let {
                    runCatching {
                        dateFormat.parse(it)
                    }.getOrNull()
                }?.time ?: System.currentTimeMillis()
                response.requireBody().source().use { source ->
                    file.sink().use { sink ->
                        source.readAll(sink)
                    }
                    file.setLastModified(lastModified)
                }
                invalidateRules()
            }
        }

    }

    companion object {

        private data class CachedRules(
            val path: String,
            val rules: RulesList,
        )

        private val rulesLock = Any()
        private val EMPTY_RULES = RulesList()

        @Volatile
        private var cachedRules: CachedRules? = null

        internal fun invalidateRules() {
            synchronized(rulesLock) {
                cachedRules = null
            }
        }

        @VisibleForTesting
        internal fun setRulesForTest(context: Context, rulesList: RulesList?) {
            synchronized(rulesLock) {
                cachedRules = rulesList?.let { CachedRules(listFile(context).absolutePath, it) }
            }
        }

        internal fun listFile(context: Context): File {
            val root = File(context.externalCacheDir ?: context.cacheDir, LIST_DIR)
            root.mkdir()
            return File(root, LIST_FILENAME)
        }

        private const val LIST_FILENAME = "easylist.txt"
        private const val LIST_DIR = "adblock"
        private const val EASYLIST_URL = "https://easylist.to/easylist/easylist.txt"
        private const val TAG = "AdBlock"
    }
}
