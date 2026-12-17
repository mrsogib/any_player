package com.example.unifiedplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Speed slider 0.25x - 4x with a dot and label at every 0.25x. */
class SpeedSlider(c: Context) : View(c) {
    fun interface Listener { fun onSpeed(speed: Float, fromUser: Boolean) }

    companion object {
        const val MIN = 0.25f
        const val MAX = 4.0f
        private val FMT = DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US))

        private fun label(v: Float): String {
            var s = FMT.format(v.toDouble())
            if (s.startsWith("0.")) s = s.substring(1)
            return s + "x"
        }
    }

    private var current = 1f
    private var listener: Listener? = null
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val prog = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = c.resources.displayMetrics.density

    init {
        track.color = 0xFF666666.toInt()
        track.strokeWidth = 3 * d
        track.strokeCap = Paint.Cap.ROUND
        prog.color = 0xFF4CAF50.toInt()
        prog.strokeWidth = 3 * d
        prog.strokeCap = Paint.Cap.ROUND
        thumb.color = 0xFF4CAF50.toInt()
        text.color = 0xFFBBBBBB.toInt()
        text.textSize = 11 * d
        text.textAlign = Paint.Align.CENTER
    }

    fun setListener(l: Listener?) { listener = l }
    fun getValue(): Float = current

    fun setValue(v: Float, fromUser: Boolean) {
        var r = Math.round(v * 20f) / 20f
        r = Math.max(MIN, Math.min(MAX, r))
        current = r
        invalidate()
        listener?.onSpeed(r, fromUser)
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (72 * d).toInt())
    }

    private fun left() = 14 * d
    private fun right() = width - 14 * d

    override fun onDraw(c: Canvas) {
        val l = left()
        val r = right()
        val cy = 24 * d
        val usable = r - l
        val x = l + (current - MIN) / (MAX - MIN) * usable
        c.drawLine(l, cy, r, cy, track)
        c.drawLine(l, cy, x, cy, prog)

        val labelW = text.measureText("1.75x") + 6 * d
        val perTick = usable / 15f
        var every = 1
        while (perTick * every < labelW && every < 16) every *= 2

        for (j in 1..16) {
            val v = 0.25f * j
            val tx = l + (v - MIN) / (MAX - MIN) * usable
            dot.color = if (tx <= x + 1) 0xFF4CAF50.toInt() else 0xFF999999.toInt()
            c.drawCircle(tx, cy, 3.5f * d, dot)
            if (every == 1 || j % every == 0) c.drawText(label(v), tx, cy + 28 * d, text)
        }
        c.drawCircle(x, cy, 10 * d, thumb)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            val l = left()
            val r = right()
            val f = Math.max(0f, Math.min(1f, (e.x - l) / (r - l)))
            setValue(MIN + f * (MAX - MIN), true)
            return true
        }
        return a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL || super.onTouchEvent(e)
    }
}
