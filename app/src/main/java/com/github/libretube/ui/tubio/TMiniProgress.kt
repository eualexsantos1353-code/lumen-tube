package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** 3 dp red line at the bottom of the mini player */
class TMiniProgress @JvmOverloads constructor(c: Context, attrs: AttributeSet? = null) : View(c, attrs) {
    private val p = Paint()
    var fraction = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    override fun onDraw(cv: Canvas) {
        p.color = 0x29FFFFFF; cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.color = T.RED; cv.drawRect(0f, 0f, width * fraction, height.toFloat(), p)
    }
}

/** progress line of the video page: 4 dp track, 14 dp knob, 48 dp touch area */
class TSeek(c: Context, private val onSeek: (Float) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dragging = false
    var fraction = 0f
        set(v) { val n = v.coerceIn(0f, 1f); if (!dragging && field != n) { field = n; invalidate() } }
    private var drag = 0f
    override fun onDraw(cv: Canvas) {
        val x0 = dp(20).toFloat(); val x1 = width - x0
        val y = dp(24).toFloat(); val h = dp(2).toFloat()
        val f = if (dragging) drag else fraction
        val x = x0 + (x1 - x0) * f
        p.color = 0x38FFFFFF; cv.drawRoundRect(x0, y - h, x1, y + h, h, h, p)
        p.color = T.RED; cv.drawRoundRect(x0, y - h, x, y + h, h, h, p)
        cv.drawCircle(x, y, dp(if (dragging) 9 else 7).toFloat(), p)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = (width - dp(40)).coerceAtLeast(1)
        drag = ((e.x - dp(20)) / w).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_UP -> { dragging = false; fraction = drag; onSeek(drag) }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        invalidate()
        return true
    }
}
