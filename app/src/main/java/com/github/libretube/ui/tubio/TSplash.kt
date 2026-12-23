package com.github.libretube.ui.tubio

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout

/** VIBE: the opening. The sphere lights up once, the name and the line below it show up, and the app is there: 1.6 s in all */
object TSplash {
    private var shown = false

    fun show(a: Activity) {
        if (shown) return
        shown = true
        val content = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        val still = T.reduceMotion(a)
        val sphere = android.widget.ImageView(a).apply { setImageResource(com.github.libretube.R.drawable.vibe_sphere) }
        val name = a.tText("Vibe", 46f, 900, lines = 1, tracking = -0.8f)
        val line = a.tText("Vídeo, música e podcast", 16f, 600, T.MUT, 1)
        val view = FrameLayout(a).apply {
            setBackgroundColor(T.BG); elevation = a.dp(60).toFloat(); isClickable = true; contentDescription = "Vibe"
            put(a.col { gravity = Gravity.CENTER_HORIZONTAL; put(sphere, 190, 190, b = -10); put(name); put(line, t = 10) }, WRAP, WRAP, Gravity.CENTER)
        }
        content.addView(view, ViewGroup.LayoutParams(MATCH, MATCH))
        if (!still) {
            val soft = android.view.animation.DecelerateInterpolator(1.8f)
            sphere.alpha = 0f; sphere.scaleX = .86f; sphere.scaleY = .86f
            sphere.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(550).setInterpolator(soft).start()
            listOf(name to 300L, line to 450L).forEach { (v, wait) -> v.alpha = 0f; v.translationY = a.dp(8).toFloat(); v.animate().alpha(1f).translationY(0f).setStartDelay(wait).setDuration(350).setInterpolator(soft).start() }
        }
        view.postDelayed({ view.animate().alpha(0f).setDuration(if (still) 0 else 250).withEndAction { (view.parent as? ViewGroup)?.removeView(view) }.start() }, 1350)
    }
}
