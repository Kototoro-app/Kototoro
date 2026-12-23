package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.parsers.model.Content

/** Checks the actual work returned by a source and the chapter snapshot stored in the database. */
internal object MigrationTargetValidation {

    private fun sameUrl(first: Content, second: Content): Boolean =
        (first.url.isNotBlank() && first.url == second.url) ||
            (first.publicUrl.isNotBlank() && first.publicUrl == second.publicUrl)

    fun isSameWork(first: Content, second: Content, allowCanonicalId: Boolean = false): Boolean {
        if (first.source.name != second.source.name) return false
        if (first.id != second.id) return allowCanonicalId && sameUrl(first, second)
        // Display rows can omit their URLs. When both declare an identity, require agreement.
        val firstKnown = first.url.isNotBlank() || first.publicUrl.isNotBlank()
        val secondKnown = second.url.isNotBlank() || second.publicUrl.isNotBlank()
        return !firstKnown || !secondKnown || sameUrl(first, second)
    }

    fun requireSameWork(first: Content, second: Content, allowCanonicalId: Boolean = false) {
        require(isSameWork(first, second, allowCanonicalId)) { "The source returned a different work" }
    }

    fun requireSelection(old: Content, target: Content) {
        require(old.source.name != target.source.name) { "Select a work from another source" }
        val oldFamily = old.source.getContentType().contentFamily()
        val targetFamily = target.source.getContentType().contentFamily()
        require(oldFamily == ContentTypeFamily.OTHER || targetFamily == ContentTypeFamily.OTHER ||
            oldFamily == targetFamily) { "The target has a different content type" }
    }

    fun requireDistinctBatch(pairs: List<Pair<Content, Content>>) {
        val originals = pairs.map { it.first }
        val usedTargets = mutableListOf<Content>()
        for ((origin, target) in pairs) {
            requireSelection(origin, target)
            require(originals.none { isSameWork(it, target, allowCanonicalId = true) }) {
                "A migration target is another original work in the batch"
            }
            require(usedTargets.none { isSameWork(it, target, allowCanonicalId = true) }) {
                "More than one original work has the same migration target"
            }
            usedTargets += target
        }
    }

    fun requireTarget(target: Content) {
        val chapters = target.chapters.orEmpty()
        require(chapters.isNotEmpty()) { "The target has no available chapters or episodes" }
        require(chapters.all { it.source.name == target.source.name }) { "The target contains chapters from another source" }
        require(chapters.map { it.id }.distinct().size == chapters.size) { "The target has duplicate chapter IDs" }
    }

    fun requirePersistedTarget(requested: Content, persisted: Content) {
        requireTarget(persisted)
        val persistedIds = persisted.chapters.orEmpty().mapTo(HashSet()) { it.id }
        require(requested.chapters.orEmpty().mapTo(HashSet()) { it.id } == persistedIds) {
            "The target chapter list could not be saved completely"
        }
    }

    fun requireMappedReferences(plan: MigrationPlan, target: Content) {
        plan.requireMappedReferences(target.chapters.orEmpty().mapTo(HashSet()) { it.id })
    }
}
