package org.skepsun.kototoro.explore.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.jsonsource.JsonContentSource
import org.skepsun.kototoro.core.model.ContentSource

class ExplicitlyDisabledSourcesTest {
    @Test
    fun `Browse and default search use the active repository while expanded search keeps every enabled repo`() {
        fun enabled(id: String, repository: String) = JsonContentSource(JsonSourceEntity(
            id, "如意资源网", JsonSourceType.TVBOX,
            """{"site":{"name":"如意"},"meta":{"sourceTitle":"repo","sourceLocator":"$repository"}}""",
            true, 0, 0,
        ))
        val active = "https://example.org/a.json"
        val a = enabled("JSON_TVBOX_A", active)
        val b = enabled("JSON_TVBOX_B", "https://example.org/b.json")
        val native = ContentSource("NATIVE")
        val enabledSources = listOf(a, b, native)
        fun scoped(all: Boolean) = enabledSources.toMutableList().apply { retainTvBoxScope(active, all) }
        assertEquals(listOf(a, native), scoped(false))
        assertEquals(enabledSources, scoped(true))
        assertEquals(listOf(a, native), scoped(false))
    }

    @Test
    fun `identically titled imports from different repositories use their own JSON flags not native rows`() {
        fun json(id: String, enabled: Boolean, type: JsonSourceType = JsonSourceType.TVBOX) =
            JsonContentSource(JsonSourceEntity(id, "如意资源网", type, "{}", enabled, 0, 0))
        val enabledA = json("JSON_TVBOX_A", true)
        val enabledB = json("JSON_TVBOX_B", true)
        val offB = json("JSON_TVBOX_C", false)
        val leg = json("JSON_LEGADO_D", false, JsonSourceType.LEGADO)
        val nativeOff = ContentSource("NATIVE_OFF")
        val inventory = listOf(enabledA, enabledB, offB, leg, nativeOff, ContentSource("OTHER"))
        assertEquals(setOf(offB.name, leg.name, nativeOff.name),
            explicitlyDisabledSources(inventory, setOf(enabledB.name, nativeOff.name)).map { it.name }.toSet())
    }
}
