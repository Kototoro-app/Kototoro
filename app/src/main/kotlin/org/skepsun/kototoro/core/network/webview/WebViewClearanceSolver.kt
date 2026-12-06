package org.skepsun.kototoro.core.network.webview

import android.content.Context
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.Request
import org.skepsun.kototoro.core.network.UserAgentProvider
import org.skepsun.kototoro.core.network.cloudflare.CLEARANCE_COOKIE_NAMES
import org.skepsun.kototoro.core.network.cloudflare.CLEARANCE_SOLVE_TIMEOUT_MS
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolveDecision
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolveTracker
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.cloudflare.safeForBrowser
import org.skepsun.kototoro.core.network.cookies.MutableCookieJar
import org.skepsun.kototoro.core.network.proxy.ProxyProvider
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Mihon/Komikku 风格的 Cloudflare 求解器（用于 CloudflareStrategy.MIHON）。
 *
 * 与原流程（transport / activity）不同，这是 OkHttp 拦截器级别的离屏求解：
 * 1. 用 [Request] 的 URL 与安全头在离屏 [WebView] 中加载同一页面；
 * 2. Cloudflare 在此 WebView 内下发并执行挑战；
 * 3. 挑战通过后 WebView 与 OkHttp 共享同一 CookieManager（[org.skepsun.kototoro.core.network.cookies.AndroidCookieJar]），
 *    新的 `cf_clearance` 写入共享 Cookie 存储；
 * 4. 调用方检测到新 clearance 后重试原请求。
 *
 * 移植自 komikku 的 CloudflareInterceptor / WebViewInterceptor（约 240 行）。
 * 注意：本类的方法必须在工作线程调用（OkHttp 拦截器场景），WebView 操作会投递到主线程。
 *
 * 自 2026-08 起为 [suspend] 函数：可被 [CloudflareSolveCoordinator] 取消 —— 当该 host 的
 * 最后一个等待者被取消时，求解协程被取消，WebView 会停止加载并销毁；超时同样走取消路径。
 */
@Singleton
class WebViewClearanceSolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookieJar: CookieJar,
    private val proxyProvider: ProxyProvider,
    private val settings: AppSettings,
) : ClearanceSolver {

    private val executor = ContextCompat.getMainExecutor(context)

    /**
     * 在离屏 WebView 中求解 [request] 的 Cloudflare 挑战。
     * 返回 true 当且仅当检测到新的 `cf_clearance`（与求解前不同）。
     * 求解前会移除旧的 `cf_clearance`，以便把“新 cookie 出现”当作成功信号。
     *
     * 超时（[CLEARANCE_SOLVE_TIMEOUT_MS]）或协程取消时返回 false 并销毁 WebView；
     * WebView 的创建、停止与销毁始终发生在主线程。
     */
    override suspend fun solve(request: Request): Boolean {
        val url = request.url.toString()
        runCatching { proxyProvider.applyWebViewConfig() }.onFailure { error ->
            android.util.Log.w(TAG, "applyWebViewConfig failed: $url", error)
        }
        val oldClearance = CloudFlareHelper.getClearanceCookie(cookieJar, url)
        removeClearance(request)
        val headers = request.headers.safeForBrowser()

        return withTimeoutOrNull(CLEARANCE_SOLVE_TIMEOUT_MS) {
            var session: SolveSession? = null
            try {
                suspendCancellableCoroutine { continuation ->
                    val s = SolveSession(url, oldClearance, request, headers) { result ->
                        continuation.resume(result)
                    }
                    session = s
                    continuation.invokeOnCancellation { s.destroy() }
                    s.start()
                }
            } finally {
                session?.destroy()
            }
        } ?: false
    }

    private fun removeClearance(request: Request) {
        (cookieJar as? MutableCookieJar)?.removeCookies(
            request.url,
            androidx.core.util.Predicate { it.name in CLEARANCE_COOKIE_NAMES },
        )
        runCatching { CookieManager.getInstance().flush() }
    }

    private fun createWebView(request: Request): WebView {
        return WebView(context.applicationContext).apply {
            // 沿用请求的 UA，保证 WebView 与 OkHttp 指纹一致（Cloudflare 按 UA 绑定 cookie）。
            // CloudFlareInterceptor 先于 CommonHeadersInterceptor 运行，请求此时往往还没有 UA；
            // 重试时实际发出的是 UserAgentProvider 的 UA，所以这里也用它，而不是 WebView 自带的（含 "; wv"）。
            configureCloudflareWebViewBase(
                userAgent = request.header("User-Agent") ?: UserAgentProvider.get(context),
                cacheMode = WebSettings.LOAD_NO_CACHE,
            )
            layoutOffscreenForChallenge()
        }
    }

    /**
     * Owns one off-screen WebView solve: create/load on the main thread, settle exactly once,
     * destroy at most once. Destroy is safe to call from any thread and before/after creation.
     */
    private inner class SolveSession(
        private val url: String,
        private val oldClearance: String?,
        private val request: Request,
        private val headers: Map<String, String>,
        private val onSettled: (Boolean) -> Unit,
    ) {
        @Volatile
        var webView: WebView? = null

        /** Mihon's solve rules, shared with the Windows solver. */
        private val tracker = ClearanceSolveTracker(url)

        private val mainHandler = Handler(Looper.getMainLooper())
        private val settled = AtomicBoolean(false)
        private val destroyed = AtomicBoolean(false)

        private val pollRunnable = object : Runnable {
            override fun run() {
                if (settled.get() || destroyed.get()) return
                val activeView = webView
                if (activeView == null) {
                    decide(ClearanceSolveDecision.FAILED)
                    return
                }
                if (hasNewClearance()) {
                    settle(true)
                    return
                }
                activeView.evaluateJavascript(CF_STATE_JS) { raw ->
                    if (settled.get() || destroyed.get()) return@evaluateJavascript
                    val state = parseCloudFlarePageState(raw)
                    decide(tracker.onPageState(state, hasNewClearance(), System.currentTimeMillis()))
                    if (!settled.get() && !destroyed.get()) {
                        mainHandler.postDelayed(this, CF_STATE_POLL_INTERVAL_MS)
                    }
                }
            }
        }

        fun start() {
            executor.execute {
                if (destroyed.get()) {
                    // 求解在创建 WebView 之前已被取消。
                    return@execute
                }
                val created = try {
                    createWebView(request)
                } catch (e: Exception) {
                    android.util.Log.w(TAG, "createWebView failed: $url", e)
                    settle(false)
                    return@execute
                }
                webView = created
                if (destroyed.get()) {
                    // destroy 与创建发生竞态，立即在主线程销毁。
                    created.destroySafely()
                    return@execute
                }
                created.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, finishedUrl: String) {
                        decide(tracker.onPageFinished(finishedUrl, hasNewClearance()))
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            // 403/503: the challenge page, wait for its JS; any other error cannot be solved here.
                            decide(tracker.onMainFrameHttpError(errorResponse?.statusCode ?: 0))
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame != true) return
                        if (hasNewClearance()) {
                            settle(true)
                            return
                        }
                        val errorCode = error?.errorCode
                        if (errorCode == ERROR_UNKNOWN) {
                            android.util.Log.d(
                                TAG,
                                "Ignoring transient main-frame ERROR_UNKNOWN during clearance solve: url=$url",
                            )
                            return
                        }
                        android.util.Log.w(
                            TAG,
                            "Main-frame error during clearance solve: code=$errorCode, url=$url",
                        )
                        decide(ClearanceSolveDecision.FAILED)
                    }

                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?,
                    ) {
                        if (settings.isSSLBypassEnabled) {
                            handler?.proceed()
                            return
                        }
                        handler?.cancel()
                        android.util.Log.w(TAG, "SSL error during clearance solve: url=$url")
                        decide(ClearanceSolveDecision.FAILED)
                    }
                }
                created.loadUrl(url, headers)
                if (!settled.get() && !destroyed.get()) {
                    mainHandler.postDelayed(pollRunnable, CF_STATE_POLL_INTERVAL_MS)
                }
            }
        }

        private fun hasNewClearance(): Boolean {
            val current = CloudFlareHelper.getClearanceCookie(cookieJar, url)
            return current != null && current != oldClearance
        }

        /** 幂等；把 stop+destroy 投递到主线程执行。 */
        fun destroy() {
            if (!destroyed.compareAndSet(false, true)) {
                return
            }
            mainHandler.removeCallbacks(pollRunnable)
            executor.execute {
                webView?.destroySafely()
            }
        }

        private fun decide(decision: ClearanceSolveDecision) {
            when (decision) {
                ClearanceSolveDecision.SOLVED -> settle(true)
                ClearanceSolveDecision.FAILED -> settle(false)
                ClearanceSolveDecision.WAIT -> Unit
            }
        }

        private fun settle(result: Boolean) {
            if (settled.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(pollRunnable)
                if (result) {
                    runCatching { CookieManager.getInstance().flush() }
                }
                onSettled(result)
            }
        }
    }

    private companion object {
        const val TAG = "WebViewClearanceSolver"
        const val CF_STATE_POLL_INTERVAL_MS = 500L
    }
}
