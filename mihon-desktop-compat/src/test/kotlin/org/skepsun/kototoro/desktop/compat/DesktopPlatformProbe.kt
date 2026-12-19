package org.skepsun.kototoro.desktop.compat

import android.app.Application
import android.os.Looper
import com.sun.net.httpserver.HttpServer
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.koin.core.context.GlobalContext
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.source.host.*
import uy.kohesive.injekt.Injekt
import java.io.IOException
import java.net.CookieHandler
import java.net.HttpCookie
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Runs in an isolated process because source SDK globals have one platform lifetime per JVM. */
object DesktopPlatformProbe {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val root = Path.of(args[1]).toAbsolutePath()
        val previousCookies = CookieHandler.getDefault()
        val previousInjekt = Injekt
        FileSourcePreferenceStore(root.resolve("preferences")).use { prefs ->
            if (args[0] == "bad-preferences") {
                val platform = MihonDesktopPlatform(root.resolve("compat"))
                val failure = runCatching {
                    platform.initialize(object : SourcePreferenceStore {
                        override fun open(namespace: String): SourcePreferences =
                            throw IllegalArgumentException("test backend unavailable")
                    })
                }.exceptionOrNull() ?: error("Startup should reject the failed preference backend")
                check(generateSequence(failure) { it.cause }.any { it.message == "test backend unavailable" })
                platform.close()
                check(GlobalContext.getOrNull() == null && Looper.getMainLooper() == null)
                check(Thread.getAllStackTraces().keys.none { it.name == "Kototoro compatibility main" && it.isAlive })
            } else if (args[0] == "bad-root") {
                val blocked = root.resolve("blocked")
                Files.writeString(blocked, "preserved")
                val platform = MihonDesktopPlatform(blocked)
                check(runCatching { platform.initialize(prefs) }.isFailure)
                platform.close()
                check(Files.readString(blocked) == "preserved")
                check(GlobalContext.getOrNull() == null && Looper.getMainLooper() == null)
            } else if (args[0] == "extension-client-reordered") {
                // Exercise the production SDK client and an extension's derived client against a loopback fixture.
                val platform = MihonDesktopPlatform(root.resolve("compat"),
                    bridgeExecutable = root.resolve("absent-bridge").toFile(), enableBrowserChallenges = true)
                platform.initialize(prefs)
                platform.use {
                    val helper = Injekt.getInstance<NetworkHelper>(NetworkHelper::class.java)
                    val client = platform.sharedHttpClient()
                    check(client === helper.client && client === helper.cloudflareClient)
                    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
                    server.createContext("/") { exchange ->
                        val status = exchange.requestURI.path.substring(1).toInt()
                        val body = "fixture".toByteArray()
                        if (status in listOf(403, 503)) exchange.responseHeaders.add("Server", "cloudflare")
                        exchange.sendResponseHeaders(status, body.size.toLong())
                        exchange.responseBody.use { it.write(body) }
                    }
                    server.start()
                    try {
                        val builder = client.newBuilder()
                        val interceptors = builder.interceptors()
                        val named = interceptors.single { it.javaClass.simpleName == "CloudflareInterceptor" }
                        check(named is eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor)
                        interceptors.remove(named)
                        builder.addInterceptor(named)
                        for (candidate in listOf(client, builder.build())) {
                            fun request(status: Int) = Request.Builder()
                                .url("http://127.0.0.1:${server.address.port}/$status").build()
                            candidate.newCall(request(200)).execute().use { response ->
                                check(response.code == 200 && response.body.string() == "fixture")
                            }
                            candidate.newCall(request(404)).execute().use { response ->
                                check(response.code == 404 && response.body.string() == "fixture")
                            }
                            for (status in listOf(403, 503)) {
                                val call = candidate.newCall(request(status))
                                val failure = runCatching { call.execute().close() }.exceptionOrNull()
                                check(failure is IOException) { "Expected an HTTP refusal for $status, got $failure" }
                                if (candidate === client) {
                                    check(failure.message == DesktopChallengeMessages.text(
                                        "challenge.error.browserUnavailable",
                                        "This source needs web verification, but the browser component is unavailable.",
                                    ))
                                } else {
                                    check(failure.message == DesktopChallengeMessages.text(
                                        "challenge.error.sourceRejected",
                                        "The source refused this request. Open the source in your browser to check access.",
                                    ))
                                    check(failure.cause is NoClassDefFoundError && call.isCanceled())
                                }
                            }
                        }
                    } finally {
                        server.stop(0)
                    }
                }
            } else if (args[0] == "proxy") {
                // Android's proxy page hands its selector to the SDK client. A loopback server plays the proxy, so the
                // routing of a plain HTTP request is observable without touching the network.
                val hits = java.util.concurrent.atomic.AtomicInteger()
                val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
                server.createContext("/") { exchange ->
                    hits.incrementAndGet()
                    val body = "proxied".toByteArray()
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                    exchange.close()
                }
                server.executor = Executors.newSingleThreadExecutor()
                server.start()
                try {
                    val address = InetSocketAddress("127.0.0.1", server.address.port)
                    val selector = object : ProxySelector() {
                        override fun select(uri: URI?): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, address))
                        override fun connectFailed(uri: URI?, socketAddress: SocketAddress?, error: IOException?) = Unit
                    }
                    val platform = MihonDesktopPlatform(root.resolve("compat"), proxySelector = selector)
                    platform.initialize(prefs)
                    try {
                        val client = platform.sharedHttpClient()
                        check(client.proxySelector === selector) { "The SDK client kept a different proxy selector" }
                        client.newCall(Request.Builder().url("http://proxy-target.invalid/probe").build())
                            .execute().use { response ->
                                check(response.code == 200) { "HTTP ${response.code}" }
                                check(response.body.string() == "proxied") { "Unexpected proxy body" }
                            }
                        check(hits.get() == 1) { "The proxy saw ${hits.get()} requests" }
                    } finally {
                        platform.close()
                    }
                } finally {
                    server.stop(0)
                    (server.executor as? ExecutorService)?.shutdownNow()
                }
                check(CookieHandler.getDefault() === previousCookies)
                check(Injekt === previousInjekt)
            } else {
                val platform = MihonDesktopPlatform(root.resolve("compat"))
                val loader = platform.initialize(prefs)
                val app = platform.preferenceContext() as Application
                // The platform keeps the real path of its data directory; macOS temp directories sit behind
                // /var -> /private/var, so compare with the real path of the directory it created.
                val compat = root.resolve("compat").toRealPath()
                check(app.filesDir.toPath().startsWith(compat))
                check(app.cacheDir.toPath().startsWith(compat))
                check(!Files.exists(root.resolve("compat/server.conf")))
                val helper = Injekt.getInstance<NetworkHelper>(NetworkHelper::class.java)
                check(CookieHandler.getDefault() != null)
                if (args[0] == "lifecycle") {
                    check(runCatching { app.getSystemService("connectivity") }.exceptionOrNull()
                        is UnsupportedOperationException)
                    check(runCatching { app.resources }.exceptionOrNull() is UnsupportedOperationException)
                    check(runCatching { app.packageManager }.exceptionOrNull() is UnsupportedOperationException)
                    val callback = CountDownLatch(1)
                    val thread = AtomicReference<Thread>()
                    val settings = app.getSharedPreferences("callback", 0)
                    val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                        thread.set(Thread.currentThread()); callback.countDown()
                    }
                    settings.registerOnSharedPreferenceChangeListener(listener)
                    check(settings.edit().putString("setting", "字").commit())
                    check(callback.await(5, TimeUnit.SECONDS))
                    check(thread.get() === Looper.getMainLooper().thread)
                    settings.unregisterOnSharedPreferenceChangeListener(listener)
                    helper.cookieStore.add(URI("https://fixture.invalid"), HttpCookie("session", "private-fixture"))
                    check(prefs.open("cookie_store").snapshot().isNotEmpty())
                    check(runCatching { MihonDesktopPlatform(root.resolve("second")).initialize(prefs) }.isFailure)
                } else {
                    val jar = Path.of(args[2])
                    val metadata = MihonJarInspector().inspect(jar)
                    MihonJarRegistry(loader).use { registry ->
                        val extension = registry.load(jar, MihonJarIdentity(metadata.packageName,
                            metadata.versionCode, metadata.sha256))
                        check(extension.sources.single().displayName == if (args[0] == "read") "saved" else "initial")
                        val runtime = MihonSourceRuntime(registry, FileSourceImageStore(root.resolve("images")), app)
                        val client = SourceProtocolClient(SourceEndpoint(runtime)) { "desktop-platform" }
                        val source = "MIHON_9007199254740993"
                        check(client.describe(source).isPreferencesSupported)
                        val settings = client.getPreferences(source)
                        if (args[0] == "write") {
                            val rejected = client.updatePreference(source, settings.revision, settings.nodes[0].id,
                                SourcePreferenceValue.Text("rejected"))
                            check(rejected.status == SourcePreferenceUpdateStatus.REJECTED)
                            val saved = client.updatePreference(source, rejected.screen.revision, settings.nodes[0].id,
                                SourcePreferenceValue.Text("saved"))
                            check(saved.status == SourcePreferenceUpdateStatus.ACCEPTED)
                            val manga = client.getList(source, 0, null, null).single()
                            val details = client.getDetails(manga, SourceDetailsFetchMode.FORCE_REFRESH)
                            val chapter = details.chapters!!.single()
                            val defaultAgent = client.getPages(chapter, null).single().headers?.get("User-Agent")
                            check(!defaultAgent.isNullOrBlank())
                            // Kototoro's own User-Agent row follows the extension's rows and precedes the domain row.
                            val agent = saved.screen.nodes.single { it.id == "host:user_agent" }
                            check(saved.screen.nodes.takeLast(2).first() == agent && agent.enabled)
                            val invalid = client.updatePreference(source, saved.screen.revision, agent.id,
                                SourcePreferenceValue.Text("bad\u0001agent"))
                            check(invalid.status == SourcePreferenceUpdateStatus.REJECTED)
                            val custom = client.updatePreference(source, invalid.screen.revision, agent.id,
                                SourcePreferenceValue.Text(" KototoroProbe/1.0 "))
                            check(custom.status == SourcePreferenceUpdateStatus.ACCEPTED)
                            check(custom.screen.nodes.single { it.id == "host:user_agent" }.value ==
                                SourcePreferenceValue.Text("KototoroProbe/1.0"))
                            val pages = client.getPages(chapter, null)
                            check(pages.single().headers?.get("User-Agent") == "KototoroProbe/1.0") { "${pages.single().headers}" }
                            check(pages.single().requestContext!!.index == 12)
                            val image = client.fetchImage(pages.single())
                            val expected = Base64.getDecoder().decode(
                                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8A" +
                                    "AwMCAO+aXuoAAAAASUVORK5CYII=",
                            )
                            check(Files.readAllBytes(root.resolve("images").resolve(image.relativePath))
                                .contentEquals(expected))
                        } else {
                            check(settings.nodes[0].value == SourcePreferenceValue.Text("saved"))
                            // The User-Agent persists in the source's own store and applies after a restart.
                            check(settings.nodes.single { it.id == "host:user_agent" }.value ==
                                SourcePreferenceValue.Text("KototoroProbe/1.0"))
                            val manga = client.getList(source, 0, null, null).single()
                            val chapter = client.getDetails(manga, SourceDetailsFetchMode.FORCE_REFRESH).chapters!!.single()
                            check(client.getPages(chapter, null).single().headers?.get("User-Agent") == "KototoroProbe/1.0")
                        }
                    }
                }
                val dispatcher = helper.client.dispatcher.executorService
                platform.close(); platform.close()
                check(dispatcher.isShutdown)
                check(GlobalContext.getOrNull() == null && Looper.getMainLooper() == null)
                check(Thread.getAllStackTraces().keys.none { it.name == "Kototoro compatibility main" && it.isAlive })
                check(runCatching { platform.preferenceContext() }.isFailure)
            }
            check(CookieHandler.getDefault() === previousCookies)
            check(Injekt === previousInjekt)
        }
        val moved = root.resolveSibling("${root.fileName}-closed")
        Files.move(root, moved); Files.move(moved, root)
        println("DESKTOP_PLATFORM=PASS CASE=${args[0]} OS=${System.getProperty("os.name")} NETWORK_REQUESTS=0")
    }
}
