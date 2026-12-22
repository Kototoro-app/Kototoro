package org.skepsun.kototoro.extensions.runtime

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object LocalApkExtensionSupport {

    private const val EXTENSIONS_DIR = "extensions"
    private const val LOAD_CACHE_DIR = "extension_apk_cache"

    private val archiveIndexes = LocalArchivePackageIndex()

    private fun managedExtensionsDirOrNull(context: Context, ecosystem: String): File? {
        val base = context.filesDir ?: return null
        if (base.path.isNullOrEmpty()) return null
        return File(File(base, EXTENSIONS_DIR), ecosystem)
    }

    fun getManagedExtensionsDir(context: Context, ecosystem: String): File {
        val directory = managedExtensionsDirOrNull(context, ecosystem)
            ?: throw IOException("Application files directory is unavailable")
        directory.mkdirs()
        return directory
    }

    fun findLocalApkFiles(context: Context, ecosystem: String): List<File> {
        val root = managedExtensionsDirOrNull(context, ecosystem) ?: return emptyList()
        val children = root.listFiles().orEmpty()
        val directApks = children.filter { it.isFile && it.extension.equals("apk", ignoreCase = true) }
        val nestedApks = children.filter { it.isDirectory }.mapNotNull { dir ->
            val preferred = File(dir, "${dir.name}.apk")
            when {
                preferred.isFile -> preferred
                else -> dir.listFiles()
                    ?.firstOrNull { it.isFile && it.extension.equals("apk", ignoreCase = true) }
            }
        }
        return (directApks + nestedApks).distinctBy { it.absolutePath }
    }

    fun getLocalArchivePackages(
        context: Context,
        pkgManager: PackageManager,
        ecosystem: String,
    ): List<PackageInfo> {
        return localArchiveEntries(context, pkgManager, ecosystem).map { it.second }
    }

    fun getLocalArchivePackageInfoOrNull(
        context: Context,
        pkgManager: PackageManager,
        ecosystem: String,
        packageName: String,
    ): PackageInfo? {
        val root = managedExtensionsDirOrNull(context, ecosystem) ?: return null
        // Managed APKs are stored as `<package>.apk` or `<package>/<package>.apk`, so the usual lookup
        // needs a single archive parse instead of a walk over every archive of the ecosystem.
        directApkCandidates(root, packageName).firstNotNullOfOrNull { apkFile ->
            when {
                !apkFile.isFile -> null
                else -> ExternalExtensionLoaderSupport.getPackageArchiveInfoOrNull(pkgManager, apkFile)
                    ?.takeIf { it.packageName == packageName }
            }
        }?.let { return it }
        // Unusual file layouts still resolve, but the directory is parsed once per change, not per call.
        return localArchiveEntries(context, pkgManager, ecosystem)
            .firstOrNull { entry -> entry.second.packageName == packageName }
            ?.second
    }

    private fun localArchiveEntries(
        context: Context,
        pkgManager: PackageManager,
        ecosystem: String,
    ): List<Pair<File, PackageInfo>> {
        return archiveIndexes.entries(
            key = ecosystem,
            apkFiles = findLocalApkFiles(context, ecosystem),
            parse = { apkFile -> ExternalExtensionLoaderSupport.getPackageArchiveInfoOrNull(pkgManager, apkFile) },
        )
    }

    internal fun directApkCandidates(root: File, packageName: String): List<File> = listOf(
        File(File(root, packageName), "$packageName.apk"),
        File(root, "$packageName.apk"),
    )

    fun prepareLoadableApkPath(
        context: Context,
        ecosystem: String,
        pkgName: String,
        sourcePath: String,
    ): String {
        val sourceFile = File(sourcePath)
        if (!sourceFile.exists()) {
            return sourcePath
        }

        val cacheRoot = File(context.codeCacheDir, LOAD_CACHE_DIR).apply { mkdirs() }
        val targetFile = File(cacheRoot, "$ecosystem-$pkgName.apk")

        if (
            targetFile.exists() &&
            targetFile.length() == sourceFile.length() &&
            targetFile.lastModified() == sourceFile.lastModified()
        ) {
            return targetFile.absolutePath
        }

        val tempFile = File(cacheRoot, "$ecosystem-$pkgName.apk.tmp")
        if (tempFile.exists()) {
            tempFile.delete()
        }

        sourceFile.copyTo(tempFile, overwrite = true)
        tempFile.setLastModified(sourceFile.lastModified())
        tempFile.setReadOnly()

        if (targetFile.exists()) {
            targetFile.delete()
        }

        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            targetFile.setLastModified(sourceFile.lastModified())
            targetFile.setReadOnly()
            tempFile.delete()
        }

        return targetFile.absolutePath
    }

    fun storeManagedApk(
        context: Context,
        ecosystem: String,
        packageName: String,
        sourceFile: File,
    ): File {
        if (!sourceFile.isFile) {
            throw IOException("Downloaded extension APK is missing: $sourceFile")
        }
        val managedRoot = getManagedExtensionsDir(context, ecosystem)
        val targetDir = File(managedRoot, packageName).apply { mkdirs() }
        val targetFile = File(targetDir, "$packageName.apk")
        replaceManagedApkAtomically(sourceFile, targetFile)
        // Older archives may live directly under the ecosystem directory (for example an IReader
        // repository id copied in by hand). The new nested archive is the authoritative managed copy.
        val directArchive = File(managedRoot, "$packageName.apk")
        if (directArchive.exists() && directArchive.absoluteFile != targetFile.absoluteFile) {
            directArchive.setWritable(true)
            directArchive.delete()
        }
        archiveIndexes.invalidate(ecosystem)
        invalidateLoadCache(context, ecosystem, packageName)
        return targetFile
    }

    /**
     * Replaces [targetFile] only after the complete new archive was written next to it. The previous
     * archive is moved aside and restored if the replacement fails, so a failed update never leaves a
     * partial APK or loses the working managed copy.
     */
    internal fun replaceManagedApkAtomically(sourceFile: File, targetFile: File): File {
        val directory = targetFile.parentFile
            ?: throw IOException("Managed APK has no parent directory: $targetFile")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Unable to create managed APK directory: $directory")
        }
        val tempFile = File(directory, "${targetFile.name}.tmp")
        val backupFile = File(directory, "${targetFile.name}.bak")
        deleteWritable(tempFile)
        deleteWritable(backupFile)

        try {
            FileOutputStream(tempFile).use { output ->
                sourceFile.inputStream().use { input -> input.copyTo(output) }
                output.fd.sync()
            }
            tempFile.setLastModified(sourceFile.lastModified())
            tempFile.setReadOnly()

            val hadPrevious = targetFile.exists()
            if (hadPrevious && !targetFile.renameTo(backupFile)) {
                throw IOException("Unable to back up managed APK: $targetFile")
            }
            if (!tempFile.renameTo(targetFile)) {
                if (hadPrevious && backupFile.exists()) {
                    restoreBackup(backupFile, targetFile)
                }
                throw IOException("Unable to install managed APK: $targetFile")
            }
            deleteWritable(backupFile)
            return targetFile
        } catch (error: Throwable) {
            deleteWritable(tempFile)
            if (!targetFile.exists() && backupFile.exists()) {
                restoreBackup(backupFile, targetFile)
            }
            if (error is IOException) {
                throw error
            }
            throw IOException("Unable to store managed APK: $targetFile", error)
        }
    }

    private fun restoreBackup(backupFile: File, targetFile: File) {
        backupFile.setWritable(true)
        if (backupFile.renameTo(targetFile)) {
            return
        }
        backupFile.copyTo(targetFile, overwrite = true)
        deleteWritable(backupFile)
    }

    private fun deleteWritable(file: File) {
        if (!file.exists()) return
        file.setWritable(true)
        file.delete()
    }

    fun isManagedLocalPackage(
        context: Context,
        ecosystem: String,
        sourcePath: String?,
    ): Boolean {
        if (sourcePath.isNullOrBlank()) {
            return false
        }
        val root = managedExtensionsDirOrNull(context, ecosystem) ?: return false
        return File(sourcePath).isWithin(root)
    }

    fun deleteManagedLocalPackage(
        context: Context,
        ecosystem: String,
        packageName: String,
    ): Boolean {
        val root = managedExtensionsDirOrNull(context, ecosystem) ?: return false
        // The archive name is not always the package name: IReader repositories store APKs under their
        // `ireader-<lang>-<name>` id while the archive declares `ireader.<name>.<lang>`, and APKs copied in by
        // hand keep their own file names. Match the parsed package too, or the delete finds nothing and falls
        // through to a system uninstall of a package the system never had.
        val archives = localArchiveEntries(context, context.packageManager, ecosystem)
            .map { (file, info) -> file to info.packageName }
        var deleted = false
        managedDeletionTargets(root, packageName, archives).forEach { target ->
            deleted = (if (target.isDirectory) target.deleteRecursively() else target.delete()) || deleted
        }
        val cacheNames = buildSet {
            add(packageName)
            archives.forEach { (file, archivePackage) ->
                if (archivePackage == packageName || file.nameWithoutExtension.equals(packageName, ignoreCase = true)) {
                    add(archivePackage)
                    add(file.nameWithoutExtension)
                }
            }
        }
        cacheNames.forEach { name -> invalidateLoadCache(context, ecosystem, name) }
        archiveIndexes.invalidate(ecosystem)
        return deleted
    }

    fun invalidateLoadCache(context: Context, ecosystem: String, packageName: String) {
        val cacheDir = context.codeCacheDir ?: return
        if (cacheDir.path.isNullOrEmpty()) return
        val targetFile = File(File(cacheDir, LOAD_CACHE_DIR), "$ecosystem-$packageName.apk")
        deleteWritable(targetFile)
    }

    /** Files and per-package directories under [root] that hold [packageName], by archive name or parsed package. */
    internal fun managedDeletionTargets(
        root: File,
        packageName: String,
        archives: List<Pair<File, String>>,
    ): List<File> {
        val rootFile = root.absoluteFile
        val targets = LinkedHashSet<File>()
        rootFile.listFiles().orEmpty().forEach { child ->
            when {
                child.isDirectory && child.name.equals(packageName, ignoreCase = true) -> targets += child
                child.isFile && child.extension.equals("apk", ignoreCase = true) &&
                    archiveNameMatches(child, packageName) -> targets += child
            }
        }
        archives.filter { (_, archivePackage) -> archivePackage == packageName }.forEach { (apk, _) ->
            val apkFile = apk.absoluteFile
            val parent = apkFile.parentFile
            targets += if (parent != null && parent.parentFile == rootFile) parent else apkFile
        }
        return targets.toList()
    }

    private fun File.isWithin(root: File): Boolean {
        val filePath = runCatching { canonicalPath }.getOrElse { absolutePath }
        val rootPath = runCatching { root.canonicalPath }.getOrElse { root.absolutePath }
        return filePath.startsWith(rootPath)
    }

    private fun archiveNameMatches(file: File, packageName: String): Boolean {
        return file.nameWithoutExtension.equals(packageName, ignoreCase = true)
    }
}
