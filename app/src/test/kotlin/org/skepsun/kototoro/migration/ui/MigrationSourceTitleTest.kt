package org.skepsun.kototoro.migration.ui

import android.content.Context
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.UnknownContentSource

class MigrationSourceTitleTest {

    @Test
    fun `numeric extension id is shortened behind its ecosystem`() {
        assertEquals("Mihon …0001", unresolvedSourceLabel("MIHON_7000000000000000001"))
        assertEquals("Aniyomi …4321", unresolvedSourceLabel("ANIYOMI_987654321"))
    }

    @Test
    fun `readable names are kept`() {
        assertEquals("MANGADEX", unresolvedSourceLabel("MANGADEX"))
        assertEquals("JSON_TVBOX_site", unresolvedSourceLabel("JSON_TVBOX_site"))
        assertEquals("HENTAI_2READ", unresolvedSourceLabel("HENTAI_2READ"))
        assertEquals("MIHON_42", unresolvedSourceLabel("MIHON_42"))
        assertEquals("_123456789", unresolvedSourceLabel("_123456789"))
    }

    @Test
    fun `an unresolved source prefers the name saved for it`() {
        val context = mockk<Context>(relaxed = true)
        val source = UnknownContentSource
        assertEquals(
            "Test Source (EN)",
            source.migrationTitle(context, mapOf(source.name to "Test Source (EN)")),
        )
        assertEquals(unresolvedSourceLabel(source.name), source.migrationTitle(context, mapOf("MIHON_1" to "Other")))
    }
}
