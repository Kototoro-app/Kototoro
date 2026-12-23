package org.skepsun.kototoro.source.host

import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * Cloudstream `.cs3` plugins among a host's [SourceHostPlugin]s. They are kept as published (`<sha256>.cs3`, their
 * DEX is converted when the platform loads them), so the artifact's extension tells them apart from parser JARs; a
 * [SourceHostRuntimePlatform] that runs Cloudstream routes them, others treat them as unsupported plugins.
 */
object CloudstreamArtifacts {
    /** The management ecosystem name of Cloudstream plugins. */
    const val ECOSYSTEM = "CLOUDSTREAM"

    fun isCloudstream(plugin: SourceHostPlugin): Boolean = plugin.path.endsWith(".cs3", ignoreCase = true)

    /** A zip holding `classes.dex` and a `manifest.json` that names a `pluginClassName`. */
    fun isArchive(path: Path): Boolean = try {
        ZipFile(path.toFile()).use { zip ->
            val manifest = zip.getEntry("manifest.json") ?: return false
            zip.getEntry("classes.dex") != null &&
                zip.getInputStream(manifest).use { String(it.readNBytes(64 * 1024), Charsets.UTF_8) }
                    .contains("\"pluginClassName\"")
        }
    } catch (_: java.io.IOException) {
        false
    }
}
