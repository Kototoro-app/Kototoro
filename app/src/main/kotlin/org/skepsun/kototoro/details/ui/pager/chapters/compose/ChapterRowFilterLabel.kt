package org.skepsun.kototoro.details.ui.pager.chapters.compose

/** Keep provenance in mixed directories, including when separate origins use identical branch names. */
internal fun chapterRowFilterLabel(checked: List<String?>, mergeRepeated: Boolean, sourceIds: Sequence<String>): String? {
    val branch = checked.singleOrNull()?.takeIf(String::isNotBlank) ?: return null
    return branch.takeIf { !mergeRepeated && sourceIds.distinct().take(2).count() == 1 }
}
