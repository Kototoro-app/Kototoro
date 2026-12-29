package org.skepsun.kototoro.cloudstream.runtime

import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.network.cookies.MutableCookieJar
import org.skepsun.kototoro.core.network.webview.WebViewExecutor
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.ContentRepositoryProvider
import org.skepsun.kototoro.parsers.model.ContentSource
import javax.inject.Inject
import org.skepsun.kototoro.sourcescore.SourceProbeTracker

class CloudstreamContentRepositoryProvider @Inject constructor(
    private val contentCache: MemoryContentCache,
    private val webViewExecutor: WebViewExecutor,
    private val cookieJar: MutableCookieJar,
    private val settings: AppSettings,
    private val probes: SourceProbeTracker,
) : ContentRepositoryProvider {

    override fun supports(source: ContentSource): Boolean = !EditionProfile.isPure && source is CloudstreamSource

    override fun create(source: ContentSource): ContentRepository? {
        if (EditionProfile.isPure || source !is CloudstreamSource) return null
        return CloudstreamContentRepository(
            source = source,
            cache = contentCache,
            webViewExecutor = webViewExecutor,
            cookieJar = cookieJar,
            settings = settings,
            probes = probes,
        )
    }
}
