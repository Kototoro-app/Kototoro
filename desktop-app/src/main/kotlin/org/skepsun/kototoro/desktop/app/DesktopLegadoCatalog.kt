package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog
import org.skepsun.kototoro.core.model.jsonsource.LegadoStoredSource
import org.skepsun.kototoro.desktop.runtime.DesktopJsonSource

internal data class DesktopLegadoImport(val sources: List<DesktopJsonSource>, val skipped: Int)

/** The shared Legado catalog rules (`LegadoSourceCatalog.read`) over the desktop's JSON source store. */
internal object DesktopLegadoCatalog {
    /** Null means this is not a Legado catalog, so the caller may try its other JSON importers. */
    fun read(content: String): DesktopLegadoImport? = LegadoSourceCatalog.read(content)?.let { imported ->
        DesktopLegadoImport(
            imported.sources.map { stored ->
                val api = LegadoSourceCatalog.config(stored)?.bookSourceUrl
                DesktopJsonSource(id = stored.id, name = stored.name, config = stored.config, api = api)
            },
            imported.skipped,
        )
    }

    fun source(stored: DesktopJsonSource): DesktopLegadoSource? =
        DesktopLegadoSourceRuntime.source(LegadoStoredSource(stored.id, stored.name, stored.config))
}
