package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * LUMEN TUBIO: bottom sheet of the prototype. Up to 88% of the screen, grey handle, 30 dp corners; closes by tapping
 * outside, by the X or by dragging the handle/header more than 90 dp down (dragging up resists 1/3).
 */
open class TSheet(c: Context) : Dialog(c, android.R.style.Theme_Translucent_NoTitleBar) {
    private val root = FrameLayout(c)
    private val dim = View(c).apply { setBackgroundColor(0xA8000000.toInt()); alpha = 0f }
    private val panel = object : LinearLayout(c) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec((MeasureSpec.getSize(h) * 0.88f).toInt(), MeasureSpec.AT_MOST))
    }
    val head = c.col()
    val body = c.col()
    val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = false }
    private var closing = false
    protected var bodyBottom = 22

    init {
        panel.orientation = LinearLayout.VERTICAL
        val r = c.dp(30).toFloat()
        panel.background = GradientDrawable().apply { setColor(0xFF101013.toInt()); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f); setStroke(c.dp(1), T.LINE) }
        panel.clipToOutline = true
        panel.isClickable = true
        val grab = FrameLayout(c).apply { put(View(c).apply { background = shape(0xFF3D3D45.toInt(), c.dp(99).toFloat()) }, 44, 5, Gravity.CENTER) }
        panel.put(head, MATCH)
        head.put(grab, MATCH, 29)
        dragHandle(head)
        scroll.addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP, 1f).apply { height = WRAP })
        root.addView(dim, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { width = minOf(c.resources.displayMetrics.widthPixels, c.dp(560)); gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL })
        dim.setOnClickListener { dismiss() }
    }

    /** "Título" + X */
    fun title(text: String) {
        head.put(context.row {
            padDp(22, 2, 14, 14)
            put(context.tText(text, 22f, 900, lines = 1), weight = 1f)
            put(context.roundIcon("close", "Fechar", 20f) { dismiss() }, 48, 48, l = 6)
        }, MATCH)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(root)
        window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            if (android.os.Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
            WindowCompat.setDecorFitsSystemWindows(this, false)
            statusBarColor = Color.TRANSPARENT; navigationBarColor = Color.TRANSPARENT
            WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars = false
            // over a video in full screen the phone's bars stay hidden
            if (context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                WindowCompat.getInsetsController(this, decorView).hide(WindowInsetsCompat.Type.systemBars())
            setWindowAnimations(0)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()).bottom
            body.setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, b + root.dp(bodyBottom))
            ins
        }
    }

    override fun show() {
        super.show()
        TToast.push(root, panel)
        val d = if (T.reduceMotion(context)) 0L else 320L
        dim.animate().alpha(1f).setDuration(minOf(d, 250)).start()
        panel.alpha = 0.4f; panel.translationY = context.dp(60).toFloat()
        panel.animate().translationY(0f).alpha(1f).setDuration(d).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    override fun dismiss() {
        if (closing) return
        closing = true
        TToast.pop(root)
        dim.animate().alpha(0f).setDuration(200).start()
        panel.animate().translationY(panel.height.toFloat() * 1.05f).setDuration(240).withEndAction { runCatching { super.dismiss() } }.start()
    }

    /** no animation: the screen behind is going away */
    fun dismissNow() { closing = true; TToast.pop(root); runCatching { super.dismiss() } }

    @SuppressLint("ClickableViewAccessibility")
    private fun dragHandle(v: View) {
        var y0 = 0f; var dy = 0f
        v.isClickable = true
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; dy = 0f; panel.animate().cancel(); panel.alpha = 1f; true }
                MotionEvent.ACTION_MOVE -> { dy = e.rawY - y0; panel.translationY = if (dy > 0) dy else dy / 3; true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dy > context.dp(90)) dismiss() else panel.animate().translationY(0f).setDuration(280).start()
                    true
                }
                else -> true
            }
        }
    }
}

/** list of videos in a sheet (Histórico, Assistir depois, Vídeos curtidos) */
class TListSheet(c: Context, title: String, private var emptyTitle: String, private var emptyText: String) : TSheet(c) {
    init { title(title) }
    fun whenEmpty(title: String, text: String) { emptyTitle = title; emptyText = text }
    /** a list that plays in order: "Tocar tudo" on top, and a tapped video goes on to the next one */
    var inOrder = false
    fun show(items: List<com.github.libretube.api.obj.StreamItem>, extra: List<View> = emptyList()): TListSheet = apply {
        body.removeAllViews()
        if (items.isEmpty()) body.put(context.emptyBlock(emptyTitle, emptyText), MATCH)
        if (inOrder && items.size > 1) body.put(context.row {
            gravity = Gravity.CENTER; background = shape(0xFFFFFFFF.toInt(), dp(99).toFloat())
            put(context.tIcon("play", 19f, 0xFF000000.toInt()), 20, 20, r = 9)
            put(context.tText("Tocar tudo · ${items.size}", 16f, 800, 0xFF000000.toInt(), 1))
            tap { dismiss(); context.openVideo(items.first(), autoStart = true, list = items) }
        }, MATCH, 52, l = 20, t = 2, r = 20, b = 12)
        items.forEach { i ->
            body.addView(TNextItem(context).apply { bind(i) { dismiss(); context.openVideo(i, list = if (inOrder) items else null) } }, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        extra.forEach { body.addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) }
        if (!isShowing) show()
    }
}
