package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Resting tile alpha: every bind sets exactly this, so drag feedback on a
 * recycled holder can never strand a tile grey.
 */
class TileAlphaTest {

    @Test
    fun `available launchable app is fully opaque`() {
        assertEquals(1.0f, MainAdapter.tileAlpha(false, true, true), 0f)
    }

    @Test
    fun `unavailable or unlaunchable app is dimmed`() {
        assertEquals(0.4f, MainAdapter.tileAlpha(false, false, false), 0f)
        assertEquals(0.4f, MainAdapter.tileAlpha(false, true, false), 0f)
    }

    @Test
    fun `placeholder is half dimmed`() {
        assertEquals(0.5f, MainAdapter.tileAlpha(true, false, false), 0f)
    }

    @Test
    fun `group tile is never dimmed at rest`() {
        val group = MainItem.Group(
            AppGroup("g1", "Messaging", listOf("com.whatsapp", "com.telegram")),
            listOf(
                SelectedAppDisplay("com.whatsapp", "WhatsApp", null, false, false),
                SelectedAppDisplay("com.telegram", "Telegram", null, false, false)
            )
        )
        assertEquals(1.0f, MainAdapter.tileAlpha(group), 0f)
    }
}
