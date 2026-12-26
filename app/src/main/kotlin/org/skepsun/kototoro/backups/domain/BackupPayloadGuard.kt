package org.skepsun.kototoro.backups.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.decodeFromString
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.data.model.BackupIndex
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

object BackupPayloadGuard {

    class UnexpectedBackupFormatException : IllegalArgumentException(
        "The selected file is not a Kototoro or Kotatsu backup: it has no readable backup index.",
    )

    class MissingAnchorContentsException(
        val operation: String,
        val anchorIds: List<Long>,
    ) : IllegalStateException(
        "Refusing $operation: backup has work state with missing anchor manga: " +
            anchorIds.joinToString(),
    )

    /** A backup whose entries expand past what a real library writes, refused before it is held in memory. */
    class OversizedBackupException(detail: String) : IllegalArgumentException("Refusing oversized backup: $detail")

    data class Inspection(
        val sectionBytes: Map<BackupSection, Int>,
        val unknownEntries: Map<String, Int>,
    ) {
        fun describe(): String {
            val known = BackupSection.entries
                .filter { it in sectionBytes }
                .joinToString { section -> "${section.name}:${sectionBytes.getValue(section)}b" }
            val unknown = unknownEntries.entries.joinToString { (name, bytes) -> "$name:${bytes}b" }
            return listOf(known, unknown)
                .filter { it.isNotBlank() }
                .joinToString()
        }
    }

    fun inspect(file: File): Inspection {
        val sectionBytes = LinkedHashMap<BackupSection, Int>()
        val unknownEntries = LinkedHashMap<String, Int>()
        ZipInputStream(file.inputStream()).use { input ->
            var entry = input.nextEntry
            var entries = 0
            while (entry != null) {
                if (++entries > MAX_ENTRIES) throw OversizedBackupException("more than $MAX_ENTRIES entries")
                val bytes = input.countEntryBytes(entry.name).toInt()
                val section = BackupSection.of(entry)
                if (section != null) {
                    sectionBytes[section] = bytes
                } else {
                    unknownEntries[entry.name] = bytes
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
        return Inspection(sectionBytes, unknownEntries)
    }

    fun requireRestorableWorkSnapshot(
        file: File,
        operation: String,
    ): Inspection {
        return inspect(file).also { inspection ->
            if (inspection.isIdentityOnlyWorkSnapshot()) {
                throw IllegalStateException(
                    "Refusing $operation: backup snapshot contains entity identity data but no work " +
                        "favourites, history, or statistics. This incomplete snapshot would clear local user state.",
                )
            }
            validateWorkSnapshotSemantics(file, operation)
        }
    }

    /**
     * Detects which kind of backup [file] is. A file without a readable backup index is not a
     * Kototoro/Kotatsu backup at all.
     */
    fun detectRestoreFormat(file: File): BackupRestoreFormat {
        val index = readBackupIndex(file) ?: throw UnexpectedBackupFormatException()
        return if (
            index.appId.isKototoroApplicationId() &&
            index.semanticSchemaVersion >= BackupIndex.LEGACY_SEMANTIC_SCHEMA_BOUNDARY
        ) {
            BackupRestoreFormat.KOTOTORO_CURRENT
        } else {
            BackupRestoreFormat.KOTATSU_OR_LEGACY_KOTOTORO
        }
    }

    /** Which Kototoro wrote [file], as its index says; null when no Kototoro did. */
    fun detectEdition(file: File): BackupEdition? = BackupEdition.ofAppId(readBackupIndex(file)?.appId)

    private fun String.isKototoroApplicationId(): Boolean {
        return this in KOTOTORO_APPLICATION_IDS
    }

    private fun readBackupIndex(file: File): BackupIndex? {
        ZipInputStream(file.inputStream()).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                if (BackupSection.of(entry) == BackupSection.INDEX) {
                    return runCatching {
                        json.decodeFromString<List<BackupIndex>>(
                            input.readEntryBytes(entry.name, MAX_INDEX_BYTES).decodeToString(),
                        ).single()
                    }.getOrNull()
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
        return null
    }

    private fun validateWorkSnapshotSemantics(file: File, operation: String) {
        val sections = readJsonSections(file)
        val hasWorkState = sections[BackupSection.WORK_FAVOURITES].hasItems() ||
            sections[BackupSection.WORK_HISTORY].hasItems() ||
            sections[BackupSection.WORK_STATS].hasItems()
        if (!hasWorkState) {
            return
        }

        val categoryIds = sections[BackupSection.CATEGORIES].ids("category_id")
        val favouriteCategoryIds = sections[BackupSection.WORK_FAVOURITES].ids("category_id")
        val missingCategoryIds = favouriteCategoryIds - categoryIds
        if (missingCategoryIds.isNotEmpty()) {
            throw IllegalStateException(
                "Refusing $operation: backup snapshot has work favourites with missing category ids: " +
                    missingCategoryIds.take(MAX_REPORTED_IDS).joinToString(),
            )
        }

        val activeFavouriteWithoutAnchor = sections[BackupSection.WORK_FAVOURITES]
            .orEmpty()
            .firstOrNull { item ->
                item.long("deleted_at") == 0L && item.longOrNull("anchor_manga_id") == null
            }
        if (activeFavouriteWithoutAnchor != null) {
            throw IllegalStateException(
                "Refusing $operation: backup has an active work favourite without anchor manga " +
                    "for entity_id=${activeFavouriteWithoutAnchor.long("entity_id")}.",
            )
        }

        // Legacy WORK_* rows are restored onto their `anchor_manga_id` manga, so only the
        // anchors matter; entity ids / sync ids no longer carry identity and are not checked.
        val contentIds = sections[BackupSection.CONTENTS].ids("id")
        val anchorIds = sections[BackupSection.WORK_FAVOURITES].activeIds("anchor_manga_id") +
            sections[BackupSection.WORK_HISTORY].activeIds("anchor_manga_id") +
            sections[BackupSection.WORK_STATS].ids("anchor_manga_id")
        val missingAnchorIds = anchorIds - contentIds
        if (missingAnchorIds.isNotEmpty()) {
            throw MissingAnchorContentsException(
                operation = operation,
                anchorIds = missingAnchorIds.take(MAX_REPORTED_IDS),
            )
        }
    }

    private fun readJsonSections(file: File): Map<BackupSection, JsonArray> {
        val sections = LinkedHashMap<BackupSection, JsonArray>()
        ZipInputStream(file.inputStream()).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                val section = BackupSection.of(entry)
                if (section in SEMANTIC_GUARD_SECTIONS) {
                    val text = input.readEntryBytes(entry.name, MAX_SECTION_BYTES).decodeToString()
                    sections[section!!] = runCatching {
                        json.parseToJsonElement(text).jsonArray
                    }.getOrElse { error ->
                        throw IllegalStateException("Refusing backup snapshot inspection: invalid JSON in ${section.entryName}.", error)
                    }
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
        return sections
    }

    /** Counts the current entry's uncompressed bytes without holding them, refusing more than a section may have. */
    private fun ZipInputStream.countEntryBytes(name: String): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) return total
            total += read
            if (total > MAX_SECTION_BYTES) throw OversizedBackupException("$name expands past $MAX_SECTION_BYTES bytes")
        }
    }

    /** The current entry's bytes, refusing to grow past [limit] however small the compressed entry is. */
    private fun ZipInputStream.readEntryBytes(name: String, limit: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = read(buffer)
            if (read < 0) return output.toByteArray()
            if (output.size() + read > limit) throw OversizedBackupException("$name expands past $limit bytes")
            output.write(buffer, 0, read)
        }
    }

    private fun JsonArray?.hasItems(): Boolean = this != null && isNotEmpty()

    private fun JsonArray?.ids(name: String): Set<Long> {
        if (this == null) return emptySet()
        return mapNotNullTo(LinkedHashSet()) { it.longOrNull(name)?.takeIf { id -> id != 0L } }
    }

    private fun JsonArray?.activeIds(name: String): Set<Long> {
        if (this == null) return emptySet()
        return mapNotNullTo(LinkedHashSet()) { item ->
            item.longOrNull(name)
                ?.takeIf { id -> id != 0L && item.long("deleted_at") == 0L }
        }
    }

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())

    private fun JsonElement.long(name: String): Long = longOrNull(name) ?: 0L

    private fun JsonElement.longOrNull(name: String): Long? {
        return (this as? JsonObject)
            ?.get(name)
            ?.jsonPrimitive
            ?.let { primitive ->
                primitive.contentOrNull?.toLongOrNull()
                    ?: primitive.intOrNull?.toLong()
            }
    }

    private fun JsonElement.string(name: String): String {
        return (this as? JsonObject)
            ?.get(name)
            ?.jsonPrimitive
            ?.contentOrNull
            .orEmpty()
    }

    private fun JsonElement.string(vararg names: String): String {
        return names.firstNotNullOfOrNull { name ->
            (this as? JsonObject)
                ?.get(name)
                ?.jsonPrimitive
                ?.contentOrNull
        }.orEmpty()
    }

    private fun Inspection.isIdentityOnlyWorkSnapshot(): Boolean {
        val hasAuthoritativeIdentity = bytesOf(BackupSection.ENTITY_GRAPH_ENTITIES) > EMPTY_JSON_ARRAY_BYTES &&
            bytesOf(BackupSection.ENTITY_GRAPH_BINDINGS) > EMPTY_JSON_ARRAY_BYTES
        if (!hasAuthoritativeIdentity) {
            return false
        }
        return bytesOf(BackupSection.WORK_HISTORY) <= EMPTY_JSON_ARRAY_BYTES &&
            bytesOf(BackupSection.WORK_FAVOURITES) <= EMPTY_JSON_ARRAY_BYTES &&
            bytesOf(BackupSection.WORK_STATS) <= EMPTY_JSON_ARRAY_BYTES &&
            bytesOf(BackupSection.HISTORY) <= EMPTY_JSON_ARRAY_BYTES &&
            bytesOf(BackupSection.FAVOURITES) <= EMPTY_JSON_ARRAY_BYTES &&
            bytesOf(BackupSection.STATS) <= EMPTY_JSON_ARRAY_BYTES
    }

    private fun Inspection.bytesOf(section: BackupSection): Int {
        return sectionBytes[section] ?: 0
    }

    private const val EMPTY_JSON_ARRAY_BYTES = 2
    private const val MAX_REPORTED_IDS = 8
    /** Far above a real library: the index is one small object, a section a few tens of MiB at most. */
    private const val MAX_ENTRIES = 10_000
    private const val MAX_INDEX_BYTES = 1L shl 20
    private const val MAX_SECTION_BYTES = 128L shl 20
    private val KOTOTORO_APPLICATION_IDS = setOf(
        "org.skepsun.kototoro",
        "org.skepsun.kototoro.debug",
        "org.skepsun.kototoro.nightly",
        "org.skepsun.kototoro.pure",
        "org.skepsun.kototoro.pure.debug",
        "org.skepsun.kototoro.pure.nightly",
    )
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val SEMANTIC_GUARD_SECTIONS = setOf(
        BackupSection.CATEGORIES,
        BackupSection.CONTENTS,
        BackupSection.WORK_HISTORY,
        BackupSection.WORK_FAVOURITES,
        BackupSection.WORK_STATS,
    )
}
