package org.skepsun.kototoro.lnreader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.skepsun.kototoro.core.source.SourcePreferenceChoice
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Values in a plugin's `@libs/storage`, read and written the way the plugin's own JavaScript does
 * (`{created, value, expires?}` under `<pluginId>_DB_<key>`): an expired value reads as missing and is removed.
 */
object LNReaderStorageValues {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The live value of [key], or null when it was never set, has expired or is unreadable. */
    fun read(storage: LNReaderStorage, pluginId: String, key: String, nowMillis: Long = Clock.System.now().toEpochMilliseconds()): JsonElement? {
        val raw = storage.get(pluginId, key) ?: return null
        val item = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val expires = (item["expires"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.longOrNull
        if (expires != null && expires > 0 && nowMillis > expires) {
            storage.delete(pluginId, key)
            return null
        }
        return item["value"]?.takeIf { it !is JsonNull }
    }

    fun write(storage: LNReaderStorage, pluginId: String, key: String, value: JsonElement, nowMillis: Long = Clock.System.now().toEpochMilliseconds()) {
        val item = JsonObject(mapOf(
            "created" to JsonPrimitive(Instant.fromEpochMilliseconds(nowMillis).toString()),
            "value" to value,
        ))
        storage.set(pluginId, key, item.toString())
    }
}

/**
 * A plugin's `pluginSettings` as the shared source-preference tree, Android's mapping: `Switch` is a toggle, `Select`
 * a choice, `CheckboxGroup` a multi-choice and anything else text (secret when the key or label says password,
 * token, ...). Values live in the plugin's `@libs/storage` under the setting's key, so the plugin sees a change on its
 * next call. Until the user sets something a setting shows the plugin's declared default, as LNReader's own screen
 * does; the plugin itself still reads `undefined` for it.
 */
object LNReaderSettings {
    private val SECRET_HINTS = listOf("password", "passwd", "token", "secret", "cookie", "api key", "apikey")

    fun nodes(storage: LNReaderStorage, pluginId: String, settings: List<LNReaderPluginSetting>): List<SourcePreferenceNode> =
        settings.map { node(storage, pluginId, it) }

    /** Stores [value] for [node]; false for value kinds plugin settings do not have. */
    fun write(storage: LNReaderStorage, pluginId: String, node: SourcePreferenceNode, value: SourcePreferenceValue): Boolean {
        val key = node.key ?: return false
        val element: JsonElement = when (value) {
            is SourcePreferenceValue.Text -> JsonPrimitive(value.value)
            is SourcePreferenceValue.Toggle -> JsonPrimitive(value.value)
            is SourcePreferenceValue.TextSet -> JsonArray(value.values.sorted().map(::JsonPrimitive))
            else -> return false
        }
        LNReaderStorageValues.write(storage, pluginId, key, element)
        return true
    }

    private fun node(storage: LNReaderStorage, pluginId: String, setting: LNReaderPluginSetting): SourcePreferenceNode {
        val current = LNReaderStorageValues.read(storage, pluginId, setting.key)
            ?: setting.defaultValue.takeIf { it !is JsonNull }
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
            isSecret = kind == SourcePreferenceKind.TEXT && (setting.key + " " + setting.label).lowercase().let { text ->
                SECRET_HINTS.any { it in text }
            },
        )
    }
}
