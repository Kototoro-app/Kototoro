package org.skepsun.kototoro.reader.ui.compose.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.kyant.shapes.RoundedRectangle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.autoCompositingBackdrop
import kotlin.math.roundToInt

enum class ReaderControlDestination {
    NAVIGATION,
    DISPLAY,
    TOOLS,
    TRANSLATION,
    CHAPTERS_PANEL,
}

@Immutable
data class ReaderControlItem(
    val destination: ReaderControlDestination,
    val label: String,
    @DrawableRes val icon: Int,
    val active: Boolean = false,
    val indicator: Boolean = false,
)

@Composable
fun ReaderPrimaryControlBar(
    items: List<ReaderControlItem>,
    onDestinationSelected: (ReaderControlDestination) -> Unit,
    onDestinationLongPressed: (ReaderControlDestination) -> Unit = {},
    transparentContainer: Boolean = false,
    showLabels: Boolean = false,
    modifier: Modifier = Modifier,
) {
    require(items.map { it.destination }.distinct().size == items.size)
    val defaultContentColor = readerControlContentColor()
    var hintDestination by remember { mutableStateOf<ReaderControlDestination?>(null) }
    LaunchedEffect(hintDestination) {
        if (hintDestination != null) {
            delay(1500L)
            hintDestination = null
        }
    }
    Surface(
        shape = RoundedRectangle(26.dp),
        color = if (transparentContainer) {
            androidx.compose.ui.graphics.Color.Transparent
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .width(
                if (showLabels) {
                    (items.size * 96 + (items.size - 1) * 4 + 8).dp
                } else {
                    (items.size * 48 + (items.size - 1) * 4 + 8).dp
                },
            )
            .height(if (showLabels) 64.dp else 48.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(
                horizontal = 4.dp,
                vertical = 0.dp,
            ),
        ) {
            items.forEach { item ->
                NavigationBarItem(
                    modifier = Modifier.width(if (showLabels) 96.dp else 48.dp),
                    selected = item.active,
                    onClick = { onDestinationSelected(item.destination) },
                    icon = {
                        Box {
                            Icon(
                                painterResource(item.icon),
                                contentDescription = item.label,
                                modifier = Modifier.combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onDestinationSelected(item.destination) },
                                    onLongClick = {
                                        hintDestination = item.destination
                                        onDestinationLongPressed(item.destination)
                                    },
                                ),
                            )
                            if (hintDestination == item.destination) {
                                Popup(
                                    alignment = androidx.compose.ui.Alignment.TopCenter,
                                    offset = androidx.compose.ui.unit.IntOffset(0, -56),
                                    properties = PopupProperties(focusable = false),
                                ) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                    ) {
                                        Text(item.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(8.dp))
                                    }
                                }
                            }
                        }
                    },
                    label = if (showLabels) {
                        {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                    } else {
                        null
                    },
                    alwaysShowLabel = showLabels,
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = defaultContentColor.copy(alpha = 0.92f),
                        unselectedTextColor = defaultContentColor.copy(alpha = 0.86f),
                        indicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                )
            }
        }
    }
}

@Composable
fun ReaderControlDock(
    isIosStyle: Boolean,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val dockModifier = modifier
        .then(
            if (expanded) {
                Modifier.fillMaxWidth()
            } else {
                Modifier.wrapContentWidth()
            },
        )
        .animateContentSize(alignment = Alignment.BottomCenter)
    if (isIosStyle) {
        val baseBackdrop = LocalLiquidGlassBackdrop.current
        val dockBackdrop = remember(baseBackdrop) { baseBackdrop?.let(::autoCompositingBackdrop) }
        GlassSurface(
            modifier = dockModifier,
            shape = ReaderControlTokens.DockShape,
            style = GlassDefaults.bottomBarChromeStyle().copy(
                containerAlpha = 0.86f,
                shadowElevation = ReaderControlTokens.ChromeShadowElevation,
            ),
            // Reader bottom docks are compact floating control clusters, not a
            // passive nav bar — pill chrome (hairline + press gloss).
            componentRole = GlassComponentRole.PillControl,
            backdropOverride = dockBackdrop,
        ) {
            ReaderControlDockContent(content)
        }
    } else {
        Surface(
            modifier = dockModifier,
            shape = ReaderControlTokens.DockShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
            shadowElevation = ReaderControlTokens.ChromeShadowElevation,
        ) {
            ReaderControlDockContent(content)
        }
    }
}

@Composable
private fun ReaderControlDockContent(content: @Composable () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.wrapContentWidth().padding(horizontal = 4.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalContentColor provides readerControlContentColor(),
        ) {
            content()
        }
    }
}

@Composable
fun ReaderControlGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(ReaderControlTokens.ItemSpacing),
            modifier = Modifier.padding(ReaderControlTokens.GroupPadding),
        ) {
            content()
        }
    }
}

@Composable
fun ReaderPanelSection(
    embedded: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedRectangle(18.dp),
        color = if (embedded) {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (embedded) {
            BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f),
            )
        } else {
            null
        },
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}
