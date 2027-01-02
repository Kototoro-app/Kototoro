package org.skepsun.kototoro.ios

import org.skepsun.kototoro.core.library.WebDavUploadLog
import platform.Foundation.NSDictionary
import platform.Foundation.NSMutableDictionary
import platform.Foundation.dictionaryWithContentsOfFile
import platform.Foundation.setValue
import platform.Foundation.writeToFile

/** Uploaded backup names in a property list beside the database, since they are about that library. */
internal fun iosWebDavUploadLog(databasePath: String): WebDavUploadLog {
    val path = "$databasePath.webdav-uploads.plist"
    return WebDavUploadLog(
        load = {
            (NSDictionary.dictionaryWithContentsOfFile(path)?.get(KEY_NAMES) as? String)
                .orEmpty().lines().filter { it.isNotEmpty() }
        },
        save = { names ->
            val dictionary = NSMutableDictionary()
            dictionary.setValue(names.joinToString("\n"), forKey = KEY_NAMES)
            // A failed write only costs knowledge after a restart, so it must not stop the backup.
            dictionary.writeToFile(path, atomically = true)
        },
    )
}

private const val KEY_NAMES = "names"
