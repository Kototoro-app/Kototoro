package org.skepsun.kototoro.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.compose.TranslationApiSettingsScreen

@Composable
fun TranslationApiSettingsRoute(
    settings: AppSettings,
    onFetchModelsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TranslationApiSettingsScreen(
        settings = settings,
        onFetchModelsClick = onFetchModelsClick,
        modifier = modifier,
    )
}
