package org.skepsun.kototoro.desktop.app

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest

/** Packaged builds load only a verified absolute application resource, never a searched library. */
internal class DesktopLanNative private constructor(private val root: Path?, private val developerMode: Boolean) {
    fun available(): Boolean = bundledFile()?.let { verify(it) != null } ?: developerMode

    fun load() {
        val library = bundledFile()
        if (library == null) {
            if (!developerMode) throw UnsatisfiedLinkError("LAN pairing is not bundled")
            System.loadLibrary("kototoro_lan_pairing")
            return
        }
        val safe = verify(library) ?: throw UnsatisfiedLinkError("Invalid bundled LAN pairing component")
        System.load(safe.toString())
    }

    internal fun verifiedPath(): Path? = bundledFile()?.let(::verify)

    private fun bundledFile(): Path? {
        if (root == null) return null
        val dir = root.resolve("lan-pairing")
        // A malformed directory must not silently fall back to the JVM's search path.
        if (!Files.exists(dir, NOFOLLOW_LINKS)) return null
        return dir.resolve(System.mapLibraryName("kototoro_lan_pairing"))
    }

    private fun verify(library: Path): Path? = runCatching {
        val expectedRoot = requireNotNull(root).toRealPath()
        val dir = library.parent
        val receipt = dir.resolve("SHA256")
        require(Files.isDirectory(dir, NOFOLLOW_LINKS) && dir.toRealPath().parent == expectedRoot)
        require(Files.isRegularFile(library, NOFOLLOW_LINKS) && Files.isRegularFile(receipt, NOFOLLOW_LINKS))
        require(Files.size(receipt) <= 66)
        val expected = Files.readString(receipt).trim()
        require(expected.matches(Regex("[0-9a-f]{64}")))
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(library).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        require(digest.digest().toHexString() == expected)
        library.toRealPath(NOFOLLOW_LINKS)
    }.getOrNull()

    companion object {
        fun installed(
            root: String? = System.getProperty("compose.application.resources.dir"),
            developerMode: Boolean = java.lang.Boolean.getBoolean("kototoro.lan.experimental"),
        ): DesktopLanNative = DesktopLanNative(
            root?.let { runCatching { Path.of(it).takeIf(Path::isAbsolute)?.normalize() }.getOrNull() },
            developerMode,
        )
    }
}
