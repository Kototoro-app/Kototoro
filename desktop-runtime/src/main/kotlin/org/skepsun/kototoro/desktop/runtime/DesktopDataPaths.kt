package org.skepsun.kototoro.desktop.runtime

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Platform-owned persistent data; no database or image is stored in a temporary/build directory by default. */
class DesktopDataPaths private constructor(val root: Path) {
    val database: Path = root.resolve("kototoro.db")
    val images: Path = root.resolve("images")
    val preferences: Path = root.resolve("preferences")

    /** The bounded source diagnostics; the storage page counts it as its own slice. */
    val logs: Path = root.resolve("logs")

    /** Android's `getAppBackupDir`: the periodical local backups, named like the phone writes them. */
    val backups: Path = root.resolve("backups")

    /** Which remote backups are in [database]; it stays on this computer and must not outlive the database. */
    val webDavSyncState: Path = root.resolve("webdav_sync_state.json")

    /** Source site icons, fetched once per source the way Android's `favicon_cache` does. */
    val favicons: Path = root.resolve("favicons")

    companion object {
        /** Pure selection, with injectable environment/home for tests; does not create directories. */
        fun defaultRoot(
            environment: Map<String, String> = System.getenv(),
            userHome: String = System.getProperty("user.home"),
            osName: String = System.getProperty("os.name"),
        ): Path {
            val home = Path.of(userHome)
            require(home.isAbsolute) { "User home must be absolute" }
            when (DesktopPlatform.detect(osName)) {
                DesktopPlatform.MACOS -> return home.resolve("Library/Application Support/Kototoro")
                DesktopPlatform.WINDOWS -> Unit
                else -> return home.resolve(".kototoro")
            }
            val configured = environment["LOCALAPPDATA"]?.takeIf(String::isNotBlank)
            val local = configured?.let(Path::of) ?: home.resolve("AppData").resolve("Local")
            require(local.isAbsolute) { "LOCALAPPDATA must be absolute" }
            return local.resolve("Kototoro").normalize()
        }

        fun create(root: Path = defaultRoot()): DesktopDataPaths {
            val absolute = root.toAbsolutePath().normalize()
            Files.createDirectories(absolute)
            require(Files.isDirectory(absolute, LinkOption.NOFOLLOW_LINKS)) {
                "Desktop data directory must be a real directory"
            }
            return DesktopDataPaths(absolute.toRealPath())
        }
    }
}
