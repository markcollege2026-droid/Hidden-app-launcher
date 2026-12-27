package com.hidden.launcher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Lightweight persistence for selected package names and groups using SharedPreferences.
 * Stores a StringSet under key "selected_packages" and JSON string for groups.
 * No database needed.
 */
class PrefsHelper(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSelectedPackages(): Set<String> {
        // Must copy the set because SharedPreferences returns a reference that should not be mutated
        return prefs.getStringSet(KEY_SELECTED, emptySet())?.toSet() ?: emptySet()
    }

    fun setSelectedPackages(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_SELECTED, packages.toSet()).apply()
    }

    fun isSelected(packageName: String): Boolean {
        return getSelectedPackages().contains(packageName)
    }

    fun addPackage(packageName: String) {
        val current = getSelectedPackages().toMutableSet()
        current.add(packageName)
        setSelectedPackages(current)
    }

    fun removePackage(packageName: String) {
        val current = getSelectedPackages().toMutableSet()
        current.remove(packageName)
        setSelectedPackages(current)
    }

    /**
     * Remove packages from the launcher selection and clean up groups to match
     * (groups of two dissolve, larger groups keep their remaining members).
     * This only edits this launcher's saved selection — it never uninstalls
     * anything from the device. Shared by the uninstall broadcast, the normal
     * refresh cleanup, and manual removal so all three behave identically.
     * Returns the remaining selection. No writes happen if nothing was selected.
     */
    fun removePackagesFromSelection(packages: Set<String>): Set<String> {
        val current = getSelectedPackages()
        if (packages.none { it in current }) return current
        val groups = getGroups()
        val (remaining, prunedGroups) =
            StaleEntryCleanup.removePackages(current, groups, packages)
        setSelectedPackages(remaining)
        if (prunedGroups != groups) setGroups(prunedGroups)
        return remaining
    }

    /** Manual "Remove from launcher" for a single entry. See above. */
    fun removeFromLauncher(packageName: String): Set<String> =
        removePackagesFromSelection(setOf(packageName))

    // --- Display settings ---

    /** 0 = auto (by screen width), otherwise a fixed column count. */
    fun getGridColumns(): Int = prefs.getInt(KEY_GRID_COLUMNS, 0)

    fun setGridColumns(columns: Int) {
        prefs.edit().putInt(KEY_GRID_COLUMNS, columns).apply()
    }

    fun getShowLabels(): Boolean = prefs.getBoolean(KEY_SHOW_LABELS, true)

    fun setShowLabels(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_LABELS, show).apply()
    }

    // --- Sort order & launch history ---

    fun getSortMode(): SortMode =
        SortMode.fromName(prefs.getString(KEY_SORT_MODE, null))

    fun setSortMode(mode: SortMode) {
        prefs.edit().putString(KEY_SORT_MODE, mode.name).apply()
    }

    /** Manual home order: item identifiers ("app:<pkg>" / "group:<id>"). */
    fun getHomeOrder(): List<String> {
        val json = prefs.getString(KEY_HOME_ORDER, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.getString(it) }
                .filter { it.isNotBlank() }.distinct()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun setHomeOrder(order: List<String>) {
        val arr = JSONArray()
        order.distinct().forEach { arr.put(it) }
        prefs.edit().putString(KEY_HOME_ORDER, arr.toString()).apply()
    }

    /** Package -> last launch time (epoch millis), only for selected apps. */
    fun getLastLaunched(): Map<String, Long> {
        val json = prefs.getString(KEY_LAST_LAUNCHED, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            obj.keys().asSequence().associateWith { obj.getLong(it) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /**
     * Record a launch for "recently launched" sorting. One tiny prefs write
     * on launch only; entries for deselected apps are pruned at the same time.
     */
    fun recordLaunch(packageName: String, nowMillis: Long = System.currentTimeMillis()) {
        val selected = getSelectedPackages()
        val updated = getLastLaunched()
            .filterKeys { it in selected }
            .toMutableMap()
        updated[packageName] = nowMillis
        val obj = JSONObject()
        updated.forEach { (pkg, time) -> obj.put(pkg, time) }
        prefs.edit().putString(KEY_LAST_LAUNCHED, obj.toString()).apply()
    }

    // --- Custom tile labels ---

    /** Package -> user-chosen display label overriding the app's own name. */
    fun getCustomLabels(): Map<String, String> {
        val json = prefs.getString(KEY_CUSTOM_LABELS, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            obj.keys().asSequence()
                .map { it to obj.getString(it) }
                .filter { it.second.isNotBlank() }
                .toMap()
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** Set a custom label; null/blank clears it back to the app's own name. */
    fun setCustomLabel(packageName: String, label: String?) {
        val updated = getCustomLabels().toMutableMap()
        if (label.isNullOrBlank()) updated.remove(packageName)
        else updated[packageName] = label.trim()
        val obj = JSONObject()
        updated.forEach { (pkg, value) -> obj.put(pkg, value) }
        prefs.edit().putString(KEY_CUSTOM_LABELS, obj.toString()).apply()
    }

    fun setCustomLabels(labels: Map<String, String>) {
        val obj = JSONObject()
        labels.filterValues { it.isNotBlank() }
            .forEach { (pkg, value) -> obj.put(pkg, value.trim()) }
        prefs.edit().putString(KEY_CUSTOM_LABELS, obj.toString()).apply()
    }

    // --- Backup ---

    fun currentBackup(): Backup.Data = Backup.Data(
        selectedPackages = getSelectedPackages(),
        groups = getGroups(),
        sortMode = getSortMode(),
        gridColumns = getGridColumns(),
        showLabels = getShowLabels(),
        customLabels = getCustomLabels(),
        homeOrder = getHomeOrder()
    )

    /** Replace selection, groups and settings with a decoded backup. */
    fun applyBackup(data: Backup.Data) {
        setSelectedPackages(data.selectedPackages)
        setGroups(data.groups)
        setSortMode(data.sortMode)
        setGridColumns(data.gridColumns)
        setShowLabels(data.showLabels)
        setCustomLabels(data.customLabels)
        setHomeOrder(data.homeOrder)
    }

    // --- Groups ---

    fun getGroups(): List<AppGroup> {
        val json = prefs.getString(KEY_GROUPS, null) ?: return emptyList()
        if (json.isBlank()) return emptyList()
        return try {
            parseGroupsJson(json)
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun setGroups(groups: List<AppGroup>) {
        val json = groupsToJson(groups)
        prefs.edit().putString(KEY_GROUPS, json).apply()
    }

    /**
     * Create a new group with given name and packages.
     * Generates UUID, persists, and returns created group.
     */
    fun createGroup(name: String, packageNames: List<String>): AppGroup {
        val groups = getGroups().toMutableList()
        val group = AppGroup(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "Group ${groups.size + 1}" },
            packageNames = packageNames.distinct()
        )
        groups.add(group)
        setGroups(groups)
        return group
    }

    fun deleteGroup(groupId: String) {
        val groups = getGroups().filterNot { it.id == groupId }
        setGroups(groups)
    }

    fun renameGroup(groupId: String, newName: String) {
        val groups = getGroups().map {
            if (it.id == groupId) it.copy(name = newName.ifBlank { it.name }) else it
        }
        setGroups(groups)
    }

    fun addToGroup(groupId: String, packageName: String) {
        val groups = getGroups().map { g ->
            if (g.id == groupId && packageName !in g.packageNames) {
                g.copy(packageNames = g.packageNames + packageName)
            } else g
        }
        setGroups(groups)
    }

    /**
     * Reorder a member within its group (drag onto another member inside
     * the open folder). Persists the new member order, which also drives
     * the folder preview order. Returns true when the order changed.
     */
    fun reorderGroupMember(
        groupId: String,
        draggedPackage: String,
        targetPackage: String,
        before: Boolean
    ): Boolean {
        val groups = getGroups()
        val updated = reorderMembers(groups, groupId, draggedPackage, targetPackage, before)
        if (updated == groups) return false
        setGroups(updated)
        return true
    }

    fun removeFromGroup(groupId: String, packageName: String) {
        val groups = getGroups().mapNotNull { g ->
            if (g.id == groupId) {
                val newList = g.packageNames.filterNot { it == packageName }
                // Dissolve group if empty or single member left (per spec: group needs >=2 to be meaningful)
                // Single remaining member will be shown as individual tile after prune; we dissolve now for immediate feedback
                if (newList.size <= 1) null else g.copy(packageNames = newList)
            } else g
        }
        setGroups(groups)
    }

    /**
     * Merge source group into target group (all packages from source added to target, source deleted)
     */
    fun mergeGroups(targetId: String, sourceId: String) {
        val groups = getGroups()
        val target = groups.find { it.id == targetId } ?: return
        val source = groups.find { it.id == sourceId } ?: return
        val mergedPackages = (target.packageNames + source.packageNames).distinct()
        val newGroups = groups.filterNot { it.id == sourceId }.map {
            if (it.id == targetId) it.copy(packageNames = mergedPackages) else it
        }
        setGroups(newGroups)
    }

    /**
     * Clean up groups after selection changes:
     * - Remove packages from groups if they are no longer selected
     * - Remove empty groups or groups with single member (optional: keep single? but we dissolve <2)
     * Returns updated groups.
     */
    fun pruneGroupsOnSelectionChange(selected: Set<String>): List<AppGroup> {
        val groups = getGroups()
        val pruned = pruneGroups(groups, selected)
        // Only persist if changed
        if (pruned != groups) setGroups(pruned)
        return pruned
    }

    // Instance delegates (for getGroups/setGroups) - keep simple direct implementation
    fun groupsToJson(groups: List<AppGroup>): String {
        val arr = JSONArray()
        for (g in groups) {
            val obj = JSONObject()
            obj.put("id", g.id)
            obj.put("name", g.name)
            val pkgArr = JSONArray()
            for (pkg in g.packageNames) pkgArr.put(pkg)
            obj.put("pkgs", pkgArr)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun parseGroupsJson(json: String): List<AppGroup> {
        val arr = JSONArray(json)
        val out = mutableListOf<AppGroup>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val id = obj.getString("id")
            val name = obj.getString("name")
            val pkgsArr = obj.getJSONArray("pkgs")
            val pkgs = mutableListOf<String>()
            for (j in 0 until pkgsArr.length()) pkgs.add(pkgsArr.getString(j))
            out.add(AppGroup(id, name, pkgs))
        }
        return out
    }

    companion object {
        const val PREFS_NAME = "hidden_launcher_prefs"
        const val KEY_SELECTED = "selected_packages"
        const val KEY_GROUPS = "app_groups"
        const val KEY_GRID_COLUMNS = "grid_columns"
        const val KEY_SHOW_LABELS = "show_labels"
        const val KEY_SORT_MODE = "sort_mode"
        const val KEY_LAST_LAUNCHED = "last_launched"
        const val KEY_CUSTOM_LABELS = "custom_labels"
        const val KEY_HOME_ORDER = "home_order"

        /**
         * Apply custom label overrides to resolved displays. Pure; used for
         * both the cached first paint and refreshed results so search, sort
         * and folders all see the user's names.
         */
        fun applyCustomLabels(
            displays: List<SelectedAppDisplay>,
            customLabels: Map<String, String>
        ): List<SelectedAppDisplay> {
            if (customLabels.isEmpty()) return displays
            return displays.map { display ->
                val custom = customLabels[display.packageName]
                if (custom.isNullOrBlank() || custom == display.label) display
                else display.copy(label = custom)
            }
        }

        /**
         * Resolve the home grid span: an explicit user choice (clamped to a
         * sane 2..6) wins; 0/auto falls back to the width-based default.
         */
        fun resolveSpanCount(userColumns: Int, autoColumns: Int): Int =
            if (userColumns in 2..6) userColumns else autoColumns

        /**
         * Pure logic helpers that can be unit tested without Android.
         */

        /**
         * Pure group pruning: drop members that are no longer selected, dissolve
         * groups left with fewer than two members (the survivor shows as a
         * standalone tile), leave unrelated groups untouched.
         */
        fun pruneGroups(groups: List<AppGroup>, selected: Set<String>): List<AppGroup> =
            groups.mapNotNull { g ->
                val remaining = g.packageNames.filter { it in selected }
                when {
                    remaining.size <= 1 -> null // empty or single-member: dissolve
                    remaining == g.packageNames -> g
                    else -> g.copy(packageNames = remaining)
                }
            }

        /** Pure member reorder; unknown group/member leaves groups untouched. */
        fun reorderMembers(
            groups: List<AppGroup>,
            groupId: String,
            draggedPackage: String,
            targetPackage: String,
            before: Boolean
        ): List<AppGroup> = groups.map { g ->
            if (g.id != groupId) g
            else g.copy(
                packageNames = HomeOrder.move(
                    g.packageNames, draggedPackage, targetPackage, before
                )
            )
        }

        // Filter list to only selected packages - never expose unselected
        fun filterToSelected(allApps: List<AppInfo>, selected: Set<String>): List<AppInfo> {
            if (selected.isEmpty()) return emptyList()
            return allApps.filter { it.packageName in selected }
        }

        // Determine if empty state should be shown
        fun shouldShowEmptyState(selected: Set<String>): Boolean {
            return selected.isEmpty()
        }

        // Sanitize persisted set: remove null/blank entries
        fun sanitizeSelectedSet(raw: Set<String?>): Set<String> {
            return raw.filterNotNull().filter { it.isNotBlank() }.toSet()
        }

        /**
         * Build display items for main grid: groups + remaining individual apps
         * Pure logic for testing.
         */
        fun buildDisplayItems(
            selectedDisplays: List<SelectedAppDisplay>,
            groups: List<AppGroup>,
            sortMode: SortMode = SortMode.GROUPS_FIRST,
            lastLaunched: Map<String, Long> = emptyMap(),
            manualOrder: List<String> = emptyList()
        ): List<MainItem> {
            val displayMap = selectedDisplays.associateBy { it.packageName }
            val groupedPackages = groups.flatMap { it.packageNames }.toSet()
            val result = mutableListOf<MainItem>()

            // Add groups first (sorted by name)
            val sortedGroups = groups.sortedBy { it.name.lowercase() }
            for (g in sortedGroups) {
                val members = g.packageNames.mapNotNull { displayMap[it] }
                // Only show group if it has at least 2 members still available
                if (members.isNotEmpty()) {
                    result.add(MainItem.Group(g, members))
                }
            }

            // Add remaining individual apps not in any group
            val remaining = selectedDisplays.filter { it.packageName !in groupedPackages }
                .sortedBy { it.label.lowercase() }
            for (r in remaining) {
                result.add(MainItem.App(r))
            }

            return when (sortMode) {
                SortMode.GROUPS_FIRST -> result
                SortMode.ALPHABETICAL -> result.sortedBy { it.sortLabel() }
                SortMode.RECENT -> result.sortedWith(
                    compareByDescending<MainItem> { it.lastLaunchedAt(lastLaunched) }
                        .thenBy { it.sortLabel() }
                )
                // Manual: user's drag order; unlisted items keep the
                // groups-first order built above, after the listed ones.
                SortMode.MANUAL -> HomeOrder.applyOrder(result, manualOrder) { it.identifier() }
            }
        }

        private fun MainItem.sortLabel(): String = when (this) {
            is MainItem.App -> display.label.lowercase()
            is MainItem.Group -> group.name.lowercase()
        }

        /** A group counts as launched when its most recent member was. */
        private fun MainItem.lastLaunchedAt(lastLaunched: Map<String, Long>): Long =
            when (this) {
                is MainItem.App -> lastLaunched[display.packageName] ?: 0L
                is MainItem.Group ->
                    group.packageNames.maxOfOrNull { lastLaunched[it] ?: 0L } ?: 0L
            }

        /**
         * Decide grouping action when dragging source onto target.
         * Returns description for testing.
         */
        fun groupingAction(source: MainItem, target: MainItem): String {
            return when {
                source is MainItem.App && target is MainItem.App -> "create_group"
                source is MainItem.App && target is MainItem.Group -> "add_to_group"
                source is MainItem.Group && target is MainItem.App -> "add_to_group"
                source is MainItem.Group && target is MainItem.Group -> "merge_groups"
                else -> "none"
            }
        }

        /**
         * Generate default group name from member displays.
         */
        fun generateGroupName(members: List<SelectedAppDisplay>, fallbackIndex: Int = 1): String {
            if (members.isEmpty()) return "Group $fallbackIndex"
            if (members.size == 2) return "${members[0].label} + ${members[1].label}"
            return members.take(2).joinToString(" + ") { it.label } + if (members.size > 2) " +${members.size - 2}" else ""
        }

        // Static JSON helpers for unit tests (no Context needed)
        fun groupsToJson(groups: List<AppGroup>): String {
            val arr = JSONArray()
            for (g in groups) {
                val obj = JSONObject()
                obj.put("id", g.id)
                obj.put("name", g.name)
                val pkgArr = JSONArray()
                for (pkg in g.packageNames) pkgArr.put(pkg)
                obj.put("pkgs", pkgArr)
                arr.put(obj)
            }
            return arr.toString()
        }

        fun parseGroupsJson(json: String): List<AppGroup> {
            val arr = JSONArray(json)
            val out = mutableListOf<AppGroup>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.getString("id")
                val name = obj.getString("name")
                val pkgsArr = obj.getJSONArray("pkgs")
                val pkgs = mutableListOf<String>()
                for (j in 0 until pkgsArr.length()) pkgs.add(pkgsArr.getString(j))
                out.add(AppGroup(id, name, pkgs))
            }
            return out
        }
    }
}
