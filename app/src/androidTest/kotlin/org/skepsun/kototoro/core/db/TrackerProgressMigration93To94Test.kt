package org.skepsun.kototoro.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackerProgressMigration93To94Test {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, MangaDatabase::class.java)

    @Test
    fun upgradePreservesResumeAndManualLinkWithoutInventingProgress() {
        val databaseName = "tracker-progress-test-db"
        helper.createDatabase(databaseName, 93).use { legacy ->
            legacy.execSQL(
                """
                INSERT INTO manga (manga_id, title, url, public_url, rating, nsfw, cover_url, source, content_type)
                VALUES (42, 'Fixture', '/fixture', 'https://example.org/fixture', 0, 0, '', 'FIXTURE', 'VIDEO')
                """.trimIndent(),
            )
            legacy.execSQL(
                """
                INSERT INTO history (manga_id, created_at, updated_at, chapter_id, page, scroll, percent, deleted_at, chapters)
                VALUES (42, 3, 8, 101, 4, 0.25, 0.5, 0, 3)
                """.trimIndent(),
            )
            legacy.execSQL(
                """
                INSERT INTO tracking_site_links (service, remote_id, manga_id, confidence, is_manual, created_at, updated_at)
                VALUES (2, 99, 42, 1, 1, 5, 5)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(
            databaseName, 94, true, *getDatabaseMigrations(instrumentation.targetContext),
        ).use { migrated ->
            migrated.query("SELECT chapter_id, page, scroll, percent, updated_at FROM history WHERE manga_id = 42").use {
                assertTrue(it.moveToFirst())
                assertEquals(101L, it.getLong(0))
                assertEquals(4, it.getInt(1))
                assertEquals(0.25f, it.getFloat(2), 0f)
                assertEquals(0.5f, it.getFloat(3), 0f)
                assertEquals(8L, it.getLong(4))
            }
            migrated.query("SELECT remote_id, is_manual, created_at FROM tracking_site_links WHERE manga_id = 42").use {
                assertTrue(it.moveToFirst())
                assertEquals(99L, it.getLong(0))
                assertEquals(1, it.getInt(1))
                assertEquals(5L, it.getLong(2))
            }
            migrated.query("SELECT COUNT(*) FROM tracker_progress").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        }
    }
}
