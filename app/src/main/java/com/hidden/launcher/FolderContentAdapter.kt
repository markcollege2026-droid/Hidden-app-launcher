package com.hidden.launcher

import android.content.ClipData
import android.content.ClipDescription
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Adapter for the open folder view: scrollable grid with full-sized icons
 * and labels. Long-press-and-release opens App info (remove options for an
 * unavailable member); long-press-drag onto another member reorders within
 * the group (left half = before, right half = after); dragging outside the
 * folder panel removes the member (handled by the activity's drop targets).
 */
class FolderContentAdapter(
    private val onAppClicked: (SelectedAppDisplay) -> Unit,
    /** Long-press-and-release on an unavailable member: remove options. */
    private val onAppLongClicked: ((SelectedAppDisplay) -> Unit)? = null,
    /** Long-press-and-release on an installed member: open App info. */
    private val onAppInfoClicked: ((SelectedAppDisplay) -> Unit)? = null,
    /** Drop on another member: reorder dragged package before/after target. */
    private val onMemberReorder: (draggedPackage: String, targetPackage: String, before: Boolean) -> Unit = { _, _, _ -> },
    /** Live icon-cache lookup (repository LruCache); never touches PackageManager. */
    private val iconLookup: (String) -> Drawable? = { null }
) : RecyclerView.Adapter<FolderContentAdapter.ViewHolder>() {

    private var items: List<SelectedAppDisplay> = emptyList()

    /** Mirrors the home grid's label visibility setting. */
    var showLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }
    private var currentGroupId: String? = null
    private val iconOverrides = IconOverrides()

    fun submitList(newItems: List<SelectedAppDisplay>, groupId: String? = null) {
        items = newItems
        currentGroupId = groupId
        // No icon pruning here: newItems is one folder's members, and
        // evicting every other app's icon stranded tiles on the grey
        // placeholder. Pruning happens via pruneIcons(full selection).
        notifyDataSetChanged()
    }

    /** Drop icon overrides for packages no longer selected (full selection). */
    fun pruneIcons(liveSelection: Set<String>) {
        iconOverrides.pruneTo(liveSelection)
    }

    /** Attach an icon that finished loading after the folder was rendered. */
    fun setIcon(packageName: String, icon: Drawable) {
        iconOverrides.put(packageName, icon)
        for (position in items.indices) {
            if (items[position].packageName == packageName) notifyItemChanged(position)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item)
        holder.itemView.setOnDragListener { v, event ->
            handleDragEvent(v, event, item)
        }
    }

    private fun restingAlpha(item: SelectedAppDisplay): Float =
        MainAdapter.tileAlpha(item.isPlaceholder, item.isAvailable, item.launchable)

    private fun handleDragEvent(
        view: View,
        event: DragEvent,
        target: SelectedAppDisplay
    ): Boolean {
        fun highlight() {
            view.alpha = 0.5f
            view.setBackgroundColor(
                Color.parseColor(
                    if (HomeOrder.insertBefore(event.x, view.width)) {
                        "#334CAF50" // insert before
                    } else {
                        "#33FF9800" // insert after
                    }
                )
            )
        }
        fun clearHighlight() {
            view.alpha = restingAlpha(target)
            view.setBackgroundColor(Color.TRANSPARENT)
        }
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                return event.clipDescription?.label?.toString() == "group_member" &&
                    event.clipDescription?.hasMimeType(
                        ClipDescription.MIMETYPE_TEXT_PLAIN
                    ) == true
            }
            DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION -> {
                highlight()
                return true
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                clearHighlight()
                return true
            }
            DragEvent.ACTION_DROP -> {
                val before = HomeOrder.insertBefore(event.x, view.width)
                clearHighlight()
                val text = event.clipData?.getItemAt(0)?.text?.toString() ?: return true
                val parts = text.split(":", limit = 3)
                if (parts.size == 3 && parts[0] == "remove" &&
                    parts[1] == currentGroupId && parts[2] != target.packageName
                ) {
                    onMemberReorder(parts[2], target.packageName, before)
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

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: ViewHolder) {
        holder.itemView.alpha = 1.0f
        holder.itemView.setBackgroundColor(Color.TRANSPARENT)
        super.onViewRecycled(holder)
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val gesture = LongPressDragTouch()
        private val iconView: ImageView = itemView.findViewById(R.id.appIcon)
        private val labelView: TextView = itemView.findViewById(R.id.appLabel)

        fun bind(item: SelectedAppDisplay) {
            itemView.setBackgroundColor(Color.TRANSPARENT)
            labelView.text = item.label
            labelView.visibility = if (showLabels) View.VISIBLE else View.GONE
            val icon = if (item.isPlaceholder) null else iconOverrides.resolve(item.packageName, item.icon, iconLookup)
            if (icon != null) {
                iconView.setImageDrawable(icon)
            } else {
                iconView.setImageResource(R.drawable.ic_app_placeholder)
            }
            if (item.isPlaceholder) {
                itemView.alpha = 0.5f
                itemView.setOnClickListener(null)
                gesture.unbind(itemView)
                return
            }
            if (!item.isAvailable || !item.launchable) {
                itemView.alpha = 0.4f
                labelView.text = "${item.label}\n(${itemView.context.getString(R.string.unavailable)})"
            } else {
                itemView.alpha = 1.0f
            }
            itemView.setOnClickListener {
                onAppClicked(item)
            }

            // Long-press and release: App info (installed member) or remove
            // options (stale/unavailable member). Long-press then drag:
            // drag out of the folder / reorder within it.
            val gid = currentGroupId
            gesture.bind(
                itemView,
                canDrag = item.isAvailable && gid != null,
                onRelease = {
                    if (!item.isAvailable) onAppLongClicked?.invoke(item)
                    else onAppInfoClicked?.invoke(item)
                },
                onDragStart = { v ->
                    if (gid != null) {
                        val clip = ClipData.newPlainText(
                            "group_member", "remove:$gid:${item.packageName}"
                        )
                        val shadow = View.DragShadowBuilder(v)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            v.startDragAndDrop(clip, shadow, null, 0)
                        } else {
                            @Suppress("DEPRECATION")
                            v.startDrag(clip, shadow, null, 0)
                        }
                        v.alpha = 0.7f
                    }
                }
            )
        }
    }
}
