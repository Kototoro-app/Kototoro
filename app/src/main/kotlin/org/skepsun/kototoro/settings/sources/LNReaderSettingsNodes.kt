package org.skepsun.kototoro.settings.sources

import android.content.Context
import org.skepsun.kototoro.core.lnreader.AndroidLNReaderStorage
import org.skepsun.kototoro.core.lnreader.LNReaderPluginSetting
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.lnreader.LNReaderSettings

/**
 * A LNReader plugin's `pluginSettings` as the shared source-preference tree ([LNReaderSettings], shared with iOS).
 *
 * Values live in the plugin's `@libs/storage` (the same entries the plugin reads with `storage.get(key)`), so a
 * change made here is seen by the plugin on its next call. Until the user sets something, the setting shows the
 * plugin's declared default, as LNReader's settings screen does; the plugin itself still gets `undefined` for it.
 */
internal class LNReaderSettingsNodes(
    context: Context,
    private val pluginId: String,
) {
    private val storage = AndroidLNReaderStorage(context)

    fun nodes(settings: List<LNReaderPluginSetting>): List<SourcePreferenceNode> = LNReaderSettings.nodes(storage, pluginId, settings)

    fun write(node: SourcePreferenceNode, value: SourcePreferenceValue): Boolean = LNReaderSettings.write(storage, pluginId, node, value)
}
