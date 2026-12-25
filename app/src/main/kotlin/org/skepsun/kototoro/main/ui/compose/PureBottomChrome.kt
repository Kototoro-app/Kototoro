package org.skepsun.kototoro.main.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dokar.sonner.Toaster
import com.dokar.sonner.ToasterState
import kotlinx.coroutines.flow.StateFlow
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.NavItem
import org.skepsun.kototoro.core.prefs.pureMainNavItems
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.ui.widgets.BadgeInfo
import org.skepsun.kototoro.core.ui.widgets.BottomNavState
import org.skepsun.kototoro.core.ui.widgets.premiumIconResId

/**
 * Resolves a concrete, Compose-safe vector drawable for a Pure navigation destination.
 *
 * [NavItem.icon] points to XML `<selector>` / `<animated-selector>` drawables intended for
 * Android View menus, which Compose's `painterResource(...)` rejects at runtime.
 */
@DrawableRes
internal fun pureNavItemIconRes(item: NavItem, selected: Boolean): Int =
    premiumIconResId(item.id, selected)

/**
 * Exposes the Pure shell's [ToasterState] so Pure screens and actions can emit swipe-to-dismiss
 * toasts positioned clear of the floating bottom bar and SplitButton continue bar.
 */
val LocalPureToaster = staticCompositionLocalOf<ToasterState?> { null }

/**
 * Swipe-to-dismiss Compose Sonner host rendered inside Pure's shell overlay, kept clear of the
 * floating bottom pill and continue reading bar. Zero backdrop blur.
 */
@Composable
fun PureToasterHost(
    toasterState: ToasterState,
    bottomClearance: Dp,
    modifier: Modifier = Modifier,
) {
    Toaster(
        state = toasterState,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = bottomClearance),
        alignment = Alignment.BottomCenter,
        darkTheme = MaterialTheme.colorScheme.isDarkTheme(),
    )
}

/**
 * MD3E 1.5 elevated tonal floating 4-tab pill bar (`浏览 / 作品库 / 记录 / 设置`) paired with a
 * detached circular high-contrast Search FAB. Zero backdrop blur — uses pure HCT tonal elevation
 * (`surfaceContainerHigh`, `secondaryContainer`, `primary`) for smooth 120Hz rendering.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PureFloatingBottomBar(
    state: StateFlow<BottomNavState>,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    onSearchClick: () -> Unit,
    onSearchAnchorBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    onNavBarHeightMeasured: ((Int) -> Unit)? = null,
    continueBarContent: (@Composable () -> Unit)? = null,
) {
    val navState by state.collectAsStateWithLifecycle()
    val items = remember(navState.items) {
        val visible = navState.items.filter { navState.itemVisibility[it.id] != false }
        if (visible.isNotEmpty()) visible else pureMainNavItems
    }
    val bottomInset = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = bottomInset + 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (continueBarContent != null) {
            continueBarContent()
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .then(
                    if (onNavBarHeightMeasured != null) {
                        Modifier.onGloballyPositioned { coords ->
                            onNavBarHeightMeasured(coords.size.height)
                        }
                    } else {
                        Modifier
                    },
                ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 3.dp,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEach { item ->
                        val isSelected = navState.selectedItemId == item.id
                        val badge = navState.badges[item.id]
                        PureFloatingNavTab(
                            label = stringResource(item.title),
                            iconRes = pureNavItemIconRes(item, isSelected),
                            selected = isSelected,
                            badge = badge,
                            onClick = {
                                if (isSelected) {
                                    onItemReselected(item.id)
                                } else {
                                    onItemSelected(item.id)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            FloatingActionButton(
                onClick = onSearchClick,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 6.dp,
                    pressedElevation = 8.dp,
                ),
                modifier = Modifier
                    .size(58.dp)
                    .onGloballyPositioned { coords ->
                        onSearchAnchorBoundsChanged(coords.boundsInRoot())
                    },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.pure_search_fab_description),
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun PureFloatingNavTab(
    label: String,
    iconRes: Int,
    selected: Boolean,
    badge: BadgeInfo?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pure_nav_pill_color",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pure_nav_content_color",
    )
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .background(pillColor, CircleShape)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val showBadge = badge != null && badge.isVisible && badge.number > 0
        BadgedBox(
            badge = {
                if (showBadge) {
                    val count = badge!!.number
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            text = if (count > 99) "99+" else count.toString(),
                            maxLines = 1,
                        )
                    }
                }
            },
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Wide-screen / tablet Navigation Rail mapping the same 4 Pure tabs (`浏览 / 作品库 / 记录 / 设置`)
 * alongside the detached circular Search FAB and optional Resume reading button. Zero backdrop blur.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PureNavigationRail(
    state: StateFlow<BottomNavState>,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    onSearchClick: () -> Unit,
    onSearchAnchorBoundsChanged: (Rect) -> Unit,
    isResumeEnabled: Boolean,
    onResumeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navState by state.collectAsStateWithLifecycle()
    val items = remember(navState.items) {
        val visible = navState.items.filter { navState.itemVisibility[it.id] != false }
        if (visible.isNotEmpty()) visible else pureMainNavItems
    }
    val statusTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()

    NavigationRail(
        modifier = modifier
            .fillMaxHeight()
            .padding(top = statusTop, bottom = navBottom),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        header = {
            FloatingActionButton(
                onClick = onSearchClick,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                modifier = Modifier
                    .padding(top = 8.dp, bottom = 12.dp)
                    .size(52.dp)
                    .onGloballyPositioned { coords ->
                        onSearchAnchorBoundsChanged(coords.boundsInRoot())
                    },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.pure_search_fab_description),
                )
            }
        },
    ) {
        Spacer(modifier = Modifier.weight(1f))
        items.forEach { item ->
            val isSelected = navState.selectedItemId == item.id
            val badge = navState.badges[item.id]
            val showBadge = badge != null && badge.isVisible && badge.number > 0
            NavigationRailItem(
                selected = isSelected,
                onClick = {
                    if (isSelected) onItemReselected(item.id) else onItemSelected(item.id)
                },
                icon = {
                    BadgedBox(
                        badge = {
                            if (showBadge) {
                                val count = badge!!.number
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ) {
                                    Text(if (count > 99) "99+" else count.toString())
                                }
                            }
                        },
                    ) {
                        Icon(
                            painter = painterResource(pureNavItemIconRes(item, isSelected)),
                            contentDescription = stringResource(item.title),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                label = {
                    Text(
                        text = stringResource(item.title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (isResumeEnabled) {
            SmallFloatingActionButton(
                onClick = onResumeClick,
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.continue_reading),
                )
            }
        }
    }
}
