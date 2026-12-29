package org.skepsun.kototoro.core.edition

import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite

/**
 * The single answer to "may this work or source live in Kototoro Pure's library?", used by every restore, import and
 * sync entry point and by the clean-up of libraries filled by older builds.
 *
 * A source does not have to be installed to be judged: ecosystems Pure cannot run are recognised by their key prefix,
 * parser (JAR) sources by a known content type. Anything that may still be manga, such as an uninstalled parser source
 * without a recorded type, is kept: user data is only ever left out when it is certainly not manga.
 */
object PureContentPolicy {

    val EXTENSION_TYPES = setOf(ExternalExtensionType.JAR, ExternalExtensionType.MIHON)

    /** Kinds of synced extension packages (`SyncExtensionPackage.kind`) that Pure installs. */
    val EXTENSION_PACKAGE_KINDS = setOf("jar", "mihon")

    private const val MIHON_PREFIX = "MIHON_"
    private const val LOCAL_MANGA = "LOCAL"

    private val UNSUPPORTED_SOURCE_PREFIXES = listOf(
        "ANIYOMI_",
        "CLOUDSTREAM_",
        "IREADER_",
        "TSUNDOKU_",
        "JSON_", // Legado, TVBox, LNReader and JS rules
        "LOCAL_NOVEL",
        "LOCAL_VIDEO",
        // Tracking sites that only list films and series.
        "TRACKING_TMDB",
        "TRACKING_SIMKL",
    )

    /**
     * @param contentType type stored with the work ([ContentType] name)
     * @param installedType type declared by the installed source; it wins over the stored one
     * @param recordedType type recorded for the source key while it was installed somewhere (`source_origins`)
     */
    fun isSupported(
        source: String,
        contentType: String? = null,
        installedType: ContentType? = null,
        recordedType: String? = null,
    ): Boolean {
        if (UNSUPPORTED_SOURCE_PREFIXES.any(source::startsWith)) return false
        if (source == LOCAL_MANGA || source.startsWith(MIHON_PREFIX)) return true
        val family = installedType?.knownFamily()
            ?: contentType.knownFamily()
            ?: recordedType.knownFamily()
        return family != ContentTypeFamily.NOVEL && family != ContentTypeFamily.VIDEO
    }

    fun isSupportedScrobbler(scrobblerId: Int): Boolean {
        val site = PublicTrackingSite.entries.find { it.id == scrobblerId } ?: return true
        return site.supports("MANGA")
    }

    private fun String?.knownFamily(): ContentTypeFamily? =
        ContentType.entries.find { it.name == this }?.knownFamily()

    private fun ContentType.knownFamily(): ContentTypeFamily? =
        if (this == ContentType.OTHER) null else contentFamily()
}
