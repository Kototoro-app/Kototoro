package org.skepsun.kototoro.cloudstream.desktop

import android.content.Context
import com.lagradost.cloudstream3.USER_AGENT
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import java.util.concurrent.ConcurrentHashMap

/**
 * Kototoro's own User-Agent setting per Cloudstream source: plugins declare none. The value applies to the next
 * request through [org.skepsun.kototoro.cloudstream.runtime.CloudstreamRequestScope]; blank restores Cloudstream's own.
 */
class CloudstreamUserAgents internal constructor(context: Context?) {
    private val preferences = context?.getSharedPreferences("cloudstream_host", Context.MODE_PRIVATE)
    /** Read on every request, so kept in memory; an empty string is "no choice". */
    private val chosen = ConcurrentHashMap<String, String>()
    /** Every User-Agent this host itself sent, to tell them from one a plugin insists on. */
    private val hostOwned = ConcurrentHashMap.newKeySet<String>().apply { add(USER_AGENT) }

    fun of(sourceName: String): String? = chosen.computeIfAbsent(sourceName) {
        preferences?.getString(KEY + it, null)?.trim().orEmpty()
    }.ifEmpty { null }?.also(hostOwned::add)

    /**
     * What to verify [sourceName] in a browser with, where a challenged request carried [observed]: a plugin's own
     * User-Agent stays, but one this host supplied may predate a change of the setting.
     */
    fun forBrowser(sourceName: String, observed: String?): String {
        val current = of(sourceName) ?: USER_AGENT
        return observed?.takeIf { it.isNotBlank() && it !in hostOwned } ?: current
    }

    internal fun node(sourceName: String) = SourcePreferenceNode(
        id = NODE_ID, key = "user_agent", title = "User-Agent",
        summary = "留空使用 Cloudstream 默认值：$USER_AGENT\n插件为某个请求单独指定的 User-Agent 不受影响。",
        kind = SourcePreferenceKind.TEXT, enabled = preferences != null, visible = true,
        value = SourcePreferenceValue.Text(of(sourceName).orEmpty()), defaultValue = SourcePreferenceValue.Text(""),
    )

    internal fun update(sourceName: String, value: SourcePreferenceValue): SourcePreferenceUpdateStatus {
        val text = (value as? SourcePreferenceValue.Text)?.value?.trim() ?: return SourcePreferenceUpdateStatus.REJECTED
        // Header values OkHttp accepts.
        if (text.any { it != '\t' && it !in ' '..'~' }) return SourcePreferenceUpdateStatus.REJECTED
        val editor = preferences?.edit() ?: return SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
        if (text.isEmpty()) editor.remove(KEY + sourceName) else editor.putString(KEY + sourceName, text)
        if (!editor.commit()) return SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
        chosen[sourceName] = text
        return SourcePreferenceUpdateStatus.ACCEPTED
    }

    companion object {
        const val NODE_ID = "host:user_agent"
        private const val KEY = "user_agent:"
    }
}
