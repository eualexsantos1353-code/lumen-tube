package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ui.tubio.*

/** VIBE: the pieces of the approved prototype. 1 px there = 1 dp here; the screens use 18 dp at the sides. */
private fun c(v: Long) = v.toInt()
fun grad(vararg cs: Int, r: Float = 0f, o: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) = GradientDrawable(o, cs).apply { cornerRadius = r }
val RED_GRAD = intArrayOf(c(0xFFFF5A4E), c(0xFFB30F08))
private val statsDark = intArrayOf(c(0xFF5C0A06), c(0xFFA3130A), c(0xFFE02618)); private val statsLight = intArrayOf(c(0xFF8F1008), c(0xFFC81E12), c(0xFFFF4B3E))
fun statsGrad(r: Float) = grad(*(if (T.light) statsLight else statsDark), r = r)

/** the nine moods and the eight podcast categories, with the colors and icons of the prototype */
class Tint(val title: String, val icon: String, val sub: String, val a: Int, val b: Int, val d: Int)
val MOODS = listOf(
    Tint("Clima alegre", "sun", "Pra levantar o dia", c(0xFF22C55E), c(0xFF15803D), c(0xFF14532D)), Tint("Em trânsito", "road", "Pra estrada", c(0xFFFACC15), c(0xFFD97706), c(0xFF92400E)),
    Tint("Energia", "bolt", "Pra treinar", c(0xFFFB923C), c(0xFFEA580C), c(0xFF7C2D12)), Tint("Festa", "party", "Pra animar", c(0xFFF472B6), c(0xFFC026D3), c(0xFF701A75)),
    Tint("Foco", "target", "Pra concentrar", c(0xFFA78BFA), c(0xFF6D28D9), c(0xFF3B0764)), Tint("Games", "game", "Pra jogar", c(0xFF818CF8), c(0xFF4338CA), c(0xFF1E1B4B)),
    Tint("Músicas para relaxar", "leaf", "Pra desacelerar", c(0xFF38BDF8), c(0xFF0284C7), c(0xFF0C4A6E)), Tint("Romance", "vheartFull", "Pra dois", c(0xFFFB7185), c(0xFFE11D48), c(0xFF881337)),
    Tint("Sono", "moon", "Pra dormir", c(0xFF60A5FA), c(0xFF1D4ED8), c(0xFF172554)))
val POD_TINTS = listOf(3, 0, 6, 5, 4, 1, 2, 7).mapIndexed { i, m -> MOODS[m].let { Tint(PApi.cats[i].first, "podcasts", "", it.a, it.b, it.d) } }

fun Context.vBadge(t: String): TextView = tText(t, 10.5f, 700, T.ACC, 1).apply { background = shape(T.red(0x29), dp(99).toFloat(), dp(1), T.red(0x73)); padDp(8, 3, 8, 3) }

/** greeting or big title of a main screen, with its round buttons */
fun Context.vTop(title: String, sub: String? = null, big: Boolean = true, vararg actions: View): LinearLayout = row {
    padDp(18, 18, 18, 0); gravity = Gravity.TOP; clipChildren = false; clipToPadding = false
    put(col {
        if (sub != null && !big) put(tText(sub, 13f, 600, T.MUT, 1), MATCH, b = 2)
        put(tText(title, if (big) 27f else 23f, 800, lines = 2, tracking = -0.5f, lineHeight = 1.15f), MATCH)
    }, weight = 1f, r = 12)
    actions.forEachIndexed { i, v -> put(v, 42, 42, l = if (i == 0) 0 else 10) }
}

fun Context.vSection(title: String, more: Boolean = false, top: Int = 26, onMore: () -> Unit = {}): LinearLayout = row {
    padDp(18, top, 18, 10)
    put(tText(title, 18.5f, 800, lines = 1, tracking = -0.2f), weight = 1f)
    if (more) put(tText("Ver tudo", 13f, 700, T.MUT, 1).apply { gravity = Gravity.CENTER; padDp(14, 0, 0, 0); contentDescription = "Ver tudo: $title"; tap { onMore() } }, WRAP, 44, t = -10, b = -10)
}

/** cover + name of the shelves; [round] for artists */
@SuppressLint("ViewConstructor")
class VCard(c: Context, private val round: Boolean = false, side: Int = 136) : LinearLayout(c) {
    private val img = MCover(c, if (round) 999f else 19f); private val letter = c.dText("", 34f, 800, lines = 1).apply { gravity = Gravity.CENTER }
    private val title = c.tText("", 13.5f, 700, lines = 1); private val sub = c.tText("", 12f, 500, T.MUT, 1)
    private var open: () -> Unit = {}
    init {
        orientation = VERTICAL
        put(FrameLayout(c).apply { put(img, MATCH, MATCH); put(letter, MATCH, MATCH) }, if (side > 0) side else MATCH, if (side > 0) side else 160)
        put(title, MATCH, t = 9); put(sub, MATCH, t = 2)
        if (round) { title.gravity = Gravity.CENTER; sub.gravity = Gravity.CENTER }
        tap { open() }
    }
    fun bind(t: String, s: String, art: String?, act: () -> Unit) {
        img.set(art); letter.text = if (art.isNullOrEmpty() && round) t.take(1).uppercase() else ""
        title.text = t; sub.text = s; sub.visibility = if (s.isEmpty()) GONE else VISIBLE; open = act; contentDescription = "Abrir $t"
    }
}

private fun veil(r: Float) = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(c(0xD9000000), 0x80000000.toInt(), 0)).apply { cornerRadius = r }

/** big card with the name over the picture ("Recomendados") */
@SuppressLint("ViewConstructor")
class VBig(c: Context) : FrameLayout(c) {
    private val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val t = c.dText("", 17f, 800, lines = 2, lineHeight = 1.25f); private val a = c.dText("", 12.5f, 600, c(0xFFEDEDED), 1)
    private var open: () -> Unit = {}
    init {
        setBackgroundColor(T.THUMB); round(24f); put(img, MATCH, MATCH)
        put(c.col { background = veil(0f); padDp(15, 40, 15, 14); put(t, MATCH); put(a, MATCH, t = 2) }, MATCH, WRAP, Gravity.BOTTOM)
        tap { open() }
    }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w), MeasureSpec.EXACTLY))
    fun bind(title: String, sub: String, art: String?, act: () -> Unit) { ImageHelper.loadImage(art, img); t.text = title; a.text = sub; open = act; contentDescription = "Tocar $title" }
}

/** 16:9 clip with the round play */
@SuppressLint("ViewConstructor")
class VClipCard(c: Context) : LinearLayout(c) {
    private val th = TThumb(c, 9f / 16f, 18f); private val dur = c.dText("", 11f, 700, lines = 1).apply { background = shape(c(0xB80A1928), dp(6).toFloat()); padDp(6, 2, 6, 2) }
    private val t = c.tText("", 13.5f, 700, lines = 1); private val a = c.tText("", 12f, 500, T.MUT, 1); private var open: () -> Unit = {}
    init {
        orientation = VERTICAL; put(th, MATCH)
        th.put(c.tIcon("play", 18f, T.K).apply { background = oval(T.W) }, 40, 40, Gravity.CENTER); th.put(dur, g = Gravity.BOTTOM or Gravity.END, r = 8, b = 8)
        put(t, MATCH, t = 9); put(a, MATCH, t = 2); tap { open() }
    }
    fun bind(s: Song, act: () -> Unit) { th.image.setImageDrawable(null); ImageHelper.loadImage(s.art, th.image); t.text = s.title; a.text = s.artist; dur.text = clock(s.sec); dur.visibility = if (s.sec > 0) VISIBLE else GONE; open = act; contentDescription = "Tocar o clipe ${s.title}" }
}

/** colored tile of Explorar */
fun Context.vTile(m: Tint, act: () -> Unit): View = FrameLayout(this).apply {
    background = grad(m.a, m.b, m.d, r = dp(24).toFloat()); clipToOutline = true
    put(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = dp(75).toFloat(); colors = intArrayOf(0x6BFFFFFF, 0x00FFFFFF) } }, 150, 150, Gravity.TOP or Gravity.END, t = -70, r = -55)
    put(dIcon(m.icon, 21f, stroke = 2f).apply { background = oval(0x33FFFFFF, dp(1), 0x61FFFFFF) }, 40, 40, Gravity.TOP or Gravity.END, t = 13, r = 13)
    put(col { put(dText(m.title, 16.5f, 900, lines = 2, lineHeight = 1.2f), MATCH); if (m.sub.isNotEmpty()) put(dText(m.sub, 12f, 700, c(0xDBFFFFFF), 1), MATCH, t = 4) }, MATCH, WRAP, Gravity.BOTTOM, 16, 0, 16, 16)
    contentDescription = m.title; tap { act() }
}
fun Context.vGrid(l: List<Tint>, act: (Tint) -> Unit): LinearLayout = col {
    padDp(18, 16, 18, 0)
    l.chunked(2).forEach { p -> put(row { p.forEachIndexed { i, m -> put(vTile(m) { act(m) }, h = 132, weight = 1f, l = if (i == 1) 14 else 0) }; if (p.size == 1) put(View(context), h = 1, weight = 1f, l = 14) }, MATCH, b = 14) }
}
/** two columns of covers ("Ver tudo") */
fun Context.vCovers(l: List<MCard>, sub: Boolean = true, act: (MCard) -> Unit): LinearLayout = col {
    padDp(18, 14, 18, 0)
    l.chunked(2).forEach { p -> put(row { gravity = Gravity.TOP; p.forEachIndexed { i, m -> put(VCard(context, m.kind == "artist", 0).apply { bind(m.title, if (sub) m.sub else "", m.art) { act(m) } }, weight = 1f, l = if (i == 1) 14 else 0) }; if (p.size == 1) put(View(context), h = 1, weight = 1f, l = 14) }, MATCH, b = 18) }
}

/** plain row: icon, name and the way in (Downloads, Música local…) */
fun Context.vRow(icon: String, title: String, sub: String = "", act: () -> Unit): LinearLayout = col {
    put(row {
        minimumHeight = dp(56)
        put(tIcon(icon, 23f), 23, 23, r = 16)
        put(col { put(tText(title, 16f, 700, lines = 1), MATCH); if (sub.isNotEmpty()) put(tText(sub, 12.5f, 600, T.MUT, 2), MATCH, t = 2) }, weight = 1f)
        put(tIcon("chev", 18f, T.MUT2, 2f), 18, 18, l = 8)
    }, MATCH)
    put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1)
    contentDescription = title; tap { act() }
}
val BLUE_GRAD = intArrayOf(c(0xFF38BDF8), c(0xFF075985)); val VIOLET_GRAD = intArrayOf(c(0xFFA78BFA), c(0xFF5B21B6))

fun Context.vBack(act: () -> Unit): LinearLayout = row { padDp(16, 12, 18, 2); put(row { put(tIcon("vback", 22f, stroke = 2.2f), 22, 22, r = 4); put(tText("Voltar", 15f, 800, lines = 1)); padDp(0, 10, 12, 10); contentDescription = "Voltar"; tap { act() } }) }

/** face of an album, playlist or programme: the cover in the middle, the name and the facts */
class VFace(private val c: Context) {
    private val t = c.tText("", 26f, 900, lines = 4, tracking = -0.5f, lineHeight = 1.15f).apply { gravity = Gravity.CENTER }
    private val m = c.tText("", 13f, 600, T.MUT, 3, 1.45f).apply { gravity = Gravity.CENTER }
    private val img = MCover(c, 24f); private var now: String? = null
    val view: LinearLayout = c.col { gravity = Gravity.CENTER_HORIZONTAL; padDp(18, 6, 18, 0); put(img, 236, 236); put(t, MATCH, t = 16); put(m, MATCH, t = 5) }
    fun bind(title: String, meta: String, art: String?) { t.text = title; m.text = meta; m.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE
        if (art != now) { now = art; if (!art.isNullOrEmpty()) img.set(art) } }
}

/** the strong white button */
fun Context.vRed(icon: String?, t: String, act: () -> Unit): LinearLayout = row { gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat()); if (icon != null) put(tIcon(icon, 20f, T.ONT), 20, 20, r = 8); put(tText(t, 15f, 800, T.ONT, 1)); contentDescription = t; tap { act() } }
fun Context.vLine(icon: String?, t: String, on: Boolean = false, act: () -> Unit): LinearLayout = row { gravity = Gravity.CENTER; background = shape(if (on) T.red(0x29) else T.VEIL, dp(99).toFloat())
    if (icon != null) put(tIcon(icon, 21f, if (on) T.ACC else T.TXT, 2f), 21, 21, r = 8); put(tText(t, 15f, 800, if (on) T.ACC else T.TXT, 1)); contentDescription = t; tap { act() } }
/** round 52 dp button beside "Tocar tudo" */
fun Context.vRound(icon: String, label: String, on: Boolean = false, act: () -> Unit): ImageView = tIcon(icon, 22f, if (on) T.ACC else T.TXT, 2f).apply { background = oval(T.VEIL); contentDescription = label; tap { act() } }
/** round 44 dp button of the headers */
fun Context.vRb(icon: String, label: String, act: () -> Unit): ImageView = tIcon(icon, 22f, stroke = 1.9f).apply { background = oval(T.V1); contentDescription = label; tap { act() } }
/** back + name of the calm pages, with what goes at the right */
fun Context.vHead(title: String, right: View? = null, back: () -> Unit): LinearLayout = row {
    padDp(18, 12, 18, 4); put(vRb("back", "Voltar", back), 44, 44, r = 12); put(tText(title, 27f, 900, lines = 1, tracking = -.5f), weight = 1f); if (right != null) put(right, l = 8)
}
/** title of a part of the calm pages */
fun Context.vH(title: String, small: String? = null, top: Int = 30, act: (() -> Unit)? = null): LinearLayout = row {
    padDp(18, top, 18, 13); put(tText(title, 22f, 900, lines = 1, tracking = -.3f), weight = 1f)
    if (small != null) put(tText(small, 13f, 800, T.MUT, 1).apply { gravity = Gravity.CENTER; if (act != null) { padDp(12, 0, 0, 0); contentDescription = "$small: $title"; tap { act() } } }, WRAP, if (act != null) 44 else WRAP, t = if (act != null) -8 else 4, b = if (act != null) -8 else 0)
}
/** small rounded chips of the calm pages */
fun Context.vChips(l: List<String>, now: Int, act: (Int) -> Unit): View = android.widget.HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
    addView(row { padDp(18, 0, 18, 0); l.forEachIndexed { i, t -> val on = i == now
        put(FrameLayout(context).apply { put(tText(t, 13f, 800, if (on) T.ONT else T.TXT, 1).apply { gravity = Gravity.CENTER; background = shape(if (on) T.ON else T.V1, dp(12).toFloat()); padDp(15, 0, 15, 0) }, WRAP, 36, Gravity.CENTER_VERTICAL); isSelected = on; contentDescription = t; tap { act(i) } }, WRAP, 46, l = if (i == 0) 0 else 7) } })
}
/** box of rows with an icon each */
fun Context.vList(block: LinearLayout.() -> Unit): View = FrameLayout(this).apply { put(col { background = shape(T.V1, dp(24).toFloat()); padDp(16, 4, 16, 4); block() }, MATCH, WRAP, l = 18, r = 18) }
fun LinearLayout.vIt(icon: String, title: String, sub: String = "", right: View? = null, act: () -> Unit) {
    if (childCount > 0) put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1)
    put(context.row { minimumHeight = dp(62); padDp(0, 9, 0, 9); put(context.tIcon(icon, 22f, T.MUT, 1.9f), 22, 22, r = 14)
        put(context.col { put(context.tText(title, 15f, 800, lineHeight = 1.3f), MATCH); if (sub.isNotEmpty()) put(context.tText(sub, 12.5f, 600, T.MUT, lineHeight = 1.35f), MATCH, t = 2) }, weight = 1f, r = 10)
        put(right ?: context.tIcon("chev", 18f, T.MUT, 1.9f), if (right == null) 18 else WRAP, if (right == null) 18 else WRAP); contentDescription = title; tap { act() } }, MATCH)
}
fun LinearLayout.vSw(icon: String, title: String, sub: String = "", on: Boolean, act: (Boolean) -> Unit) { val t = TToggle(context).apply { set(on, false) }; vIt(icon, title, sub, t) { t.on = !t.on; act(t.on) } }

// ---------------------------------------------------------------- settings
fun Context.vOptCard(block: LinearLayout.() -> Unit): LinearLayout = col { background = shape(T.FLAT, dp(20).toFloat()); padDp(16, 4, 16, 8); clipToPadding = false; clipChildren = false; block() }
private fun LinearLayout.rule() { if (childCount > 0) put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1) }
fun LinearLayout.vSwitch(title: String, sub: String, on: Boolean, act: (Boolean) -> Unit) {
    rule(); val t = TToggle(context).apply { set(on, false) }
    put(context.row { padDp(0, 13, 0, 13); put(context.col { put(context.tText(title, 14.5f, 800, lineHeight = 1.3f), MATCH); put(context.tText(sub, 12.5f, 600, T.MUT, lineHeight = 1.45f), MATCH, t = 2) }, weight = 1f, r = 12); put(t)
        contentDescription = title; tap { t.on = !t.on; act(t.on) } }, MATCH)
}
fun LinearLayout.vLink(title: String, sub: String, act: () -> Unit) {
    rule(); put(context.row { padDp(0, 15, 0, 15); put(context.col { put(context.tText(title, 14.5f, 800), MATCH); put(context.tText(sub, 12.5f, 600, T.MUT, lineHeight = 1.45f), MATCH, t = 2) }, weight = 1f, r = 12); put(context.tIcon("chev", 18f, T.MUT2, 2.2f), 18, 18); contentDescription = title; tap { act() } }, MATCH)
}
fun LinearLayout.vChoices(title: String, sub: String, opts: List<String>, now: Int, act: (Int) -> Unit) {
    rule(); put(context.col { padDp(0, 13, 0, 0); put(context.tText(title, 14.5f, 800), MATCH); put(context.tText(sub, 12.5f, 600, T.MUT, lineHeight = 1.45f), MATCH, t = 2) }, MATCH)
    val f = TFlow(context, 8).apply { padDp(0, 8, 0, 12) }
    fun draw(n: Int) { f.removeAllViews(); opts.forEachIndexed { i, t -> f.addView(context.vChip(t, i == n) { draw(i); act(i) }) } }
    draw(now); put(f, MATCH)
}
fun Context.vChip(t: String, on: Boolean, act: () -> Unit): TextView = tText(t, 13.5f, 800, if (on) T.ONT else T.SOFT, 1).apply { gravity = Gravity.CENTER; minHeight = dp(38); background = shape(if (on) T.ON else T.CHIP, dp(99).toFloat()); padDp(17, 8, 17, 8); isSelected = on; contentDescription = t; tap { act() } }
fun LinearLayout.vRange(title: String, sub: String, min: Int, max: Int, now: Int, show: (Int) -> String, act: (Int) -> Unit) {
    rule(); val v = context.tText(show(now), 13.5f, 800, T.ACC, 1)
    put(context.row { padDp(0, 13, 0, 0); put(context.col { put(context.tText(title, 14.5f, 800), MATCH); put(context.tText(sub, 12.5f, 600, T.MUT, lineHeight = 1.45f), MATCH, t = 2) }, weight = 1f, r = 12); put(v) }, MATCH)
    put(vBar(context, min, max, now) { n, end -> v.text = show(n); if (end) act(n) }, MATCH, 44, l = -10, r = -10)
}
/** slider in whole steps */
fun vBar(c: Context, min: Int, max: Int, now: Int, act: (Int, Boolean) -> Unit) = MSeek(c, 12).apply {
    fraction = (now - min).toFloat() / (max - min); fun at(f: Float) = min + Math.round(f * (max - min))
    onDrag = { f -> if (f != null) act(at(f), false) }; onSeek = { f -> val n = at(f); fraction = (n - min).toFloat() / (max - min); act(n, true) }
}
fun Context.vNote(t: String, center: Boolean = true): TextView = tText(t, 12f, 600, T.MUT2, lineHeight = 1.5f).apply { if (center) gravity = Gravity.CENTER; padDp(22, 20, 22, 6) }
fun Context.vEmpty(icon: String, title: String, text: String): LinearLayout = col {
    gravity = Gravity.CENTER_HORIZONTAL; padDp(22, 22, 22, 22)
    put(tIcon(icon, 26f, T.ACC).apply { background = oval(T.red(0x29)) }, 58, 58, b = 13); put(tText(title, 16f, 800).apply { gravity = Gravity.CENTER }); put(tText(text, 13.5f, 500, T.MUT, lineHeight = 1.55f).apply { gravity = Gravity.CENTER }, t = 6)
}
fun Context.vText(title: String, text: String): LinearLayout = col { padDp(2, 0, 2, 0); put(tText(title, 15.5f, 800), MATCH); val t = tText(text, 13.5f, 500, T.MUT, 6, 1.55f); put(t, MATCH, t = 6); tap { t.maxLines = if (t.maxLines == 6) 200 else 6 } }

// ---------------------------------------------------------------- podcast rows
fun Long.vAgo(): String { if (this <= 0) return ""; val d = (System.currentTimeMillis() - this) / 86_400_000L
    return when { d <= 0 -> "hoje"; d == 1L -> "ontem"; d < 7 -> "há $d dias"; else -> java.text.SimpleDateFormat(if (d < 330) "d 'de' MMM" else "d MMM yyyy", java.util.Locale("pt", "BR")).format(java.util.Date(this)) } }

/** an episode in a list: play, download and queue at the right */
@SuppressLint("ViewConstructor")
class VEpRow(c: Context) : LinearLayout(c) {
    private val rank = c.tText("", 15f, 800, T.MUT2, 1).apply { gravity = Gravity.CENTER }
    private val cover = MCover(c, 14f); private val title = c.tText("", 14.5f, 700, lines = 2, lineHeight = 1.3f); private val sub = c.tText("", 12.5f, 600, T.MUT, 1)
    private val bar = TMiniProgress(c); private val rest = c.tText("", 11.5f, 800, T.ACC, 1)
    private val play = c.tIcon("play", 18f, T.TXT)
    private var ep: Episode? = null; private var from = ""
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; padDp(8, 10, 6, 10)
        put(rank, 22, r = 10); put(cover, 56, 56, r = 12)
        put(c.col { put(title, MATCH); put(sub, MATCH, t = 2); put(bar, MATCH, 4, t = 8); put(rest, MATCH, t = 5) }, weight = 1f, r = 8)
        put(play, 44, 44)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(10), dp(1), dp(10), dp(1)) }
        tap { ep?.let { e -> VSheets.episode(c, e, from) } }
        play.tap { ep?.let { e -> if (Pod.ep?.id == e.id) Pod.toggle() else { Pod.play(e, from) } } }
    }
    fun bind(e: Episode, from: String, rank: Int = 0) {
        ep = e; this.from = from; this.rank.visibility = if (rank > 0) VISIBLE else GONE; this.rank.text = "$rank"
        cover.set(e.art ?: e.showArt); title.text = e.title; sub.text = listOf(e.showTitle, e.date.vAgo(), if (e.sec > 0) MApi.long(e.sec) else "").filter { it.isNotEmpty() }.joinToString(" • "); contentDescription = "Episódio ${e.title}"; mark()
    }
    fun mark() {
        val e = ep ?: return; val on = Pod.ep?.id == e.id && Now.pod
        val h = PLib.at(e.id)?.takeIf { !it.done && it.ms > 15_000 }; val sec = (if (e.sec > 0) e.sec else h?.ep?.sec ?: 0)
        bar.visibility = if (h != null && sec > 0) VISIBLE else GONE; rest.visibility = bar.visibility
        if (h != null && sec > 0) { bar.fraction = h.ms / (sec * 1000f); rest.text = "Faltam " + MApi.long((sec - (h.ms / 1000).toInt()).coerceAtLeast(60)) }
        title.setTextColor(if (on) T.RED else T.TXT); background = if (on) shape(T.PANEL, dp(18).toFloat()) else null
        play.setTIcon(if (on && Pod.wanted) "pause" else "play", 18f, T.TXT); play.background = oval(T.VEIL); play.contentDescription = if (on && Pod.wanted) "Pausar" else "Ouvir ${e.title}"
    }
}
fun ViewGroup.eachEp(f: (VEpRow) -> Unit) { for (i in 0 until childCount) when (val v = getChildAt(i)) { is VEpRow -> f(v); is ViewGroup -> v.eachEp(f) } }

object VSheets {
    fun episode(c: Context, e: Episode, from: String) {
        val s = TSheet(c)
        s.body.put(c.row { padDp(22, 2, 22, 14); put(MCover(c, 16f).apply { set(e.art ?: e.showArt) }, 72, 72, r = 14); put(c.col { put(c.tText(e.title, 17f, 800, lines = 3, lineHeight = 1.25f), MATCH); put(c.tText(listOf(e.showTitle, e.date.vAgo()).filter { it.isNotEmpty() }.joinToString(" • "), 13f, 600, T.MUT, 2), MATCH, t = 4) }, weight = 1f) }, MATCH)
        val g = MSheets.group(s)
        with(MSheets) {
            val on = Pod.ep?.id == e.id && Pod.wanted
            g.item(if (on) "pause" else "play", if (on) "Pausar" else "Ouvir", if (PLib.at(e.id)?.done == true) "Você já ouviu este" else "") { s.dismiss(); if (on) Pod.pause() else { Pod.play(e, from); MHost.of(c)?.openPlayer() } }
            val d = PLib.downloads[e.id]; val n = PLib.progress(c, e.id)
            g.item("dlSimple", when { d == null -> "Baixar episódio"; n == -1 -> "Tentar baixar de novo"; n == 100 -> "Apagar o download"; else -> "Cancelar o download" }, if (d == null || n == 100 || d.ep.yt) "Pra ouvir sem internet" else PodDl.say(d).replaceFirstChar { it.uppercase() }.removeSuffix(". Toca pra tentar")) { s.dismiss(); PLib.toggleDownload(c, e) }
            g.item("list", if (PLib.inQueue(e.id)) "Tirar da fila" else "Adicionar à fila", "Toca depois deste") { s.dismiss(); PLib.toggleQueue(c, e) }
            if (e.showId.isNotEmpty()) g.item("podcasts", "Ir pro programa", e.showTitle) { s.dismiss(); MHost.of(c)?.openShow(PLib.follow(e.showId) ?: Show(e.showId, e.showTitle, "", e.showArt ?: e.art, own = e.yt)) }
            if (e.yt) g.item("tv", "Continuar na TV", "De onde você parou") { s.dismiss(); val at = if (Pod.ep?.id == e.id) Pod.position else PLib.at(e.id)?.takeIf { !it.done }?.ms ?: 0L; com.github.libretube.helpers.TubioCast.send(c, e.id.removePrefix("yt:"), at / 1000) { if (Pod.ep?.id == e.id) Pod.pause() } }
            if (e.showId.isNotEmpty()) g.item("upnext", "Maratona a partir deste", "Os próximos vêm na ordem em que saíram") { s.dismiss(); VMarathon.begin(c, PLib.follow(e.showId) ?: Show(e.showId, e.showTitle, "", e.showArt ?: e.art, own = e.yt), e.id) }
            VMoments.of(e.id).forEach { m -> g.item("bookmark", m.note.ifEmpty { "Momento marcado" }, "Em " + TFmt.time(m.ms / 1000)) { s.dismiss(); VMoments.go(c, m) } }
            if (!e.yt) g.item("share", "Compartilhar") { s.dismiss(); share(c, "${e.title} · ${e.showTitle}", e.url) }
        }
        if (e.links.isNotEmpty()) s.body.put(c.col { background = shape(T.PANEL, dp(20).toFloat()); padDp(10, 14, 10, 6); put(c.tText("Neste episódio", 14f, 800), l = 8, b = 4); VLinks.rows(this, e.links) }, MATCH, l = 20, t = 8, r = 20)
        if (e.desc.isNotBlank()) s.body.put(c.tText(e.desc, 14f, 500, T.MUT, lineHeight = 1.55f), MATCH, l = 22, t = 10, r = 22)
        s.show()
    }
}
