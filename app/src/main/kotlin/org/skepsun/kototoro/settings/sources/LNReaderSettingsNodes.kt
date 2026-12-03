package org.skepsun.kototoro.settings.sources

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.core.lnreader.LNReaderPluginSetting
import org.skepsun.kototoro.core.lnreader.LNReaderPluginStorage
import org.skepsun.kototoro.core.source.SourcePreferenceChoice
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceValue

/**
 * A LNReader plugin's `pluginSettings` as the shared source-preference tree.
 *
 * Values live in the plugin's `@libs/storage` (the same entries the plugin reads with `storage.get(key)`), so a
 * change made here is seen by the plugin on its next call. Until the user sets something, the setting shows the
 * plugin's declared default, as LNReader's settings screen does; the plugin itself still gets `undefined` for it.
 */
internal class LNReaderSettingsNodes(
    context: Context,
    private val pluginId: String,
) {
    private val storage = LNReaderPluginStorage(context)

    fun nodes(settings: List<LNReaderPluginSetting>): List<SourcePreferenceNode> = settings.map(::node)

    fun write(node: SourcePreferenceNode, value: SourcePreferenceValue): Boolean {
        val key = node.key ?: return false
        val json: JsonElement = when (value) {
            is SourcePreferenceValue.Text -> JsonPrimitive(value.value)
            is SourcePreferenceValue.Toggle -> JsonPrimitive(value.value)
            is SourcePreferenceValue.TextSet -> JsonArray(value.values.sorted().map(::JsonPrimitive))
            else -> return false
        }
        storage.writeValue(pluginId, key, json)
        return true
    }

    private fun node(setting: LNReaderPluginSetting): SourcePreferenceNode {
        val current = storage.readValue(pluginId, setting.key) ?: setting.defaultValue.takeIf { it !is JsonNull }
        val choices = setting.options.map { SourcePreferenceChoice(title = it.label, value = it.value) }
        val (kind, value) = when (setting.type) {
            "Switch" -> SourcePreferenceKind.TOGGLE to
                SourcePreferenceValue.Toggle((current as? JsonPrimitive)?.booleanOrNull ?: false)

            "Select" -> SourcePreferenceKind.CHOICE to
                SourcePreferenceValue.Text((current as? JsonPrimitive)?.contentOrNull.orEmpty())

            "CheckboxGroup" -> SourcePreferenceKind.MULTI_CHOICE to SourcePreferenceValue.TextSet(
                (current as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty(),
            )

            else -> SourcePreferenceKind.TEXT to
                SourcePreferenceValue.Text((current as? JsonPrimitive)?.contentOrNull.orEmpty())
        }
        return SourcePreferenceNode(
            id = setting.key,
            key = setting.key,
            title = setting.label,
            summary = "",
            kind = kind,
            enabled = true,
            visible = true,
            value = value,
            choices = if (kind == SourcePreferenceKind.CHOICE || kind == SourcePreferenceKind.MULTI_CHOICE) choices else emptyList(),
            isSecret = kind == SourcePreferenceKind.TEXT && setting.looksSecret(),
        )
    }

    private fun LNReaderPluginSetting.looksSecret(): Boolean {
        val haystack = (key + " " + label).lowercase()
        return SECRET_HINTS.any { it in haystack }
    }

    private companion object {
        val SECRET_HINTS = listOf("password", "passwd", "token", "secret", "cookie", "api key", "apikey")
    }
}
