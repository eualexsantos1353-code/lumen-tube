package com.github.libretube.music

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.fragments.DownloadsFragment
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** base of the tabs of Música and Podcast: the lists follow what is playing */
abstract class MScreen : TScreen() {
    protected val host get() = (activity as? MainActivity)?.music
    protected val cx get() = ctx
    protected var job: Job? = null
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        list?.tall = true
        super.onViewCreated(view, savedInstanceState)
        Now.changed.observe(viewLifecycleOwner) { markRows(list) }
        PLib.changed.observe(viewLifecycleOwner) { list?.eachEp { it.mark() } }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = onBack() })
    }
    protected open fun onBack() { host?.home() }
    protected fun open(c: MCard) { host?.open(c) }

    // views are kept while the screen lives, so nothing blinks when something else loads
    private val kept = HashMap<String, View>()
    @Suppress("UNCHECKED_CAST") protected fun <V : View> keep(k: String, make: () -> V): V = kept.getOrPut(k, make) as V
    override fun onDestroyView() { kept.clear(); shelves.clear(); super.onDestroyView() }
    private class Shelf(val view: View, val row: TRow<*>, var bind: (View, Int) -> Unit)
    private val shelves = HashMap<String, Shelf>()
    /** title + horizontal row; [key] is redrawn in place */
    protected fun <V : View> shelf(key: String, title: String, w: Int, n: Int, make: () -> V, more: (() -> Unit)? = null, top: Int = 26, bind: (V, Int) -> Unit): TItem {
        @Suppress("UNCHECKED_CAST") val b = bind as (View, Int) -> Unit
        val s = shelves.getOrPut(key) {
            var me: Shelf? = null
            val r = TRow(ctx, w, 14, make = make, pad = 18) { v, i -> me?.bind?.invoke(v, i) }
            Shelf(ctx.col { put(ctx.vSection(title, more != null, top) { more?.invoke() }, MATCH); put(r, MATCH) }, r, b).also { me = it }
        }
        s.bind = b; s.row.show(n); return TItem.Block(s.view)
    }
    protected fun head(t: String, more: (() -> Unit)? = null, top: Int = 26): TItem = TItem.Block(keep("h$t") { ctx.vSection(t, more != null, top) { more?.invoke() } })
    protected fun pad(v: View, t: Int = 0, b: Int = 0): View = FrameLayout(ctx).apply { put(v, MATCH, WRAP, l = 18, t = t, r = 18, b = b) }
    /** round button with the number of news */
    protected fun bell(): View = FrameLayout(ctx).apply { val label = "Avisos"; val act = { host?.page("notices"); Unit }; val n = TNotices.unread()
        clipChildren = false
        put(ctx.tIcon("vbell", 21f, stroke = 1.9f).apply { background = oval(T.VEIL) }, MATCH, MATCH)
        put(ctx.dText("", 11f, 900, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.RED, dp(99).toFloat()); minWidth = dp(20); padDp(5, 0, 5, 0); tag = "dot" }, WRAP, 20, Gravity.TOP or Gravity.END, t = -3, r = -3)
        contentDescription = label; tap { act() }; count(this, n)
    }
    protected fun count(b: View, n: Int) { b.findViewWithTag<TextView>("dot")?.apply { text = if (n > 9) "9+" else "$n"; visibility = if (n > 0) View.VISIBLE else View.GONE } }
}
fun markRows(l: ViewGroup?) { l ?: return; for (i in 0 until l.childCount) when (val v = l.getChildAt(i)) { is MTrackRow -> v.mark(); is VEpRow -> v.mark(); is ViewGroup -> markRows(v) } }

// ---------------------------------------------------------------- Início
class MusicHomeFragment : MScreen() {
    override val canRefresh = true
    private lateinit var top: View; private lateinit var bell: View; private lateinit var hero: FrameLayout; private lateinit var chips: TChips
    private val moods = listOf("Tudo" to "", "Positividade" to "Clima alegre", "Relax" to "Músicas para relaxar", "Festa" to "Festa", "Energia" to "Energia", "Foco" to "Foco", "Romance" to "Romance")
    private var mood = 0; private var moodJob: Job? = null
    override fun onResume() { super.onResume(); draw() }
    private var part: VMix.Moment? = null; private var soon: List<MApi.Soon> = emptyList()
    private var rec: List<Song> = emptyList(); private var mix: List<Song> = emptyList(); private var ex = MApi.Explore(); private var tops: List<Song> = emptyList()

    override fun onBack() { activity?.moveTaskToBack(true) }

    override fun build() {
        bell = bell()
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        top = ctx.vTop("O que você quer ouvir?", if (h in 5..11) "Bom dia" else if (h in 12..17) "Boa tarde" else "Boa noite", false, bell)
        host?.let { m -> ((top as LinearLayout).getChildAt(0)).holdForMenu(600) { m.switchMode() } }
        hero = FrameLayout(ctx)
        chips = TChips(ctx, round = true) { i -> pick(i) }.apply { set(moods.map { it.first }, emptyList(), mood) }
        MLib.changed.observe(viewLifecycleOwner) { draw() }
        TNotices.changed.observe(viewLifecycleOwner) { news() }
        VUp.changed.observe(viewLifecycleOwner) { draw() }
        PLib.changed.observe(viewLifecycleOwner) { news() }
        off = VOffPage(ctx, viewLifecycleOwner.lifecycleScope, 1) { draw() }
        load(false)
        com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { if (off.on != wasOff) load(false) }
    }
    private lateinit var off: VOffPage; private var wasOff = false
    override fun onRefresh() = load(true)

    private fun seeds() = ((if (TDemo.on && !TDemo.empty) MDemo.recent else MLib.recent) + MLib.saved.likes + MApi.account.recentRow?.second.orEmpty() + MApi.account.likes).distinctBy { it.id }
    private fun load(force: Boolean) {
        job?.cancel(); wasOff = off.on
        if (wasOff) { off.load(); refresh?.isRefreshing = false; draw(); return }
        // each part comes by itself; one that fails just isn't there
        job = viewLifecycleOwner.lifecycleScope.launch {
            launch { tTry { MApi.explore(force) }.getOrNull()?.let { ex = it; draw() } }
            launch { tTry { MApi.top(force) }.getOrNull()?.let { tops = it; draw() } }
            launch { tTry { VMix.moment(force) }.getOrNull()?.let { part = it; draw() } }
            launch { tTry { VSoon.load() }.getOrNull()?.let { soon = it; draw() } }
            tTry { MApi.loadAccount(force) }; draw()
            if (rec.isEmpty() || force) { val s = seeds(); val l = tTry { MApi.similar(s.take(12).shuffled()) }.getOrNull().orEmpty().filter { !VMix.resting(it.id) }
                if (mood == 0) rec = l.take(12); mix = if (l.isEmpty()) emptyList() else (l.drop(4) + s.take(8)).distinctBy { it.id }.shuffled(); draw() }
            refresh?.isRefreshing = false
        }
        draw()
    }
    private fun pick(i: Int) {
        mood = i; moodJob?.cancel()
        moodJob = viewLifecycleOwner.lifecycleScope.launch {
            val l = if (i == 0) tTry { MApi.similar(seeds().take(12)) }.getOrNull() else tTry { MApi.mood(moods[i].second).firstOrNull()?.let { MApi.playlist(it, 1).songs } }.getOrNull()
            if (l.isNullOrEmpty()) ctx.tToast("Não achei nada pra isso agora") else { rec = l.take(14); draw() }
        }
    }

    private fun news() = count(bell, TNotices.unread())

    private fun drawHero() {
        val from = mix.ifEmpty { tops }
        hero.removeAllViews(); hero.visibility = if (from.isEmpty()) View.GONE else View.VISIBLE
        if (from.isEmpty()) return
        val mine = mix.isNotEmpty(); val name = if (mine) "Seu Mix" else "Pra começar"
        hero.put(FrameLayout(ctx).apply {
            round(26f); setBackgroundColor(T.THUMB)
            put(android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; com.github.libretube.helpers.ImageHelper.loadImage(MLib.cover(from[0])?.replace("=w544-h544", "=w1080-h1080"), this) }, MATCH, MATCH)
            put(ctx.col { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0x66000000, 0)); padDp(18, 52, 86, 18)
                put(ctx.dText(name, 27f, 800, lines = 1, tracking = -.5f), MATCH)
                put(ctx.dText(if (mine) "Montado com o que você ouve" else "Das paradas do Brasil", 13f, 600, 0xFFEDEDED.toInt(), 1), MATCH, t = 3) }, MATCH, WRAP, Gravity.BOTTOM)
            put(ctx.tIcon("play", 26f, T.K).apply { background = oval(T.W); contentDescription = "Tocar $name agora"; tap { host?.play(from, 0, name) } }, 56, 56, Gravity.BOTTOM or Gravity.END, r = 16, b = 16)
            contentDescription = "Abrir $name"; tap { MusicPageFragment.ready = MPage(MCard("mix", "mix", name, if (mine) "Montado com o que você ouve" else "Das paradas do Brasil", from[0].art), from); open(MCard("mix", "mix", name, "", from[0].art)) }
        }, MATCH, 220, l = 18, t = 18, r = 18)
    }

    private var heroOf = ""
    private fun draw() {
        if (list == null) return
        if (off.on) { news(); list?.light(null); list?.show(listOf<TItem>(TItem.Block(top)) + off.home()); return }
        news(); (mix.ifEmpty { tops }).let { l -> val k = l.firstOrNull()?.id.orEmpty() + mix.size; if (k != heroOf || hero.childCount == 0) { heroOf = k; drawHero() } }
        val acc = MApi.account
        val out = mutableListOf<TItem>(TItem.Block(top)); VUp.card(requireActivity())?.let { out += TItem.Block(it) }; out += TItem.Block(hero)
        VGo.song(cx).let { g -> if (g.isNotEmpty()) out += shelf("go", "Continuar de onde parou", 264, g.size, { TWideCard(cx) }) { v, i -> v.bind(g[i]) } }
        val mine = if (TDemo.on && !TDemo.empty) MDemo.recent else MLib.recent
        val l = acc.recentRow?.second?.takeIf { it.isNotEmpty() && mine.size < 4 || TDemo.on && it.isNotEmpty() } ?: mine
        if (l.isNotEmpty()) { out += head("Recentes"); val x = l.take(4); x.forEachIndexed { i, s -> out += TItem.Track(s) { host?.play(l, i, "Recentes") } } }
        // the first days of the week tell how the last one was
        if (java.time.LocalDate.now().dayOfWeek.value <= 2) VWeek.last()?.let { w -> if (w.minutes >= 10) out += TItem.Block(keep("wk${w.minutes}") { pad(ctx.row { background = statsGrad(dp(24).toFloat()); padDp(18, 15, 16, 15)
            put(ctx.col { put(ctx.dText("Sua semana em música", 16.5f, 900, lines = 1), MATCH); put(ctx.dText("${VWeek.long(w.minutes)} ouvindo" + (w.artists.firstOrNull()?.let { ", mais ${it.first}" } ?: ""), 13f, 600, 0xFFFFE9E5.toInt(), 2), MATCH, t = 3) }, weight = 1f, r = 10); put(ctx.dIcon("chev", 20f, stroke = 2.4f), 20, 20); contentDescription = "Abrir o resumo da semana"; tap { VWeek.open = 1; host?.page("retro") } }, 24) }) }
        part?.let { m -> out += TItem.Block(keep("part${m.title}${m.songs.size}") { pad(ctx.row { background = shape(T.V1, dp(24).toFloat()); padDp(12, 12, 14, 12)
            put(FrameLayout(ctx).apply { m.songs.take(3).reversed().forEachIndexed { i, s -> put(MCover(ctx, 14f).apply { set(MLib.cover(s)); alpha = .55f + i * .225f }, 58, 58, l = (2 - i) * 13) } }, 86, 58, r = 14)
            put(ctx.col { put(ctx.tText(m.title, 17f, 900, lines = 1), MATCH); put(ctx.tText(m.said, 12.5f, 600, T.MUT, 2, 1.35f), MATCH, t = 3) }, weight = 1f, r = 10)
            put(ctx.tIcon("play", 20f, T.ONT).apply { background = oval(T.ON); contentDescription = "Tocar ${m.title}"; tap { host?.play(m.songs, 0, m.title) } }, 46, 46)
            contentDescription = "Abrir ${m.title}"; tap { MusicPageFragment.ready = MPage(MCard("mix", "mix", m.title, m.said, m.songs[0].art), m.songs); open(MCard("mix", "mix", m.title, m.said, m.songs[0].art)) } }, 24) }) }
        if (soon.isNotEmpty()) { out += head("Vem aí", { host?.page("soon") }); out += TItem.Block(keep("soon${soon.size}") { ctx.vList { soon.take(3).forEach { x -> vIt("disc", x.title, "${x.artist} · ${x.kind} · ${VSoon.day(x.day)}") { MusicSearchFragment.pending = x.artist; host?.tab(R.id.musicSearchFragment) } } } }) }
        if (rec.isNotEmpty()) {
            out += TItem.Block(chips); val r = rec
            out += shelf("rec", "Recomendados", 180, r.size, { VBig(cx) }) { v, i -> v.bind(r[i].title, r[i].artist, r[i].art) { host?.play(r, i, "Recomendados") }; v.setOnLongClickListener { MSheets.song(cx, r[i]); true } }
        }
        val e = ex
        if (e.albums.isNotEmpty()) { val x = e.albums.take(14); out += shelf("alb", "Álbuns e singles", 136, x.size, { VCard(cx) }) { v, i -> v.bind(x[i].title, x[i].sub, x[i].art) { open(x[i]) } } }
        if (tops.isNotEmpty()) { out += head("Top músicas", { host?.all("top") }); tops.take(5).forEachIndexed { i, s -> out += TItem.Track(s, i + 1) { host?.play(tops, i, "Top músicas") } } }
        if (out.size <= 2 || out.size == 3 && l.isEmpty() && e.albums.isEmpty() && tops.isEmpty() && rec.isEmpty()) out += TItem.Block(if (job?.isActive == true) keep("wait") { TSkeleton(ctx) } else keep("none") { ctx.emptyBlock("Nada carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { load(true) } })
        list?.show(out)
    }
}

// ---------------------------------------------------------------- Explorar
class MusicExploreFragment : MScreen() {
    override fun build() {
        list?.show(listOf(TItem.Block(ctx.vTop("Explorar", null, true).also { t -> host?.let { h -> t.getChildAt(0).holdForMenu(600) { h.switchMode() } } }),
            TItem.Block(ctx.vGrid(MOODS) { m -> open(MCard("mood:" + m.title, "mood", m.title, "Clima", null)) })))
    }
}

// ---------------------------------------------------------------- Pesquisar
class MusicSearchFragment : MScreen() {
    private val cats = listOf("Tudo", "Letra", "Músicas", "Artistas", "Vídeos", "Podcasts", "Álbuns", "Playlists")
    private var cat = "Tudo"; private var q = ""; private lateinit var more: VFind
    private var found: MFound? = null; private var failed = false; private var busy = false
    private lateinit var header: LinearLayout; private lateinit var field: MField; private lateinit var chips: TChips
    private var hot: List<Song> = emptyList(); private var words: List<MApi.ByWords> = emptyList()

    override fun build() {
        off = VOffPage(ctx, viewLifecycleOwner.lifecycleScope, -1) { draw() }; com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { if (off.on != wasOff) look(0) }
        more = VFind(ctx) { draw() }; field = MField(ctx, "Música, vídeo ou podcast") { if (it != q) { q = it; last = it; look(450) } }
        chips = TChips(ctx, round = true) { i -> val had = more.videos != null || more.shows != null; cat = cats[i]; if (cat in others && had) { list?.scrollToPosition(0); draw() } else look(0) }
        header = ctx.col { put(ctx.vTop("Pesquisar", null, true), MATCH); put(ctx.row { put(field, h = 52, weight = 1f); put(ctx.vRb("podcasts", "Que música é essa?") { (activity as? com.github.libretube.ui.base.BaseActivity)?.let { field.hideKeys(); VHear.sheet(it) } }, 52, 52, l = 10) }, MATCH, l = 18, t = 14, r = 18); put(chips, MATCH) }
        chips.set(cats, emptyList(), cats.indexOf(cat)); (pending ?: last).let { if (it.isNotEmpty()) field.input.setText(it) }
        pending?.let { field.input.setText(it); pending = null }
        PLib.changed.observe(viewLifecycleOwner) { if (q.length < 2) draw() }
        viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.explore() }.getOrNull()?.let { hot = it.hot.ifEmpty { tTry { MApi.top() }.getOrNull().orEmpty() }; if (q.length < 2) draw() } }
        if (MHost.focusSearch) { MHost.focusSearch = false; field.postDelayed({ if (list != null) field.showKeys() }, 350) }
        draw()
    }
    private lateinit var off: VOffPage; private var wasOff = false
    private fun look(ms: Long) {
        job?.cancel(); wasOff = off.on; if (wasOff) { draw(); return }
        if (q.length < 2) { found = null; more.clear(); busy = false; draw(); return }
        busy = true; failed = false; draw()
        job = viewLifecycleOwner.lifecycleScope.launch {
            delay(ms); if (cat == "Tudo" || cat in others) more.ask(this, q, song = false)
            if (cat == "Letra") { val r = if (q.length < 6) Result.success(emptyList()) else tTry { MApi.byWords(q) }; busy = false; failed = r.isFailure; found = null; words = r.getOrDefault(emptyList()); draw(); return@launch }
            if (cat in others) { busy = false; found = null; draw(); return@launch }
            val r = tTry { MApi.search(q, cat) }
            busy = false; failed = r.isFailure; found = r.getOrNull(); draw()
        }
    }
    private fun used() { PLib.searched(false, q); field.hideKeys() }
    private fun draw() {
        if (off.on) { chips.visibility = View.GONE; list?.show(listOf<TItem>(TItem.Block(header)) + off.search(q)); return }
        val out = mutableListOf<TItem>(TItem.Block(header)); val f = found; val whole = cat == "Tudo"
        chips.visibility = if (q.length < 2 && cat != "Letra") View.GONE else View.VISIBLE
        when {
            q.length < 2 && cat == "Letra" -> out += TItem.Block(pad(ctx.vEmpty("words", "Achar pela letra", "Escreve ali em cima um pedaço que você lembra, do jeito que é cantado. Umas quatro ou cinco palavras seguidas ajudam."), 16))
            q.length < 2 -> {
                out += TItem.Block(keep("bywords") { ctx.row { padDp(18, 12, 18, 0)
                    fun tile(icon: String, t: String, s: String, act: () -> Unit) = ctx.row { background = shape(T.V1, dp(20).toFloat()); padDp(13, 12, 10, 12); put(ctx.tIcon(icon, 21f, T.ACC, 2f), 21, 21, r = 10); put(ctx.col { put(ctx.tText(t, 14f, 800, lines = 1), MATCH); put(ctx.tText(s, 12f, 600, T.MUT, 1), MATCH, t = 1) }, weight = 1f); contentDescription = t; tap { act() } }
                    put(tile("words", "Achar pela letra", "Um pedaço dela") { cat = "Letra"; chips.select(cats.indexOf(cat)); draw(); field.showKeys() }, weight = 1f); put(tile("playlist", "Pedir playlist", "Fala ou escreve") { field.hideKeys(); host?.page("ask") }, weight = 1f, l = 10) } })
                val rec = PLib.searches(false)
                out += head("Buscas recentes")
                out += TItem.Block(if (rec.isEmpty()) keep("norec") { pad(ctx.vEmpty("clock", "Sem buscas recentes", "Quando você pesquisar, suas buscas aparecem aqui pra repetir com um toque.")) } else recents(ctx, rec, false) { field.input.setText(it) })
                val names = (MLib.recent + MLib.saved.likes).map { it.artist.substringBefore(",").trim() }.filter { it.isNotEmpty() }.distinct().take(6)
                if (names.isNotEmpty()) { out += head("Sugestões pra você"); out += TItem.Block(TFlow(ctx, 9).apply { padDp(18, 0, 18, 0); names.forEach { n -> addView(ctx.vChip(n, false) { field.input.setText(n) }) } }) }
                if (hot.isNotEmpty()) { out += head("Em alta"); hot.take(8).forEachIndexed { i, s -> out += TItem.Track(s) { host?.play(hot, i, "Em alta") } } }
            }
            cat in others -> { out += if (cat == "Vídeos") more.liveRows() + more.videoRows(true, null) else more.podRows(true, null)
                if (out.size == 1) out += TItem.Block(if (busy || more.busy) keep("wait") { TSkeleton(ctx) } else pad(ctx.vEmpty("search", "Nada com \"$q\"", if (more.failed > 0) "Uma das buscas não respondeu. Tenta de novo daqui a pouco." else "Confere se escreveu certo."), 16)) }
            busy -> out += TItem.Block(keep("wait") { TSkeleton(ctx) })
            cat == "Letra" && !failed -> { out += TItem.Block(ctx.tText("Escreve um pedaço que você lembra, do jeito que é cantado.", 13f, 600, T.MUT, lineHeight = 1.4f).apply { padDp(20, 6, 20, 8) })
                val (yes, may) = words.partition { it.line != null }; val all = words.map { it.song }
                fun rows(t: String, l: List<MApi.ByWords>) { if (l.isNotEmpty()) { out += head(t, top = 12); l.forEach { w -> out += TItem.Track(w.song, sub = w.song.artist + (w.line?.let { " · \"$it\"" } ?: "")) { used(); host?.play(listOf(w.song), 0, "Achada pela letra") } } } }
                rows("A letra confere", yes); rows(if (yes.isEmpty()) "Pode ser uma destas" else "Também pode ser", may)
                if (all.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("words", if (q.length < 6) "Escreve mais um pouco" else "Nada com esse pedaço", "Umas quatro ou cinco palavras seguidas ajudam."), 16)) }
            failed && (!whole || more.nothing) -> out += TItem.Block(ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { look(0) })
            (f == null || f.empty) && (!whole || more.nothing) -> out += TItem.Block(pad(ctx.vEmpty("search", "Nada com \"$q\"", "Confere se escreveu certo ou tenta só o nome do artista."), 16))
            else -> {
                if (f != null && f.songs.isNotEmpty()) { if (whole) out += head("Músicas"); f.songs.forEach { s -> out += TItem.Track(s) { used(); host?.play(listOf(s), 0, "Pesquisar") } } }
                fun cards(t: String, l: List<MCard>) { if (l.isNotEmpty()) { if (whole) out += head(t); l.forEach { c -> out += TItem.Lib(c.title, c.sub, c.art, c.kind == "artist") { used(); open(c) } } } }
                if (f != null) { cards("Artistas", f.artists); cards("Álbuns", f.albums); cards("Playlists", f.lists) }
                fun to(k: String): () -> Unit = { cat = k; chips.select(cats.indexOf(k)); draw(); list?.scrollToPosition(0) }
                if (whole) { out += more.liveRows(); out += more.videoRows(false, to("Vídeos")); out += more.podRows(false, to("Podcasts")) }
            }
        }
        list?.show(out)
    }
    companion object { var pending: String? = null; private var last = ""; private val others = listOf("Vídeos", "Podcasts")
        fun recents(c: android.content.Context, l: List<String>, pod: Boolean, pick: (String) -> Unit): View = c.col { padDp(18, 0, 10, 0)
            l.forEach { w -> put(c.row { put(c.row { padDp(0, 7, 0, 7); put(c.tIcon("clock", 19f, T.MUT), 28, 40, r = 12); put(c.tText(w, 14.5f, 700, lines = 1), weight = 1f); contentDescription = "Buscar $w de novo"; tap { pick(w) } }, weight = 1f)
                put(c.tIcon("close", 17f, T.MUT2).apply { contentDescription = "Apagar $w das buscas recentes"; tap { PLib.forget(pod, w) } }, 44, 44) }, MATCH) } }
    }
}

// ---------------------------------------------------------------- Biblioteca
class MusicLibraryFragment : MScreen() {
    override val canRefresh = true
    private lateinit var top: View; private var local: List<Song> = emptyList(); private var stats: LinearLayout? = null; private var rows: View? = null

    override fun build() {
        top = ctx.vTop("Biblioteca", null, true).also { t -> host?.let { h -> t.getChildAt(0).holdForMenu(600) { h.switchMode() } } }
        stats = ctx.col { background = statsGrad(dp(26).toFloat()); padDp(20, 20, 20, 18); contentDescription = "Abrir sua retrospectiva"; tap { host?.page("retro") } }
        rows = ctx.col { padDp(18, 10, 18, 0)
            put(ctx.vRow("dlSimple", "Downloads") { DownloadsFragment.filter = "Tudo"; host?.go(R.id.downloadsFragment) }, MATCH)
            put(ctx.vRow("folder", "Música local") { host?.page("local") }, MATCH); put(ctx.vRow("search", "Procurar no que é seu") { host?.page("mine") }, MATCH); put(ctx.vRow("disc", "Vem aí") { host?.page("soon") }, MATCH); put(ctx.vRow("playlist", "Pedir uma playlist") { host?.page("ask") }, MATCH); put(ctx.vRow("navDown", "Trazer do Spotify") { host?.page("spot") }, MATCH) }
        MLib.changed.observe(viewLifecycleOwner) { draw() }
        VStats.changed.observe(viewLifecycleOwner) { drawStats() }
        load(false)
    }
    override fun onResume() { super.onResume(); val c = ctx.applicationContext; viewLifecycleOwner.lifecycleScope.launch { local = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { VLocal.load(c) }; draw() } }
    override fun onRefresh() = load(true)
    private fun load(force: Boolean) {
        job?.cancel()
        // the first page shows at once; the complete lists of the account come after it
        job = viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.loadAccount(force) }; draw(); tTry { MApi.loadAccount(false, full = true) }; refresh?.isRefreshing = false; draw() }
        draw()
    }
    private fun drawStats() {
        val s = stats ?: return; s.removeAllViews(); val c = ctx; val soft = 0xFFFFE9E5.toInt()
        s.put(c.row { put(c.dText("SUA EXPERIÊNCIA DE ESCUTA", 10.5f, 800, 0xFFFFD9D4.toInt(), 1, tracking = 1f), weight = 1f); put(c.dIcon("wave", 26f, stroke = 2f).apply { background = oval(0x2EFFFFFF, dp(1), 0x59FFFFFF) }, 44, 44) }, MATCH)
        s.put(c.dText("%,d".format(VStats.minutes).replace(",", "."), 32f, 900, lines = 1, tracking = -.6f)); s.put(c.dText("MINUTOS OUVIDOS NO VIBE", 11f, 800, 0xFFFFD9D4.toInt(), 1, tracking = 1f), t = 4)
        val pct = VStats.weekPct
        s.put(FrameLayout(c).apply { background = shape(0x47FFFFFF, dp(99).toFloat()); clipToOutline = true; put(View(c).apply { setBackgroundColor(T.W); pivotX = 0f; scaleX = pct / 100f }, MATCH, MATCH) }, MATCH, 7, t = 16)
        s.put(c.row { put(c.dText("Semana de escuta · contra a sua melhor", 11.5f, 700, soft, 1), weight = 1f); put(c.dText("$pct%", 11.5f, 700, soft, 1)) }, MATCH, t = 7)
        s.put(c.row { gravity = Gravity.TOP
            put(c.col { put(c.dText("Você", 13f, 800)); put(c.dText("${VStats.data.plays} reproduções", 12f, 500, soft, 1), t = 2) }, weight = 1f)
            put(c.col { gravity = Gravity.END; put(c.dText("${VStats.thisWeek} min", 13f, 800)); put(c.dText("nesta semana", 12f, 500, soft, 1), t = 2) }) }, MATCH, t = 14)
        s.put(c.row { background = shape(0x33FFFFFF, dp(99).toFloat(), dp(1), 0x6BFFFFFF); padDp(14, 8, 12, 8); put(c.dText("Ver sua retrospectiva", 13f, 800, lines = 1)); put(c.dIcon("chev", 16f, stroke = 2.4f), 16, 16, l = 6) }, t = 14)
    }

    private fun draw() {
        if (list == null) return
        if (stats?.childCount == 0) drawStats()
        val a = MApi.account; val s = MLib.saved; val h = host
        val out = mutableListOf<TItem>(TItem.Block(top), TItem.Block(keep("stats") { pad(stats!!, 14) }), TItem.Block(rows!!))
        val dev = VLocal.albums(local)
        if (dev.isNotEmpty()) { val x = dev.take(12); out += shelf("dev", "No dispositivo", 136, x.size, { VCard(cx) }, { h?.all("device") }) { v, i -> v.bind(x[i].title, x[i].sub, x[i].art) { open(x[i]) } } }
        val lists = playlists(); val x = lists.take(12)
        out += shelf("lists", "Playlists", 136, x.size, { VCard(cx) }, { h?.all("lists") }) { v, i -> v.bind(x[i].title, x[i].sub, x[i].art) { open(x[i]) } }
        val al = (s.albums + a.albums).distinctBy { it.id }
        if (al.isNotEmpty()) { val y = al.take(12); out += shelf("albums", "Álbuns", 136, y.size, { VCard(cx) }, { h?.all("albums") }) { v, i -> v.bind(y[i].title, y[i].sub, y[i].art) { open(y[i]) } } }
        val ar = artists()
        if (ar.isNotEmpty()) { val y = ar.take(12); out += shelf("artists", "Artistas", 136, y.size, { VCard(cx, true) }, { h?.all("artists") }) { v, i -> v.bind(y[i].title, "", y[i].art) { open(y[i]) } } }
        val subs = VSubs.list
        if (subs.isNotEmpty()) { val y = subs.take(14); out += shelf("subs", "Inscrições", 136, y.size, { VCard(cx, true) }, { h?.all("subs") }) { v, i -> v.bind(y[i].title, "", y[i].art) { com.github.libretube.helpers.NavigationHelper.navigateChannel(cx, y[i].id) } } }
        else viewLifecycleOwner.lifecycleScope.launch { if (VSubs.load(cx)) draw() }
        list?.show(out)
    }
    companion object {
        /** "Músicas curtidas" always first, then the ones of this phone and of the account */
        fun playlists(): List<MCard> { val s = MLib.saved; val a = MApi.account; val n = (s.likes + a.likes).distinctBy { it.id }
            return listOf(MCard("likes", "likes", "Músicas curtidas", MSheets.count(n.size), n.firstOrNull()?.let { MLib.cover(it) })) + s.lists.filter { it.id != "fav" || it.songs.isNotEmpty() }.map { l -> MCard(l.id, "local", l.name, MSheets.count(l.songs.size) + " · neste celular", l.songs.firstOrNull()?.let { MLib.cover(it) }) } + a.lists }
        fun artists() = (MLib.saved.artists + MApi.account.artistRow?.second.orEmpty() + MApi.account.artists).distinctBy { it.id }
        fun listMenu(c: android.content.Context, l: MList, gone: () -> Unit = {}) = MSheets.options(c, l.name, listOfNotNull(
            Triple("edit", "Mudar o nome" to "") { MSheets.name(c, "Mudar o nome", l.name) { MLib.renameList(l.id, it) } },
            Triple("download", "Baixar tudo" to "Pra ouvir sem internet") { if (l.songs.isEmpty()) c.tToast("Essa playlist está vazia") else MLib.download(c, l.songs) },
            if (l.id == "fav") null else Triple("close", "Apagar playlist" to "As músicas baixadas continuam") { MSheets.ask(c, "Apagar ${l.name}?", "Ela sai deste celular. Isso não mexe na sua conta.", "Apagar") { MLib.deleteList(l.id); c.tToast("Playlist apagada"); gone() } }))
    }
}
/** channels of the account, as the Vídeo side already keeps them */
object VSubs {
    @Volatile var list: List<MCard> = emptyList(); private set
    private var asked = false
    suspend fun load(c: android.content.Context): Boolean {
        if (asked) return false; asked = true
        list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.github.libretube.db.DatabaseHolder.Database.localSubscriptionDao().getAll().map { MCard(it.channelId, "channel", it.name.orEmpty(), "", it.avatar) }.filter { it.title.isNotEmpty() }.sortedBy { it.title.lowercase() } }.getOrDefault(emptyList()) }
        return list.isNotEmpty()
    }
}

// ---------------------------------------------------------------- álbum, playlist, artista, mix, clima ("This is")
class MusicPageFragment : MScreen() {
    private lateinit var card: MCard; private lateinit var face: VFace; private var who: MProfile? = null; private var chips: TChips? = null; private var tab = 0; private lateinit var back: View; private lateinit var under: LinearLayout; private var page: MPage? = null
    private var error: String? = null; private var shown = 60
    private val artist get() = card.kind == "artist"
    private val phone get() = card.kind == "local" || card.kind == "likes" || card.kind == "device"

    override fun onCreate(s: Bundle?) { super.onCreate(s); card = Json.decodeFromString(requireArguments().getString("card")!!) }
    override fun onBack() { host?.pop() }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = super.onCreateView(inflater, container, savedInstanceState)
        if (artist) { list!!.bleed = true; who = MProfile(ctx).apply { chrome(root as FrameLayout, list!!, { onBack() }) { artistMenu() } } }
        return root
    }
    override fun onDestroyView() { who = null; chips = null; super.onDestroyView() }
    override fun build() {
        if (artist) chips = TChips(ctx) { i -> tab = i; draw() }
        face = VFace(ctx); under = ctx.col { padDp(18, 0, 18, 0) }
        back = ctx.row { clipChildren = false; minimumHeight = dp(58); put(ctx.vBack { onBack() }, weight = 1f); put(ctx.tIcon("dotsH", 22f).apply { background = oval(T.VEIL); contentDescription = "Mais opções"; tap { menu() } }, 42, 42, t = 8, r = 18) }
        MLib.changed.observe(viewLifecycleOwner) { if (phone) local(); draw() }
        if (card.kind == "mix" && card.id == "mix") page = page ?: ready
        if (phone) local() else if (page == null) load()
        draw()
    }

    private fun local() {
        val l = when (card.kind) { "likes" -> (MLib.saved.likes + MApi.account.likes).distinctBy { it.id }; "device" -> VLocal.load(ctx).filter { it.albumId == card.id }; else -> MLib.list(card.id)?.let { card = card.copy(title = it.name); it.songs }.orEmpty() }
        val t = l.sumOf { it.sec }
        page = MPage(card.copy(art = l.firstOrNull()?.let { MLib.cover(it) }), l, "", listOfNotNull("disc" to MSheets.count(l.size), if (t > 0) "clock" to MApi.long(t) else null))
    }
    private fun load() {
        error = null
        viewLifecycleOwner.lifecycleScope.launch {
            val r = tTry {
                when (card.kind) {
                    "mood" -> { val l = MApi.mood(card.title); val first = l.firstOrNull() ?: error("vazio"); val p = MApi.playlist(first)
                        MPage(card.copy(art = p.card.art, sub = first.title), p.songs, "", p.facts, rows = listOf("Mais listas deste clima" to l.drop(1).take(16))) }
                    "top" -> MApi.top().let { MPage(card.copy(art = it.firstOrNull()?.art), it) }
                    else -> MApi.open(card)
                }
            }
            page = r.getOrNull(); error = if (r.isFailure) "Confere a internet e tenta de novo." else null; draw()
        }
    }

    private fun drawUnder(songs: List<Song>, c: MCard) {
        under.removeAllViews(); if (songs.isEmpty()) return
        under.put(ctx.row {
            put(ctx.vRed("play", "Tocar tudo") { host?.play(songs, 0, c.title, ordered = c.kind == "album") }, h = 52, weight = 1f)
            put(ctx.vRound("vshuffle", "Tocar no aleatório") { host?.play(songs, 0, c.title, shuffled = true) }, 52, 52, l = 10)
            if (card.kind != "device") put(downloads(songs), 52, 52, l = 10)
        }, MATCH, t = 18)
        note(songs)?.let { under.put(ctx.tText(it, 12.5f, 700, T.MUT, 2).apply { gravity = Gravity.CENTER }, MATCH, t = 10) }
    }
    private fun note(songs: List<Song>): String? { val done = songs.count { MLib.downloaded(it.id) }; val asked = songs.count { it.id in MLib.downloads }
        return if (asked <= done) null else if (MLib.progress != null) "Baixando $done de $asked. Toca no X pra cancelar" else "$done de $asked baixadas. Toca na seta pra continuar" }
    /** whole album or playlist: arrow, X while it is coming, check when everything is here */
    private fun downloads(songs: List<Song>): View {
        val done = songs.count { MLib.downloaded(it.id) }; val asked = songs.count { it.id in MLib.downloads }; val run = MLib.progress != null && asked > done; val all = done == songs.size
        return ctx.vRound(if (run) "close" else if (all) "check" else "dlSimple", if (all) "Tudo baixado" else if (run) "Cancelar o download" else "Baixar tudo", all) {
            when { all -> MSheets.ask(ctx, "Remover os downloads?", "${MSheets.count(done)} saem deste celular.", "Remover") { MLib.remove(ctx, songs.map { it.id }) }
                run -> { MLib.remove(ctx, songs.filter { it.id in MLib.downloads && !MLib.downloaded(it.id) }.map { it.id }, quiet = true); ctx.tToast("Download cancelado. O que já baixou continua") }
                else -> MLib.download(ctx, songs) }
        }
    }

    // ---- the artist: the same drawing of a channel
    private fun drawArtist() {
        val l = list ?: return; val p = who ?: return; val pg = page; val c = pg?.card ?: card; val songs = pg?.songs.orEmpty()
        val month = pg?.facts?.firstOrNull { it.first == "bg" }?.second ?: pg?.facts?.firstOrNull()?.second.orEmpty()
        p.text(c.title, false, month, pg?.desc.orEmpty(), pg?.hero ?: c.art)
        val on = MLib.follows(c.id)
        p.left(if (on) "check" else "plus", if (on) "Seguindo" else "Seguir", on) { MLib.toggleFollow(ctx, c); if (MLib.follows(c.id)) { VNews.schedule(ctx, first = "m" + c.id); host?.askNotices() } }
        p.right("play", "Tocar") { if (songs.isEmpty()) ctx.tToast("Ainda não carregou") else host?.play(songs, 0, c.title) }
        val out = mutableListOf<TItem>(TItem.Block(p.head))
        if (pg == null) { out += TItem.Block(if (error != null) ctx.emptyBlock("Não carregou agora", error!!, "Tentar de novo") { load(); draw() } else keep("wait") { TSkeleton(ctx) }); l.show(out); return }
        val rows = pg.rows.map { (t, x) -> t to x.filter { it.kind == "album" } }.filter { it.second.isNotEmpty() }
        val albums = rows.flatMap { it.second }.distinctBy { it.id }
        val tabs = listOfNotNull("Músicas", if (albums.isNotEmpty()) "Álbuns" else null, if (pg.clips.isNotEmpty()) "Clipes" else null, if (pg.desc.isNotBlank()) "Sobre" else null)
        tab = tab.coerceIn(tabs.indices); chips?.let { it.set(tabs, emptyList(), tab); out += TItem.Block(it) }
        when (tabs[tab]) {
            "Álbuns" -> out += TItem.Block(ctx.vCovers(albums.map { it.copy(sub = if (it.sub.startsWith("Álbum") || it.sub.startsWith("Single") || it.sub.startsWith("EP")) it.sub.replace(" • ", " · ") else listOf("Álbum", it.sub).filter { x -> x.isNotEmpty() }.joinToString(" · ")) }) { open(it) })
            "Clipes" -> out += TItem.Block(ctx.col { padDp(20, 14, 20, 0); val x = pg.clips
                x.withIndex().chunked(2).forEach { two -> put(ctx.row { gravity = Gravity.TOP; two.forEachIndexed { k, (i, s) -> put(VClipCard(ctx).apply { bind(s) { host?.play(x, i, c.title, clip = true) } }, weight = 1f, l = if (k == 1) 14 else 0) }; if (two.size == 1) put(View(ctx), h = 1, weight = 1f, l = 14) }, MATCH, b = 18) } })
            "Sobre" -> out += TItem.Block(ctx.col { padDp(20, 14, 20, 0); put(ctx.tText(pg.desc, 15f, 500, T.SOFT, lineHeight = 1.6f), MATCH) })
            else -> {
                songs.take(5).forEachIndexed { i, s -> out += TItem.Track(s, i + 1, more = { MSheets.song(ctx, s) }) { host?.play(songs, i, c.title) } }
                if (songs.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("music", "Nada por aqui", "O YouTube não devolveu músicas aqui."), 16))
                pg.moreSongs?.let { m -> if (songs.isNotEmpty()) out += TItem.Block(FrameLayout(ctx).apply { put(ctx.vChip("Ver todas as músicas", false) { open(MCard(m, "playlist", "Músicas de ${c.title}", "", c.art)) }, WRAP, WRAP, Gravity.CENTER_HORIZONTAL, t = 12) }) }
                pg.rows.filter { r -> r.second.any { it.kind != "artist" } }.take(4).forEach { (t, x) -> out += shelf("a$t", t, 136, x.size, { VCard(cx) }) { v, i -> v.bind(x[i].title, x[i].sub, x[i].art) { open(x[i]) } } }
                pg.rows.firstOrNull { r -> r.second.all { it.kind == "artist" } }?.let { (t, x) -> out += shelf("a$t", t, 136, x.size, { VCard(cx, true) }) { v, i -> v.bind(x[i].title, "", x[i].art) { open(x[i]) } } }
            }
        }
        l.show(out)
    }
    private fun artistMenu() {
        val c = page?.card ?: card; val songs = page?.songs.orEmpty()
        MSheets.options(ctx, c.title, listOf(
            Triple("vshuffle", "Tocar no aleatório" to "") { if (songs.isEmpty()) ctx.tToast("Ainda não carregou") else host?.play(songs, 0, c.title, shuffled = true) },
            Triple("dlSimple", "Baixar as mais tocadas" to "") { if (songs.isEmpty()) ctx.tToast("Ainda não carregou") else MLib.download(ctx, songs) },
            Triple("vbell", "Avisar de lançamento novo" to if (V.noticeMusic && MLib.follows(c.id)) "Ligado" else "Vale pra todos os artistas que você segue") {
                if (V.noticeMusic && MLib.follows(c.id)) { V.noticeMusic = false; ctx.tToast("Avisos de lançamento desligados") }
                else { V.noticeMusic = true; if (!MLib.follows(c.id)) { MLib.toggleFollow(ctx, c); VNews.schedule(ctx, first = "m" + c.id) }; host?.askNotices(); ctx.tToast("Aviso quando sair álbum ou single novo"); draw() } },
            Triple("share", "Compartilhar" to "") { MSheets.share(ctx, c.title, "https://music.youtube.com/channel/${c.id}") }))
    }

    private fun draw() {
        if (artist) { drawArtist(); return }
        val l = list ?: return; val pg = page; val c = pg?.card ?: card; val songs = pg?.songs.orEmpty(); val album = card.kind == "album" || card.kind == "device"
        val facts = pg?.facts.orEmpty().joinToString(" • ") { it.second }
        face.bind(c.title, listOf(if (album) (pg?.artist?.first ?: c.sub) else if (card.kind == "mix" || card.kind == "top") c.sub else "", facts).filter { it.isNotEmpty() }.joinToString(" • "), c.art)
        drawUnder(songs, c)
        val out = mutableListOf<TItem>(TItem.Block(back), TItem.Block(face.view), TItem.Block(under))
        if (pg == null) { out += TItem.Block(if (error != null) ctx.emptyBlock("Não carregou agora", error!!, "Tentar de novo") { load(); draw() } else keep("wait") { TSkeleton(ctx) }); l.show(out); return }
        if (songs.isNotEmpty()) out += TItem.Block(keep("gap") { View(ctx).apply { minimumHeight = dp(12) } })
        songs.take(shown).forEachIndexed { i, s -> out += TItem.Track(s, if (album || card.kind == "top") i + 1 else 0, cover = !album, more = { MSheets.song(ctx, s, if (card.kind == "local") MLib.list(card.id) else null) }) { host?.play(songs, i, c.title, ordered = c.kind == "album") } }
        if (songs.size > shown) out += TItem.Block(FrameLayout(ctx).apply { put(ctx.vChip("Ver mais · ${songs.size - shown}", false) { shown += 100; draw() }, WRAP, WRAP, Gravity.CENTER_HORIZONTAL, t = 12) })
        if (songs.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("music", if (phone) "Nada por aqui ainda" else "Nada por aqui", when (card.kind) { "likes" -> "Toca no coração de uma música e ela aparece aqui."; "local" -> "No menu de uma música, toca em Adicionar à playlist."; else -> "O YouTube não devolveu músicas aqui." }), 16))
        pg.rows.take(6).forEach { (t, x) -> if (x.isNotEmpty()) out += shelf("r$t", t, 136, x.size, { VCard(cx, x[0].kind == "artist") }) { v, i -> v.bind(x[i].title, if (x[i].kind == "artist") "" else x[i].sub, x[i].art) { open(x[i]) } } }
        if (pg.desc.isNotBlank()) out += TItem.Block(keep("desc") { pad(ctx.vText("Sobre", pg.desc), 26) })
        l.show(out)
    }

    private fun menu() {
        val c = page?.card ?: card; val songs = page?.songs.orEmpty()
        if (card.kind == "local") { MLib.list(card.id)?.let { MusicLibraryFragment.listMenu(ctx, it) { onBack() } }; return }
        val r = mutableListOf<Triple<String, Pair<String, String>, () -> Unit>>()
        if (card.kind == "album") r += Triple(if (MLib.hasAlbum(c.id)) "check" else "library", (if (MLib.hasAlbum(c.id)) "Tirar da Biblioteca" else "Salvar na Biblioteca") to "Só neste celular") { MLib.toggleAlbum(ctx, c) }
        if (songs.isNotEmpty()) r += Triple("playlists", "Copiar pra uma playlist minha" to "Cria uma neste celular com essas músicas") { val l = MLib.createList(c.title); songs.forEach { MLib.toggleIn(l.id, it) }; ctx.tToast("Playlist criada: ${c.title}") }
        page?.artist?.takeIf { it.second != null }?.let { a -> r += Triple("person", "Ir pro artista" to a.first) { open(MCard(a.second!!, "artist", a.first)) } }
        val url = when { c.id.startsWith("VL") -> "playlist?list=${c.id.drop(2)}"; c.id.startsWith("MPRE") -> "browse/${c.id}"; else -> null }
        if (url != null) r += Triple("share", "Compartilhar" to "Mandar pra alguém") { MSheets.share(ctx, c.title, "https://music.youtube.com/$url") }
        if (r.isEmpty()) ctx.tToast("Sem opções aqui") else MSheets.options(ctx, c.title, r)
    }
    companion object { fun args(c: MCard) = bundleOf("card" to Json.encodeToString(c)); /** the mix of Início, already in hand */ var ready: MPage? = null }
}
