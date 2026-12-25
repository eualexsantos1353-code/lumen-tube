package com.github.libretube.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ui.tubio.*

/** what the remote control sends */
enum class Key { UP, DOWN, LEFT, RIGHT, OK, BACK, MENU, PLAY, PAUSE, TOGGLE, NEXT, PREV, FWD, REW, SEARCH }

const val RED = 0xFFFF453A.toInt()
const val GREY = 0xFFA6A6AE.toInt()
val EASE = PathInterpolator(.2f, .8f, .2f, 1f)

/** one thing that can be chosen: it stays in a line and answers to OK, or to OK held */
class Node(val v: View, val hold: (() -> Unit)? = null, val look: (Boolean) -> Unit, val act: () -> Unit)

/**
 * VIBE for TV: one screen. The choice walks by lines, as in the drawing: up and down change the line, left and right walk in it, and each
 * line remembers where it was. Nothing depends on the focus of Android, which jumps to whatever is closer.
 */
abstract class TvScreen(val a: TvActivity) : FrameLayout(a) {
    /** drawn over the one behind, which goes on showing */
    open val over = false
    val lines = LinkedHashMap<String, MutableList<Node>>()
    var line = ""; var col = 0
    protected val mem = HashMap<String, Int>()
    private var lit: Node? = null

    init { contentDescription = null; layoutParams = LayoutParams(MATCH, MATCH) }

    fun node(l: String, v: View, look: (Boolean) -> Unit, hold: (() -> Unit)? = null, act: () -> Unit): View { lines.getOrPut(l) { mutableListOf() } += Node(v, hold, look, act); return v }
    fun node(l: String, b: TvBtn, hold: (() -> Unit)? = null, act: () -> Unit): TvBtn { lines.getOrPut(l) { mutableListOf() } += Node(b, hold, { b.lit(it) }, act); return b }
    fun current(): Node? = lines[line]?.getOrNull(col)
    /** the choice goes to [l],[c]; what isn't there falls back to the first line */
    open fun focus(l: String = line, c: Int = col) {
        val row = lines[l]?.takeIf { it.isNotEmpty() }
        if (row == null) { val f = lines.entries.firstOrNull { it.value.isNotEmpty() }; if (f == null) { lit?.look?.invoke(false); lit = null; return }; line = f.key; col = 0 } else { line = l; col = c.coerceIn(0, row.size - 1) }
        mem[line] = col; val n = current()
        if (n !== lit) { lit?.look?.invoke(false); lit = n; n?.look?.invoke(true) }
        if (n != null) moved(n)
    }
    protected fun relight() { val n = current(); lit = n; n?.look?.invoke(true) }
    protected open fun moved(n: Node) {}
    open fun key(k: Key, repeat: Int): Boolean {
        when (k) {
            Key.LEFT, Key.RIGHT -> { val row = lines[line] ?: return false; val n = col + if (k == Key.LEFT) -1 else 1; if (n !in row.indices) return edge(k); focus(line, n); return true }
            Key.UP, Key.DOWN -> { val o = lines.keys.filter { lines[it]!!.isNotEmpty() }; val i = o.indexOf(line) + if (k == Key.UP) -1 else 1; if (i !in o.indices) return edge(k); focus(o[i], enter(o[i])); return true }
            else -> return false
        }
    }
    /** where the choice stops when it comes into a line */
    protected open fun enter(l: String): Int = mem[l] ?: 0
    /** there is nothing more to that side */
    protected open fun edge(k: Key) = false
    open fun ok() { current()?.act?.invoke() }
    open fun okHeld(): Boolean { val h = current()?.hold ?: return false; h(); return true }
    /** true = it was used here; false = the screen closes */
    open fun back() = false
    open fun shown() {}
    open fun hidden() {}
    open fun gone() {}
}

/** round button: white with black writing when chosen */
class TvBtn(c: Context, icon: String?, label: String?, private val h: Int = 64, min: Int = 64, size: Float = 20f, weight: Int = 900, pad: Int = 22, private val iconSize: Float = 27f,
    private var base: Drawable? = null, private var fg: Int = T.W, private val small: String? = null, private val grow: Float = 1.045f, private val radius: Int = 99) : LinearLayout(c) {
    private var img: ImageView? = null; private var txt: TextView? = null; private var name = icon; private var on = false; private var filled = false; private var ten: String? = null
    init {
        gravity = Gravity.CENTER; minimumWidth = dp(min); minimumHeight = dp(h); isBaselineAligned = false
        if (icon != null) img = c.tIcon(icon, iconSize, fg, 1.9f).also { put(it, iconSize.toInt(), iconSize.toInt(), r = if (label != null) 10 else 0) }
        if (label != null) { txt = c.dText(label, size, weight, fg, 1); put(txt!!); padDp(pad, 0, pad, 0) }
        paint()
    }
    fun text(t: String) { if (txt?.text.toString() != t) txt?.text = t }
    fun icon(n: String, fill: Boolean = false) { if (n == name && fill == filled) return; name = n; filled = fill; paint() }
    fun mark(t: String) { ten = t; paint() }
    /** the look when it isn't chosen */
    fun plain(b: Drawable?, f: Int) { base = b; fg = f; paint() }
    fun lit(v: Boolean) { on = v; paint(); if (T.reduceMotion(context)) { scaleX = if (v) grow else 1f; scaleY = scaleX } else animate().scaleX(if (v) grow else 1f).scaleY(if (v) grow else 1f).setDuration(150).start() }
    private fun paint() { background = if (on) shape(T.W, dp(radius).toFloat()) else base; val f = if (on) T.K else fg; txt?.setTextColor(f); name?.let { n -> img?.setImageDrawable(TIconDrawable(context, n, iconSize, if (on && filled) RED else f, 1.9f, filled, ten)) } }
}
fun Context.ring() = shape(0, dp(99).toFloat(), dp(2), 0x4DFFFFFF)

/** what goes on a card */
class Tile(val id: String, val title: String, val sub: String, val art: String?, val badge: String? = null, val progress: Float = -1f, /** goes on in the big text of the screen */ val more: String = "",
    val square: Boolean = false, val round: Boolean = false, val video: com.github.libretube.api.obj.StreamItem? = null, val hold: (() -> Unit)? = null, val act: () -> Unit)
class Shelf(val title: String, val small: String, val square: Boolean, val tiles: List<Tile>)

/** a card with its picture; the picture only comes when the card is near, and leaves when it is far */
class TvCard(c: Context, val t: Tile) : LinearLayout(c) {
    val wide = if (t.square) 174 else 264; private val high = if (t.square) 174 else 149; private val rad = if (t.round) 99f else 20f
    private val pic = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val box = FrameLayout(c).apply { setBackgroundColor(0xFF1B1B1E.toInt()); round(rad); put(pic, MATCH, MATCH) }
    private val frame = View(c).apply { background = shape(0, dp(rad + 4).toFloat(), dp(4), T.W); alpha = 0f }
    private val title = c.dText(t.title, 19f, 800, lines = 1); private var loaded = false
    init {
        orientation = VERTICAL; clipChildren = false; clipToPadding = false
        put(FrameLayout(c).apply { clipChildren = false; put(box, wide, high); put(frame, wide + 8, high + 8, l = -4, t = -4)
            if (t.progress >= 0f) put(FrameLayout(c).apply { background = shape(0x55FFFFFF, dp(9).toFloat()); clipToOutline = true; put(View(c).apply { setBackgroundColor(RED) }, maxOf(3, ((wide - 24) * t.progress.coerceIn(0f, 1f)).toInt()), 5) }, wide - 24, 5, Gravity.BOTTOM, l = 12, b = 10)
            else if (!t.badge.isNullOrEmpty()) put(c.dText(t.badge, 15f, 800, lines = 1).apply { background = shape(if (t.badge == "AO VIVO") RED else 0xBF000000.toInt(), dp(9).toFloat()); padDp(8, 2, 8, 3) }, g = Gravity.BOTTOM or Gravity.END, r = 9, b = 10) }, wide, high)
        if (t.round) title.gravity = Gravity.CENTER
        put(title, wide, t = 12); put(c.dText(t.sub, 16f, 600, GREY, 1).apply { if (t.round) gravity = Gravity.CENTER }, wide, t = 2)
        contentDescription = t.title
    }
    fun near(v: Boolean) { if (v == loaded) return; loaded = v
        if (v) { ImageHelper.loadImage(t.art, pic); t.video?.let { com.github.libretube.api.VCrowd.dress(it, title, pic) } } else { pic.tag = null; pic.setImageDrawable(null) } }
    fun lit(v: Boolean) { val s = if (v) 1.06f else 1f; elevation = if (v) dp(12).toFloat() else 0f; pivotX = dp(wide) / 2f; pivotY = dp(high) / 2f; outlineProvider = null
        if (T.reduceMotion(context)) { scaleX = s; scaleY = s; frame.alpha = if (v) 1f else 0f } else { animate().scaleX(s).scaleY(s).setDuration(180).start(); frame.animate().alpha(if (v) 1f else 0f).setDuration(140).start() } }
    val shownTitle get() = title.text.toString()
}

/** holds something taller than itself: without this what is below the edge would be squeezed or cut */
class TvTall(c: Context, private val cut: Boolean = true) : FrameLayout(c) {
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); if (cut) clipBounds = android.graphics.Rect(0, 0, w, h) }
    override fun measureChildWithMargins(v: View, pw: Int, wu: Int, ph: Int, hu: Int) { val l = v.layoutParams as MarginLayoutParams; if (l.height > 0) super.measureChildWithMargins(v, pw, wu, ph, hu) else v.measure(getChildMeasureSpec(pw, paddingLeft + paddingRight + l.leftMargin + l.rightMargin + wu, l.width), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
}

/** one line of cards that slides under the choice */
class TvLine(c: Context, val shelf: Shelf, private val left: Int = 56) : LinearLayout(c) {
    val cards = ArrayList<TvCard>(); private val strip = c.row { gravity = Gravity.TOP; clipChildren = false; clipToPadding = false }
    val head = c.row { put(c.dText(shelf.title, 24f, 900, lines = 1)); if (shelf.small.isNotEmpty()) put(c.dText(shelf.small, 16f, 700, 0xFF9A9AA2.toInt(), 1), l = 12) }
    val step = (if (shelf.square) 174 else 264) + 22
    init { orientation = VERTICAL; clipChildren = false; clipToPadding = false; if (shelf.title.isNotEmpty()) put(head, WRAP, l = left, b = 14)
        shelf.tiles.forEachIndexed { i, t -> val k = TvCard(c, t); cards += k; strip.put(k, k.wide, l = if (i == 0) 0 else 22) }
        put(FrameLayout(c).apply { clipChildren = false; clipToPadding = false; addView(strip, FrameLayout.LayoutParams(dp(cards.size * step), WRAP)) }, MATCH, l = left) }
    /** [at] is the chosen card, or the one where the line stopped; [close] = the line is on the screen */
    fun look(at: Int, close: Boolean, room: Int = 1280 - left) {
        val max = maxOf(0, cards.size * step - 22 - room + 56); val x = -dp((minOf(max, maxOf(0, (at - 1) * step)))).toFloat()
        if (strip.translationX != x) { if (isShown && !T.reduceMotion(context)) strip.animate().translationX(x).setDuration(280).setInterpolator(EASE).start() else { strip.animate().cancel(); strip.translationX = x } }
        val n = room / step + 2; cards.forEachIndexed { i, k -> k.near(close && i in at - 3..at + n) }
    }
}

/** the picture of the chosen card behind everything: it melts in black at the left and below; for a square cover, only its colours */
class TvBack(c: Context) : View(c) {
    private var now: Bitmap? = null; private var old: Bitmap? = null; private var sq = false; private var oldSq = false; private var at = 1f; private var anim: android.animation.ValueAnimator? = null
    private val p = Paint(Paint.FILTER_BITMAP_FLAG); private val g = Paint(); private val src = android.graphics.Rect(); private val dst = android.graphics.RectF()
    private val shades = arrayOfNulls<android.graphics.LinearGradient>(4)
    fun set(b: Bitmap?, square: Boolean) {
        if (b == now) return; old = now; oldSq = sq; now = if (square && b != null) soft(b) else b; sq = square; anim?.cancel()
        if (T.reduceMotion(context)) { at = 1f; old = null; invalidate(); return }
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 450; addUpdateListener { at = it.animatedValue as Float; invalidate() }; addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(x: android.animation.Animator) { old = null } }); start() }
    }
    override fun onDraw(cv: Canvas) { old?.let { paint(cv, it, oldSq, 1f - at) }; now?.let { paint(cv, it, sq, at) } }
    private fun paint(cv: Canvas, b: Bitmap, square: Boolean, a: Float) {
        val w = if (square) dp(720) else dp(1060); val h = if (square) dp(720) else dp(596); val x = width - w
        val r = maxOf(w.toFloat() / b.width, h.toFloat() / b.height); val sw = w / r; val sh = h / r
        src.set(((b.width - sw) / 2).toInt(), ((b.height - sh) / 2).toInt(), ((b.width + sw) / 2).toInt(), ((b.height + sh) / 2).toInt()); dst.set(x.toFloat(), 0f, width.toFloat(), h.toFloat())
        p.alpha = (a * (if (square) .62f else .8f) * 255).toInt(); cv.drawBitmap(b, src, dst, p)
        val k = if (square) 2 else 0
        val s1 = shades[k] ?: android.graphics.LinearGradient(x.toFloat(), 0f, x + w * .52f, 0f, T.K, 0, android.graphics.Shader.TileMode.CLAMP).also { shades[k] = it }
        val s2 = shades[k + 1] ?: android.graphics.LinearGradient(0f, h * .45f, 0f, h.toFloat(), 0, T.K, android.graphics.Shader.TileMode.CLAMP).also { shades[k + 1] = it }
        g.shader = s1; cv.drawRect(x.toFloat() - 1, 0f, x + w * .52f, h.toFloat(), g); g.shader = s2; cv.drawRect(x.toFloat() - 1, h * .45f, width.toFloat(), h + 1f, g)
    }
    companion object {
        /** only the colours of a picture, without any line: made small and big again */
        fun soft(b: Bitmap): Bitmap { var x = b.copy(Bitmap.Config.ARGB_8888, false) ?: b; var s = 96; while (s >= 6) { x = Bitmap.createScaledBitmap(x, s, s, true); s /= 2 }; s = 12; while (s <= 192) { x = Bitmap.createScaledBitmap(x, s, s, true); s *= 2 }; return x }
    }
}

/** the line of time, with the coloured parts of the community */
class TvBar(c: Context) : View(c) {
    var part = 0f; var ready = 0f; var on = false; var marks: List<Triple<Float, Float, Int>> = emptyList(); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun lit(v: Boolean) { on = v; invalidate() }
    fun set(f: Float, r: Float = 0f) { val x = f.coerceIn(0f, 1f); if (x == part && r == ready) return; part = x; ready = r; invalidate() }
    override fun onDraw(cv: Canvas) {
        val h = dp(7).toFloat(); val y = height / 2f; val e = dp(14).toFloat(); val w = width - e * 2; fun bar(a: Float, b: Float, col: Int, g: Float = 0f) { p.color = col; cv.drawRoundRect(e + w * a - g, y - h / 2 - g, e + w * b + g, y + h / 2 + g, h, h, p) }
        if (on) bar(0f, 1f, 0x33FFFFFF, dp(4).toFloat()); bar(0f, 1f, 0x44FFFFFF); if (ready > part) bar(0f, ready.coerceAtMost(1f), 0x44FFFFFF); if (part > 0) bar(0f, part, RED); marks.forEach { (a, b, c) -> bar(a, b.coerceAtLeast(a + .004f).coerceAtMost(1f), c) }
        p.color = RED; cv.drawCircle(e + w * part, y, if (on) dp(13).toFloat() else dp(10).toFloat(), p)
    }
}

class Opt(val icon: String?, val title: String, val sub: String = "", val on: Boolean = false, val act: () -> Unit)
/** list that comes from the right, over the screen */
class TvPanel(a: TvActivity, private val title: String, private val opts: List<Opt>, private val at: Int = opts.indexOfFirst { it.on }.coerceAtLeast(0), private val close: Boolean = true) : TvScreen(a) {
    override val over = true
    private val list = a.col(); private val box: FrameLayout
    init {
        setBackgroundColor(0x59000000)
        box = TvTall(a).apply { addView(list, LayoutParams(MATCH, WRAP)) }
        put(a.col { background = shape(0xFF141416.toInt(), dp(32).toFloat(), dp(1), 0xFF2C2C30.toInt()); padDp(16, 24, 16, 18); put(a.dText(title, 26f, 900, lines = 2), MATCH, l = 14, b = 16); put(box, MATCH, 0, weight = 1f) }, 440, MATCH, Gravity.END, t = 20, r = 20, b = 20)
        opts.forEachIndexed { i, o -> val b = a.row { minimumHeight = dp(64); padDp(18, 9, 18, 9) }; val ic = o.icon?.let { a.tIcon(it, 25f, T.W, 1.9f) }; if (ic != null) b.put(ic, 25, 25, r = 16)
            val t1 = a.dText(o.title, 20f, 800, lines = 2, lineHeight = 1.25f); val t2 = a.dText(o.sub, 16f, 600, GREY, 2, 1.3f); b.put(a.col { put(t1, MATCH); if (o.sub.isNotEmpty()) put(t2, MATCH, t = 2) }, weight = 1f)
            val ck = if (o.on) a.tIcon("check", 23f, RED, 2.6f) else null; if (ck != null) b.put(ck, 23, 23, l = 10); list.put(b, MATCH, b = 4)
            node("o$i", b, { f -> b.background = if (f) shape(T.W, dp(19).toFloat()) else null; t1.setTextColor(if (f) T.K else T.W); t2.setTextColor(if (f) 0xFF555555.toInt() else GREY); if (o.icon != null) ic!!.setTIcon(o.icon, 25f, if (f) T.K else T.W, 1.9f) }) { if (close) a.pop(this); o.act() } }
        post { focus("o$at", 0) }
    }
    override fun moved(n: Node) { val h = box.height; if (h <= 0) return; val top = n.v.top; val y = (top - h / 2 + n.v.height / 2).coerceIn(0, maxOf(0, list.height - h)); list.animate().translationY(-y.toFloat()).setDuration(180).start() }
    override fun edge(k: Key): Boolean { if (k == Key.LEFT) { a.pop(this); return true }; return true }
}
