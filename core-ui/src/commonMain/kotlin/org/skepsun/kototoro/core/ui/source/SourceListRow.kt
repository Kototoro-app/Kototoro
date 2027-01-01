package org.skepsun.kototoro.core.ui.source

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.sourcescore.domain.SourceQuality

@Composable
fun SourceQualityBadges(quality: SourceQuality?, modifier: Modifier = Modifier) {
    if (quality == null || (!quality.popular && !quality.stable)) return
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp),
    ) {
        if (quality.popular) QualityBadge(uiString("source_quality_popular"))
        if (quality.stable) QualityBadge(uiString("source_quality_stable"))
    }
}

@Composable
private fun QualityBadge(label: String) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = label,
        modifier = Modifier.background(colors.secondaryContainer, RoundedCornerShape(5.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        color = colors.onSecondaryContainer,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * One source as a list row (Android's `KototoroSourceCard` list form): the icon in a 48dp tile, the bold name and a
 * one-line summary, on the selection container while selected. Icon loading, availability badges and what a click
 * means belong to the host; a host that wires its own clickable through [modifier] leaves [onClick] null. The tile
 * frames stand-in icons; a host showing the source's own artwork turns [iconPlate] off and the artwork fills the slot.
 */
@Composable
fun SourceListRow(
    title: String,
    summary: String?,
    icon: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    expressive: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    iconPlate: Boolean = true,
    quality: SourceQuality? = null,
    badge: @Composable BoxScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val listShape = RoundedCornerShape(if (expressive) 22.dp else 0.dp)
    val iconShape = RoundedCornerShape(if (expressive) 14.dp else 8.dp)
    val containerColor = when {
        selected -> colors.secondaryContainer
        expressive -> colors.surfaceContainerLow
        else -> colors.surface
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = if (expressive) 8.dp else 0.dp, vertical = if (expressive) 3.dp else 0.dp)
            .clip(listShape)
            .background(containerColor, listShape)
            .then(
                if (onClick != null) {
                    Modifier.combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = if (expressive) 10.dp else 12.dp, horizontal = if (expressive) 14.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(48.dp).then(
                if (iconPlate) Modifier.background(colors.surfaceContainerHigh, iconShape) else Modifier,
            ),
            contentAlignment = Alignment.Center,
        ) {
            icon(if (iconPlate) Modifier.size(28.dp) else Modifier.size(40.dp).clip(iconShape))
            badge()
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SourceQualityBadges(quality)
            if (!summary.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
