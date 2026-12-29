package org.skepsun.kototoro.sourcescore

import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.model.SourceNsfwOverrides
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreEligibility
import org.skepsun.kototoro.sourcescore.domain.sourceMediumOf

/**
 * Pure leaves out the page with the score settings (`PureSettingsPolicy`), and nothing may be measured, downloaded or
 * reordered that the reader cannot turn off or clear. The classes are compiled into both editions and do nothing there.
 */
object SourceScoreFeature {
    val isAvailable: Boolean get() = !EditionProfile.isPure
}

/** Under what a source's scores are filed. Ranking and health hints use this and nothing else. */
data class SourceScoreIdentity(val name: String, val medium: SourceMedium, val isAdult: Boolean)

/**
 * Null for media that are not scored. Adult follows the scoring rule, not the one for display: marking an adult source
 * as safe does not make its public score show up without the adult switch.
 */
fun ContentSource.scoreIdentity(
    overrides: SourceNsfwOverrideSet = SourceNsfwOverrides.current,
): SourceScoreIdentity? {
    val contentType = getContentType().name
    val medium = sourceMediumOf(contentType) ?: return null
    return SourceScoreIdentity(name, medium, SourceScoreEligibility.isAdult(name, contentType, overrides))
}
