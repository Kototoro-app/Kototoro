package org.skepsun.kototoro.favourites.ui

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import org.skepsun.kototoro.list.ui.compose.StandaloneSelectionHost
import org.skepsun.kototoro.list.ui.compose.behindSelectionReview
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.list.ui.compose.GlassSelectionToolbar
import org.skepsun.kototoro.list.ui.compose.SelectionFeedbackHost
import org.skepsun.kototoro.list.ui.compose.LocalSelectionFeedback
import org.skepsun.kototoro.list.ui.compose.LocalSelectionRail
import org.skepsun.kototoro.list.ui.compose.selectionRailPadding
import org.skepsun.kototoro.list.ui.compose.standaloneSelectionRail
import org.skepsun.kototoro.list.ui.compose.rememberSelectionFeedback
import org.skepsun.kototoro.list.ui.compose.rememberGlassSelectionMotion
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
            StandaloneSelectionHost { FavoritesPage(initialCategoryId, initialCategoryTitle) }
        }
    }

    @Composable
    private fun FavoritesPage(initialCategoryId: Long, initialCategoryTitle: String?) {
        var selection by remember { mutableStateOf<ContentSelectionTopBarOverrideState?>(null) }
        var bindingIds by remember { mutableStateOf<Set<Long>?>(null) }
        val motion = rememberGlassSelectionMotion(selection)
        val toolbar = motion.toolbar ?: selection
        val feedback = rememberSelectionFeedback()
        // SettingsSectionScaffold owns a private backdrop for its header. The dock and review
        // are siblings of the scaffold, so give them the rendered page only during selection.
        val page = if (toolbar?.glass != null) rememberLayerBackdrop() else null
        val rail = standaloneSelectionRail(kototoroAppSettings)
        CompositionLocalProvider(LocalSelectionFeedback provides feedback, LocalSelectionRail provides rail) {
            SettingsSectionScaffold(
                modifier = Modifier.behindSelectionReview().then(
                    if (page == null) Modifier else Modifier.layerBackdrop(page),
                ),
                searchContent = toolbar?.let {
                    { MainSelectionTopChrome(it, motion.headerModifier()) }
                },
                title = listOfNotNull(initialCategoryTitle, intent.getStringExtra(AppRouter.KEY_QUERY)?.takeIf(String::isNotBlank))
                    .joinToString(" · ").ifBlank { getString(org.skepsun.kototoro.R.string.favourites) },
                onNavigateUp = ::finish,
            ) {
                Box(Modifier.fillMaxSize().selectionRailPadding(if (page != null) rail else null)) {
                    KototoroFavoritesHostRoute(
                        appRouter = router,
                        contentPadding = PaddingValues(
                            top = org.skepsun.kototoro.settings.compose.settingsContentTopInset(),
                        ),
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
            }
            Box(Modifier.fillMaxSize()) {
                SelectionFeedbackHost(feedback, WindowInsets.navigationBars.asPaddingValues(), toolbar?.glass != null)
                if (toolbar?.glass != null && page != null) {
                    CompositionLocalProvider(LocalLiquidGlassBackdrop provides page) {
                        GlassSelectionToolbar(toolbar, motion)
                    }
                }
            }
        }
        bindingIds?.let { ids ->
            BulkTrackerLinkDialog(favouriteIds = ids, onDismiss = { bindingIds = null })
        }
    }

    companion object {
        const val EXTRA_MATCHING_IDS = "favourite_matching_ids"
    }
}
