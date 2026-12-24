package org.skepsun.kototoro.main.ui.welcome

import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.prefs.SpaceSwitcherPosition
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.explore.data.ContentSourcesRepository

@HiltViewModel
class WelcomeViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: ContentSourcesRepository,
    private val settings: AppSettings,
) : BaseViewModel() {

    private val _currentPage = MutableStateFlow((savedStateHandle[KEY_CURRENT_PAGE] ?: 0).coerceIn(0, LAST_PAGE))
    val currentPage = _currentPage.asStateFlow()

    private val _spacesEnabled = MutableStateFlow(settings.isEntitySpaceEnabled)
    val spacesEnabled = _spacesEnabled.asStateFlow()
    private val _interfaceStyle = MutableStateFlow(settings.interfaceStyle)
    val interfaceStyle = _interfaceStyle.asStateFlow()
    private val _listToDetailsTransition = MutableStateFlow(settings.listToDetailsTransition)
    val listToDetailsTransition = _listToDetailsTransition.asStateFlow()
    private val _panoramaAnimationEnabled = MutableStateFlow(settings.isPanoramaCoverAnimationEnabled)
    val panoramaAnimationEnabled = _panoramaAnimationEnabled.asStateFlow()
    private val _spaceSwitcherPosition = MutableStateFlow(settings.spaceSwitcherPosition)
    val spaceSwitcherPosition = _spaceSwitcherPosition.asStateFlow()

    init {
        settings.hasSeenPluginWelcome = true
        launchJob(Dispatchers.Default) {
            repository.clearNewSourcesBadge()
        }
    }

    fun setCurrentPage(page: Int) {
        val normalized = page.coerceIn(0, LAST_PAGE)
        _currentPage.value = normalized
        savedStateHandle[KEY_CURRENT_PAGE] = normalized
    }

    fun setSpacesEnabled(enabled: Boolean) {
        _spacesEnabled.value = enabled
        settings.isEntitySpaceEnabled = enabled
        settings.isSpaceSwitcherEnabled = enabled
    }

    fun setInterfaceStyle(value: InterfaceStyle) {
        _interfaceStyle.value = value
        settings.interfaceStyle = value
    }

    fun setListToDetailsTransition(value: ListToDetailsTransition) {
        _listToDetailsTransition.value = value
        settings.listToDetailsTransition = value
    }

    fun setPanoramaAnimationEnabled(enabled: Boolean) {
        _panoramaAnimationEnabled.value = enabled
        settings.isPanoramaCoverAnimationEnabled = enabled
    }

    fun setSpaceSwitcherPosition(position: SpaceSwitcherPosition) {
        _spaceSwitcherPosition.value = position
        settings.spaceSwitcherPosition = position
    }

    private companion object {
        const val KEY_CURRENT_PAGE = "welcome.current_page"
        const val LAST_PAGE = 3
    }
}
