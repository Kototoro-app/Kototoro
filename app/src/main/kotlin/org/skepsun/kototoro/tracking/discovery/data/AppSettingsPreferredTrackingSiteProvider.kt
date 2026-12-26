package org.skepsun.kototoro.tracking.discovery.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.PreferredTrackingSiteProvider
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppSettingsPreferredTrackingSiteProvider @Inject constructor(
    private val settings: AppSettings,
) : PreferredTrackingSiteProvider {

    override val preferredSite: Flow<ScrobblerService> = settings.observe(AppSettings.KEY_PREFERRED_TRACKING_SITE)
        .map { resolvePreferredSite(settings.preferredTrackingSite) }

    override fun getPreferredSite(): ScrobblerService = resolvePreferredSite(settings.preferredTrackingSite)

    override fun setPreferredSite(service: ScrobblerService) {
        settings.preferredTrackingSite = resolvePreferredSite(service)
    }

    private fun resolvePreferredSite(service: ScrobblerService): ScrobblerService {
        if (EditionProfile.isPure && !service.publicSite.supports("MANGA")) {
            return PURE_FALLBACK_SITE
        }
        return service
    }

    private companion object {
        val PURE_FALLBACK_SITE = ScrobblerService.BANGUMI
    }
}
