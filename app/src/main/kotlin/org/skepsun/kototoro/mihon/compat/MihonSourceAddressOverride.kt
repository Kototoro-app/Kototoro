package org.skepsun.kototoro.mihon.compat

import android.content.SharedPreferences
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.core.network.SourceHostRewrites
import org.skepsun.kototoro.extensions.runtime.tachiyomi.TachiyomiXSourceAdapter
import org.skepsun.kototoro.extensions.runtime.tachiyomi.remapTachiyomiPreferenceKey
import org.skepsun.kototoro.parsers.model.ContentSource
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/**
 * Kototoro's own source-address ("base URL") override for Tachiyomi-ABI HTTP sources (Mihon, Aniyomi,
 * Tsundoku), the Android counterpart of the source host's `HostDomain` setting on desktop and iOS.
 *
 * The address lives in the source's own `source_<id>` preferences under [KEY] — the same key the
 * desktop host writes — so the setting survives restarts, and both hosts agree on it. Every request
 * enters [MihonRequestContext], which installs the stored address into the extension instance. When
 * the address is a writable `baseUrl` field it is replaced directly; in every case the extension's
 * declared host is also mapped in [SourceHostRewrites], which rewrites absolute URLs that were saved
 * before the change (library entries) or built by the extension itself.
 *
 * Only `https` addresses are accepted. A blank or removed value restores the declared address.
 */
internal object MihonSourceAddressOverride {
    /** Same key as the desktop/iOS host (`source-host` `HostDomain.KEY`). */
    const val KEY = "domain_override"

    /**
     * Extension instances addressed only by a plain source name. Aniyomi's HTTP layer wraps its
     * calls in `MihonRequestContext` with `ContentSource("ANIYOMI_<id>")`, which carries no
     * extension instance; the source adapter registers the instance here when a source is built.
     */
    private val instances = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun registerInstance(sourceName: String, instance: Any) {
        instances[sourceName] = instance
    }

    /** Name of the preference file a source's settings live in, Tsundoku isolation included. */
    fun preferencesName(source: ContentSource): String? {
        val adapter = source as? TachiyomiXSourceAdapter
        if (adapter != null) return remapTachiyomiPreferenceKey("source_${adapter.sourceId}", source)
        val instance = instances[source.name] ?: return null
        val id = runCatching { instance.javaClass.getMethod("getId").invoke(instance) as? Long }.getOrNull()
        return id?.let { "source_$it" }
    }

    private class Applied(val original: String?) {
        /** Writable `baseUrl` backing field, when the extension declares one. */
        var field: Field? = null

        /** Whether this class has replaced the address; until then the extension owns its field. */
        var overridden = false
    }

    private val states = WeakHashMap<Any, Applied>()
    private val lock = Any()

    /** The address the extension shipped with; null when it declares none (a non-HTTP source). */
    fun originalAddress(source: ContentSource): String? {
        val instance = instanceOf(source) ?: return null
        return stateOf(instance).original
    }

    /**
     * Whether the address can be changed at all: a writable `baseUrl` field, or the request-level
     * rewrite that covers sources computing their address.
     */
    fun supports(source: ContentSource): Boolean {
        val instance = instanceOf(source) ?: return false
        return stateOf(instance).field != null || SourceHostRewrites.installed
    }

    /**
     * Installs the stored address (or restores the declared one) into [source]. Cheap and idempotent:
     * the field is written only when the effective address changed, and no probe value ever reaches
     * the live object, so a concurrent request never observes a temporary URL.
     */
    fun apply(source: ContentSource, preferences: SharedPreferences) {
        val instance = instanceOf(source) ?: return
        val stored = preferences.getString(KEY, null)?.trim()?.takeIf(String::isNotEmpty)
        // Without a stored address there is nothing to do, and writing the declared one back would
        // undo a domain the extension switched itself.
        if (stored == null && synchronized(lock) { states[instance]?.overridden != true }) {
            SourceHostRewrites.clear(source.name)
            return
        }
        val state = stateOf(instance)
        val original = state.original ?: return
        val resolved = stored?.let { resolve(original, it) }
        val target = resolved ?: original
        synchronized(lock) {
            state.field?.let { field ->
                runCatching {
                    if (field.get(instance) != target) field.set(instance, target)
                    // A field that does not drive the getter is not the address: undo and fall back
                    // to the request-level rewrite.
                    if (target != original && readBaseUrl(instance) != target) {
                        field.set(instance, original)
                        state.field = null
                    }
                }
            }
            state.overridden = resolved != null
            // One write, so a concurrent request never sees the rewrite missing in between.
            SourceHostRewrites.set(source.name, original.toHttpUrlOrNull()?.host, resolved?.let(::originOf))
        }
    }

    /** Whether requests currently go to an address the reader typed instead of the source's own. */
    fun isOverridden(source: ContentSource): Boolean {
        val instance = instanceOf(source) ?: return false
        return synchronized(lock) { states[instance]?.overridden == true }
    }

    /** Restores the declared address immediately, before the next request re-applies it. */
    fun reset(source: ContentSource) {
        val instance = instanceOf(source) ?: return
        synchronized(lock) {
            val state = states[instance] ?: return
            val original = state.original ?: return
            if (state.overridden) {
                state.field?.let { field -> runCatching { field.set(instance, original) } }
                state.overridden = false
            }
            SourceHostRewrites.clear(source.name)
        }
    }

    /** Drops the rewrite a removed source installed; its name leaves the map with it. */
    fun forget(source: ContentSource) {
        SourceHostRewrites.clear(source.name)
    }

    /**
     * A typed address as it should be stored: an `https` host with an optional port, optionally
     * ending in `/`. Anything with a path, query, fragment, credentials or another scheme is
     * rejected, so the stored value always identifies a site rather than one page of it.
     */
    fun normalize(input: String): String? {
        val value = input.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) return null
        if ('@' in value || '?' in value || '#' in value) return null
        if ("://" in value && !value.startsWith("https://", ignoreCase = true)) return null
        val url = (if ("://" in value) value else "https://$value").toHttpUrlOrNull() ?: return null
        if (url.scheme != "https") return null
        if (url.encodedPath != "/" || url.query != null || url.fragment != null) return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return value
    }

    /**
     * [original] with its host and port replaced by [address]; the path and query stay. The result
     * keeps the original's trailing-slash shape, so an extension that concatenates `baseUrl + path`
     * does not get a double slash.
     */
    fun resolve(original: String, address: String): String? {
        val base = original.toHttpUrlOrNull() ?: return null
        val value = normalize(address) ?: return null
        val target = (if ("://" in value) value else "https://$value").toHttpUrlOrNull() ?: return null
        if (target.scheme != "https") return null
        val result = target.newBuilder()
            .encodedPath(base.encodedPath)
            .encodedQuery(base.encodedQuery)
            .build()
            .toString()
        return if (!original.endsWith("/") && result.endsWith("/")) result.dropLast(1) else result
    }

    private fun instanceOf(source: ContentSource): Any? =
        (source as? TachiyomiXSourceAdapter)?.upstreamSource ?: instances[source.name]

    private fun stateOf(instance: Any): Applied = synchronized(lock) {
        states[instance]?.let { return it }
        val original = readBaseUrl(instance)
        val state = Applied(original)
        state.field = original?.let { baseUrlField(instance, it) }
        states[instance] = state
        state
    }

    private fun readBaseUrl(instance: Any): String? = runCatching {
        instance.javaClass.getMethod("getBaseUrl").invoke(instance) as? String
    }.getOrNull()

    /**
     * The backing field of `override val baseUrl = …`: named `baseUrl`, or (minified) the String
     * instance field that holds what `getBaseUrl()` returns. The walk stops at the ABI base class
     * rather than at any `eu.kanade.tachiyomi.*` package: published extension classes live in that
     * package too, and stopping there hid every extension's field. No probe value is written —
     * [apply] verifies the field against the getter with the real target instead.
     */
    private fun baseUrlField(instance: Any, current: String): Field? =
        generateSequence<Class<*>>(instance.javaClass) { it.superclass }
            .takeWhile { it != Any::class.java && it.name !in ABI_BASE_CLASSES }
            .flatMap { it.declaredFields.asSequence() }
            .filter { it.type == String::class.java && !Modifier.isStatic(it.modifiers) }
            .sortedByDescending { it.name == "baseUrl" }
            .firstOrNull { field ->
                runCatching { field.isAccessible = true }.isSuccess &&
                    runCatching { field.get(instance) == current }.getOrDefault(false)
            }

    private fun originOf(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        return if (parsed.port == HttpUrl.defaultPort(parsed.scheme)) {
            "${parsed.scheme}://${parsed.host}"
        } else {
            "${parsed.scheme}://${parsed.host}:${parsed.port}"
        }
    }

    private val ABI_BASE_CLASSES = setOf(
        "eu.kanade.tachiyomi.source.online.HttpSource",
        "eu.kanade.tachiyomi.animesource.online.AnimeHttpSource",
    )
}
