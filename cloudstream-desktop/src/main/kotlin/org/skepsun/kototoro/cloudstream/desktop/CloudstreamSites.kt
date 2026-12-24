package org.skepsun.kototoro.cloudstream.desktop

import android.content.Context
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourceSite
import java.util.concurrent.ConcurrentHashMap

/**
 * Kototoro's own address setting per Cloudstream source, for sites that moved before their plugin was updated. The
 * provider's `mainUrl` is set to it, and [org.skepsun.kototoro.cloudstream.runtime.CloudstreamRequestScope] sends
 * requests still naming the old site there; blank restores the plugin's address.
 */
class CloudstreamSites internal constructor(context: Context?) {
    private val preferences = context?.getSharedPreferences("cloudstream_host", Context.MODE_PRIVATE)

    /** One loaded provider; a plugin's new version declares its address anew. */
    private class Applied(val source: CloudstreamSource, val declared: String, val site: SourceSite?)

    private val applied = ConcurrentHashMap<String, Applied>()

    fun of(source: CloudstreamSource): SourceSite? = applied[source.name]?.site

    /** Puts a freshly loaded [source] at its stored address. */
    internal fun attach(source: CloudstreamSource) = apply(source, source.api.mainUrl)

    private fun apply(source: CloudstreamSource, declared: String) {
        val site = stored(source.name)?.let { SourceSite.of(declared, it) }
        val before = source.api.mainUrl
        val previous = applied.put(source.name, Applied(source, declared, site))
            ?.takeIf { it.source.api === source.api }?.site
        // An address the plugin found itself meanwhile (some look theirs up) is left alone when nothing is set.
        val wanted = site?.toSite(declared) ?: if (previous?.toSite(declared) == before) declared else before
        if (wanted != before) runCatching { source.api.mainUrl = wanted }
    }

    private fun stored(sourceName: String): String? =
        preferences?.getString(KEY + sourceName, null)?.trim()?.ifEmpty { null }

    internal fun node(source: CloudstreamSource): SourcePreferenceNode {
        val origin = SourceSite.origin(applied[source.name]?.declared ?: source.api.mainUrl)
        return SourcePreferenceNode(
            id = NODE_ID, key = "domain_override", title = "源地址",
            summary = if (origin == null) "此插件没有声明网站地址，无法修改"
            else "网站换域名时填写新地址（仅支持 https）；留空使用插件默认地址：$origin",
            kind = SourcePreferenceKind.TEXT, enabled = origin != null && preferences != null, visible = true,
            value = SourcePreferenceValue.Text(stored(source.name).orEmpty()),
            defaultValue = SourcePreferenceValue.Text(origin.orEmpty()),
        )
    }

    internal fun update(source: CloudstreamSource, value: SourcePreferenceValue): SourcePreferenceUpdateStatus {
        val text = (value as? SourcePreferenceValue.Text)?.value?.trim()?.trimEnd('/')
            ?: return SourcePreferenceUpdateStatus.REJECTED
        val declared = applied[source.name]?.declared ?: source.api.mainUrl
        val reset = text.isEmpty() || text == SourceSite.origin(declared)
        val site = if (reset) null else SourceSite.of(declared, text) ?: return SourcePreferenceUpdateStatus.REJECTED
        val editor = preferences?.edit() ?: return SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
        if (site == null) editor.remove(KEY + source.name) else editor.putString(KEY + source.name, site.address)
        if (!editor.commit()) return SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
        apply(source, declared)
        return SourcePreferenceUpdateStatus.ACCEPTED
    }

    companion object {
        const val NODE_ID = "host:domain"
        private const val KEY = "domain:"
    }
}
