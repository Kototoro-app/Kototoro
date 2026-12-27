package org.skepsun.kototoro.pure

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.settings.PureSettingsPolicy
import java.io.File

/** proguard-rules-pure.pro deletes the calls to settings pages Pure never opens; a reachable page must not be there. */
class PureR8RulesTest {

    private val removedPages = Regex("""public static void (\w+Route)\(\.\.\.\);""")
        .findAll(File("proguard-rules-pure.pro").readText())
        .map { it.groupValues[1] }
        .toSet()

    private val settingsActivity =
        File("src/main/kotlin/org/skepsun/kototoro/settings/SettingsActivity.kt").readText()
            // The appearance pages go through one private helper.
            .replace("RenderAppearanceSettings(", "AppearanceSettingsRoute(")

    /** Destination name to the page composables its `when` branch calls. */
    private val pagesByDestination: Map<String, Set<String>> = run {
        val branches = Regex("""\n +(?:(?:is )?SettingsDestination\.\w+,?\s+)+->""").findAll(settingsActivity).toList()
        branches.flatMapIndexed { index, branch ->
            // The last branch of a `when` ends with its function.
            val functionEnd = settingsActivity.indexOf("\n    }\n", branch.range.last)
            val end = minOf(branches.getOrNull(index + 1)?.range?.first ?: functionEnd, functionEnd)
            val body = settingsActivity.substring(branch.range.last, end)
            val pages = removedPages.filterTo(HashSet()) { Regex("""\b$it\(""").containsMatchIn(body) }
            Regex("""SettingsDestination\.(\w+)""").findAll(branch.value).map { it.groupValues[1] to pages }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, pages) -> pages.flatten().toSet() }
    }

    @Test
    fun `no page reachable in pure is removed`() {
        PureSettingsPolicy.allowedDestinations
            .flatMap { pagesByDestination[it.simpleName].orEmpty() }
            .shouldBeEmpty()
    }

    @Test
    fun `every removed page still exists as a settings branch`() {
        removedPages.shouldNotBeEmpty()
        (removedPages - pagesByDestination.values.flatten().toSet()).shouldBeEmpty()
    }
}
