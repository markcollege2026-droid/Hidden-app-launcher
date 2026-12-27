package com.hidden.launcher

import android.graphics.drawable.Drawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito.mock

/**
 * Regression tests for the search grey-out bug: filtering the grid used to
 * evict progressively-loaded icons for every filtered-out app, so clearing
 * the query brought tiles back with the grey placeholder drawable.
 */
class IconOverridesTest {

    private fun icon(): Drawable = mock(Drawable::class.java)

    @Test
    fun `pruning to the full selection keeps every selected icon`() {
        val overrides = IconOverrides()
        val claude = icon(); val discord = icon(); val maps = icon()
        overrides.put("com.claude", claude)
        overrides.put("com.discord", discord)
        overrides.put("com.maps", maps)

        // A search for "Clau" submits a filtered list; adapters must not
        // prune against it. The only prune is against the full selection,
        // which keeps all three icons for when the query clears.
        overrides.pruneTo(setOf("com.claude", "com.discord", "com.maps"))

        assertEquals(setOf("com.claude", "com.discord", "com.maps"), overrides.packages)
        assertSame(discord, overrides.resolve("com.discord", null) { null })
    }

    @Test
    fun `pruning drops only deselected packages`() {
        val overrides = IconOverrides()
        overrides.put("com.claude", icon())
        overrides.put("com.removed", icon())

        overrides.pruneTo(setOf("com.claude"))

        assertEquals(setOf("com.claude"), overrides.packages)
    }

    @Test
    fun `resolve falls back to the repository cache when no override exists`() {
        // Discord's icon finished loading while it was filtered out, so no
        // override was stored; the repository cache still has it and the
        // tile must show it instead of the blank placeholder.
        val overrides = IconOverrides()
        val cached = icon()

        assertSame(cached, overrides.resolve("com.discord", null) { cached })
    }

    @Test
    fun `resolve prefers override, then model icon, then cache`() {
        val overrides = IconOverrides()
        val override = icon(); val model = icon(); val cached = icon()
        overrides.put("com.app", override)

        assertSame(override, overrides.resolve("com.app", model) { cached })
        assertSame(model, overrides.resolve("com.other", model) { cached })
        assertNull(overrides.resolve("com.none", null) { null })
    }
}
