package org.skepsun.kototoro.favourites.ui

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel
import org.skepsun.kototoro.settings.compose.SettingsSectionScaffold
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.MainSelectionTopChrome
import org.skepsun.kototoro.scrobbling.common.ui.config.BulkTrackerLinkDialog
import dagger.hilt.android.AndroidEntryPoint
import org.skepsun.kototoro.core.model.FavouriteCategory.Companion.NO_ID
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.favourites.ui.compose.KototoroFavoritesHostRoute

@AndroidEntryPoint
class FavouritesActivity : BaseComposeActivity() {

    private val viewModel by viewModels<FavouritesContainerViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialCategoryId = intent?.getLongExtra(AppRouter.KEY_ID, NO_ID) ?: NO_ID
        val initialCategoryTitle = intent?.getStringExtra(AppRouter.KEY_TITLE)

        super.onCreate(savedInstanceState)
        viewModel.setSearchMatchingIds(intent.getLongArrayExtra(EXTRA_MATCHING_IDS)?.toSet())

        setComposeContent {
            var selection by remember { mutableStateOf<ContentSelectionTopBarOverrideState?>(null) }
            var bindingIds by remember { mutableStateOf<Set<Long>?>(null) }
            val toolbar = selection
            SettingsSectionScaffold(
                searchContent = if (toolbar != null) ({ MainSelectionTopChrome(toolbar) }) else null,
                title = listOfNotNull(initialCategoryTitle, intent.getStringExtra(AppRouter.KEY_QUERY)?.takeIf(String::isNotBlank))
                    .joinToString(" · ").ifBlank { getString(org.skepsun.kototoro.R.string.favourites) },
                onNavigateUp = ::finish,
            ) {
                KototoroFavoritesHostRoute(
                    appRouter = router,
                    contentPadding = PaddingValues(top = org.skepsun.kototoro.settings.compose.settingsContentTopInset()),
                    initialCategoryId = initialCategoryId,
                    initialCategoryTitle = initialCategoryTitle,
                    viewModel = viewModel,
                    onTopBarOverrideChanged = { override ->
                        selection = (override as? LayeredTopBarOverrideState)?.contextualOverrideState
                            as? ContentSelectionTopBarOverrideState
                    },
                    onBulkTrackingLinkSelection = { bindingIds = it },
                )
            }
            bindingIds?.let { ids ->
                BulkTrackerLinkDialog(favouriteIds = ids, onDismiss = { bindingIds = null })
            }
        }
    }

    companion object {
        const val EXTRA_MATCHING_IDS = "favourite_matching_ids"
    }
}
