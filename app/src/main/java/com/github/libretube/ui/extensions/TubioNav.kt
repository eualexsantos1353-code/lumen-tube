package com.github.libretube.ui.extensions

import android.view.View
import com.github.libretube.R
import com.google.android.material.bottomnavigation.BottomNavigationView

/** room of the invisible tab holder: from the bottom of the screen to where the mini player sits (92 dp) */
fun BottomNavigationView.applyTubioRoom(navBarInset: Int, bar: View) {
    setPadding(0, 0, 0, navBarInset)
    (bar.layoutParams as android.view.ViewGroup.MarginLayoutParams).let { lp ->
        // the pill stays 14 dp above the system bar
        val m = (13 * resources.displayMetrics.density).toInt() + navBarInset
        if (lp.bottomMargin != m) { lp.bottomMargin = m; bar.layoutParams = lp }
    }
}

/** the bar is always there, also over the video; it only leaves when [hidden] (music full screen, floating window) */
fun View.showTubioBarUnless(hidden: () -> Boolean) {
    viewTreeObserver.addOnPreDrawListener {
        val vis = if (hidden()) View.INVISIBLE else View.VISIBLE
        if (visibility != vis) visibility = vis
        true
    }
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
