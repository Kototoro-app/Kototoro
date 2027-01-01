package org.skepsun.kototoro.source.host

import org.skepsun.kototoro.core.source.MihonSourceDescriptor
import org.skepsun.kototoro.core.source.SourcePreferenceStore
import org.skepsun.kototoro.core.source.SourcePreferenceValue

/** Device-only evidence that a catalogue label still describes this installation. No network or plugin execution. */
object PublicDiscoveryAddress {
    fun extension(source: MihonSourceDescriptor, store: SourcePreferenceStore?): Boolean =
        source.publicCatalog == true && unset(store, "source_${source.sourceId}", HostDomain.KEY)

    // ParserLoaderContext's source namespace. Do not instantiate arbitrary parsers to resolve preset mirrors.
    fun parser(name: String, store: SourcePreferenceStore?): Boolean =
        unset(store, "parser_source:$name", "domain")

    private fun unset(store: SourcePreferenceStore?, namespace: String, key: String): Boolean {
        if (store == null) return false
        return runCatching {
            when (val value = store.open(namespace).snapshot()[key]) {
                null -> true
                is SourcePreferenceValue.Text -> value.value.isBlank()
                else -> false
            }
        }.getOrDefault(false)
    }
}
