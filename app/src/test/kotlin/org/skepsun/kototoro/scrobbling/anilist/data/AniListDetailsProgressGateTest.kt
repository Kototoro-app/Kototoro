package org.skepsun.kototoro.scrobbling.anilist.data

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.AniListSyncResult
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

class AniListDetailsProgressGateTest {
    @Test
    fun `disabled manual sync cannot call account storage, database or network`() = runTest {
        val settings = mockk<AppSettings> { every { trackerTwoWayProgressEnabled } returns false }
        val gateway = AniListDetailsProgressGateway(
            baseClient = mockk(),
            storage = mockk(),
            malStorage = mockk(),
            kitsuStorage = mockk(),
            shikimoriStorage = mockk(),
            bangumiStorage = mockk(),
            database = mockk(),
            settings = settings,
        )
        for (service in listOf(ScrobblerService.ANILIST, ScrobblerService.MAL)) {
            val target = AniListDetailsProgressGateway.Target(1L, 2, null, service, "MANGA")
            gateway.supports(target) shouldBe false
            gateway.importedCompletion(target) shouldBe null
            gateway.sync(target, null) { error("No current-target check while disabled") } shouldBe AniListSyncResult.Stale
            gateway.sync(target, mockk()) { error("No stale confirmation can run while disabled") } shouldBe AniListSyncResult.Stale
        }
    }
}
