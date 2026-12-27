package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CustomLabelTest {

    private fun app(pkg: String, label: String) =
        SelectedAppDisplay(pkg, label, null, true, true)

    @Test
    fun `custom label overrides app name`() {
        val result = PrefsHelper.applyCustomLabels(
            listOf(app("com.maps", "Maps"), app("com.mail", "Mail")),
            mapOf("com.maps" to "Directions")
        )
        assertEquals("Directions", result[0].label)
        assertEquals("Mail", result[1].label)
    }

    @Test
    fun `blank or identical overrides change nothing`() {
        val displays = listOf(app("com.maps", "Maps"))
        assertSame(displays, PrefsHelper.applyCustomLabels(displays, emptyMap()))
        assertEquals(
            "Maps",
            PrefsHelper.applyCustomLabels(displays, mapOf("com.maps" to "  "))[0].label
        )
        assertEquals(
            "Maps",
            PrefsHelper.applyCustomLabels(displays, mapOf("com.maps" to "Maps"))[0].label
        )
    }

    @Test
    fun `custom labels survive backup round trip and are sanitized`() {
        val data = Backup.Data(
            selectedPackages = setOf("com.maps"),
            groups = emptyList(),
            sortMode = SortMode.GROUPS_FIRST,
            gridColumns = 0,
            showLabels = true,
            customLabels = mapOf("com.maps" to "Directions")
        )
        assertEquals(data, Backup.decode(Backup.encode(data)))

        val decoded = Backup.decode(
            """{"app":"hidden-launcher","version":1,"selected":["com.maps"],
               "customLabels":{"com.maps":" Directions ","com.other":"Nope","com.maps2":""}}"""
        )!!
        assertEquals(mapOf("com.maps" to "Directions"), decoded.customLabels)
    }
}
