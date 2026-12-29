package org.skepsun.kototoro.core.prefs

private const val WEBDAV_PREFIX = "backup_periodic_webdav_"

private fun isWebDavSetting(key: String): Boolean = key.startsWith(WEBDAV_PREFIX) ||
    key == AppSettings.KEY_BACKUP_PERIODICAL_FREQUENCY ||
    key == AppSettings.KEY_BACKUP_PERIODICAL_TRIM ||
    key == AppSettings.KEY_BACKUP_PERIODICAL_COUNT

/**
 * The settings of a WebDAV backup with everything about WebDAV as it is in [local], including what is not set there.
 * Devices may reach the same directory under different addresses and accounts, so what the backup says about it would
 * send this device's next listing, upload and cleanup somewhere else. A backup file restored on a new phone still
 * brings the connection along.
 */
internal fun Map<String, *>.withWebDavSettingsOf(local: Map<String, *>): Map<String, *> =
    filterKeys { !isWebDavSetting(it) } + local.filterKeys(::isWebDavSetting)
