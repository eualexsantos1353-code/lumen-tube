package com.github.libretube.ui.tubio

import android.view.View
import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/**
 * LUMEN TUBIO: the player lives inside two MotionLayouts, which ignore layout requests while they move; after that
 * new content below (title, next videos, comments) stayed invisible until a scroll. This one lays itself out.
 */
class TScroll @JvmOverloads constructor(c: Context, attrs: AttributeSet? = null) : ScrollView(c, attrs) {
    private var ready = false
    private val again = Runnable {
        if (isLayoutRequested && width > 0 && height > 0 && isAttachedToWindow) {
            measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            layout(left, top, right, bottom)
        }
    }
    init { ready = true }
    override fun requestLayout() {
        super.requestLayout()
        if (ready) { removeCallbacks(again); post(again) }
    }
}

/**
 * The same care for any other view: a screen that opens while the video shrinks to the corner could have its request to be laid
 * out swallowed, and new things (buttons, a live on top) stayed invisible until the next touch.
 */
fun View.keepLaidOut() {
    val v = this
    val check = android.view.ViewTreeObserver.OnPreDrawListener {
        if (v.isLayoutRequested && v.width > 0 && v.height > 0 && !v.isInLayout) {
            v.measure(View.MeasureSpec.makeMeasureSpec(v.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(v.height, View.MeasureSpec.EXACTLY))
            v.layout(v.left, v.top, v.right, v.bottom)
        }
        true
    }
    if (isAttachedToWindow) viewTreeObserver.addOnPreDrawListener(check)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(x: View) { x.viewTreeObserver.addOnPreDrawListener(check) }
        override fun onViewDetachedFromWindow(x: View) { x.viewTreeObserver.removeOnPreDrawListener(check) }
    })
}
