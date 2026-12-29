package org.skepsun.kototoro.backups.webdav

import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import kotlin.random.Random

/** Platform XML/date parsing projects only these portable resource fields. */
data class WebDavResource(val name: String, val lastModifiedMillis: Long, val size: Long)

data class WebDavBackupFile(
    val name: String,
    val lastModifiedMillis: Long,
    val size: Long,
    val dataVersion: Int?,
    val namespace: RemoteNamespace,
) {
    val writerGeneration: Int get() = namespace.writerGeneration
}

object WebDavBackupCatalog {
    private const val PURE_PREFIX = "kototoro-pure-work-v"

    /**
     * Deliberately not `.zip`. Released full apps list every `.zip` they do not know as a V1 backup, and one of them
     * replacing a full library with a manga-only one would lose the novels and videos. They skip this extension.
     */
    private const val PURE_EXTENSION = ".purebk"

    fun classify(resources: List<WebDavResource>): List<WebDavBackupFile> = resources
        .filter { it.name.endsWith(".zip", ignoreCase = true) || isPureName(it.name) }
        .map { resource ->
            val namespace = when {
                isPureName(resource.name) -> RemoteNamespace.PURE
                resource.name.startsWith("kototoro-v3-work-v") -> RemoteNamespace.V3
                resource.name.startsWith("kototoro-v2-data-v") -> RemoteNamespace.V2
                else -> RemoteNamespace.V1
            }
            WebDavBackupFile(
                resource.name,
                resource.lastModifiedMillis,
                resource.size,
                dataVersion(resource.name, namespace),
                namespace,
            )
        }
        // The name decides last: servers count in seconds, and every reader has to agree on the order.
        .sortedWith(
            compareByDescending<WebDavBackupFile> { it.lastModifiedMillis }
                .thenByDescending { it.dataVersion ?: Int.MIN_VALUE }
                .thenByDescending { it.name },
        )

    /** What the full apps work with: everything except the manga-only backups of Kototoro Pure. */
    fun withoutPure(files: List<WebDavBackupFile>): List<WebDavBackupFile> =
        files.filter { it.namespace != RemoteNamespace.PURE }

    /** The newest backup of the full app; a Kototoro Pure backup is never the latest one of a full library. */
    fun latest(files: List<WebDavBackupFile>): WebDavBackupFile? =
        listOf(RemoteNamespace.V3, RemoteNamespace.V2, RemoteNamespace.V1).firstNotNullOfOrNull { namespace ->
            files.firstOrNull { it.namespace == namespace }
        }

    fun retired(files: List<WebDavBackupFile>, maxCount: Int, namespace: RemoteNamespace): List<WebDavBackupFile> =
        if (maxCount <= 0) emptyList() else files.filter { it.namespace == namespace }.drop(maxCount)

    /**
     * The random end keeps apart what two devices upload within the same second. Every released app only reads the
     * start, up to the version, and the extension.
     */
    fun remoteName(version: Int, namespace: RemoteNamespace, timestamp: String): String {
        val id = "$version-$timestamp-${Random.nextBytes(4).toHexString()}"
        return when (namespace) {
            RemoteNamespace.V1 -> "kototoro-v$id.zip"
            RemoteNamespace.V2 -> "kototoro-v2-data-v$id.zip"
            RemoteNamespace.V3 -> "kototoro-v3-work-v$id.zip"
            RemoteNamespace.PURE -> "$PURE_PREFIX$id$PURE_EXTENSION"
        }
    }

    private fun isPureName(name: String) = name.startsWith(PURE_PREFIX) && name.endsWith(PURE_EXTENSION, ignoreCase = true)

    private fun dataVersion(name: String, namespace: RemoteNamespace): Int? {
        val strict = when (namespace) {
            RemoteNamespace.V1 -> Regex("^kototoro(?:-data)?-v([0-9]+)-")
            RemoteNamespace.V2 -> Regex("^kototoro-v2-data-v([0-9]+)-")
            RemoteNamespace.V3 -> Regex("^kototoro-v3-work-v([0-9]+)-")
            RemoteNamespace.PURE -> Regex("^kototoro-pure-work-v([0-9]+)-")
        }
        strict.find(name)?.let { return it.groupValues[1].toIntOrNull() }
        if (namespace != RemoteNamespace.V1) return null
        return Regex("-v([0-9]+)-").find(name)?.groupValues?.get(1)?.toIntOrNull()
    }
}
