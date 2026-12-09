package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator

private val CardStartPadding = 14.dp
private val CardEndPadding = 8.dp
private val IndicatorSize = 20.dp
private val ContentGap = 12.dp
private val ButtonMinWidth = 58.dp
private val ButtonHorizontalPadding = 24.dp
private val ProgressBarHeight = 3.dp

/**
 * The state of a running or finished search. The text is stacked and only the short retry button may sit
 * beside it, so long translations wrap instead of being squeezed; the progress bar is drawn inside the bottom
 * edge so that finishing does not move the results.
 */
@Composable
fun SearchStatusCard(
    model: SearchStatusModel,
    onRetryFailed: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    border: BorderStroke? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = border,
    ) {
        Box {
            BoxWithConstraints {
                val density = LocalDensity.current
                val textMeasurer = rememberTextMeasurer()
                val retryLabel = stringResource(R.string.retry)
                val labelStyle = MaterialTheme.typography.labelLarge
                val retryWidth = with(density) {
                    textMeasurer.measure(retryLabel, labelStyle).size.width.toDp()
                }.plus(ButtonHorizontalPadding).coerceAtLeast(ButtonMinWidth)
                val textWidth = maxWidth - CardStartPadding - CardEndPadding - IndicatorSize -
                    ContentGap - ContentGap - retryWidth
                val retryOnOwnRow = model.showRetry &&
                    searchStatusRetryNeedsOwnRow(textWidth.value, density.fontScale)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = CardStartPadding, top = 8.dp, end = CardEndPadding, bottom = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusIndicator(model.indicator)
                        Spacer(Modifier.width(ContentGap))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = statusTitle(model.title),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            model.detail?.let { detail ->
                                Text(
                                    text = statusDetail(detail, MaterialTheme.colorScheme.error),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (model.showRetry && !retryOnOwnRow) {
                            Spacer(Modifier.width(ContentGap))
                            RetryFailedButton(onRetryFailed)
                        }
                    }
                    if (retryOnOwnRow) {
                        RetryFailedButton(onRetryFailed, Modifier.align(Alignment.End))
                    }
                }
            }
            if (model.isRunning) {
                val barModifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(ProgressBarHeight)
                val progress = model.progress
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = barModifier,
                        strokeCap = StrokeCap.Butt,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                } else {
                    LinearProgressIndicator(modifier = barModifier, strokeCap = StrokeCap.Butt, gapSize = 0.dp)
                }
            }
        }
    }
}

@Composable
private fun StatusIndicator(indicator: SearchStatusIndicator) {
    when (indicator) {
        SearchStatusIndicator.RUNNING -> CircularProgressIndicator(
            modifier = Modifier.size(IndicatorSize),
            strokeWidth = 2.dp,
        )

        SearchStatusIndicator.DONE -> Icon(
            imageVector = Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(IndicatorSize),
        )

        SearchStatusIndicator.WARNING -> Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(IndicatorSize),
        )
    }
}

@Composable
private fun RetryFailedButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.search_retry_failed_sources)
    TvTextButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Text(stringResource(R.string.retry), maxLines = 1)
    }
}

@Composable
private fun statusTitle(title: SearchStatusTitle): String = when (title) {
    SearchStatusTitle.Starting -> stringResource(R.string.search_starting)
    SearchStatusTitle.Refreshing -> stringResource(R.string.search_refreshing_results)
    is SearchStatusTitle.ResultsSoFar ->
        pluralStringResource(R.plurals.search_result_count_so_far, title.count, title.count)

    is SearchStatusTitle.Results -> pluralStringResource(R.plurals.search_result_count, title.count, title.count)
}

@Composable
private fun statusDetail(detail: SearchStatusDetail, errorColor: Color): AnnotatedString = when (detail) {
    SearchStatusDetail.Preparing -> AnnotatedString(stringResource(R.string.search_preparing_sources))
    is SearchStatusDetail.Searched ->
        AnnotatedString(pluralStringResource(R.plurals.search_sources_searched, detail.total, detail.total))

    is SearchStatusDetail.Retrying ->
        AnnotatedString(pluralStringResource(R.plurals.search_retrying_sources, detail.count, detail.count))

    is SearchStatusDetail.Progress -> {
        val progress = if (detail.total > 0) {
            pluralStringResource(R.plurals.search_source_progress, detail.total, detail.completed, detail.total)
        } else {
            null
        }
        val failures = if (detail.failed > 0) {
            pluralStringResource(R.plurals.search_failure_count, detail.failed, detail.failed)
        } else {
            null
        }
        buildAnnotatedString {
            progress?.let { append(it) }
            if (failures != null) {
                if (progress != null) append(" · ")
                withStyle(SpanStyle(color = errorColor)) { append(failures) }
            }
        }
    }
}
