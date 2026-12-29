package org.skepsun.kototoro.backups.ui.webdav

import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.backups.webdav.WebDavEndpoint
import org.skepsun.kototoro.core.prefs.AppSettings
import java.security.MessageDigest
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The picked backups belong to another directory than the one the settings name now. */
class WebDavConnectionChangedException : IllegalStateException("The WebDAV connection was changed")

/**
 * The WebDAV directory and account as they were set at one moment. [WebDavSyncState.exclusive] puts it in the coroutine
 * context, so that a sync ends on the server it started with, whatever the user changes meanwhile.
 */
class WebDavConnection(settings: AppSettings) : AbstractCoroutineContextElement(WebDavConnection) {

    private val serverUrl = settings.backupWebDavServerUrl
    private val remotePath = settings.backupWebDavRemotePath.orEmpty()
    private val username = settings.backupWebDavUsername.orEmpty()
    private val authorization = settings.backupWebDavPassword
        ?.takeIf { username.isNotEmpty() }
        ?.let { Credentials.basic(username, it) }

    /** Tells directories apart without giving away the address. */
    val directoryId: String by lazy {
        val url = WebDavEndpoint(serverUrl.orEmpty(), remotePath).url()
        // Lowercases the scheme and host and drops the default port.
        val normalized = url.toHttpUrlOrNull()?.toString() ?: url
        MessageDigest.getInstance("SHA-256").digest("$normalized\n$username".toByteArray()).toHexString()
    }

    fun endpoint() = WebDavEndpoint(
        checkNotNull(serverUrl) { "WebDAV server URL not set in settings" },
        remotePath,
        authorization = { authorization },
    )

    companion object Key : CoroutineContext.Key<WebDavConnection>
}
