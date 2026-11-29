package com.example.unifiedplayer;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

/** Minimal pull-down-to-refresh container (no extra libraries). Child 1 is the scrolling content. */
public class PullRefreshLayout extends FrameLayout {
    private final ProgressBar spinner;
    private final int slop;
    private final float d, max, threshold, hold;
    private float startY;
    private boolean pulling, refreshing;
    private Runnable listener;

    public PullRefreshLayout(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        max = 120 * d;
        threshold = 72 * d;
        hold = 56 * d;
        spinner = new ProgressBar(c);
        spinner.setVisibility(GONE);
        addView(spinner, new LayoutParams((int) (32 * d), (int) (32 * d), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    }

    public void setOnRefreshListener(Runnable r) { listener = r; }

    private View content() { return getChildCount() > 1 ? getChildAt(1) : null; }

    public void setRefreshing(boolean r) {
        final View c = content();
        if (c == null) return;
        if (r) {
            refreshing = true;
            spinner.setVisibility(VISIBLE);
            spinner.setAlpha(1f);
            spinner.setTranslationY((hold - 32 * d) / 2);
            c.animate().translationY(hold).setDuration(150).start();
        } else {
            refreshing = false;
            c.animate().translationY(0).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() { spinner.setVisibility(GONE); }
            }).start();
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        View c = content();
        if (c == null || refreshing) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startY = e.getY();
                pulling = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getY() - startY > slop && !c.canScrollVertically(-1)) {
                    pulling = true;
                    startY = e.getY() - slop;
                    return true;
                }
                break;
        }
        return pulling;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        View c = content();
        if (c == null || !pulling) return super.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                float off = Math.max(0f, Math.min(max, (e.getY() - startY) * 0.5f));
                c.setTranslationY(off);
                spinner.setVisibility(VISIBLE);
                spinner.setAlpha(Math.min(1f, off / threshold));
                spinner.setTranslationY(Math.max(0f, (off - 32 * d) / 2));
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                pulling = false;
                if (e.getActionMasked() == MotionEvent.ACTION_UP && c.getTranslationY() >= threshold && listener != null) {
                    setRefreshing(true);
                    listener.run();
                } else {
                    setRefreshing(false);
                }
                return true;
        }
        return true;
    }
}
