package org.skepsun.kototoro.source.host

import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import java.lang.reflect.Field
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Request-level domain overrides: a platform that owns the extensions' shared OkHttp client (the iOS adapter) puts an
 * interceptor in front of it that sends requests for an original host to its replacement. This covers published
 * extensions whose `baseUrl` R8 folded into a constant, which no field write can change.
 */
object HostDomainRewrites {
    /** Set by the platform once its client carries the rewriting interceptor. */
    @Volatile
    var installed: Boolean = false

    private val targets = ConcurrentHashMap<String, String>()

    /** `scheme://host[:port]` requests for [host] go to instead, or null to keep the host. */
    fun target(host: String): String? = targets[host.lowercase()]

    fun set(host: String, target: String?) {
        if (target == null) targets.remove(host.lowercase()) else targets[host.lowercase()] = target
    }
}

/**
 * Kototoro's own domain setting for Mihon-family HTTP sources, next to [HostUserAgent]: parser plugins have
 * `ConfigKey.Domain`, extensions only their own mirror choices (if any). Most extensions declare
 * `override val baseUrl = "https://…"`, a field every request is built from (R8 renames it in published
 * extensions, so it is found by holding the value `getBaseUrl()` returns), and the host replaces that field's value
 * with the configured domain (keeping the original scheme and path). Where no field holds it (constant-folded or
 * computed), [HostDomainRewrites] redirects the requests instead, if the platform installed it. Stored in `source_<id>`
 * preferences under `domain_override`; blank restores the extension's address.
 */
internal object HostDomain {
    const val NODE_ID = "host:domain"
    /** Action row that removes the override; present only while one is stored. */
    const val RESET_NODE_ID = "host:domain_reset"
    const val KEY = "domain_override"
    private val stateOwner = Any()

    private class Applied(var baseField: Field?, val original: String?) {
        var overridden = false
        val host: String? = original?.let { runCatching { URI(it).host }.getOrNull() }
        val supported: Boolean
            get() = original != null && host != null && (baseField != null || HostDomainRewrites.installed)
    }

    fun stored(lease: MihonJarRegistry.SourceLease, context: Any): String? =
        (MihonReflection.call(HostUserAgent.preferences(lease, context), "getString", KEY, null) as? String)
            ?.trim()?.ifEmpty { null }

    private fun state(lease: MihonJarRegistry.SourceLease): Applied = lease.state(stateOwner) {
        val original = runCatching { lease.instance.javaClass.getMethod("getBaseUrl").invoke(lease.instance) as? String }
            .getOrNull()
        Applied(baseUrlField(lease.instance), original)
    }

    /** Installs the stored domain (or restores the original address); cheap when nothing changed. */
    fun apply(lease: MihonJarRegistry.SourceLease, context: Any) {
        val state = state(lease)
        val original = state.original ?: return
        val host = state.host ?: return
        val override = stored(lease, context)?.let { rewrite(original, it) }
        // Never overridden: leave the extension's own address handling alone.
        if (override == null && !state.overridden) return
        state.overridden = override != null
        val target = override ?: original
        state.baseField?.let { field ->
            if (field.get(lease.instance) != target) field.set(lease.instance, target)
            // A field that does not drive the getter is not the address: undo and fall back to rewriting requests.
            val verified = runCatching {
                lease.instance.javaClass.getMethod("getBaseUrl").invoke(lease.instance) == target
            }.getOrDefault(false)
            if (target != original && !verified) {
                field.set(lease.instance, original)
                state.baseField = null
            }
        }
        HostDomainRewrites.set(host, override?.let { URI(it).let { uri -> "${uri.scheme}://${uri.rawAuthority}" } })
    }

    fun node(lease: MihonJarRegistry.SourceLease, context: Any): SourcePreferenceNode {
        val state = state(lease)
        val supported = state.supported
        val host = state.host.orEmpty()
        return SourcePreferenceNode(
            NODE_ID, KEY, "源地址",
            if (supported) "留空使用扩展默认地址" + (if (host.isNotBlank()) "：$host" else "")
            else "此平台无法改写该扩展的地址（如有镜像，请在上方扩展设置中切换）",
            SourcePreferenceKind.TEXT, enabled = supported, visible = true,
            value = SourcePreferenceValue.Text(stored(lease, context).orEmpty()),
            // The address the extension ships with, in the shape the setting accepts, so a host can show it in the
            // field instead of an empty box when no override is stored (blank: no https address to fall back to).
            defaultValue = SourcePreferenceValue.Text(defaultAddress(state.original).orEmpty()),
        )
    }

    /** `https://host[:port]` of the extension's declared address; null when it declares none or a non-https one. */
    private fun defaultAddress(original: String?): String? {
        val uri = original?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        return if (uri.port >= 0) "https://$host:${uri.port}" else "https://$host"
    }

    /** The override row, plus the reset action while an override is stored. */
    fun nodes(lease: MihonJarRegistry.SourceLease, context: Any): List<SourcePreferenceNode> {
        val node = node(lease, context)
        if ((node.value as? SourcePreferenceValue.Text)?.value.isNullOrEmpty()) return listOf(node)
        return listOf(
            node,
            SourcePreferenceNode(
                RESET_NODE_ID, null, "重置为默认地址", "清除上面的自定义地址，恢复扩展自带的地址",
                SourcePreferenceKind.ACTION, enabled = true, visible = true,
            ),
        )
    }

    fun update(lease: MihonJarRegistry.SourceLease, context: Any, value: SourcePreferenceValue): SourcePreferenceUpdateStatus {
        // The reset action carries no text: it clears the stored override, restoring the extension's address.
        val text = when (value) {
            is SourcePreferenceValue.Action -> ""
            is SourcePreferenceValue.Text -> value.value.trim()
            else -> return SourcePreferenceUpdateStatus.REJECTED
        }
        val state = state(lease)
        // Clearing always works: a stored override outlives a source update that made it unappliable.
        if (text.isNotEmpty() && (!state.supported || state.original == null)) {
            return SourcePreferenceUpdateStatus.REJECTED
        }
        if (text.isNotEmpty() && rewrite(state.original!!, text) == null) return SourcePreferenceUpdateStatus.REJECTED
        val editor = requireNotNull(MihonReflection.call(HostUserAgent.preferences(lease, context), "edit"))
        if (text.isEmpty()) MihonReflection.call(editor, "remove", KEY) else MihonReflection.call(editor, "putString", KEY, text)
        val saved = MihonReflection.call(editor, "commit") as Boolean
        runCatching { apply(lease, context) }
        return if (saved) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
    }

    /**
     * [original] with its host (and port) replaced by [domain]; the path and query stay. Only `https`
     * targets are accepted — a mirror must not move cookies or a session over plaintext. A bare host
     * (`mirror.example.org`) is upgraded to https; a scheme in [domain] must be https.
     */
    fun rewrite(original: String, domain: String): String? {
        val base = runCatching { URI(original) }.getOrNull() ?: return null
        val input = domain.trim().let { if ("://" in it) it else "https://$it" }
        val target = runCatching { URI(input) }.getOrNull() ?: return null
        val host = target.host?.takeIf { it.isNotBlank() && ' ' !in it } ?: return null
        if (target.scheme != "https" || !target.rawPath.isNullOrEmpty() && target.rawPath != "/") return null
        val port = if (target.port >= 0) ":${target.port}" else ""
        return "https://$host$port${base.rawPath.orEmpty()}" +
            (base.rawQuery?.let { "?$it" } ?: "")
    }

    /**
     * The backing field of `override val baseUrl = …`: named `baseUrl`, or (minified) the String instance field that
     * holds what `getBaseUrl()` returns. The walk stops at the ABI base class, not at the `eu.kanade.tachiyomi.*`
     * package: published extension classes live in that package too, so the package filter hid every field.
     * Detection reads the field only; [apply] verifies it against the getter with the real target instead of a probe.
     */
    fun baseUrlField(instance: Any): Field? {
        val current = runCatching { instance.javaClass.getMethod("getBaseUrl").invoke(instance) as? String }.getOrNull()
            ?: return null
        return generateSequence<Class<*>>(instance.javaClass) { it.superclass }
            .takeWhile { it != Any::class.java && it.name !in ABI_BASE_CLASSES }
            .flatMap { it.declaredFields.asSequence() }
            .filter { it.type == String::class.java && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .sortedByDescending { it.name == "baseUrl" }
            .firstOrNull { field ->
                field.trySetAccessible() && runCatching { field.get(instance) == current }.getOrDefault(false)
            }
    }

    private val ABI_BASE_CLASSES = setOf(
        "eu.kanade.tachiyomi.source.online.HttpSource",
        "eu.kanade.tachiyomi.animesource.online.AnimeHttpSource",
    )
}
