package org.skepsun.kototoro.reader.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import java.util.Locale

/** A tree document that was newly allocated by its provider, not an existing user's file. */
internal fun ContentResolver.createNewPageDocument(directory: Uri, mime: String, name: String): Uri? = runCatching {
    val parentId = DocumentsContract.getDocumentId(directory)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(directory, parentId)
    val existing = query(
        children,
        arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
        null, null, null,
    )?.use { cursor ->
        // A partial listing (e.g. a remote provider still loading) cannot protect existing files.
        if (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
            cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR)
        ) return@use null
        val items = mutableListOf<PageExportEntry>()
        while (cursor.moveToNext()) {
            val id = cursor.getString(0) ?: return@use null
            val displayName = cursor.getString(1) ?: return@use null
            items.add(PageExportEntry(id, displayName))
        }
        items
    } ?: return@runCatching null
    val selected = availablePageExportName(name, existing.map { it.name }) ?: return@runCatching null
    // SAF creates a new document; the provider may further adjust the name. Never open a previously
    // listed document ID for automatic writes even if a provider incorrectly returns that ID.
    val result = DocumentsContract.createDocument(this, directory, mime, selected) ?: return@runCatching null
    result.takeIf {
        val id = DocumentsContract.getDocumentId(it)
        it.authority == directory.authority && pageExportResultIsNew(id, parentId, existing)
    }
}.onFailure { it.printStackTraceDebug() }.getOrNull()

internal data class PageExportEntry(val id: String, val name: String)

internal fun pageExportResultIsNew(id: String, parentId: String, existing: List<PageExportEntry>): Boolean =
    id.isNotEmpty() && id != parentId && existing.none { it.id == id }

internal fun availablePageExportName(desired: String, existing: Iterable<String>): String? {
    val names = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    if (desired.lowercase(Locale.ROOT) !in names) return desired
    val base = desired.substringBeforeLast('.')
    val extension = desired.substringAfterLast('.', "").takeIf { desired.contains('.') }?.let { ".$it" }.orEmpty()
    return (1..10_000).asSequence().map { "$base ($it)$extension" }.firstOrNull {
        it.lowercase(Locale.ROOT) !in names
    }
}
