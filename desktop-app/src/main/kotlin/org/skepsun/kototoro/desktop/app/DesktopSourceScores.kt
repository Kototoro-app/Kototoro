package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import org.skepsun.kototoro.core.library.sourcescore.ScoreKeyStore
import org.skepsun.kototoro.core.library.sourcescore.ScorePreferences
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreHost
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.time.ZoneId

internal class DesktopSourceScores(session: DesktopSession) : AutoCloseable {
    private val client = HttpClient(Java) {
        followRedirects = false
        install(HttpTimeout) { requestTimeoutMillis = 15_000 }
    }
    private val root = session.storage.paths.root
    private val credentials by lazy { desktopScoreCredentialStore(root) }
    private val keys = ScoreKeyStore(
        load = { credentials.read() },
        create = {
            ByteArray(32).also { SecureRandom().nextBytes(it) }.toHexString().also { credentials.write(it) }
        },
        remove = { credentials.clear() },
    )
    private val preferences = object : ScorePreferences {
        private val dir = root.resolve("source-score")
        private val cache = mutableMapOf<String, String?>()

        @Synchronized
        override fun read(key: String): String? {
            if (key !in cache) {
                val path = dir.resolve(key)
                cache[key] = runCatching { if (Files.isRegularFile(path)) Files.readString(path) else null }.getOrNull()
            }
            return cache[key]
        }

        @Synchronized
        override fun write(key: String, value: String?): Boolean = runCatching {
            Files.createDirectories(dir)
            val path = dir.resolve(key)
            if (value == null) Files.deleteIfExists(path) else {
                val temp = dir.resolve("$key.tmp")
                Files.writeString(temp, value)
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
            cache[key] = value
            true
        }.getOrDefault(false)
    }

    val host = SourceScoreHost(session.storage.database, SourceScoreApi(client), preferences, keys,
        ZoneId.systemDefault().id, session::sourceNsfwOverrides)

    override fun close() {
        host.close()
        client.close()
    }
}
