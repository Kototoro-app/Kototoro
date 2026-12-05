package org.skepsun.kototoro.core.ui.extensions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable

/** The same counted source/repository/package tabs on Android and desktop. Labels come from the host catalog. */
data class ExtensionManagementTab(val label: String, val count: Int, val badgeCount: Int = 0)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtensionManagementTabs(
    tabs: List<ExtensionManagementTab>,
    selectedTab: Int,
    onTabClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    isIosStyle: Boolean = false,
    /**
     * Lays the tabs out in a [FlowRow] of separate capsules instead of one scrollable strip. A desktop host whose
     * pane width follows the window asks for this: every tab stays visible and the strip ends on the pane's content
     * edge, instead of clipping the trailing label inside the capsule. Phones keep the scrolling strip.
     */
    wrap: Boolean = false,
) {
    val scrollState = rememberScrollState()
    val bringIntoViewRequesters = remember(tabs.size) {
        List(tabs.size) { BringIntoViewRequester() }
    }
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val tabFocusRequesters = remember(tabs.size) { List(tabs.size) { FocusRequester() } }

    LaunchedEffect(selectedTab) {
        bringIntoViewRequesters.getOrNull(selectedTab)?.bringIntoView()
    }

    val stripColor = if (isIosStyle) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
    }
    val stripBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
    )

    if (wrap) {
        // One capsule per tab: the empty (unselected) tab needs the strip's own surface behind it, since there is no
        // shared capsule to draw it.
        FlowRow(
            modifier = modifier.testTag("extensions-tabs"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab ->
                Surface(
                    modifier = Modifier.height(height),
                    shape = RoundedCornerShape(height / 2),
                    color = stripColor,
                    border = stripBorder,
                ) {
                    ExtensionManagementTabItem(
                        tab = tab,
                        index = index,
                        selected = selectedTab == index,
                        height = height,
                        isTvPresentation = isTvPresentation,
                        onTabClick = onTabClick,
                        tabCount = tabs.size,
                        bringIntoViewRequester = bringIntoViewRequesters.getOrElse(index) { BringIntoViewRequester() },
                        focusRequester = tabFocusRequesters[index],
                        tabFocusRequesters = tabFocusRequesters,
                        modifier = Modifier.padding(3.dp),
                    )
                }
            }
        }
    } else {
        // The strip is a horizontally scrollable row: a host slot narrower than the labels clips the trailing
        // tab instead of pushing the host's trailing actions off screen (device check at 411dp / 1.0x and
        // 1.5x font: the labels clip inside the capsule with a 23px gap to the action capsule).
        Surface(
            modifier = modifier
                .height(height)
                .wrapContentWidth()
                .testTag("extensions-tabs"),
            shape = RoundedCornerShape(height / 2),
            color = stripColor,
            border = stripBorder,
        ) {
            Row(
                modifier = Modifier
                    .padding(3.dp)
                    .horizontalScroll(scrollState),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, tab ->
                    ExtensionManagementTabItem(
                        tab = tab,
                        index = index,
                        selected = selectedTab == index,
                        height = height,
                        isTvPresentation = isTvPresentation,
                        onTabClick = onTabClick,
                        tabCount = tabs.size,
                        bringIntoViewRequester = bringIntoViewRequesters.getOrElse(index) { BringIntoViewRequester() },
                        focusRequester = tabFocusRequesters[index],
                        tabFocusRequesters = tabFocusRequesters,
                    )
                }
            }
        }
    }
}

/** One tab inside the strip; the selected tab is filled and bordered, the others sit on the strip's surface. */
@Composable
private fun ExtensionManagementTabItem(
    tab: ExtensionManagementTab,
    index: Int,
    selected: Boolean,
    height: Dp,
    isTvPresentation: Boolean,
    onTabClick: (Int) -> Unit,
    tabCount: Int,
    bringIntoViewRequester: BringIntoViewRequester,
    focusRequester: FocusRequester,
    tabFocusRequesters: List<FocusRequester>,
    modifier: Modifier = Modifier,
) {
    val activeSurface = MaterialTheme.colorScheme.surface
    val baseBorderColor = MaterialTheme.colorScheme.outlineVariant
    val cornerRadius = (height - 6.dp) / 2
    val tabShape = RoundedCornerShape(cornerRadius)
    val animatedBgColor by animateColorAsState(
        targetValue = if (selected) activeSurface else activeSurface.copy(alpha = 0f),
        animationSpec = tween(durationMillis = 200),
        label = "tabBgColor",
    )
    val animatedTextColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 200),
        label = "tabTextColor",
    )
    val animatedBorderColor by animateColorAsState(
        targetValue = if (selected) baseBorderColor.copy(alpha = 0.35f) else baseBorderColor.copy(alpha = 0f),
        animationSpec = tween(durationMillis = 200),
        label = "tabBorderColor",
    )

    Box(
        modifier = modifier
            .height(height - 6.dp)
            .testTag("extensions-tab:$index")
            .bringIntoViewRequester(bringIntoViewRequester)
            .clip(tabShape)
            .background(animatedBgColor)
            .border(BorderStroke(0.5.dp, animatedBorderColor), tabShape)
            .focusRequester(focusRequester)
            .tvFocusable(shape = tabShape, addFocusTarget = false)
            .onPreviewKeyEvent { event ->
                val delta = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> 0
                }
                val target = index + delta
                if (!isTvPresentation || delta == 0 || target !in 0 until tabCount) {
                    false
                } else {
                    if (event.type == KeyEventType.KeyDown) {
                        onTabClick(target)
                        tabFocusRequesters[target].requestFocus()
                    }
                    true
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onTabClick(index) },
            )
            .semantics {
                this.role = Role.Tab
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = tab.label.let { label ->
                    if (selected) {
                        label
                    } else {
                        label.replace(Regex("\\s*[(\uFF08]\\s*${tab.count}\\s*[)\uFF09]"), "")
                    }
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = animatedTextColor,
                maxLines = 1,
            )
            if (tab.badgeCount > 0) {
                Surface(
                    shape = RoundedCornerShape(percent = 50),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(
                        text = tab.badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 16.dp)
                            .padding(horizontal = 4.dp, vertical = 0.5.dp),
                    )
                }
            }
        }
    }
}
