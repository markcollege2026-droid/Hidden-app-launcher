package com.hidden.launcher

import android.content.Intent

/**
 * Pure decision logic for removing stale (uninstalled) entries from the launcher
 * selection. Kept free of PackageManager/SharedPreferences so it is unit-testable
 * and so every removal path (uninstall broadcast, normal refresh, manual removal)
 * applies exactly the same rules.
 *
 * Performance contract: this object only ever *decides* from data the launcher
 * already has — the package-change broadcast it already receives and the
 * availability results the existing refresh already queried. It never triggers
 * a package scan of its own.
 */
object StaleEntryCleanup {

    /**
     * True only for a genuine uninstall. An update/replacement also broadcasts
     * ACTION_PACKAGE_REMOVED, but with EXTRA_REPLACING=true; the selection must
     * survive that (the replacement package arrives moments later).
     */
    fun isGenuineUninstall(action: String?, replacing: Boolean): Boolean =
        action == Intent.ACTION_PACKAGE_REMOVED && !replacing

    /**
     * Map a failed availability query to a result. Only NameNotFoundException
     * conclusively proves a package is gone; SecurityException and every other
     * failure are transient/unknown and must never delete a selected entry.
     */
    fun availabilityForQueryFailure(packageName: String, nameNotFound: Boolean): AppAvailability =
        if (nameNotFound) AppAvailability.missing(packageName)
        else AppAvailability.unknown(packageName)

    /**
     * Packages the existing refresh conclusively confirmed are no longer
     * installed. Installed-but-disabled apps and query failures are excluded.
     */
    fun confirmedMissingPackages(results: Collection<AppAvailability>): Set<String> =
        results.filter { it.confirmedMissing }.mapTo(HashSet()) { it.packageName }

    /**
     * Remove [toRemove] from the selection and prune groups to match: a group
     * of three keeps its other two members grouped, a group of two dissolves
     * (the survivor becomes a standalone entry), unrelated groups are untouched.
     * Returns the remaining selection and the pruned groups.
     */
    fun removePackages(
        selected: Set<String>,
        groups: List<AppGroup>,
        toRemove: Set<String>
    ): Pair<Set<String>, List<AppGroup>> {
        if (toRemove.isEmpty()) return selected to groups
        val remaining = selected - toRemove
        return remaining to PrefsHelper.pruneGroups(groups, remaining)
    }
}
