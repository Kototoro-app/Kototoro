package org.skepsun.kototoro.cloudstream.runtime

import android.util.Log
import android.webkit.CookieManager
import com.lagradost.cloudstream3.network.WebViewResolver
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.network.CloudflareHostCooldown
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator
import org.skepsun.kototoro.core.network.webview.WebViewExecutor
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.CloudflareStrategy
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves Cloudflare before Cloudstream failures escape into Kototoro's global captcha flow.
 *
 * Cloudstream is the EXCEPTION to the global solver: the plugin's own CF solver
 * ([resolveWithCloudstream]) runs FIRST; only when it fails to obtain clearance does the host
 * go through the global [CloudflareSolveCoordinator] solver as a fallback, then (TRANSPORT
 * strategy only) the browser transport marks the last resort.
 */
internal class CloudstreamCloudflareInterceptor(
    private val webViewExecutor: WebViewExecutor,
    private val settings: AppSettings? = null,
    private val solveCoordinator: CloudflareSolveCoordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
    private val clearanceSolver: ClearanceSolver? = null,
    private val userAgentProvider: (() -> String)? = null,
    private val applyProxyConfig: (suspend () -> Unit)? = null,
) : Interceptor {
    private val resolverMutexes = ConcurrentHashMap<String, Mutex>()
    private val lastResolverAttemptAt = ConcurrentHashMap<String, Long>()
    private val lastResolverFailureAt = ConcurrentHashMap<String, Long>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return try {
            chain.proceed(request)
        } catch (error: CloudFlareProtectedException) {
            if (request.method != "GET") throw error
            resolveAndRetry(chain, request, error)
        }
    }

    private fun resolveAndRetry(
        chain: Interceptor.Chain,
        request: Request,
        originalError: CloudFlareProtectedException,
    ): Response = runBlocking {
        val host = request.url.host
        resolverMutexes.getOrPut(host) { Mutex() }.withLock {
            val lastFailure = lastResolverFailureAt[host] ?: 0L
            if (System.currentTimeMillis() - lastFailure < RESOLVER_RETRY_COOLDOWN_MS) {
                Log.i(TAG, "Skipping resolver after recent host failure: ${request.url}")
                throw exactRequestError(request, originalError)
            }
            try {
                resolveAndRetryLocked(chain, request, originalError)
            } catch (error: CloudFlareProtectedException) {
                lastResolverFailureAt[host] = System.currentTimeMillis()
                throw exactRequestError(request, error)
            }
        }
    }

    private suspend fun resolveAndRetryLocked(
        chain: Interceptor.Chain,
        request: Request,
        originalError: CloudFlareProtectedException,
    ): Response {
        Log.i(TAG, "Cloudstream resolver start: ${request.url}")
        runCatching { applyProxyConfig?.invoke() }
        val effectiveUserAgent = resolveEffectiveUserAgent(request)
        val effectiveRequest = request.withUserAgent(effectiveUserAgent)
        val hadClearance = hasClearance(effectiveRequest.url.toString())
        prepareBrowserSession(effectiveRequest, effectiveUserAgent)
        val hasClearanceAfter = hasClearance(effectiveRequest.url.toString())
        if (!hadClearance && hasClearanceAfter) {
            try {
                return chain.proceed(effectiveRequest)
            } catch (retryError: CloudFlareProtectedException) {
                Log.w(TAG, "OkHttp retry still protected; trying global solver: ${request.url}")
            }
        } else if (hadClearance) {
            Log.i(TAG, "Existing clearance was rejected by OkHttp; trying global solver: ${request.url}")
        } else {
            Log.w(TAG, "Cloudstream resolver did not obtain clearance; trying global solver: ${request.url}")
        }

        // 全局求解器回退：Cloudstream 插件自带 CF 求解器优先，失败后回到全局 host 协调求解器（与 MIHON 共享同一 CookieManager）。
        val globalSolved = clearanceSolver?.let { solver ->
            solveCoordinator.solve(effectiveRequest.url.host) { solver.solve(effectiveRequest) }
        } == true
        if (globalSolved) {
            try {
                return chain.proceed(effectiveRequest)
            } catch (retryError: CloudFlareProtectedException) {
                Log.w(TAG, "Global solver retry still protected: ${request.url}")
            }
        }

        if (settings?.cloudflareStrategy != CloudflareStrategy.TRANSPORT) {
            Log.i(
                TAG,
                "WebView transport not selected (strategy=${settings?.cloudflareStrategy}); skipping browser transport fallback: " + request.url,
            )
            throw originalError
        }

        val browserResponse = runCatchingCancellable {
            webViewExecutor.fetchWithBrowserContext(
                url = effectiveRequest.url.toString(),
                userAgent = effectiveUserAgent ?: WebViewResolver.getWebViewUserAgent(),
                headers = effectiveRequest.headers.toBrowserHeaders(),
                allowInteractiveChallenge = false,
                settleDelayMs = BROWSER_SETTLE_DELAY_MS,
                timeoutMs = BROWSER_TIMEOUT_MS,
            )
        }.onFailure { failure ->
            Log.w(TAG, "Browser response failed: ${request.url}", failure)
        }.getOrNull()

        if (browserResponse == null || browserResponse.isCloudflareResponse()) {
            throw originalError
        }
        Log.i(
            TAG,
            "Browser response accepted: url=${request.url} status=${browserResponse.status} " +
                "bodyLength=${browserResponse.body.length}",
        )
        return browserResponse.toOkHttpResponse(effectiveRequest)
    }

    private suspend fun prepareBrowserSession(request: Request, effectiveUserAgent: String?) {
        val host = request.url.host
        if (!hasClearance(request.url.toString())) {
            val now = System.currentTimeMillis()
            val lastAttempt = lastResolverAttemptAt[host] ?: 0L
            if (now - lastAttempt >= RESOLVER_RETRY_COOLDOWN_MS) {
                lastResolverAttemptAt[host] = now
                resolveWithCloudstream(request, effectiveUserAgent)
            }
        }
    }

    private fun exactRequestError(
        request: Request,
        cause: CloudFlareProtectedException,
    ): CloudFlareProtectedException = CloudFlareProtectedException(
        url = request.url.toString(),
        source = cause.source,
        headers = request.headers,
        method = request.method,
        body = cause.body,
        contentType = cause.contentType ?: request.body?.contentType()?.toString() ?: request.header("Content-Type"),
        originalUrl = cause.originalUrl,
    ).also { error ->
        if (cause !== error) error.addSuppressed(cause)
    }

    private suspend fun resolveWithCloudstream(request: Request, effectiveUserAgent: String?) {
        var sameHostRequestCount = 0
        val host = request.url.host
        val resolver = WebViewResolver(
            interceptUrl = Regex(".^"),
            userAgent = effectiveUserAgent,
            useOkhttp = false,
            additionalUrls = listOf(Regex(".")),
            timeout = RESOLVER_TIMEOUT_MS,
        )
        runCatchingCancellable {
            resolver.resolveUsingWebView(request) { webViewRequest ->
                if (webViewRequest.url.host != host || webViewRequest.url.encodedPath.startsWith("/cdn-cgi/")) {
                    return@resolveUsingWebView false
                }
                sameHostRequestCount++
                sameHostRequestCount > 1 && hasClearance(request.url.toString())
            }
        }.onFailure { failure ->
            Log.w(TAG, "Cloudstream WebView resolver failed: ${request.url}", failure)
        }
    }

    internal fun resolveEffectiveUserAgent(request: Request): String? {
        return request.header(CommonHeaders.USER_AGENT)?.takeIf { it.isNotBlank() }
            ?: userAgentProvider?.invoke()?.takeIf { it.isNotBlank() }
    }

    private fun Request.withUserAgent(userAgent: String?): Request {
        if (userAgent.isNullOrBlank() || header(CommonHeaders.USER_AGENT) == userAgent) {
            return this
        }
        return newBuilder()
            .header(CommonHeaders.USER_AGENT, userAgent)
            .build()
    }

    private fun hasClearance(url: String): Boolean {
        return (
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                ?.split(';')
                ?.any { it.trim().startsWith("cf_clearance=") }
                == true
        )
    }

    private fun Headers.toBrowserHeaders(): Map<String, String> = names()
        .filterNot { name -> name in BROWSER_MANAGED_HEADERS }
        .associateWith(::get)
        .filterValues { it != null }
        .mapValues { it.value.orEmpty() }

    private fun WebViewExecutor.BrowserFetchResult.isCloudflareResponse(): Boolean {
        if (status == 403 || status == 503) return true
        return CLOUDFLARE_MARKERS.any { body.contains(it, ignoreCase = true) }
    }

    private fun WebViewExecutor.BrowserFetchResult.toOkHttpResponse(request: Request): Response {
        val responseHeaders = Headers.Builder()
        headers.forEach { (name, value) ->
            runCatching { responseHeaders.add(name, value) }
        }
        val contentType = headers.entries
            .firstOrNull { it.key.equals("content-type", ignoreCase = true) }
            ?.value
            ?.toMediaTypeOrNull()
        val responseCode = status.takeIf { it in 100..599 } ?: 200
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(responseCode)
            .message(statusText.ifBlank { "WebView" })
            .headers(responseHeaders.build())
            .body(body.toResponseBody(contentType))
            .build()
    }

    private companion object {
        const val TAG = "CloudstreamCfResolver"
        const val RESOLVER_TIMEOUT_MS = WebViewExecutor.DEFAULT_CAPTCHA_TIMEOUT_MS
        const val RESOLVER_RETRY_COOLDOWN_MS = 30_000L
        const val BROWSER_TIMEOUT_MS = WebViewExecutor.DEFAULT_CAPTCHA_TIMEOUT_MS
        const val BROWSER_SETTLE_DELAY_MS = 500L
        val BROWSER_MANAGED_HEADERS = setOf(
            "connection",
            "content-length",
            "cookie",
            "host",
            "origin",
            "referer",
            "user-agent",
        )
        val CLOUDFLARE_MARKERS = listOf(
            "cf-browser-verification",
            "__cf_chl_opt",
            "cf_chl",
            "Just a moment",
            "Cloudflare Ray ID",
        )
    }
}
