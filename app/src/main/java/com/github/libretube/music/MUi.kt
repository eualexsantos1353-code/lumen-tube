package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ui.tubio.*

/** what each part of Música came from: always written on the screen */
const val FROM_PHONE = "neste celular"
const val FROM_ACCOUNT = "da sua conta"

/** square cover with rounded corners */
class MCover(c: Context, radius: Float) : FrameLayout(c) {
    val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    init { setBackgroundColor(T.PANEL2); addView(c.tIcon("music", 22f, T.MUT2), LayoutParams(MATCH, MATCH)); addView(image, LayoutParams(MATCH, MATCH)); round(radius) }
    fun set(url: String?) = ImageHelper.loadImage(url, image)
}

/** three red bars that move while the song of the row plays */
class MBars(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = T.RED }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(14), dp(16))
    override fun onDraw(cv: Canvas) {
        val t = System.currentTimeMillis() % 100000 / 1000.0
        val run = Mus.playing && !T.reduceMotion(context)
        for (i in 0..2) {
            val f = if (run) (0.55 + 0.45 * kotlin.math.sin(t * 7 + i * 1.9)).toFloat() else listOf(.5f, .9f, .7f)[i]
            val x = i * dp(5.5f).toFloat()
            cv.drawRoundRect(x, height * (1 - f), x + dp(3), height.toFloat(), dp(2).toFloat(), dp(2).toFloat(), p)
        }
        if (run && isShown) postInvalidateDelayed(70)
    }
}

fun clock(sec: Int) = if (sec <= 0) "" else TFmt.time(sec.toLong())

/** a song in a list: clean, without a card around it; the one that plays gets the card and the red name */
@SuppressLint("ViewConstructor")
class MTrackRow(c: Context) : LinearLayout(c) {
    private val rank = c.tText("", 15f, 800, T.MUT2, 1).apply { gravity = Gravity.CENTER }
    private val cover = MCover(c, 13f)
    private val title = c.tText("", 15f, 700, lines = 1)
    private val sub = c.tText("", 13f, 500, T.MUT, 1); private val got = c.tIcon("check", 12f, T.ACC, 3f)
    private val bars = MBars(c)
    private var item: TItem.Track? = null
    private fun menu() { item?.let { it.more?.invoke() ?: MSheets.song(context, it.song) } }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        padDp(8, 7, 0, 7); minimumHeight = dp(64)
        put(rank, 22, r = 10); put(cover, 50, 50, r = 12)
        put(c.col { put(title, MATCH); put(c.row { put(got, 12, 12, r = 6); put(sub, weight = 1f) }, MATCH, t = 2) }, weight = 1f)
        put(bars, l = 10)
        put(c.tIcon("dots", 20f, T.MUT2).apply { contentDescription = "Opções da música"; tap { menu() } }, 40, 48)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(10), 0, dp(6), 0) }
        tap { item?.open?.invoke() }
        holdForMenu { menu() }
    }
    fun bind(i: TItem.Track) {
        item = i
        val s = i.song
        rank.visibility = if (i.rank > 0) VISIBLE else GONE; rank.text = i.rank.toString()
        cover.visibility = if (i.cover) VISIBLE else GONE; if (i.cover) cover.set(MLib.cover(s)); title.text = s.title
        contentDescription = "Tocar ${s.title} de ${s.artist}"
        mark()
    }
    fun mark() {
        val i = item ?: return; val on = Mus.song?.id == i.song.id && Mus.active && !Now.pod
        // downloaded: a small red check; still coming: it says so
        val here = MLib.downloaded(i.song.id); got.visibility = if (here) VISIBLE else GONE
        sub.text = (if (!here && MLib.progress != null && i.song.id in MLib.downloads) "Baixando · " else "") + (i.sub ?: i.song.artist)
        bars.visibility = if (on) VISIBLE else GONE; title.setTextColor(if (on) T.RED else T.TXT)
        background = if (on) shape(T.PANEL, dp(16).toFloat()) else null; bars.invalidate()
    }
}

/** album, playlist or artist in a list */
@SuppressLint("ViewConstructor")
class MLibRow(c: Context) : LinearLayout(c) {
    private val sq = MCover(c, 14f); private val rd = MCover(c, 26f)
    private val title = c.tText("", 15f, 700, lines = 1)
    private val sub = c.tText("", 13f, 500, T.MUT, 1)
    private var item: TItem.Lib? = null
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        padDp(18, 7, 18, 7); minimumHeight = dp(66)
        put(sq, 52, 52, r = 13); put(rd, 52, 52, r = 13)
        put(c.col { put(title, MATCH); put(sub, MATCH, t = 3) }, weight = 1f)
        put(c.tIcon("chev", 20f, T.MUT2), 20, 20, l = 10)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        tap { item?.open?.invoke() }
        holdForMenu { item?.let { it.hold?.invoke() ?: it.open() } }
    }
    fun bind(i: TItem.Lib) {
        item = i
        sq.visibility = if (i.round) GONE else VISIBLE; rd.visibility = if (i.round) VISIBLE else GONE
        (if (i.round) rd else sq).set(i.art); title.text = i.title; sub.text = i.sub; sub.visibility = if (i.sub.isEmpty()) GONE else VISIBLE
        contentDescription = "Abrir ${i.title}"
    }
}

/** the red line of the player: thin, with a large knob and 48 dp of touch */
class MSeek(c: Context, private val side: Int = 24, var line: Int = 0) : View(c) {
    var onSeek: (Float) -> Unit = {}
    var onDrag: (Float?) -> Unit = {}
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var drag: Float? = null
    var fraction = 0f; set(v) { val n = v.coerceIn(0f, 1f); if (n != field) { field = n; if (drag == null) invalidate() } }
    private val pad get() = dp(side).toFloat()
    override fun onDraw(cv: Canvas) {
        val y = height / 2f; val h = dp(2).toFloat(); val x1 = width - pad
        val x = pad + (x1 - pad) * (drag ?: fraction)
        p.color = if (line != 0) (line and 0xFFFFFF) or 0x57000000 else T.TRACK; cv.drawRoundRect(pad, y - h, x1, y + h, h, h, p)
        p.color = if (line != 0) line else T.RED; cv.drawRoundRect(pad, y - h, x, y + h, h, h, p)
        if (line == 0) { p.color = T.RED; cv.drawCircle(x, y, dp(8.5f).toFloat(), p); p.color = T.W; cv.drawCircle(x, y, dp(5.5f).toFloat(), p) } else cv.drawCircle(x, y, dp(7.5f).toFloat(), p)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val f = ((e.x - pad) / (width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); drag = f; onDrag(f) }
            MotionEvent.ACTION_MOVE -> { drag = f; onDrag(f) }
            MotionEvent.ACTION_UP -> { drag = null; fraction = f; onSeek(f); onDrag(null) }
            MotionEvent.ACTION_CANCEL -> { drag = null; onDrag(null) }
        }
        invalidate(); return true
    }
}

/** search field used by Buscar and by the queue */
@SuppressLint("ViewConstructor")
class MField(c: Context, hint: String, private val typed: (String) -> Unit) : LinearLayout(c) {
    val input = androidx.appcompat.widget.AppCompatEditText(c).apply {
        background = null; this.hint = hint; setHintTextColor(T.MUT2); setTextColor(T.TXT); sizePx(15.5f); typeface = T.font(c, 500)
        setSingleLine(); setPadding(0, 0, 0, 0); inputType = android.text.InputType.TYPE_CLASS_TEXT
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        contentDescription = hint
        setOnEditorActionListener { _, _, _ -> hideKeys(); true }
    }
    private val clear = c.tIcon("close", 19f, T.MUT).apply { background = oval(T.VEIL); contentDescription = "Limpar busca"; visibility = GONE; tap { input.setText(""); showKeys() } }
    init {
        gravity = Gravity.CENTER_VERTICAL
        background = shape(T.PANEL, dp(99).toFloat()); padDp(20, 0, 5, 0)
        put(c.tIcon("search", 22f, T.MUT), 22, 22, r = 11); put(input, h = 48, weight = 1f); put(clear, 48, 48, l = 4)
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { clear.visibility = if (s.isNullOrEmpty()) GONE else VISIBLE; typed(s?.toString().orEmpty().trim()) }
        })
    }
    private val imm get() = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
    fun showKeys() { input.requestFocus(); imm?.showSoftInput(input, 0) }
    fun hideKeys() { imm?.hideSoftInputFromWindow(input.windowToken, 0); input.clearFocus() }
}

/** page of a channel or an artist: round photo, name with the seal when it is real, one number, one line of text and two fixed buttons */
class MProfile(private val c: Context) {
    private val photo = TAvatar(c, 38f)
    private val name = c.tText("", 35f, 900, lines = 3, tracking = -0.6f, lineHeight = 1.04f)
    private val sub = c.tText("", 14f, 600, T.MUT, 2)
    private val desc = c.tText("", 14f, 500, T.MUT, 1, 1.55f)
    private var open = false
    private val gap = View(c)
    val head: LinearLayout = c.col { padDp(20, 0, 20, 0); put(gap, 1, 1); put(photo, 104, 104); put(name, MATCH, t = 15); put(sub, MATCH, t = 7); put(desc, MATCH, t = 10) }
    private val follow = c.row { gravity = Gravity.CENTER; padDp(12, 0, 12, 0) }
    private val main = c.row { gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat()); padDp(16, 0, 16, 0) }
    val actions = c.row {
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(T.bg(0), T.bg(0xF2), T.BG))
        padDp(20, 26, 20, 16); isClickable = true
        put(follow, h = 57, weight = .43f, r = 12); put(main, h = 57, weight = .57f)
    }
    private val barName = c.tText("", 17f, 900, lines = 1)
    private val bar = android.graphics.drawable.ColorDrawable(T.bg(0xF2)).apply { alpha = 0 }
    val top = FrameLayout(c)

    /** [bar] = the list has no bottom bar under it and the page keeps its own two buttons */
    fun chrome(root: FrameLayout, list: TList, back: () -> Unit, more: (() -> Unit)?) {
        barName.alpha = 0f
        top.background = bar
        top.put(c.row {
            padDp(16, 10, 16, 10)
            put(c.roundIcon("back", "Voltar") { back() }, 48, 48)
            put(barName, weight = 1f, l = 12, r = 12)
            if (more != null) put(c.roundIcon("dotsH", "Mais opções") { more() }, 48, 48)
        }, MATCH, WRAP)
        actions.keepLaidOut(); root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP)); root.addView(actions, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        root.post { top.setPadding(0, root.statusInset(), 0, 0); gap.layoutParams.height = root.statusInset() + c.dp(76); gap.requestLayout(); actions.setPadding(actions.paddingLeft, actions.paddingTop, actions.paddingRight, root.navInset() + c.dp(16)) }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) {
                val y = if (head.isAttachedToWindow) -(head.parent as View).top else Int.MAX_VALUE / 2
                bar.alpha = if (y > c.dp(12)) 0xF2 else 0; barName.alpha = if (y > photo.bottom - top.height + c.dp(40)) 1f else 0f
            }
        })
    }

    fun text(name: String, real: Boolean, sub: String, desc: String, photo: String?) {
        this.name.text = if (!real) name else android.text.SpannableStringBuilder(name).append("\u00A0\u00A0").append("\uFFFC", object : android.text.style.DynamicDrawableSpan() {
            override fun getDrawable() = android.graphics.drawable.LayerDrawable(arrayOf(oval(T.RED), TIconDrawable(c, "check", 13f, T.W, 3.2f))).apply { val s = c.dp(21); setLayerInset(1, c.dp(4), c.dp(4), c.dp(4), c.dp(4)); setBounds(0, 0, s, s) }
            override fun getSize(p: android.graphics.Paint, t: CharSequence?, a: Int, b: Int, f: android.graphics.Paint.FontMetricsInt?) = c.dp(21)
            override fun draw(cv: Canvas, t: CharSequence?, a: Int, b: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) { cv.save(); cv.translate(x, y + (p.ascent() * .72f) / 2 - c.dp(10.5f)); drawable.draw(cv); cv.restore() }
        }, 0)
        this.name.contentDescription = name + if (real) ", verificado" else ""
        barName.text = name; this.sub.text = sub
        this.sub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
        this.desc.visibility = if (desc.isEmpty()) View.GONE else View.VISIBLE
        fun say() { this.desc.maxLines = if (open) 60 else 1; this.desc.text = if (open) desc else desc.replace(Regex("\\s+"), " ") }
        this.desc.setOnClickListener { open = !open; say() }; say()
        this.photo.set(photo, name)
    }

    fun left(icon: String, text: String, on: Boolean, act: () -> Unit) {
        follow.removeAllViews(); val col = if (on) T.ACC else T.TXT
        follow.background = shape(T.PANEL2, c.dp(99).toFloat(), c.dp(1), if (on) T.red(0x8C) else T.LINE)
        follow.put(c.tIcon(icon, 20f, col), 20, 20, r = 8); follow.put(c.tText(text, 15.5f, 800, col, 1)); follow.contentDescription = text; follow.tap { act() }
    }
    fun right(icon: String, text: String, act: () -> Unit) {
        main.removeAllViews()
        main.put(c.tIcon(icon, 20f, T.ONT), 20, 20, r = 9); main.put(c.tText(text, 16.5f, 900, T.ONT, 1)); main.contentDescription = text; main.tap { act() }
    }
}
