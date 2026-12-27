package com.hidden.launcher

import android.content.pm.PackageManager
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.anyString
import org.mockito.Mockito.mock

/**
 * Tests handling of uninstalled/disabled apps and launch intent logic.
 * Display logic uses the pure AppRepository companion; availability
 * classification is tested against a mock PackageManager (Mockito is
 * already a test dependency) so the real exception types are exercised.
 */
class AppRepositoryTest {

    @Test
    fun `resolveSelectedApps handles available and unavailable`() {
        val availableMap = mapOf(
            "com.a" to AppInfo("com.a", "App A"),
            "com.b" to AppInfo("com.b", "App B")
        )
        val selected = setOf("com.a", "com.b", "com.missing")

        val result = AppRepository.resolveSelectedApps(
            selectedPackages = selected,
            availableAppsMap = availableMap,
            launchableCheck = { pkg -> pkg != "com.b" } // b not launchable
        )

        assertEquals(3, result.size)

        val a = result.find { it.packageName == "com.a" }!!
        assertTrue(a.isAvailable)
        assertTrue(a.launchable)
        assertEquals("App A", a.label)

        val b = result.find { it.packageName == "com.b" }!!
        assertTrue(b.isAvailable)
        assertFalse(b.launchable) // not launchable

        val missing = result.find { it.packageName == "com.missing" }!!
        assertFalse(missing.isAvailable)
        assertFalse(missing.launchable)
        assertEquals("com.missing", missing.label)
    }

    @Test
    fun `resolveSelectedApps shows unavailable entry before confirmed cleanup`() {
        // Display behavior only: a selected package absent from the available
        // map renders as a greyed unavailable tile instead of vanishing
        // mid-paint. This says nothing about persistence — once a refresh
        // conclusively confirms the package missing (NameNotFoundException),
        // the entry is removed from the saved selection before displays are
        // built (see queryAvailability tests below). Unknown/transient query
        // failures never remove it.
        val availableMap = mapOf("com.a" to AppInfo("com.a", "App A"))
        val selected = setOf("com.a", "com.removed")

        val result = AppRepository.resolveSelectedApps(selected, availableMap) { true }

        // Both should be present, removed marked unavailable but still in list
        assertEquals(2, result.size)
        assertTrue(result.any { it.packageName == "com.removed" && !it.isAvailable })
    }

    @Test
    fun `resolveSelectedApps handles null launch intent safely`() {
        val availableMap = mapOf("com.a" to AppInfo("com.a", "App A"))
        val selected = setOf("com.a")

        val result = AppRepository.resolveSelectedApps(selected, availableMap) { false }

        val a = result.first()
        assertFalse(a.launchable)
        // Should not crash, should mark not launchable gracefully
    }

    @Test
    fun `resolveSelectedApps empty selection returns empty`() {
        val result = AppRepository.resolveSelectedApps(emptySet(), emptyMap()) { true }
        assertTrue(result.isEmpty())
    }

    // ---- queryAvailability exception classification ----
    //
    // Only NameNotFoundException conclusively proves uninstallation and may
    // remove a selected entry. SecurityException and every other failure are
    // unknown/transient and must preserve the entry and its metadata.

    private class FakeStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
    }

    private fun repositoryThrowing(
        error: Throwable,
        cache: AppMetadataCache? = null
    ): AppRepository {
        val pm = mock(PackageManager::class.java)
        @Suppress("DEPRECATION")
        `when`(pm.getPackageInfo(anyString(), anyInt())).thenThrow(error)
        return AppRepository(pm, cache)
    }

    @Test
    fun `queryAvailability classifies NameNotFoundException as confirmed missing`() {
        val result = repositoryThrowing(PackageManager.NameNotFoundException("com.gone"))
            .queryAvailability("com.gone")

        assertFalse(result.installed)
        assertTrue(result.confirmedMissing)
        assertFalse(result.queryFailed)
    }

    @Test
    fun `queryAvailability classifies SecurityException as unknown not missing`() {
        val result = repositoryThrowing(SecurityException("denied"))
            .queryAvailability("com.a")

        assertFalse(result.installed)
        assertFalse(result.confirmedMissing)
        assertTrue(result.queryFailed)
    }

    @Test
    fun `queryAvailability classifies unexpected exception as unknown not missing`() {
        val result = repositoryThrowing(RuntimeException("binder died"))
            .queryAvailability("com.a")

        assertFalse(result.installed)
        assertFalse(result.confirmedMissing)
        assertTrue(result.queryFailed)
    }

    @Test
    fun `unknown availability preserves selected entry and cached metadata`() {
        val cache = AppMetadataCache(FakeStore())
        cache.put(
            CachedAppMeta(
                packageName = "com.a", label = "App A", enabled = true,
                versionCode = 1L, lastUpdateTime = 10L, cachedAt = 1L
            )
        )
        val repo = repositoryThrowing(SecurityException("denied"), cache)

        val result = repo.queryAvailability("com.a")
        repo.rememberAvailability(listOf(result))

        // No cleanup is triggered and the metadata survives for the next paint.
        assertTrue(StaleEntryCleanup.confirmedMissingPackages(listOf(result)).isEmpty())
        val (remaining, _) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.b"),
            groups = emptyList(),
            toRemove = StaleEntryCleanup.confirmedMissingPackages(listOf(result))
        )
        assertEquals(setOf("com.a", "com.b"), remaining)
        assertEquals("App A", cache.get("com.a")?.label)
    }

    @Test
    fun `confirmed missing availability triggers stale entry cleanup`() {
        val cache = AppMetadataCache(FakeStore())
        cache.put(
            CachedAppMeta(
                packageName = "com.gone", label = "Gone", enabled = true,
                versionCode = 1L, lastUpdateTime = 10L, cachedAt = 1L
            )
        )
        val repo = repositoryThrowing(
            PackageManager.NameNotFoundException("com.gone"), cache
        )

        val result = repo.queryAvailability("com.gone")
        repo.rememberAvailability(listOf(result))

        // The refresh path removes exactly this package from the selection
        // (group pruning covered in StaleEntryCleanupTest) and drops its
        // cached metadata.
        val toRemove = StaleEntryCleanup.confirmedMissingPackages(listOf(result))
        assertEquals(setOf("com.gone"), toRemove)
        val (remaining, _) = StaleEntryCleanup.removePackages(
            selected = setOf("com.a", "com.gone"),
            groups = emptyList(),
            toRemove = toRemove
        )
        assertEquals(setOf("com.a"), remaining)
        assertNull(cache.get("com.gone"))
    }
}
