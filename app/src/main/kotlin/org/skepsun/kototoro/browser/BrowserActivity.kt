package org.skepsun.kototoro.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.webkit.WebView
import android.webkit.CookieManager
import androidx.activity.result.contract.ActivityResultContract
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.core.network.jsonsource.LegadoHttpClient
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import org.skepsun.kototoro.core.exceptions.resolve.CaptchaAutoResolveCoordinator
import org.skepsun.kototoro.core.javascript.BrowserVerificationBridge
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.cookies.MutableCookieJar
import org.skepsun.kototoro.core.network.cookies.sensitiveValueFingerprint
import org.skepsun.kototoro.core.network.webview.CF_CLEARANCE_COOKIE
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.model.ContentSource
import kotlin.coroutines.resume

@AndroidEntryPoint
class BrowserActivity : BaseBrowserActivity() {

    @javax.inject.Inject
    lateinit var legadoHttpClient: LegadoHttpClient

    @javax.inject.Inject
    lateinit var captchaAutoResolveCoordinator: CaptchaAutoResolveCoordinator

    @javax.inject.Inject
    lateinit var cookieJar: MutableCookieJar

    private var clearancePollingJob: Job? = null

    private var pendingResult = RESULT_CANCELED
    private var successCookieUrl: String? = null
    private var successCookieName: String? = null
    private var initialSuccessCookieValue: String? = null
    private var browserWaitToken: String? = null
    private var browserWaitCompleted = false
    private var initialHtml: String? = null
    private var refetchAfterSuccess: Boolean = true
    private var autoSavingVerificationResult = false
    private var cfResolveResultNotified = false
    private var sourceRequestHeaders: Map<String, String> = emptyMap()

    override fun onCreate2(savedInstanceState: Bundle?, source: ContentSource, repository: ParserContentRepository?) {
        sourceRequestHeaders = repository?.getRequestHeaders().orEmpty()
        setDisplayHomeAsUp(isEnabled = true, showUpAsClose = true)
        successCookieUrl = intent?.getStringExtra(AppRouter.KEY_SUCCESS_COOKIE_URL)
        successCookieName = intent?.getStringExtra(AppRouter.KEY_SUCCESS_COOKIE_NAME)
        browserWaitToken = intent?.getStringExtra(AppRouter.KEY_BROWSER_WAIT_TOKEN)
        initialHtml = intent?.getStringExtra(AppRouter.KEY_BROWSER_HTML)
        refetchAfterSuccess = intent?.getBooleanExtra(AppRouter.KEY_BROWSER_REFETCH_AFTER_SUCCESS, true) ?: true
        val isCloudflareVerification = isCloudflareVerificationSession()
        val bypassAdBlock = isCloudflareVerification ||
            intent?.getBooleanExtra(AppRouter.KEY_BYPASS_ADBLOCK, false) == true
        browserWebView.webViewClient = BrowserClient(this, adBlock, bypassAdBlock = bypassAdBlock)
        initialSuccessCookieValue = getSuccessCookieValue()
        logCookieState("open", initialSuccessCookieValue)
        logBrowserState("open", intent?.dataString)
        lifecycleScope.launch {
            try {
                proxyProvider.applyWebViewConfig()
            } catch (e: Exception) {
                e.printStackTraceDebug()
                showBrowserMessage(e.getDisplayMessage(resources))
            }
            if (isCloudflareVerification && savedInstanceState == null) {
                val cookieHttpUrl = successCookieUrl?.toHttpUrlOrNull()
                if (cookieHttpUrl != null) {
                    withContext(Dispatchers.Default) {
                        cookieJar.removeCookies(cookieHttpUrl) { cookie ->
                            cookie.name == successCookieName
                        }
                    }
                    flushBrowserCookies()
                    initialSuccessCookieValue = getSuccessCookieValue()
                }
            }
            if (isCloudflareVerification) {
                startSuccessCookiePolling()
            }
            if (savedInstanceState == null) {
                val url = intent?.dataString
                if (url.isNullOrEmpty()) {
                    finishAfterTransition()
                } else {
                    onTitleChanged(
                        intent?.getStringExtra(AppRouter.KEY_TITLE) ?: getString(R.string.loading_),
                        url,
                    )
                    val html = initialHtml
                    if (!html.isNullOrBlank()) {
                        browserWebView.loadDataWithBaseURL(url, html, "text/html", "UTF-8", url)
                    } else {
                        val loadHeaders = if (isCloudflareVerification) {
                            sourceRequestHeaders.filterKeys { key ->
                                !key.equals(CommonHeaders.USER_AGENT, ignoreCase = true) &&
                                    !key.equals(CommonHeaders.COOKIE, ignoreCase = true)
                            }
                        } else {
                            sourceRequestHeaders
                        }
                        if (loadHeaders.isEmpty()) {
                            browserWebView.loadUrl(url)
                        } else {
                            browserWebView.loadUrl(url, loadHeaders)
                        }
                    }
                }
            }
        }
    }

    override fun onLoadingStateChanged(isLoading: Boolean) {
        super.onLoadingStateChanged(isLoading)
        maybeCompleteAfterVerification()
    }

    override fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) {
        super.onTitleChanged(title, subtitle)
        maybeCompleteAfterVerification()
    }

    override fun onPageFinished(webView: WebView, url: String) {
        logBrowserState("page_finished", url)
        flushBrowserCookies()
        if (browserWaitCompleted || autoSavingVerificationResult) {
            return
        }
        lifecycleScope.launch {
            val hasChallengeMarker = runCatching { detectChallengeMarker(webView) }.getOrDefault(false)
            if (!hasChallengeMarker) {
                maybeAutoFinishAfterVerification()
            }
        }
    }

    override fun finish() {
        if (browserWaitToken != null && !browserWaitCompleted) {
            browserWaitCompleted = true
            lifecycleScope.launch {
                try {
                    withContext(NonCancellable) {
                        completeBrowserWait()
                    }
                } finally {
                    finish()
                }
            }
            return
        }
        clearancePollingJob?.cancel()
        logBrowserState("finish")
        flushBrowserCookies()
        val currentValue = getSuccessCookieValue()
        logCookieState("finish", currentValue)
        pendingResult = if (isSuccessCookieSatisfied(currentValue)) RESULT_OK else RESULT_CANCELED
        setResult(pendingResult)
        notifyCfResolveResult()
        super.finish()
    }

    override fun onPause() {
        flushBrowserCookies()
        super.onPause()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        menuInflater.inflate(R.menu.opt_browser, menu)
        return true
    }

    override fun onHistoryChanged() {
        super.onHistoryChanged()
        invalidateOptionsMenu()
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val prepared = super.onPrepareOptionsMenu(menu)
        val showHistory = !isCloudflareVerificationSession()
        menu.findItem(R.id.action_browser_back)?.apply {
            isVisible = showHistory
            isEnabled = showHistory && browserWebView.canGoBack()
        }
        menu.findItem(R.id.action_browser_forward)?.apply {
            isVisible = showHistory
            isEnabled = showHistory && browserWebView.canGoForward()
        }
        return prepared
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            browserWebView.stopLoading()
            finishAfterTransition()
            true
        }

        R.id.action_browser_back -> {
            if (!isCloudflareVerificationSession() && browserWebView.canGoBack()) {
                browserWebView.goBack()
            }
            true
        }

        R.id.action_browser_forward -> {
            if (!isCloudflareVerificationSession() && browserWebView.canGoForward()) {
                browserWebView.goForward()
            }
            true
        }

        R.id.action_browser -> {
            if (!router.openExternalBrowser(browserWebView.url.orEmpty(), item.title)) {
                showBrowserMessage(getString(R.string.operation_not_supported), long = false)
            }
            true
        }

        R.id.action_reload -> {
            browserWebView.reload()
            true
        }

        R.id.action_clear_site_cookies -> {
            confirmClearSiteCookies()
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    private fun confirmClearSiteCookies() {
        val url = browserWebView.url?.toHttpUrlOrNull() ?: return
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_cookies)
            .setMessage(R.string.clear_cookies_summary)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.clear_cookies) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.Default) { cookieJar.removeCookies(url, null) }
                    flushBrowserCookies()
                    browserWebView.reload()
                    showBrowserMessage(getString(R.string.cookies_cleared), long = false)
                }
            }
            .show()
    }

    class Contract : ActivityResultContract<InteractiveActionRequiredException, Boolean>() {
        override fun createIntent(
            context: Context,
            input: InteractiveActionRequiredException
        ): Intent = AppRouter.browserIntent(
            context = context,
            url = input.url,
            source = input.source,
            title = null,
        ).apply {
            if (input.bypassAdBlock) {
                putExtra(AppRouter.KEY_BYPASS_ADBLOCK, true)
            }
            input.userAgent?.let {
                putExtra(AppRouter.KEY_USER_AGENT, it)
            }
            input.successCookieUrl?.let {
                putExtra(AppRouter.KEY_SUCCESS_COOKIE_URL, it)
            }
            input.successCookieName?.let {
                putExtra(AppRouter.KEY_SUCCESS_COOKIE_NAME, it)
            }
        }

        override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == RESULT_OK
    }

    private fun isSuccessCookieSatisfied(currentValue: String? = null): Boolean {
        val cookieUrl = successCookieUrl ?: return true
        val cookieName = successCookieName ?: return true
        val resolvedCurrentValue = currentValue ?: getCookieValue(cookieUrl, cookieName)
        val isSatisfied = !resolvedCurrentValue.isNullOrEmpty() && resolvedCurrentValue != initialSuccessCookieValue
        android.util.Log.d(
            TAG,
            "success_check url=$cookieUrl cookie=$cookieName " +
                "initial=${sensitiveValueFingerprint(initialSuccessCookieValue)} " +
                "current=${sensitiveValueFingerprint(resolvedCurrentValue)} passed=$isSatisfied",
        )
        return isSatisfied
    }

    private fun getSuccessCookieValue(): String? {
        val cookieUrl = successCookieUrl ?: return null
        val cookieName = successCookieName ?: return null
        return getCookieValue(cookieUrl, cookieName)
    }

    private fun getCookieValue(url: String, name: String): String? {
        val raw = CookieManager.getInstance().getCookie(url) ?: return null
        return raw.split(';')
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotEmpty() }
    }

    private fun logCookieState(stage: String, cookieValue: String?) {
        val cookieUrl = successCookieUrl ?: return
        val cookieName = successCookieName ?: return
        val rawCookie = CookieManager.getInstance().getCookie(cookieUrl)
        android.util.Log.d(
            TAG,
            "cookie_state stage=$stage url=$cookieUrl cookie=$cookieName " +
                "fingerprint=${sensitiveValueFingerprint(cookieValue)} hasCookie=${!cookieValue.isNullOrEmpty()} " +
                "rawHasCfClearance=${rawCookie?.contains("$cookieName=") == true}",
        )
    }

    private fun logBrowserState(stage: String, url: String? = browserWebView.url) {
        val parsedUrl = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val rawCookies = url?.let { runCatching { CookieManager.getInstance().getCookie(it).orEmpty() }.getOrDefault("") }
        val parsedCookies = rawCookies
            .orEmpty()
            .split(';')
            .mapNotNull { rawCookie ->
                val parts = rawCookie.trim().split('=', limit = 2)
                parts.takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] }
            }
        val cookieNames = parsedCookies
            .map(Pair<String, String>::first)
            .distinct()
            .joinToString(",")
            .ifBlank { "<none>" }
        val clearance = parsedCookies.firstOrNull { it.first == "cf_clearance" }?.second
        val queryNames = parsedUrl?.queryParameterNames
            ?.joinToString(",")
            ?.ifBlank { "<none>" }
            ?: "<none>"
        android.util.Log.d(
            TAG,
            "browser_state stage=$stage host=${parsedUrl?.host ?: "<none>"} " +
                "path=${parsedUrl?.path ?: "<none>"} queryNames=$queryNames " +
                "cookieNames=[$cookieNames] cfClearanceFingerprint=${sensitiveValueFingerprint(clearance)} " +
                "uaFingerprint=${sensitiveValueFingerprint(browserWebView.settings.userAgentString)} " +
                "title=${browserWebView.title.orEmpty().take(80)}",
        )
    }

    private fun maybeCompleteAfterVerification() {
        lifecycleScope.launch {
            maybeAutoFinishAfterVerification()
        }
    }

    private suspend fun maybeAutoFinishAfterVerification() {
        if (browserWaitCompleted || autoSavingVerificationResult) return
        if (!hasSuccessCookieTarget()) return
        val currentValue = getSuccessCookieValue()
        if (!isSuccessCookieSatisfied(currentValue)) return
        autoSavingVerificationResult = true
        pendingResult = RESULT_OK
        logCookieState("auto_complete", currentValue)
        flushBrowserCookies()
        if (browserWaitToken != null) {
            browserWaitCompleted = true
            try {
                withContext(NonCancellable) {
                    completeBrowserWait()
                }
            } finally {
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        } else {
            // Funnel every completion through finish(): setResult, cookie flush and the
            // coordinator notification live in exactly one place, so no completion path
            // can bypass notifyCfResolveResult() again.
            finish()
        }
    }

    private fun hasSuccessCookieTarget(): Boolean {
        return !successCookieUrl.isNullOrBlank() && !successCookieName.isNullOrBlank()
    }

    private fun isCloudflareVerificationSession(): Boolean {
        return hasSuccessCookieTarget() && successCookieName == CF_CLEARANCE_COOKIE
    }

    private fun startSuccessCookiePolling() {
        if (clearancePollingJob?.isActive == true) return
        clearancePollingJob = lifecycleScope.launch {
            while (isActive && !isFinishing && !isDestroyed && !browserWaitCompleted && !autoSavingVerificationResult) {
                delay(CLEARANCE_POLL_INTERVAL_MS)
                if (isFinishing || isDestroyed || browserWaitCompleted || autoSavingVerificationResult) {
                    return@launch
                }
                maybeAutoFinishAfterVerification()
            }
        }
    }

    private fun flushBrowserCookies() {
        runCatching { CookieManager.getInstance().flush() }
    }

    private fun notifyCfResolveResult() {
        if (cfResolveResultNotified) return
        cfResolveResultNotified = true
        intent?.getStringExtra(EXTRA_CF_RESOLVE_KEY)?.let { resolveKey ->
            captchaAutoResolveCoordinator.notifyResolveResult(resolveKey, pendingResult == RESULT_OK)
        }
    }

    private suspend fun completeBrowserWait() {
        val token = browserWaitToken ?: return
        val url = browserWebView.url.orEmpty().ifBlank { intent?.dataString.orEmpty() }
        val html = when {
            refetchAfterSuccess -> {
                runCatching { refetchHtml(url) }
                    .getOrElse { runCatching { captureHtml(browserWebView) }.getOrDefault("") }
            }
            else -> runCatching { captureHtml(browserWebView) }.getOrDefault("")
        }
        BrowserVerificationBridge.complete(
            token,
            BrowserVerificationBridge.Result(
                url = url,
                html = html,
            ),
        )
    }

    private suspend fun captureHtml(webView: WebView): String {
        return suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML : ''") { result ->
                val html = result
                    ?.removeSurrounding("\"")
                    ?.replace("\\u003C", "<")
                    ?.replace("\\u003E", ">")
                    ?.replace("\\n", "\n")
                    ?.replace("\\t", "\t")
                    ?.replace("\\\"", "\"")
                    ?.replace("\\\\", "\\")
                    .orEmpty()
                cont.resume(html)
            }
        }
    }

    private suspend fun detectChallengeMarker(webView: WebView): Boolean {
        return suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(
                """
                (function() {
                    try {
                        return !!window._cf_chl_opt
                            || document.documentElement.outerHTML.indexOf('cf-browser-verification') >= 0
                            || document.documentElement.outerHTML.indexOf('__cf_chl_opt') >= 0
                            || document.documentElement.outerHTML.indexOf('turnstile') >= 0;
                    } catch (e) {
                        return false;
                    }
                })()
                """.trimIndent(),
            ) { result ->
                cont.resume(result == "true")
            }
        }
    }

    private suspend fun refetchHtml(url: String): String {
        if (url.isBlank()) return ""
        val headers = buildMap<String, String> {
            val ua = intent?.getStringExtra(AppRouter.KEY_USER_AGENT)
            if (!ua.isNullOrBlank()) {
                put(CommonHeaders.USER_AGENT, ua)
            }
        }
        return withContext(Dispatchers.IO) {
            legadoHttpClient.get(url, headers).use { it.body?.string().orEmpty() }
        }
    }

    companion object {
        const val EXTRA_CF_RESOLVE_KEY = "cf_resolve_key"
        const val TAG = "BrowserActivity"
        private const val CLEARANCE_POLL_INTERVAL_MS = 500L
    }
}
