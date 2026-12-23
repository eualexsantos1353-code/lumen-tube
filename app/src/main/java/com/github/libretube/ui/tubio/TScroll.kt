package com.github.libretube.ui.tubio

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
