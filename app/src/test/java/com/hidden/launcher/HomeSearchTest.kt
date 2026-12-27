package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSearchTest {

    private fun app(pkg: String, label: String) =
        SelectedAppDisplay(pkg, label, null, true, true)

    private val items: List<MainItem> = listOf(
        MainItem.Group(
            AppGroup("g1", "Messaging", listOf("com.whatsapp", "com.telegram")),
            listOf(app("com.whatsapp", "WhatsApp"), app("com.telegram", "Telegram"))
        ),
        MainItem.App(app("com.maps", "Maps")),
        MainItem.App(app("com.mail", "Mail"))
    )

    @Test
    fun `blank query returns everything unchanged`() {
        assertEquals(items, HomeSearch.filterItems(items, ""))
        assertEquals(items, HomeSearch.filterItems(items, "   "))
    }

    @Test
    fun `matches app label case-insensitively`() {
        val result = HomeSearch.filterItems(items, "MAP")
        assertEquals(1, result.size)
        assertEquals("com.maps", (result[0] as MainItem.App).display.packageName)
    }

    @Test
    fun `matches package name`() {
        val result = HomeSearch.filterItems(items, "com.mail")
        assertEquals(1, result.size)
        assertEquals("Mail", (result[0] as MainItem.App).display.label)
    }

    @Test
    fun `group name match keeps all members`() {
        val result = HomeSearch.filterItems(items, "messaging")
        assertEquals(1, result.size)
        val group = result[0] as MainItem.Group
        assertEquals(2, group.memberDisplays.size)
    }

    @Test
    fun `member match keeps group with only matching members`() {
        val result = HomeSearch.filterItems(items, "whats")
        assertEquals(1, result.size)
        val group = result[0] as MainItem.Group
        assertEquals(listOf("com.whatsapp"), group.memberDisplays.map { it.packageName })
    }

    @Test
    fun `no match returns empty`() {
        assertTrue(HomeSearch.filterItems(items, "zzzz").isEmpty())
    }

    @Test
    fun `hidden search bar never filters, even with retained text`() {
        // Rotation restores EditText text but not bar visibility; honouring
        // that text stranded the grid filtered with no way to clear it.
        assertEquals("", HomeSearch.effectiveQuery(searchVisible = false, rawText = "maps"))
        assertEquals(
            items,
            HomeSearch.filterItems(items, HomeSearch.effectiveQuery(false, "maps"))
        )
    }

    @Test
    fun `visible search bar uses its text`() {
        assertEquals("maps", HomeSearch.effectiveQuery(searchVisible = true, rawText = "maps"))
    }

    @Test
    fun `clearing the query restores the full list`() {
        val filtered = HomeSearch.filterItems(items, "maps")
        assertEquals(1, filtered.size)
        // Close/reopen always re-filter the full list with an empty query.
        assertEquals(items, HomeSearch.filterItems(items, ""))
    }

    @Test
    fun `filtering always applies to the full list, not the filtered subset`() {
        // Typing then deleting characters must widen results again.
        assertEquals(1, HomeSearch.filterItems(items, "maps").size)
        assertEquals(2, HomeSearch.filterItems(items, "ma").size)
        assertEquals(items.size, HomeSearch.filterItems(items, "").size)
    }

    @Test
    fun `filter then clear returns the identical items, unmutated`() {
        // Device bug: after backspacing to empty, returning tiles rendered
        // greyed/blank. Filtering must not mutate the full list's items;
        // clearing hands back the very same displays (icons included).
        val filtered = HomeSearch.filterItems(items, "whats")
        assertEquals(1, filtered.size)
        val restored = HomeSearch.filterItems(items, "")
        assertEquals(items.size, restored.size)
        for (i in items.indices) {
            org.junit.Assert.assertSame(items[i], restored[i])
        }
    }

    @Test
    fun `query is trimmed`() {
        assertEquals(1, HomeSearch.filterItems(items, "  mail ").size)
    }
}
