package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplaySettingsTest {

    @Test
    fun `auto uses width-based default`() {
        assertEquals(3, PrefsHelper.resolveSpanCount(0, 3))
        assertEquals(5, PrefsHelper.resolveSpanCount(0, 5))
    }

    @Test
    fun `fixed choice wins over auto`() {
        assertEquals(4, PrefsHelper.resolveSpanCount(4, 3))
        assertEquals(3, PrefsHelper.resolveSpanCount(3, 5))
    }

    @Test
    fun `out of range values fall back to auto`() {
        assertEquals(3, PrefsHelper.resolveSpanCount(1, 3))
        assertEquals(3, PrefsHelper.resolveSpanCount(7, 3))
        assertEquals(4, PrefsHelper.resolveSpanCount(-2, 4))
    }
}
