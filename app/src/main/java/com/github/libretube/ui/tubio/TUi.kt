package com.github.libretube.ui.tubio

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import com.github.libretube.R
import kotlin.math.abs

/** LUMEN TUBIO: the approved prototype's tokens and building blocks. 1 px of the prototype = 1 dp here. */
object T {
    const val BG = 0xFF050506.toInt()
    const val PANEL = 0xFF141416.toInt()
    const val PANEL2 = 0xFF1D1D20.toInt()
    const val LINE = 0x1AFFFFFF
    const val TXT = 0xFFFFFFFF.toInt()
    const val MUT = 0xFFB9B9C0.toInt()
    const val MUT2 = 0xFF8E8E96.toInt()
    const val RED = 0xFFFF1F1F.toInt()
    const val THUMB = 0xFF16161A.toInt()
    const val BLACK85 = 0xD9000000.toInt()

    private val fonts = HashMap<Int, Typeface>()
    fun font(c: Context, weight: Int): Typeface = fonts.getOrPut(weight) {
        val id = when (weight) {
            500 -> R.font.archivo_500
            600 -> R.font.archivo_600
            700 -> R.font.archivo_700
            800 -> R.font.archivo_800
            else -> R.font.archivo_900
        }
        runCatching { ResourcesCompat.getFont(c, id) }.getOrNull() ?: Typeface.DEFAULT_BOLD
    }

    /** "Reduzir movimento" of the phone (animations off) */
    fun reduceMotion(c: Context) =
        Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    fun vibrate(v: View, ms: Long) {
        val vib = v.context.getSystemService(Vibrator::class.java)
        runCatching {
            if (vib != null && vib.hasVibrator()) vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            else v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())
fun View.dp(v: Int): Int = context.dp(v)
fun View.dp(v: Float): Int = context.dp(v)

fun shape(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun oval(color: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    this.shape = GradientDrawable.OVAL; setColor(color)
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun <V : View> V.round(radiusDp: Float): V = apply {
    val r = dp(radiusDp).toFloat()
    clipToOutline = true
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, r)
    }
}

/** touch feedback of the prototype: shrink to .97 in 150 ms */
fun <V : View> V.press(scale: Float = 0.97f): V = apply {
    fun to(s: Float) = AnimatorSet().apply {
        playTogether(ObjectAnimator.ofFloat(this@press, View.SCALE_X, s), ObjectAnimator.ofFloat(this@press, View.SCALE_Y, s))
        duration = 150
    }
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), to(scale))
        addState(intArrayOf(), to(1f))
    }
}

fun <V : View> V.tap(action: (View) -> Unit): V = apply { isClickable = true; isFocusable = true; defaultFocusHighlightEnabled = false; press(); setOnClickListener(action) }

/** draws one of the prototype's icons */
class TIconDrawable(c: Context, name: String, private val sizeDp: Float, color: Int, strokeDp: Float = 1.75f, filled: Boolean = false, private val text: String? = null) : Drawable() {
    private val px = c.dp(sizeDp)
    private val src = TIcons.all[name] ?: Pair("", "")
    private val strokePath: Path? = src.first.takeIf { it.isNotEmpty() }?.let { PathParser.createPathFromPathData(it) }
    private val fillPath: Path? = src.second.takeIf { it.isNotEmpty() }?.let { PathParser.createPathFromPathData(it) }
    private val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        strokeWidth = strokeDp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = 7.5f; textAlign = Paint.Align.CENTER; typeface = T.font(c, 800)
    }
    var flip = false

    override fun draw(canvas: Canvas) {
        val s = bounds.width() / 24f
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(s, s)
        if (flip) canvas.rotate(180f, 12f, 12f)
        strokePath?.let { canvas.drawPath(it, sp) }
        fillPath?.let { canvas.drawPath(it, fp) }
        text?.let { canvas.drawText(it, 12f, 15f, tp) }
        canvas.restore()
    }
    override fun getIntrinsicWidth() = px
    override fun getIntrinsicHeight() = px
    override fun setAlpha(alpha: Int) { sp.alpha = alpha; fp.alpha = alpha }
    override fun setColorFilter(f: ColorFilter?) { sp.colorFilter = f; fp.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun Context.tIcon(name: String, size: Float = 24f, color: Int = T.TXT, stroke: Float = 1.75f, filled: Boolean = false, text: String? = null): ImageView =
    ImageView(this).apply { setImageDrawable(TIconDrawable(this@tIcon, name, size, color, stroke, filled, text)); scaleType = ImageView.ScaleType.CENTER }

fun ImageView.setTIcon(name: String, size: Float = 24f, color: Int = T.TXT, stroke: Float = 1.75f, filled: Boolean = false) =
    setImageDrawable(TIconDrawable(context, name, size, color, stroke, filled))

/** prototype sizes, following the phone's font size only up to +12% so that nothing gets cut */
fun TextView.sizePx(size: Float) {
    val scale = resources.configuration.fontScale.coerceIn(0.9f, 1.12f)
    setTextSize(TypedValue.COMPLEX_UNIT_PX, size * scale * resources.displayMetrics.density)
}

fun Context.tText(
    text: CharSequence = "", size: Float = 15f, weight: Int = 500, color: Int = T.TXT, lines: Int = 0,
    lineHeight: Float = 0f, tracking: Float = 0f
): TextView = TextView(this).apply {
    this.text = text
    sizePx(size)
    typeface = T.font(this@tText, weight)
    setTextColor(color)
    includeFontPadding = false
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    if (tracking != 0f) letterSpacing = tracking / size
    if (lineHeight > 0f) {
        val fm = paint.fontMetricsInt
        setLineSpacing(textSize * lineHeight - (fm.descent - fm.ascent), 1f)
    }
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.col(block: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; block() }
fun Context.row(block: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false; block()
}

/** add a child with size in dp (MATCH / WRAP kept) and margins in dp */
fun <V : View> LinearLayout.put(v: V, w: Int = WRAP, h: Int = WRAP, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, g: Int = -1): V {
    val lp = LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight)
    if (weight > 0f && orientation == LinearLayout.HORIZONTAL) lp.width = 0
    lp.setMargins(dp(l), dp(t), dp(r), dp(b))
    if (g != -1) lp.gravity = g
    addView(v, lp)
    return v
}

fun <V : View> FrameLayout.put(v: V, w: Int = WRAP, h: Int = WRAP, g: Int = Gravity.TOP or Gravity.START, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): V {
    val lp = FrameLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, g)
    lp.setMargins(dp(l), dp(t), dp(r), dp(b))
    addView(v, lp)
    return v
}

fun View.padDp(l: Int, t: Int, r: Int, b: Int) = setPadding(dp(l), dp(t), dp(r), dp(b))

/** 48 dp round grey button of the headers */
fun Context.roundIcon(icon: String, label: String, iconSize: Float = 23f, bg: Int = 0x12FFFFFF, action: (View) -> Unit): ImageView =
    tIcon(icon, iconSize).apply { background = oval(bg); contentDescription = label; tap(action) }

/** 34 px screen title with its buttons on the right */
fun Context.screenHeader(title: CharSequence, top: Int, bottom: Int, vararg actions: View): LinearLayout = row {
    padDp(20, top, 20, bottom)
    put(tText(title, 34f, 900, lines = 1, tracking = -0.7f), weight = 1f)
    actions.forEach { put(it, 48, 48, l = 10) }
}

fun Context.sectionTitle(title: String, more: String? = null, top: Int = 30, bottom: Int = 16, size: Float = 26f, onMore: () -> Unit = {}): LinearLayout = row {
    padDp(20, top, 20, bottom)
    minimumHeight = dp(top + bottom + 26)
    put(tText(title, size, 900, lines = 1, tracking = -0.4f), weight = 1f)
    // the link has a 48 dp touch area without making the row taller than in the prototype
    if (more != null) put(tText(more, 13.5f, 700, T.MUT).apply { gravity = Gravity.CENTER; padDp(4, 12, 4, 12); tap { onMore() } }, WRAP, 48, l = 12, t = 0)
}

/** horizontal chips; [icons] by name */
class TChips(c: Context, private val round: Boolean = false, private val onPick: (Int) -> Unit) : HorizontalScrollView(c) {
    private val box = c.row { padDp(20, 16, 20, 4) }
    private var labels: List<String> = emptyList()
    private var icons: List<String?> = emptyList()
    var selected = 0; private set
    init { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(box) }
    fun topPadding(dpv: Int) { box.padDp(20, dpv, 20, 4) }
    fun set(labels: List<String>, icons: List<String?>, selected: Int) { this.labels = labels; this.icons = icons; this.selected = selected; draw() }
    fun select(i: Int) { selected = i; draw() }
    private fun draw() {
        box.removeAllViews()
        labels.forEachIndexed { i, label ->
            val on = i == selected
            val fg = if (on) 0xFF000000.toInt() else T.TXT
            box.put(context.row {
                gravity = Gravity.CENTER
                background = if (round) shape(if (on) 0xFFFFFFFF.toInt() else T.PANEL, dp(99).toFloat(), dp(1), if (on) 0 else T.LINE) else shape(if (on) 0xFFFFFFFF.toInt() else T.PANEL2, dp(12).toFloat())
                padDp(16, 0, 16, 0)
                icons.getOrNull(i)?.let { put(context.tIcon(it, 17f, fg, 2f), 17, 17, r = 8) }
                put(context.tText(label, 14f, 700, fg, 1))
                isSelected = on
                contentDescription = label
                tap { if (i != this@TChips.selected) { select(i) }; onPick(i) }
            }, WRAP, 48, l = if (i == 0) 0 else 9)
        }
    }
}

/** the red/grey switch of the prototype */
class TToggle(c: Context) : View(c) {
    var on = false
        set(v) { if (field != v) { field = v; anim?.cancel(); anim = ObjectAnimator.ofFloat(this, "pos", pos, if (v) 1f else 0f).setDuration(200).also { it.start() } } }
    private var anim: ObjectAnimator? = null
    var pos = 0f
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ev = android.animation.ArgbEvaluator()
    fun set(v: Boolean, animate: Boolean) { if (animate) on = v else { on = v; anim?.cancel(); pos = if (v) 1f else 0f } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(42), dp(24))
    override fun onDraw(canvas: Canvas) {
        p.color = ev.evaluate(pos, 0xFF3A3A41.toInt(), T.RED) as Int
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, p)
        p.color = T.TXT
        val r = dp(9).toFloat()
        canvas.drawCircle(dp(12) + pos * dp(18), height / 2f, r, p)
    }
}

/** white pill message over the bar, 2.4 s. Sheets register themselves so the message shows above them. */
object TToast {
    private var host: ViewGroup? = null
    private var hosts = mutableListOf<ViewGroup>()
    /** sheet panel of each host: the message then shows just above it, never over its rows */
    private val anchors = java.util.WeakHashMap<ViewGroup, View>()
    private var view: TextView? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var insetBottom = 0

    fun push(h: ViewGroup, sheet: View? = null) { if (sheet != null) anchors[h] = sheet; hosts.remove(h); hosts.add(h); host = h }
    fun pop(h: ViewGroup) { hosts.remove(h); host = hosts.lastOrNull(); if (view?.parent === h) { view = null } }

    /** @return false when no screen of the app is visible (the caller then uses the system toast) */
    fun show(msg: CharSequence): Boolean {
        val h = host ?: return false
        if (!h.isAttachedToWindow) return false
        view?.let { (it.parent as? ViewGroup)?.removeView(it) }
        handler.removeCallbacksAndMessages(null)
        val c = h.context
        insetBottom = androidx.core.view.ViewCompat.getRootWindowInsets(h)
            ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val t = c.tText(msg, 14.5f, 800, 0xFF000000.toInt(), 3).apply {
            background = shape(0xFFFFFFFF.toInt(), c.dp(99).toFloat())
            padDp(22, 13, 22, 13)
            gravity = Gravity.CENTER
            maxWidth = (h.width * 0.88f).toInt().coerceAtLeast(c.dp(200))
            elevation = c.dp(30).toFloat()
            alpha = 0f; translationY = c.dp(16).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val lp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        val sheet = anchors[h]
        lp.bottomMargin = if (sheet != null && sheet.height > 0) h.height - sheet.top + c.dp(10) else c.dp(96) + insetBottom
        h.addView(t, lp)
        view = t
        t.animate().alpha(1f).translationY(0f).setDuration(250).start()
        handler.postDelayed({
            t.animate().alpha(0f).translationY(c.dp(16).toFloat()).setDuration(250).withEndAction {
                (t.parent as? ViewGroup)?.removeView(t); if (view === t) view = null
            }.start()
        }, 2400)
        return true
    }
}

fun Context.tToast(msg: CharSequence) {
    if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { tToast(msg) }
        return
    }
    if (!TToast.show(msg)) android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_SHORT).show()
}

/** press and hold 480 ms = options; a normal tap keeps opening the video; moving more than 12 dp cancels */
@SuppressLint("ClickableViewAccessibility")
fun View.holdForMenu(ms: Long = 480, scaleTo: Float = 0.978f, moveDp: Int = 12, onHold: () -> Unit) {
    var x0 = 0f; var y0 = 0f
    var fired = false
    val run = Runnable {
        fired = true
        isPressed = false
        T.vibrate(this, 15)
        val d = dp(1.5f).toFloat()
        animate().cancel()
        animate().translationX(-d).setDuration(75).withEndAction {
            animate().translationX(d).setDuration(75).withEndAction {
                animate().translationX(0f).scaleX(1f).scaleY(1f).setDuration(80).start()
            }.start()
        }.start()
        parent?.requestDisallowInterceptTouchEvent(true)
        onHold()
    }
    fun cancelHold() { removeCallbacks(run); if (!fired) animate().scaleX(1f).scaleY(1f).setDuration(180).start() }
    isLongClickable = false
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY; fired = false
                v.animate().scaleX(scaleTo).scaleY(scaleTo).setDuration(180).start()
                v.postDelayed(run, ms)
                false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!fired && (abs(e.rawX - x0) > dp(moveDp) || abs(e.rawY - y0) > dp(moveDp))) cancelHold()
                fired
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = fired
                cancelHold()
                was
            }
            else -> fired
        }
    }
}

/** fade + 8 dp up in 280 ms when a screen opens */
fun View.screenIn() {
    if (T.reduceMotion(context)) return
    alpha = 0f; translationY = dp(8).toFloat()
    animate().alpha(1f).translationY(0f).setDuration(280).start()
}

/** bottom room for the floating bar */
fun View.navInset(): Int = androidx.core.view.ViewCompat.getRootWindowInsets(this)
    ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
fun View.statusInset(): Int = androidx.core.view.ViewCompat.getRootWindowInsets(this)
    ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())?.top ?: 0

val Context.act: Activity? get() {
    var c: Context? = this
    while (c is android.content.ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}
