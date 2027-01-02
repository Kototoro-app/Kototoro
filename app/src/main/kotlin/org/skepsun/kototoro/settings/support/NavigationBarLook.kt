package org.skepsun.kototoro.settings.support

import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.NavIndicatorStyle

enum class NavigationBarStyle(@StringRes val titleRes: Int) {
    FLOATING_FULL_WIDTH(R.string.nav_bar_style_floating_full_width),
    FLOATING_CENTERED(R.string.nav_bar_style_floating_centered),
    FLOATING_LABEL_RIGHT(R.string.nav_bar_style_floating_label_right),
    DOCKED(R.string.nav_bar_style_docked),

    /** Full width with the label on the right: still works, and is offered only to those who have it. */
    CUSTOM(R.string.custom),
}

enum class NavigationBarText(@StringRes val titleRes: Int) {
    ALL(R.string.nav_bar_text_all),
    CURRENT(R.string.nav_bar_text_current),
    NONE(R.string.nav_bar_text_none),
}

/**
 * The five stored settings behind two answers: which bottom bar there is and which of its items are named. Which
 * settings count depends on the bar, so a new answer changes as few of them as it can.
 */
data class NavigationBarLook(
    val isFloating: Boolean,
    val isFullWidth: Boolean,
    val indicatorStyle: NavIndicatorStyle,
    val isLabelsVisible: Boolean,
    val isLabelsAlwaysVisible: Boolean,
) {

    private val isLabelRight: Boolean
        get() = isFloating && indicatorStyle == NavIndicatorStyle.LABELS_RIGHT

    val style: NavigationBarStyle
        get() = when {
            !isFloating -> NavigationBarStyle.DOCKED
            isLabelRight && isFullWidth -> NavigationBarStyle.CUSTOM
            isLabelRight -> NavigationBarStyle.FLOATING_LABEL_RIGHT
            isFullWidth -> NavigationBarStyle.FLOATING_FULL_WIDTH
            else -> NavigationBarStyle.FLOATING_CENTERED
        }

    val text: NavigationBarText
        get() = when {
            // The docked bar always names the current item.
            !isFloating -> if (isLabelsVisible) NavigationBarText.ALL else NavigationBarText.CURRENT
            !isLabelsVisible -> NavigationBarText.NONE
            // A label beside its icon only fits the current item.
            isLabelRight || !isLabelsAlwaysVisible -> NavigationBarText.CURRENT
            else -> NavigationBarText.ALL
        }

    val styles: List<NavigationBarStyle>
        get() = NavigationBarStyle.entries.filter { it != NavigationBarStyle.CUSTOM || it == style }

    val texts: List<NavigationBarText>
        get() = NavigationBarText.entries.filter {
            when (it) {
                NavigationBarText.ALL -> !isLabelRight
                NavigationBarText.CURRENT -> true
                NavigationBarText.NONE -> isFloating
            }
        }

    /** The same text goes with the new bar where it can: the docked and the floating bar read its settings differently. */
    fun withStyle(style: NavigationBarStyle): NavigationBarLook = when (style) {
        this.style, NavigationBarStyle.CUSTOM -> this
        NavigationBarStyle.DOCKED -> copy(isFloating = false, isLabelsVisible = text == NavigationBarText.ALL)
        else -> copy(
            isFloating = true,
            isFullWidth = style == NavigationBarStyle.FLOATING_FULL_WIDTH,
            indicatorStyle = if (style == NavigationBarStyle.FLOATING_LABEL_RIGHT) {
                NavIndicatorStyle.LABELS_RIGHT
            } else {
                NavIndicatorStyle.LABELS_BELOW
            },
        ).let { if (isFloating) it else it.withText(text, isAlwaysKnown = true) }
    }

    fun withText(text: NavigationBarText): NavigationBarLook = withText(text, isAlwaysKnown = !isLabelRight)

    private fun withText(text: NavigationBarText, isAlwaysKnown: Boolean) = when {
        !isFloating -> copy(isLabelsVisible = text == NavigationBarText.ALL)
        text == NavigationBarText.NONE -> copy(isLabelsVisible = false)
        else -> copy(
            isLabelsVisible = true,
            isLabelsAlwaysVisible = if (isAlwaysKnown) text == NavigationBarText.ALL else isLabelsAlwaysVisible,
        )
    }

    /** Writes only what differs from what is stored. */
    fun saveTo(settings: AppSettings) {
        if (settings.isNavFloating != isFloating) settings.isNavFloating = isFloating
        if (settings.isNavFullWidth != isFullWidth) settings.isNavFullWidth = isFullWidth
        if (settings.navIndicatorStyle != indicatorStyle) settings.navIndicatorStyle = indicatorStyle
        if (settings.isNavLabelsVisible != isLabelsVisible) settings.isNavLabelsVisible = isLabelsVisible
        if (settings.isNavLabelsAlwaysVisible != isLabelsAlwaysVisible) {
            settings.isNavLabelsAlwaysVisible = isLabelsAlwaysVisible
        }
    }
}
