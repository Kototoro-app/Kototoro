package org.skepsun.kototoro.backups.domain

import android.content.Context
import androidx.annotation.CheckResult
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import java.io.File
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupUtils {

    private const val DIR_BACKUPS = "backups"
    private const val PURE_NAME_PREFIX = "kototoro_pure"
    private const val PURE_DATE_PREFIX = "pure-"
    private val EXPORT_TARGETS = setOf("mihon", "aniyomi", "usagi", "kotatsu")
    private val dateTimeFormat = SimpleDateFormat("yyyyMMdd-HHmm")

    @CheckResult
    fun createTempFile(context: Context): File {
        val dir = getAppBackupDir(context)
        dir.mkdirs()
        return File(dir, generateFileName(context))
    }

    fun getAppBackupDir(context: Context) = context.run {
        getExternalFilesDir(DIR_BACKUPS) ?: File(filesDir, DIR_BACKUPS)
    }

    /** Both editions may save into the same folder; each one lists and trims only its own files. */
    fun isWrittenBy(edition: BackupEdition, fileName: String): Boolean =
        fileName.startsWith(PURE_NAME_PREFIX) == (edition == BackupEdition.PURE)

    /** Exports for other apps end in a date as well. They are neither a backup of this library nor ours to trim. */
    fun isExportForOtherApp(fileName: String): Boolean =
        fileName.substringBeforeLast('_').substringAfterLast('_', "") in EXPORT_TARGETS

    fun parseBackupDateTime(fileName: String): Date? = try {
        dateTimeFormat.parse(
            fileName.substringAfterLast('_').substringBefore('.').removePrefix(PURE_DATE_PREFIX),
        )
    } catch (e: ParseException) {
        e.printStackTraceDebug()
        null
    }

    fun generateFileName(context: Context): String = if (EditionProfile.isPure) {
        pureFileName(Date())
    } else {
        buildString {
            append(context.getString(R.string.app_name).replace(' ', '_').lowercase(Locale.ROOT))
            append('_')
            append(dateTimeFormat.format(Date()))
            append(".bk.zip")
        }
    }

    /**
     * Released full apps trim every file in the folder that ends in `_yyyyMMdd-HHmm`; the hyphen after "pure" keeps
     * these out of their reach.
     */
    internal fun pureFileName(date: Date) = PURE_NAME_PREFIX.substringBeforeLast('_') + "_" + PURE_DATE_PREFIX +
        dateTimeFormat.format(date) + ".bk.zip"

    fun generateMihonBackupFileName(context: Context) = buildString {
        append(context.getString(R.string.app_name).replace(' ', '_').lowercase(Locale.ROOT))
        append("_mihon_")
        append(dateTimeFormat.format(Date()))
        append(".tachibk")
    }

    fun generateAniyomiBackupFileName(context: Context) = buildString {
        append(context.getString(R.string.app_name).replace(' ', '_').lowercase(Locale.ROOT))
        append("_aniyomi_")
        append(dateTimeFormat.format(Date()))
        append(".aniyomibk")
    }

    fun generateUsagiBackupFileName(context: Context) = buildString {
        append(context.getString(R.string.app_name).replace(' ', '_').lowercase(Locale.ROOT))
        append("_usagi_")
        append(dateTimeFormat.format(Date()))
        append(".bk.zip")
    }

    fun generateKotatsuBackupFileName(context: Context) = buildString {
        append(context.getString(R.string.app_name).replace(' ', '_').lowercase(Locale.ROOT))
        append("_kotatsu_")
        append(dateTimeFormat.format(Date()))
        append(".bk.zip")
    }
}
