package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorAlignment
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuStyle
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuSurface
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuDivider
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuText

@OptIn(ExperimentalTestApi::class)
class MorphingAnchorMenuWidthTest {
    @Test
    fun shortMenuRowsAndDividersFillTheMinimumCardWidth() = checkMenu("Short") { cardWidth ->
        assertEquals(228f, cardWidth, 1f)
    }

    @Test
    fun longMenuRowsAndDividersFillTheWiderCard() =
        checkMenu("A much longer menu entry that needs more room") { cardWidth ->
            assertTrue(cardWidth > 229f, "card is $cardWidth dp wide")
        }

    private fun checkMenu(label: String, checkCard: (Float) -> Unit) =
        runDesktopComposeUiTest(width = 600, height = 800) {
            setContent {
                DesktopTheme {
                    MorphingAnchorMenuSurface(
                        expanded = true,
                        anchorBounds = Rect(540f, 20f, 580f, 60f),
                        alignment = MorphingAnchorAlignment.TopEnd,
                        onExitFinished = {},
                        reducedMotion = true,
                        style = MorphingAnchorMenuStyle(minWidth = 228.dp),
                        contentModifier = Modifier.testTag("card"),
                    ) {
                        // The same column the app's menus use.
                        Column(Modifier.width(IntrinsicSize.Max)) {
                            CompactDropdownMenuItem(
                                text = { CompactDropdownMenuText(label) },
                                onClick = {},
                                modifier = Modifier.testTag("row"),
                            )
                            CompactDropdownMenuDivider(Modifier.testTag("divider"))
                        }
                    }
                }
            }
            waitForIdle()
            val card = onNodeWithTag("card").getUnclippedBoundsInRoot()
            checkCard(card.width.value)
            for (tag in listOf("row", "divider")) {
                val bounds = onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertEquals(card.left.value, bounds.left.value, 1f, "$tag left")
                assertEquals(card.right.value, bounds.right.value, 1f, "$tag right")
            }
        }
}
