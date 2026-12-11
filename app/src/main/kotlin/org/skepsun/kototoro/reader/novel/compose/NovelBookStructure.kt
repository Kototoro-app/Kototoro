package org.skepsun.kototoro.reader.novel.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.reader.novel.annotation.NovelMarkingEntity

@Composable
internal fun NovelBookStructure(
    layout: NovelRichBlock?,
    allowTable: Boolean,
    color: Color,
    cell: @Composable (NovelRichCell, Modifier) -> Unit,
    paragraph: @Composable (NovelRichSection?, Modifier) -> Unit,
) {
    if (layout == null) {
        paragraph(null, Modifier)
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (layout.dividerBefore) {
            NovelBookDivider(color, Modifier.align(Alignment.CenterHorizontally))
        }
        if (allowTable && layout.rows.isNotEmpty()) {
            val stroke = color.copy(alpha = 0.28f)
            Column(Modifier.fillMaxWidth().border(1.dp, stroke, RoundedCornerShape(8.dp))) {
                layout.rows.forEachIndexed { rowIndex, cells ->
                    if (rowIndex > 0) HorizontalDivider(color = stroke)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        cells.forEach { item ->
                            Box(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
                                cell(item, Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        } else if (layout.sections.isEmpty()) {
            paragraph(null, novelQuoteModifier(layout.quote, color))
        } else {
            for (section in layout.sections) {
                if (section.dividerBefore) NovelBookDivider(color, Modifier.align(Alignment.CenterHorizontally))
                paragraph(section, novelQuoteModifier(section.quote, color))
            }
        }
        if (layout.dividerAfter) NovelBookDivider(color, Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun NovelBookDivider(color: Color, modifier: Modifier) {
    HorizontalDivider(
        modifier = modifier.width(112.dp).padding(vertical = 12.dp),
        color = color.copy(alpha = 0.25f),
    )
}

private fun novelQuoteModifier(quote: Boolean, color: Color): Modifier = if (!quote) Modifier else Modifier
    .fillMaxWidth()
    .drawBehind {
        val stroke = 2.dp.toPx()
        val x = if (layoutDirection == LayoutDirection.Ltr) stroke / 2f else size.width - stroke / 2f
        drawLine(color.copy(alpha = 0.45f), Offset(x, 0f), Offset(x, size.height), stroke)
    }
    .padding(start = 12.dp)

@Composable
internal fun NovelBookTableCell(
    cell: NovelRichCell,
    style: TextStyle,
    markings: List<NovelMarkingEntity>,
    markingHighlightRange: IntRange?,
    markingHighlightText: String?,
    onMarkingClick: (NovelMarkingEntity, androidx.compose.ui.geometry.Rect) -> Unit,
    textSelectionActive: Boolean,
    modifier: Modifier = Modifier,
    onLayoutInfo: ((TextLayoutResult?, LayoutCoordinates?) -> Unit)? = null,
) {
    NovelMarkingText(
        text = highlightedNovelText(
            text = cell.paragraph.toAnnotatedString(style),
            sourceRange = cell.sourceRange,
            highlightRange = null,
            highlightColor = Color.Unspecified,
            markings = markings,
            transientHighlightRange = markingHighlightRange,
            transientHighlightText = markingHighlightText,
        ),
        style = if (cell.header) style.copy(fontWeight = FontWeight.Bold) else style,
        textAlign = TextAlign.Start,
        sourceRange = cell.sourceRange,
        markings = markings,
        onMarkingClick = onMarkingClick,
        textSelectionActive = textSelectionActive,
        modifier = modifier,
        onLayoutInfo = onLayoutInfo,
    )
}
