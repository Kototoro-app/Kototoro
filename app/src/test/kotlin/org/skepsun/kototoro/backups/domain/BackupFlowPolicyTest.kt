package org.skepsun.kototoro.backups.domain

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings

class BackupFlowPolicyTest {

	private val settings = mockk<AppSettings>(relaxed = true)
	private val policy = BackupFlowPolicy(settings)

	@Test
	fun `auto restore decision distinguishes disabled incomplete and ready`() {
		every { settings.isBackupWebDavUploadEnabled } returns true
		every { settings.isBackupWebDavAutoRestoreEnabled } returns false
		assertEquals(
			BackupFlowPolicy.FlowDecision(false, "feature_disabled"),
			policy.autoRestoreStartupDecision(),
		)

		every { settings.isBackupWebDavAutoRestoreEnabled } returns true
		every { settings.backupWebDavServerUrl } returns null
		every { settings.backupWebDavUsername } returns "user"
		every { settings.backupWebDavPassword } returns "pass"
		assertEquals(
			BackupFlowPolicy.FlowDecision(false, "incomplete_config"),
			policy.autoRestoreStartupDecision(),
		)

		every { settings.backupWebDavServerUrl } returns "https://example.com"
		assertEquals(
			BackupFlowPolicy.FlowDecision(true, null),
			policy.autoRestoreStartupDecision(),
		)
	}

	@Test
	fun `auto restore stops with the WebDAV backup and comes back with it`() {
		every { settings.isBackupWebDavAutoRestoreEnabled } returns true
		every { settings.backupWebDavServerUrl } returns "https://example.com"
		every { settings.backupWebDavUsername } returns "user"
		every { settings.backupWebDavPassword } returns "pass"

		every { settings.isBackupWebDavUploadEnabled } returns false
		assertEquals(
			BackupFlowPolicy.FlowDecision(false, "webdav_disabled"),
			policy.autoRestoreStartupDecision(),
		)

		every { settings.isBackupWebDavUploadEnabled } returns true
		assertTrue(policy.autoRestoreStartupDecision().allowed)
	}

	@Test
	fun `the WebDAV upload is left to the automatic restore only when that one can run`() {
		every { settings.isPeriodicalBackupEnabled } returns true
		every { settings.isBackupWebDavUploadEnabled } returns true
		every { settings.backupWebDavServerUrl } returns "https://example.com"
		every { settings.backupWebDavUsername } returns "user"
		every { settings.backupWebDavPassword } returns "pass"
		every { settings.isBackupWebDavAutoRestoreEnabled } returns true
		assertTrue(policy.periodicalBackupPlan(telegramAvailable = false).isWebDavLeftToAutoRestore)

		every { settings.isBackupWebDavAutoRestoreEnabled } returns false
		assertFalse(policy.periodicalBackupPlan(telegramAvailable = false).isWebDavLeftToAutoRestore)
	}

	@Test
	fun `a WebDAV upload is due once the interval has passed`() {
		every { settings.periodicalBackupFrequencyMillis } returns 100L
		every { settings.backupWebDavLastUploadTime } returns 1000L
		assertFalse(policy.isWebDavUploadDue(5000L), "uploads are switched off")
		every { settings.isBackupWebDavUploadEnabled } returns true
		assertFalse(policy.isWebDavUploadDue(1099L))
		assertTrue(policy.isWebDavUploadDue(1100L))
		every { settings.backupWebDavLastUploadTime } returns 0L
		assertTrue(policy.isWebDavUploadDue(1L))
	}

	@Test
	fun `periodical backup plan reports destinations and missing destination reason`() {
		every { settings.isPeriodicalBackupEnabled } returns true
		every { settings.isBackupWebDavKeepLocalCopyEnabled } returns false
		every { settings.periodicalBackupDirectory } returns null
		every { settings.isBackupTelegramUploadEnabled } returns false
		every { settings.isBackupWebDavUploadEnabled } returns false

		val emptyPlan = policy.periodicalBackupPlan(telegramAvailable = false)
		assertFalse(emptyPlan.decision.allowed)
		assertEquals("no_destination", emptyPlan.decision.reason)
		assertFalse(emptyPlan.destinations.hasAnyDestination)

		every { settings.isBackupWebDavUploadEnabled } returns true
		val webDavPlan = policy.periodicalBackupPlan(telegramAvailable = false)
		assertTrue(webDavPlan.decision.allowed)
		assertTrue(webDavPlan.destinations.hasWebDavDestination)
		assertTrue(webDavPlan.destinations.hasAnyDestination)
	}

	@Test
	fun `periodical backup frequency decision only considers enabled destinations`() {
		every { settings.periodicalBackupFrequencyMillis } returns 1_000L
		val destinations = BackupFlowPolicy.PeriodicalBackupDestinations(
			hasLocalCopyDestination = false,
			hasTelegramDestination = false,
			hasWebDavDestination = true,
		)

		assertEquals(
			BackupFlowPolicy.FlowDecision(false, "frequency_gate"),
			policy.periodicalBackupFrequencyDecision(
				now = 2_000L,
				localLastBackupTime = 10_000L,
				webDavLastUploadTime = 1_500L,
				destinations = destinations,
			),
		)
		assertEquals(
			BackupFlowPolicy.FlowDecision(true, null),
			policy.periodicalBackupFrequencyDecision(
				now = 3_000L,
				localLastBackupTime = 10_000L,
				webDavLastUploadTime = 1_500L,
				destinations = destinations,
			),
		)
	}
}
