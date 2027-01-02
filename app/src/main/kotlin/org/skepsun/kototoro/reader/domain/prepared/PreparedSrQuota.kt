package org.skepsun.kototoro.reader.domain.prepared

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Stored only under noBackupFilesDir. Lowering quota limits future writes, not existing leases. */
internal class PreparedSrQuota(private val file: File) {
    @Volatile private var cached: Int? = null

    fun get(): Int = cached ?: synchronized(this) {
        cached ?: (if (file.isFile && file.length() in 1..5) {
            file.readText(Charsets.US_ASCII).toIntOrNull()?.takeIf { it in 0..MAX_MB }
        } else null).orZero().also { cached = it }
    }

    @Synchronized fun set(mb: Int) {
        require(mb in 0..MAX_MB)
        val tmp = File.createTempFile("prepared-quota-", ".tmp", file.parentFile)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(mb.toString().toByteArray(Charsets.US_ASCII))
                out.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            cached = mb
        } finally {
            tmp.delete()
        }
    }

    private fun Int?.orZero() = this ?: 0
    companion object { const val MAX_MB = 16_384 }
}
