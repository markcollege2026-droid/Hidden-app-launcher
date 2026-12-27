package com.hidden.launcher

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

/**
 * Focused tests for stale (uninstalled) entry cleanup. All paths — uninstall
 * broadcast, normal refresh, manual removal — funnel through StaleEntryCleanup
 * + PrefsHelper.pruneGroups, so testing those pure functions covers the wiring
 * decisions without a PackageManager or SharedPreferences.
 */
class StaleEntryCleanupTest {

    // ---- Uninstall broadcast decision ----

    @Test
    fun `genuine uninstall removes the selected package`() {
        assertTrue(
            StaleEntryCleanup.isGenuineUninstall(Intent.ACTION_PACKAGE_REMOVED, replacing = false)
        )
        val (remaining, _) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.gone"),
            groups = emptyList(),
            toRemove = setOf("com.gone")
        )
        assertEquals(setOf("com.a"), remaining)
    }

    @Test
    fun `package replacement or update preserves the selection`() {
        assertFalse(
            StaleEntryCleanup.isGenuineUninstall(Intent.ACTION_PACKAGE_REMOVED, replacing = true)
        )
        assertFalse(
            StaleEntryCleanup.isGenuineUninstall(Intent.ACTION_PACKAGE_REPLACED, replacing = false)
        )
        assertFalse(
            StaleEntryCleanup.isGenuineUninstall(Intent.ACTION_PACKAGE_CHANGED, replacing = false)
        )
        assertFalse(StaleEntryCleanup.isGenuineUninstall(null, replacing = false))
    }

    // ---- Refresh-time cleanup from existing availability results ----

    @Test
    fun `confirmed missing packages are removed during the existing refresh`() {
        val availability = listOf(
            AppAvailability("com.a", installed = true, enabled = true, launchable = true),
            AppAvailability.missing("com.gone"),
            AppAvailability.missing("com.also.gone")
        )
        val missing = StaleEntryCleanup.confirmedMissingPackages(availability)
        assertEquals(setOf("com.gone", "com.also.gone"), missing)

        val (remaining, _) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.gone", "com.also.gone"),
            groups = emptyList(),
            toRemove = missing
        )
        assertEquals(setOf("com.a"), remaining)
    }

    @Test
    fun `transient and security query errors preserve the selection`() {
        // Only NameNotFoundException is conclusive.
        assertTrue(
            StaleEntryCleanup.availabilityForQueryFailure("com.x", nameNotFound = true)
                .confirmedMissing
        )
        val unknown = StaleEntryCleanup.availabilityForQueryFailure("com.x", nameNotFound = false)
        assertFalse(unknown.confirmedMissing)
        assertTrue(unknown.queryFailed)

        val availability = listOf(
            unknown,
            // Installed but disabled: preserved, just not launchable.
            AppAvailability("com.disabled", installed = true, enabled = false, launchable = false),
            AppAvailability("com.a", installed = true, enabled = true, launchable = true)
        )
        assertTrue(StaleEntryCleanup.confirmedMissingPackages(availability).isEmpty())

        val (remaining, groups) = StaleEntryCleanup.removePackages(
            selected = setOf("com.x", "com.disabled", "com.a"),
            groups = listOf(AppGroup("g1", "G", listOf("com.x", "com.a"))),
            toRemove = StaleEntryCleanup.confirmedMissingPackages(availability)
        )
        assertEquals(setOf("com.x", "com.disabled", "com.a"), remaining)
        assertEquals(1, groups.size)
    }

    @Test
    fun `one package query failure does not block cleanup of others`() {
        val availability = listOf(
            AppAvailability.unknown("com.flaky"),
            AppAvailability.missing("com.gone"),
            AppAvailability("com.a", installed = true, enabled = true, launchable = true)
        )
        val (remaining, _) = StaleEntryCleanup.removePackages(
            selected = setOf("com.flaky", "com.gone", "com.a"),
            groups = emptyList(),
            toRemove = StaleEntryCleanup.confirmedMissingPackages(availability)
        )
        assertEquals(setOf("com.flaky", "com.a"), remaining)
    }

    // ---- Manual removal ----

    @Test
    fun `manual removal works for a missing package`() {
        // Same entry point the long-press dialog uses (PrefsHelper.removeFromLauncher
        // delegates here after reading prefs); the package need not be installed.
        val (remaining, groups) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.gone"),
            groups = listOf(AppGroup("g1", "G", listOf("com.a", "com.gone"))),
            toRemove = setOf("com.gone")
        )
        assertEquals(setOf("com.a"), remaining)
        assertTrue(groups.isEmpty()) // two-member group dissolved
    }

    // ---- Group integrity (shared by manual and automatic removal) ----

    @Test
    fun `removing one app from a group of three leaves the other two grouped`() {
        val (_, groups) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.b", "com.c"),
            groups = listOf(AppGroup("g1", "G", listOf("com.a", "com.b", "com.c"))),
            toRemove = setOf("com.c")
        )
        assertEquals(1, groups.size)
        assertEquals(listOf("com.a", "com.b"), groups[0].packageNames)
    }

    @Test
    fun `removing one app from a group of two dissolves it and leaves a standalone entry`() {
        val (remaining, groups) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.b"),
            groups = listOf(AppGroup("g1", "G", listOf("com.a", "com.b"))),
            toRemove = setOf("com.b")
        )
        assertTrue(groups.isEmpty())
        val displays = listOf(SelectedAppDisplay("com.a", "A", null, true, true))
        val items = PrefsHelper.buildDisplayItems(displays, groups)
        assertEquals(1, items.size)
        assertTrue(items[0] is MainItem.App)
        assertEquals(setOf("com.a"), remaining)
    }

    @Test
    fun `removing an app does not damage unrelated groups`() {
        val unrelated = AppGroup("g2", "Other", listOf("com.x", "com.y"))
        val (_, groups) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.b", "com.x", "com.y"),
            groups = listOf(AppGroup("g1", "G", listOf("com.a", "com.b")), unrelated),
            toRemove = setOf("com.b")
        )
        assertEquals(listOf(unrelated), groups)
    }

    @Test
    fun `manual and automatic removal produce consistent results`() {
        val selected = setOf("com.a", "com.b", "com.c", "com.d")
        val groups = listOf(
            AppGroup("g1", "G1", listOf("com.a", "com.b", "com.c")),
            AppGroup("g2", "G2", listOf("com.c", "com.d"))
        )
        // Automatic: refresh confirmed com.c missing.
        val automatic = StaleEntryCleanup.removePackages(
            selected, groups,
            StaleEntryCleanup.confirmedMissingPackages(listOf(AppAvailability.missing("com.c")))
        )
        // Manual: user long-pressed the stale tile and chose Remove from launcher.
        val manual = StaleEntryCleanup.removePackages(selected, groups, setOf("com.c"))
        assertEquals(automatic, manual)
        assertEquals(setOf("com.a", "com.b", "com.d"), automatic.first)
        assertEquals(
            listOf(AppGroup("g1", "G1", listOf("com.a", "com.b"))),
            automatic.second
        )
    }
}
