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
    fun set(url: String?) { image.setImageDrawable(null); if (!url.isNullOrEmpty()) ImageHelper.loadImage(url, image) }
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

private fun panel(c: Context, r: Int = 22) = shape(T.PANEL, c.dp(r).toFloat(), c.dp(1), T.LINE)
fun clock(sec: Int) = if (sec <= 0) "" else TFmt.time(sec.toLong())

/** a song in a list: clean, without a card around it; the one that plays gets the card and the red name */
@SuppressLint("ViewConstructor")
class MTrackRow(c: Context) : LinearLayout(c) {
    private val rank = c.tText("", 15f, 800, T.MUT2, 1).apply { gravity = Gravity.CENTER }
    private val cover = MCover(c, 12f)
    private val title = c.tText("", 14.5f, 700, lines = 1)
    private val sub = c.tText("", 12.5f, 500, T.MUT, 1)
    private val bars = MBars(c)
    private val dur = c.tText("", 12.5f, 600, T.MUT2, 1)
    private var item: TItem.Track? = null
    private fun menu() { item?.let { it.more?.invoke() ?: MSheets.song(context, it.song) } }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        padDp(8, 7, 0, 7); minimumHeight = dp(64)
        put(rank, 22, r = 10); put(cover, 50, 50, r = 12)
        put(c.col { put(title, MATCH); put(sub, MATCH, t = 2) }, weight = 1f)
        put(bars, l = 10); put(dur, l = 10)
        put(c.tIcon("dots", 20f, T.MUT2).apply { contentDescription = "Opções da música"; tap { menu() } }, 44, 48)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(10), 0, dp(6), 0) }
        tap { item?.open?.invoke() }
        holdForMenu { menu() }
    }
    fun bind(i: TItem.Track) {
        item = i
        val s = i.song
        rank.visibility = if (i.rank > 0) VISIBLE else GONE; rank.text = i.rank.toString()
        cover.set(MLib.cover(s)); title.text = s.title
        sub.text = (i.sub ?: s.artist) + if (MLib.downloaded(s.id)) " · baixada" else if (MLib.waiting(s.id)) " · na fila pra baixar" else ""
        dur.text = clock(s.sec); dur.visibility = if (s.sec > 0) VISIBLE else GONE
        contentDescription = "Tocar ${s.title} de ${s.artist}"
        mark()
    }
    fun mark() {
        val on = Mus.song?.id == item?.song?.id && Mus.active && !Now.pod
        bars.visibility = if (on) VISIBLE else GONE; title.setTextColor(if (on) T.RED else T.TXT)
        background = if (on) shape(T.PANEL, dp(16).toFloat(), dp(1), T.LINE) else null; bars.invalidate()
    }
}

/** album, playlist or artist in a list */
@SuppressLint("ViewConstructor")
class MLibRow(c: Context) : LinearLayout(c) {
    private val sq = MCover(c, 16f); private val rd = MCover(c, 29f)
    private val title = c.tText("", 16f, 700, lines = 1)
    private val sub = c.tText("", 13f, 500, T.MUT, 1)
    private var item: TItem.Lib? = null
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = panel(c); padDp(16, 11, 16, 11); minimumHeight = dp(80)
        put(sq, 58, 58, r = 14); put(rd, 58, 58, r = 14)
        put(c.col { put(title, MATCH); put(sub, MATCH, t = 3) }, weight = 1f)
        put(c.tIcon("chev", 20f, T.MUT2), 20, 20, l = 10)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(20), dp(4), dp(20), dp(4)) }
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

/** cover with its name below, for the horizontal rows; [play] shows the round button on the cover */
@SuppressLint("ViewConstructor")
class MCardView(c: Context, private val wide: Boolean = false, private val round: Boolean = false, play: Boolean = true) : LinearLayout(c) {
    private val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val frame = FrameLayout(c).apply { setBackgroundColor(T.THUMB); put(img, MATCH, MATCH); round(if (round) 999f else 22f) }
    private val bar = TMiniProgress(c)
    private val title = c.tText("", 15f, 800, lines = 2, lineHeight = 1.3f)
    private val sub = c.tText("", 13f, 500, T.MUT, 2, 1.4f)
    var open: () -> Unit = {}
    init {
        orientation = VERTICAL
        put(frame, MATCH, if (wide) 168 else if (round) 132 else 172)
        if (play && !round) frame.put(FrameLayout(c).apply { background = oval(0xB8101013.toInt()); put(c.dIcon("play", 20f), MATCH, MATCH) }, 44, 44, Gravity.BOTTOM or Gravity.END, r = 10, b = 10)
        frame.put(bar, MATCH, 4, Gravity.BOTTOM); bar.visibility = GONE
        if (round) { title.gravity = Gravity.CENTER_HORIZONTAL; sub.gravity = Gravity.CENTER_HORIZONTAL }
        put(title, MATCH, t = 11); put(sub, MATCH, t = 3)
        isClickable = true; press(); setOnClickListener { open() }
    }
    fun bind(t: String, s: String, art: String?, progress: Float = -1f, act: () -> Unit) {
        img.setImageDrawable(null); if (!art.isNullOrEmpty()) ImageHelper.loadImage(art, img)
        title.text = t; sub.text = s; sub.visibility = if (s.isEmpty()) GONE else VISIBLE
        bar.visibility = if (progress >= 0) VISIBLE else GONE; bar.fraction = progress.coerceAtLeast(0f)
        open = act; contentDescription = t
    }
}

/** big title, where it comes from and "Ver tudo" */
fun Context.mSection(title: String, seal: String? = null, more: String? = null, top: Int = 30, onMore: () -> Unit = {}): LinearLayout = row {
    padDp(20, top, 20, 14)
    put(col {
        put(tText(title, 26f, 900, lines = 2, tracking = -0.4f, lineHeight = 1.05f), MATCH)
        if (seal != null) put(row {
            put(View(context).apply { background = oval(T.RED) }, 6, 6, r = 7)
            put(tText(seal, 13f, 600, T.MUT, 1))
        }, MATCH, t = 7)
    }, weight = 1f)
    if (more != null) put(tText(more, 13.5f, 800, lines = 1).apply {
        gravity = Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat(), dp(1), T.LINE); padDp(16, 0, 16, 0); tap { onMore() }
    }, WRAP, 48, l = 12)
}

/** title with round buttons, as in the approved simple header; holding it switches the mode (the reserve of the gesture) */
fun Context.mHeader(title: CharSequence, sub: String, vararg actions: View): LinearLayout = col {
    put(row {
        padDp(20, 24, 20, 2)
        put(tText(title, 34f, 900, lines = 1, tracking = -0.7f), weight = 1f)
        actions.forEach { put(it, 48, 48, l = 9) }
    }, MATCH)
    put(tText(sub, 14f, 600, T.MUT, 2).apply { padDp(20, 6, 20, 0) }, MATCH)
}
fun Context.mIcon(icon: String, label: String, act: () -> Unit) = tIcon(icon, 23f).apply { background = oval(T.PANEL2, dp(1), T.LINE); contentDescription = label; tap { act() } }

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
        background = shape(T.PANEL, dp(99).toFloat(), dp(1), T.LINE); padDp(20, 0, 5, 0)
        put(c.tIcon("search", 22f, T.MUT), 22, 22, r = 11); put(input, h = 56, weight = 1f); put(clear, 48, 48, l = 4)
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

/** profile page of the approved reference: picture up to the edge, photo over it, tags, name, text, facts and two fixed buttons */
class MProfile(private val c: Context, private val tall: Boolean, private val roundPhoto: Boolean) {
    val hero = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; scaleX = 1.14f; scaleY = 1.14f }
    private val photo = TAvatar(c, 32f); private val cover = MCover(c, 21f)
    private val tags = TFlow(c, 8)
    private val name = c.tText("", 35f, 900, lines = 3, tracking = -0.6f, lineHeight = 1.04f)
    private val sub = c.tText("", 14f, 600, T.MUT, 2)
    private val desc = c.tText("", 15f, 500, T.SOFT, 3, 1.55f)
    val pills = TFlow(c, 9)
    private val note = c.tText("", 13f, 600, T.MUT2, lineHeight = 1.5f)
    private var open = false
    val head: LinearLayout = c.col {
        clipChildren = false // the photo goes up over the picture
        put(FrameLayout(c).apply {
            round(0f); setBackgroundColor(T.THUMB)
            put(hero, MATCH, MATCH)
            put(View(c).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(T.bg(0x70), T.bg(0), T.bg(0), T.bg(0x99), T.BG)) }, MATCH, MATCH)
        }, MATCH, if (tall) 340 else 290)
        put(c.col {
            clipChildren = false; clipToPadding = false
            padDp(20, 0, 20, 0)
            put(c.row {
                gravity = Gravity.BOTTOM
                put(FrameLayout(c).apply {
                    background = if (roundPhoto) oval(T.BG) else shape(T.BG, dp(24).toFloat())
                    if (roundPhoto) put(photo, 80, 80, Gravity.CENTER) else put(cover, 80, 80, Gravity.CENTER)
                }, 86, 86, r = 14)
                put(tags, weight = 1f, b = 9)
            }, MATCH, t = -40)
            put(name, MATCH, t = 15); put(sub, MATCH, t = 7); put(desc, MATCH, t = 13); put(pills, MATCH, t = 17); put(note, MATCH, t = 13)
        }, MATCH)
    }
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
    private fun circle(icon: String, label: String, act: () -> Unit) = c.tIcon(icon, 23f).apply { background = oval(T.PILL, dp(1), T.LINE); contentDescription = label; tap { act() } }

    fun chrome(root: FrameLayout, list: TList, back: () -> Unit, more: (() -> Unit)?) {
        barName.alpha = 0f
        top.background = bar
        top.put(c.row {
            padDp(16, 10, 16, 10)
            put(circle("back", "Voltar", back), 48, 48)
            put(barName, weight = 1f, l = 12, r = 12)
            if (more != null) put(circle("dotsH", "Mais opções", more), 48, 48)
        }, MATCH, WRAP)
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP)); root.addView(actions, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        root.post { top.setPadding(0, root.statusInset(), 0, 0); actions.setPadding(actions.paddingLeft, actions.paddingTop, actions.paddingRight, root.navInset() + c.dp(16)) }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) {
                val y = if (head.isAttachedToWindow) -(head.parent as View).top else Int.MAX_VALUE / 2
                val on = y > c.dp(if (tall) 330 else 280)
                bar.alpha = if (on) 0xF2 else 0; barName.alpha = if (on) 1f else 0f
                if (!T.reduceMotion(c)) hero.translationY = (y * 0.35f).coerceIn(0f, c.dp(60).toFloat())
            }
        })
    }

    fun text(name: String, sub: String, desc: String, tags: List<String>, facts: List<Pair<String, String>>, note: String, hero: String?, photo: String?) {
        this.name.text = name; barName.text = name; this.sub.text = sub
        this.sub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
        this.desc.text = desc; this.desc.visibility = if (desc.isEmpty()) View.GONE else View.VISIBLE
        this.desc.setOnClickListener { open = !open; this.desc.maxLines = if (open) 60 else 3 }
        this.note.text = note; this.note.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
        this.tags.removeAllViews()
        tags.filter { it.isNotBlank() }.forEach { t ->
            this.tags.addView(c.row {
                background = shape(T.VEIL, dp(99).toFloat(), dp(1), T.LINE); padDp(13, 8, 13, 8)
                put(c.tIcon("tag", 15f, T.ACC), 15, 15, r = 7); put(c.tText(t, 13f, 700, T.SOFT, 1))
            })
        }
        pills.removeAllViews(); facts.forEach { (i, t) -> pill(i, t) }
        if (!hero.isNullOrEmpty()) ImageHelper.loadImage(hero, this.hero)
        if (roundPhoto) this.photo.set(photo, name) else cover.set(photo)
    }
    fun pill(icon: String, text: String, act: (() -> Unit)? = null): LinearLayout = c.row {
        background = shape(T.PANEL2, dp(99).toFloat(), dp(1), if (act != null) T.MUT2 else T.LINE); padDp(15, 0, 15, 0); minimumHeight = dp(43)
        put(c.tIcon(icon, 17f, T.ACC), 17, 17, r = 8); put(c.tText(text, 13.5f, 800, lines = 1))
        if (act != null) tap { act() }
    }.also { pills.addView(it); pills.visibility = View.VISIBLE }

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
