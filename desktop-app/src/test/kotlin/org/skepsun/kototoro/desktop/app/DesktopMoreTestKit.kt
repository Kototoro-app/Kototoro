package org.skepsun.kototoro.desktop.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

/**
 * The "more" page is a master-detail browser now: one section on the left and its entries on the right. A probe that
 * wants a row has to open its section first (and, for the appearance group, the entry that holds it), so this kit
 * keeps that step in one place instead of repeating the three clicks in every probe.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.openMoreSection(controller: DesktopController, section: String) {
    onNodeWithTag("nav:" + desktopText("common.more")).performClick()
    waitUntil(timeoutMillis = 15_000) { controller.state.value.screen == DesktopScreen.MORE }
    waitForIdle()
    onNodeWithTag("settings-section:$section").performClick()
    waitForIdle()
}

/** Opens [section], then the entry whose row carries [entryTag] (an inline page, not a full screen). */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.openMoreEntry(controller: DesktopController, section: String, entryTag: String) {
    openMoreSection(controller, section)
    onNodeWithTag(entryTag).performScrollTo()
    onNodeWithTag(entryTag).performClick()
    waitForIdle()
}
