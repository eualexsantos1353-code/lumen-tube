package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.github.libretube.R
import com.github.libretube.helpers.TubioAccount
import kotlin.math.abs

/**
 * LUMEN TUBIO: the approved bar ("barra 3"): pill with the icons of the mode and the account's photo outside it, on the
 * right. No labels, red disc behind the active icon. A finger that slides over the pill (starting on it) switches between
 * Vídeo and Música.
 */
class TNavBar @JvmOverloads constructor(c: Context, attrs: AttributeSet? = null) : LinearLayout(c, attrs) {
    private class Tab(val id: Int, val disc: FrameLayout, val icon: ImageView, val name: String)
    private val tabs = mutableListOf<Tab>()
    private val photo = TAvatar(c, 23f, T.W)
    private val ring = View(c)
    var onTab: (Int) -> Unit = {}
    /** +1 = the icons leave to the left, -1 = to the right */
    var onMode: (Int) -> Unit = {}
    private var mode = 0
    private var current = R.id.homeFragment

    private val video = listOf(Triple(R.id.homeFragment, "navHome", "Início"), Triple(R.id.subscriptionsFragment, "navSubs", "Inscrições"),
        Triple(R.id.downloadsFragment, "navDown", "Downloads"), Triple(R.id.trendsFragment, "navExplore", "Explorar"))
    private val songs = listOf(Triple(R.id.musicHomeFragment, "navHome", "Início"), Triple(R.id.musicExploreFragment, "navExplore", "Explorar"),
        Triple(R.id.musicLibraryFragment, "vlib", "Biblioteca"), Triple(R.id.musicSearchFragment, "search", "Pesquisar"))
    private val pods = listOf(Triple(R.id.podHomeFragment, "navHome", "Início"), Triple(R.id.podExploreFragment, "navExplore", "Explorar"),
        Triple(R.id.podLibraryFragment, "vlib", "Biblioteca"), Triple(R.id.podSearchFragment, "search", "Pesquisar"))
    private fun of(m: Int) = listOf(video, songs, pods)[m]

    private val pill = object : LinearLayout(c) {
        private var x0 = 0f; private var y0 = 0f; private var sliding = false
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; sliding = false }
                MotionEvent.ACTION_MOVE -> if (abs(e.rawX - x0) > slop && abs(e.rawX - x0) > abs(e.rawY - y0)) { sliding = true; parent.requestDisallowInterceptTouchEvent(true); return true }
            }
            return false
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val dx = e.rawX - x0; val far = dp(56)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> { if (!sliding && abs(dx) > slop) sliding = true; if (sliding) follow(dx, abs(dx) > far) }
                MotionEvent.ACTION_UP -> { if (sliding && abs(dx) > far) { settle(false); onMode(if (dx < 0) 1 else -1) } else settle(true); sliding = false }
                MotionEvent.ACTION_CANCEL -> { settle(true); sliding = false }
            }
            return true
        }
        private fun follow(dx: Float, ready: Boolean) {
            translationX = dx * .22f
            background = shape(T.PILL, dp(99).toFloat(), dp(1), if (ready) T.RED else T.MUT2)
            tabs.forEach { it.disc.translationX = dx * .16f; it.disc.alpha = 1f - .55f * (abs(dx) / far()).coerceAtMost(1f) }
        }
        private fun far() = dp(56).toFloat()
        private fun settle(back: Boolean) {
            background = shape(T.PILL, dp(99).toFloat(), dp(1), T.LINE)
            animate().translationX(0f).setDuration(if (back) 260 else 0).start()
            tabs.forEach { it.disc.animate().translationX(0f).alpha(1f).setDuration(260).start() }
        }
    }.apply {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
        background = shape(T.PILL, dp(99).toFloat(), dp(1), T.LINE)
        padDp(6, 6, 6, 6)
        elevation = dp(14).toFloat()
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false; clipToPadding = false
        put(pill, h = 62, weight = 1f)
        fill(0)
        put(FrameLayout(c).apply {
            clipChildren = false
            put(ring, 63, 63, Gravity.CENTER)
            put(photo, 55, 55, Gravity.CENTER)
            contentDescription = "Eu, sua conta"
            tap { onTab(if (mode == 0) R.id.libraryFragment else 0) }
        }, 63, 63, l = 6, r = -4)
        refreshPhoto()
        select(R.id.homeFragment)
    }

    private fun fill(dir: Int) {
        pill.removeAllViews(); tabs.clear()
        of(mode).forEachIndexed { i, (id, icon, label) ->
            val img = context.tIcon(icon, 25f, T.ICON, 1.8f)
            val disc = FrameLayout(context).apply { put(img, MATCH, MATCH) }
            pill.put(FrameLayout(context).apply {
                put(disc, 48, 48, Gravity.CENTER)
                contentDescription = label
                tap { onTab(id) }
            }, h = 48, weight = 1f)
            tabs += Tab(id, disc, img, icon)
            // the icons of the other mode come in from the side the finger was going to
            if (dir != 0 && !T.reduceMotion(context)) { disc.translationX = dir * dp(30).toFloat(); disc.alpha = 0f; disc.scaleX = .68f; disc.scaleY = .68f
                disc.animate().translationX(0f).alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(i * 40L).setDuration(380).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start() }
        }
    }

    fun setMode(m: Int, dir: Int) { mode = m; fill(dir); select(current) }
    /** from the arrows of the pill: where the finger is going */
    val inVideo get() = mode == 0

    fun refreshPhoto() {
        photo.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFF5A4E.toInt(), 0xFFB30F08.toInt()))
            .apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        photo.set(TubioAccount.avatar, TubioAccount.name.ifEmpty { "Alexsandro" })
    }

    /** the tab that is open; other screens (channel, playlist…) keep the last one */
    fun select(id: Int) {
        val known = id == R.id.libraryFragment || of(mode).any { it.first == id }
        if (!known) return
        current = id
        tabs.forEach { t ->
            val on = t.id == id
            t.disc.background = if (on) oval(T.RED) else null
            t.icon.setTIcon(t.name, 25f, if (on) T.W else T.ICON, 1.8f)
            (t.disc.parent as View).isSelected = on
        }
        val me = id == R.id.libraryFragment
        ring.background = if (me) oval(0, dp(2), T.RED) else null
        photo.foreground = oval(0, dp(1.5f), if (me) T.TXT else T.LINE)
    }
}
