package org.skepsun.kototoro.pure

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.settings.compose.matchAppLocaleTag
import java.io.File
import java.util.Locale

/** The Pure APK keeps only some languages, so its language list must offer exactly the ones packaged. */
class PureLocalesTest {

    private val offered = Regex("""<locale\s+android:name="([^"]+)"""")
        .findAll(File("src/pure/res/xml/locales_config.xml").readText())
        .map { it.groupValues[1] }
        .toList()

    private val packaged = Regex("""def pureLocaleFilters = \[(.*?)]""", RegexOption.DOT_MATCHES_ALL)
        .find(File("build.gradle").readText())!!
        .groupValues[1]
        .let { Regex("'([^']+)'").findAll(it) }
        .map { it.groupValues[1] }
        .toList()

    @Test
    fun `offered languages are the packaged ones plus default English`() {
        // Plain zh backs the regional variants and is not offered on its own.
        val packagedTags = (packaged - "zh").map { Locale.forLanguageTag(it.replace("-r", "-")).toLanguageTag() }
        offered shouldContainExactlyInAnyOrder packagedTags + "en"
    }

    @Test
    fun `every packaged language has a source translation`() {
        packaged.forEach { qualifier ->
            File("src/main/res/values-$qualifier/strings.xml").isFile shouldBe true
        }
        packaged shouldContain "zh-rCN"
    }

    @Test
    fun `a stored language that was dropped falls back`() {
        matchAppLocaleTag("ja", offered) shouldBe "ja"
        matchAppLocaleTag("en-GB", offered) shouldBe "en"
        matchAppLocaleTag("uk", listOf("") + offered) shouldBe ""
        matchAppLocaleTag("", listOf("") + offered) shouldBe ""
    }
}
