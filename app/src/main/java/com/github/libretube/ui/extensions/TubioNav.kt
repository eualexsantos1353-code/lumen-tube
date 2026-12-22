package com.github.libretube.ui.extensions

import android.graphics.drawable.InsetDrawable
import androidx.core.content.ContextCompat
import androidx.core.view.updatePadding
import com.github.libretube.R
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * LUMEN TUBIO: floating glass pill navigation. The pill is drawn as an inset background, so the bar keeps its
 * full width (no layout or animation changes) and still sits above the system navigation bar (navBarInset).
 */
fun BottomNavigationView.applyTubioPill(navBarInset: Int = 0) {
    val density = resources.displayMetrics.density
    val side = (18 * density).toInt()
    val gap = (8 * density).toInt()
    val pill = ContextCompat.getDrawable(context, R.drawable.tubio_glass_pill) ?: return
    elevation = 0f
    background = InsetDrawable(pill, side, gap, side, navBarInset + gap)
    updatePadding(left = side + gap, top = gap * 2, right = side + gap, bottom = navBarInset + gap * 2)
}
