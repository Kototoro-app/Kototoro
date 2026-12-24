package org.skepsun.kototoro.cloudstream.desktop

import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamArtworkHeaders
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamMetadataCodec
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceCoverArtifact
import org.skepsun.kototoro.core.source.SourceDescriptor
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceExternalTrack
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceFilterOptions
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourcePagingMode
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceScreen
import org.skepsun.kototoro.core.source.SourcePreferenceUpdate
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.parserhost.toParser
import org.skepsun.kototoro.parserhost.toSourceCapabilities
import org.skepsun.kototoro.parserhost.toSourceContent
import org.skepsun.kototoro.parserhost.toSourceFilterOptions
import org.skepsun.kototoro.parserhost.toSourcePage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.source.host.SourceImageStore
import java.io.IOException

/**
 * Portable [SourceRuntime] over Cloudstream providers: the shared [org.skepsun.kototoro.cloudstream.runtime.CloudstreamCatalog]
 * projected to the source protocol like parser sources (same parser model). Lists page by index (offset 0 is page 1);
 * a blank query lists the home sections, which are also offered as one exclusive tag group. Episodes resolve to the
 * links the plugin found, each with its headers and subtitles, for the video player.
 */
class CloudstreamSourceRuntime(
    private val registry: CloudstreamPluginRegistry,
    private val images: SourceImageStore? = null,
    /**
     * The link types this host's player plays; mpv plays them all, AVPlayer (iOS) neither DASH nor torrents. Links of
     * other types are left out, and an episode with only such links fails as unsupported rather than "no links".
     */
    private val playable: (ExtractorLinkType) -> Boolean = { true },
) : SourceRuntime {
    override suspend fun getSources(): List<SourceRef> = registry.sources().map(::sourceRef)

    fun owns(sourceName: String): Boolean = registry.owns(sourceName)

    override suspend fun describe(sourceName: String): SourceDescriptor = execute(sourceName) { source ->
        val catalog = registry.catalog(source.name)
        SourceDescriptor(
            source = sourceRef(source),
            sortOrders = catalog.sortOrders.mapTo(linkedSetOf()) { it.name },
            defaultSortOrder = catalog.sortOrders.first().name,
            filterCapabilities = catalog.filterCapabilities.toSourceCapabilities(),
            pagingMode = SourcePagingMode.PAGE_INDEX,
            isCoverFetchingSupported = images != null,
            homepage = source.api.mainUrl.takeIf(String::isNotBlank),
        )
    }

    override suspend fun getFilterOptions(sourceName: String): SourceFilterOptions = execute(sourceName) { source ->
        registry.catalog(source.name).getFilterOptions().toSourceFilterOptions()
    }

    /**
     * The host's User-Agent and address rows, then the plugin's settings. Those are Android views the plugin builds itself
     * (`Plugin.openSettings`, usually a DialogFragment over its layout resources) with no declared schema, and this
     * host has no Android view system to show them in; what is listed instead is each setting the plugin was seen
     * reading, by its key (see [CloudstreamPluginSettings]).
     */
    override suspend fun getPreferences(sourceName: String): SourcePreferenceScreen =
        execute(sourceName, ::preferenceScreen)

    override suspend fun updatePreference(
        sourceName: String, revision: String, nodeId: String, value: SourcePreferenceValue,
    ): SourcePreferenceUpdate = execute(sourceName) { source ->
        val status = when (nodeId) {
            CloudstreamUserAgents.NODE_ID -> registry.userAgents.update(source.name, value)
            CloudstreamSites.NODE_ID -> registry.updateSite(source, value)
            else -> registry.settings(source.name).update(nodeId, value)
        }
        SourcePreferenceUpdate(status, preferenceScreen(source))
    }

    private fun preferenceScreen(source: CloudstreamSource) = SourcePreferenceScreen(
        source = sourceRef(source),
        // Rows are keyed by the setting they edit, so an older screen never edits another one.
        revision = "cloudstream:${source.name}",
        nodes = listOfNotNull(
            registry.userAgents.node(source.name), registry.sites.node(source), pluginSettings(source),
        ),
    )

    /** Only for plugins that have settings of their own: elsewhere the keys read are the plugin's working data. */
    private fun pluginSettings(source: CloudstreamSource): SourcePreferenceNode? {
        if (!registry.hasSettings(source.name)) return null
        val rows = registry.settings(source.name).nodes()
        val note = SourcePreferenceNode(
            id = if (rows.isEmpty()) "cloudstream:settings:empty" else "cloudstream:settings:listed",
            key = null,
            title = "插件自带的设置界面无法在此显示",
            summary = if (rows.isEmpty()) "还没有记录到插件读取的设置；先浏览、搜索或播放一次，再回来查看。"
            else "下面是插件读取过的设置，名称是插件内部的键名。多用几个功能，列出的会更全；部分修改在重启应用后生效。",
            kind = SourcePreferenceKind.INFO, enabled = false, visible = true,
        )
        return SourcePreferenceNode(
            id = "cloudstream:settings", key = null, title = "Cloudstream 插件设置", summary = "",
            kind = SourcePreferenceKind.GROUP, enabled = true, visible = true, children = listOf(note) + rows,
        )
    }

    override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?): List<SourceContent> =
        execute(sourceName) { source ->
            if (offset < 0 || offset == Int.MAX_VALUE) throw SourceInvalidArgumentException()
            val catalog = registry.catalog(source.name)
            if (order != null && catalog.sortOrders.none { it.name == order }) throw SourceInvalidArgumentException()
            catalog.getList(offset, filter?.toParser(resolver(source))).map { it.toSourceContent() }
        }

    override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode): SourceContent =
        execute(content.source.name) { source ->
            registry.catalog(source.name).getDetails(content.toParser(resolver(source))).toSourceContent()
                .copy(id = content.id)
        }

    override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?): List<SourcePage> =
        execute(chapter.source.name) { source ->
            val links = registry.catalog(source.name).getPlaybackLinks(chapter.toParser(resolver(source)))
            val kept = links.filter { playable(it.type) }
            if (kept.isEmpty() && links.isNotEmpty()) throw SourceOperationUnsupportedException()
            kept.map { link ->
                link.page.toSourcePage().copy(
                    externalAudioTracks = link.audioTracks.map { SourceExternalTrack(it.url, it.lang, it.headers) },
                )
            }
        }

    override suspend fun getPageUrl(page: SourcePage): String = page.url

    override suspend fun getRelated(content: SourceContent): List<SourceContent> = execute(content.source.name) { source ->
        registry.catalog(source.name).getRecommendations(content.toParser(resolver(source))).map { it.toSourceContent() }
    }

    /** Posters with the headers the provider attached (as Android's artwork interceptor adds them). */
    override suspend fun fetchCover(content: SourceContent, large: Boolean): SourceCoverArtifact =
        execute(content.source.name) { source ->
            val store = images ?: throw SourceOperationUnsupportedException()
            val url = (if (large) content.largeCoverUrl ?: content.coverUrl else content.coverUrl)
                ?.takeIf(String::isNotBlank) ?: throw SourceInvalidArgumentException()
            val persisted = CloudstreamMetadataCodec.decodeContent(content.sourceData)?.posterHeaders.orEmpty()
            val request = Request.Builder().url(registry.sites.of(source)?.toSiteUrl(url) ?: url).apply {
                header("User-Agent", registry.userAgents.of(source.name) ?: USER_AGENT)
                CloudstreamArtworkHeaders.resolve(source.name, url, persisted).forEach { (name, value) -> header(name, value) }
            }.build()
            val context = currentCoroutineContext()
            app.baseClient.newCall(request).execute().use { response ->
                if (response.code !in 200..299) throw IOException("Image response failed")
                val body = response.body
                store.materializeCover(sourceRef(source), content.id, body.byteStream(), body.contentLength()) {
                    context.ensureActive()
                }
            }
        }

    private suspend fun <T> execute(sourceName: String, block: suspend (CloudstreamSource) -> T): T {
        if (sourceName.isEmpty()) throw SourceInvalidArgumentException()
        return withContext(Dispatchers.IO) { block(registry.source(sourceName)) }
    }

    private fun resolver(source: CloudstreamSource): (String) -> ContentSource = { name ->
        if (name == source.name) source else throw SourceInvalidArgumentException()
    }

    companion object {
        fun sourceRef(source: CloudstreamSource) = SourceRef(source.name, source.locale, source.contentType.name)
    }
}
