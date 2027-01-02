package org.skepsun.kototoro.settings.support

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.NavIndicatorStyle

class NavigationBarLookTest {

    private val freshInstall = NavigationBarLook(
        isFloating = true,
        isFullWidth = true,
        indicatorStyle = NavIndicatorStyle.LABELS_BELOW,
        isLabelsVisible = true,
        isLabelsAlwaysVisible = true,
    )

    private val stored = buildList {
        val flags = listOf(true, false)
        for (floating in flags) for (wide in flags) for (style in NavIndicatorStyle.entries) {
            for (labels in flags) for (always in flags) add(NavigationBarLook(floating, wide, style, labels, always))
        }
    }

    @Test
    fun `a fresh install floats over the full width and names every item`() {
        freshInstall.style shouldBe NavigationBarStyle.FLOATING_FULL_WIDTH
        freshInstall.text shouldBe NavigationBarText.ALL
    }

    @Test
    fun `whatever is stored shows an answer that is offered and choosing it again changes nothing`() {
        stored.forEach { look ->
            look.styles shouldContain look.style
            look.texts shouldContain look.text
            look.withStyle(look.style) shouldBe look
            with(look.withText(look.text)) {
                style shouldBe look.style
                text shouldBe look.text
            }
        }
    }

    @Test
    fun `every answer on offer reads back as itself`() {
        stored.forEach { look ->
            look.styles.forEach { look.withStyle(it).style shouldBe it }
            look.texts.forEach {
                look.withText(it).text shouldBe it
                look.withText(it).style shouldBe look.style
            }
        }
    }

    @Test
    fun `another bar keeps the text where it has it`() {
        stored.forEach { look ->
            look.styles.forEach { style ->
                val next = look.withStyle(style)
                if (look.text in next.texts) {
                    val returnsFromLabelRight = look.style in labelRight && style !in labelRight
                    if (!returnsFromLabelRight || style == NavigationBarStyle.DOCKED) next.text shouldBe look.text
                } else {
                    next.text shouldBe NavigationBarText.CURRENT
                }
            }
        }
    }

    @Test
    fun `trying the label on the right does not forget that every item was named`() {
        freshInstall.withStyle(NavigationBarStyle.FLOATING_LABEL_RIGHT)
            .withStyle(NavigationBarStyle.FLOATING_FULL_WIDTH) shouldBe freshInstall
    }

    @Test
    fun `full width with the label on the right is custom and only offered to those who have it`() {
        val custom = freshInstall.copy(indicatorStyle = NavIndicatorStyle.LABELS_RIGHT)
        custom.style shouldBe NavigationBarStyle.CUSTOM
        (NavigationBarStyle.CUSTOM in freshInstall.styles) shouldBe false
    }

    private companion object {
        val labelRight = setOf(NavigationBarStyle.FLOATING_LABEL_RIGHT, NavigationBarStyle.CUSTOM)
    }
}
