package org.skepsun.kototoro.core.source

/**
 * Kototoro's own User-Agent and address settings for sources whose ecosystem declares neither (Legado, LNReader,
 * IReader): the `host:` rows of their settings page and the values behind them, keyed by source name.
 */
class SourceHostSettings(
    private val read: (key: String) -> String?,
    /** Stores a value, or removes it for null; false when it could not be persisted. */
    private val write: (key: String, value: String?) -> Boolean,
) {
    /** The User-Agent chosen for [sourceName], null while it uses its default. */
    fun userAgent(sourceName: String): String? = read(USER_AGENT_KEY + sourceName)?.trim()?.ifEmpty { null }

    /** Where [sourceName], whose plugin declares [originalUrl], was moved to; null while it is at that address. */
    fun site(sourceName: String, originalUrl: String): SourceSite? =
        read(SITE_KEY + sourceName)?.let { SourceSite.of(originalUrl, it) }

    fun nodes(sourceName: String, originalUrl: String): List<SourcePreferenceNode> {
        val origin = SourceSite.origin(originalUrl)
        return listOf(
            SourcePreferenceNode(
                id = USER_AGENT_NODE, key = "user_agent", title = "User-Agent",
                summary = "留空使用默认值。脚本或插件为某个请求单独指定的 User-Agent 不受影响。",
                kind = SourcePreferenceKind.TEXT, enabled = true, visible = true,
                value = SourcePreferenceValue.Text(userAgent(sourceName).orEmpty()),
                defaultValue = SourcePreferenceValue.Text(""),
            ),
            SourcePreferenceNode(
                id = SITE_NODE, key = "domain_override", title = "源地址",
                summary = if (origin == null) "此来源没有声明网站地址，无法修改"
                else "网站换域名时填写新地址（仅支持 https）；留空使用默认地址：$origin",
                kind = SourcePreferenceKind.TEXT, enabled = origin != null, visible = true,
                value = SourcePreferenceValue.Text(site(sourceName, originalUrl)?.address.orEmpty()),
                defaultValue = SourcePreferenceValue.Text(origin.orEmpty()),
            ),
        )
    }

    fun update(
        sourceName: String, originalUrl: String, nodeId: String, value: SourcePreferenceValue,
    ): SourcePreferenceUpdateStatus {
        val text = (value as? SourcePreferenceValue.Text)?.value?.trim() ?: return SourcePreferenceUpdateStatus.REJECTED
        val saved = when (nodeId) {
            USER_AGENT_NODE -> {
                // What a header may hold.
                if (text.any { it != '\t' && it !in ' '..'~' }) return SourcePreferenceUpdateStatus.REJECTED
                write(USER_AGENT_KEY + sourceName, text.ifEmpty { null })
            }
            SITE_NODE -> {
                val reset = text.isEmpty() || text.trimEnd('/') == SourceSite.origin(originalUrl)
                val site = if (reset) null
                else SourceSite.of(originalUrl, text) ?: return SourcePreferenceUpdateStatus.REJECTED
                write(SITE_KEY + sourceName, site?.address)
            }
            else -> return SourcePreferenceUpdateStatus.REJECTED
        }
        return if (saved) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED
    }

    /** Forgets the settings of an uninstalled source. */
    fun clear(sourceName: String) {
        write(USER_AGENT_KEY + sourceName, null)
        write(SITE_KEY + sourceName, null)
    }

    companion object {
        const val USER_AGENT_NODE = "host:user_agent"
        const val SITE_NODE = "host:domain"
        private const val USER_AGENT_KEY = "user_agent:"
        private const val SITE_KEY = "domain:"

        fun owns(nodeId: String): Boolean = nodeId == USER_AGENT_NODE || nodeId == SITE_NODE

        /** Kept in [preferences]. */
        fun over(preferences: SourcePreferences): SourceHostSettings = SourceHostSettings(
            read = { key -> (preferences.snapshot()[key] as? SourcePreferenceValue.Text)?.value },
            write = { key, value ->
                preferences.edit(SourcePreferenceEdit(changes = mapOf(key to value?.let(SourcePreferenceValue::Text))))
            },
        )
    }
}
