package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.github.libretube.ui.tubio.*

/** the wave of the episode in the middle: red up to where it stopped */
@SuppressLint("ViewConstructor")
class VWave(c: Context, private val at: Float) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val n = 54; val g = dp(3).toFloat(); val w = (width - g * (n - 1)) / n
        for (i in 0 until n) { val h = height * (.3f + .7f * kotlin.math.abs(kotlin.math.sin(i * 1.7) * kotlin.math.cos(i * .53 + 1)).toFloat()); val x = i * (w + g)
            p.color = if (i / n.toFloat() < at) T.RED else if (T.light) T.V2 else 0x47FFFFFF; cv.drawRoundRect(x, (height - h) / 2, x + w, (height + h) / 2, w / 2, w / 2, p) }
    }
}

/** cover of a programme, with "Novo" when something came out today */
@SuppressLint("ViewConstructor")
class VPod(c: Context) : FrameLayout(c) {
    private val img = MCover(c, 20f); private val new = c.dText("Novo", 11f, 900, lines = 1).apply { background = shape(T.RED, dp(99).toFloat()); padDp(11, 5, 11, 5) }; private var open: () -> Unit = {}
    init { put(img, 136, 136); put(new, l = 9, t = 9); tap { open() } }
    fun bind(s: Show, fresh: Boolean, act: () -> Unit) { img.set(s.art); new.visibility = if (fresh) VISIBLE else GONE; open = act; contentDescription = s.title + if (fresh) ", episódio novo" else "" }
}

/** big outlined number behind the cover */
@SuppressLint("ViewConstructor")
class VRank(c: Context) : FrameLayout(c) {
    private var n = 1; private val img = MCover(c, 20f); private var open: () -> Unit = {}
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = T.font(c, 900); textSize = dp(104).toFloat(); letterSpacing = -.08f; strokeJoin = Paint.Join.ROUND }
    init { setWillNotDraw(false); put(img, 152, 152, l = 44); tap { open() } }
    override fun onDraw(cv: Canvas) { val y = height - dp(6).toFloat(); val t = "$n"; val x = if (n > 9) -dp(12).toFloat() else dp(2).toFloat()
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(5).toFloat(); p.color = T.MUT; cv.drawText(t, x, y, p); p.style = Paint.Style.FILL; p.color = T.BG; cv.drawText(t, x, y, p) }
    fun bind(n: Int, s: Show, act: () -> Unit) { this.n = n; img.set(s.art); open = act; contentDescription = "$n, ${s.title}"; invalidate() }
}

/** an episode in its own box: cover, programme and day, name and how much is left */
@SuppressLint("ViewConstructor")
class VEpBox(c: Context) : LinearLayout(c) {
    private val img = MCover(c, 16f); private val sub = c.tText("", 12.5f, 600, T.MUT, 1); private val title = c.tText("", 15f, 800, lines = 2, lineHeight = 1.3f); private val bar = TMiniProgress(c)
    private val icon = c.tIcon("play", 17f); private val time = c.tText("", 12.5f, 800, lines = 1); private var ep: Episode? = null; private var from = ""
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = shape(T.V1, dp(24).toFloat()); padDp(14, 14, 14, 14)
        put(img, 66, 66, r = 13); put(c.col { put(sub, MATCH); put(title, MATCH, t = 3); put(bar, MATCH, 4, t = 9) }, weight = 1f, r = 10)
        put(c.row { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); padDp(9, 0, 12, 0); put(icon, 17, 17, r = 4); put(time); contentDescription = "Tocar"; tap { go() } }, WRAP, 36)
        img.tap { ep?.let { e -> if (e.showId.isNotEmpty()) MHost.of(c)?.openShow(PLib.follow(e.showId) ?: Show(e.showId, e.showTitle, "", e.showArt ?: e.art, own = e.yt)) } }
        tap { go() }; holdForMenu { ep?.let { VSheets.episode(c, it, from) } }
    }
    private fun go() { val e = ep ?: return; if (Pod.ep?.id == e.id && Now.pod) { if (!Pod.wanted) Pod.resume() } else Pod.play(e, from); MHost.of(context)?.openPlayer() }
    fun bind(e: Episode, from: String) {
        ep = e; this.from = from; img.set(e.art ?: e.showArt); sub.text = listOf(e.showTitle, e.date.vAgo().replaceFirstChar { it.uppercase() }).filter { it.isNotEmpty() }.joinToString(" · "); title.text = e.title
        val h = PLib.at(e.id)?.takeIf { !it.done && it.ms > 15_000 }; bar.visibility = if (h != null && e.sec > 0) VISIBLE else GONE; if (e.sec > 0) bar.fraction = (h?.ms ?: 0L) / (e.sec * 1000f)
        time.visibility = if (e.sec > 0) VISIBLE else GONE; time.text = TFmt.mins((e.sec - (h?.ms ?: 0L) / 1000).coerceAtLeast(60)); contentDescription = "Episódio ${e.title}"
    }
}

/** one upright slider of the equalizer, 0..100 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class VBand(c: Context, start: Int, private val act: (Int, Boolean) -> Unit) : View(c) {
    private var v = start; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pad get() = dp(10).toFloat()
    override fun onDraw(cv: Canvas) {
        val x = width / 2f; val w = dp(3).toFloat(); val y = height - pad - (height - 2 * pad) * v / 100f
        p.color = T.V2; cv.drawRoundRect(x - w, 0f, x + w, height.toFloat(), w, w, p); p.color = T.RED; cv.drawRoundRect(x - w, y, x + w, height.toFloat(), w, w, p)
        p.color = 0x40000000; cv.drawCircle(x, y + dp(1), dp(10.5f).toFloat(), p); p.color = T.W; cv.drawCircle(x, y, dp(10).toFloat(), p)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) { MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true); MotionEvent.ACTION_CANCEL -> { act(v, true); return true } }
        val n = ((height - pad - e.y) / (height - 2 * pad) * 100).toInt().coerceIn(0, 100).let { if (it in 47..53) 50 else it }
        if (n != v) { v = n; act(v, false); invalidate() }; if (e.actionMasked == MotionEvent.ACTION_UP) act(v, true); return true
    }
}
