package com.github.libretube.ui.tubio

import android.app.Activity
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** LUMEN TUBIO: short opening (0.9 s), never holds the app; any tap skips it */
object TSplash {
    private var shown = false

    fun show(a: Activity) {
        if (shown) return
        shown = true
        val content = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        val bar = View(a).apply { setBackgroundColor(T.RED); pivotX = 0f; scaleX = 0f }
        val view = FrameLayout(a).apply {
            setBackgroundColor(T.BG)
            elevation = a.dp(60).toFloat()
            isClickable = true
            contentDescription = "Lumen Tubio"
        }
        var closing = false
        fun hide() {
            if (closing) return
            closing = true
            view.animate().alpha(0f).setDuration(350).withEndAction { (view.parent as? ViewGroup)?.removeView(view) }.start()
        }
        view.put(a.col {
            gravity = Gravity.CENTER_HORIZONTAL
            put(a.tText(SpannableString("Lumen Tubio.").apply { setSpan(ForegroundColorSpan(T.RED), 11, 12, 0) }, 42f, 900, lines = 1, tracking = -0.8f))
            put(a.tText("Seu YouTube, do seu jeito.", 16f, 500, T.MUT, lineHeight = 1.45f), t = 18)
            put(a.tText("Pular", 13.5f, 700, T.MUT).apply { gravity = Gravity.CENTER; padDp(22, 0, 22, 0); setOnClickListener { hide() } }, WRAP, 48, t = 18)
        }, WRAP, WRAP, Gravity.CENTER)
        val track = FrameLayout(a).apply { background = shape(0xFF2C2C32.toInt(), a.dp(2).toFloat()); clipToOutline = true; addView(bar, MATCH, MATCH) }
        view.put(track, 150, 3, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, b = 64 + 24)
        view.setOnClickListener { hide() }
        content.addView(view, ViewGroup.LayoutParams(MATCH, MATCH))
        bar.animate().scaleX(1f).setDuration(1150).start()
        view.postDelayed({ hide() }, 900)
    }
}
