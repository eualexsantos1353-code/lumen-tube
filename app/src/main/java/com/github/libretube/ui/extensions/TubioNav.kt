package com.github.libretube.ui.extensions

import android.view.View
import android.view.ViewTreeObserver
import androidx.core.content.ContextCompat
import androidx.core.view.updatePadding
import com.github.libretube.R
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * LUMEN TUBIO: same bar as the Lumen app — a floating rounded pill in the middle (Início · Biblioteca ·
 * Downloads · Explorar) with two round buttons beside it (the "Eu" circle on the right (profile + Biblioteca); Mandar pra TV moved to the top bar).
 * The pill background is inset so the bar stays above the system navigation bar.
 */
private const val CIRCLE_DP = 66
private const val EDGE_DP = 10
private const val GAP_DP = 8

fun BottomNavigationView.applyTubioPill(navBarInset: Int = 0) {
    val density = resources.displayMetrics.density
    val side = ((EDGE_DP + CIRCLE_DP + GAP_DP) * density).toInt() // right: room for the "Eu" circle
    val left = (EDGE_DP * 2 * density).toInt()
    val gap = (GAP_DP * density).toInt()
    val pill = ContextCompat.getDrawable(context, R.drawable.tubio_glass_pill) ?: return
    setTag(R.id.tubioNavAvatar, navBarInset)
    // float above the screen content (no shadow box)
    outlineProvider = null
    elevation = 8 * density
    setBackgroundColor(android.graphics.Color.TRANSPARENT)
    background = android.graphics.drawable.InsetDrawable(pill, left, gap / 2, side, navBarInset + gap)
    itemIconTintList = ContextCompat.getColorStateList(context, R.color.tubio_nav_icon)
    itemTextColor = ContextCompat.getColorStateList(context, R.color.tubio_nav_text)
    updatePadding(left = left + gap, top = gap / 2, right = side + gap, bottom = navBarInset + gap)
}

/** keeps the two circles vertically centred on the pill and following it when the bar hides */
fun BottomNavigationView.attachTubioCircles(vararg circles: View) {
    val density = resources.displayMetrics.density
    val gap = (GAP_DP * density).toInt()
    val listener = ViewTreeObserver.OnPreDrawListener {
        val inset = (getTag(R.id.tubioNavAvatar) as? Int) ?: 0
        val pillTop = gap / 2f
        val pillBottom = height - (inset + gap).toFloat()
        val centre = y + (pillTop + pillBottom) / 2f
        circles.forEach { c ->
            val vis = if (visibility == View.VISIBLE) View.VISIBLE else View.GONE
            if (c.visibility != vis) c.visibility = vis
            val targetY = centre - c.height / 2f
            if (c.y != targetY) c.y = targetY
            c.alpha = alpha
        }
        true
    }
    viewTreeObserver.addOnPreDrawListener(listener)
}

/**
 * The screen content now runs under the floating bar: give the outermost vertical list of each screen
 * room at the bottom so the last item can scroll above the bar.
 */
fun View.applyTubioBottomRoom(room: Int) {
    when (this) {
        is androidx.recyclerview.widget.RecyclerView -> {
            val lm = layoutManager
            val horizontal = (lm as? androidx.recyclerview.widget.LinearLayoutManager)?.orientation ==
                androidx.recyclerview.widget.RecyclerView.HORIZONTAL
            if (!horizontal) { padForBar(room); return }
        }
        is android.widget.ScrollView, is androidx.core.widget.NestedScrollView -> { padForBar(room); return }
        is com.google.android.material.floatingactionbutton.FloatingActionButton,
        is com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton -> {
            translationY = -room.toFloat() // keep the "+" buttons above the bar
            return
        }
        is androidx.viewpager2.widget.ViewPager2 -> {
            // pages are fragments of their own; handled when their views are created
            return
        }
    }
    if (this is android.view.ViewGroup) for (i in 0 until childCount) getChildAt(i).applyTubioBottomRoom(room)
}

private fun View.padForBar(room: Int) {
    if (getTag(R.id.tubioNavAvatar) == true) return
    setTag(R.id.tubioNavAvatar, true)
    (this as? android.view.ViewGroup)?.clipToPadding = false
    setPadding(paddingLeft, paddingTop, paddingRight, paddingBottom + room)
}
