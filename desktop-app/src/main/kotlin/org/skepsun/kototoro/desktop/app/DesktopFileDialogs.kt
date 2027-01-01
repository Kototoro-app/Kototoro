package org.skepsun.kototoro.desktop.app

import java.awt.FileDialog
import java.awt.Frame
import java.awt.Window
import java.io.File
import java.io.FilenameFilter
import javax.swing.JFileChooser

/**
 * The host's file pickers, in one place so every screen opens the same window.
 *
 * Files go through [java.awt.FileDialog]: the toolkit hands the call to the platform, so Windows draws its own
 * Explorer dialog instead of Swing's Metal chooser. The native dialog has no "Files of type" combo, so the accepted
 * extensions are offered as the name-field wildcard (Windows opens with that pattern preselected) and repeated in a
 * [FilenameFilter] for the platforms whose dialog honours it.
 *
 * Directories keep [JFileChooser]: AWT has no folder mode on Windows (`apple.awt.fileDialogForDirectories` is a macOS
 * key), so the directory pickers stay as they were rather than losing the ability to select a folder.
 */
internal object DesktopFileDialogs {

    /** Opens only the files explicitly selected by the user, including multi-part dictionary imports. */
    fun openFiles(title: String): List<File> = FileDialog(owner(), title, FileDialog.LOAD).run {
        try {
            isMultipleMode = true
            isVisible = true
            files.toList()
        } finally {
            dispose()
        }
    }

    /** Opens a file; null when the user cancels, so the caller's flow does nothing. */
    fun openFile(title: String, vararg extensions: String): File? =
        showNative(title, FileDialog.LOAD, null, extensions.toList())

    /** Asks where to save; [suggestedName] fills the name field the way the old pre-filled file did. */
    fun saveFile(title: String, suggestedName: String, vararg extensions: String): File? =
        showNative(title, FileDialog.SAVE, suggestedName, extensions.toList())

    /** Opens a folder; null when the user cancels. */
    fun chooseDirectory(title: String, initial: File? = null): File? = showDirectory(title, initial, save = false)

    /** Opens a folder behind a "Save" button, which is what the download exports ask for. */
    fun chooseSaveDirectory(title: String, initial: File? = null): File? = showDirectory(title, initial, save = true)

    private fun showNative(title: String, mode: Int, suggestedName: String?, extensions: List<String>): File? {
        val dialog = FileDialog(owner(), title, mode).apply {
            if (suggestedName != null) {
                file = suggestedName
            } else if (extensions.isNotEmpty()) {
                // One wildcard keeps the native filter list to a single row; several are joined the way Windows expects.
                file = extensions.joinToString(";") { "*.$it" }
            }
            if (extensions.isNotEmpty()) {
                filenameFilter = FilenameFilter { _, name ->
                    extensions.any { name.endsWith(".$it", ignoreCase = true) }
                }
            }
            isVisible = true
        }
        val name = dialog.file
        val directory = dialog.directory
        dialog.dispose()
        return if (name.isNullOrEmpty() || directory.isNullOrEmpty()) null else File(directory, name)
    }

    private fun showDirectory(title: String, initial: File?, save: Boolean): File? {
        val chooser = JFileChooser().apply {
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            dialogTitle = title
            if (initial != null) selectedFile = initial
        }
        val result = if (save) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
        return if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    /** The application window the dialog belongs to; a modal native dialog disables it while it is open. */
    private fun owner(): Frame? = Window.getWindows().filterIsInstance<Frame>().firstOrNull { it.isVisible }
}
