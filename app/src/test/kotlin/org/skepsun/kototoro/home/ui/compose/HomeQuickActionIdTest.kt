package org.skepsun.kototoro.home.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeQuickActionIdTest {

	@Test
	fun `nothing hidden shows every shortcut in order`() {
		assertEquals(HomeQuickActionId.entries.toList(), visibleHomeQuickActions(emptySet()))
	}

	@Test
	fun `a hidden key is left out and the order of the rest is kept`() {
		val visible = visibleHomeQuickActions(setOf(HomeQuickActionId.WIZARD.key))
		assertEquals(HomeQuickActionId.entries.drop(1), visible)
	}

	@Test
	fun `unknown stored keys are ignored`() {
		assertEquals(HomeQuickActionId.entries.toList(), visibleHomeQuickActions(setOf("removed_in_a_later_version")))
	}

	@Test
	fun `hiding every shortcut leaves none`() {
		assertTrue(visibleHomeQuickActions(HomeQuickActionId.entries.mapTo(HashSet()) { it.key }).isEmpty())
	}

	@Test
	fun `toggling hides and restores one shortcut without touching other keys`() {
		val start = setOf("removed_in_a_later_version")
		val hidden = toggleHomeQuickAction(start, HomeQuickActionId.RANDOM, visible = false)
		assertEquals(setOf("removed_in_a_later_version", HomeQuickActionId.RANDOM.key), hidden)
		assertEquals(start, toggleHomeQuickAction(hidden, HomeQuickActionId.RANDOM, visible = true))
	}

	@Test
	fun `stored keys are unique`() {
		val keys = HomeQuickActionId.entries.map { it.key }
		assertEquals(keys.size, keys.toSet().size)
	}
}
