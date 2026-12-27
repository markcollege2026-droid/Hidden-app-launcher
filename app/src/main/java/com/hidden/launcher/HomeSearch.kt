package com.hidden.launcher

/**
 * Pure home-screen search filtering. No PackageManager work: it only filters
 * the items the grid already rendered, so typing never triggers a refresh.
 *
 * Matching is case-insensitive substring on labels and package names.
 * A group whose name matches keeps all its members; a group that only
 * matches through some members is shown with just those members, so the
 * user sees exactly why it matched.
 */
object HomeSearch {

    fun filterItems(items: List<MainItem>, query: String): List<MainItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items
        return items.mapNotNull { item ->
            when (item) {
                is MainItem.App ->
                    if (matches(item.display, q)) item else null
                is MainItem.Group -> when {
                    item.group.name.lowercase().contains(q) -> item
                    else -> {
                        val members = item.memberDisplays.filter { matches(it, q) }
                        if (members.isEmpty()) null
                        else MainItem.Group(item.group, members)
                    }
                }
            }
        }
    }

    private fun matches(display: SelectedAppDisplay, queryLowercase: String): Boolean =
        display.label.lowercase().contains(queryLowercase) ||
            display.packageName.lowercase().contains(queryLowercase)
}
