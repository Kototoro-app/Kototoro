package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import org.skepsun.kototoro.backups.webdav.WebDavBackupCatalog
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.backups.webdav.parseWebDavResources
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.desktop.runtime.DesktopLibrary
import org.skepsun.kototoro.desktop.runtime.DesktopLibraryBackup
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** WebDAV directories in memory, one per URL. Every stored file is a second newer than the one before it. */
internal class FakeWebDav : AutoCloseable {
    class Stored(val bytes: ByteArray, val modified: Long)

    private val directories = HashMap<String, LinkedHashMap<String, Stored>>()
    private var time = 1_793_000_000L

    /** `METHOD directory/name`, in the order the requests arrived. */
    val requests: MutableList<String> = Collections.synchronizedList(ArrayList())

    /** Runs before a request is answered; a returned response replaces the regular one. */
    @Volatile
    var intercept: suspend MockRequestHandleScope.(method: String, name: String) -> HttpResponseData? = { _, _ -> null }

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        val directory = path.substringBeforeLast('/').removePrefix("/")
        val name = path.substringAfterLast('/')
        val method = request.method.value
        requests += "$method $directory/$name"
        val body = request.body.toByteArray()
        intercept(method, name) ?: when (request.method) {
            HttpMethod("PROPFIND") -> respond(listing(directory), HttpStatusCode.MultiStatus)
            HttpMethod.Get -> files(directory)[name]?.let { respond(it.bytes) } ?: respond("", HttpStatusCode.NotFound)
            HttpMethod.Put -> {
                put(name, body, directory)
                respond("", HttpStatusCode.Created)
            }
            HttpMethod.Delete -> {
                remove(name, directory)
                respond("", HttpStatusCode.NoContent)
            }
            else -> error("unexpected $method")
        }
    }

    val http = HttpClient(engine) { expectSuccess = true; followRedirects = false }

    @Synchronized
    private fun files(directory: String) = directories.getOrPut(directory) { LinkedHashMap() }

    @Synchronized
    fun put(name: String, bytes: ByteArray, directory: String = "a") {
        files(directory)[name] = Stored(bytes, ++time)
    }

    /** Stores a file older than all the others, as one that shows up late does. */
    @Synchronized
    fun putOldest(name: String, bytes: ByteArray) {
        files("a")[name] = Stored(bytes, files("a").values.minOf { it.modified } - 1)
    }

    /** Changes a file in place. */
    @Synchronized
    fun replace(name: String, bytes: ByteArray) {
        files("a")[name] = Stored(bytes, files("a").getValue(name).modified)
    }

    @Synchronized
    fun remove(name: String, directory: String = "a") = files(directory).remove(name)

    @Synchronized
    fun names(directory: String = "a"): List<String> = files(directory).entries.sortedBy { it.value.modified }.map { it.key }

    @Synchronized
    fun bytes(name: String, directory: String = "a"): ByteArray = files(directory).getValue(name).bytes

    fun newest(directory: String = "a"): ByteArray = bytes(names(directory).last(), directory)

    fun count(method: String): Int = synchronized(requests) { requests.count { it.startsWith("$method ") } }

    internal fun listing(directory: String): String = synchronized(this) {
        files(directory).entries.joinToString("", """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">""", "</D:multistatus>") {
            val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochSecond(it.value.modified).atOffset(ZoneOffset.UTC))
            """<D:response><D:href>/$directory/${it.key}</D:href><D:propstat><D:prop>
                <D:getlastmodified>$date</D:getlastmodified><D:getcontentlength>${it.value.bytes.size}</D:getcontentlength>
                </D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"""
        }
    }

    override fun close() {
        http.close()
        engine.close()
    }

    companion object {
        private var number = 0

        /** A name as another device would give it. */
        fun name(): String = WebDavBackupCatalog.remoteName(9, RemoteNamespace.V3, "20261020-%06d".format(++number))
    }
}

/** One desktop with its own library and data directory; [now] is its clock. */
internal class WebDavDesktop(private val directory: Path, server: FakeWebDav) : AutoCloseable {
    val runtime = runBlocking { DesktopRuntime.open(directory) }
    val library = DesktopLibrary(runtime.database) { WORK_SOURCE }
    val backups = DesktopLibraryBackup(runtime.database)
    var now = 1_793_000_000_000L
    val operations = DesktopWebDavOperations(
        runtime, backups, DesktopWebDavClient(WebDavBackupClient(server.http, server.http, ::parseWebDavResources)),
    ) { now }.also { it.restore() }

    fun configure(
        autoRestore: Boolean = true,
        intervalHours: Int = 0,
        maxCount: Int = 10,
        path: String = "a",
        keepLocalCopy: Boolean = false,
    ) = operations.settings(settings(autoRestore, intervalHours, maxCount, path, keepLocalCopy))

    suspend fun add(vararg ids: Long) = ids.forEach { library.addFavourite(work(it)) }

    suspend fun works(): Set<Long> = library.favourites().mapTo(sortedSetOf()) { it.id }

    /** What this library looks like as a backup file; [change] adds or replaces sections. */
    suspend fun archive(change: Map<BackupSection, String> = emptyMap()): ByteArray {
        val file = directory.resolve("archive.zip")
        try {
            backups.export(file)
            return Files.readAllBytes(file).withSections(change)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    fun nextDay() { now += 24 * HOUR }

    override fun close() {
        operations.close()
        runtime.close()
    }

    companion object {
        const val HOUR = 60L * 60 * 1000
        val WORK_SOURCE = SourceRef("MIHON_9007199254740993", "zh", "MANGA")

        fun settings(
            autoRestore: Boolean = true,
            intervalHours: Int = 0,
            maxCount: Int = 10,
            path: String = "a",
            keepLocalCopy: Boolean = false,
        ) = DesktopWebDavSettings(
            serverUrl = "https://fixture.test", remotePath = path, username = "me", password = "s3cret",
            autoRestore = autoRestore, intervalHours = intervalHours, maxCount = maxCount, keepLocalCopy = keepLocalCopy,
        )

        fun work(id: Long) = SourceContent(
            id = id, title = "Work $id", altTitles = emptySet(), url = "/$id", publicUrl = "https://fixture.invalid/$id",
            rating = 0f, contentRating = null, coverUrl = null, tags = emptySet(), state = null, authors = emptySet(),
            source = WORK_SOURCE,
        )
    }
}

internal fun ByteArray.sections(): Map<String, String> = ZipInputStream(ByteArrayInputStream(this)).use { zip ->
    generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
}

internal fun ByteArray.withSections(change: Map<BackupSection, String>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        for ((name, text) in sections() + change.mapKeys { it.key.entryName }) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}

/** The favourites a backup file holds. */
internal fun ByteArray.works(): Set<Long> = Regex("\"manga_id\":(\\d+)")
    .findAll(sections().getValue(BackupSection.FAVOURITES.entryName)).mapTo(sortedSetOf()) { it.groupValues[1].toLong() }
