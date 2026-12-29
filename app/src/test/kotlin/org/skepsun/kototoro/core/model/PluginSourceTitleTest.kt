package org.skepsun.kototoro.core.model

import android.content.Context
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.extensions.PluginContentSource
import org.skepsun.kototoro.core.parser.tsuki.TsukiContentSource
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType

class PluginSourceTitleTest {

    private val context = mockk<Context>()

    private val tsukiSource = TsukiContentSource(
        mockk {
            every { name } returns "MANGADEX"
            every { title } returns "MangaDex"
            every { locale } returns "en"
            every { contentType } returns tsuki.model.ContentType.MANGA
        },
    )

    @Test
    fun `tsuki source shows its title, wrapped or not`() {
        tsukiSource.pluginTitleOrNull() shouldBe "MangaDex"
        val plugin = PluginContentSource(tsukiSource, "uma.jar", isBroken = false)
        plugin.pluginTitleOrNull() shouldBe "MangaDex"
        plugin.getTitle(context) shouldBe "MangaDex"
        ListFilterOption.Source(plugin).titleText shouldBe "MangaDex"
    }

    @Test
    fun `source class of a plugin jar is read reflectively`() {
        val plugin = PluginContentSource(JarSource("EXAMPLE", "Example Site"), "plugin.jar", isBroken = false)
        plugin.getTitle(context) shouldBe "Example Site"
        ListFilterOption.Source(plugin).titleText shouldBe "Example Site"
    }

    @Test
    fun `source without a title falls back to its name`() {
        val plugin = PluginContentSource(UntitledSource("example"), "plugin.jar", isBroken = false)
        plugin.pluginTitleOrNull() shouldBe null
        plugin.getTitle(context) shouldBe "Example"
        ListFilterOption.Source(plugin).titleText shouldBe "Example"
    }

    @Test
    fun `persisted identity of a plugin source does not depend on its runtime class name`() {
        val plugin = PluginContentSource(tsukiSource, "uma.jar", isBroken = false)
        plugin.getStableIdentityKey() shouldBe
            "org.skepsun.kototoro.core.extensions.PluginContentSource:MANGADEX:en:MANGA"
    }

    class JarSource(override val name: String, val title: String) : ContentSource {
        override val locale = "en"
        override val contentType = ContentType.MANGA
    }

    class UntitledSource(override val name: String) : ContentSource {
        override val locale = "en"
        override val contentType = ContentType.MANGA
    }
}
