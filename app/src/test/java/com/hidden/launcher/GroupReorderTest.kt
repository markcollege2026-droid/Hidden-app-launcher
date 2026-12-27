package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupReorderTest {

    private val groups = listOf(
        AppGroup("g1", "Comms", listOf("com.a", "com.b", "com.c", "com.d")),
        AppGroup("g2", "Other", listOf("com.x", "com.y"))
    )

    @Test
    fun `member moves before and after another member`() {
        val before = PrefsHelper.reorderMembers(groups, "g1", "com.d", "com.b", before = true)
        assertEquals(listOf("com.a", "com.d", "com.b", "com.c"), before[0].packageNames)

        val after = PrefsHelper.reorderMembers(groups, "g1", "com.a", "com.c", before = false)
        assertEquals(listOf("com.b", "com.c", "com.a", "com.d"), after[0].packageNames)
    }

    @Test
    fun `unrelated groups untouched and membership preserved`() {
        val result = PrefsHelper.reorderMembers(groups, "g1", "com.d", "com.a", before = true)
        assertEquals(groups[1], result[1])
        assertEquals(
            setOf("com.a", "com.b", "com.c", "com.d"),
            result[0].packageNames.toSet()
        )
        assertEquals(4, result[0].packageNames.size)
    }

    @Test
    fun `unknown group or member is a no-op`() {
        assertEquals(
            groups,
            PrefsHelper.reorderMembers(groups, "nope", "com.a", "com.b", before = true)
        )
        assertEquals(
            groups,
            PrefsHelper.reorderMembers(groups, "g1", "com.missing", "com.b", before = true)
        )
        assertEquals(
            groups,
            PrefsHelper.reorderMembers(groups, "g1", "com.a", "com.a", before = false)
        )
    }

    @Test
    fun `folder tile halves decide insert side`() {
        assertTrue(HomeOrder.insertBefore(0f, 100))
        assertTrue(HomeOrder.insertBefore(49f, 100))
        assertFalse(HomeOrder.insertBefore(50f, 100))
        assertFalse(HomeOrder.insertBefore(100f, 100))
    }

    @Test
    fun `member order survives backup round trip`() {
        val reordered = PrefsHelper.reorderMembers(
            groups, "g1", "com.d", "com.a", before = true
        )
        val data = Backup.Data(
            selectedPackages = setOf("com.a", "com.b", "com.c", "com.d", "com.x", "com.y"),
            groups = reordered,
            sortMode = SortMode.MANUAL,
            gridColumns = 0,
            showLabels = true
        )
        val decoded = Backup.decode(Backup.encode(data))!!
        assertEquals(listOf("com.d", "com.a", "com.b", "com.c"), decoded.groups[0].packageNames)
    }
}
