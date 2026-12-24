package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import org.skepsun.kototoro.core.ui.buttons.IconButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.CompactTopBarItemSpacing
import org.skepsun.kototoro.core.ui.compose.CompactTopBarPillShape
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuText
import org.skepsun.kototoro.main.ui.compose.GlassDropdownMenu
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExploreSelectionTopBar(
    selectedCount: Int,
    isSingleSelection: Boolean,
    canPin: Boolean,
    canUnpin: Boolean,
    canDisable: Boolean,
    canDelete: Boolean,
    markEmptyTitleRes: Int,
    onClearSelection: () -> Unit,
    onSettings: () -> Unit,
    onDisable: () -> Unit,
    onDelete: () -> Unit,
    onShortcut: () -> Unit,
    onPin: () -> Unit,
    onUnpin: () -> Unit,
    onToggleEmptyAvailability: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalInterfaceStyleTokens.current
    val topBarControlHeight = tokens.topBarButtonSize
    val topBarIconSize = tokens.topBarIconSize
    val statusBarPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues()
    // The overflow menu only contains single-source actions (settings/shortcut) and
    // delete, so the "more" pill is only shown when at least one such action exists.
    val hasOverflowActions = isSingleSelection || canDelete

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = statusBarPadding.calculateTopPadding())
            .height(tokens.mainTopBarHeight)
            .padding(horizontal = CompactTopBarHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(CompactTopBarItemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: independent close button container.
        TopBarControlSurface {
            IconButton(
                onClick = onClearSelection,
                modifier = Modifier.size(topBarControlHeight).tvIconButtonRing(),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.close),
                    modifier = Modifier.size(topBarIconSize),
                )
            }
        }
        Text(
            // The bare count: the capped title width truncated "已选择 N" before the number.
            text = selectedCount.toString(),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Mirrors the main top bar's title: capped width + ellipsis, followed by a
            // weight spacer so the right action pill is always flush to the end.
            modifier = Modifier
                .widthIn(max = 96.dp)
                .padding(start = 2.dp, end = 4.dp),
        )
        Spacer(modifier = Modifier.weight(1f))

        // Right: operation buttons combination container (a pill capsule like the
        // main top bar's action group). Primary actions stay inline; rarer
        // single-source actions (settings/shortcut) and destructive delete live in
        // the overflow menu so the inline row never overflows on narrow screens.
        TopBarControlSurface(
            pressFeedbackEnabled = false,
        ) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides topBarControlHeight) {
                Row(
                    modifier = Modifier
                        .widthIn(min = topBarControlHeight)
                        .height(topBarControlHeight)
                        .padding(start = 2.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (canPin) {
                        IconButton(
                            onClick = onPin,
                            modifier = Modifier.size(topBarControlHeight).tvIconButtonRing(),
                        ) {
                            Icon(
                                painterResource(id = R.drawable.ic_pin),
                                contentDescription = stringResource(R.string.pin),
                                modifier = Modifier.size(topBarIconSize),
                            )
                        }
                    }
                    if (canUnpin) {
                        IconButton(
                            onClick = onUnpin,
                            modifier = Modifier.size(topBarControlHeight).tvIconButtonRing(),
                        ) {
                            Icon(
                                painterResource(id = R.drawable.ic_unpin),
                                contentDescription = stringResource(R.string.unpin),
                                modifier = Modifier.size(topBarIconSize),
                            )
                        }
                    }
                    if (canDisable) {
                        IconButton(
                            onClick = onDisable,
                            modifier = Modifier.size(topBarControlHeight).tvIconButtonRing(),
                        ) {
                            Icon(
                                painterResource(id = R.drawable.ic_eye_off),
                                contentDescription = stringResource(R.string.disable),
                                modifier = Modifier.size(topBarIconSize),
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleEmptyAvailability,
                        modifier = Modifier.size(topBarControlHeight).tvIconButtonRing(),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_source_empty),
                            contentDescription = stringResource(markEmptyTitleRes),
                            modifier = Modifier.size(topBarIconSize),
                        )
                    }

                    // Overflow menu - single-source actions + delete. Only present when
                    // it actually has at least one entry.
                    if (hasOverflowActions) {
                        var overflowAnchorBounds by remember { mutableStateOf(Rect.Zero) }
                        var showOverflowMenu by remember { mutableStateOf(false) }
                        // Root-overlay menu on TV: give the closing menu a target to hand the ring
                        // back to, otherwise the focus ends up on the navigation rail.
                        val overflowAnchorFocus = remember { FocusRequester() }
                        Box(
                            modifier = Modifier.onGloballyPositioned { overflowAnchorBounds = it.boundsInRoot() },
                        ) {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier
                                .focusRequester(overflowAnchorFocus)
                                .size(topBarControlHeight).tvIconButtonRing(),
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.more),
                                modifier = Modifier.size(topBarIconSize),
                            )
                        }
                        GlassDropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            offset = DpOffset(x = 0.dp, y = 4.dp),
                            alignToAnchorEnd = true,
                            useRootOverlay = LocalInterfaceStyle.current == InterfaceStyle.IOS,
                            anchorTapThrough = true,
                            anchorBounds = overflowAnchorBounds,
                            anchorFocusRequester = overflowAnchorFocus,
                            shape = CompactTopBarPillShape,
                            style = GlassDefaults.subtleStyle(),
                        ) {
                            if (isSingleSelection) {
                                CompactDropdownMenuItem(
                                    text = {
                                        CompactDropdownMenuText(text = stringResource(R.string.settings))
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onSettings()
                                    },
                                )
                                CompactDropdownMenuItem(
                                    text = {
                                        CompactDropdownMenuText(text = stringResource(R.string.create_shortcut))
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onShortcut()
                                    },
                                )
                            }
                            if (canDelete) {
                                CompactDropdownMenuItem(
                                    text = {
                                        CompactDropdownMenuText(text = stringResource(R.string.delete))
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onDelete()
                                    },
                                )
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}
