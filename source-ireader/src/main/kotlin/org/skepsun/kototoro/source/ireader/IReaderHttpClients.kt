package org.skepsun.kototoro.source.ireader

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import ireader.core.http.BrowserEngine
import ireader.core.http.CookieSynchronizer
import ireader.core.http.DEFAULT_USER_AGENT
import ireader.core.http.HttpClientsInterface
import ireader.core.http.NetworkConfig
import ireader.core.http.SSLConfiguration
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.skepsun.kototoro.source.host.HostSites
import java.io.Closeable

/**
 * IReader's network entry point over the host's OkHttp client, as Android's `KotoHttpClients` builds it: one Ktor
 * client on the OkHttp engine, so the platform's cookie jar, Cloudflare handling and (on iOS) URLSession transport
 * apply to IReader requests exactly as to Mihon ones. No cache, no second cookie store.
 */
class IReaderHttpClients(
    client: OkHttpClient,
    internal val platform: IReaderBrowserPlatform = IReaderBrowserPlatform.None,
) : HttpClientsInterface, Closeable {
    internal val challenges = IReaderChallenges()

    /** Calls to it are redirected to [IReaderBrowserBridge] (see [IReaderClassLoader]), which serves them for us. */
    override val browser: BrowserEngine by lazy { BrowserEngine().also { IReaderBrowserBridge.register(it, this) } }
    override val config: NetworkConfig = NetworkConfig()
    override val sslConfig: SSLConfiguration by lazy { SSLConfiguration() }
    override val cookieSynchronizer: CookieSynchronizer by lazy { CookieSynchronizer() }

    /** The User-Agent of requests that set none: the platform browser's, so a clearance it obtains stays valid. */
    val userAgent: String get() = platform.userAgent ?: DEFAULT_USER_AGENT

    /** Kept for the platform's cookie jar: the clearance a browser verification brings back goes there. */
    internal val okHttp: OkHttpClient = client

    private val sanitized = client.newBuilder().apply {
        interceptors().add(0, PAGE_PLACEHOLDER)
        interceptors().add(1, Interceptor { chain ->
            val request = chain.request()
            // Ktor puts its own `ktor-client` agent on every request unless the extension chose one.
            val settings = IReaderCallSettings.of(request)
            val supplied = request.header("User-Agent")?.takeUnless { it == "ktor-client" }
                // `HttpSource` declares the library's agent for every extension; it gives way to one the user chose.
                ?.takeUnless { settings?.userAgent != null && it == DEFAULT_USER_AGENT }
            val own = request.newBuilder().removeHeader(IReaderCallSettings.HEADER)
                .header("User-Agent", supplied ?: settings?.userAgent ?: userAgent).build()
            val site = settings?.site
            if (site == null) chain.proceed(own) else HostSites.response(chain.proceed(HostSites.request(own, site)), site)
        })
        interceptors().add(2, challenges.interceptor())
    }.build()

    override val default: HttpClient = HttpClient(OkHttp) {
        engine { preconfigured = sanitized }
        install(IReaderCallSettings.Plugin)
    }

    override val cloudflareClient: HttpClient get() = default

    /** Releases Ktor's engine resources; the host owns (and closes) the OkHttp client itself. */
    override fun close() = default.close()

    companion object {
        /**
         * Some IReader extensions (novelfire) write page numbers as `{N}` into query values; the sites expect N.
         * Same rewrite as Android's bridge.
         */
        private val PAGE_PLACEHOLDER = Interceptor { chain ->
            val original = chain.request()
            val raw = original.url.toString()
            if ('{' !in raw) chain.proceed(original)
            else chain.proceed(original.newBuilder().url(raw.replace(Regex("\\{(\\d+)\\}"), "$1")).build())
        }
    }
}
