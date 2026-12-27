package com.hidden.launcher

/**
 * Manual home-grid ordering (SortMode.MANUAL) and the drop-zone rule that
 * lets one drag gesture mean two things:
 *
 * - Drop on the CENTER of a tile  -> group / add / merge (existing behavior)
 * - Drop on the LEFT EDGE         -> reorder: insert before that tile
 * - Drop on the RIGHT EDGE        -> reorder: insert after that tile
 *
 * Pure logic, unit-tested; adapters only translate DragEvent coordinates.
 */
object HomeOrder {

    enum class DropZone { BEFORE, GROUP, AFTER }

    /** Fraction of tile width on each side that counts as a reorder edge. */
    const val EDGE_FRACTION = 0.3f

    fun dropZone(x: Float, width: Int): DropZone {
        if (width <= 0) return DropZone.GROUP
        val fraction = x / width
        return when {
            fraction < EDGE_FRACTION -> DropZone.BEFORE
            fraction > 1f - EDGE_FRACTION -> DropZone.AFTER
            else -> DropZone.GROUP
        }
    }

    /**
     * Inside an open folder there is no grouping action, so the whole tile
     * splits in half: left half inserts before, right half after.
     */
    fun insertBefore(x: Float, width: Int): Boolean = width <= 0 || x < width / 2f

    /**
     * Move [draggedId] to just before/after [targetId] in [ids].
     * Returns the new order, or [ids] unchanged when the move is a no-op
     * (same tile, already in place, or either id unknown).
     */
    fun move(
        ids: List<String>,
        draggedId: String,
        targetId: String,
        before: Boolean
    ): List<String> {
        if (draggedId == targetId) return ids
        if (draggedId !in ids || targetId !in ids) return ids
        val without = ids.filterNot { it == draggedId }
        val targetIndex = without.indexOf(targetId)
        val insertAt = if (before) targetIndex else targetIndex + 1
        val result = without.toMutableList().apply { add(insertAt, draggedId) }
        return if (result == ids) ids else result
    }

    /**
     * Order [items] by their position in [manualOrder] (identifiers);
     * items missing from the manual order (newly selected/grouped) keep
     * their incoming relative order after the ordered ones.
     */
    fun <T> applyOrder(
        items: List<T>,
        manualOrder: List<String>,
        identifier: (T) -> String
    ): List<T> {
        if (manualOrder.isEmpty()) return items
        val rank = manualOrder.withIndex().associate { (index, id) -> id to index }
        // sortedBy is stable: unknown items (MAX_VALUE) keep incoming order.
        return items.sortedBy { rank[identifier(it)] ?: Int.MAX_VALUE }
    }
}
