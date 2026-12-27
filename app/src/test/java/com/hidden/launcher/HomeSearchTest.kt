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
    fun `query is trimmed`() {
        assertEquals(1, HomeSearch.filterItems(items, "  mail ").size)
    }
}
