package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.lan.LanProgressExchange

/** Desktop half of the iOS Simulator fixture; defaults to loopback, with explicit on-link opt-in. */
object IosLanRoomPeerFixture {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        require(args.size in 5..7 && args.size != 6 && args[4] in setOf("seed", "replay"))
        val first = args[4] == "seed"
        val path = Path.of(args[3])
        require(Files.exists(path) != first) { "Expected a new database for seed and an existing fixture for replay" }
        val identity = KeyStore.getInstance("PKCS12")
        val password = "testfixture".toCharArray()
        Files.newInputStream(Path.of(args[0])).use { identity.load(it, password) }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(identity, password)
        val peerPin = args[1].hexToByteArray().also { require(it.size == 32) }
        val port = args[2].toInt().also { require(it in 1..65535) }
        val db = Room.databaseBuilder<MangaDatabase>(name = path.toString())
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val dao = db.getHistoryDao()
            if (first) {
                listOf("rewind", "deleted", "ios-incoming", "jvm-incoming", "unmatched").forEachIndexed { i, name ->
                    db.getMangaDao().upsert(work(501L + i, name))
                }
                dao.upsertSync(SyncHistory(501, 10, 100, chapterId = 9, furthestChapterId = 9).toEntity())
                dao.upsertSync(SyncHistory(502, 10, 100, chapterId = 7, deletedAt = 310).toEntity())
                dao.upsertSync(SyncHistory(503, 10, 280, chapterId = 77).toEntity())
                dao.upsertSync(SyncHistory(505, 10, 155, chapterId = 2).toEntity())
            }
            val store = LibraryLanProgressSync(db)
            val sources = setOf("LAN_FIXTURE")
            val transport = LanTlsPeerTransport(keys.keyManagers, peerPin)
            var imported: LanProgressImportResult? = null
            val socket = if (args.size == 7) {
                DesktopLanLocalLink.available().single { it.address == args[5] }.connect(args[6], port)
            } else {
                Socket(InetAddress.getByName("127.0.0.1"), port)
            }
            socket.use { tcp ->
                transport.authenticate(tcp, initiator = true).use { channel ->
                    LanProgressExchange.exchange(channel, true, { store.exportBatches(sources) }) {
                        imported = store.importBatches(it, sources)
                    }
                }
            }
            check(imported == LanProgressImportResult(if (first) 2 else 0, unchanged = if (first) 1 else 4)) { "Unexpected JVM result: $imported" }
            val rewind = requireNotNull(dao.find(501))
            check(rewind.chapterId == 3L && rewind.updatedAt == 300L && rewind.furthestChapterId == 9L)
            check(dao.find(502) == null && dao.findIncludingDeleted(502)?.deletedAt == 310L)
            val added = requireNotNull(dao.find(504))
            check(added.chapterId == 8L && added.updatedAt == 250L)
            check(dao.find(1) == null && dao.find(4) == null)
            println("PASS JVM " + args[4] + ": " + imported?.changed + " changed; rewind, tombstone and local IDs preserved")
        } finally {
            db.close()
        }
    }

    private fun work(id: Long, name: String) = MangaEntity(
        id = id, title = name, altTitles = null, url = "/$name", publicUrl = "https://example.org/$name",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
        state = null, authors = null, source = "LAN_FIXTURE",
    )
}
