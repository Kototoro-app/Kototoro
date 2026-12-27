package org.skepsun.kototoro.main.ui.compose

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.compose.PureSettingsTabContent

/**
 * Integration seam for the Pure 4th tab (`设置`), delegating directly to the
 * single-page 14-item [PureSettingsTabContent].
 */
@Composable
fun PureSettingsTabSlot(
    contentPadding: PaddingValues,
    appRouter: AppRouter,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    PureSettingsTabContent(
        contentPadding = contentPadding,
        appRouter = appRouter,
        settings = settings,
        modifier = modifier,
    )
}
