package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.lnreader.lnReaderHostSettings
import org.skepsun.kototoro.lnreader.CommonCryptoLNReaderCrypto
import org.skepsun.kototoro.lnreader.JavaScriptCoreEngine
import org.skepsun.kototoro.lnreader.LNReaderHttp
import org.skepsun.kototoro.lnreader.LNReaderHttpRequest
import org.skepsun.kototoro.lnreader.LNReaderHttpResponse
import org.skepsun.kototoro.lnreader.LNReaderInstalledPlugin
import org.skepsun.kototoro.lnreader.LNReaderPluginInfo
import org.skepsun.kototoro.lnreader.LNReaderPluginMetadata
import org.skepsun.kototoro.lnreader.LNReaderRepositoryIndex
import org.skepsun.kototoro.lnreader.LNReaderSourceRuntime
import org.skepsun.kototoro.lnreader.SystemLNReaderCookieJar
import org.skepsun.kototoro.lnreader.UserDefaultsLNReaderStorage
import platform.UIKit.UIDevice
import org.skepsun.kototoro.lnreader.decodeWithFoundation
import platform.Foundation.HTTPShouldHandleCookies
import platform.Foundation.NSUserDefaults

/** An installed LNReader plugin; [id] is its `JSON_LNREADER_` source name. */
data class IosLNReaderInstalled(
    val id: String,
    val name: String,
    val version: String,
    val language: String,
    val site: String,
    val iconUrl: String?,
    val enabled: Boolean,
)

/** A plugin a repository offers; [installedVersion] is set when the same source is installed. */
data class IosLNReaderPlugin(
    val id: String,
    val pluginId: String,
    val name: String,
    val site: String,
    val language: String,
    val version: String,
    val url: String,
    val iconUrl: String?,
    val installedVersion: String?,
) {
    val isInstalled: Boolean get() = installedVersion != null
    val hasUpdate: Boolean get() = installedVersion != null && LNReaderRepositoryIndex.compareVersions(version, installedVersion) > 0
}

/**
 * LNReader JS plugins in the shared `json_sources` table (type LNREADER), stored exactly as Android stores them
 * (`JSON_LNREADER_<hash>` ID, metadata header in front of the bundle), so backups and sync carry them between the
 * platforms. They run natively on JavaScriptCore through [LNReaderSourceRuntime]. The repository list is this
 * device's own (Android keeps its list in its settings).
 */
class IosLNReaderPlugins internal constructor(
    private val library: IosLibrary,
    internal val http: LNReaderHttp,
    private val defaults: NSUserDefaults,
    private val webRenderer: IosLNReaderWebRenderer? = null,
) {
    constructor(library: IosLibrary) : this(library, IosLNReaderHttp, NSUserDefaults.standardUserDefaults, null)
    constructor(library: IosLibrary, webRenderer: IosLNReaderWebRenderer?) :
        this(library, IosLNReaderHttp, NSUserDefaults.standardUserDefaults, webRenderer)

    private val dao get() = library.database.getJsonSourceDao()
    internal val storage = UserDefaultsLNReaderStorage(defaults)
    internal val cookies = SystemLNReaderCookieJar(defaults)

    /** The runtime serving the installed, enabled plugins. */
    internal val runtime: LNReaderSourceRuntime by lazy {
        LNReaderSourceRuntime(::JavaScriptCoreEngine, http, storage, ::stored, CommonCryptoLNReaderCrypto,
            cookies = cookies,
            web = webRenderer?.let { IosLNReaderWebView(it, cookies) })
    }

    @Throws(Exception::class)
    suspend fun installed(): List<IosLNReaderInstalled> = dao.findAll().filter { it.type == JsonSourceType.LNREADER }.map { entity ->
        val metadata = LNReaderPluginMetadata.extractFromCode(entity.config, entity.id)
        IosLNReaderInstalled(entity.id, entity.name, metadata?.version.orEmpty(), metadata?.lang.orEmpty(),
            metadata?.site.orEmpty(), entity.iconUrl, entity.enabled)
    }

    /** Saved repository index URLs; the official repository until the user changes the list. */
    val repositories: List<String>
        get() = defaults.stringArrayForKey(REPOSITORIES_KEY)?.mapNotNull { it as? String } ?: listOf(OFFICIAL_REPOSITORY)

    val officialRepository: String get() = OFFICIAL_REPOSITORY

    @Throws(Exception::class)
    fun addRepository(url: String) {
        val address = url.trim()
        require(address.startsWith("https://", true) || address.startsWith("http://", true)) {
            localized("仓库地址需要以 http:// 或 https:// 开头")
        }
        defaults.setObject((repositories.filterNot { it == address } + address), REPOSITORIES_KEY)
    }

    fun removeRepository(url: String) {
        defaults.setObject(repositories.filterNot { it == url }, REPOSITORIES_KEY)
    }

    /** The plugins [repositoryUrl] lists, marked with what is installed. [mirrorId] is the GitHub mirror to try first. */
    @Throws(Exception::class)
    suspend fun catalog(repositoryUrl: String, mirrorId: String): List<IosLNReaderPlugin> {
        val index = LNReaderRepositoryIndex.parse(download(repositoryUrl, mirrorId))
        val installed = installed().associateBy { it.id }
        return index.map { info ->
            IosLNReaderPlugin(info.sourceId, info.id, info.name, info.site, info.lang, info.version, info.url,
                LNReaderRepositoryIndex.normalizeIconUrl(info.iconUrl), installed[info.sourceId]?.version)
        }
    }

    /** Downloads and installs (or updates) a catalog plugin; an existing install keeps its on/off state. */
    @Throws(Exception::class)
    suspend fun install(plugin: IosLNReaderPlugin, mirrorId: String) {
        val info = LNReaderPluginInfo(plugin.pluginId, plugin.name, plugin.site, plugin.language, plugin.version, plugin.url,
            plugin.iconUrl.orEmpty())
        save(download(plugin.url, mirrorId), info.metadata)
    }

    /** Installs a plugin bundle from its own address (a `.js` file); returns the plugin's name. */
    @Throws(Exception::class)
    suspend fun installFromUrl(url: String, mirrorId: String): String = save(download(url.trim(), mirrorId), null)

    /**
     * Turns an installed plugin on or off (`json_sources.enabled`, which backups and sync carry, so a plugin disabled on
     * another device can be turned back on here). Disabled plugins stay installed but leave the source list.
     */
    @Throws(Exception::class)
    suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled, kotlin.time.Clock.System.now().toEpochMilliseconds())
        runtime.invalidate()
    }

    @Throws(Exception::class)
    suspend fun delete(id: String) {
        dao.deleteById(id)
        storage.clear(id)
        lnReaderHostSettings(storage).clear(id)
        cookies.forPlugin(id).clearAll()
        runtime.invalidate()
    }

    private suspend fun save(code: String, catalog: LNReaderPluginMetadata?): String {
        val extracted = LNReaderPluginMetadata.extractFromCode(code, "lnreader_" + kotlin.time.Clock.System.now().toEpochMilliseconds())
            ?: throw IllegalArgumentException(localized("这不是 LNReader 插件"))
        val metadata = catalog?.mergeMissing(extracted)?.sanitized() ?: extracted
        val id = metadata.sourceId
        val existing = dao.getById(id)
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        dao.insertAll(listOf(JsonSourceEntity(
            id = id,
            name = metadata.name,
            type = JsonSourceType.LNREADER,
            config = if (catalog != null) metadata.withMetadataHeader(code) else code,
            enabled = existing?.enabled ?: true,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            lastUsedAt = existing?.lastUsedAt ?: 0,
            isPinned = existing?.isPinned ?: false,
            iconUrl = LNReaderRepositoryIndex.normalizeIconUrl(metadata.icon),
        )))
        runtime.invalidate()
        return metadata.name
    }

    /** Through the chosen GitHub mirror first, then directly, as Android's candidates do. */
    private suspend fun download(url: String, mirrorId: String): String {
        var lastError: Exception? = null
        for (candidate in listOf(IosGitHubMirror.rewrite(url, mirrorId), url).distinct()) {
            try {
                val response = IosLNReaderHttp.downloadClient.get(candidate)
                if (!response.status.isSuccess()) throw IllegalStateException("HTTP ${response.status.value}")
                return response.bodyAsText()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException(localized("下载失败"))
    }

    /** Enabled plugins, as the runtime serves them. */
    internal suspend fun stored(): List<LNReaderInstalledPlugin> = dao.findAll()
        .filter { it.type == JsonSourceType.LNREADER && it.enabled }
        .map { LNReaderInstalledPlugin(it.id, it.name, it.config, it.iconUrl) }

    private companion object {
        const val REPOSITORIES_KEY = "lnreader.repositories"
        const val OFFICIAL_REPOSITORY = LNReaderRepositoryIndex.OFFICIAL_REPO_URL
    }
}

/**
 * Plugin requests on Apple's URL loading system (proxy and TLS policy as WebKit's, so a Cloudflare clearance from the
 * in-app browser holds here too). Cookies come from [SystemLNReaderCookieJar], so URL Loading's own handling is off.
 */
internal object IosLNReaderHttp : LNReaderHttp {
    /** The shared fetch follows redirects itself, keeping the cookie jar and the final URL up to date on every hop. */
    override val followsRedirects: Boolean get() = false

    /** Safari's User-Agent for this device and system version; the verification browser uses the same one. */
    override val userAgent: String by lazy {
        val version = UIDevice.currentDevice.systemVersion.replace('.', '_')
        val device = if (UIDevice.currentDevice.model.contains("iPad")) "iPad; CPU OS $version" else "iPhone; CPU iPhone OS $version"
        "Mozilla/5.0 ($device like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) " +
            "Version/${UIDevice.currentDevice.systemVersion.substringBefore('.')}.0 Mobile/15E148 Safari/604.1"
    }

    val client by lazy {
        HttpClient(Darwin) {
            expectSuccess = false
            followRedirects = false
            engine {
                configureSession {
                    HTTPShouldSetCookies = false
                }
                configureRequest { HTTPShouldHandleCookies = false }
            }
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
            }
        }
    }

    /**
     * Repository indexes and plugin bundles: unlike plugin requests, these follow redirects (GitHub `raw` links,
     * mirrors and shorteners answer with 301/302), up to Ktor's limit.
     */
    val downloadClient by lazy {
        HttpClient(Darwin) {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 60_000
            }
        }
    }

    override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
        val response = client.request(request.url) {
            method = HttpMethod.parse(request.method)
            // Ktor sets Content-Type and Content-Length from the body itself and rejects them as plain headers.
            var contentType: String? = null
            request.headers.forEach { (name, value) ->
                when {
                    name.equals("Content-Type", ignoreCase = true) -> contentType = value
                    name.equals("Content-Length", ignoreCase = true) -> Unit
                    else -> header(name, value)
                }
            }
            if (request.headers.none { it.first.equals("User-Agent", ignoreCase = true) }) header("User-Agent", userAgent)
            request.body?.let { bytes ->
                val type = contentType?.let { runCatching { ContentType.parse(it) }.getOrNull() } ?: ContentType.Application.OctetStream
                setBody(ByteArrayContent(bytes, type))
            }
        }
        return LNReaderHttpResponse(
            status = response.status.value,
            statusText = response.status.description,
            finalUrl = response.call.request.url.toString(),
            headers = response.headers.entries().flatMap { (name, values) -> values.map { name to it } },
            body = response.bodyAsBytes(),
        )
    }

    override fun decode(bytes: ByteArray, charset: String): String? = decodeWithFoundation(bytes, charset)
}
