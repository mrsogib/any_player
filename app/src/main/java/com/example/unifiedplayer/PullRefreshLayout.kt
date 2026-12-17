package com.example.unifiedplayer

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ProgressBar

/** Minimal pull-down-to-refresh container (no extra libraries). Child 1 is the scrolling content. */
class PullRefreshLayout(c: Context, a: AttributeSet?) : FrameLayout(c, a) {
    private val d = c.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val max = 120 * d
    private val threshold = 72 * d
    private val hold = 56 * d
    private val spinner = ProgressBar(c)
    private var startY = 0f
    private var pulling = false
    /** furthest pull of the current touch; used to tell "released down" from "pulled back up" */
    private var peak = 0f
    private var refreshing = false
    private var listener: (() -> Unit)? = null

    init {
        spinner.visibility = GONE
        addView(spinner, FrameLayout.LayoutParams((32 * d).toInt(), (32 * d).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    fun setOnRefreshListener(r: () -> Unit) { listener = r }

    private fun content(): View? = if (childCount > 1) getChildAt(1) else null

    fun setRefreshing(r: Boolean) {
        val c = content() ?: return
        if (r) {
            refreshing = true
            spinner.visibility = VISIBLE
            spinner.alpha = 1f
            spinner.translationY = (hold - 32 * d) / 2
            c.animate().translationY(hold).setDuration(150).start()
        } else {
            refreshing = false
            c.animate().translationY(0f).setDuration(200).withEndAction {
                // a new refresh may have started during the 200 ms: do not hide its spinner
                if (!refreshing) spinner.visibility = GONE
            }.start()
        }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        val c = content()
        if (c == null || refreshing) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = e.y
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.y - startY > slop && !c.canScrollVertically(-1)) {
                    pulling = true
                    peak = 0f
                    startY = e.y - slop
                    return true
                }
            }
        }
        return pulling
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = content()
        if (c == null || !pulling) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val off = Math.max(0f, Math.min(max, (e.y - startY) * 0.5f))
                c.translationY = off
                if (off > peak) peak = off
                spinner.visibility = VISIBLE
                spinner.alpha = Math.min(1f, off / threshold)
                spinner.translationY = Math.max(0f, (off - 32 * d) / 2)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pulling = false
                val l = listener
                // Refresh only when the finger is LIFTED while the list is still pulled down past the threshold.
                // - holding the pull does nothing until the finger is lifted (nothing starts on a timer);
                // - pulling down and then moving the finger back up cancels it, even if it is lifted while the
                //   list is still a little pulled (more than 12dp back from the furthest point = pulled back);
                // - a cancelled touch (ACTION_CANCEL) never refreshes.
                val pulledBack = c.translationY < peak - 12 * d
                if (e.actionMasked == MotionEvent.ACTION_UP && c.translationY >= threshold && !pulledBack && l != null) {
                    setRefreshing(true)
                    l()
                } else {
                    setRefreshing(false)
                }
                return true
            }
        }
        return true
    }
}
