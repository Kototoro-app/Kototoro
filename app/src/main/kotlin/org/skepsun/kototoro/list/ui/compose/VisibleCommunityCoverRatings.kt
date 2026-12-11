package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import java.util.Locale

/** Resolve only visible work cards through the existing disk-cache-only Community lookup. */
@Composable
internal fun visibleCommunityCoverRatings(
    enabled: Boolean,
    allowAdultRatings: Boolean,
    gridState: LazyGridState,
    hasHeader: Boolean,
    modelAt: (Int) -> ContentGridModel?,
): Map<Long, String> {
    if (!enabled) return emptyMap()
    val context = LocalContext.current.applicationContext
    val repository = remember(context) {
        EntryPointAccessors.fromApplication(context, BaseApp.BaseAppEntryPoint::class.java)
            .communitySuggestionsRepository()
    }
    val currentModelAt by rememberUpdatedState(modelAt)
    val headerCount = if (hasHeader) 1 else 0
    var scores by remember(gridState, allowAdultRatings, headerCount) { mutableStateOf(emptyMap<Long, String>()) }
    LaunchedEffect(gridState, repository, allowAdultRatings, headerCount) {
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.mapNotNull { visible ->
                val index = visible.index - headerCount
                if (index < 0) null else currentModelAt(index)?.manga
            }.filter { allowAdultRatings || !it.isNsfw() }.distinctBy { it.id }
        }.collectLatest { works ->
            scores = withContext(Dispatchers.IO) {
                repository.cachedRatings(works)
                    .filterValues { it.count > 0 && it.mean.isFinite() && it.mean in 1.0..10.0 }
                    .mapValues { (_, rating) -> String.format(Locale.getDefault(), "%.1f", rating.mean) }
            }
        }
    }
    return scores
}
