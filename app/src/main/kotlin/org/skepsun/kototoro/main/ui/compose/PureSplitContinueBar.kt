package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.continuebar.buildContinueReadingSubtitle
import org.skepsun.kototoro.core.ui.continuebar.formatContinueReadingProgress
import org.skepsun.kototoro.core.ui.theme.buildCoverTintedGradientColors
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.compose.rememberCoverDominantColor
import org.skepsun.kototoro.history.data.ResumeHistoryMetadata
import org.skepsun.kototoro.history.domain.historyChapterLabel
import org.skepsun.kototoro.parsers.model.Content

@Immutable
internal data class PureSplitContinueBarData(
    val content: Content,
    val coverModel: Any?,
    val onContinueClick: () -> Unit,
    val onOpenDetailsClick: () -> Unit,
)

/**
 * Cover-tinted MD3E 1.5 floating Continue Reading bar for Kototoro Pure.
 *
 * Displays the last-read manga's cover thumbnail, title, chapter/progress subtitle, and an
 * asymmetric MD3E [SplitButtonLayout] (`▶ Continue` primary action + `▾` trailing button opening
 * work details & chapters). When [AppSettings.isPureCoverAdaptiveTintEnabled] is enabled, tints
 * the card with an HCT WCAG-AA clamped gradient extracted from the cover (zero backdrop blur).
 * Collapses/hides cleanly on downward scroll and reappears on scroll up.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PureSplitContinueBar(
    data: PureSplitContinueBarData,
    appSettings: AppSettings,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val historyRepository = remember(context.applicationContext) {
        EntryPointAccessors
            .fromApplication<IosContinueBarEntryPoint>(context.applicationContext)
            .historyRepository
    }
    val rawMetadata by produceState<ResumeHistoryMetadata?>(
        initialValue = null,
        key1 = data.content.id,
        key2 = historyRepository,
    ) {
        historyRepository.observeResumeMetadata(data.content.id).collect { value = it }
    }
    val resumeMetadata = rawMetadata?.takeIf { it.contentId == data.content.id }
    val coverAdaptiveTintEnabled by appSettings.observeAsState(
        AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT,
    ) { isPureCoverAdaptiveTintEnabled }

    val isDark = MaterialTheme.colorScheme.isDarkTheme()
    val actionLabel = stringResource(R.string.continue_reading)
    val belowOnePercentLabel = stringResource(R.string.details_progress_below_one_percent)
    val chapterLabel = remember(resumeMetadata, context) {
        resumeMetadata?.let { meta ->
            historyChapterLabel(
                title = meta.chapterTitle,
                number = meta.chapterNumber,
                volume = meta.chapterVolume,
            ) { volume, number ->
                if (volume != null) {
                    context.getString(R.string.chapter_volume_number, volume.toString(), number)
                } else {
                    context.getString(R.string.chapter_number, number)
                }
            }
        }
    }
    val progressLabel = remember(resumeMetadata?.progressPercent, belowOnePercentLabel) {
        formatContinueReadingProgress(
            percent = resumeMetadata?.progressPercent,
            belowOnePercentLabel = belowOnePercentLabel,
        )
    }
    val subtitle = remember(actionLabel, chapterLabel, progressLabel) {
        buildContinueReadingSubtitle(
            actionLabel = actionLabel,
            chapterLabel = chapterLabel,
            progressLabel = progressLabel,
        )
    }
    val titleText = data.content.title.ifBlank { stringResource(R.string.untitled_content) }

    val coverUrl = remember(data.content.coverUrl, data.content.largeCoverUrl) {
        data.content.coverUrl?.takeIfUsableImageUri()
            ?: data.content.largeCoverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (coverAdaptiveTintEnabled) {
        rememberCoverDominantColor(
            content = data.content,
            coverUrl = coverUrl,
        )
    } else {
        null
    }
    val primaryColor = MaterialTheme.colorScheme.primary
    val gradientBrush = remember(coverAdaptiveTintEnabled, dominantColor, primaryColor, isDark) {
        if (coverAdaptiveTintEnabled) {
            val (topColor, bottomColor) = buildCoverTintedGradientColors(
                coverColor = dominantColor,
                fallbackPrimary = primaryColor,
                darkTheme = isDark,
            )
            Brush.verticalGradient(listOf(topColor, bottomColor))
        } else {
            null
        }
    }

    val cardShape = RoundedCornerShape(22.dp)
    val coverPainter = data.coverModel?.let { rememberAsyncImagePainter(it) }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            shape = cardShape,
            color = if (gradientBrush != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = if (gradientBrush != null) 0.dp else 4.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (gradientBrush != null) {
                            Modifier.background(gradientBrush, cardShape)
                        } else {
                            Modifier
                        },
                    )
                    .clickable(onClick = data.onOpenDetailsClick)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverPainter != null) {
                        Image(
                            painter = coverPainter,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle.fullText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val splitHeight = SplitButtonDefaults.SmallContainerHeight
                val buttonColors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
                SplitButtonLayout(
                    leadingButton = {
                        SplitButtonDefaults.LeadingButton(
                            onClick = data.onContinueClick,
                            modifier = Modifier.height(splitHeight),
                            shapes = SplitButtonDefaults.leadingButtonShapesFor(splitHeight),
                            colors = buttonColors,
                            contentPadding = PaddingValues(start = 12.dp, end = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.pure_continue_action),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    },
                    trailingButton = {
                        SplitButtonDefaults.TrailingButton(
                            onClick = data.onOpenDetailsClick,
                            modifier = Modifier.height(splitHeight),
                            shapes = SplitButtonDefaults.trailingButtonShapesFor(splitHeight),
                            colors = buttonColors,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.pure_continue_more_options),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}
