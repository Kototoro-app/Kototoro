package org.skepsun.kototoro.mihon.compat

import android.content.SharedPreferences
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.extensions.runtime.tachiyomi.TachiyomiXSourceAdapter
import org.skepsun.kototoro.parsers.model.ContentSource
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap

/**
 * Kototoro's own source-address ("base URL") override for Tachiyomi-ABI HTTP sources (Mihon, Aniyomi,
 * Tsundoku), the Android counterpart of the source host's `HostDomain` setting on desktop and iOS.
 *
 * The address lives in the source's own `source_<id>` preferences under [KEY] — the same key the
 * desktop host writes — so the setting survives restarts and both hosts agree on it. Every request
 * enters [MihonRequestContext], which re-installs the stored address into the extension instance;
 * a blank or removed value restores the address the extension declared. Extensions whose `baseUrl`
 * is computed instead of held in a field cannot be rewritten, and [supports] reports that so the
 * settings row is disabled rather than silently ignored.
 */
internal object MihonSourceAddressOverride {
    /** Same key as the desktop/iOS host (`source-host` `HostDomain.KEY`). */
    const val KEY = "domain_override"

    /** Name of the preference file a source's settings live in, Tsundoku isolation included. */
    fun preferencesName(source: ContentSource): String? {
        val adapter = source as? TachiyomiXSourceAdapter ?: return null
        return org.skepsun.kototoro.extensions.runtime.tachiyomi.remapTachiyomiPreferenceKey(
            "source_${adapter.sourceId}",
            source,
        )
    }

    private class Applied(val field: Field?, val original: String?)

    private val states = Collections.synchronizedMap(WeakHashMap<Any, Applied>())

    /** The address the extension shipped with; null when it declares none (a non-HTTP source). */
    fun originalAddress(source: ContentSource): String? {
        val instance = instanceOf(source) ?: return null
        return stateOf(instance).original
    }

    /** Whether the extension's address can be replaced at all (a writable `baseUrl` field). */
    fun supports(source: ContentSource): Boolean {
        val instance = instanceOf(source) ?: return false
        return stateOf(instance).field != null
    }

    /**
     * Installs the stored address (or restores the declared one) into [source]'s extension instance.
     * Cheap and idempotent: the field is written only when the effective address changed.
     */
    fun apply(source: ContentSource, preferences: SharedPreferences) {
        val instance = instanceOf(source) ?: return
        val state = stateOf(instance)
        val original = state.original ?: return
        val field = state.field ?: return
        val stored = preferences.getString(KEY, null)?.trim()?.takeIf(String::isNotEmpty)
        val target = stored?.let { resolve(original, it) } ?: original
        runCatching { if (field.get(instance) != target) field.set(instance, target) }
    }

    /** Restores the declared address immediately, before the next request re-applies it. */
    fun reset(source: ContentSource) {
        val instance = instanceOf(source) ?: return
        val state = states[instance] ?: return
        val field = state.field ?: return
        val original = state.original ?: return
        runCatching { field.set(instance, original) }
    }

    /**
     * A typed address as it should be stored: a host with an optional port, optionally prefixed by
     * `http(s)://` and optionally ending in `/`. Anything with a path, query, fragment or credentials
     * is rejected, so the stored value always identifies a site rather than one page of it.
     */
    fun normalize(input: String): String? {
        val value = input.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) return null
        if ('@' in value || '?' in value || '#' in value) return null
        val url = (if ("://" in value) value else "https://$value").toHttpUrlOrNull() ?: return null
        if (url.scheme != "http" && url.scheme != "https") return null
        if (url.encodedPath != "/" || url.query != null || url.fragment != null) return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return value
    }

    /** [original] with its scheme, host and port replaced by [address]; the path and query stay. */
    fun resolve(original: String, address: String): String? {
        val base = original.toHttpUrlOrNull() ?: return null
        val value = normalize(address) ?: return null
        val target = (if ("://" in value) value else "${base.scheme}://$value").toHttpUrlOrNull() ?: return null
        return target.newBuilder()
            .encodedPath(base.encodedPath)
            .query(base.query)
            .build()
            .toString()
    }

    private fun instanceOf(source: ContentSource): Any? =
        (source as? TachiyomiXSourceAdapter)?.upstreamSource

    private fun stateOf(instance: Any): Applied {
        states[instance]?.let { return it }
        val original = readBaseUrl(instance)
        val state = Applied(if (original == null) null else baseUrlField(instance), original)
        states[instance] = state
        return state
    }

    private fun readBaseUrl(instance: Any): String? = runCatching {
        instance.javaClass.getMethod("getBaseUrl").invoke(instance) as? String
    }.getOrNull()

    /**
     * The backing field of `override val baseUrl = …`: named `baseUrl`, or (minified) the String
     * instance field that holds what `getBaseUrl()` returns. Confirmed by writing a probe value and
     * reading it back through the getter, so a computed `baseUrl` is reported as unsupported.
     * Same rule as the desktop host's `HostDomain.baseUrlField`.
     */
    private fun baseUrlField(instance: Any): Field? {
        val current = readBaseUrl(instance) ?: return null
        val candidates = generateSequence<Class<*>>(instance.javaClass) { it.superclass }
            .takeWhile { it != Any::class.java && !it.name.startsWith("eu.kanade.tachiyomi.") }
            .flatMap { it.declaredFields.asSequence() }
            .filter { it.type == String::class.java && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .sortedByDescending { it.name == "baseUrl" }
        for (field in candidates) {
            if (!field.trySetAccessible() || field.get(instance) != current) continue
            val probe = "$current#probe"
            val confirmed = runCatching {
                field.set(instance, probe)
                instance.javaClass.getMethod("getBaseUrl").invoke(instance) == probe
            }.getOrDefault(false)
            runCatching { field.set(instance, current) }
            if (confirmed) return field
        }
        return null
    }
}
