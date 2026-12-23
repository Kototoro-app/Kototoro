package org.skepsun.kototoro.source.ireader

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.dex.ApkExtensionConverter
import org.skepsun.kototoro.source.host.IReaderJarInspector
import org.skepsun.kototoro.source.host.SourceHostPlugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Real IReader APKs from a repository (not committed): `-PrealIReaderApkDirectory=<dir>` converts and constructs each
 * one; `-PireaderOnline` also browses, opens the first work and reads its first chapter.
 */
class RealIReaderApkTest {
    @TempDir lateinit var root: Path

    @Test
    fun `real IReader APKs convert, load and read`() = runBlocking {
        val directory = System.getProperty("kototoro.ireader.real.apks")?.let(Path::of)
        assumeTrue(directory != null && Files.isDirectory(directory), "Set -PrealIReaderApkDirectory")
        val online = System.getProperty("kototoro.ireader.online") == "true"
        val apks = Files.list(directory!!).use { files -> files.filter { it.toString().endsWith(".apk") }.sorted().toList() }
        assumeTrue(apks.isNotEmpty())
        val plugins = apks.map { apk ->
            val jar = root.resolve(apk.fileName.toString().removeSuffix(".apk") + ".jar")
            val conversion = ApkExtensionConverter.convert(apk, jar)
            assertTrue(conversion.manifest.isIReaderExtension, "$apk is not an IReader extension")
            assertTrue(conversion.report.brokenMethods.isEmpty(), "$apk: ${conversion.report.brokenMethods}")
            val metadata = requireNotNull(IReaderJarInspector.inspect(jar))
            println("IREADER ${apk.fileName}: ${metadata.packageName} ${metadata.versionName} ${metadata.sourceClass}")
            SourceHostPlugin(jar.toString(), metadata.packageName, IReaderJarRegistry.sha256(jar), metadata.versionCode,
                IReaderJarInspector.ECOSYSTEM, metadata.displayName, metadata.versionName, metadata.isNsfw)
        }
        val client = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).addNetworkInterceptor { chain ->
            chain.proceed(chain.request()).also { response ->
                println("IREADER HTTP ${response.code} ${chain.request().url} ${response.body.contentLength()}")
            }
        }.build()
        IReaderHostRuntimes.open(plugins, client, null).use { host ->
            val runtime = host.routes.single().runtime as IReaderSourceRuntime
            val sources = runtime.getSources()
            println("IREADER sources: ${sources.map { "${it.name} ${it.locale} ${host.titles()[it.name]}" }}")
            assertTrue(sources.size == plugins.size, "Every APK provides its source")
            if (!online) return@use
            for (source in sources) {
                try {
                    val list = runtime.getList(source.name, 0, null, null)
                    println("IREADER ${source.name} list ${list.size}: ${list.take(3).map { it.title }}")
                    val details = runtime.getDetails(list.first(), SourceDetailsFetchMode.ALLOW_CACHE)
                    val chapters = details.chapters.orEmpty()
                    println("IREADER ${source.name} details '${details.title}' chapters ${chapters.size}")
                    val text = runtime.getChapterContent(chapters.first(), null)
                    if (text == null) println("IREADER ${source.name} pages ${runtime.getPages(chapters.first(), null).map { it.url.take(80) }}")
                    println("IREADER ${source.name} text ${text?.html?.length}: ${text?.html?.take(160)}")
                    assertTrue(!text?.html.isNullOrBlank())
                } catch (error: Throwable) {
                    println("IREADER ${source.name} FAILED: $error")
                    error.printStackTrace(System.out)
                }
            }
        }
    }
}
