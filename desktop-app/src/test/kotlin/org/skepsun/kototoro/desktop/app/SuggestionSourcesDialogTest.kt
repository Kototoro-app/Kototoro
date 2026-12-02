package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.suggestions.SuggestionSourceOption
import org.skepsun.kototoro.core.ui.suggestions.SuggestionSourcesDialog
import org.skepsun.kototoro.core.ui.text.uiString

@OptIn(ExperimentalTestApi::class)
class SuggestionSourcesDialogTest {

    @Test
    fun `combined filters and bulk actions preserve the draft outside the results in narrow and wide windows`() {
        val options = listOf(
            SuggestionSourceOption("adult", "Example", "Video", "Extension", isAdult = true),
            SuggestionSourceOption("general", "Example General", "Video", "Extension"),
            SuggestionSourceOption("book", "Novel", "Novel", "Built-in"),
        )
        for (width in listOf(360, 760)) {
            runDesktopComposeUiTest(width = width, height = 640) {
                val open = mutableStateOf(true)
                val saved = mutableStateOf<Set<String>?>(null)
                setContent {
                    DesktopTheme(DesktopAppearance.LIGHT) {
                        if (open.value) {
                            SuggestionSourcesDialog(
                                title = uiString("suggestions_excluded_sources"),
                                options = options,
                                selectedIds = setOf("general", "uninstalled"),
                                contentTypes = listOf("Video", "Novel"),
                                sourceTypes = listOf("Extension", "Built-in"),
                                contentLabel = { it },
                                sourceLabel = { it },
                                onDismiss = { open.value = false },
                                onConfirm = { saved.value = it; open.value = false },
                                bodyTag = "picker",
                                optionTagPrefix = "source",
                            )
                        }
                    }
                }

                onNodeWithTag("picker-query").performTextInput("example")
                onNodeWithTag("picker-content").performClick()
                onNodeWithTag("picker-content:Video").performClick()
                onNodeWithTag("picker-content").performClick()
                onNodeWithTag("picker-ecosystem").performClick()
                onNodeWithTag("picker-ecosystem:Extension").performClick()
                onNodeWithTag("picker-ecosystem").performClick()
                onNodeWithTag("picker-adult").performClick()
                onNodeWithTag("picker-adult:true").performClick()
                onNodeWithTag("source:adult").assertIsDisplayed()
                onNodeWithTag("source:general").assertDoesNotExist()
                onNodeWithTag("source:book").assertDoesNotExist()
                onNodeWithTag("picker-select-visible").assertIsEnabled().performClick()
                onNodeWithTag("source:adult").assertIsOn()
                onNodeWithTag("picker-select-visible").assertIsNotEnabled()
                onNodeWithTag("picker-deselect-visible").performClick()
                onNodeWithTag("picker-deselect-visible").assertIsNotEnabled()
                onNodeWithTag("picker-cancel").performClick()
                assertNull(saved.value)
                runOnIdle { open.value = true }
                onNodeWithTag("source:general").assertIsOn()
                onNodeWithTag("picker-query").performTextInput("no match")
                onNodeWithTag("picker-select-visible").assertIsNotEnabled()
                onNodeWithTag("picker-deselect-visible").assertIsNotEnabled()
                onNodeWithTag("picker-reset-filters").performClick()
                onNodeWithTag("source:general").assertIsOn()
                onNodeWithTag("picker-confirm").performClick()
                assertEquals(setOf("general", "uninstalled"), saved.value)
            }
        }
    }
}
