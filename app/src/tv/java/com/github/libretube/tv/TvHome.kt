package com.github.libretube.tv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.VCrowd
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.helpers.VPeople
import com.github.libretube.helpers.VTaste
import com.github.libretube.music.*
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Vídeo, Música and Podcast in lines, with what is chosen big on the top */
@SuppressLint("ViewConstructor", "SetTextI18n")
class TvHome(a: TvActivity) : TvScreen(a), TvLive {
    private val modes = listOf(Triple("play", "Vídeo", 0), Triple("music", "Música", 1), Triple("podcasts", "Podcast", 2))
    var mode = 0; private set
    private val back = TvBack(a); private val hero = a.col(); private val rows = a.col { gravity = Gravity.TOP; clipChildren = false; clipToPadding = false }
    private val clock = a.dText("", 20f, 800, 0xFFD8D8DE.toInt(), 1); private val me = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(25f) }
    private val note = a.col { gravity = Gravity.CENTER_HORIZONTAL; visibility = GONE }; private val now = a.row { background = shape(0xE6111114.toInt(), dp(99).toFloat(), dp(1), 0xFF2C2C30.toInt()); padDp(16, 9, 20, 9); visibility = GONE }
    private val pills = ArrayList<TvBtn>(); private var lists = ArrayList<TvLine>(); private var job: Job? = null
    private val shelves = Array(3) { emptyList<Shelf>() }; private val asked = LongArray(3); private val failed = BooleanArray(3)

    init {
        clipChildren = false; put(back, MATCH, MATCH); put(hero, 660, WRAP, l = 56, t = 148)
        put(rows, MATCH, WRAP, t = 372)
        put(View(a).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xB3000000.toInt(), 0x59000000, 0)) }, MATCH, 150)
        // the lines that go up must not cross the top
        val top = FrameLayout(a)
        top.put(a.row { put(ImageView(a).apply { setImageResource(R.drawable.vibe_sphere) }, 42, 42, r = 12); put(a.dText("Vibe", 30f, 900, lines = 1, tracking = -.6f)) }, WRAP, 62, Gravity.START or Gravity.CENTER_VERTICAL)
        val pill = a.row { background = shape(0xEB111114.toInt(), dp(99).toFloat(), dp(1), 0xFF2C2C30.toInt()); padDp(6, 6, 6, 6) }
        modes.forEachIndexed { i, (ic, n, _) -> val b = TvBtn(a, ic, n, 48, 60, 20f, 800, 24, 24f, null, 0xFFC9C9D1.toInt(), grow = 1f); pills += b; pill.put(b, WRAP, 48, l = if (i == 0) 0 else 4); node("top", b) { go(i) } }
        val s = TvBtn(a, "search", null, 48, 62, iconSize = 25f, fg = 0xFFC9C9D1.toInt(), grow = 1f); s.contentDescription = "Buscar"; pill.put(s, WRAP, 48, l = 4); node("top", s) { a.push(TvSearch(a)) }
        top.put(pill, WRAP, 62, Gravity.CENTER)
        val face = FrameLayout(a).apply { put(me, 50, 50, Gravity.CENTER) }
        top.put(a.row { put(clock, r = 15); put(face, 60, 60) }, WRAP, 62, Gravity.END or Gravity.CENTER_VERTICAL)
        node("top", face, { f -> face.background = if (f) oval(T.W) else null; face.contentDescription = "Menu" }) { side() }
        put(top, MATCH, 62, l = 56, t = 30, r = 56); put(note, 620, WRAP, Gravity.CENTER, t = 40); put(now, WRAP, WRAP, Gravity.TOP or Gravity.END, r = 56, t = 104)
        face(); paint(); go(0, first = true)
    }
    fun face() { val g = VPeople.all(a).firstOrNull { it.id == VPeople.current(a) }; val p = TubioAccount.avatar.ifEmpty { g?.photo.orEmpty() }; if (p.isNotEmpty()) ImageHelper.loadImage(p, me) else me.setImageDrawable(android.graphics.drawable.LayerDrawable(arrayOf(oval(0xFF2C2C30.toInt()), TIconDrawable(a, "person", 26f, T.W, 1.9f)))) }
    private fun paint() = pills.forEachIndexed { i, b -> val on = i == mode; b.plain(if (on) shape(RED, dp(99).toFloat()) else null, if (on) T.W else 0xFFC9C9D1.toInt()) }

    fun go(m: Int, first: Boolean = false) {
        val fresh = System.currentTimeMillis() - asked[m] < 20 * 60_000L && shelves[m].isNotEmpty()
        mode = m; paint(); mem.clear(); peekOff(); draw(false); if (first) focus("top", 0) else focus("top", m)
        if (!fresh) load(m) else refresh()
    }
    private fun load(m: Int) {
        job?.cancel(); asked[m] = System.currentTimeMillis(); failed[m] = false
        job = a.lifecycleScope.launch {
            var got = false
            suspend fun show(l: List<Shelf>) { shelves[m] = l.filter { it.tiles.isNotEmpty() }; if (shelves[m].isNotEmpty()) got = true; if (mode == m) draw(true) }
            when (m) { 0 -> TvData.video(a) { show(it) }; 1 -> TvData.music(a) { show(it) }; else -> TvData.pod(a) { show(it) } }
            if (!got) { failed[m] = true; asked[m] = 0; if (mode == m) draw(true) }
        }
        draw(true)
    }
    /** only the line of what was left in the middle, that changes after each video */
    private fun refresh() { val m = mode; a.lifecycleScope.launch { val g = TvData.going(a, m) ?: return@launch; val l = shelves[m]; val old = l.firstOrNull(); if (old?.title == g.title && old.tiles.map { it.id + it.badge + it.sub } == g.tiles.map { it.id + it.badge + it.sub }) return@launch
        shelves[m] = (if (g.tiles.isEmpty()) emptyList() else listOf(g)) + l.filter { it.title != g.title }; if (mode == m) draw(true) } }

    /** [keep] = the choice stays where it was */
    private fun draw(keep: Boolean) {
        val l = shelves[mode]; val at = line; val c = col; val id = lines[line]?.getOrNull(col)?.v.let { (it as? TvCard)?.t?.id }
        lines.keys.filter { it != "top" }.forEach { lines.remove(it) }; rows.removeAllViews(); lists = ArrayList()
        l.forEachIndexed { i, s -> val v = TvLine(a, s); lists += v; rows.put(v, MATCH, if (s.square) 314 else 292)
            v.cards.forEach { k -> node("r$i", k, { k.lit(it) }, k.t.hold) { k.t.act() } } }
        val busy = job?.isActive == true && !failed[mode]
        note.removeAllViews(); note.visibility = if (l.isEmpty()) VISIBLE else GONE
        if (l.isEmpty()) { if (busy) note.put(TvWait(a), 64, 64) else if (mode == 2 && !failed[2]) { note.put(a.dText("Nenhum programa ainda", 30f, 900), WRAP); note.put(a.dText("Busca um podcast e segue: os episódios aparecem aqui.", 19f, 600, GREY).apply { gravity = Gravity.CENTER }, WRAP, t = 10) }
            else { note.put(a.dText("Não carregou agora", 30f, 900), WRAP); note.put(a.dText("Confere a internet da TV.", 19f, 600, GREY), WRAP, t = 10); val b = TvBtn(a, "loop", "Tentar de novo", 60, base = shape(0x2EFFFFFF, dp(99).toFloat()), iconSize = 23f); note.put(b, WRAP, 60, t = 24); node("again", b) { load(mode) } }
            hero.removeAllViews(); back.set(null, false) }
        if (!keep) return
        if (at == "top") { focus("top", c); if (heroOf == null || hero.childCount == 0) lists.firstOrNull()?.let { say(it.cards[0]) } }
        else { var li = at; var k = c; if (id != null) l.forEachIndexed { i, s -> val x = s.tiles.indexOfFirst { it.id == id }; if (x >= 0 && (li != "r$i" || k != x) && (l.getOrNull(li.drop(1).toIntOrNull() ?: -1)?.tiles?.getOrNull(k)?.id != id)) { li = "r$i"; k = x } }; focus(li, k) }
        place()
    }

    private var heroOf: String? = null
    override fun moved(n: Node) { place(); val k = n.v as? TvCard ?: lists.getOrNull(maxOf(0, rowAt()))?.let { it.cards.getOrNull(mem["r${maxOf(0, rowAt())}"] ?: 0) } ?: return; say(k); if (n.v is TvCard) peek(k.t) else peekOff() }
    private fun rowAt() = if (line.startsWith("r")) line.drop(1).toInt() else 0
    private fun place() {
        val r = rowAt(); val h = if (mode == 0) 292 else 314; val y = -dp(r * h).toFloat(); if (rows.translationY != y) { if (T.reduceMotion(a) || !isShown) rows.translationY = y else rows.animate().translationY(y).setDuration(300).setInterpolator(EASE).start() }
        lists.forEachIndexed { i, v -> val gone = i < r; val x = if (gone) 0f else 1f; if (v.alpha != x) v.animate().alpha(x).setDuration(220).start(); v.look(if (i == r && line != "top") col else mem["r$i"] ?: 0, i in r - 1..r + 2) }
    }
    private var pic: Job? = null
    private fun say(k: TvCard) {
        val t = k.t; if (heroOf == t.id && hero.childCount > 0) return; heroOf = t.id; hero.removeAllViews()
        val name = a.dText(k.shownTitle, 50f, 900, lines = 2, lineHeight = 1.08f, tracking = -1.1f); hero.put(name, MATCH)
        val line = a.row { put(a.dText(listOf(t.sub, t.more).filter { it.isNotEmpty() }.joinToString("  ·  "), 20f, 600, 0xFFCFCFD6.toInt(), 1)) }; hero.put(line, MATCH, 32, t = 14)
        t.video?.let { v -> val id = v.url?.toID().orEmpty(); fun mark() { if (V.clearTitle && VCrowd.known(id)?.title != null && line.childCount == 1) { name.text = VCrowd.known(id)!!.title; line.put(a.row { background = shape(0x26FFFFFF, dp(99).toFloat()); padDp(13, 0, 13, 0); put(a.dIcon("tag", 16f, 0xFFFF6B61.toInt(), 2f), 16, 16, r = 7); put(a.dText("Da comunidade", 16f, 800, lines = 1)) }, WRAP, 32, l = 12) } }
            mark(); if (VCrowd.known(id) == null) a.lifecycleScope.launch { VCrowd.face(id); if (heroOf == t.id) mark() } }
        pic?.cancel(); pic = a.lifecycleScope.launch { delay(160); val b = big(t); if (heroOf == t.id && b != null) back.set(b, t.square) }
    }
    private suspend fun big(t: Tile): Bitmap? = withContext(Dispatchers.IO) { val id = t.video?.url?.toID()
        (if (id != null && id.length == 11 && !TDemo.on) runCatching { ImageHelper.getImage(a.applicationContext, "https://i.ytimg.com/vi/$id/hq720.jpg") }.getOrNull()?.takeIf { it.width > 200 } else null) ?: runCatching { ImageHelper.getImage(a.applicationContext, t.art) }.getOrNull() }

    // ---------------- "Prévia ao parar numa capa" ----------------
    private var peeking: Job? = null; private var small: TvPeek? = null
    private fun peek(t: Tile) { val v = t.video; if (small?.of == t.id) return; peekOff(); if (!TvSet.peek || v == null || v.isLive || Now.wanted) return
        peeking = a.lifecycleScope.launch { delay(2200); if (heroOf != t.id || a.top !== this@TvHome) return@launch; val p = TvPeek(a, t.id); small = p; addView(p, 1, LayoutParams(dp(1060), dp(596), Gravity.END or Gravity.TOP)); p.play(v.url!!.toID()) } }
    private fun peekOff() { peeking?.cancel(); small?.let { it.end(); removeView(it) }; small = null }

    // ---------------- menu ----------------
    private fun side() = a.push(TvSide(a, this))
    override fun key(k: Key, repeat: Int): Boolean { if (k == Key.MENU) { side(); return true }; return super.key(k, repeat) }
    override fun edge(k: Key): Boolean { if (k == Key.LEFT) { side(); return true }; return true }
    override fun enter(l: String) = if (l == "top") mode else mem[l] ?: 0
    override fun back(): Boolean { if (line != "top") { focus("top", mode); return true }; if (VPeople.all(a).size > 1) { a.push(TvWho(a)); return true }; return false }
    override fun shown() { tick(); beat(); if (asked[mode] != 0L && job?.isActive != true) { if (System.currentTimeMillis() - asked[mode] > 40 * 60_000L) load(mode) else refresh() } }
    override fun hidden() { peekOff() }
    override fun tick() { val t = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")); if (clock.text != t) clock.text = t }
    private var nowOf = ""
    override fun beat() { val on = Now.active && Now.wanted; now.visibility = if (on) VISIBLE else GONE; val k = Now.title.orEmpty(); if (on && k != nowOf) { nowOf = k; now.removeAllViews(); now.put(a.tIcon(if (Now.pod) "podcasts" else "music", 20f, RED, 2f), 20, 20, r = 10); now.put(a.dText(k, 17f, 800, lines = 1).apply { maxWidth = dp(340) }); now.put(a.dText("Menu > Tocando agora", 15f, 600, GREY, 1), l = 12) } }
    init { VUp.changed.observe(a) { up() }; MLib.changed.observe(a) { if (mode == 1 && a.top === this && job?.isActive != true) refresh() }; PLib.changed.observe(a) { if (mode == 2 && a.top === this && job?.isActive != true) refresh() } }
    private var told = ""
    private fun up() { val n = VUp.new ?: return; if (!TDemo.on && VUp.card && VUp.percent < 0 && told != n.name && a.top === this) { told = n.name; a.push(TvAsk(a, "sphere", "Vibe ${n.name} chegou", n.notes.firstOrNull() ?: "Tem versão nova do Vibe da TV", "Atualizar", { TvSet.update(a) }, "Depois") { VUp.later() }) } }
}

/** what the settings of the TV keep */
object TvSet {
    var peek get() = PreferenceHelper.getBoolean("vibe_tv_peek", false); set(v) = PreferenceHelper.putBoolean("vibe_tv_peek", v)
    var auto get() = PreferenceHelper.getBoolean("vibe_tv_auto", true); set(v) = PreferenceHelper.putBoolean("vibe_tv_auto", v)
    /** the most lines of the picture; 0 = the best that the TV shows */
    var lines get() = PreferenceHelper.getInt("vibe_tv_lines", 0); set(v) = PreferenceHelper.putInt("vibe_tv_lines", v)
    fun update(a: TvActivity) {
        if (!a.packageManager.canRequestPackageInstalls()) { a.push(TvAsk(a, "dlSimple", "Deixar o Vibe atualizar?", "A TV pede essa permissão uma vez. Na tela que vai abrir, liga o Vibe, volta e escolhe Atualizar de novo.", "Abrir a permissão", {
            runCatching { a.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + a.packageName))) }.onFailure { a.say("Abre os Ajustes da TV e procura \"Instalar apps desconhecidos\"") } }, "Agora não") {}); return }
        a.push(TvUpdate(a)); VUp.bring(a)
    }
}

class TvWait(c: android.content.Context) : View(c) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = dp(5).toFloat(); strokeCap = android.graphics.Paint.Cap.ROUND; color = RED }
    override fun onDraw(cv: android.graphics.Canvas) { val e = dp(6).toFloat(); val at = System.currentTimeMillis() % 1000 / 1000f * 360; cv.drawArc(e, e, width - e, height - e, at, 100f, false, p); if (isShown) postInvalidateOnAnimation() }
}

/** the menu at the left */
class TvSide(a: TvActivity, private val h: TvHome) : TvScreen(a) {
    override val over = true
    init {
        setBackgroundColor(0x80000000.toInt()); val box = a.col { background = shape(0xFF141416.toInt(), dp(32).toFloat(), dp(1), 0xFF2C2C30.toInt()); padDp(14, 18, 14, 18) }; put(box, 316, MATCH, Gravity.START, l = 20, t = 20, b = 20)
        val p = VPeople.all(a).firstOrNull { it.id == VPeople.current(a) }; val photo = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(25f); (p?.photo ?: "").let { if (it.isNotEmpty()) ImageHelper.loadImage(it, this) else setImageDrawable(android.graphics.drawable.LayerDrawable(arrayOf(oval(0xFF2C2C30.toInt()), TIconDrawable(a, "person", 26f, T.W, 1.9f)))) } }
        val n1 = a.dText(p?.name ?: "Entrar", 21f, 800, 0xFFD5D5DB.toInt(), 1); val n2 = a.dText("Trocar de perfil", 15f, 600, 0xA6D5D5DB.toInt(), 1)
        val me = a.row { padDp(14, 0, 14, 0); put(photo, 50, 50, r = 15); put(a.col { put(n1, MATCH); put(n2, MATCH) }, weight = 1f) }; box.put(me, MATCH, 72, b = 4)
        node("s0", me, { f -> me.background = if (f) shape(T.W, dp(19).toFloat()) else null; n1.setTextColor(if (f) T.K else 0xFFD5D5DB.toInt()); n2.setTextColor(if (f) 0xFF666666.toInt() else 0xA6D5D5DB.toInt()) }) { a.pop(this); a.push(TvWho(a)) }
        val l = mutableListOf<Triple<String, String, () -> Unit>>()
        if (Now.active) l += Triple(if (Now.pod) "podcasts" else "music", "Tocando agora") { a.player() }
        l += listOf(Triple("search", "Buscar") { a.push(TvSearch(a)) }, Triple("navHome", "Início") { h.go(h.mode) }, Triple("navSubs", if (h.mode == 2) "Seus programas" else if (h.mode == 1) "Seus artistas" else "Inscrições") { TvPages.follows(a, h.mode) },
            Triple("history", "Histórico") { TvPages.history(a, h.mode) }, Triple("playlists", "Suas playlists") { TvPages.lists(a, h.mode) }, Triple("clock", "Assistir mais tarde") { TvPages.later(a) }, Triple("moon", "Timer de dormir") { TvPages.sleep(a) }, Triple("gear", "Configurações") { a.push(TvConfig(a)) })
        l.forEachIndexed { i, (ic, t, f) -> val x = a.tIcon(ic, 26f, 0xFFD5D5DB.toInt(), 1.9f); val y = a.dText(t, 20f, 800, 0xFFD5D5DB.toInt(), 1); val b = a.row { padDp(19, 0, 19, 0); put(x, 26, 26, r = 17); put(y, weight = 1f) }; box.put(b, MATCH, if (l.size > 8) 57 else 60, b = 5)
            node("s${i + 1}", b, { v -> b.background = if (v) shape(T.W, dp(19).toFloat()) else null; val k = if (v) T.K else 0xFFD5D5DB.toInt(); y.setTextColor(k); x.setTIcon(ic, 26f, k, 1.9f) }) { a.pop(this); f() } }
        focus("s${l.indexOfFirst { it.second == "Início" } + 1}", 0); if (!T.reduceMotion(a)) { box.translationX = -dp(350).toFloat(); box.animate().translationX(0f).setDuration(260).setInterpolator(EASE).start() }
    }
    override fun key(k: Key, repeat: Int): Boolean { if (k == Key.MENU || k == Key.RIGHT) { a.pop(this); return true }; return super.key(k, repeat) }
    override fun edge(k: Key) = true
}

/** "Quem está assistindo?" */
class TvWho(a: TvActivity) : TvScreen(a) {
    init {
        background = android.graphics.drawable.LayerDrawable(arrayOf(shape(T.K, 0f), android.graphics.drawable.GradientDrawable().apply { gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT; colors = intArrayOf(0xFF4A0F0B.toInt(), 0); setGradientCenter(.5f, 1.1f); gradientRadius = dp(640).toFloat() }))
        clipChildren = false; val c = a.col { gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false; clipToPadding = false }; put(c, MATCH, WRAP, t = 104)
        c.put(ImageView(a).apply { setImageResource(R.drawable.vibe_sphere) }, 84, 84, b = 22); c.put(a.dText("Quem está assistindo?", 44f, 900, lines = 1, tracking = -.8f)); val r = a.row { gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; clipChildren = false }; c.put(r, MATCH, WRAP, t = 62)
        val people = VPeople.all(a); val now = VPeople.current(a)
        fun face(name: String, photo: String?, icon: String, first: Boolean, hold: (() -> Unit)?, act: () -> Unit) { val x = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(83f); setBackgroundColor(0xFF1C1C1F.toInt()) }; if (!photo.isNullOrEmpty()) ImageHelper.loadImage(photo, x) else { x.scaleType = ImageView.ScaleType.CENTER; x.setTIcon(icon, 70f, 0xFFB5B5BC.toInt(), 1.5f) }
            val ring = FrameLayout(a).apply { put(x, 166, 166, Gravity.CENTER) }; val n = a.dText(name, 22f, 800, 0xFFB5B5BC.toInt(), 1).apply { gravity = Gravity.CENTER }; val b = a.col { gravity = Gravity.CENTER_HORIZONTAL; put(ring, 176, 176, b = 18); put(n, 210) }; r.put(b, 210, l = if (first) 0 else 24)
            node("w", b, { f -> ring.background = if (f) oval(T.W) else null; n.setTextColor(if (f) T.W else 0xFFB5B5BC.toInt()); b.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(160).start() }, hold, act) }
        people.forEachIndexed { i, p -> face(p.name, p.photo, "person", i == 0, { a.panel(p.name, listOf(Opt("trash", "Tirar este perfil", "A conta sai desta TV") { out(p) })) }) { if (p.id == now) a.pop(this) else a.change(p.id) } }
        if (people.none { it.guest }) face("Convidado", null, "person", people.isEmpty(), null) { val id = VPeople.free(a); VPeople.save(a, VPeople.Person(id, "Convidado", "", true)); if (id == now) a.pop(this) else a.change(id) }
        if (people.size < 5) face("Entrar com a conta", null, "plus", false, null) { val id = VPeople.free(a); if (id == now) a.push(TvLogin(a)) else a.change(id) }
        focus("w", if (people.isEmpty()) 1 else people.indexOfFirst { it.id == now }.coerceAtLeast(0))
    }
    private fun out(p: VPeople.Person) { val now = VPeople.current(a); VPeople.drop(a, p.id); if (p.id == now) { TubioAccount.logout(); a.change(VPeople.all(a).firstOrNull()?.id ?: "") } else { a.applicationContext.let { java.io.File(it.applicationInfo.dataDir, "shared_prefs").listFiles()?.filter { f -> p.id.isNotEmpty() && f.name.endsWith(p.id + ".xml") }?.forEach { f -> f.delete() } }; a.pop(this); a.push(TvWho(a)) } }
    override fun edge(k: Key) = true
    /** without anybody chosen there is nowhere to go back to */
    override fun back(): Boolean { val l = VPeople.all(a); if (l.none { it.id == VPeople.current(a) } ) { a.moveTaskToBack(true); return true }; if (l.size > 1) { a.moveTaskToBack(true); return true }; return false }
}

/** the account enters with a code, read by the phone */
class TvLogin(a: TvActivity) : TvScreen(a) {
    private val box = a.row(); private var job: Job? = null
    init { setBackgroundColor(T.K); put(box, WRAP, WRAP, Gravity.CENTER); ask() }
    private fun ask() {
        job?.cancel(); box.removeAllViews(); lines.clear(); box.put(TvWait(a), 64, 64)
        job = a.lifecycleScope.launch {
            val c = tTry { TubioAccount.requestCode() }.getOrNull(); if (c == null) { wrong("Não consegui o código agora", "Confere a internet da TV."); return@launch }
            draw(c); val ok = tTry { TubioAccount.waitForLogin(c) }.getOrDefault(false); if (!ok) { wrong("O código venceu", "Pede outro e digita no celular."); return@launch }
            box.removeAllViews(); box.put(TvWait(a), 64, 64, r = 22); box.put(a.dText("Entrando na sua conta…", 28f, 900))
            tTry { TubioAccount.refreshProfile() }; val id = VPeople.current(a); VPeople.save(a, VPeople.Person(id, TubioAccount.name.ifEmpty { "Você" }, TubioAccount.avatar, false))
            TubioAccount.scope.launch { runCatching { TubioAccount.saveChannels(TubioAccount.subscribedChannels()) } }
            a.change(id)
        }
    }
    private fun draw(c: TubioAccount.DeviceCode) {
        box.removeAllViews(); val url = c.url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        runCatching { VParty.qr(c.url + "?user_code=" + c.userCode, dp(270)) }.getOrNull()?.let { q -> box.put(ImageView(a).apply { setImageBitmap(q); setBackgroundColor(T.W); round(28f) }, 280, 280, r = 60) }
        box.put(a.col { put(a.dText("Entrar com a conta", 44f, 900, lines = 1, tracking = -.8f)); put(a.dText("Aponta a câmera do celular pro código ao lado.\nOu abre $url no celular e digita:", 21f, 600, 0xFFCFCFD6.toInt(), lineHeight = 1.45f), 560, t = 14)
            put(a.dText(c.userCode, 62f, 900, lines = 1, tracking = 3f), t = 22); put(a.row { put(TvWait(a), 26, 26, r = 12); put(a.dText("Esperando você confirmar no celular", 18f, 700, GREY, 1)) }, t = 22)
            put(a.dText("A senha fica só com o Google. O Vibe nunca vê.", 17f, 600, GREY, 1), t = 14) }, WRAP)
    }
    private fun wrong(t: String, s: String) { box.removeAllViews(); val b = TvBtn(a, "loop", "Pedir outro código", 60, base = shape(0x2EFFFFFF, dp(99).toFloat()), iconSize = 23f); box.put(a.col { gravity = Gravity.CENTER_HORIZONTAL; put(a.dText(t, 34f, 900)); put(a.dText(s, 20f, 600, GREY), t = 10); put(b, WRAP, 60, t = 26) }); node("b", b) { ask() }; focus("b", 0) }
    override fun back(): Boolean { job?.cancel(); val l = VPeople.all(a); val now = VPeople.current(a); if (l.any { it.id == now }) return false; if (l.isEmpty()) { a.pop(this); if (a.top !is TvWho) a.push(TvWho(a)); return true }; a.change(l[0].id); return true }
    override fun gone() { job?.cancel() }
    override fun edge(k: Key) = true
}

/** a question over the screen, at the right, as the one of what came from the phone */
class TvAsk(a: TvActivity, icon: String, title: String, sub: String, yes: String, private val act: () -> Unit, no: String, art: String? = null, private val wait: Int = 0, private val not: () -> Unit) : TvScreen(a) {
    override val over = true; private var left = wait; private var job: Job? = null
    init {
        val y = TvBtn(a, null, yes, 56, size = 19f, base = shape(0x1FFFFFFF, dp(99).toFloat()), grow = 1f); val n = TvBtn(a, null, no, 56, size = 19f, base = shape(0x1FFFFFFF, dp(99).toFloat()), grow = 1f)
        put(a.col { background = shape(0xF71B1B1F.toInt(), dp(30).toFloat(), dp(1), 0x24FFFFFF); padDp(18, 18, 18, 18); elevation = dp(20).toFloat()
            put(a.row { if (art != null) put(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(15f); ImageHelper.loadImage(art, this) }, 142, 80, r = 17) else if (icon == "sphere") put(ImageView(a).apply { setImageResource(R.drawable.vibe_sphere) }, 64, 64, r = 17) else put(a.tIcon(icon, 34f, RED, 2f), 34, 34, l = 6, r = 20)
                put(a.col { put(a.dText(title, 20f, 900, lines = 2, lineHeight = 1.2f), MATCH); put(a.dText(sub, 16f, 600, 0xFFB5B5BC.toInt(), 5, 1.35f), MATCH, t = 5) }, weight = 1f) }, MATCH)
            put(a.row { put(y, h = 56, weight = 1f); put(n, h = 56, weight = 1f, l = 11) }, MATCH, t = 16) }, 480, WRAP, Gravity.END or Gravity.TOP, t = 116, r = 46)
        node("f", y) { a.pop(this); act() }; node("f", n) { a.pop(this); not() }; focus("f", 0)
        if (wait > 0) job = a.lifecycleScope.launch { while (left > 0) { y.text("$yes  $left"); delay(1000); left-- }; if (a.top === this@TvAsk) { a.pop(this@TvAsk); act() } }
    }
    override fun key(k: Key, repeat: Int): Boolean { if (wait > 0 && left < 60) { left = 999; job?.cancel(); (lines["f"]!![0].v as TvBtn).text((lines["f"]!![0].v as TvBtn).let { textOf }) }; return super.key(k, repeat) }
    private val textOf = yes
    override fun back(): Boolean { a.pop(this); not(); return true }
    override fun gone() { job?.cancel() }
    override fun edge(k: Key) = true
}
