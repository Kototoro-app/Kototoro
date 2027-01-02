package org.skepsun.kototoro.backups.domain

import org.skepsun.kototoro.core.prefs.AppSettings
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupFlowPolicy @Inject constructor(
    private val settings: AppSettings,
) {

    data class FlowDecision(
        val allowed: Boolean,
        val reason: String? = null,
    )

    data class PeriodicalBackupDestinations(
        val hasLocalCopyDestination: Boolean,
        val hasTelegramDestination: Boolean,
        val hasWebDavDestination: Boolean,
    ) {
        val hasAnyDestination: Boolean
            get() = hasLocalCopyDestination || hasTelegramDestination || hasWebDavDestination
    }

    data class PeriodicalBackupPlan(
        val decision: FlowDecision,
        val destinations: PeriodicalBackupDestinations,
        /** The automatic restore uploads, after merging what the server has. */
        val isWebDavLeftToAutoRestore: Boolean = false,
    )

    /** The automatic restore is a part of the WebDAV backup and stops with it; its own switch keeps its position. */
    fun autoRestoreStartupDecision(): FlowDecision {
        return when {
            !settings.isBackupWebDavUploadEnabled -> FlowDecision(false, "webdav_disabled")
            !settings.isBackupWebDavAutoRestoreEnabled -> FlowDecision(false, "feature_disabled")
            !hasCompleteWebDavConfig() -> FlowDecision(false, "incomplete_config")
            else -> FlowDecision(true)
        }
    }

    fun periodicalBackupPlan(telegramAvailable: Boolean): PeriodicalBackupPlan {
        val destinations = PeriodicalBackupDestinations(
            hasLocalCopyDestination = settings.periodicalBackupDirectory != null &&
                if (settings.isBackupWebDavUploadEnabled) {
                    settings.isBackupWebDavKeepLocalCopyEnabled
                } else {
                    settings.isLocalAutoBackupEnabled
                },
            hasTelegramDestination = settings.isBackupTelegramUploadEnabled && telegramAvailable,
            hasWebDavDestination = settings.isBackupWebDavUploadEnabled,
        )
        val decision = when {
            !settings.isPeriodicalBackupEnabled -> FlowDecision(false, "feature_disabled")
            !destinations.hasAnyDestination -> FlowDecision(false, "no_destination")
            else -> FlowDecision(true)
        }
        return PeriodicalBackupPlan(
            decision = decision,
            destinations = destinations,
            isWebDavLeftToAutoRestore = destinations.hasWebDavDestination && autoRestoreStartupDecision().allowed,
        )
    }

    /** Whether the periodical backup owes WebDAV an upload. */
    fun isWebDavUploadDue(now: Long): Boolean = settings.isBackupWebDavUploadEnabled &&
        settings.backupWebDavLastUploadTime.let { it <= 0L || it + settings.periodicalBackupFrequencyMillis <= now }

    /** For the copies that do not go to WebDAV while the automatic restore takes care of that one. */
    fun otherCopiesDecision(now: Long, lastCopyTime: Long): FlowDecision =
        if (lastCopyTime > 0L && lastCopyTime + settings.periodicalBackupFrequencyMillis > now) {
            FlowDecision(false, "frequency_gate")
        } else {
            FlowDecision(true)
        }

    fun periodicalBackupFrequencyDecision(
        now: Long,
        localLastBackupTime: Long?,
        webDavLastUploadTime: Long,
        destinations: PeriodicalBackupDestinations,
    ): FlowDecision {
        val effectiveLast = listOfNotNull(
            localLastBackupTime.takeIf { destinations.hasLocalCopyDestination },
            webDavLastUploadTime.takeIf { destinations.hasWebDavDestination && it > 0L },
        ).maxOrNull() ?: return FlowDecision(true)
        return if (effectiveLast + settings.periodicalBackupFrequencyMillis > now) {
            FlowDecision(false, "frequency_gate")
        } else {
            FlowDecision(true)
        }
    }

    private fun hasCompleteWebDavConfig(): Boolean {
        return !settings.backupWebDavServerUrl.isNullOrBlank() &&
            !settings.backupWebDavUsername.isNullOrBlank() &&
            !settings.backupWebDavPassword.isNullOrBlank()
    }
}
