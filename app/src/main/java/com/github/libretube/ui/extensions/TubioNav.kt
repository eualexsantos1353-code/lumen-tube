package com.github.libretube.ui.extensions

import androidx.core.content.ContextCompat
import androidx.core.view.updatePadding
import com.github.libretube.R
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * LUMEN TUBIO: floating rounded bar; the active tab is a red pill with icon + label (see TubioNavIndicator).
 * The pill background is inset so the bar keeps its width and stays above the system navigation bar.
 */
fun BottomNavigationView.applyTubioPill(navBarInset: Int = 0) {
    val density = resources.displayMetrics.density
    val side = (14 * density).toInt()
    val gap = (8 * density).toInt()
    val pill = ContextCompat.getDrawable(context, R.drawable.tubio_glass_pill) ?: return
    elevation = 0f
    setBackgroundColor(android.graphics.Color.TRANSPARENT)
    background = android.graphics.drawable.InsetDrawable(pill, side, gap / 2, side, navBarInset + gap)
    itemIconTintList = ContextCompat.getColorStateList(context, R.color.tubio_nav_icon)
    itemTextColor = ContextCompat.getColorStateList(context, R.color.tubio_nav_text)
    updatePadding(left = side + gap, top = gap + gap / 2, right = side + gap, bottom = navBarInset + gap * 2)
}
