package org.skepsun.kototoro.core.network

import android.util.Log
import dagger.Lazy
import okhttp3.Interceptor
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.IOException
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.exceptions.CloudFlareBlockedException
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.cloudflare.solveClearanceAndRetry
import org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator
import org.skepsun.kototoro.core.network.webview.WebViewExecutor
import org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.CloudflareStrategy
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import org.koitharu.kotatsu.parsers.model.MangaSource as KotatsuMangaSource

class CloudFlareInterceptor(
    private val webViewExecutor: Lazy<WebViewExecutor>? = null,
    private val settings: AppSettings? = null,
    private val clearanceSolver: ClearanceSolver? = null,
    private val solveCoordinator: CloudflareSolveCoordinator? = null,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val source = originalRequest.resolveContentSource()
        val request = if (source != null && originalRequest.tag(ContentSource::class.java) == null) {
            originalRequest.newBuilder()
                .tag(ContentSource::class.java, source)
                .build()
        } else {
            originalRequest
        }
        val response = chain.proceed(request)
        return when (CloudFlareHelper.checkResponseForProtection(response)) {
            CloudFlareHelper.PROTECTION_BLOCKED -> {
                val policy = request.tag(CloudFlareHandlingPolicy::class.java)
                if (policy?.allowBlockedResponse == true) {
                    Log.w(
                        TAG,
                        "CloudFlare blocked response allowed by request policy: url=${request.url} source=${source?.name}",
                    )
                    response
                } else {
                    response.closeThrowing(
                        CloudFlareBlockedException(
                            url = request.url.toString(),
                            source = source,
                        ),
                    )
                }
            }

            CloudFlareHelper.PROTECTION_CAPTCHA -> {
                val error = CloudFlareProtectedException(
                    url = CloudFlareHelper.getBrowserChallengeUrl(request.url.toString()),
                    source = source,
                    headers = request.headers,
                    method = request.method,
                    body = request.readUtf8BodyOrNull(),
                    originalUrl = request.url.toString(),
                )
                val policy = request.tag(CloudFlareHandlingPolicy::class.java)
                val strategy = settings?.cloudflareStrategy ?: CloudflareStrategy.MIHON
                var responseClosed = false
                if (policy?.allowBrowserTransport != false) {
                    when (strategy) {
                        CloudflareStrategy.MIHON -> {
                            val solver = clearanceSolver
                            if (solver != null) {
                                response.close()
                                responseClosed = true
                                val retried = resolveAndRetryWithWebView(chain, request, solver)
                                if (retried != null) {
                                    return retried.verifyClearedCloudflareResponse(
                                        blockedExceptionProvider = {
                                            CloudFlareBlockedException(
                                                url = request.url.toString(),
                                                source = source,
                                            )
                                        },
                                        protectedError = error,
                                        allowBlockedResponse = policy?.allowBlockedResponse == true,
                                        allowCaptchaResponse = policy?.allowCaptchaResponse == true,
                                        onBlockedAllowed = {
                                            Log.w(
                                                TAG,
                                                "CloudFlare blocked response allowed by request policy after retry: url=${request.url} source=${source?.name}",
                                            )
                                        },
                                        onStillProtected = { detectedError ->
                                            Log.w(TAG, "WebView clearance retry still protected: ${request.url}")
                                            if (policy?.allowCaptchaResponse == true) {
                                                policy.onCaptchaDetected?.invoke(detectedError)
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        CloudflareStrategy.TRANSPORT -> {
                            if (webViewExecutor != null) {
                                val browserResponse = if (policy?.allowCaptchaResponse == true) {
                                    executeWithBrowserTransport(request)?.also { response.close() }
                                } else {
                                    responseClosed = true
                                    response.use { executeWithBrowserTransport(request) }
                                }
                                if (browserResponse != null) return browserResponse
                            }
                        }

                        CloudflareStrategy.MANUAL -> Unit
                    }
                }
                if (policy?.allowCaptchaResponse == true) {
                    policy.onCaptchaDetected?.invoke(error)
                    Log.w(
                        TAG,
                        "CloudFlare captcha response allowed by request policy: url=${request.url} source=${source?.name}",
                    )
                    if (!responseClosed) {
                        return response
                    }
                }
                if (responseClosed) {
                    throw error
                }
                response.closeThrowing(error)
            }

            else -> response
        }
    }

    private fun executeWithBrowserTransport(request: Request): Response? {
        val executor = webViewExecutor ?: return null
        if (settings?.cloudflareStrategy != CloudflareStrategy.TRANSPORT) {
            Log.i(
                TAG,
                "WebView transport not selected (strategy=${settings?.cloudflareStrategy}); skipping browser transport " + request.url,
            )
            return null
        }
        if (request.tag(ContentSource::class.java) == null) {
            Log.w(TAG, "Browser transport skipped: missing ContentSource tag, url=${request.url}")
            return null
        }
        if (request.method != "GET" && request.method != "POST") return null
        if (!request.isTextTransportRequest()) return null
        val body = request.body?.let { requestBody ->
            if (requestBody.isDuplex() || requestBody.isOneShot()) return null
            if (requestBody.contentLength() > MAX_BROWSER_REQUEST_BODY_BYTES) return null
            Buffer().use { buffer ->
                requestBody.writeTo(buffer)
                if (buffer.size > MAX_BROWSER_REQUEST_BODY_BYTES) return null
                buffer.readUtf8()
            }
        }
        val browserResult = runCatching {
            runBlocking {
                executor.get().fetchWithBrowserContext(
                    url = request.url.toString(),
                    method = request.method,
                    body = body,
                    userAgent = request.header("User-Agent"),
                    headers = request.browserTransportHeaders(),
                    allowInteractiveChallenge = false,
                )
            }
        }.onFailure { error ->
            Log.w(TAG, "Browser transport fallback failed: ${request.url}", error)
        }.getOrNull() ?: return null
        if (browserResult.status !in 100..599) {
            Log.w(TAG, "Browser transport rejected invalid HTTP status: status=${browserResult.status}, url=${request.url}")
            return null
        }
        val browserResponse = browserResult.toResponse(request)
        val browserProtection = CloudFlareHelper.checkResponseForProtection(browserResponse)
        if (browserProtection != CloudFlareHelper.PROTECTION_NOT_DETECTED) {
            // Still challenged after the same-session retry: return null so the caller throws
            // CloudFlareProtectedException and routes into the auto-resolve coordinator instead
            // of surfacing a bare 403 to the parser.
            Log.w(TAG, "Browser transport exhausted same-session challenge: ${request.url}")
            browserResponse.close()
            return null
        }
        return browserResponse
    }

    internal fun resolveAndRetryWithWebView(
        chain: Interceptor.Chain,
        request: Request,
        solver: ClearanceSolver? = clearanceSolver,
    ): Response? {
        val activeSolver = solver ?: return null
        return try {
            // Mihon's default solver, shared with Windows: one off-screen solve per host, one retry per request.
            chain.solveClearanceAndRetry(request, activeSolver, solveCoordinator).also { retried ->
                if (retried != null) {
                    Log.i(TAG, "WebView clearance solved; retrying request: " + request.url)
                } else {
                    Log.w(TAG, "WebView clearance solve failed: " + request.url)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "WebView clearance solve error: " + request.url, e)
            null
        }
    }

    private fun Request.isTextTransportRequest(): Boolean {
        val accept = header("Accept")?.lowercase() ?: return true
        return BINARY_MEDIA_TYPES.none(accept::contains)
    }

    private fun Request.readUtf8BodyOrNull(): String? {
        val body = body ?: return null
        if (body.isDuplex() || body.isOneShot()) return null
        if (body.contentLength() > MAX_BROWSER_REQUEST_BODY_BYTES) return null
        return runCatching {
            Buffer().use { buffer ->
                body.writeTo(buffer)
                if (buffer.size > MAX_BROWSER_REQUEST_BODY_BYTES) return@runCatching null
                buffer.readUtf8()
            }
        }.getOrNull()
    }

    private fun WebViewExecutor.BrowserFetchResult.toResponse(request: Request): Response {
        val responseHeaders = Headers.Builder()
        headers.forEach { (name, value) ->
            if (!name.equals("content-length", ignoreCase = true) && value.isNotBlank()) {
                runCatching { responseHeaders.add(name, value) }
            }
        }
        responseHeaders.add("X-Kototoro-WebView-Final-Url", url)
        val mediaType = headers.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }
            ?.value?.toMediaTypeOrNull()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message(statusText.ifBlank { "Browser Transport" })
            .headers(responseHeaders.build())
            .body(body.toResponseBody(mediaType))
            .build()
    }

    private companion object {
        const val TAG = "CloudFlareInterceptor"
        const val MAX_BROWSER_REQUEST_BODY_BYTES = 2L * 1024L * 1024L
        val BINARY_MEDIA_TYPES = setOf("image/", "audio/", "video/", "application/octet-stream")
    }
}

internal inline fun Response.verifyClearedCloudflareResponse(
    blockedExceptionProvider: () -> CloudFlareBlockedException,
    protectedError: CloudFlareProtectedException,
    allowBlockedResponse: Boolean = false,
    allowCaptchaResponse: Boolean = false,
    onProtectionChecked: (Int) -> Unit = {},
    onBlockedAllowed: () -> Unit = {},
    onStillProtected: (CloudFlareProtectedException) -> Unit = {},
): Response {
    val protection = CloudFlareHelper.checkResponseForProtection(this)
    onProtectionChecked(protection)
    return when (protection) {
        CloudFlareHelper.PROTECTION_NOT_DETECTED -> this
        CloudFlareHelper.PROTECTION_BLOCKED -> {
            if (allowBlockedResponse) {
                onBlockedAllowed()
                this
            } else {
                closeThrowing(blockedExceptionProvider())
            }
        }

        else -> {
            onStillProtected(protectedError)
            if (allowCaptchaResponse) {
                this
            } else {
                closeThrowing(protectedError)
            }
        }
    }
}

internal fun Response.closeThrowing(error: Throwable): Nothing {
    try {
        close()
    } catch (e: Exception) {
        error.addSuppressed(e)
    }
    throw error
}

internal fun Request.resolveContentSource(): ContentSource? {
    return tag(ContentSource::class.java)
        ?: tag(KotatsuMangaSource::class.java)?.let(::KotatsuParserSource)
        ?: headers[CommonHeaders.MANGA_SOURCE]
            ?.let { org.skepsun.kototoro.core.model.ContentSource(CommonHeaders.decodeSourceName(it)) }
}
