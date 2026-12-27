package com.hidden.launcher

import android.graphics.drawable.Drawable

/**
 * Icons that arrived after the list was rendered (progressive icon loading),
 * keyed by package name.
 *
 * Retention rule: entries are pruned only against the *full selection*
 * (see [pruneTo]), never against a submitted list. A submitted list may be
 * a search-filtered subset or a single folder's members; pruning to it
 * evicted the icons of every filtered-out app, so tiles that returned when
 * the query cleared fell back to the grey placeholder drawable and stayed
 * "greyed out" until the next refresh. Nothing reloads icons on clear, so
 * that eviction was permanent for the session.
 */
class IconOverrides {

    private val icons = mutableMapOf<String, Drawable>()

    operator fun get(packageName: String): Drawable? = icons[packageName]

    fun put(packageName: String, icon: Drawable) {
        icons[packageName] = icon
    }

    /** Packages currently holding an override (for tests/diagnostics). */
    val packages: Set<String> get() = icons.keys.toSet()

    /**
     * Drop overrides for packages no longer in the selection. Callers must
     * pass the full selected set, not a filtered/folder subset.
     */
    fun pruneTo(liveSelection: Set<String>) {
        icons.keys.retainAll(liveSelection)
    }

    /**
     * Best icon for a tile: progressive override, then the icon baked into
     * the display model, then a live cache lookup. The lookup matters
     * because progressive loading caches icons in the repository before
     * handing them to the adapter; a tile whose override is missing (e.g.
     * it was filtered out when its icon arrived) still finds its real icon
     * instead of rendering the placeholder.
     */
    fun resolve(
        packageName: String,
        modelIcon: Drawable?,
        cacheLookup: (String) -> Drawable?
    ): Drawable? = icons[packageName] ?: modelIcon ?: cacheLookup(packageName)
}
