package org.skepsun.kototoro.details.ui.compose


import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.res.stringResource

import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.DialogActionButton
import org.skepsun.kototoro.core.ui.compose.DialogChoiceOption
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.details.ui.model.HistoryInfo
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.main.ui.compose.GlassDropdownMenu
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem

internal fun calculateDetailsScrollProgress(
    scrollValue: Int,
    landscapeScrollValue: Int,
    toolbarBottomPx: Float,
    infoCardTopPx: Float,
    initialInfoCardTopPx: Float,
    toolbarGapPx: Float,
    isWideAdaptiveLayout: Boolean,
    disableInWideLayout: Boolean,
): Float {
    if (disableInWideLayout && isWideAdaptiveLayout) {
        return 0f
    }
    val targetTop = toolbarBottomPx + toolbarGapPx
    return if (toolbarBottomPx.isFinite() && infoCardTopPx.isFinite() && initialInfoCardTopPx.isFinite()) {
        val travelDistance = (initialInfoCardTopPx - targetTop).coerceAtLeast(1f)
        ((initialInfoCardTopPx - infoCardTopPx) / travelDistance).coerceIn(0f, 1f)
    } else {
        val fallbackScroll = if (isWideAdaptiveLayout) landscapeScrollValue else scrollValue
        (fallbackScroll / 360f).coerceIn(0f, 1f)
    }
}

internal fun easedOpacityProgress(progress: Float): Float {
    val clamped = progress.coerceIn(0f, 1f)
    return clamped * clamped * (3f - 2f * clamped)
}

@Composable
internal fun resolveReadActionLabel(
    contentType: ContentType?,
    historyInfo: HistoryInfo,
    isLoading: Boolean,
): String {
    val isChaptersLoading = isLoading && (historyInfo.totalChapters <= 0 || historyInfo.isChapterMissing)
    val defaultReadRes = when (contentType) {
        ContentType.VIDEO, ContentType.HENTAI_VIDEO -> R.string.play
        else -> R.string.read
    }
    val continueRes = when (contentType) {
        ContentType.VIDEO, ContentType.HENTAI_VIDEO -> R.string._continue_play
        else -> R.string._continue
    }
    val label = stringResource(
        when {
            isChaptersLoading -> R.string.loading_
            historyInfo.isIncognitoMode -> R.string.incognito
            historyInfo.canContinue -> continueRes
            else -> defaultReadRes
        },
    )
    // The details page no longer draws a progress bar; the continue button carries how far the reader got.
    val percent = (historyInfo.percent * 100f).roundToInt()
    return if (!isChaptersLoading && historyInfo.canContinue && percent in 1..99) "$label \u00B7 $percent%" else label
}

@Composable
internal fun DetailsOverflowMenu(
    contentTitle: String?,
    showTranslateAction: Boolean,
    hasTranslationCache: Boolean,
    isShowingTranslation: Boolean,
    isTranslating: Boolean,
    hasMetadataBrowserTarget: Boolean,
    hasLocalBrowserTarget: Boolean,
    localBrowserTitleRes: Int,
    hasOnlineVariant: Boolean,
    isReadingRecordAvailable: Boolean,
    isDeleteLocalAvailable: Boolean,
    isEditOverrideAvailable: Boolean,
    onChooseCover: (() -> Unit)?,
    isShortcutSupported: Boolean,
    isNsfw: Boolean,
    novelAutoDownloadEnabled: Boolean = false,
    onToggleNovelAutoDownload: (() -> Unit)? = null,
    onDeleteLocalRequest: () -> Unit,
    onActionClick: (DetailsAction) -> Unit,
) {
    val interfaceStyleTokens = LocalInterfaceStyleTokens.current
    var expanded by remember { mutableStateOf(false) }
    var menuAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    val menuAnchorFocus = remember { FocusRequester() }

    Box(
        modifier = Modifier.onGloballyPositioned { menuAnchorBounds = it.boundsInRoot() },
    ) {
        DetailsChromeButton(
            onClick = { expanded = true },
            modifier = Modifier
                .focusRequester(menuAnchorFocus)
                .size(interfaceStyleTokens.topBarButtonSize),
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more),
                modifier = Modifier.size(interfaceStyleTokens.topBarIconSize),
            )
        }
        GlassDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            style = GlassDefaults.subtleStyle(),
            useRootOverlay = LocalInterfaceStyle.current == InterfaceStyle.IOS,
            anchorBounds = if (expanded) menuAnchorBounds else null,
            // The ⋮ draws its menu in the root overlay, which has no focus restore of
            // its own: hand the ring back here once the menu is gone.
            anchorFocusRequester = menuAnchorFocus,
        ) {
            if (!EditionProfile.isPure && showTranslateAction) {
                CompactDropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (hasTranslationCache && isShowingTranslation) {
                                    R.string.details_show_original
                                } else if (hasTranslationCache) {
                                    R.string.details_show_translation
                                } else {
                                    R.string.details_translate_title_and_description_hint
                                },
                            ),
                        )
                    },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_translate)
                    },
                    enabled = !isTranslating,
                    onClick = {
                        expanded = false
                        onActionClick(
                            if (hasTranslationCache) {
                                DetailsAction.ToggleTranslation
                            } else {
                                DetailsAction.Translate
                            },
                        )
                    },
                )
            }
            if (onToggleNovelAutoDownload != null) {
                CompactDropdownMenuItem(
                    text = {
                        val label = if (novelAutoDownloadEnabled) R.string.novel_auto_download_disable
                        else R.string.novel_auto_download_enable
                        Text(stringResource(label))
                    },
                    leadingIcon = { DetailsMenuIcon(R.drawable.ic_download) },
                    onClick = {
                        expanded = false
                        onToggleNovelAutoDownload()
                    },
                )
            }
            if (isReadingRecordAvailable) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.reading_record)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_history)
                    },
                    onClick = {
                        expanded = false
                        onActionClick(DetailsAction.OpenReadingRecord)
                    },
                )
            }
            CompactDropdownMenuItem(
                text = { Text(stringResource(if (isNsfw) R.string.mark_as_safe else R.string.mark_as_nsfw)) },
                leadingIcon = {
                    DetailsMenuIcon(R.drawable.ic_nsfw)
                },
                onClick = {
                    expanded = false
                    onActionClick(DetailsAction.ToggleSafe)
                },
            )
            if (isDeleteLocalAvailable) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.delete)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_delete)
                    },
                    onClick = {
                        expanded = false
                        if (contentTitle != null) {
                            onDeleteLocalRequest()
                        }
                    },
                )
            }
            if (onChooseCover != null) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.change_cover)) },
                    leadingIcon = { DetailsMenuIcon(R.drawable.ic_edit) },
                    onClick = {
                        expanded = false
                        onChooseCover()
                    },
                )
            }
            if (isEditOverrideAvailable) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.edit)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_edit)
                    },
                    onClick = {
                        expanded = false
                        onActionClick(DetailsAction.EditOverride)
                    },
                )
            }
            if (isShortcutSupported) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.create_shortcut)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_shortcut)
                    },
                    onClick = {
                        expanded = false
                        onActionClick(DetailsAction.CreateShortcut)
                    },
                )
            }
            CompactDropdownMenuItem(
                text = { Text(stringResource(R.string.find_similar)) },
                leadingIcon = {
                    DetailsMenuIcon(R.drawable.ic_search)
                },
                onClick = {
                    expanded = false
                    onActionClick(DetailsAction.FindSimilar)
                },
            )
            if (hasOnlineVariant) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.online_variant)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_cloud_download)
                    },
                    onClick = {
                        expanded = false
                        onActionClick(DetailsAction.OpenOnlineVariant)
                    },
                )
            }
            if (hasMetadataBrowserTarget) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(R.string.open_metadata_in_browser)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_open_external)
                    },
                    onClick = {
                        expanded = false
                        onActionClick(DetailsAction.OpenMetadataInBrowser)
                    },
                )
            }
            if (hasLocalBrowserTarget) {
                CompactDropdownMenuItem(
                    text = { Text(stringResource(localBrowserTitleRes)) },
                    leadingIcon = {
                        DetailsMenuIcon(R.drawable.ic_open_external)
                    },
                    onClick = {
                        expanded = false
                        onActionClick(DetailsAction.OpenLocalSourceInBrowser)
                    },
                )
            }
        }
    }
}

@Composable
internal fun DeleteLocalDialog(
    title: String,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.delete_manga)) },
        text = { Text(stringResource(R.string.text_delete_local_manga, title)) },
        confirmButton = {
            DialogActionButton(label = stringResource(R.string.delete), onClick = onConfirm)
        },
        dismissButton = {
            DialogActionButton(
                label = stringResource(android.R.string.cancel),
                onClick = onDismissRequest,
            )
        },
    )
}

@Composable
internal fun SearchTargetDialog(
    iconRes: Int,
    title: String,
    sourceTitle: String,
    onDismissRequest: () -> Unit,
    onSearchOnSource: () -> Unit,
    onSearchEverywhere: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = {
            Icon(
                painter = rememberSafePainter(iconRes),
                contentDescription = null,
            )
        },
        title = { Text(text = title) },
        text = {
            Column {
                DialogChoiceOption(
                    label = stringResource(R.string.search_on_s, sourceTitle),
                    onClick = onSearchOnSource,
                )
                DialogChoiceOption(
                    label = stringResource(R.string.search_everywhere),
                    onClick = onSearchEverywhere,
                )
            }
        },
        dismissButton = {
            DialogActionButton(label = stringResource(R.string.close), onClick = onDismissRequest)
        },
        confirmButton = {},
    )
}

@Composable
internal fun ShareOptionsDialog(
    title: String,
    sourceTitle: String,
    onDismissRequest: () -> Unit,
    onShareAppLink: () -> Unit,
    onShareSourceLink: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = {
            Icon(
                imageVector = Icons.Default.Share,
                contentDescription = null,
            )
        },
        title = { Text(text = stringResource(R.string.share)) },
        text = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
                DialogChoiceOption(
                    label = stringResource(R.string.link_to_manga_in_app),
                    onClick = onShareAppLink,
                )
                DialogChoiceOption(
                    label = stringResource(R.string.link_to_manga_on_s, sourceTitle),
                    onClick = onShareSourceLink,
                )
            }
        },
        dismissButton = {
            DialogActionButton(
                label = stringResource(android.R.string.cancel),
                onClick = onDismissRequest,
            )
        },
        confirmButton = {},
    )
}


internal data class PendingAuthorSearch(
    val author: String,
    val source: ContentSource,
)

internal fun resolveAvailableDetailsTabIds(
    contentType: ContentType?,
    settings: AppSettings,
): List<Int> = buildList {
    add(DETAILS_TAB_CHAPTERS)
    val isNovel = contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL
    val isVideo = contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO
    if (settings.isPagesTabEnabled && !isNovel && !isVideo) {
        add(DETAILS_TAB_PAGES)
    }
    add(DETAILS_TAB_BOOKMARKS)
}

internal fun resolveDetailsTabSelection(
    requestedTabId: Int,
    availableTabs: List<Int>,
): Int {
    return if (requestedTabId in availableTabs) {
        requestedTabId
    } else {
        when {
            requestedTabId > DETAILS_TAB_CHAPTERS -> {
                availableTabs.getOrElse((requestedTabId - 1).coerceAtLeast(0)) { availableTabs.first() }
            }
            else -> availableTabs.first()
        }
    }
}

