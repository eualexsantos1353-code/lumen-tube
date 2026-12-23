package com.github.libretube.ui.tubio

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.github.libretube.R
import com.github.libretube.helpers.TubioAccount

/**
 * LUMEN TUBIO: the approved bar ("barra 3"): pill with four icons and the account's photo outside it, on the right.
 * No labels, red disc behind the active icon. It follows the (invisible) navigation view that holds the tabs.
 */
class TNavBar @JvmOverloads constructor(c: Context, attrs: AttributeSet? = null) : LinearLayout(c, attrs) {
    private class Tab(val id: Int, val disc: FrameLayout, val icon: ImageView, val name: String)
    private val tabs = mutableListOf<Tab>()
    private val photo = TAvatar(c, 23f)
    private val ring = View(c)
    var onTab: (Int) -> Unit = {}

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false; clipToPadding = false
        val pill = c.row {
            background = shape(0xED111114.toInt(), dp(99).toFloat(), dp(1), 0x21FFFFFF)
            padDp(6, 6, 6, 6)
            elevation = dp(14).toFloat()
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        listOf(
            Triple(R.id.homeFragment, "navHome", "Início"), Triple(R.id.subscriptionsFragment, "navSubs", "Inscrições"),
            Triple(R.id.downloadsFragment, "navDown", "Downloads"), Triple(R.id.trendsFragment, "navExplore", "Explorar")
        ).forEach { (id, icon, label) ->
            val img = c.tIcon(icon, 25f, 0xFFC9C9D1.toInt(), 1.8f)
            val disc = FrameLayout(c).apply { put(img, MATCH, MATCH) }
            pill.put(FrameLayout(c).apply {
                put(disc, 48, 48, Gravity.CENTER)
                contentDescription = label
                tap { onTab(id) }
            }, h = 48, weight = 1f)
            tabs += Tab(id, disc, img, icon)
        }
        put(pill, h = 62, weight = 1f)
        put(FrameLayout(c).apply {
            clipChildren = false
            put(ring, 63, 63, Gravity.CENTER)
            put(photo, 55, 55, Gravity.CENTER)
            contentDescription = "Eu"
            tap { onTab(R.id.libraryFragment) }
        }, 63, 63, l = 6, r = -4)
        refreshPhoto()
        select(R.id.homeFragment)
    }

    fun refreshPhoto() {
        photo.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFF3B30.toInt(), 0xFFB3001B.toInt()))
            .apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        photo.set(TubioAccount.avatar, TubioAccount.name.ifEmpty { "Alexsandro" })
    }

    /** the tab that is open; other screens (channel, playlist…) keep the last one */
    fun select(id: Int) {
        if (id != R.id.libraryFragment && tabs.none { it.id == id }) return
        tabs.forEach { t ->
            val on = t.id == id
            t.disc.background = if (on) oval(T.RED) else null
            t.icon.setTIcon(t.name, 25f, if (on) T.TXT else 0xFFC9C9D1.toInt(), 1.8f)
            (t.disc.parent as View).isSelected = on
        }
        val me = id == R.id.libraryFragment
        ring.background = if (me) oval(0, dp(2), T.RED) else null
        photo.foreground = oval(0, dp(1.5f), if (me) T.TXT else 0x59FFFFFF)
    }
}
