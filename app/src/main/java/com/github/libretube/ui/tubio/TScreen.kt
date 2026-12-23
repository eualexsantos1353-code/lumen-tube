package com.github.libretube.ui.tubio

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.github.libretube.R
import com.github.libretube.helpers.TubioCast
import kotlinx.coroutines.ensureActive

/**
 * runCatching for work that belongs to a screen: when the screen is gone (or another category was picked) the
 * coroutine really stops here. Plain runCatching swallows the cancellation and goes on over a destroyed screen.
 */
suspend fun <T> tTry(block: suspend () -> T): Result<T> {
    val r = runCatching { block() }
    kotlin.coroutines.coroutineContext.ensureActive()
    return r
}

/** LUMEN TUBIO: base of the five main screens (black background, one vertical list, own big title) */
abstract class TScreen : Fragment() {
    protected var list: TList? = null
    protected var refresh: SwipeRefreshLayout? = null
    protected val ctx get() = requireContext()
    protected open val canRefresh = false
    protected open fun onRefresh() {}
    abstract fun build()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val l = TList(requireContext())
        list = l
        val r = SwipeRefreshLayout(requireContext()).apply {
            setBackgroundColor(T.BG)
            setColorSchemeColors(T.RED)
            setProgressBackgroundColorSchemeColor(T.PANEL2)
            isEnabled = canRefresh
            setOnRefreshListener { onRefresh() }
            addView(l, ViewGroup.LayoutParams(MATCH, MATCH))
        }
        refresh = r
        return FrameLayout(requireContext()).apply { setBackgroundColor(T.BG); addView(r, FrameLayout.LayoutParams(MATCH, MATCH))
            // the list fades out under the clock instead of mixing with it
            addView(object : View(context) {
                override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), statusInset() + dp(6))
            }.apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xF5050506.toInt(), 0xE6050506.toInt(), 0xB0050506.toInt(), 0x00050506))
            }, FrameLayout.LayoutParams(MATCH, WRAP))
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        build()
        list?.requestApplyInsets()
        list?.screenIn()
    }

    override fun onDestroyView() { list = null; refresh = null; super.onDestroyView() }

    protected fun tvButton() = ctx.roundIcon("tv", "Mandar pra TV") { TubioCast.openMenu(requireActivity()) }

    protected fun subtitle(text: String): TextView = ctx.tText(text, 14f, 500, T.MUT, lineHeight = 1.5f).apply { padDp(20, 8, 20, 8) }

    fun goTab(id: Int) {
        activity?.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav)?.selectedItemId = id
    }

    fun scrollToTop() { list?.smoothScrollToPosition(0) }
}
