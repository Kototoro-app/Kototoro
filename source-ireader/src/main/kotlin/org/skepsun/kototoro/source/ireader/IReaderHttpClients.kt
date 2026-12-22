package org.skepsun.kototoro.source.ireader

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.BrowserUserAgent
import ireader.core.http.BrowserEngine
import ireader.core.http.CookieSynchronizer
import ireader.core.http.HttpClientsInterface
import ireader.core.http.NetworkConfig
import ireader.core.http.SSLConfiguration
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.Closeable

/**
 * IReader's network entry point over the host's OkHttp client, as Android's `KotoHttpClients` builds it: one Ktor
 * client on the OkHttp engine, so the platform's cookie jar, Cloudflare handling and (on iOS) URLSession transport
 * apply to IReader requests exactly as to Mihon ones. No cache, no second cookie store.
 */
class IReaderHttpClients(client: OkHttpClient) : HttpClientsInterface, Closeable {
    override val browser: BrowserEngine by lazy { BrowserEngine() }
    override val config: NetworkConfig = NetworkConfig()
    override val sslConfig: SSLConfiguration by lazy { SSLConfiguration() }
    override val cookieSynchronizer: CookieSynchronizer by lazy { CookieSynchronizer() }

    private val sanitized = client.newBuilder().apply { interceptors().add(0, PAGE_PLACEHOLDER) }.build()

    override val default: HttpClient = HttpClient(OkHttp) {
        engine { preconfigured = sanitized }
        BrowserUserAgent()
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
