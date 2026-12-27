package com.hidden.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {

    private val sample = Backup.Data(
        selectedPackages = setOf("com.maps", "com.mail", "com.chat"),
        groups = listOf(AppGroup("g1", "Comms", listOf("com.mail", "com.chat"))),
        sortMode = SortMode.RECENT,
        gridColumns = 4,
        showLabels = false,
        homeOrder = listOf("app:com.maps", "group:g1")
    )

    @Test
    fun `round trip preserves everything`() {
        val decoded = Backup.decode(Backup.encode(sample))
        assertEquals(sample, decoded)
    }

    @Test
    fun `rejects non-backup and malformed json`() {
        assertNull(Backup.decode("not json"))
        assertNull(Backup.decode("""{"app":"other","version":1}"""))
        assertNull(Backup.decode("""{"app":"hidden-launcher","version":99}"""))
        assertNull(Backup.decode("{}"))
    }

    @Test
    fun `sanitizes selection and dissolves invalid groups`() {
        val json = """
            {"app":"hidden-launcher","version":1,
             "selected":["com.a","com.a"," ","com.b"],
             "groups":[
               {"id":"g1","name":"Pair","pkgs":["com.a","com.b","com.notselected"]},
               {"id":"g2","name":"Solo","pkgs":["com.a"]},
               {"id":"g1","name":"DupeId","pkgs":["com.a","com.b"]}
             ],
             "settings":{"sortMode":"bogus","gridColumns":9,"showLabels":true}}
        """.trimIndent()
        val data = Backup.decode(json)!!
        assertEquals(setOf("com.a", "com.b"), data.selectedPackages)
        // Solo dissolved; Pair kept without the unselected member; dupe id fixed
        assertEquals(2, data.groups.size)
        assertEquals(listOf("com.a", "com.b"), data.groups[0].packageNames)
        assertTrue(data.groups[0].id != data.groups[1].id)
        // Invalid settings fall back to defaults
        assertEquals(SortMode.GROUPS_FIRST, data.sortMode)
        assertEquals(0, data.gridColumns)
        assertTrue(data.showLabels)
    }

    @Test
    fun `home order sanitizes unresolvable identifiers`() {
        val json = """
            {"app":"hidden-launcher","version":1,
             "selected":["com.a","com.b"],
             "groups":[{"id":"g1","name":"Pair","pkgs":["com.a","com.b"]}],
             "homeOrder":["app:com.b","app:com.gone","group:g1","group:nope","bogus","app:com.b"]}
        """.trimIndent()
        val data = Backup.decode(json)!!
        assertEquals(listOf("app:com.b", "group:g1"), data.homeOrder)
    }

    @Test
    fun `missing optional sections get defaults`() {
        val data = Backup.decode(
            """{"app":"hidden-launcher","version":1,"selected":["com.a"]}"""
        )!!
        assertEquals(setOf("com.a"), data.selectedPackages)
        assertTrue(data.groups.isEmpty())
        assertEquals(SortMode.GROUPS_FIRST, data.sortMode)
        assertTrue(data.showLabels)
    }
}
