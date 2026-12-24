package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.github.libretube.api.obj.Segment
import com.github.libretube.util.VSkip

/** VIBE: over the video, "Pulei: patrocínio | Voltar" or "Pular abertura". It lays its button out by itself, whatever the player is doing. */
@SuppressLint("ViewConstructor")
class VSkipBox(c: Context) : FrameLayout(c) {
    private var key = ""
    init { isClickable = false; clipChildren = false; keepLaidOut() }
    /** [up] = room for the buttons of the player, in dp */
    fun show(name: String?, undo: Boolean, full: Boolean, up: Int, act: () -> Unit) {
        val k = if (name == null) "" else "$name|$undo|$full|$up"
        if (k == key) return
        val before = key; key = k
        if (name == null) { removeAllViews(); return }
        // only the height changed: the same button moves
        if (childCount == 1 && before.substringBeforeLast("|") == k.substringBeforeLast("|")) { (getChildAt(0).layoutParams as LayoutParams).bottomMargin = dp(up); requestLayout(); return }
        removeAllViews()
        put(context.row {
            gravity = Gravity.CENTER; padDp(16, 0, 16, 0); elevation = dp(6).toFloat()
            if (undo) { background = shape(0xF2141416.toInt(), dp(99).toFloat(), dp(1), 0x2BFFFFFF)
                put(context.dText("Pulei: ${name.lowercase()}", 13.5f, 800, lines = 1)); put(View(context).apply { setBackgroundColor(0x2EFFFFFF) }, 1, 18, l = 9, r = 9); put(context.dText("Voltar", 13.5f, 800, 0xFFFF8279.toInt(), 1)); contentDescription = "Voltar pro trecho pulado: $name"
            } else { background = shape(T.W, dp(99).toFloat()); put(context.dText("Pular ${name.lowercase()}", 13.5f, 800, T.K, 1), r = 9); put(context.tIcon("next", 16f, T.K), 16, 16); contentDescription = "Pular $name" }
            tap { act() }
        }, WRAP, 44, Gravity.BOTTOM or Gravity.END, r = if (full) 24 else 12, b = up)
    }
}

/** the thin line at the bottom of the video in portrait: how far it is, and the coloured marks */
class VThinLine(c: Context) : View(c) {
    private val p = Paint()
    private var marks: List<Segment> = emptyList(); private var sec = 0f
    var fraction = 0f; set(v) { if (field != v) { field = v; invalidate() } }
    fun set(l: List<Segment>, seconds: Float) { val m = VSkip.marks(l); if (m == marks && seconds == sec) return; marks = m; sec = seconds; invalidate() }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = 0x40FFFFFF; cv.drawRect(0f, 0f, w, h, p)
        p.color = T.RED; cv.drawRect(0f, 0f, w * fraction.coerceIn(0f, 1f), h, p)
        if (sec > 0) marks.forEach { val (a, b) = it.segmentStartAndEnd; p.color = VSkip.of(it.category)?.color ?: return@forEach; cv.drawRect(w * (a / sec).coerceIn(0f, 1f), 0f, w * (b / sec).coerceIn(0f, 1f), h, p) }
    }
}
