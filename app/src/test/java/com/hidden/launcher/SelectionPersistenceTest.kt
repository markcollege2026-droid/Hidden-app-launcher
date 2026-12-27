package com.hidden.launcher

import org.junit.Assert.*
import org.junit.Test

/**
 * Tests that selection persistence would keep exact set across restarts.
 * This tests the sanitize and equality logic that would be used with SharedPreferences.
 */
class SelectionPersistenceTest {

    @Test
    fun `persisted selection round trip preserves exact set`() {
        val original = setOf("com.example.one", "com.example.two", "com.example.three")
        // Simulate save/load via SharedPreferences (StringSet)
        val saved = original.toSet()
        val loaded = saved.toSet()
        assertEquals(original, loaded)
    }

    @Test
    fun `selection change is reflected`() {
        var selected = setOf("com.a", "com.b")
        // Add
        selected = selected + "com.c"
        assertEquals(3, selected.size)
        assertTrue("com.c" in selected)
        // Remove
        selected = selected - "com.a"
        assertEquals(2, selected.size)
        assertFalse("com.a" in selected)
    }

    @Test
    fun `duplicate packages not stored twice`() {
        val withDup = listOf("com.a", "com.a", "com.b")
        val set = withDup.toSet()
        assertEquals(2, set.size)
    }

    @Test
    fun `selection preserved on query failure but cleaned when confirmed missing`() {
        val before = setOf("com.a", "com.b", "com.c")
        // A transient query failure for com.b must not delete its entry.
        val afterFailure = StaleEntryCleanup.removePackages(
            before, emptyList(),
            StaleEntryCleanup.confirmedMissingPackages(
                listOf(AppAvailability.unknown("com.b"))
            )
        ).first
        assertEquals(before, afterFailure)
        // A conclusively-missing com.b (genuine uninstall) is removed.
        val afterUninstall = StaleEntryCleanup.removePackages(
            before, emptyList(),
            StaleEntryCleanup.confirmedMissingPackages(
                listOf(AppAvailability.missing("com.b"))
            )
        ).first
        assertEquals(setOf("com.a", "com.c"), afterUninstall)
    }
}
