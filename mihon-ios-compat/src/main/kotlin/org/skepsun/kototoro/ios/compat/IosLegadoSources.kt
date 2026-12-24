package org.skepsun.kototoro.ios.compat

import android.content.Context
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.javascript.RhinoJavaScriptEngine
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.core.source.SourceHostSettings
import org.skepsun.kototoro.core.source.SourcePreferenceStore
import org.skepsun.kototoro.legado.host.LegadoHostOverrides
import org.skepsun.kototoro.legado.host.LegadoHostScriptPlatform
import org.skepsun.kototoro.legado.host.LegadoHostSourceRuntime
import org.skepsun.kototoro.legado.host.LegadoHostVariableStore
import org.skepsun.kototoro.legado.host.LegadoSandboxRhino
import org.skepsun.kototoro.legado.host.LegadoSourceFile
import org.skepsun.kototoro.legado.host.legadoHostExecutor
import java.nio.file.Path

/**
 * Legado (阅读) novel book sources in the iOS JVM. The app keeps them in its shared `json_sources` table and
 * publishes them to [LegadoSourceFile.RELATIVE_PATH] under the host data directory; this reads that file whenever it
 * changes. Requests go through the Mobile API client, so the cookie store, the Cloudflare interceptor and the
 * URLSession transport apply as for extensions. Scripts run in the shared sandboxed, interpreted Rhino context.
 */
internal class IosLegadoSources(
    client: OkHttpClient,
    dataDirectory: Path,
    preferences: SourcePreferenceStore,
    userAgent: () -> String,
    context: Context? = null,
) {
    private val file = LegadoSourceFile(dataDirectory.resolve(LegadoSourceFile.RELATIVE_PATH))
    private val webView = context?.takeIf { IosWebKit.isAvailable }
        ?.let { IosLegadoWebView(it, client.cookieJar, userAgent) }
    private val platform = LegadoHostScriptPlatform(
        client = client,
        root = dataDirectory.resolve("legado"),
        // Android's `legado_source_store` / `legado_book_store`, each its own namespace of the host's store.
        stores = { name -> preferences.open("legado:$name") },
        userAgent = userAgent,
        platformName = "iOS",
        webView = webView,
        browser = webView,
    )
    private val overrides = LegadoHostOverrides(SourceHostSettings.over(preferences.open("legado:source_host")))
    private val variables = LegadoHostVariableStore(platform.store("legado_source_store"))

    val runtime = LegadoHostSourceRuntime(
        sources = { file.sources() },
        createEngine = { RhinoJavaScriptEngine(platform.forSource(it, overrides)) },
        createExecutor = { source ->
            legadoHostExecutor(
                overrides.client(client, source), source.config, variables,
                overrides.userAgent(source)?.let { agent -> { agent } } ?: userAgent, "iOS", overrides.webView(webView, source),
            )
        },
        variableStore = variables,
        cookieJar = client.cookieJar,
        categoryGroupTitle = { "" },
        browserUserAgent = userAgent,
        // The challenged request's own site and agent, as the parser platform answers; else the source's.
        verificationSession = { url, agent ->
            client.interceptors.filterIsInstance<CloudflareInterceptor>().firstOrNull()?.session(url)
                ?: SourceBrowserSession(url, agent)
        },
        sourcePreferences = preferences.open("legado:legado_source_store"),
        bookPreferences = preferences.open("legado:legado_book_store"),
        overrides = overrides,
    )

    val route = RoutedSourceRuntime.Route(LegadoHostSourceRuntime::owns, runtime)

    fun titles(): Map<String, String> = file.titles()

    companion object {
        init {
            // The Zero VM interprets everything, Rhino included: give scripts twice the desktop's budget.
            LegadoSandboxRhino.timeoutMillis = 2 * LegadoSandboxRhino.TIMEOUT_MS
        }
    }
}
