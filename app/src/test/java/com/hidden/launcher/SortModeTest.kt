package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class SortModeTest {

    private fun app(pkg: String, label: String) =
        SelectedAppDisplay(pkg, label, null, true, true)

    private val displays = listOf(
        app("com.zebra", "Zebra"),
        app("com.apple", "Apple"),
        app("com.maps", "Maps"),
        app("com.mail", "Mail")
    )
    private val groups = listOf(
        AppGroup("g1", "Messaging", listOf("com.maps", "com.mail"))
    )

    private fun labels(items: List<MainItem>): List<String> = items.map {
        when (it) {
            is MainItem.App -> it.display.label
            is MainItem.Group -> it.group.name
        }
    }

    @Test
    fun `groups first is the default order`() {
        val items = PrefsHelper.buildDisplayItems(displays, groups)
        assertEquals(listOf("Messaging", "Apple", "Zebra"), labels(items))
    }

    @Test
    fun `alphabetical mixes groups and apps`() {
        val items = PrefsHelper.buildDisplayItems(
            displays, groups, SortMode.ALPHABETICAL
        )
        assertEquals(listOf("Apple", "Messaging", "Zebra"), labels(items))
    }

    @Test
    fun `recent puts most recently launched first`() {
        val items = PrefsHelper.buildDisplayItems(
            displays, groups, SortMode.RECENT,
            lastLaunched = mapOf("com.zebra" to 100L, "com.apple" to 300L)
        )
        // Apple (300) > Zebra (100) > Messaging (never) last
        assertEquals(listOf("Apple", "Zebra", "Messaging"), labels(items))
    }

    @Test
    fun `group recency uses most recent member`() {
        val items = PrefsHelper.buildDisplayItems(
            displays, groups, SortMode.RECENT,
            lastLaunched = mapOf(
                "com.maps" to 50L, "com.mail" to 500L, "com.apple" to 300L
            )
        )
        assertEquals(listOf("Messaging", "Apple", "Zebra"), labels(items))
    }

    @Test
    fun `never launched are alphabetical among themselves`() {
        val items = PrefsHelper.buildDisplayItems(
            displays, groups, SortMode.RECENT, lastLaunched = emptyMap()
        )
        assertEquals(listOf("Apple", "Messaging", "Zebra"), labels(items))
    }

    @Test
    fun `manual order is honored including group tiles`() {
        val items = PrefsHelper.buildDisplayItems(
            displays, groups, SortMode.MANUAL,
            manualOrder = listOf("app:com.zebra", "group:g1", "app:com.apple")
        )
        assertEquals(listOf("Zebra", "Messaging", "Apple"), labels(items))
    }

    @Test
    fun `manual order appends unlisted items groups first`() {
        val items = PrefsHelper.buildDisplayItems(
            displays, groups, SortMode.MANUAL,
            manualOrder = listOf("app:com.apple")
        )
        assertEquals(listOf("Apple", "Messaging", "Zebra"), labels(items))
    }

    @Test
    fun `unknown persisted name falls back to groups first`() {
        assertEquals(SortMode.GROUPS_FIRST, SortMode.fromName(null))
        assertEquals(SortMode.GROUPS_FIRST, SortMode.fromName("bogus"))
        assertEquals(SortMode.RECENT, SortMode.fromName("RECENT"))
        assertEquals(SortMode.MANUAL, SortMode.fromName("MANUAL"))
    }
}
