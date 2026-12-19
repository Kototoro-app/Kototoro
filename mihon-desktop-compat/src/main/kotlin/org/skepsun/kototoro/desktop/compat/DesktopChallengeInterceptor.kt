package org.skepsun.kototoro.desktop.compat

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor as SdkCloudflareInterceptor
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.skepsun.kototoro.core.network.CloudflareHostCooldown
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.cloudflare.isMihonCloudflareChallenge
import org.skepsun.kototoro.core.network.cloudflare.solveClearanceAndRetry
import org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator
import java.io.IOException
import java.net.ProxySelector

/**
 * Replace the server-only handler, rather than guarding it with an adjacent interceptor. Extensions can move it
 * by simple class name when deriving their own client, so the desktop handler must move with that name.
 */
internal fun installDesktopChallengeClient(helper: NetworkHelper, challenges: DesktopBrowserChallenges?): OkHttpClient {
    val original = helper.client
    val builder = original.newBuilder()
    val matches = builder.interceptors().withIndex().filter { it.value is SdkCloudflareInterceptor }
    check(matches.size == 1) { "Pinned SDK client must contain exactly one CloudflareInterceptor" }
    builder.interceptors()[matches.single().index] = CloudflareInterceptor(challenges)
    return replaceSdkClient(helper, builder.build())
}

private class CloudflareInterceptor(challenges: DesktopBrowserChallenges?) :
    Interceptor by DesktopChallengeInterceptor(challenges, failOnAccessDenied = true)

/**
 * Windows has no system proxy for a JVM application, so Android's proxy settings page hands its selector and credentials
 * straight to the SDK client. Both are read on every request (see `DesktopProxy`), which is why the page needs no restart
 * and the challenge/browser installation below still derives from this client.
 */
internal fun installDesktopProxyClient(
    helper: NetworkHelper,
    selector: ProxySelector?,
    authenticator: Authenticator?,
): OkHttpClient {
    val builder = helper.client.newBuilder()
    if (selector != null) builder.proxySelector(selector)
    if (authenticator != null) builder.proxyAuthenticator(authenticator)
    return replaceSdkClient(helper, builder.build())
}

/**
 * `NetworkHelper` is final and exposes no client setter. Keep this version-specific field adapter here;
 * no JAR/bytecode changes, no parallel NetworkHelper, and no mutation of OkHttp's immutable client.
 */
private fun replaceSdkClient(helper: NetworkHelper, client: OkHttpClient): OkHttpClient {
    for (name in listOf("client\$delegate", "cloudflareClient\$delegate")) {
        val field = NetworkHelper::class.java.getDeclaredField(name)
        check(field.type == Lazy::class.java && field.trySetAccessible()) { "Pinned SDK client delegate is unavailable: $name" }
        field.set(helper, lazyOf(client))
    }
    check(helper.client === client && helper.cloudflareClient === client) { "SDK client installation failed" }
    return client
}

/**
 * Mihon's default Cloudflare handling on Windows. A challenge (Mihon's rule: 403/503 from a Cloudflare server, or
 * `cf-mitigated: challenge`) is first solved automatically in the hidden WebView2 with the rules shared with Android
 * (one solve per host; a failed host cools down for 30 s) and retried once. Only an explicit challenge that cannot
 * pass asks the user to verify in the visible browser window; an unsolved plain 403/503 is returned as it was.
 */
internal class DesktopChallengeInterceptor(
    private val challenges: DesktopBrowserChallenges?,
    private val failOnAccessDenied: Boolean = false,
    private val coordinator: CloudflareSolveCoordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
    private val solver: ClearanceSolver = challenges ?: ClearanceSolver { false },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (challenges == null) {
            val response = chain.proceed(request)
            if (response.isMihonCloudflareChallenge()) {
                response.close()
                throw IOException(DesktopChallengeMessages.text(
                    "challenge.error.browserUnavailable",
                    "This source needs web verification, but the browser component is unavailable.",
                ))
            }
            return guarded(response)
        }
        if (chain.call().isCanceled() || challenges.isRequestCancelled()) throw IOException(
            DesktopChallengeMessages.text(
                "challenge.error.requestCancelled",
                "The web verification request was cancelled.",
            ),
        )
        val response = chain.proceed(request)
        if (!response.isMihonCloudflareChallenge()) {
            if (response.isSuccessful) challenges.reportPassed(request.url)
            return guarded(response)
        }
        if (request.method !in setOf("GET", "HEAD")) {
            response.close()
            throw IOException(DesktopChallengeMessages.text(
                "challenge.error.methodNotRetried",
                "This request needs web verification; %1\$s requests are not retried automatically.",
                request.method,
            ))
        }
        val explicit = response.header("cf-mitigated").equals("challenge", ignoreCase = true)
        // A plain Cloudflare 403/503 may be an ordinary error page; keep it to return if nothing can be solved.
        val body = if (explicit) null else response.peekBody(MAX_KEPT_ERROR_BODY)
        response.close()
        val cancelled = { chain.call().isCanceled() || challenges.isRequestCancelled() }
        // Mihon's default: solve off-screen and retry once.
        chain.solveClearanceAndRetry(request, solver, coordinator, cancelled)?.let { retried ->
            if (!retried.isMihonCloudflareChallenge()) return guarded(retried)
            retried.close()
        }
        if (cancelled()) throw IOException(DesktopChallengeMessages.text(
            "challenge.error.requestCancelled",
            "The web verification request was cancelled.",
        ))
        // Only Cloudflare's explicit challenge marker asks the user; ordinary errors never open a window.
        if (body != null) return guarded(response.newBuilder().body(body).build())
        // Background work (icons, covers, update checks, prefetches) never opens a window; it fails like Android's
        // CloudFlareProtectedException and the next user action on that source asks instead.
        if (!challenges.interactionActive) {
            challenges.reportBlocked(request.url)
            throw IOException(DesktopChallengeMessages.text(
                "challenge.error.verifyWhileBrowsing",
                "This source needs web verification; complete it while browsing or reading this source.",
            ))
        }
        // Fallback: the user verifies in the visible browser.
        challenges.resolve(request, chain.call())
        if (cancelled()) throw IOException(DesktopChallengeMessages.text(
            "challenge.error.requestCancelled",
            "The web verification request was cancelled.",
        ))
        // Do not return an unresolved verification page as source content.
        val retried = chain.proceed(request)
        if (retried.isMihonCloudflareChallenge()) {
            retried.close()
            throw IOException(DesktopChallengeMessages.text(
                "challenge.error.stillChallenged",
                "Still receiving the verification page after verification; try again later.",
            ))
        }
        return guarded(retried)
    }

    private fun guarded(response: Response): Response {
        // Preserve the desktop SDK client's existing error contract for these exact status/header pairs.
        if (failOnAccessDenied && response.code in setOf(403, 503) &&
            response.header("Server") in setOf("cloudflare", "cloudflare-nginx")) {
            response.close()
            throw IOException(DesktopChallengeMessages.text(
                "challenge.error.accessDenied",
                "Source access denied: HTTP %1\$d",
                response.code,
            ))
        }
        return response
    }

    private companion object {
        const val MAX_KEPT_ERROR_BODY = 1L shl 20
    }
}
