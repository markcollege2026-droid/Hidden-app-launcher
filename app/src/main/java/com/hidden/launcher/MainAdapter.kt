package com.hidden.launcher

import android.content.ClipData
import android.content.ClipDescription
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.TypedValue
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView

class MainAdapter(
    private val onAppClicked: (SelectedAppDisplay) -> Unit,
    /** Long-press-and-release on an unavailable tile: manual removal. */
    private val onAppLongClicked: (SelectedAppDisplay) -> Unit = {},
    /** Long-press-and-release on an installed app tile: open App info. */
    private val onAppInfoClicked: (SelectedAppDisplay) -> Unit = {},
    private val onGroupClicked: (AppGroup, List<SelectedAppDisplay>, View) -> Unit,
    private val onGroupLongClicked: (AppGroup) -> Unit,
    private val onAppDroppedOnto: (dragged: MainItem, target: MainItem) -> Unit,
    /** Edge drop: reorder [dragged] to just before/after [target]. */
    private val onReorder: (dragged: MainItem, target: MainItem, before: Boolean) -> Unit = { _, _, _ -> },
    private val onRemoveFromGroupDropped: (groupId: String, packageName: String, target: MainItem?) -> Unit = { _, _, _ -> },
    /** Live icon-cache lookup (repository LruCache); never touches PackageManager. */
    private val iconLookup: (String) -> Drawable? = { null }
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<MainItem> = emptyList()

    /** When false, tile/folder labels are hidden (icons only). */
    var showLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    /**
     * Icons that arrived after the list was rendered (progressive icon
     * loading). Pruned only via [pruneIcons] against the full selection —
     * never against a submitted list, which may be search-filtered.
     */
    private val iconOverrides = IconOverrides()

    companion object {
        private const val TYPE_APP = 0
        private const val TYPE_GROUP = 1
        private const val PAYLOAD_ICON = "icon"

        /**
         * Resting alpha for a tile. Every bind must set exactly this (and a
         * transparent background): drag feedback temporarily dims views, and
         * a recycled holder that keeps that dim strands the next tile grey.
         */
        fun tileAlpha(isPlaceholder: Boolean, isAvailable: Boolean, launchable: Boolean): Float =
            when {
                isPlaceholder -> 0.5f
                !isAvailable || !launchable -> 0.4f
                else -> 1.0f
            }

        fun tileAlpha(item: MainItem): Float = when (item) {
            is MainItem.App -> tileAlpha(
                item.display.isPlaceholder, item.display.isAvailable, item.display.launchable
            )
            // A folder tile itself is never dimmed; unavailable members dim
            // only their preview icons.
            is MainItem.Group -> 1.0f
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        // Never let drag/search-era dimming ride a recycled holder.
        holder.itemView.alpha = 1.0f
        holder.itemView.setBackgroundColor(Color.TRANSPARENT)
        super.onViewRecycled(holder)
    }

    fun submitList(newItems: List<MainItem>) {
        // Deliberately no icon pruning here: newItems may be a
        // search-filtered subset, and evicting filtered-out apps' icons
        // stranded their tiles on the grey placeholder when the query
        // cleared. See IconOverrides.
        items = newItems
        notifyDataSetChanged()
    }

    /** Drop icon overrides for packages no longer selected (full selection). */
    fun pruneIcons(liveSelection: Set<String>) {
        iconOverrides.pruneTo(liveSelection)
    }

    /**
     * Attach a progressively loaded icon without rebuilding the whole grid.
     * Only affected app tiles / folder previews are re-bound.
     */
    fun setIcon(packageName: String, icon: Drawable) {
        iconOverrides.put(packageName, icon)
        for (position in items.indices) {
            val item = items[position]
            val affected = when (item) {
                is MainItem.App -> item.display.packageName == packageName
                is MainItem.Group -> packageName in item.group.packageNames
            }
            if (affected) notifyItemChanged(position, PAYLOAD_ICON)
        }
    }

    fun getItemAt(position: Int): MainItem? = items.getOrNull(position)

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is MainItem.App -> TYPE_APP
            is MainItem.Group -> TYPE_GROUP
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when (viewType) {
            TYPE_GROUP -> {
                val view = LayoutInflater.from(parent.context).inflate(R.layout.item_group, parent, false)
                GroupViewHolder(view)
            }
            else -> {
                val view = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
                AppViewHolder(view)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        when (holder) {
            is AppViewHolder -> holder.bind(item as MainItem.App)
            is GroupViewHolder -> holder.bind(item as MainItem.Group)
        }
        holder.itemView.setOnDragListener { v, event ->
            handleDragEvent(v, event, item)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        // Progressive icon update: only swap the drawable, keep everything else intact.
        if (payloads.contains(PAYLOAD_ICON) && holder is AppViewHolder) {
            holder.bindIcon((items[position] as MainItem.App).display)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun getItemCount(): Int = items.size

    private fun handleDragEvent(view: View, event: DragEvent, targetItem: MainItem): Boolean {
        // Drags out of a folder ("remove:…") always mean remove/place, never
        // reorder; home-tile drags split by drop zone (center = group,
        // edge = reorder). ClipData itself is only readable on DROP, but
        // the label is visible throughout.
        val isRemoveDrag = event.clipDescription?.label?.toString() == "group_member"
        fun highlight(zone: HomeOrder.DropZone) {
            view.alpha = 0.5f
            view.setBackgroundColor(
                Color.parseColor(
                    when {
                        isRemoveDrag || zone == HomeOrder.DropZone.GROUP -> "#3300BCD4"
                        zone == HomeOrder.DropZone.BEFORE -> "#334CAF50"
                        else -> "#33FF9800"
                    }
                )
            )
        }
        fun clearHighlight() {
            view.alpha = tileAlpha(targetItem)
            view.setBackgroundColor(Color.TRANSPARENT)
        }
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                return event.clipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true
            }
            DragEvent.ACTION_DRAG_ENTERED -> {
                highlight(HomeOrder.dropZone(event.x, view.width))
                return true
            }
            DragEvent.ACTION_DRAG_LOCATION -> {
                // Live zone feedback: cyan center (group), green left edge
                // (insert before), orange right edge (insert after).
                highlight(HomeOrder.dropZone(event.x, view.width))
                return true
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                clearHighlight()
                return true
            }
            DragEvent.ACTION_DROP -> {
                val zone = HomeOrder.dropZone(event.x, view.width)
                clearHighlight()
                val clipData = event.clipData
                if (clipData != null && clipData.itemCount > 0) {
                    val draggedId = clipData.getItemAt(0).text.toString()
                    // Handle removal from group via drag-out (same interaction as creation)
                    if (draggedId.startsWith("remove:")) {
                        val parts = draggedId.split(":", limit = 3)
                        if (parts.size == 3) {
                            val gid = parts[1]
                            val pkg = parts[2]
                            // If dropped back onto same group, treat as place back (no removal)
                            val targetIsSameGroup = targetItem is MainItem.Group && targetItem.group.id == gid
                            if (!targetIsSameGroup) {
                                onRemoveFromGroupDropped(gid, pkg, targetItem)
                            } // else place back — do nothing
                        }
                    } else {
                        val draggedItem = items.find { it.identifier() == draggedId }
                        if (draggedItem != null && draggedItem.identifier() != targetItem.identifier()) {
                            when (zone) {
                                HomeOrder.DropZone.GROUP -> onAppDroppedOnto(draggedItem, targetItem)
                                HomeOrder.DropZone.BEFORE -> onReorder(draggedItem, targetItem, true)
                                HomeOrder.DropZone.AFTER -> onReorder(draggedItem, targetItem, false)
                            }
                        }
                    }
                }
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                clearHighlight()
                return true
            }
        }
        return false
    }

    /** Start the system drag for a tile (grouping / reordering). */
    private fun startTileDrag(view: View, identifier: String) {
        val clip = ClipData.newPlainText("tile", identifier)
        val shadow = View.DragShadowBuilder(view)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            view.startDragAndDrop(clip, shadow, null, 0)
        } else {
            @Suppress("DEPRECATION")
            view.startDrag(clip, shadow, null, 0)
        }
        view.alpha = 0.7f
    }

    inner class AppViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconView: ImageView = itemView.findViewById(R.id.appIcon)
        private val labelView: TextView = itemView.findViewById(R.id.appLabel)
        private val gesture = LongPressDragTouch()

        fun bind(item: MainItem.App) {
            val app = item.display
            itemView.alpha = tileAlpha(app.isPlaceholder, app.isAvailable, app.launchable)
            itemView.setBackgroundColor(Color.TRANSPARENT)
            if (app.isPlaceholder) {
                // Metadata is still loading: lightweight skeleton tile, not an error.
                labelView.text = ""
                labelView.visibility = if (showLabels) View.VISIBLE else View.GONE
                iconView.setImageResource(R.drawable.ic_app_placeholder)
                itemView.setOnClickListener(null)
                gesture.unbind(itemView)
                return
            }
            labelView.text = app.label
            labelView.visibility = if (showLabels) View.VISIBLE else View.GONE
            bindIcon(app)

            if (!app.isAvailable || !app.launchable) {
                labelView.text = if (!app.isAvailable) {
                    "${app.label}\n(${itemView.context.getString(R.string.unavailable)})"
                } else app.label
            }

            itemView.setOnClickListener {
                onAppClicked(app)
            }

            // Long-press and release: App info (installed app) or manual
            // removal (stale/unavailable tile, which has no App info page
            // and is useless to group). Long-press then drag: group/reorder.
            gesture.bind(
                itemView,
                canDrag = app.isAvailable,
                onRelease = {
                    if (app.isAvailable) onAppInfoClicked(app) else onAppLongClicked(app)
                },
                onDragStart = { v -> startTileDrag(v, item.identifier()) }
            )
        }

        /** Resolve the best icon currently available: progressive override, model, placeholder. */
        fun bindIcon(app: SelectedAppDisplay) {
            if (app.isPlaceholder) {
                iconView.setImageResource(R.drawable.ic_app_placeholder)
                return
            }
            val icon = iconOverrides.resolve(app.packageName, app.icon, iconLookup)
            if (icon != null) {
                iconView.setImageDrawable(icon)
            } else {
                iconView.setImageResource(R.drawable.ic_app_placeholder)
            }
        }
    }

    inner class GroupViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val gesture = LongPressDragTouch()
        private val labelView: TextView = itemView.findViewById(R.id.groupLabel)
        private val folderCard: MaterialCardView = itemView.findViewById(R.id.folderCard)
        private val previewGrid: GridLayout = itemView.findViewById(R.id.previewGrid)

        fun bind(item: MainItem.Group) {
            // Group tiles are never dimmed at rest; reset unconditionally so
            // drag feedback on a recycled holder cannot strand this tile grey.
            itemView.alpha = tileAlpha(item)
            itemView.setBackgroundColor(Color.TRANSPARENT)
            val group = item.group
            val members = item.memberDisplays
            labelView.text = group.name
            labelView.visibility = if (showLabels) View.VISIBLE else View.GONE
            buildPreview(members)
            // Whole tile is one touch target: children must not consume
            // touches, or the tile-level click/long-press/drag gesture
            // would only work on the gaps between them.
            folderCard.isClickable = false
            folderCard.isLongClickable = false
            previewGrid.isClickable = false
            previewGrid.isLongClickable = false
            labelView.isClickable = false
            labelView.isLongClickable = false
            itemView.setOnClickListener {
                onGroupClicked(group, members, folderCard)
            }
            // Long-press and release anywhere on the tile: group options.
            // Long-press then drag: reorder / merge / add.
            gesture.bind(
                itemView,
                canDrag = true,
                onRelease = { onGroupLongClicked(group) },
                onDragStart = { startTileDrag(itemView, item.identifier()) }
            )
        }

        private fun buildPreview(members: List<SelectedAppDisplay>) {
            previewGrid.removeAllViews()
            val count = members.size
            val showCount = when {
                count <= 4 -> count
                count <= 9 -> count.coerceAtMost(9)
                else -> 9
            }
            val showMembers = members.take(showCount)
            val (cols, rows) = when (showCount) {
                2 -> 2 to 1
                3 -> 2 to 2
                4 -> 2 to 2
                5, 6 -> 3 to 2
                else -> 3 to 3
            }
            previewGrid.columnCount = cols
            previewGrid.rowCount = rows
            val iconSizeDp = when {
                showCount <= 4 -> 18
                showCount <= 6 -> 14
                else -> 12
            }
            val iconSizePx = dpToPx(iconSizeDp)
            val marginPx = dpToPx(2)
            for (i in showMembers.indices) {
                val iv = ImageView(itemView.context).apply {
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = iconSizePx
                        height = iconSizePx
                        setMargins(marginPx, marginPx, marginPx, marginPx)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                val member = showMembers[i]
                val memberIcon = iconOverrides.resolve(member.packageName, member.icon, iconLookup)
                if (member.isPlaceholder || memberIcon == null) {
                    iv.setImageResource(R.drawable.ic_app_placeholder)
                } else {
                    iv.setImageDrawable(memberIcon)
                }
                if (!member.isAvailable || !member.launchable) {
                    iv.alpha = 0.4f
                }
                previewGrid.addView(iv)
            }
            if (showCount == 3) {
                val placeholder = View(itemView.context).apply {
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = iconSizePx
                        height = iconSizePx
                        setMargins(marginPx, marginPx, marginPx, marginPx)
                    }
                    visibility = View.INVISIBLE
                }
                previewGrid.addView(placeholder)
            }
        }

        private fun dpToPx(dp: Int): Int {
            return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                dp.toFloat(),
                itemView.resources.displayMetrics
            ).toInt()
        }
    }
}
