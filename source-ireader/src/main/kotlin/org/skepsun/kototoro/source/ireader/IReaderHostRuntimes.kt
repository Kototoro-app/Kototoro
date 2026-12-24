package org.skepsun.kototoro.source.ireader

import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourceHostSettings
import org.skepsun.kototoro.core.source.SourcePreferenceStore
import org.skepsun.kototoro.source.host.IReaderJarInspector
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceHostPluginKey
import org.skepsun.kototoro.source.host.SourceHostRuntimes
import java.nio.file.Path

/** The IReader part of a [org.skepsun.kototoro.source.host.SourceHostRuntimePlatform]. */
object IReaderHostRuntimes {
    /** Plugin records the IReader runtime serves; the platform hands the rest to its other runtimes. */
    fun accepts(plugin: SourceHostPlugin): Boolean = plugin.ecosystem == IReaderJarInspector.ECOSYSTEM

    /**
     * Loads [plugins] (all IReader records) over [client], with the platform's [browser] for verification and
     * rendering. An extension that fails to load is reported on stderr and
     * left out, so one broken extension does not take the others (or the host session) down with it.
     */
    fun open(
        plugins: List<SourceHostPlugin>,
        client: OkHttpClient,
        preferences: SourcePreferenceStore?,
        catalogDirectory: Path? = null,
        hostLoader: ClassLoader = IReaderHostRuntimes::class.java.classLoader,
        browser: IReaderBrowserPlatform = IReaderBrowserPlatform.None,
    ): SourceHostRuntimes {
        val clients = IReaderHttpClients(client, browser)
        val registry = IReaderJarRegistry(clients, preferences, hostLoader, catalogDirectory)
        for (plugin in plugins) {
            try {
                registry.load(plugin)
            } catch (failure: Exception) {
                System.err.println("[source-host] IReader extension ${plugin.id} failed to load: $failure")
            }
        }
        val runtime = IReaderSourceRuntime(registry, clients,
            preferences?.let { SourceHostSettings.over(it.open("ireader_host")) })
        return SourceHostRuntimes(
            routes = listOf(RoutedSourceRuntime.Route(runtime::owns, runtime)),
            titles = { registry.sources().associate { it.source.name to it.title } },
            sources = {
                registry.installed().associate { SourceHostPluginKey.of(it.plugin) to it.sources.map { info -> info.source } }
            },
            activeSourceOwners = { registry.sources().associate { it.source.name to it.pluginId } },
            update = { next, publish -> update(registry, next, publish) },
            owner = java.io.Closeable {
                try { registry.close() } finally { clients.close() }
            },
        )
    }

    /** One install or uninstall at a time, as the parser plugins do; anything larger reopens the runtimes. */
    private fun update(registry: IReaderJarRegistry, next: List<SourceHostPlugin>, publish: () -> Unit): Boolean {
        val loaded = registry.installed().associateBy { it.plugin.id }
        val removed = loaded.keys - next.map { it.id }.toSet()
        val changed = next.filter { loaded[it.id]?.plugin != it }
        when {
            changed.size == 1 && removed.isEmpty() -> registry.replace(changed.single(), publish)
            changed.isEmpty() -> { publish(); removed.forEach(registry::unload) }
            else -> return false
        }
        return true
    }
}
