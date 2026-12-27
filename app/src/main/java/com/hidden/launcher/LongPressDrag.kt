package com.hidden.launcher

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * Pure decision logic for the tile long-press gesture, shared by the home
 * grid and the open-folder grid:
 *
 * - Long-press and release without moving  -> release action
 *   (App info for an installed app, remove dialog for an unavailable tile,
 *   group options for a folder tile).
 * - Long-press, then move past touch slop  -> start the drag
 *   (group / reorder on home, drag-out / reorder inside a folder).
 * - A plain tap (no long-press) is never consumed here, so normal clicks
 *   and scrolling behave exactly as before.
 */
object LongPressGesture {

    /** True when this move should turn a held long-press into a drag. */
    fun shouldStartDrag(
        longPressed: Boolean,
        dragStarted: Boolean,
        canDrag: Boolean,
        dx: Float,
        dy: Float,
        touchSlop: Int
    ): Boolean =
        longPressed && !dragStarted && canDrag &&
            hypot(dx.toDouble(), dy.toDouble()) > touchSlop

    /** True when releasing now should fire the long-press release action. */
    fun shouldFireRelease(longPressed: Boolean, dragStarted: Boolean): Boolean =
        longPressed && !dragStarted
}

/**
 * Touch/long-click wiring for one tile. One instance per ViewHolder;
 * [bind] re-points it at the current item's actions. State resets on every
 * ACTION_DOWN, so a recycled holder can never inherit a stale gesture.
 */
class LongPressDragTouch : View.OnTouchListener {

    private var downX = 0f
    private var downY = 0f
    private var longPressed = false
    private var dragStarted = false
    private var canDrag = false
    private var onRelease: () -> Unit = {}
    private var onDragStart: (View) -> Unit = {}

    /**
     * Install on [view]. [onRelease] fires on long-press-and-release;
     * [onDragStart] fires once when a held long-press moves past slop
     * (only when [canDrag]).
     */
    fun bind(
        view: View,
        canDrag: Boolean,
        onRelease: () -> Unit,
        onDragStart: (View) -> Unit
    ) {
        this.canDrag = canDrag
        this.onRelease = onRelease
        this.onDragStart = onDragStart
        longPressed = false
        dragStarted = false
        view.setOnTouchListener(this)
        view.setOnLongClickListener {
            longPressed = true
            dragStarted = false
            // The finger is committed to this tile now: don't let the grid
            // steal the gesture for scrolling mid-long-press.
            view.parent?.requestDisallowInterceptTouchEvent(true)
            true
        }
    }

    /** Detach completely (placeholder tiles). */
    fun unbind(view: View) {
        view.setOnTouchListener(null)
        view.setOnLongClickListener(null)
        longPressed = false
        dragStarted = false
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                longPressed = false
                dragStarted = false
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(view.context).scaledTouchSlop
                if (LongPressGesture.shouldStartDrag(
                        longPressed, dragStarted, canDrag,
                        event.x - downX, event.y - downY, slop
                    )
                ) {
                    dragStarted = true
                    onDragStart(view)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (LongPressGesture.shouldFireRelease(longPressed, dragStarted)) {
                    longPressed = false
                    onRelease()
                    return true // consume: no click after a long-press
                }
                longPressed = false
                dragStarted = false
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressed = false
                dragStarted = false
            }
        }
        return false
    }
}
