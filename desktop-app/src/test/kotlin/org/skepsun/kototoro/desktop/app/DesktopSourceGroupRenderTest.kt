package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceEcosystem
import org.skepsun.kototoro.core.source.SourceListing
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow

/**
 * The sources tab draws one package header and its members in one scrolling settings group. The header count and the
 * member rows must both come from the same list, and every member must keep a non-zero height inside the scroll — the
 * regression this pins was a member row whose weight was applied inside the settings tile's wrapping column, which
 * collapsed the row to zero height and left the header standing over an empty group.
 *
 * CI note: the full-panel probe cannot seed a multi-source package with the current kit (the repository
 * fixtures install a single-source JAR, which never forms a group), so this composes the production row renderer and
 * the production group/scroll container directly.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopSourceGroupRenderTest {

    private fun listing(name: String) =
        SourceListing(SourceRef(name, "tr", "MANGA"), name.uppercase(), SourceEcosystem.MIHON, true)

    @Test
    fun `forty sources of one package build one header and forty member rows`() {
        val listings = (1..40).map { index -> listing("source$index") }
        val packageInfo = DesktopSourcePackage("tr", "tr")
        val packages = listings.associate { it.source.name to packageInfo }

        val rows = buildSourceListRows(listings, packages, emptySet())

        assertEquals(41, rows.size)
        val header = rows.first() as DesktopSourceListRow.PackageHeader
        assertEquals("tr", header.packageInfo.id)
        assertEquals(40, header.sourceCount)
        assertTrue(header.members.size == 40)
        assertEquals(40, rows.count { it is DesktopSourceListRow.SourceRow })
    }

    @Test
    fun `member rows keep their height under a package header`() =
        runDesktopComposeUiTest(width = 1120, height = 700) {
            setContent {
                DesktopTheme {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Stand-ins for the search field and the filter toolbar: the group owns the remaining viewport.
                        Text("toolbar", Modifier.testTag("source-toolbar"))
                        SettingsGroup(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                                .testTag("source-enable-list"),
                        ) {
                            SettingsValueRow(
                                title = "tr",
                                summary = "40 kaynak",
                                value = null,
                                enabled = true,
                                onClick = {},
                                testTag = "source-package:tr",
                                trailing = { Text("v") },
                            )
                            repeat(2) { index ->
                                SettingsRowDivider()
                                ManagedSourceSwitchRow(
                                    title = "source $index",
                                    summary = "Manga · Mihon · tr",
                                    checked = true,
                                    enabled = true,
                                    onCheckedChange = {},
                                    onClick = {},
                                    testTag = "source-settings:$index",
                                    switchTag = "source-enabled:$index",
                                )
                            }
                        }
                    }
                }
            }

            onNodeWithTag("source-package:tr").assertExists()
            val header = onNodeWithTag("source-package:tr").getUnclippedBoundsInRoot()
            val first = onNodeWithTag("source-settings:0").getUnclippedBoundsInRoot()
            val second = onNodeWithTag("source-settings:1").getUnclippedBoundsInRoot()
            assertTrue(
                first.top > header.top,
                "first member (${first.top}) did not start under the header (${header.top})",
            )
            assertTrue(first.bottom > first.top, "first member has no height (${first.top}..${first.bottom})")
            assertTrue(second.top > first.top, "second member (${second.top}) did not follow the first (${first.top})")
            assertTrue(second.bottom > second.top, "second member has no height (${second.top}..${second.bottom})")
        }
}
