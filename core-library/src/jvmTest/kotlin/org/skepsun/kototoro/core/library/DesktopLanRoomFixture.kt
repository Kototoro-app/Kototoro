package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.google.data.model.SyncHistory

/** Two-host, foreground test only. Never opens a real profile or calls a cloud service. */
object DesktopLanRoomFixture {
    private const val source = "LAN_FIXTURE"
    private val sections = listOf("rewind", "tombstone", "left-work", "right-work")

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        require(args.size == 4 || args.size == 5)
        val root = Path.of(args[0]).toRealPath()
        require(root.fileName.toString().startsWith("kototoro-desktop-room-fixture-"))
        val listening = args[2] == "listen"
        val initial = args[3] == "seed"
        require(args[2] in setOf("listen", "dial") && args[3] in setOf("seed", "replay"))
        require(args.size == if (initial && !listening) 5 else 4)
        val link = DesktopLanLocalLink.available().single { it.address == args[1] }
        val bin = root.resolve(System.mapLibraryName("kototoro_lan_pairing"))
        if (initial) System.load(bin.toString())
        val pass = "testfixture".toCharArray()
        val identity = KeyStore.getInstance("PKCS12")
        Files.newInputStream(root.resolve("identity.p12")).use { identity.load(it, pass) }
        val path = root.resolve("synthetic.sqlite")
        require(Files.exists(path) != initial)
        val db = Room.databaseBuilder<MangaDatabase>(name = path.toString())
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val base = if (listening) 11L else 101L
            val dao = db.getHistoryDao()
            if (initial) {
                sections.forEachIndexed { i, title -> db.getMangaDao().upsert(work(base + i, title)) }
                fun row(offset: Long, at: Long, chapter: Long, deletedAt: Long = 0, furthest: Long = 0) =
                    SyncHistory(base + offset, 10, at, chapterId = chapter, deletedAt = deletedAt,
                        furthestChapterId = furthest).toEntity()
                dao.upsertSync(row(0, if (listening) 300 else 100, if (listening) 3 else 9, furthest = 9))
                dao.upsertSync(row(1, 100, 7, deletedAt = if (listening) 0 else 310))
                dao.upsertSync(if (listening) row(2, 250, 8) else row(3, 280, 77))
            }
            val session = DesktopLanPeerSession(identity, pass, root.resolve("grants"),
                if (listening) "LAN fixture A" else "LAN fixture B", LibraryLanProgressSync(db)) { setOf(source) }
            val ref = if (initial && !listening) Files.readAllLines(Path.of(args[4])) else emptyList()
            if (initial) {
                val granted = if (listening) {
                    session.showInvite(link, { invite ->
                        Files.writeString(root.resolve("pair-reference"), "${invite.address}\n${invite.port}\n${invite.id}\n${invite.code}\n")
                        println("READY seed pairing")
                    }) { it.name == "LAN fixture B" }
                } else {
                    require(ref.size == 4)
                    session.pairWithCode(link, ref[0], ref[1].toInt(), ref[2], ref[3]) { it.name == "LAN fixture A" }
                }
                check(granted) { "Synthetic pairing did not complete" }
                println("PASS bilateral short-code pairing")
            }
            val peer = session.pairedPins().single()
            val imported = if (listening) {
                session.listenSync(link, peer) { host, port ->
                    Files.writeString(root.resolve("sync-reference"), "$host\n$port\n")
                    println("READY ${args[3]} progress")
                }
            } else {
                // This file can be delivered after pairing, before the receiver's 90 s wait elapses.
                val sync = root.resolve("sync-reference")
                repeat(300) { if (!Files.exists(sync)) kotlinx.coroutines.delay(200) }
                val lines = Files.readAllLines(sync)
                require(lines.size == 2)
                session.connectSync(link, peer, lines[0], lines[1].toInt())
            }
            check(imported == LanProgressImportResult(if (initial) 2 else 0, unchanged = if (initial) 1 else 4)) { "Unexpected import: $imported" }
            val rewind = requireNotNull(dao.find(base))
            check(rewind.chapterId == 3L && rewind.updatedAt == 300L && rewind.furthestChapterId == 9L)
            check(dao.find(base + 1) == null && dao.findIncludingDeleted(base + 1)?.deletedAt == 310L)
            check(dao.find(base + 2)?.let { it.chapterId == 8L && it.updatedAt == 250L } == true)
            check(dao.find(base + 3)?.let { it.chapterId == 77L && it.updatedAt == 280L } == true)
            check(dao.find(if (listening) 101 else 11) == null)
            println("PASS ${args[3]}: ${imported.changed} changed, rewind/tombstone/local IDs verified")
        } finally {
            pass.fill('\u0000')
            db.close()
        }
    }

    private fun work(id: Long, name: String) = MangaEntity(
        id = id, title = name, altTitles = null, url = "/$name", publicUrl = "https://example.org/$name",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
        state = null, authors = null, source = source,
    )
}
