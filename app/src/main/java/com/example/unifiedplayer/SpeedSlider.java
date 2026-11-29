package com.example.unifiedplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Speed slider 0.25x - 4x with a dot and label at every 0.25x. */
public class SpeedSlider extends View {
    public interface Listener { void onSpeed(float speed, boolean fromUser); }

    public static final float MIN = 0.25f, MAX = 4.0f;
    private static final DecimalFormat FMT = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US));

    private float value = 1f;
    private Listener listener;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint prog = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public SpeedSlider(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        track.setColor(0xFF666666);
        track.setStrokeWidth(3 * d);
        track.setStrokeCap(Paint.Cap.ROUND);
        prog.setColor(0xFF4CAF50);
        prog.setStrokeWidth(3 * d);
        prog.setStrokeCap(Paint.Cap.ROUND);
        thumb.setColor(0xFF4CAF50);
        text.setColor(0xFFBBBBBB);
        text.setTextSize(11 * d);
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void setListener(Listener l) { listener = l; }
    public float getValue() { return value; }

    public void setValue(float v, boolean fromUser) {
        float r = Math.round(v * 20f) / 20f;
        r = Math.max(MIN, Math.min(MAX, r));
        value = r;
        invalidate();
        if (listener != null) listener.onSpeed(r, fromUser);
    }

    private static String label(float v) {
        String s = FMT.format(v);
        if (s.startsWith("0.")) s = s.substring(1);
        return s + "x";
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), (int) (72 * d));
    }

    private float left() { return 14 * d; }
    private float right() { return getWidth() - 14 * d; }

    @Override protected void onDraw(Canvas c) {
        float l = left(), r = right(), cy = 24 * d, usable = r - l;
        float x = l + (value - MIN) / (MAX - MIN) * usable;
        c.drawLine(l, cy, r, cy, track);
        c.drawLine(l, cy, x, cy, prog);

        float labelW = text.measureText("1.75x") + 6 * d;
        float perTick = usable / 15f;
        int every = 1;
        while (perTick * every < labelW && every < 16) every *= 2;

        for (int j = 1; j <= 16; j++) {
            float v = 0.25f * j;
            float tx = l + (v - MIN) / (MAX - MIN) * usable;
            dot.setColor(tx <= x + 1 ? 0xFF4CAF50 : 0xFF999999);
            c.drawCircle(tx, cy, 3.5f * d, dot);
            if (every == 1 || j % every == 0) c.drawText(label(v), tx, cy + 28 * d, text);
        }
        c.drawCircle(x, cy, 10 * d, thumb);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            float l = left(), r = right();
            float f = Math.max(0f, Math.min(1f, (e.getX() - l) / (r - l)));
            setValue(MIN + f * (MAX - MIN), true);
            return true;
        }
        return a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL || super.onTouchEvent(e);
    }
}
