package org.skepsun.kototoro.desktop.app

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ReaderBackground
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsCallbacks
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsState
import org.skepsun.kototoro.reader.ui.compose.ReaderDestinationActionItem
import org.skepsun.kototoro.reader.ui.compose.ReaderDestinationOptionsSheet
import org.skepsun.kototoro.reader.ui.compose.ReaderLayoutOptionsPage
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelSurfaceMode
import org.skepsun.kototoro.reader.ui.compose.rememberMangaReaderPanelColors

@OptIn(ExperimentalTestApi::class)
class DesktopReaderOptionsSheetTest {

    @Test
    fun `layout menu toggles edge blur independently of fullscreen`() =
        runDesktopComposeUiTest(width = 380, height = 600) {
            var settings by mutableStateOf(DesktopReaderSettings())
            var fullscreen by mutableStateOf(false)
            setContent {
                DesktopTheme {
                    ReaderLayoutOptionsPage(
                        state = settings.toOptionsState(fullscreen),
                        callbacks = ComposeReaderOptionsCallbacks(
                            onHideMenuBlurChanged = { settings = settings.copy(hideMenuBlur = it) },
                        ),
                        strings = desktopReaderOptionsStrings(),
                        features = DesktopReaderOptionsFeatures,
                    )
                }
            }
            val tag = "reader-options-hide-menu-blur"
            onNodeWithTag("reader-options-list").performScrollToNode(hasTestTag(tag))
            onNodeWithTag(tag).assertIsOff().performClick().assertIsOn()
            runOnIdle { fullscreen = true }
            onNodeWithTag(tag).assertIsOn().performClick().assertIsOff()
        }

    @Test
    fun `shared destination sheet separates Options tab from Settings gear and scopes navigate a11y`() =
        runDesktopComposeUiTest(width = 960, height = 820) {
            val strings = desktopReaderOptionsStrings()
            val destinationStrings = desktopReaderDestinationSheetStrings()
            var openedSettings = false
            setContent {
                DesktopTheme {
                    ReaderDestinationOptionsSheet(
                        state = ComposeReaderOptionsState(visible = true, isBookmarked = true),
                        callbacks = ComposeReaderOptionsCallbacks(
                            onOpenSettings = { openedSettings = true },
                        ),
                        strings = strings,
                        destinationStrings = destinationStrings,
                        features = DesktopReaderOptionsFeatures,
                        colors = rememberMangaReaderPanelColors(ReaderBackground.DEFAULT),
                        surfaceMode = ReaderPanelSurfaceMode.Opaque,
                        title = "Sample Title",
                        subtitle = "Ch. 1 · 1/10",
                        primaryPageActions = {
                            listOf(
                                ReaderDestinationActionItem(
                                    icon = ReaderPanelIcons.BookmarkAdded,
                                    label = AndroidStrings["bookmark_remove"],
                                    active = true,
                                    testTag = "reader-page-action-bookmark",
                                    onClick = {},
                                ),
                            )
                        },
                        secondaryActions = { navigator ->
                            listOf(
                                ReaderDestinationActionItem(
                                    icon = ReaderPanelIcons.Settings,
                                    label = AndroidStrings["display_options"],
                                    testTag = "reader-page-action-display",
                                    onClick = navigator::openDisplay,
                                ),
                            )
                        },
                        navigateContent = {
                            Text("Navigate content")
                        },
                        openExpanded = true,
                    )
                }
            }

            // Destination bar must not carry the Navigate tab's accessibility description.
            val barDescription = onNodeWithTag("reader-menu-destination-bar")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription)
            assertNull(barDescription)

            // Navigate tab itself carries the Navigate accessibility description.
            val navDescription = onNodeWithTag("reader-menu-destination:NAVIGATE")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription)
            assertEquals(listOf(destinationStrings.tabNavigateA11y), navDescription)

            // Third destination is labelled Options, not Settings.
            onNodeWithTag("reader-menu-destination:SETTINGS").assertTextContains(destinationStrings.tabOptions)
            assertTrue(onAllNodesWithText(strings.settings).fetchSemanticsNodes().isEmpty())

            // Bookmarked page shows Remove bookmark label.
            onNodeWithTag("reader-page-action-bookmark").assertTextContains(AndroidStrings["bookmark_remove"])

            // Display options shortcut jumps directly to Options -> Display.
            onNodeWithTag("reader-page-action-display").performClick()
            waitForIdle()
            onNodeWithTag("reader-settings-destination").assertIsDisplayed()
            onNodeWithText(strings.tabDisplay).assertIsDisplayed()
            onNodeWithTag("reader-options-scope-note").assertIsDisplayed()

            // Trailing gear opens host reader settings.
            onNodeWithTag("reader-options-settings").performClick()
            waitForIdle()
            assertTrue(openedSettings)
        }

    @Test
    fun `desktop host without navigateContent omits Navigate destination cleanly`() =
        runDesktopComposeUiTest(width = 960, height = 820) {
            setContent {
                DesktopTheme {
                    ReaderDestinationOptionsSheet(
                        state = ComposeReaderOptionsState(visible = true),
                        callbacks = ComposeReaderOptionsCallbacks(),
                        strings = desktopReaderOptionsStrings(),
                        destinationStrings = desktopReaderDestinationSheetStrings(),
                        features = DesktopReaderOptionsFeatures,
                        colors = rememberMangaReaderPanelColors(ReaderBackground.DEFAULT),
                        surfaceMode = ReaderPanelSurfaceMode.Opaque,
                        openExpanded = true,
                    )
                }
            }

            onNodeWithTag("reader-menu-destination:PAGE").assertIsDisplayed()
            onNodeWithTag("reader-menu-destination:SETTINGS").assertIsDisplayed()
            onNodeWithTag("reader-menu-destination:NAVIGATE").assertDoesNotExist()
        }
}
