package org.skepsun.kototoro.history.domain

/**
 * The text naming a history row's last opened chapter, or null when the cache knows neither a name nor a number.
 * [numberLabel] localises a bare number ("Chapter 12", "Episode 3"); it is skipped when the name already says it.
 */
fun historyChapterLabel(
    title: String?,
    number: Float,
    volume: Int,
    numberLabel: (volume: Int?, number: String) -> String,
): String? {
    val name = title?.trim()?.takeIf { it.isNotEmpty() }
    val digits = number.takeIf { it > 0f && it.isFinite() }?.toString()?.removeSuffix(".0") ?: return name
    val label = numberLabel(volume.takeIf { it > 0 }, digits)
    if (name == null) return label
    val alreadyNumbered = Regex("""(?<![\d.])0*${Regex.escape(digits)}(?!\d|\.\d)""").containsMatchIn(name)
    return if (alreadyNumbered) name else "$label · $name"
}
