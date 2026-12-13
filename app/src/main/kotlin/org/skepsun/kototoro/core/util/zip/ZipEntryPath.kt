package org.skepsun.kototoro.core.util.zip

import okio.Path
import okio.Path.Companion.toPath

// Okio ZIP file systems always use a slash root, including on Windows.
internal val ZIP_ROOT_PATH = "/".toPath()

internal fun String.toZipEntryPath(): Path = ("/" + replace('\\', '/').trimStart('/')).toPath()

/** URI fragments and ZipInputStream entry names are relative to the archive root. */
internal fun Path.zipEntryName(): String = toString().replace('\\', '/').trimStart('/')
