package com.hidden.launcher

import org.json.JSONArray
import org.json.JSONObject

/**
 * Portable JSON backup of the launcher setup: selection, groups, and the
 * display/sort settings. Pure encode/decode so it is unit-testable; the
 * activity only moves bytes through the system file picker (no storage
 * permission needed).
 *
 * Decode is defensive: unknown/missing fields get defaults, blank or
 * duplicate packages are dropped, group members outside the selection are
 * removed, and groups left with fewer than two members dissolve — the same
 * invariants the rest of the app maintains. Anything that is not recognizably
 * a Hidden Launcher backup returns null instead of half-applying.
 */
object Backup {

    const val FORMAT_APP = "hidden-launcher"
    const val FORMAT_VERSION = 1

    data class Data(
        val selectedPackages: Set<String>,
        val groups: List<AppGroup>,
        val sortMode: SortMode,
        val gridColumns: Int,
        val showLabels: Boolean,
        val customLabels: Map<String, String> = emptyMap(),
        /** Manual home order identifiers ("app:<pkg>" / "group:<id>"). */
        val homeOrder: List<String> = emptyList()
    )

    fun encode(data: Data): String {
        val root = JSONObject()
        root.put("app", FORMAT_APP)
        root.put("version", FORMAT_VERSION)
        root.put("selected", JSONArray(data.selectedPackages.sorted()))
        val groups = JSONArray()
        for (group in data.groups) {
            groups.put(
                JSONObject()
                    .put("id", group.id)
                    .put("name", group.name)
                    .put("pkgs", JSONArray(group.packageNames))
            )
        }
        root.put("groups", groups)
        root.put(
            "settings",
            JSONObject()
                .put("sortMode", data.sortMode.name)
                .put("gridColumns", data.gridColumns)
                .put("showLabels", data.showLabels)
        )
        val labels = JSONObject()
        data.customLabels.forEach { (pkg, label) -> labels.put(pkg, label) }
        root.put("customLabels", labels)
        root.put("homeOrder", JSONArray(data.homeOrder))
        return root.toString(2)
    }

    fun decode(json: String): Data? {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        if (root.optString("app") != FORMAT_APP) return null
        if (root.optInt("version", -1) > FORMAT_VERSION) return null

        val selected = mutableSetOf<String>()
        val selectedArr = root.optJSONArray("selected") ?: JSONArray()
        for (i in 0 until selectedArr.length()) {
            val pkg = selectedArr.optString(i).trim()
            if (pkg.isNotEmpty()) selected.add(pkg)
        }

        val groups = mutableListOf<AppGroup>()
        val seenIds = mutableSetOf<String>()
        val groupsArr = root.optJSONArray("groups") ?: JSONArray()
        for (i in 0 until groupsArr.length()) {
            val obj = groupsArr.optJSONObject(i) ?: continue
            val pkgsArr = obj.optJSONArray("pkgs") ?: continue
            val members = mutableListOf<String>()
            for (j in 0 until pkgsArr.length()) {
                val pkg = pkgsArr.optString(j).trim()
                if (pkg in selected && pkg !in members) members.add(pkg)
            }
            if (members.size < 2) continue // dissolve, as everywhere else
            var id = obj.optString("id").trim()
            if (id.isEmpty() || id in seenIds) id = "imported-${groups.size + 1}"
            seenIds.add(id)
            val name = obj.optString("name").trim().ifBlank { "Group ${groups.size + 1}" }
            groups.add(AppGroup(id, name, members))
        }

        val customLabels = mutableMapOf<String, String>()
        val labelsObj = root.optJSONObject("customLabels")
        if (labelsObj != null) {
            for (pkg in labelsObj.keys()) {
                val label = labelsObj.optString(pkg).trim()
                if (pkg in selected && label.isNotEmpty()) customLabels[pkg] = label
            }
        }

        // Manual order: keep only identifiers that still resolve against
        // the (sanitized) selection/groups, first occurrence wins.
        val groupIds = groups.map { it.id }.toSet()
        val homeOrder = mutableListOf<String>()
        val orderArr = root.optJSONArray("homeOrder") ?: JSONArray()
        for (i in 0 until orderArr.length()) {
            val id = orderArr.optString(i).trim()
            val resolves = when {
                id.startsWith("app:") -> id.removePrefix("app:") in selected
                id.startsWith("group:") -> id.removePrefix("group:") in groupIds
                else -> false
            }
            if (resolves && id !in homeOrder) homeOrder.add(id)
        }

        val settings = root.optJSONObject("settings") ?: JSONObject()
        val columns = settings.optInt("gridColumns", 0)
        return Data(
            selectedPackages = selected,
            groups = groups,
            sortMode = SortMode.fromName(settings.optString("sortMode", null)),
            gridColumns = if (columns in listOf(0, 3, 4, 5)) columns else 0,
            showLabels = settings.optBoolean("showLabels", true),
            customLabels = customLabels,
            homeOrder = homeOrder
        )
    }
}
