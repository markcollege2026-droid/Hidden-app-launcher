package com.hidden.launcher

/** Home grid ordering, chosen in ⋮ → Sort. Persisted by name. */
enum class SortMode {
    /** Groups first (alphabetical), then standalone apps alphabetical. */
    GROUPS_FIRST,

    /** Groups and apps intermixed A–Z by name/label. */
    ALPHABETICAL,

    /**
     * Most recently launched first (a group counts by its most recent
     * member); never-launched items last, alphabetical among themselves.
     */
    RECENT,

    /**
     * The user's own drag-and-drop order (persisted item identifiers).
     * Dragging a tile to another tile's edge switches to this mode;
     * items not yet in the manual order follow in groups-first order.
     */
    MANUAL;

    companion object {
        fun fromName(name: String?): SortMode =
            values().firstOrNull { it.name == name } ?: GROUPS_FIRST
    }
}
