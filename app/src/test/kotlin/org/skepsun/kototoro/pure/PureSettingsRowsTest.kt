package org.skepsun.kototoro.pure

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.settings.DataCleanupRow
import org.skepsun.kototoro.core.ui.settings.DataCleanupSection
import org.skepsun.kototoro.local.data.StorageContentKind
import org.skepsun.kototoro.settings.compose.BackupExportTarget
import org.skepsun.kototoro.settings.compose.backupExportTargets
import org.skepsun.kototoro.settings.compose.forEdition
import org.skepsun.kototoro.settings.sources.extensionInstallBehaviorTypes
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourceKind
import org.skepsun.kototoro.settings.storage.directories.contentDirectoryKinds

/** What the settings pages shared with the full app leave out in Pure. */
class PureSettingsRowsTest {

    @Test
    fun `install behavior covers only the extension types pure supports`() {
        extensionInstallBehaviorTypes(isPure = true) shouldContainExactly
            listOf(UnifiedSourceKind.MIHON, UnifiedSourceKind.JAR)
        extensionInstallBehaviorTypes(isPure = false) shouldContainExactly listOf(
            UnifiedSourceKind.LEGADO,
            UnifiedSourceKind.LNREADER,
            UnifiedSourceKind.TVBOX,
            UnifiedSourceKind.JS,
            UnifiedSourceKind.MIHON,
            UnifiedSourceKind.ANIYOMI,
            UnifiedSourceKind.IREADER,
            UnifiedSourceKind.JAR,
            UnifiedSourceKind.CLOUDSTREAM,
        )
    }

    @Test
    fun `data cleanup drops novel, video and AI rows`() {
        val sections = listOf(
            section("local_storage", "clear_local_manga", "clear_local_novels", "clear_local_videos"),
            section(
                "cache", "clear_pages_cache", "clear_novel_cache", "clear_video_cache", "clear_video_proxy_cache",
                "clear_torrent_cache", "clear_danmaku_cache", "clear_tts_cache", "clear_super_resolution_cache",
                "clear_network_cache",
            ),
        )

        sections.forEdition(isPure = true).map { section -> section.rows.map { it.key } } shouldContainExactly listOf(
            listOf("clear_local_manga"),
            listOf("clear_pages_cache", "clear_network_cache"),
        )
        sections.forEdition(isPure = false) shouldBe sections
    }

    @Test
    fun `backup export and content directories keep what pure has`() {
        backupExportTargets(isPure = true) shouldContainExactly
            listOf(BackupExportTarget.KOTATSU, BackupExportTarget.MIHON, BackupExportTarget.USAGI)
        backupExportTargets(isPure = false) shouldContainExactly BackupExportTarget.entries
        contentDirectoryKinds(isPure = true) shouldContainExactly listOf(StorageContentKind.MANGA)
        contentDirectoryKinds(isPure = false) shouldContainExactly StorageContentKind.entries
    }

    private fun section(key: String, vararg rows: String) =
        DataCleanupSection(key = key, title = key, rows = rows.map { DataCleanupRow(it, it) })
}
