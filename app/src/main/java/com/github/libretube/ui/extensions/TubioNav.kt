package com.github.libretube.ui.extensions

import androidx.core.content.ContextCompat
import androidx.core.view.updatePadding
import com.github.libretube.R
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * LUMEN TUBIO: solid bottom bar (4 tabs), red active icon, no pill indicator. Keeps the bar above the system
 * navigation bar (navBarInset).
 */
fun BottomNavigationView.applyTubioPill(navBarInset: Int = 0) {
    val density = resources.displayMetrics.density
    elevation = 0f
    isItemActiveIndicatorEnabled = false
    background = ContextCompat.getDrawable(context, R.drawable.tubio_glass_pill)
    itemIconTintList = ContextCompat.getColorStateList(context, R.color.tubio_nav_icon)
    itemTextColor = ContextCompat.getColorStateList(context, R.color.tubio_nav_text)
    updatePadding(left = 0, top = (4 * density).toInt(), right = 0, bottom = navBarInset + (2 * density).toInt())
}
