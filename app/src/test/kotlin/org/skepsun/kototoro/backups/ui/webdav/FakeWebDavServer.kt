package org.skepsun.kototoro.backups.ui.webdav

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.ownRemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import org.skepsun.kototoro.backups.webdav.WebDavBackupCatalog
import org.skepsun.kototoro.backups.webdav.WebDavResource
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One WebDAV directory in memory. Every stored file is a second newer than the one before it. */
internal class FakeWebDavServer : AutoCloseable {

    private class Stored(val bytes: ByteArray, val modified: Long)

    private val http = MockWebServer()
    private val files = Collections.synchronizedMap(LinkedHashMap<String, Stored>())
    private var clock = 1_700_000_000_000L

    /** `METHOD name`, in the order the requests arrived. */
    val requests: MutableList<String> = Collections.synchronizedList(ArrayList())

    /** Runs before a request is answered; a returned response replaces the regular one. */
    @Volatile
    var intercept: (method: String, name: String) -> MockResponse? = { _, _ -> null }

    val url: String get() = http.url("/dav/").toString()
    val names: List<String> get() = synchronized(files) { files.keys.toList() }

    init {
        http.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.path.orEmpty().substringAfterLast('/')
                val method = request.method.orEmpty()
                requests += "$method $name"
                intercept(method, name)?.let { return it }
                return when (method) {
                    "PROPFIND" -> MockResponse().setResponseCode(207).setBody(listing())
                    "PUT" -> MockResponse().setResponseCode(201).also { put(name, request.body.readByteArray()) }
                    "GET" -> files[name]?.let { MockResponse().setBody(Buffer().write(it.bytes)) }
                        ?: MockResponse().setResponseCode(404)
                    "DELETE" -> MockResponse().setResponseCode(if (files.remove(name) != null) 204 else 404)
                    else -> MockResponse().setResponseCode(405)
                }
            }
        }
        http.start()
    }

    /** Files the listing does not show yet. */
    val hidden: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** Stores a file that is older than all the others, as one that shows up late does. */
    fun putOldest(name: String, bytes: ByteArray) = synchronized(files) {
        files[name] = Stored(bytes, (files.values.minOfOrNull { it.modified } ?: clock) - 1000)
    }

    fun put(name: String, bytes: ByteArray) {
        synchronized(files) {
            clock += 1000
            files.remove(name)
            files[name] = Stored(bytes, clock)
        }
    }

    /** Stores what a device outside the test uploaded. */
    fun putBackup(
        version: Int,
        library: Collection<String>,
        namespace: RemoteNamespace = ownRemoteNamespace,
    ): String {
        val name = WebDavBackupCatalog.remoteName(version, namespace, "20261228-0000%02d".format(version % 60))
        put(name, archive(library, namespace))
        return name
    }

    fun putDamaged(version: Int, namespace: RemoteNamespace = ownRemoteNamespace): String {
        val name = putBackup(version, List(200) { "work-$it" }, namespace)
        val bytes = checkNotNull(files[name]).bytes
        put(name, bytes.copyOf(bytes.size / 2))
        return name
    }

    /** Without a length, as from a server that ends the body by closing the connection. */
    fun cutAfterFirstSection(name: String): MockResponse {
        val bytes = checkNotNull(files[name]).bytes
        val secondEntry = bytes.toString(Charsets.ISO_8859_1).indexOf("PK\u0003\u0004", startIndex = 4)
        return MockResponse()
            .setBody(Buffer().write(bytes, 0, secondEntry))
            .removeHeader("Content-Length")
            .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
    }

    fun remove(name: String) {
        files.remove(name)
    }

    fun bytes(name: String): ByteArray = checkNotNull(files[name]).bytes

    fun library(name: String): Set<String> = readLibrary(checkNotNull(files[name]).bytes)

    /** Everything a device could still get from the server. */
    fun everything(): Set<String> = names.flatMapTo(LinkedHashSet()) { name ->
        runCatching { library(name) }.getOrDefault(emptySet())
    }

    fun newest(namespace: RemoteNamespace = ownRemoteNamespace): String = own(namespace).last()

    fun own(namespace: RemoteNamespace = ownRemoteNamespace): List<String> {
        val resources = synchronized(files) { files.map { WebDavResource(it.key, it.value.modified, 1) } }
        return WebDavBackupCatalog.classify(resources).filter { it.namespace == namespace }.map { it.name }.asReversed()
    }

    private fun listing(): String = buildString {
        val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        date.timeZone = TimeZone.getTimeZone("GMT")
        append("<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\">")
        synchronized(files) {
            for ((name, file) in files) {
                if (name in hidden) continue
                append("<D:response><D:href>/dav/$name</D:href><D:propstat><D:prop><D:getlastmodified>")
                append(date.format(Date(file.modified)))
                append("</D:getlastmodified><D:getcontentlength>${file.bytes.size}</D:getcontentlength>")
                append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
            }
        }
        append("</D:multistatus>")
    }

    override fun close() = http.shutdown()

    companion object {

        fun archive(library: Collection<String>, namespace: RemoteNamespace = ownRemoteNamespace): ByteArray {
            val appId = if (namespace == RemoteNamespace.PURE) "org.skepsun.kototoro.pure" else "org.skepsun.kototoro"
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry(BackupSection.INDEX.entryName))
                val index = """[{"app_id":"$appId","app_version":1,"semantic_schema_version":4,"created_at":1}]"""
                zip.write(index.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(BackupSection.FAVOURITES.entryName))
                zip.write(library.joinToString(",", "[", "]") { "\"$it\"" }.toByteArray())
                zip.closeEntry()
            }
            return output.toByteArray()
        }

        fun readLibrary(bytes: ByteArray): Set<String> = ZipInputStream(bytes.inputStream()).use(::readLibrary)

        fun readLibrary(zip: ZipInputStream): Set<String> {
            while (true) {
                val entry = zip.nextEntry ?: return emptySet()
                if (entry.name == BackupSection.FAVOURITES.entryName) {
                    return zip.readBytes().decodeToString().removeSurrounding("[", "]").split(',')
                        .map { it.trim('"') }.filterTo(LinkedHashSet()) { it.isNotEmpty() }
                }
            }
        }
    }
}
