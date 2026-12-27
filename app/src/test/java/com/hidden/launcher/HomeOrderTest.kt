package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {

    private val ids = listOf("app:a", "app:b", "group:g1", "app:c")

    @Test
    fun `move before and after target`() {
        assertEquals(
            listOf("app:c", "app:a", "app:b", "group:g1"),
            HomeOrder.move(ids, "app:c", "app:a", before = true)
        )
        assertEquals(
            listOf("app:b", "group:g1", "app:c", "app:a"),
            HomeOrder.move(ids, "app:a", "app:c", before = false)
        )
        // Group tiles reorder like apps.
        assertEquals(
            listOf("group:g1", "app:a", "app:b", "app:c"),
            HomeOrder.move(ids, "group:g1", "app:a", before = true)
        )
    }

    @Test
    fun `adjacent move swaps`() {
        assertEquals(
            listOf("app:b", "app:a", "group:g1", "app:c"),
            HomeOrder.move(ids, "app:b", "app:a", before = true)
        )
    }

    @Test
    fun `no-op moves return original order`() {
        assertEquals(ids, HomeOrder.move(ids, "app:a", "app:a", before = true))
        // Already immediately before target.
        assertEquals(ids, HomeOrder.move(ids, "app:a", "app:b", before = true))
        // Already immediately after target.
        assertEquals(ids, HomeOrder.move(ids, "app:b", "app:a", before = false))
        // Unknown ids never corrupt the order.
        assertEquals(ids, HomeOrder.move(ids, "app:missing", "app:a", before = true))
        assertEquals(ids, HomeOrder.move(ids, "app:a", "app:missing", before = false))
    }

    @Test
    fun `drop zone splits tile into edge center edge`() {
        assertEquals(HomeOrder.DropZone.BEFORE, HomeOrder.dropZone(0f, 100))
        assertEquals(HomeOrder.DropZone.BEFORE, HomeOrder.dropZone(29f, 100))
        assertEquals(HomeOrder.DropZone.GROUP, HomeOrder.dropZone(30f, 100))
        assertEquals(HomeOrder.DropZone.GROUP, HomeOrder.dropZone(50f, 100))
        assertEquals(HomeOrder.DropZone.GROUP, HomeOrder.dropZone(70f, 100))
        assertEquals(HomeOrder.DropZone.AFTER, HomeOrder.dropZone(71f, 100))
        assertEquals(HomeOrder.DropZone.AFTER, HomeOrder.dropZone(100f, 100))
        // Degenerate width falls back to grouping, never reorder.
        assertEquals(HomeOrder.DropZone.GROUP, HomeOrder.dropZone(0f, 0))
    }

    @Test
    fun `applyOrder puts listed first and keeps unlisted in incoming order`() {
        val items = listOf("app:a", "app:b", "group:g1", "app:c")
        assertEquals(
            listOf("app:c", "app:a", "app:b", "group:g1"),
            HomeOrder.applyOrder(items, listOf("app:c", "app:a")) { it }
        )
        assertEquals(items, HomeOrder.applyOrder(items, emptyList()) { it })
        // Stale identifiers in the saved order are ignored.
        assertEquals(
            listOf("app:b", "app:a", "group:g1", "app:c"),
            HomeOrder.applyOrder(items, listOf("app:gone", "app:b")) { it }
        )
    }
}
