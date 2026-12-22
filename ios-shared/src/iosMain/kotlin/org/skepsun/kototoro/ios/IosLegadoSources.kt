package org.skepsun.kototoro.ios

import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog
import org.skepsun.kototoro.core.model.jsonsource.LegadoStoredSource
import org.skepsun.kototoro.tvbox.TvBoxHttp

/** One imported Legado (阅读) book source: its wire name, its title and the site it reads. */
data class IosLegadoSource(val id: String, val name: String, val url: String)

/** [skipped] counts catalog entries that are not runnable book sources (audio, or without a web address). */
data class IosLegadoImportSummary(val imported: Int, val skipped: Int)

/**
 * Legado book sources in the shared `json_sources` table (type LEGADO, Android's storage format), so backups and
 * other devices see the same rows. Text (`bookSourceType` 0) and image (`2`) sources run in the embedded JVM, which
 * cannot open the database: [publish] writes the runnable ones to [mirrorPath] (`legado/sources.json` in the host data
 * directory), which the host re-reads when it changes. Call it after every change and once before the source catalog
 * is loaded.
 */
class IosLegadoSources internal constructor(
    private val library: IosLibrary,
    private val http: TvBoxHttp,
    private val mirrorPath: String?,
) {
    constructor(library: IosLibrary, mirrorPath: String?) : this(library, IosHttp, mirrorPath)

    private val dao get() = library.database.getJsonSourceDao()

    @Throws(Exception::class)
    suspend fun list(): List<IosLegadoSource> = stored().map { (entity, stored) ->
        IosLegadoSource(entity.id, entity.name, LegadoSourceCatalog.config(stored)?.bookSourceUrl.orEmpty())
    }

    /** A catalog or single source behind [url] (a `.json` link, a share link of a source list, ...). */
    @Throws(Exception::class)
    suspend fun importFrom(url: String): IosLegadoImportSummary {
        val address = url.trim()
        require(address.startsWith("http://", true) || address.startsWith("https://", true)) {
            localized("书源地址需要以 http:// 或 https:// 开头")
        }
        return importText(http.get(address, emptyMap()))
    }

    /** A pasted or opened catalog: a JSON array of book sources, or one book source object. */
    @Throws(Exception::class)
    suspend fun importText(text: String): IosLegadoImportSummary {
        val imported = LegadoSourceCatalog.read(text.trim().removePrefix("\uFEFF"), includeManga = true)
            ?: throw IllegalArgumentException(localized("这不是阅读（Legado）书源 JSON"))
        if (imported.sources.isEmpty()) {
            throw IllegalArgumentException(localized("没有可用的书源（跳过 %@ 个音频、文件或无网址的书源）", imported.skipped))
        }
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        dao.insertAll(imported.sources.map { source ->
            val existing = dao.getById(source.id)
            JsonSourceEntity(
                id = source.id,
                name = source.name,
                type = JsonSourceType.LEGADO,
                config = source.config,
                enabled = existing?.enabled ?: true,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
                lastUsedAt = existing?.lastUsedAt ?: 0,
                isPinned = existing?.isPinned ?: false,
                iconUrl = existing?.iconUrl,
            )
        })
        publish()
        return IosLegadoImportSummary(imported.sources.size, imported.skipped)
    }

    @Throws(Exception::class)
    suspend fun delete(id: String) {
        dao.deleteById(id)
        publish()
    }

    /** Writes the runnable sources for the embedded JVM; unchanged content is not rewritten. */
    @Throws(Exception::class)
    suspend fun publish() {
        val target = mirrorPath?.toPath() ?: return
        val text = LegadoSourceCatalog.encodeStored(stored().map { it.second })
        val files = FileSystem.SYSTEM
        if (files.exists(target) && runCatching { files.read(target) { readUtf8() } }.getOrNull() == text) return
        target.parent?.let(files::createDirectories)
        val temporary = "$target.tmp".toPath()
        files.sink(temporary).buffer().use { it.writeUtf8(text) }
        files.atomicMove(temporary, target)
    }

    /** Enabled runnable book sources; audio sources imported on Android stay in the table but are not served. */
    private suspend fun stored(): List<Pair<JsonSourceEntity, LegadoStoredSource>> =
        dao.findAll().filter { it.type == JsonSourceType.LEGADO && it.enabled }
            .map { it to LegadoStoredSource(it.id, it.name, it.config) }
            .filter { (_, stored) -> stored.id.startsWith("JSON_LEGADO_") && LegadoSourceCatalog.config(stored) != null }
}
