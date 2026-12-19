package org.skepsun.kototoro.list.ui.compose

/** The loaded, selectable keys only. Lazy layout indices can include headers and placeholders. */
class ContentSelectionOrder(
    keys: Collection<Long>,
    // Folded history cards remain selected, even though a drag must skip them.
    private val validKeys: Set<Long>? = null,
) {
    val ids = keys.toList()
    private val positions = ids.withIndex().associate { it.value to it.index }

    fun position(id: Long): Int? = positions[id]

    fun reconcile(selection: Set<Long>): Set<Long> {
        val valid = validKeys ?: positions.keys
        return if (selection.all(valid::contains)) selection else selection.intersect(valid)
    }

    fun extends(previous: ContentSelectionOrder): Boolean =
        this === previous || ids.size >= previous.ids.size && previous.ids.indices.all { ids[it] == previous.ids[it] }
}

/**
 * One gesture. [before] is immutable, [result] starts with its contents. Only the two moving
 * boundaries are visited, even for a very long range. The caller owns publication and commit.
 */
class ContentRangeSelection(
    private val before: Set<Long>,
    private val result: MutableSet<Long>,
    order: ContentSelectionOrder,
    anchorId: Long,
    private val onAdditionChanged: (Long, Boolean) -> Unit = { _, _ -> },
) {
    private val anchor = requireNotNull(order.position(anchorId))
    private val adding = anchorId !in before
    private var low = anchor
    private var high = anchor - 1
    private var current = order
    private var turn = anchor

    fun accept(order: ContentSelectionOrder): Boolean {
        if (!order.extends(current)) return false
        current = order
        return true
    }

    fun moveTo(id: Long, onAnchorRow: Boolean = false): Boolean {
        val position = current.position(id) ?: return false
        // A horizontal sweep can turn into a vertical drag at either end. Keep the part
        // already swept on the first row until the pointer comes back to that row.
        if (onAnchorRow) turn = position
        val from = minOf(anchor, position, turn)
        val to = maxOf(anchor, position, turn)
        var changed = false
        fun update(index: Int, restore: Boolean) {
            val key = current.ids[index]
            val select = if (restore) key in before else adding
            val applied = if (select) result.add(key) else result.remove(key)
            if (applied && adding) onAdditionChanged(key, select)
            changed = changed || applied
        }
        while (low < from) update(low++, true)
        while (high > to) update(high--, true)
        while (low > from) update(--low, false)
        while (high < to) update(++high, false)
        return changed
    }

    fun cancel(order: ContentSelectionOrder): Set<Long> = order.reconcile(before)
}

fun selectionScrollSpeed(y: Float, top: Float, bottom: Float, zone: Float): Float {
    val edge = minOf(zone, (bottom - top) / 2f)
    if (edge <= 0f) return 0f
    val up = (1f - (y - top) / edge).coerceIn(0f, 1f)
    val down = (1f - (bottom - y) / edge).coerceIn(0f, 1f)
    return down * down - up * up
}
