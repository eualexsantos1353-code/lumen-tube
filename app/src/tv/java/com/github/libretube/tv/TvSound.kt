package com.github.libretube.tv

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.music.*
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** what the players of music and podcast have in common: the colours of the cover behind, the cover, the name and the buttons below */
@SuppressLint("ViewConstructor")
abstract class TvSound(a: TvActivity) : TvScreen(a), TvLive {
    protected val far = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setColorFilter(0xA6000000.toInt()) }; protected val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(30f); setBackgroundColor(0xFF1B1B1E.toInt()) }
    protected val name = a.dText("", 42f, 900, lines = 2, lineHeight = 1.1f, tracking = -.8f); protected val by = a.dText("", 21f, 600, 0xFFD0D0D6.toInt(), 1); protected val bar = TvBar(a); protected val time = a.dText("0:00", 20f, 800, lines = 1); protected val total = a.dText("", 20f, 700, 0xFFA9A9B1.toInt(), 1)
    protected val big = TvBtn(a, "pause", "Pausar", 64, 202, base = shape(0x2EFFFFFF, dp(99).toFloat())); protected val low = a.col(); protected val right = TvTall(a); protected val info = a.col(); protected val wait = TvWait(a)
    private var artOf: String? = null; private var pic: Job? = null; private var jump: Long? = null; private var going: Job? = null
    protected fun round(i: String?, t: String? = null, ten: String? = null) = TvBtn(a, i, t, base = a.ring(), iconSize = 28f).apply { if (ten != null) mark(ten) }
    protected fun base(vararg left: TvBtn, tail: List<TvBtn>) {
        setBackgroundColor(T.K); addView(far, LayoutParams(MATCH, MATCH)); put(cover, 330, 330, l = 72, t = 100); info.put(name, MATCH); info.put(by, MATCH, t = 6); put(info, 560, WRAP, l = 72, t = 452); put(right, 530, 440, l = 690, t = 86); put(wait, 60, 60, Gravity.TOP or Gravity.START, l = 207, t = 235)
        clipChildren = false; low.clipChildren = false; low.clipToPadding = false; low.put(bar, MATCH, 40, l = -14, r = -14, b = 2); low.put(a.row { clipChildren = false; put(big, WRAP, 64); left.forEach { put(it, WRAP, 64, l = 15) }; put(a.row { put(time); put(total, l = 7) }, weight = 1f, l = 21); tail.forEach { put(it, WRAP, 64, l = 15) } }, MATCH); put(low, MATCH, WRAP, Gravity.BOTTOM, l = 72, r = 72, b = 34)
        node("bar", bar, { bar.lit(it); if (!it) land() }) { Now.toggle() }; node("b", big) { Now.toggle() }
    }
    protected fun art(u: String?) { if (u == artOf) return; artOf = u; ImageHelper.loadImage(u, cover); pic?.cancel(); pic = a.lifecycleScope.launch { val b = tTry { withContext(Dispatchers.IO) { ImageHelper.getImage(a.applicationContext, u)?.let { TvBack.soft(it) } } }.getOrNull(); if (artOf == u) { if (b != null) far.setImageBitmap(b) else far.setImageDrawable(null) } } }
    protected abstract val pos: Long; protected abstract val len: Long; protected abstract fun seek(ms: Long)
    override fun tick() { val d = len; val p = jump ?: pos; if (d > 0) bar.set(p.toFloat() / d); time.text = TFmt.time(p / 1000); total.text = if (d > 0) "/ " + TFmt.time(d / 1000) else "" }
    protected fun play(on: Boolean, busy: Boolean) { big.icon(if (on) "pause" else "play"); big.text(if (on) "Pausar" else "Tocar"); wait.visibility = if (busy) VISIBLE else GONE }
    private fun land() { going?.cancel(); val j = jump ?: return; jump = null; seek(j) }
    override fun key(k: Key, repeat: Int): Boolean { if (line == "bar" && (k == Key.LEFT || k == Key.RIGHT)) { val d = len; if (d <= 0) return true; val st = if (repeat < 8) maxOf(5_000L, d / 60) else maxOf(15_000L, d / 25); jump = ((jump ?: pos) + if (k == Key.LEFT) -st else st).coerceIn(0, d); tick(); going?.cancel(); going = a.lifecycleScope.launch { delay(450); land() }; return true }
        when (k) { Key.FWD -> { seek((pos + 15_000).coerceAtMost(len)); return true }; Key.REW -> { seek((pos - 15_000).coerceAtLeast(0)); return true }; else -> {} }; return super.key(k, repeat) || k !in listOf(Key.TOGGLE, Key.PLAY, Key.PAUSE, Key.NEXT, Key.PREV, Key.SEARCH) }
    override fun shown() { beat(); tick() }
    override fun gone() { going?.cancel(); pic?.cancel() }
}

@SuppressLint("ViewConstructor", "SetTextI18n")
class TvMusic(a: TvActivity) : TvSound(a) {
    private val prev = round("vprev"); private val next = round("vnext"); private val heart = round("vheart"); private val again = round("loop"); private val queue = round("upnext", "Fila")
    private val one = TvBtn(a, null, "Música", 48, size = 19f, pad = 26, grow = 1f); private val two = TvBtn(a, null, "Clipe", 48, size = 19f, pad = 26, grow = 1f); private val sides = a.row { background = shape(0xC7101013.toInt(), dp(99).toFloat()); padDp(5, 5, 5, 5) }
    private val clip = TextureView(a); private val dim = View(a).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x73000000, 0x26000000, 0x40000000, 0xD9000000.toInt())) }
    private val list = a.col(); private var wordsOf: Any? = null; private val rows = ArrayList<TextView>(); private var at = -2; private var hideAt = 0L; private var full = false; private var tied = false
    init {
        base(prev, next, tail = listOf(heart, again, queue)); addView(clip, 1, LayoutParams(MATCH, MATCH, Gravity.CENTER)); addView(dim, 2, LayoutParams(MATCH, MATCH)); clip.visibility = GONE; dim.visibility = GONE; right.addView(list, LayoutParams(MATCH, WRAP))
        sides.put(one, WRAP, 48); sides.put(two, WRAP, 48); put(sides, WRAP, 58, Gravity.TOP or Gravity.CENTER_HORIZONTAL, t = 26); val rest = LinkedHashMap(lines); lines.clear(); node("top", one) { side(false) }; node("top", two) { side(true) }; lines.putAll(rest)
        node("b", prev) { Mus.prev() }; node("b", next) { Mus.next() }; node("b", heart) { Mus.song?.let { MLib.toggleLike(a, it) }; beat() }; node("b", again) { Mus.cycleRepeat(); a.say(listOf("Repetir desligado", "Repete a fila", "Repete só esta")[Mus.repeat]) }; node("b", queue) { open() }; focus("b", 0)
    }
    override val pos get() = Mus.position; override val len get() = Mus.duration; override fun seek(ms: Long) = Mus.seek(ms)
    private fun side(on: Boolean) { if (on && Mus.clip == null) { a.say("Essa música não tem clipe"); return }; if (on == Mus.clipMode) return; if (on && !tied) { tied = true; Mus.image.attach(clip) }; Mus.setClip(on); beat() }
    override fun beat() {
        val s = Mus.song ?: run { if (Now.pod) { a.pop(this); a.player() } else a.pop(this); return }; val c = Mus.clipMode
        name.sizePx(if (s.title.length > 24) 34f else 42f); name.text = s.title; by.text = Mus.error ?: s.artist; art(MLib.cover(s)?.replace("=w544-h544", "=w800-h800")); play(Mus.wanted, Mus.loading && !c); heart.icon(if (MLib.liked(s.id)) "vheartFull" else "vheart", MLib.liked(s.id)); again.plain(if (Mus.repeat > 0) shape(0x40FF453A, dp(99).toFloat(), dp(2), RED) else a.ring(), T.W)
        sides.visibility = if (Mus.clip != null) VISIBLE else GONE; one.plain(if (!c) shape(0x2EFFFFFF, dp(99).toFloat()) else null, T.W); two.plain(if (c) shape(0x2EFFFFFF, dp(99).toFloat()) else null, T.W); if (Mus.clip == null && line == "top") focus("b", 0)
        val show = c && Mus.image.shown; clip.visibility = if (c) VISIBLE else GONE; dim.visibility = if (show) VISIBLE else GONE; clip.alpha = if (show) 1f else .01f; cover.visibility = if (show) GONE else VISIBLE; right.visibility = if (show) GONE else VISIBLE; if (c && !tied) { tied = true; Mus.image.attach(clip) }
        val z = Mus.image.size; if (z.width > 0) fit(); a.awake(show && Mus.wanted); if (!show && full) hide(false); if (show && hideAt == 0L) hideAt = System.currentTimeMillis() + 5000; if (!show) hideAt = 0
        if (wordsOf !== (Mus.lyrics ?: s.id)) words()
    }
    private fun fit() { val z = Mus.image.size; if (z.width <= 0 || width == 0) return; val r = z.width * z.pixelWidthHeightRatio / z.height; val w = minOf(width.toFloat(), height * r); val h = w / r; clip.layoutParams.let { if (it.width != w.toInt() || it.height != h.toInt()) { it.width = w.toInt(); it.height = h.toInt(); clip.layoutParams = it } } }
    private fun hide(on: Boolean) { full = on; listOf(low, info, sides, dim).forEach { it.animate().alpha(if (on) 0f else 1f).setDuration(250).start() } }
    private fun words() { val l = Mus.lyrics; wordsOf = l ?: Mus.song?.id; list.removeAllViews(); rows.clear(); at = -2; list.translationY = 0f
        if (l != null) l.lines.forEach { x -> val t = a.dText(x.text.ifEmpty { "♪" }, 32f, 900, 0x66FFFFFF, lineHeight = 1.3f, tracking = -.4f); rows += t; list.put(t, MATCH, b = 22) } else later()
        tick() }
    /** without lyrics this side shows what comes next */
    private fun later() { list.put(a.dText("A seguir", 24f, 900), MATCH, t = 14, b = 12); Mus.queue.drop(Mus.index + 1).take(5).forEach { s -> list.put(a.row { padDp(0, 8, 0, 8); put(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(12f); ImageHelper.loadImage(MLib.cover(s), this) }, 58, 58, r = 16); put(a.col { put(a.dText(s.title, 20f, 800, lines = 1), MATCH); put(a.dText(s.artist, 16f, 600, GREY, 1), MATCH, t = 2) }, weight = 1f) }, MATCH) }; if (Mus.index >= Mus.queue.size - 1) list.put(a.dText(if (V.smart) "Quando acabar, vêm músicas parecidas." else "Esta é a última da fila.", 19f, 600, GREY), MATCH) }
    override fun tick() {
        super.tick(); val l = Mus.lyrics; if (l != null && rows.size == l.lines.size) { val i = l.lines.indexOfLast { it.ms <= Mus.position + 150 }; if (i != at) { rows.getOrNull(at)?.setTextColor(0x66FFFFFF); at = i; rows.getOrNull(i)?.setTextColor(T.W); val r = rows.getOrNull(maxOf(0, i)) ?: return; val y = (r.top - dp(150)).coerceAtLeast(0); if (r.height == 0 && i > 0) at = -2 else list.animate().translationY(-y.toFloat()).setDuration(320).setInterpolator(EASE).start() } }
        if (hideAt > 0 && !full && System.currentTimeMillis() > hideAt && Mus.wanted && a.top === this) hide(true)
    }
    private fun open() { val q = Mus.queue; a.push(TvQueue(a, "Fila", q.mapIndexed { i, s -> TvQueue.Item(s.title, s.artist, MLib.cover(s), true, i == Mus.index) { Mus.jump(i) } }, Mus.index)) }
    override fun key(k: Key, repeat: Int): Boolean { if (hideAt > 0) { hideAt = System.currentTimeMillis() + 5000; if (full) { hide(false); return true } }; return super.key(k, repeat) }
    override fun ok() { if (full) { hide(false); hideAt = System.currentTimeMillis() + 5000; return }; super.ok() }
    override fun enter(l: String) = if (l == "top") (if (Mus.clipMode) 1 else 0) else mem[l] ?: 0
    override fun edge(k: Key) = true
    override fun gone() { super.gone(); a.awake(false); if (Mus.clipMode) Mus.setClip(false); Mus.image.release() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); fit() }
}

@SuppressLint("ViewConstructor", "SetTextI18n")
class TvPod(a: TvActivity) : TvSound(a) {
    private val b15 = round("back15", ten = "15"); private val f15 = round("fwd15", ten = "15"); private val timer = round("moon", "Timer"); private val speed = round(null, "1x"); private val queue = round("upnext", "Fila"); private val list = a.col(); private var of = ""; private var at = -2; private val rows = ArrayList<Pair<View, TextView>>()
    init { base(b15, f15, tail = listOf(speed, timer, queue)); name.sizePx(36f); right.addView(list, LayoutParams(MATCH, WRAP))
        node("b", b15) { Pod.seekBy(-15) }; node("b", f15) { Pod.seekBy(15) }; node("b", speed) { a.panel("Velocidade", listOf(.8f, 1f, 1.2f, 1.5f, 1.8f, 2f).map { v -> Opt("speed", if (v == 1f) "Normal" else v.toString().removeSuffix(".0").replace(".", ",") + "x", on = Pod.speed == v) { Pod.speed(v); beat() } }) }; node("b", timer) { TvPages.sleep(a) }
        node("b", queue) { val l = PLib.queue; if (l.isEmpty()) a.say("A fila está vazia. Segura OK num episódio pra pôr") else a.push(TvQueue(a, "Fila", l.map { e -> TvQueue.Item(e.title, e.showTitle, e.art ?: e.showArt, true, false) { Pod.play(e, "Fila") } })) }; focus("b", 0) }
    override val pos get() = Pod.position; override val len get() = Pod.duration; override fun seek(ms: Long) = Pod.seek(ms)
    override fun beat() { val e = Pod.ep ?: run { a.pop(this); return }; name.sizePx(if (e.title.length > 28) 31f else 36f); name.text = e.title; by.text = e.showTitle; art(e.art ?: e.showArt); play(Pod.wanted, Pod.loading); speed.text(Pod.speed.let { if (it % 1f == 0f) it.toInt().toString() else it.toString().replace(".", ",") } + "x"); timer.text(Pod.sleepShort() ?: "Timer")
        val k = e.id + Pod.marks.size; if (k != of) { of = k; chapters(e) } }
    private fun chapters(e: Episode) { list.removeAllViews(); rows.clear(); at = -2; lines.keys.filter { it.startsWith("c") }.forEach { lines.remove(it) }; list.translationY = 0f
        if (Pod.marks.isEmpty()) { val t = android.text.Html.fromHtml(e.desc, 0).toString().trim(); list.put(a.dText("Sobre o episódio", 24f, 900), MATCH, b = 12); list.put(a.dText(t.ifEmpty { "Esse episódio veio sem descrição." }, 19f, 600, 0xFFCFCFD6.toInt(), 14, 1.45f), MATCH); return }
        list.put(a.dText("Capítulos", 24f, 900), MATCH, b = 12); Pod.marks.forEachIndexed { i, m -> val t = a.dText(TFmt.time(m.sec.toLong()), 18f, 700, GREY, 1); val n = a.dText(m.title, 21f, 800, 0xFFD5D5DB.toInt(), 1); val r = a.row { padDp(20, 13, 20, 13); put(t, 76); put(n, weight = 1f) }; rows += r to n; list.put(r, MATCH) } }
    override fun tick() { super.tick(); if (rows.isEmpty()) return; val i = Pod.marks.indexOfLast { it.sec * 1000L <= Pod.position + 300 }; if (i == at) return; rows.getOrNull(at)?.let { (v, n) -> v.background = null; n.setTextColor(0xFFD5D5DB.toInt()) }; at = i; rows.getOrNull(i)?.let { (v, n) -> v.background = shape(0x1FFFFFFF, dp(18).toFloat()); n.setTextColor(T.W); if (v.height == 0) { at = -2; return }; list.animate().translationY(-(v.top - dp(190)).coerceIn(0, maxOf(0, list.height - right.height)).toFloat()).setDuration(300).start() } }
    override fun edge(k: Key) = true
}
