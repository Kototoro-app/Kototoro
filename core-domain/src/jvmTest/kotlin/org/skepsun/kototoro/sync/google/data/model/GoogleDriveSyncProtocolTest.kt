package org.skepsun.kototoro.sync.google.data.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncCodec
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncMerger

class GoogleDriveSyncProtocolTest {

    @Test
    fun `ComicK binding preserves raw HID through wire schema 2`() {
        val owner = SyncContent(12, "Source title", url = "/entry", publicUrl = "/entry",
            rating = 0f, isNsfw = false, coverUrl = "", source = "MIHON_123")
        val rawHid = "A8b_C0d-"
        val binding = SyncTrackingBinding(owner, service = 11, remoteId = 123456789L, updatedAt = 10,
            item = SyncTrackingCatalogItem("Linked title", updatedAt = 10, remoteHid = rawHid))
        val encoded = GoogleDriveSyncCodec.encode(GoogleDriveSyncSnapshot(trackingBindings = listOf(binding)))
        val decoded = GoogleDriveSyncCodec.decode(encoded).trackingBindings.single()
        // SyncContent has no value equality, so compare the owner by its identity.
        assertEquals(binding.identity, decoded.identity)
        assertEquals(binding.copy(owner = decoded.owner), decoded)
        assertEquals(rawHid, decoded.item?.toEntity(11, 123456789L)?.remoteHid)
    }

    @Test
    fun `tracking bindings stay an additive field of wire schema 2`() {
        val empty = GoogleDriveSyncSnapshot()
        assertEquals(2, GoogleDriveSyncCodec.decode(GoogleDriveSyncCodec.encode(empty)).schemaVersion)
        val owner = SyncContent(12, "Source title", url = "/entry", publicUrl = "/entry",
            rating = 0f, isNsfw = false, coverUrl = "", source = "MIHON_123")
        val manual = SyncTrackingBinding(owner, service = 2, remoteId = 91, updatedAt = 10,
            item = SyncTrackingCatalogItem("Linked title", updatedAt = 10))
        val snapshot = GoogleDriveSyncSnapshot(trackingBindings = listOf(manual))
        val encoded = GoogleDriveSyncCodec.encode(snapshot)
        // A released client only accepts schema 2 and ignores unknown keys; bumping it would stop its sync entirely.
        val probe = GoogleDriveSyncCodec.json.parseToJsonElement(encoded.decodeToString()).jsonObject
        assertEquals(2, probe["schema"]?.jsonPrimitive?.intOrNull)
        assertTrue(GoogleDriveSyncSnapshot.isSupportedProtocol(2, GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3, 1))
        val olderReader = GoogleDriveSyncCodec.json.decodeFromString(
            GoogleDriveSyncSnapshot.serializer(),
            JsonObject(probe - "tracking_bindings" + ("unknown_future_field" to JsonPrimitive(1))).toString(),
        )
        assertTrue(olderReader.trackingBindings.isEmpty())
        val linked = GoogleDriveSyncCodec.decode(encoded)
        assertEquals(2, linked.schemaVersion)
        assertEquals("Linked title", linked.trackingBindings.single().item?.title)
        val tombstone = manual.copy(remoteId = null)
        val merged = GoogleDriveSyncMerger.mergeSnapshots(linked, GoogleDriveSyncSnapshot(trackingBindings = listOf(tombstone)))
        assertNull(merged.trackingBindings.single().remoteId, "an explicit removal wins on the same millisecond")
        assertNull(merged.trackingBindings.single().item)
        assertEquals(2, GoogleDriveSyncCodec.decode(GoogleDriveSyncCodec.encode(merged)).schemaVersion)
        // A snapshot written by a client that dropped the field keeps the other side's bindings in the merge.
        val strippedByOldClient = GoogleDriveSyncSnapshot(history = emptyList())
        assertEquals(1, GoogleDriveSyncMerger.mergeSnapshots(linked, strippedByOldClient).trackingBindings.size)
        assertFalse(GoogleDriveSyncSnapshot.isSupportedProtocol(3, GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3, 1))
    }

	@Test
	fun `accepts current content v3 snapshots`() {
		assertTrue(
			GoogleDriveSyncSnapshot.isSupportedProtocol(
				schemaVersion = GoogleDriveSyncSnapshot.SCHEMA_VERSION,
				namespace = GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3,
				semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
			),
		)
	}

	@Test
	fun `accepts work v2 snapshots written by versions before 2_2_0`() {
		assertTrue(
			GoogleDriveSyncSnapshot.isSupportedProtocol(
				schemaVersion = GoogleDriveSyncSnapshot.WORK_V2_SCHEMA_VERSION,
				namespace = GoogleDriveSyncSnapshot.NAMESPACE_WORK_V2,
				semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
			),
		)
	}

	@Test
	fun `rejects snapshots without protocol markers`() {
		assertFalse(GoogleDriveSyncSnapshot.isSupportedProtocol(null, null, null))
		assertFalse(
			GoogleDriveSyncSnapshot.isSupportedProtocol(
				schemaVersion = GoogleDriveSyncSnapshot.WORK_V2_SCHEMA_VERSION,
				namespace = null,
				semanticSchemaVersion = null,
			),
		)
	}

	@Test
	fun `rejects content v3 namespace with the old schema version`() {
		assertFalse(
			GoogleDriveSyncSnapshot.isSupportedProtocol(
				schemaVersion = GoogleDriveSyncSnapshot.WORK_V2_SCHEMA_VERSION,
				namespace = GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3,
				semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
			),
		)
	}
}
