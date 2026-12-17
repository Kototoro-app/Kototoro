package org.skepsun.kototoro.scrobbling.common.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.skepsun.kototoro.R
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.TrackingCatalogType

internal val TrackingCatalogType.labelId: Int
    get() = when (this) {
        TrackingCatalogType.MANGA -> R.string.manga
        TrackingCatalogType.NOVEL -> R.string.novel
        TrackingCatalogType.ANIME -> R.string.space_anime
        TrackingCatalogType.FILM_TV -> R.string.tracking_film_tv
    }

@Composable
internal fun ScrobblerService.catalogLabel(): String {
    val types = publicSite.catalogTypes.map { stringResource(it.labelId) }.joinToString(" · ")
    return stringResource(R.string.tracking_catalog_types, types)
}
