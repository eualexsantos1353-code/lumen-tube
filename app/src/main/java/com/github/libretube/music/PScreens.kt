package com.github.libretube.music

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.ui.activities.SettingsActivity
import com.github.libretube.ui.fragments.DownloadsFragment
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// ---------------------------------------------------------------- Podcast: Início
class PodHomeFragment : MScreen() {
    override val canRefresh = true
    private lateinit var top: LinearLayout; private lateinit var bell: View
    private var fresh: List<Episode> = emptyList(); private var hot: List<Show> = emptyList(); private var cat = 0; private var failed = false; private var busy = false; private var catJob: Job? = null; private var of = ""; private var auto: List<Episode> = emptyList()
    override fun onBack() { activity?.moveTaskToBack(true) }
    override fun build() {
        bell = bell()
        top = ctx.row { clipChildren = false; clipToPadding = false; padDp(18, 14, 18, 8)
            put(ctx.row { put(android.widget.ImageView(ctx).apply { setImageResource(R.drawable.vibe_sphere) }, 42, 42, l = -6, r = 5); put(ctx.tText("Vibe", 26f, 900, lines = 1, tracking = -.7f)); host?.let { m -> holdForMenu(600) { m.switchMode() } } }, weight = 1f)
            put(bell, 44, 44); put(ctx.vRb("search", "Buscar") { host?.tab(R.id.podSearchFragment) }, 44, 44, l = 9) }
        PLib.changed.observe(viewLifecycleOwner) { val k = PLib.follows.joinToString { it.id }; if (k != of) follows(false); draw() }
        TNotices.changed.observe(viewLifecycleOwner) { count(bell, TNotices.unread()) }
        VUp.changed.observe(viewLifecycleOwner) { draw() }
        off = VOffPage(ctx, viewLifecycleOwner.lifecycleScope, 2) { draw() }
        load(false)
        com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { if (off.on != wasOff) load(false) }
    }
    private lateinit var off: VOffPage; private var wasOff = false
    override fun onRefresh() = load(true)
    private fun load(force: Boolean) { wasOff = off.on; if (wasOff) { off.load(); refresh?.isRefreshing = false } else { follows(force); trend() }; draw() }
    private fun follows(force: Boolean) {
        of = PLib.follows.joinToString { it.id }; job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch { val l = PLib.follows; fresh = tTry { if (force) l.take(20).forEach { runCatching { PApi.page(it, true) } }; PApi.latest(l.take(20)) }.getOrDefault(emptyList()).sortedByDescending { it.date }; refresh?.isRefreshing = false; draw(); auto = tTry { VAuto.build() }.getOrDefault(emptyList()); draw() }
    }
    private fun trend() {
        catJob?.cancel(); busy = true; failed = false
        catJob = viewLifecycleOwner.lifecycleScope.launch { val r = tTry { PApi.top(PApi.cats.getOrNull(cat - 1)?.second) }; busy = false; failed = r.isFailure || r.getOrNull().isNullOrEmpty(); hot = r.getOrDefault(emptyList()).take(10); draw() }
    }
    private fun going(h: PHeard, next: Episode?): View = FrameLayout(ctx).apply {
        val sec = h.ep.sec.coerceAtLeast(1); val left = (sec - (h.ms / 1000).toInt()).coerceAtLeast(60); val go = { Pod.play(h.ep, "Continuar ouvindo"); host?.openPlayer(); Unit }
        put(ctx.col { background = shape(T.V1, dp(28).toFloat()); padDp(18, 18, 18, 18)
            put(ctx.row {
                put(MCover(ctx, 22f).apply { set(h.ep.art ?: h.ep.showArt); contentDescription = "Abrir ${h.ep.showTitle}"; tap { if (h.ep.showId.isNotEmpty()) host?.openShow(PLib.follow(h.ep.showId) ?: Show(h.ep.showId, h.ep.showTitle, "", h.ep.showArt ?: h.ep.art, own = h.ep.yt)) } }, 112, 112, r = 15)
                put(ctx.col { put(ctx.tText("Continuar ouvindo", 12.5f, 600, T.MUT, 1), MATCH); put(ctx.tText(h.ep.title, 20f, 900, lines = 3, lineHeight = 1.25f), MATCH, t = 4) }, weight = 1f) }, MATCH)
            put(VWave(ctx, h.ms / (sec * 1000f)), MATCH, 46, t = 14)
            put(ctx.row {
                put(ctx.row { gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat()); padDp(16, 0, 18, 0); put(ctx.tIcon("play", 22f, T.ONT), 22, 22, r = 9); put(ctx.tText("Faltam " + TFmt.mins(left.toLong()), 15.5f, 900, T.ONT, 1)); contentDescription = "Continuar ${h.ep.title}"; tap { go() } }, WRAP, 56)
                if (next != null) put(ctx.row { put(MCover(ctx, 12f).apply { set(next.art ?: next.showArt) }, 44, 44, r = 9); put(ctx.col { put(ctx.tText("Depois:", 12.5f, 800, lines = 1), MATCH); put(ctx.tText(next.showTitle, 12.5f, 800, T.MUT, 1), MATCH, t = 2) }, weight = 1f); contentDescription = "Depois: ${next.title}"; tap { Pod.play(next, "Continuar ouvindo"); host?.openPlayer() } }, weight = 1f, l = 10) }, MATCH, t = 10)
        }, MATCH, WRAP, l = 18, t = 6, r = 18)
    }
    private fun day(ms: Long): Int { val d = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate(); return java.time.temporal.ChronoUnit.DAYS.between(d, java.time.LocalDate.now()).toInt() }
    private fun title(t: String, small: String? = null, act: (() -> Unit)? = null) = TItem.Block(keep("t$t") { ctx.vH(t, small, act = act) })
    private fun draw() {
        if (list == null) return
        count(bell, TNotices.unread())
        if (off.on) { list?.light(null); list?.show(listOf<TItem>(TItem.Block(top)) + off.home()); return }
        val out = mutableListOf<TItem>(TItem.Block(top)); val go = PLib.going.firstOrNull()
        val next = (PLib.queue + PLib.going.map { it.ep } + fresh.filter { PLib.at(it.id)?.done != true }).firstOrNull { it.id != go?.ep?.id }
        list?.light(go?.let { it.ep.art ?: it.ep.showArt } ?: PLib.follows.firstOrNull()?.art ?: hot.firstOrNull()?.art)
        VUp.card(requireActivity())?.let { out += TItem.Block(it) }
        if (go != null) out += TItem.Block(going(go, next))
        VMarathon.all.filter { r -> r.eps.firstOrNull()?.id != go?.ep?.id }.take(2).forEach { r -> val n = r.eps.firstOrNull() ?: return@forEach; out += TItem.Block(pad(ctx.row { background = shape(T.V1, dp(24).toFloat()); padDp(12, 12, 14, 12)
            put(MCover(ctx, 14f).apply { set(r.show.art) }, 56, 56, r = 13); put(ctx.col { put(ctx.tText("Maratona · ${r.done + 1} de ${r.total}", 12.5f, 700, T.ACC, 1), MATCH); put(ctx.tText(n.title, 15.5f, 800, lines = 2, lineHeight = 1.25f), MATCH, t = 2) }, weight = 1f, r = 10)
            put(ctx.tIcon("play", 20f, T.ONT).apply { background = oval(T.ON); contentDescription = "Continuar a maratona de ${r.show.title}"; tap { VMarathon.resume(ctx, r) } }, 46, 46); contentDescription = "Abrir ${r.show.title}"; tap { host?.openShow(r.show) } }, 12)) }
        if (auto.isNotEmpty()) out += TItem.Block(pad(ctx.row { background = shape(T.V1, dp(24).toFloat()); padDp(12, 12, 14, 12)
            put(FrameLayout(ctx).apply { auto.distinctBy { it.showId }.take(3).reversed().let { x -> x.forEachIndexed { i, e -> put(MCover(ctx, 14f).apply { set(e.showArt ?: e.art) }, 56, 56, l = (x.size - 1 - i) * 13) } } }, 84, 56, r = 13)
            put(ctx.col { put(ctx.tText("Sua playlist", 16.5f, 900, lines = 1), MATCH); val m = auto.sumOf { it.sec } / 60; put(ctx.tText("${auto.size} episódios" + (if (m > 0) " · " + MApi.long(m * 60) else "") + ", ${VAuto.rule()}", 12.5f, 600, T.MUT, 2, 1.35f), MATCH, t = 3) }, weight = 1f, r = 10)
            put(ctx.tIcon("play", 20f, T.ONT).apply { background = oval(T.ON); contentDescription = "Tocar sua playlist"; tap { VAuto.play(ctx, auto) } }, 46, 46); contentDescription = "Abrir sua playlist"; tap { host?.page("mix") } }, 12))
        val f = PLib.follows; val today = fresh.filter { day(it.date) == 0 }
        out += title("Seus programas", if (f.isEmpty()) null else "Ver todos") { host?.tab(R.id.podLibraryFragment) }
        if (f.isEmpty()) out += TItem.Block(keep("nofol") { pad(ctx.vEmpty("podcasts", "Nenhum programa ainda", "Segue um programa e os episódios novos dele aparecem aqui.")) })
        else out += TItem.Block(keep("shows") { TRow(ctx, 136, 12, make = { VPod(cx) }, pad = 18) { v: VPod, i -> PLib.follows.getOrNull(i)?.let { s -> v.bind(s, fresh.any { it.showId == s.id && day(it.date) == 0 && PLib.at(it.id) == null }) { host?.openShow(s) } } } }.apply { show(f.size) })
        val seen = go?.ep?.id
        fun box(t: String, l: List<Episode>) { if (l.isNotEmpty()) { out += title(t); out += TItem.Block(ctx.col { padDp(18, 0, 18, 0); l.forEach { put(VEpBox(ctx).apply { bind(it, t) }, MATCH, b = 10) } }) } }
        box("Hoje", today.filter { it.id != seen }); box("Ontem", fresh.filter { day(it.date) == 1 && it.id != seen })
        if (today.isEmpty() && fresh.none { day(it.date) == 1 }) box("Últimos episódios", fresh.filter { it.id != seen }.take(4))
        out += title("Em alta", "no Brasil")
        out += TItem.Block(keep("c$cat") { ctx.vChips(listOf("Tudo") + PApi.cats.map { it.first }, cat) { i -> if (i != cat) { cat = i; hot = emptyList(); trend(); draw() } } })
        when { hot.isNotEmpty() -> out += TItem.Block(keep("rank") { TRow(ctx, 196, 8, make = { VRank(cx) }, pad = 18) { v: VRank, i -> hot.getOrNull(i)?.let { s -> v.bind(i + 1, s) { host?.openShow(s) } } }.apply { padDp(18, 14, 4, 8) } }.apply { show(hot.size) }); busy -> out += TItem.Block(keep("w2") { TSkeleton(ctx) })
            failed -> out += TItem.Block(keep("f") { ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { trend(); draw() } }) }
        list?.show(out)
    }
}

// ---------------------------------------------------------------- Podcast: Explorar
class PodExploreFragment : MScreen() {
    override fun build() {
        list?.show(listOf(TItem.Block(ctx.vTop("Explorar", null, true).also { t -> host?.let { h -> t.getChildAt(0).holdForMenu(600) { h.switchMode() } } }),
            TItem.Block(ctx.vGrid(POD_TINTS) { m -> host?.page("cat:" + m.title) })))
    }
}

// ---------------------------------------------------------------- Podcast: Pesquisar
class PodSearchFragment : MScreen() {
    private var q = ""; private var shows: List<Show> = emptyList(); private var eps: List<Episode> = emptyList(); private var busy = false; private var failed = false; private var hot: List<Episode> = emptyList()
    private lateinit var header: View; private lateinit var field: MField; private lateinit var more: VFind; private lateinit var chips: TChips; private var kind = 0; private val kinds = listOf("Tudo", "Podcasts", "Músicas", "Vídeos")
    override fun build() {
        off = VOffPage(ctx, viewLifecycleOwner.lifecycleScope, -1) { draw() }; com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { if (off.on != wasOff) look(0) }
        more = VFind(ctx) { draw() }; field = MField(ctx, "Podcast, música ou vídeo") { if (it != q) { q = it; last = it; look(500) } }
        chips = TChips(ctx, round = true) { i -> kind = i; draw() }.apply { set(kinds, emptyList(), kind) }
        header = ctx.col { put(ctx.vTop("Pesquisar", null, true), MATCH); put(field, MATCH, 52, l = 18, t = 14, r = 18); put(chips, MATCH) }
        if (last.isNotEmpty()) field.input.setText(last)
        PLib.changed.observe(viewLifecycleOwner) { if (q.length < 2) draw() }
        viewLifecycleOwner.lifecycleScope.launch { hot = tTry { PApi.trending() }.getOrDefault(emptyList()); if (q.length < 2) draw() }
        draw()
    }
    private lateinit var off: VOffPage; private var wasOff = false
    private fun look(ms: Long) {
        wasOff = off.on; if (wasOff) { job?.cancel(); draw(); return }
        job?.cancel(); if (q.length < 2) { more.clear(); busy = false; draw(); return }
        busy = true; failed = false; draw()
        job = viewLifecycleOwner.lifecycleScope.launch { delay(ms); more.ask(this, q, pod = false)
            val a = async { tTry { PApi.search(q) } }; val b = async { tTry { PApi.searchEpisodes(q) } }
            val x = a.await(); val y = b.await(); shows = x.getOrDefault(emptyList()); eps = y.getOrDefault(emptyList()); failed = x.isFailure && y.isFailure; busy = false; draw() }
    }
    private fun draw() {
        if (off.on) { chips.visibility = View.GONE; list?.show(listOf<TItem>(TItem.Block(header)) + off.search(q)); return }
        val out = mutableListOf<TItem>(TItem.Block(header)); chips.visibility = if (q.length < 2) View.GONE else View.VISIBLE
        fun to(k: Int): () -> Unit = { kind = k; chips.select(k); draw(); list?.scrollToPosition(0) }
        when {
            q.length < 2 -> {
                val r = PLib.searches(true)
                if (r.isNotEmpty()) { out += head("Buscas recentes"); out += TItem.Block(MusicSearchFragment.recents(ctx, r, true) { field.input.setText(it) }) }
                out += head("Categorias"); out += TItem.Block(keep("cats") { TFlow(ctx, 9).apply { padDp(18, 0, 18, 0); PApi.cats.forEach { (n, _) -> addView(ctx.vChip(n, false) { host?.page("cat:$n") }) } } })
                if (hot.isNotEmpty()) { out += head("Em alta"); hot.take(5).forEach { out += TItem.Ep(it, "Em alta") } }
            }
            kind > 1 -> { out += if (kind == 2) more.musicRows(true, null) else more.liveRows() + more.videoRows(true, null); if (out.size == 1) out += TItem.Block(if (busy || more.busy) keep("w") { TSkeleton(ctx) } else pad(ctx.vEmpty("search", "Nada com \"$q\"", "Confere se escreveu certo."), 16)) }
            busy -> out += TItem.Block(keep("w") { TSkeleton(ctx) })
            failed && (kind == 1 || more.nothing) -> out += TItem.Block(ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { look(0) })
            shows.isEmpty() && eps.isEmpty() && (kind == 1 || more.nothing) -> out += TItem.Block(pad(ctx.vEmpty("search", "Nada com \"$q\"", "Tenta o nome do programa ou de quem apresenta."), 16))
            else -> {
                val s = shows; if (s.isNotEmpty()) out += shelf("shows", "Podcasts", 136, s.size, { VCard(cx) }) { v, i -> v.bind(s[i].title, s[i].author, s[i].art) { PLib.searched(true, q); field.hideKeys(); host?.openShow(s[i]) } }
                if (eps.isNotEmpty()) { out += head("Episódios"); eps.take(if (kind == 0) 6 else 25).forEach { out += TItem.Ep(it, "Pesquisar") } }
                if (kind == 0) { out += more.musicRows(false, to(2)); out += more.liveRows(); out += more.videoRows(false, to(3)) }
            }
        }
        list?.show(out)
    }
    private companion object { var last = "" }
}

// ---------------------------------------------------------------- Podcast: Biblioteca
class PodLibraryFragment : MScreen() {
    private lateinit var top: View; private lateinit var rows: View
    override fun build() {
        top = ctx.vTop("Biblioteca", null, true).also { t -> host?.let { h -> t.getChildAt(0).holdForMenu(600) { h.switchMode() } } }
        rows = ctx.col { padDp(18, 10, 18, 0); put(ctx.vRow("dlSimple", "Downloads") { DownloadsFragment.filter = "Tudo"; host?.go(R.id.downloadsFragment) }, MATCH); put(ctx.vRow("bookmark", "Seus momentos") { host?.page("moments") }, MATCH); put(ctx.vRow("playlist", "Sua playlist") { host?.page("mix") }, MATCH) }
        PLib.changed.observe(viewLifecycleOwner) { draw() }
        job = viewLifecycleOwner.lifecycleScope.launch { tTry { PApi.account() }; draw() }
        draw()
    }
    private fun draw() {
        if (list == null) return
        val out = mutableListOf<TItem>(TItem.Block(top), TItem.Block(rows))
        val f = PLib.follows; val own = PApi.own
        fun none(k: String, i: String, t: String, s: String) { out += TItem.Block(keep(k) { pad(ctx.vEmpty(i, t, s)) }) }
        if (f.isNotEmpty() || own.isEmpty()) { if (f.isEmpty()) { out += head("Seus podcasts"); none("n1", "podcasts", "Nenhum podcast ainda", "Procura um programa e toca em Seguir.") } else out += shelf("f", "Seus podcasts", 136, f.size, { VCard(cx) }) { v, i -> v.bind(f[i].title, f[i].author, f[i].art) { host?.openShow(f[i]) } } }
        if (own.isNotEmpty()) out += shelf("own", "Na sua conta", 136, own.size, { VCard(cx) }) { v, i -> v.bind(own[i].title, own[i].author, own[i].art) { host?.openShow(own[i]) } }
        out += head("Baixados"); val d = PLib.downloads.values.toList().reversed()
        if (d.isEmpty()) none("n2", "dlSimple", "Nada baixado", "Baixa um episódio e ouve sem internet.") else d.take(5).forEach { out += TItem.Ep(it.ep, "Baixados") }
        out += head("Fila"); val q = PLib.queue
        if (q.isEmpty()) none("n3", "list", "Fila vazia", "Adicione episódios à fila pra continuarem depois do que está tocando.") else q.forEach { out += TItem.Ep(it, "Fila") }
        out += head("Histórico de episódios"); val h = PLib.heard
        if (h.isEmpty()) none("n4", "clock", "Nenhum episódio ouvido", "O que você ouvir aparece aqui.") else h.take(20).forEach { out += TItem.Ep(it.ep, "Histórico") }
        list?.show(out)
    }
}

// ---------------------------------------------------------------- o programa
class PodShowFragment : MScreen() {
    private lateinit var show: Show; private var page: PPage? = null; private var error = false; private var shown = 40
    private lateinit var face: VFace; private lateinit var under: LinearLayout
    override fun onCreate(s: Bundle?) { super.onCreate(s); show = Json.decodeFromString(requireArguments().getString("show")!!) }
    override fun onBack() { host?.pop() }
    override fun build() {
        face = VFace(ctx); under = ctx.col { padDp(18, 0, 18, 0) }
        PLib.changed.observe(viewLifecycleOwner) { drawUnder() }
        if (page == null) load(); draw()
    }
    private fun load() { error = false; viewLifecycleOwner.lifecycleScope.launch { val r = tTry { PApi.page(show) }; page = r.getOrNull(); error = r.isFailure; draw() } }
    private var sig = ""; private var openDesc = false
    private fun drawUnder() {
        val p = page; val s = p?.show ?: show; val f = PLib.follow(s.id); val run = VMarathon.of(s.id); val k = "$f${p?.eps?.size}$openDesc${run?.done}"; if (k == sig && under.childCount > 0) return; sig = k
        under.removeAllViews()
        under.put(ctx.row { if (!p?.eps.isNullOrEmpty()) put(ctx.vRed("play", "Ouvir") { Pod.play(p!!.eps.first(), s.title); host?.openPlayer() }, h = 52, weight = 1.35f, r = 10)
            put(ctx.vLine(null, if (f != null) "Seguindo" else "Seguir", f != null) { PLib.toggleFollow(ctx, s); if (PLib.follow(s.id) != null) { host?.askNotices(); p?.let { PLib.known = PLib.known + ("p" + s.id to it.eps.take(60).map { e -> e.id }) } } }, h = 52, weight = 1f)
            if (f != null) {
                put(ctx.vRound("vbell", "Avisar de episódio novo", f.notify) { PLib.follow(s.id)?.let { PLib.update(it.copy(notify = !it.notify)); ctx.tToast(if (it.notify) "Sem aviso deste programa" else "Aviso quando sair episódio novo") } }, 52, 52, l = 10)
                put(ctx.vRound("dlSimple", "Baixar episódio novo sozinho", f.auto) { PLib.follow(s.id)?.let { PLib.update(it.copy(auto = !it.auto)); ctx.tToast(if (it.auto) "Não baixo mais sozinho" else if (V.wifiOnly) "Episódio novo baixa sozinho no Wi-Fi" else "Episódio novo baixa sozinho") } }, 52, 52, l = 10)
            } }, MATCH, t = 18)
        if (p != null && p.eps.size > 1) under.put(ctx.vLine("upnext", if (run == null) "Maratona" else "Maratona · ${run.done + 1} de ${run.total}", run != null) { VMarathon.ask(ctx, s) }, MATCH, 48, t = 10)
        if (!p?.desc.isNullOrBlank()) under.put(ctx.tText(p!!.desc.trim(), 14f, 500, T.MUT, if (openDesc) 60 else 2, 1.55f).apply { setOnClickListener { openDesc = !openDesc; drawUnder() } }, MATCH, l = 2, t = 14, r = 2)
    }
    private fun draw() {
        val p = page; val s = p?.show ?: show
        face.bind(s.title, listOf(s.author, if (p != null) "${p.eps.size}${if (p.eps.size >= 400) "+" else ""} episódios" else "").filter { it.isNotEmpty() }.joinToString(" • "), s.art); drawUnder()
        val out = mutableListOf<TItem>(TItem.Block(keep("back") { ctx.vBack { onBack() } }), TItem.Block(face.view), TItem.Block(under))
        if (p == null) out += TItem.Block(if (error) ctx.emptyBlock("Não carregou agora", "O programa pode estar fora do ar. Tenta de novo.", "Tentar de novo") { load(); draw() } else keep("w") { TSkeleton(ctx) })
        else { out += head("Episódios"); p.eps.take(shown).forEach { out += TItem.Ep(it, s.title) }
            if (p.eps.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("podcasts", "Nenhum episódio", "Este programa não publicou episódios abertos.")))
            if (p.eps.size > shown) out += TItem.Block(FrameLayout(ctx).apply { put(ctx.vChip("Ver mais · ${p.eps.size - shown}", false) { shown += 60; draw() }, WRAP, WRAP, Gravity.CENTER_HORIZONTAL, t = 12) }) }
        list?.show(out)
    }
    companion object { fun args(s: Show) = bundleOf("show" to Json.encodeToString(s)) }
}

// ---------------------------------------------------------------- Sua conta, Configurações, Equalizador, Retrospectiva, Ver tudo…
class VibePageFragment : MScreen() {
    private val kind get() = requireArguments().getString("kind")!!
    private var local: List<Song> = emptyList(); private var shows: List<Show> = emptyList(); private var eps: List<Episode> = emptyList(); private var shown = 40; private var failed = false
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { draw() }
    override fun onBack() { if (edit != null) { edit = null; draw() } else if (found != null) { job?.cancel(); found = null; draw() } else host?.pop() }
    override fun onDestroyView() { if (kind == "del") TState.scope.launch { runCatching { VClean.run() } }; super.onDestroyView() }
    /** coming back from the phone's settings, what changed there shows */
    private var blocked = false
    override fun onPause() { blocked = !VNotice.allowed(ctx); super.onPause() }
    override fun onResume() { super.onResume(); if ((kind == "config" || kind == "notices") && blocked && VNotice.allowed(ctx) || kind == "alarm") { if (kind == "alarm") VAlarm.arm(ctx); draw() } }
    override fun build() {
        if (kind.startsWith("cat:")) { val g = PApi.cats.firstOrNull { it.first == kind.drop(4) }?.second
            job = viewLifecycleOwner.lifecycleScope.launch { val r = tTry { PApi.top(g) }; shows = r.getOrDefault(emptyList()); failed = r.isFailure; draw(); eps = tTry { PApi.trending(g, 6) }.getOrDefault(emptyList()); draw() } }
        if (kind == "notices") { TNotices.changed.observe(viewLifecycleOwner) { draw() }; val vm = androidx.lifecycle.ViewModelProvider(requireActivity())[com.github.libretube.ui.models.SubscriptionsViewModel::class.java]
            if (vm.videoFeed.value == null) vm.fetchFeed(ctx, com.github.libretube.repo.FeedRefresh.Automatically); host?.askNotices() }
        if (kind == "hist") viewLifecycleOwner.lifecycleScope.launch { seen = withContext(Dispatchers.IO) { runCatching { com.github.libretube.repo.UserDataRepositoryHelper.userDataRepository.getWatchHistory(100, null, com.github.libretube.enums.WatchHistoryStatus.ALL).first.map { it.video } }.getOrDefault(emptyList()) }; draw() }
        if (kind == "alarm") viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.loadAccount() }; if (edit != null) draw() }
        if (kind == "blue" || kind == "extras") VBlue.changed.observe(viewLifecycleOwner) { draw() }
        if (kind == "moments" || kind == "mix") PLib.changed.observe(viewLifecycleOwner) { draw() }
        if (kind == "alarm") VAlarm.changed.observe(viewLifecycleOwner) { if (edit == null) draw() }
        if (kind == "update") VUp.changed.observe(viewLifecycleOwner) { draw() }
        if (kind == "party") VParty.changed.observe(viewLifecycleOwner) { draw() }
        if (kind == "all:lists") MLib.changed.observe(viewLifecycleOwner) { draw() }
        if (kind.startsWith("all:")) viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.loadAccount(false, full = true) }; draw() }
        draw()
    }
    private fun show(vararg v: View?) = list?.show(listOf(TItem.Block(keep("back") { ctx.vBack { onBack() } })) + v.filterNotNull().map { TItem.Block(it) })
    private fun title(t: String, sub: String? = null) = ctx.col { padDp(18, 4, 18, 0); put(ctx.tText(t, 27f, 800, tracking = -.5f, lineHeight = 1.15f), MATCH); if (sub != null) put(ctx.tText(sub, 13f, 500, T.MUT, lineHeight = 1.5f), MATCH, t = 4) }
    /** the calm pages have their own top */
    private fun page(vararg v: View?) = list?.show(v.filterNotNull().map { TItem.Block(it) })
    private fun group(t: String, f: LinearLayout.() -> Unit) = ctx.col { put(ctx.vH(t), MATCH); put(ctx.vList(f), MATCH) }

    private fun draw() {
        if (list == null) return
        when {
            kind == "config" -> config(); kind == "skip" -> skips(); kind == "del" -> cleaning(); kind == "opml" -> opml(); kind == "alarm" -> alarms(); kind == "update" -> update(); kind == "eq" || kind == "extras" -> extras(); kind == "notices" -> notices(); kind == "hist" -> history(); kind == "player" -> player(); kind == "retro" -> retro(); kind == "local" -> local(); kind == "widget" -> widget(); kind == "blue" -> blue(); kind == "soon" -> soon(); kind == "mix" -> auto(); kind == "moments" -> moments(); kind == "mine" -> mine(); kind == "ask" -> wishes(); kind == "spot" -> spot(); kind == "car" -> car(); kind == "party" -> party()
            kind.startsWith("cat:") -> category(); kind.startsWith("all:") -> all(kind.drop(4))
        }
    }

    // ---- Avisos
    private var filter = 0
    private fun notices() {
        val every = TNotices.all(); val l = every.filter { filter == 0 || it.mode == filter - 1 }; val out = mutableListOf<View>()
        out += ctx.vHead("Avisos", if (every.any { !TNotices.isRead(it) }) ctx.tText("Marcar lidos", 14f, 900, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); padDp(18, 0, 18, 0); minimumHeight = dp(42); tap { TNotices.readAll() } } else null) { onBack() }
        out += FrameLayout(ctx).apply { put(ctx.vChips(listOf("Tudo") + MHost.names, filter) { filter = it; draw() }, MATCH, WRAP, t = 6) }
        list?.light(l.firstOrNull()?.art)
        fun day(ms: Long): Int = java.time.temporal.ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate(), java.time.LocalDate.now()).toInt()
        listOf("Hoje" to { d: Int -> d <= 0 }, "Ontem" to { d: Int -> d == 1 }, "Antes disso" to { d: Int -> d > 1 }).forEach { (t, ok) -> val x = l.filter { ok(day(it.at)) }; if (x.isNotEmpty()) { out += ctx.vH(t, top = 22); x.forEach { out += notice(it) } } }
        if (l.isEmpty()) out += pad(ctx.vEmpty("vbell", "Nada novo por aqui", "Quando quem você segue postar vídeo, música ou episódio, aparece aqui."), 40)
        page(*out.toTypedArray())
    }
    private fun notice(n: TNotices.N): View = ctx.row {
        val old = TNotices.isRead(n); padDp(18, 11, 18, 11); clipChildren = false; clipToPadding = false; alpha = if (old) .62f else 1f
        put(FrameLayout(ctx).apply { clipChildren = false
            put(MCover(ctx, 16f).apply { set(n.art) }, if (n.mode == 0) 112 else 66, 66)
            put(ctx.dIcon(listOf("play", "music", "podcasts")[n.mode], 14f).apply { background = oval(T.RED, dp(3), T.BG) }, 30, 30, Gravity.BOTTOM or Gravity.END, r = -7, b = -7) }, r = 16)
        put(ctx.col { put(ctx.tText("${n.who} · ${TFmt.ago(n.at)}", 12.5f, 600, T.MUT, 2, 1.35f), MATCH); put(ctx.tText(n.title, 15f, 800, lines = 2, lineHeight = 1.3f), MATCH, t = 2) }, weight = 1f)
        put(View(ctx).apply { background = oval(if (old) 0 else T.RED) }, 9, 9, l = 12)
        contentDescription = "${n.who}: ${n.title}" + if (old) "" else ", novo"; tap { TNotices.read(n); n.open(ctx) }
    }

    // ---- Histórico, por modo
    private var seen: List<com.github.libretube.api.obj.StreamItem>? = null; private var histMode = -1
    private fun history() {
        if (histMode < 0) histMode = host?.mode ?: 0
        val out = mutableListOf<TItem>(TItem.Block(keep("hh") { ctx.vHead("Histórico") { onBack() } }), TItem.Block(FrameLayout(ctx).apply { put(ctx.vChips(MHost.names, histMode) { histMode = it; draw() }, MATCH, WRAP, t = 6, b = 10) }))
        when (histMode) {
            0 -> seen?.forEach { out += TItem.Next(it) }
            1 -> { val l = MLib.recent; l.take(120).forEachIndexed { i, s -> out += TItem.Track(s) { host?.play(l, i, "Histórico") } } }
            else -> PLib.heard.take(100).forEach { out += TItem.Ep(it.ep, "Histórico") }
        }
        if (out.size == 2 && !(histMode == 0 && seen == null)) out += TItem.Block(pad(ctx.vEmpty("history", "Nada aqui ainda", listOf("O que você assistir aparece aqui.", "O que você ouvir aparece aqui.", "Os episódios que você ouvir aparecem aqui.")[histMode]), 40))
        list?.show(out)
    }

    // ---- Extras
    private fun extras() {
        list?.light(Mus.song?.let { MLib.cover(it) } ?: MLib.recent.firstOrNull()?.let { MLib.cover(it) })
        val name = ctx.tText(V.preset, 13f, 800, T.MUT, 1); val chips = FrameLayout(ctx)
        fun mark() { name.text = V.preset; chips.removeAllViews(); val n = Sound.presets.indexOfFirst { it.first == V.preset }
            chips.put(ctx.vChips(Sound.presets.map { it.first }, n) { i -> Sound.presets[i].second.forEachIndexed { b, v -> V.eq(b, v) }; extras() }, MATCH) }
        mark()
        val box = ctx.col { background = shape(T.V1, dp(24).toFloat()); padDp(0, 16, 0, 10)
            put(ctx.row { padDp(16, 0, 16, 0); put(ctx.tText("Equalizador", 16f, 900, lines = 1), weight = 1f); put(name) }, MATCH)
            VBlue.eqName?.let { put(ctx.tText("Ajuste só de: $it", 12.5f, 700, T.ACC, 1).apply { padDp(16, 0, 16, 0) }, MATCH, t = 3) }
            put(ctx.row { padDp(16, 0, 16, 0); listOf("60", "230", "910", "3,6k", "14k").forEachIndexed { b, n -> if (b > 0) put(View(ctx), h = 1, weight = 1f)
                put(ctx.col { gravity = Gravity.CENTER_HORIZONTAL; put(VBand(ctx, V.eq(b)) { v, end -> V.eq(b, v); if (end) mark() else name.text = V.preset }.apply { contentDescription = "$n hertz" }, 44, 122); put(ctx.tText(n, 11.5f, 800, T.MUT, 1), t = 8) }) } }, MATCH, t = 14, b = 6)
            put(chips, MATCH) }
        val a = requireActivity() as com.github.libretube.ui.activities.MainActivity
        fun tile(icon: String, t: String, s: String, on: Boolean = false, act: () -> Unit) = ctx.col { background = shape(T.V1, dp(24).toFloat()); padDp(16, 16, 14, 16); minimumHeight = dp(134)
            put(ctx.tIcon(icon, 28f, T.ACC, 1.9f), 28, 28); put(View(ctx), 1, 0, weight = 1f); put(ctx.tText(t, 16f, 900, lines = 2), MATCH, t = 14); put(ctx.tText(s, 12f, 600, if (on) T.ACC else T.MUT, 2, 1.35f), MATCH, t = 3); contentDescription = t; tap { act() } }
        val sleep = VSleep.label()
        val tiles = listOf(tile("alarm", "Despertador", VAlarm.soon()?.takeIf { it.on }?.let { "Toca às ${it.clock}" } ?: "Acorda com a sua música", VAlarm.soon()?.on == true) { host?.page("alarm") }, tile("moon", "Timer pra dormir", sleep ?: "Para sozinho na hora certa", sleep != null) { VSleep.sheet(a) { if (list != null) draw() } }, tile("car", "Modo carro", "Botões grandes, só o som") { host?.car() },
            tile("podcasts", "Que música é essa?", "O celular ouve e diz o nome") { VHear.sheet(a) }, tile("playlist", "Pedir uma playlist", "Fala ou escreve o que quer") { host?.page("ask") }, tile("navDown", "Trazer do Spotify", "Uma playlist pelo link") { host?.page("spot") }, tile("vol", "Fones e Bluetooth", if (VBlue.now != null) VBlue.now!!.name else "Continuar ao conectar", VBlue.now != null) { host?.page("blue") },
            tile("widget", "Widgets", "Oito pra tela inicial") { host?.page("widget") }, tile("road", "Android Auto", "Música e podcast no painel") { host?.page("car") },
            tile("party", "Modo festa", "Todo mundo põe música na fila") { host?.page("party") }, tile("tv", "Continuar na TV", "Do celular pra televisão") { com.github.libretube.helpers.TubioCast.openMenu(a) },
            tile("shuffle", "Uma entra na outra", if (V.crossfade > 0) "Ligado" else "Sem silêncio entre as músicas", V.crossfade > 0) { V.crossfade = if (V.crossfade > 0) 0 else 4; ctx.tToast(if (V.crossfade > 0) "Transição ligada" else "Transição desligada"); draw() },
            tile("newForYou", "Retrospectiva", "Semana, mês, ano e tudo") { host?.page("retro") }, tile("dlSimple", "Atualização", "Vê se saiu versão nova") { host?.page("update") })
        page(keep("xh") { ctx.vHead("Extras") { onBack() } }, pad(box, 12, 12), ctx.col { padDp(18, 0, 18, 0)
            tiles.chunked(2).forEach { two -> put(ctx.row { gravity = Gravity.FILL_VERTICAL; put(two[0], h = MATCH, weight = 1f); put(two[1], h = MATCH, weight = 1f, l = 12) }, MATCH, b = 12) } })
    }

    // ---- Configurações
    private fun theme(light: Boolean): View = ctx.col {
        val on = T.light == light; background = shape(T.V1, dp(22).toFloat(), dp(2.5f), if (on) T.RED else 0); padDp(12, 12, 12, 12); gravity = Gravity.CENTER_HORIZONTAL
        put(FrameLayout(ctx).apply { background = shape(if (light) 0xFFF7F8FA.toInt() else 0xFF000000.toInt(), dp(14).toFloat()); val ink = if (light) 0x8016222E.toInt() else 0x80FFFFFF.toInt()
            put(View(ctx).apply { background = grad(0xFFFF453A.toInt(), 0xFF7A2FD0.toInt(), r = dp(9).toFloat()) }, MATCH, 46, l = 12, t = 12, r = 12)
            put(View(ctx).apply { background = shape(ink, dp(9).toFloat()) }, 84, 7, l = 12, t = 68); put(View(ctx).apply { background = shape(ink, dp(9).toFloat()) }, 78, 5, l = 13, t = 83) }, MATCH, 112)
        put(ctx.tText(if (light) "Claro" else "Preto", 14f, 900, lines = 1), t = 10); isSelected = on; contentDescription = "Tema " + if (light) "Claro" else "Preto"; tap { T.choose(requireActivity(), light) }
    }
    private fun choose(t: String, l: List<String>, now: Int, act: (Int) -> Unit) { val s = TSheet(ctx); s.title(t); val g = MSheets.group(s); with(MSheets) { l.forEachIndexed { i, x -> g.item(if (i == now) "check" else "dot", x, on = false) { s.dismiss(); act(i); draw() } } }; s.show() }
    private fun LinearLayout.vPick(icon: String, t: String, l: List<String>, now: Int, act: (Int) -> Unit) = vIt(icon, t, l.getOrElse(now) { "" }) { choose(t, l, now, act) }

    private fun config() {
        val a = requireActivity() as com.github.libretube.ui.base.BaseActivity; val watch = com.github.libretube.constants.PreferenceKeys.WATCH_HISTORY_TOGGLE; val on = TubioAccount.isLoggedIn || TDemo.on
        fun has(k: String) = com.github.libretube.helpers.PreferenceHelper.getBoolean(k, true)
        fun set(k: String, v: Boolean) = com.github.libretube.helpers.PreferenceHelper.putBoolean(k, v)
        val sizes = listOf(4, 8, 16, 9999); val sizeNames = sizes.map { if (it > 1000) "Sem limite" else "$it GB" }
        page(keep("ch") { ctx.vHead("Configurações") { onBack() } },
            VGuard.report?.let { r -> group("Reparo automático") {
                vIt("info", "A tela ficou vazia e o Vibe consertou", "Toca pra copiar o que aconteceu e colar na conversa. Não leva nada da sua conta") {
                    (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Vibe", r)); VGuard.forget(); ctx.tToast("Copiado. É só colar na conversa"); draw() }
            } },
            ctx.vH("Aparência", top = 8), ctx.row { padDp(18, 0, 18, 0); put(theme(false), weight = 1f); put(theme(true), weight = 1f, l = 12) },
            group("Vídeo") {
                val n = com.github.libretube.util.VSkip.kinds.count { com.github.libretube.util.VSkip.mode(it.key) == 0 }
                vIt("next", "Pular trechos", if (n == 0) "Nenhum tipo pulado sozinho" else if (n == 1) "1 tipo pulado sozinho" else "$n tipos pulados sozinhos") { host?.page("skip") }
                vSw("tag", "Título sem clickbait", "Usa o da comunidade quando existe. O original fica a um toque", V.clearTitle) { V.clearTitle = it }
                vSw("screen", "Capa sem clickbait", "Troca a capa exagerada por uma cena do vídeo", V.clearCover) { V.clearCover = it }
                vSw("like", "Quantos não gostaram", "Estimativa da comunidade, não é número do YouTube", V.dislikes) { V.dislikes = it }
            },
            group("Espaço e internet") {
                vIt("trash", "Apagar depois de ver", if (V.autoDel) "Guarda ${V.keepVideos} ${if (V.keepVideos == 1) "vídeo" else "vídeos"} e ${V.keepEps} ${if (V.keepEps == 1) "episódio" else "episódios"}" else "Desligado") { host?.page("del") }
                vSw("ban", "Modo sem internet", "Só toca o que está baixado, sem gastar dados", com.github.libretube.helpers.VOff.on) { com.github.libretube.helpers.VOff.set(ctx, it) }
            },
            group("Tradução") {
                vSw("globe", "Títulos e descrições", "Com selo, e o original a um toque", V.transVideo) { V.transVideo = it }
                vSw("words", "Comentários e capítulos", on = V.transTalk) { V.transTalk = it }
                vSw("music", "Letra da música", on = V.translate) { V.translate = it }
            },
            group("Histórico") {
                vSw("play", "Vídeo", "Melhora o Pra você", has(watch)) { set(watch, it) }
                vSw("music", "Música", on = V.histMusic) { V.histMusic = it }
                vSw("podcasts", "Podcast", on = V.histPod) { V.histPod = it }
            },
            group("Reprodução e downloads") {
                vSw("navDown", "Baixar só no Wi-Fi", on = V.wifiOnly) { V.wifiOnly = it; if (!it) PodDl.wake(ctx) }
                vSw("podcasts", "Baixar episódio novo sozinho", "Só dos programas que você segue", V.autoPod) { PLib.autoAll(it) }
                vSw("eyeOff", "Esconder Shorts", on = com.github.libretube.helpers.TubioHidden.hideShorts) { com.github.libretube.helpers.TubioHidden.hideShorts(it) }
            },
            group("Me avisar de") {
                if (!VNotice.allowed(ctx)) vIt("vbell", "Os avisos estão bloqueados", "O celular ainda não deixa o Vibe avisar. Toca pra liberar") { VNotice.explain(a) }
                vSw("play", "Vídeo novo", on = VNotice.video) { VNotice.video = it; if (it) host?.askNotices() }
                vSw("podcasts", "Episódio novo", on = V.noticePod) { V.noticePod = it; if (it) host?.askNotices() }
                vSw("disc", "Álbum ou single novo", on = V.noticeMusic) { V.noticeMusic = it; if (it) host?.askNotices() }
            },
            group("Som") {
                vPick("music", "Qualidade do áudio", listOf("Alta", "Média", "Economizar dados"), V.quality) { V.quality = it }
                vSw("eq", "Volume igualado", "Deixa as músicas com volume parecido", V.level) { V.level = it }
            },
            group("Enquanto toca") {
                vSw("moon", "Tocar com a tela apagada", on = V.screenOff) { V.screenOff = it }
                vSw("screen", "Janela flutuante", "O clipe continua quando você sai do app", V.floating) { V.floating = it }
                vSw("upnext", "Fila inteligente", "Continua com parecidas quando a fila acaba", V.smart) { Mus.setSmart(it) }
            },
            group("Podcast") {
                vIt("eq", "Cortar silêncios", if (V.cut == 0) "Desligado" else VPodSheets.cuts[V.cut]) { choose("Cortar silêncios", listOf("Desligado", "Leve", "Médio", "Forte"), V.cut) { V.cut = it } }
                if (android.os.Build.VERSION.SDK_INT >= 28) vSw("podcasts", "Realçar a voz", "Deixa a fala mais clara", V.voice) { V.voice = it }
                vIt("moon", "Timer de dormir", if (V.sleepFade) "Volume abaixa aos poucos" else "Para de uma vez") { VPodSheets.timer(ctx) { draw() } }
                vIt("share", "Importar e exportar", "Traz ou leva os programas que você segue") { host?.page("opml") }
                vSw("next", "Pular patrocínio", "Quando o episódio vier marcado", V.skipSponsor) { V.skipSponsor = it }
                vSw("next", "Pular intro", "Quando o episódio vier marcado", V.skipIntro) { V.skipIntro = it }
                vSw("next", "Pular encerramento", "Quando o episódio vier marcado", V.skipOutro) { V.skipOutro = it }
            },
            group("Espaço e avisos") {
                vPick("dlSimple", "Qualidade do download", listOf("Alta", "Média", "Economizar espaço"), V.dlQuality) { V.dlQuality = it }
                vIt("folder", "Limite de espaço", V.limitText()) { choose("Limite de espaço", sizeNames, sizes.indexOf(V.limitGb)) { V.limitGb = sizes[it] } }
                vIt("vbell", "Testar aviso", "Vê se o aviso chega neste celular") { VNotice.test(a); if (VNotice.allowed(ctx)) MSheets.options(ctx, "Chegou o aviso?", listOf(
                    Triple("check", "Chegou" to "Então está tudo certo") {},
                    Triple("gear", "Não chegou" to if (VNotice.xiaomi) "Ajustes do Xiaomi que deixam o aviso chegar" else "Bateria e segundo plano") { VNotice.background(a) },
                    Triple("clock", "Conferir novidades agora" to if (VNotice.last == 0L) "Ainda não conferiu nenhuma vez" else "Última conferência " + TFmt.ago(VNotice.last)) { VNotice.checkNow(ctx); ctx.tToast("Conferindo. Se tiver novidade, o aviso chega em instantes") })) }
            },
            group("Atualização") {
                vIt("dlSimple", if (VUp.new != null) "Vibe ${VUp.new!!.name} chegou" else "Atualização", "Você está no ${com.github.libretube.BuildConfig.VERSION_NAME}") { host?.page("update") }
            },
            group("Dados da comunidade") {
                fun go(u: String) = com.github.libretube.helpers.IntentHelper.openLinkFromHref(ctx, childFragmentManager, u)
                vIt("next", "SponsorBlock", "Trechos pra pular · sponsor.ajay.app") { go("https://sponsor.ajay.app") }
                vIt("tag", "DeArrow", "Títulos e capas · dearrow.ajay.app") { go("https://dearrow.ajay.app") }
                vIt("like", "Return YouTube Dislike", "Estimativa de não gostei · returnyoutubedislike.com") { go("https://returnyoutubedislike.com") }
            },
            group("Conta") {
                vIt("tv", if (on) "Conta conectada" else "Entrar na conta", "Um login só, pelo código de TV") { com.github.libretube.ui.fragments.LibraryFragment.askAccount = true; host?.tab(R.id.libraryFragment) }
                vIt("folder", "Backup", "Listas e ajustes. O login nunca vai junto") { startActivity(android.content.Intent(ctx, SettingsActivity::class.java)) }
            })
    }

    // ---- Pular trechos
    private fun say(t: String) = ctx.tText(t, 14f, 600, T.MUT, lineHeight = 1.5f).apply { padDp(20, 6, 20, 14) }
    private fun note(t: String) = ctx.tText(t, 12.5f, 600, T.MUT, lineHeight = 1.5f).apply { padDp(22, 12, 22, 0) }
    private fun skips() { val S = com.github.libretube.util.VSkip
        page(keep("sh") { ctx.vHead("Pular trechos") { onBack() } }, say("A comunidade do SponsorBlock marca os trechos. Você decide o que fazer com cada tipo."),
            ctx.vList { S.kinds.forEach { k ->
                if (childCount > 0) put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1)
                put(context.row { padDp(0, 13, 0, 11); put(View(context).apply { background = oval(k.color) }, 12, 12, r = 13)
                    put(context.col { put(context.tText(k.name, 15f, 800, lineHeight = 1.3f), MATCH); if (k.sub.isNotEmpty()) put(context.tText(k.sub, 12.5f, 600, T.MUT, lineHeight = 1.4f), MATCH, t = 2) }, weight = 1f) }, MATCH)
                val box = FrameLayout(context); fun seg() { box.removeAllViews(); box.put(context.vSeg(listOf("Pular", "Botão", "Não fazer nada"), S.mode(k.key)) { S.mode(k.key, it); seg() }.apply { contentDescription = k.name }, MATCH) }
                seg(); put(box, MATCH, b = 13) } },
            note("Vídeo sem marcação toca inteiro. Quando pula, aparece \"Voltar\" por 5 segundos."))
    }

    // ---- Apagar depois de ver
    private fun cleaning() {
        fun LinearLayout.count(icon: String, t: String, now: () -> Int, set: (Int) -> Unit) {
            val n = context.tText("${now()}", 18f, 900, lines = 1).apply { gravity = Gravity.CENTER }
            fun b(s: String, say: String, d: Int) = context.tText(s, 22f, 700, lines = 1).apply { gravity = Gravity.CENTER; background = oval(T.V2); contentDescription = "$say: $t"; tap { set(now() + d); n.text = "${now()}" } }
            put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1)
            put(context.row { minimumHeight = dp(66); put(context.tIcon(icon, 22f, T.MUT, 1.9f), 22, 22, r = 14); put(context.col { put(context.tText(t, 15f, 800, lineHeight = 1.3f), MATCH); put(context.tText("Os mais novos", 12.5f, 600, T.MUT, 1), MATCH, t = 2) }, weight = 1f, r = 8)
                put(b("−", "Menos", -1), 44, 44); put(n, 38); put(b("+", "Mais", 1), 44, 44) }, MATCH)
        }
        fun LinearLayout.never(icon: String, t: String, s: String = "") = vIt(icon, t, s, context.tIcon("check", 18f, T.MUT, 2.2f).apply { minimumWidth = dp(18); minimumHeight = dp(18) }) {}
        page(keep("dh") { ctx.vHead("Apagar depois de ver") { onBack() } }, say("Terminou de ver ou ouvir, sai do celular. Ficam só os baixados mais novos."),
            ctx.vList { vSw("trash", "Apagar sozinho", on = V.autoDel) { V.autoDel = it; draw() }
                if (V.autoDel) { count("play", "Vídeos guardados", { V.keepVideos }) { V.keepVideos = it }; count("podcasts", "Episódios guardados", { V.keepEps }) { V.keepEps = it } } },
            group("Nunca apaga") { never("clock", "O que está pela metade"); never("music", "Música"); never("bookmark", "Episódio com momento marcado"); never("list", "O que faz parte da maratona") },
            if (V.autoDel) note("Quando apagar, os Downloads mostram \"Desfazer\" por 1 dia. Nesse dia, o espaço ainda não é liberado.") else null)
    }

    // ---- Importar e exportar
    private class Found(val line: VOpml.Line, var show: Show? = null, /** 0 looking, 1 comes in, 2 already followed, 3 didn't answer, 4 more than one, 5 not found, 6 left out */ var state: Int = 0, val name: VNames.Line? = null, var maybe: List<Show> = emptyList())
    private var found: List<Found>? = null
    private val pick = registerForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) bring(u) }
    private val store = registerForActivityResult(ActivityResultContracts.CreateDocument("text/xml")) { u -> val c = ctx.applicationContext; if (u != null) TState.scope.launch {
        val r = runCatching { val t = VOpml.write(outgoing()); withContext(Dispatchers.IO) { c.contentResolver.openOutputStream(u, "wt")!!.use { it.write(t.toByteArray()) } } }
        c.tToast(if (r.isSuccess) "Lista salva no celular" else "Não deu pra salvar aí. Escolhe outra pasta") } }
    private suspend fun outgoing(): List<VOpml.Line> = PLib.follows.filter { !it.own }.mapNotNull { s -> (s.feed ?: runCatching { PApi.show(s.id)?.feed }.getOrNull())?.let { VOpml.Line(s.title, it) } }
    private fun bring(u: android.net.Uri) {
        val c = ctx.applicationContext
        job?.cancel(); job = viewLifecycleOwner.lifecycleScope.launch {
            val l = withContext(Dispatchers.IO) { runCatching { c.contentResolver.openInputStream(u)!!.use { VOpml.read(it, android.util.Xml.newPullParser()) } }.getOrNull() }
            if (l.isNullOrEmpty()) {
                // not the usual file: maybe a list of names, one on each line
                val n = withContext(Dispatchers.IO) { runCatching { c.contentResolver.openInputStream(u)!!.use { i -> i.readNBytesUpTo(200_000).toString(Charsets.UTF_8) } }.getOrNull() }?.takeIf { '\u0000' !in it && '\uFFFD' !in it && "<opml" !in it }?.let { VNames.read(it) }.orEmpty()
                if (n.isEmpty()) c.tToast("Não achei nenhum programa nesse arquivo") else names(n); return@launch }
            val feeds = PLib.follows.mapNotNull { it.feed?.let { f -> VOpml.key(f) } }.toSet(); val names = PLib.follows.map { it.title.trim().lowercase() }.toSet()
            val all = l.map { Found(it) }; all.forEach { f -> if (VOpml.key(f.line.url) in feeds || f.line.title.trim().lowercase() in names) f.state = 2 }
            found = all; draw(); list?.scrollToPosition(0)
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            all.filter { it.state == 0 }.map { f -> launch { gate.acquire(); try { val s = tTry { PApi.face(f.line.url) }.getOrNull(); f.show = s; f.state = if (s == null) 3 else if (s.title.trim().lowercase() in names) 2 else 1 } finally { gate.release() }; draw() } }
        }
    }
    private fun java.io.InputStream.readNBytesUpTo(n: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (o.size() < n) { val k = read(b); if (k < 0) break; o.write(b, 0, k) }; return o.toByteArray() }
    /** programs by their names, as in a list copied from Spotify */
    private fun names(l: List<VNames.Line>) {
        job?.cancel(); val all = l.map { Found(VOpml.Line(it.name, ""), name = it) }; found = all; draw(); list?.scrollToPosition(0)
        job = viewLifecycleOwner.lifecycleScope.launch { all.forEachIndexed { i, f ->
            val r = VNames.search(i, f.name!!); val ids = PLib.follows.map { it.id }.toSet()
            if (r == null) f.state = 3 else { val h = VNames.choose(f.name, r); if (h.sure != null) { f.show = h.sure; f.state = if (h.sure.id in ids) 2 else 1 } else { f.maybe = h.maybe; f.state = if (h.maybe.isEmpty()) 5 else 4 } }
            draw() } }
    }
    private fun which(f: Found) {
        val s = TSheet(ctx); s.title(f.line.title)
        f.maybe.forEach { x -> s.body.put(ctx.row { padDp(20, 7, 20, 7); put(MCover(ctx, 13f).apply { set(x.art) }, 56, 56, r = 13); put(ctx.col { put(ctx.tText(x.title, 14.5f, 800, lines = 2, lineHeight = 1.28f), MATCH); put(ctx.tText(x.author, 12.5f, 600, T.MUT, 1), MATCH, t = 2) }, weight = 1f)
            contentDescription = "${x.title}, ${x.author}"; tap { f.show = x; f.state = if (PLib.follow(x.id) != null) 2 else 1; s.dismiss(); draw() } }, MATCH) }
        s.body.put(ctx.vLine(null, "Nenhum desses") { f.show = null; f.state = 6; s.dismiss(); draw() }, MATCH, 52, l = 20, t = 10, r = 20); s.show()
    }
    private fun opml() {
        val l = found
        if (l == null) { val n = PLib.follows.count { !it.own }
            page(keep("oh") { ctx.vHead("Importar e exportar") { onBack() } }, say("Funciona com o arquivo OPML, que quase todo app de podcast usa."),
                ctx.vList {
                    vIt("navDown", "Trazer de outro app", "Arquivo .opml, ou um texto com os nomes") { if (com.github.libretube.helpers.VOff.on) ctx.tToast("Desliga o modo sem internet pra trazer a lista") else runCatching { pick.launch("*/*") }.onFailure { ctx.tToast("O celular não abriu a escolha de arquivo") } }
                    vIt("list", "Colar uma lista de nomes", "Pra trazer do Spotify: um nome por linha, copia e toca aqui") {
                        val t = (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty(); val n = VNames.read(t)
                        if (com.github.libretube.helpers.VOff.on) ctx.tToast("Desliga o modo sem internet pra procurar os programas") else if (n.isEmpty()) ctx.tToast("Copia primeiro a lista com os nomes") else MSheets.ask(ctx, if (n.size == 1) "Procurar 1 programa?" else "Procurar ${n.size} programas?", "O primeiro é ${n[0].name}." + if (n.size > 15) " Leva uns ${(n.size - 15) * 4 / 60 + 1} minutos, com esta tela aberta." else "", "Procurar") { names(n) } }
                    vIt("share", "Exportar os meus", if (n == 0) "Você ainda não segue nenhum programa" else if (n == 1) "1 programa num arquivo só" else "$n programas num arquivo só") { if (n == 0) ctx.tToast("Segue um programa primeiro") else MSheets.options(ctx, "Exportar os meus", listOf(
                        Triple("navDown", "Salvar no celular" to "Você escolhe a pasta") { runCatching { store.launch(VOpml.FILE) }.onFailure { ctx.tToast("O celular não abriu a escolha de pasta") } },
                        Triple("share", "Mandar" to "WhatsApp, e-mail ou outro app") { send() })) } },
                note("Vai só a lista dos programas que você segue. Episódios baixados e onde você parou não entram no arquivo." + if (PLib.follows.any { it.own }) " Os que vêm da sua conta do YouTube também não entram, porque não têm endereço de podcast." else ""))
            return
        }
        val looking = l.count { it.state == 0 }; val come = l.filter { it.state == 1 }; val had = l.count { it.state == 2 }; val mute = l.count { it.state == 3 }
        val head = (if (l.size == 1) "1 programa na lista." else "${l.size} programas na lista.") + (if (had > 0) " $had você já segue." else "") + (if (mute > 0) if (mute == 1) " 1 não respondeu." else " $mute não responderam." else "") + l.count { it.state == 4 }.let { if (it > 0) " Em $it você escolhe qual é." else "" } + l.count { it.state == 5 }.let { if (it > 0) " Não achei $it." else "" } + if (looking > 0) " Conferindo $looking…" else ""
        val out = mutableListOf(TItem.Block(keep("lh") { ctx.vHead("Lista encontrada") { onBack() } }), TItem.Block(say(head)))
        l.forEach { f -> out += TItem.Block(ctx.row { padDp(18, 8, 18, 8)
            put(MCover(ctx, 13f).apply { set(f.show?.art) }, 56, 56, r = 13)
            put(ctx.col { put(ctx.tText(f.show?.title ?: f.line.title.ifEmpty { VOpml.key(f.line.url).substringBefore('/') }, 14.5f, 800, lines = 2, lineHeight = 1.28f), MATCH)
                put(ctx.tText(listOf("Conferindo…", "Vai entrar", "Você já segue", if (f.name != null) "A busca não respondeu" else "O endereço do programa não respondeu", "Tem mais de um. Toca pra escolher", "Não achei no catálogo de podcasts", "Ficou de fora")[f.state] + if (f.name != null && f.state in 1..2) f.show?.author?.ifEmpty { null }?.let { " · $it" }.orEmpty() else "", 12.5f, 600, T.MUT, 2, 1.4f), MATCH, t = 3) }, weight = 1f, r = 10)
            if (f.state == 1 || f.state == 2) put(ctx.tIcon(if (f.state == 1) "plus" else "check", 20f, T.MUT), 20, 20) else if (f.state == 4) put(ctx.tIcon("chev", 20f, T.ACC), 20, 20); if (f.maybe.isNotEmpty()) tap { which(f) } }) }
        out += TItem.Block(pad(MSheets.white(ctx, if (come.isEmpty()) (if (looking > 0) "Conferindo…" else "Voltar") else if (come.size == 1) "Seguir 1 programa" else "Seguir ${come.size} programas") {
            if (looking > 0) ctx.tToast("Espera terminar de conferir") else { if (come.isNotEmpty()) { PLib.followAll(ctx, come.mapNotNull { it.show }.distinctBy { it.id }); ctx.tToast(if (come.size == 1) "1 programa entrou" else "${come.size} programas entraram") }; found = null; draw() } }.apply { minimumHeight = dp(52) }, 16, 10))
        list?.show(out)
    }
    private fun send() { val c = ctx; viewLifecycleOwner.lifecycleScope.launch {
        runCatching { val t = VOpml.write(outgoing()); val f = java.io.File(c.cacheDir, "share_image").apply { mkdirs() }.resolve(VOpml.FILE); withContext(Dispatchers.IO) { f.writeText(t) }
            val u = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
            startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/xml").putExtra(android.content.Intent.EXTRA_STREAM, u).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri("", u) }, "Mandar a lista")) }.onFailure { c.tToast("Não deu pra mandar agora") } } }

    private fun player() = show(title("Ajustes do player", "Como a música toca."),
        ctx.col { padDp(18, 14, 18, 0); put(ctx.vOptCard {
            vRange("Crossfade", "Uma música entra na outra sem corte, no fim dela. Não vale no Clipe nem em álbum na ordem", 0, 12, V.crossfade, { if (it == 0) "Desligado" else "${it}s" }) { V.crossfade = it }
            vSwitch("Fila inteligente", "Continuar com parecidas quando a fila acabar", V.smart) { Mus.setSmart(it) }
            vSwitch("Aleatório inteligente", "Não repete artista em seguida e deixa pro fim o que tocou há pouco", V.mixWell) { V.mixWell = it }
            vChoices("Fundo do player", "O trecho do clipe é feito no Wi-Fi e fica guardado. Segura o dedo na arte pra trocar", V.backs, V.back) { V.back = it; Mus.image.follow() }
            vChoices("Jeito da letra", "Quando a letra não traz o tempo das palavras, o ritmo é aproximado", V.wordKinds, V.words) { V.words = it }
            vLink("Fones e Bluetooth", "Continuar ao conectar e o som de cada um") { host?.page("blue") }
            if (VLoop.bytes() > 0) vLink("Apagar os trechos guardados", V.size(VLoop.bytes())) { VLoop.wipe(); Mus.image.release(); ctx.tToast("Trechos apagados"); draw() }
            vLink("Equalizador", V.preset) { host?.page("extras") }
            vLink("A música parou sozinha?", "Copia o motivo pra colar na conversa. Não leva link nem nada da sua conta") {
                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Vibe", VTrail.text())); ctx.tToast("Copiado. É só colar na conversa") }
        }, MATCH) })

    // ---- Retrospectiva e resumo da semana
    private fun retro() {
        val w = VWeek.of(VWeek.open); val names = listOf("Semana", "Passada", "Mês", "Ano", "Tudo"); val a = requireActivity() as com.github.libretube.ui.base.BaseActivity
        fun box(f: LinearLayout.() -> Unit) = pad(ctx.col { background = shape(T.V1, dp(24).toFloat()); padDp(17, 16, 17, 16); f() }, 12)
        val out = mutableListOf<TItem>(TItem.Block(keep("rh") { ctx.vHead("Sua retrospectiva") { onBack() } }), TItem.Block(pad(ctx.vSeg(names, VWeek.open) { VWeek.open = it; draw() }, 12)),
            TItem.Block(pad(ctx.col { background = statsGrad(dp(26).toFloat()); padDp(22, 20, 22, 20); put(ctx.dText(w.name, 13f, 800, 0xFFFFD9D4.toInt(), 1)); put(ctx.dText(VWeek.long(w.minutes), 44f, 900, lines = 1, tracking = -1.4f), t = 5)
                put(ctx.dText(w.compared, 14f, 700, 0xFFFFE9E5.toInt()), MATCH, t = 6)
                if (w.minutes > 0) put(ctx.row { background = shape(T.W, dp(99).toFloat()); gravity = Gravity.CENTER; padDp(18, 0, 20, 0); put(ctx.dIcon("play", 17f, T.K), 17, 17, r = 9); put(ctx.dText("Ver em cenas", 14.5f, 900, T.K, 1)); contentDescription = "Ver a retrospectiva em cenas"; tap { VStory.open(a, w) } }, WRAP, 46, t = 15) }, 12)))
        if (w.bars.isNotEmpty()) { val max = maxOf(1, w.bars.maxOf { it.second }); out += TItem.Block(box { put(ctx.tText("Quando você ouviu", 15.5f, 900), MATCH)
            put(ctx.row { gravity = Gravity.BOTTOM; w.bars.forEach { (n, v) -> put(ctx.col { gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM; put(View(ctx).apply { background = grad(0xFFFF5A4E.toInt(), 0xFFD81E10.toInt(), r = dp(6).toFloat()); contentDescription = "$n: $v minutos" }, if (w.bars.size > 8) 14 else 28, maxOf(4, v * 84 / max)); put(ctx.tText(n, 11f, 800, T.MUT, 1), t = 7) }, h = 112, weight = 1f) } }, MATCH, t = 8)
            w.best?.let { put(ctx.tText(it, 13.5f, 600, T.MUT, lineHeight = 1.45f), MATCH, t = 10) } }) }
        if (w.artists.isNotEmpty()) out += TItem.Block(box { put(ctx.tText("Artistas mais ouvidos", 15.5f, 900), MATCH, b = 8); w.artists.take(5).forEachIndexed { i, (n, c, art) -> put(ctx.row { padDp(0, 6, 0, 6); put(ctx.tText("${i + 1}", 15f, 900, if (i == 0) T.ACC else T.MUT, 1), 24); put(MCover(ctx, 24f).apply { set(art) }, 48, 48, r = 12); put(ctx.tText(n, 15f, 800, lines = 1), weight = 1f); put(ctx.tText(if (c == 1) "1 vez" else "$c vezes", 12.5f, 700, T.MUT, 1)) }, MATCH) } })
        if (w.songs.isNotEmpty()) { out += head("Músicas mais ouvidas"); val l = w.songs.map { it.first }; w.songs.take(10).forEachIndexed { i, (s, c) -> out += TItem.Track(s, sub = s.artist + " · " + if (c == 1) "1 vez" else "$c vezes") { host?.play(l, i, "Sua retrospectiva") } } }
        if (w.plays > 0) out += TItem.Block(box { listOfNotNull("Reproduções" to "${w.plays}", if (w.songs.isNotEmpty()) "Músicas diferentes" to "${w.different}" else null, w.part?.let { "Você ouve mais" to it }, "Dias seguidos ouvindo" to "${VStats.streak}").forEachIndexed { i, (k, v) -> put(ctx.row { put(ctx.tText(k, 14.5f, 700, T.MUT, 1), weight = 1f); put(ctx.tText(v, 14.5f, 900, lines = 1)) }, MATCH, t = if (i > 0) 13 else 0) } })
        out += TItem.Block(note(if (w.minutes == 0) "Nada ouvido nesse tempo ainda." else "Contado só do que você ouviu no Vibe, neste celular. " + (w.warn ?: ""))); list?.show(out)
    }

    // ---- Pedir uma playlist
    private var wished = ""; private var wish: VAsk.Made? = null; private var wishTurn = 0; private var wishing = false; private var wishBad = false; private var wishTop: View? = null; private var wishField: MField? = null
    private val speak = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { wishField?.input?.setText(it); wished = it; wishTurn = 0; ask(it) } }
    private fun ask(t: String) { if (t.length < 3) { ctx.tToast("Fala ou escreve o que você quer ouvir"); return }; wishField?.hideKeys(); wishing = true; wishBad = false; wish = null; draw(); job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch { val r = tTry { VAsk.make(t, wishTurn) }; wishing = false; wish = r.getOrNull(); wishBad = r.isFailure; draw() } }
    private fun wishes() {
        val top = wishTop ?: ctx.col { put(ctx.vHead("Pedir uma playlist") { onBack() }, MATCH); put(say("Diz o que você quer ouvir. Pode falar o clima, o estilo, o artista, a duração e o que não quer."), MATCH)
            put(ctx.row { wishField = MField(ctx, "Ex.: pagode anos 90, 1 hora") { wished = it }; wishField!!.input.setOnEditorActionListener { _, _, _ -> wishTurn = 0; ask(wished); true }; put(wishField!!, h = 52, weight = 1f)
                put(ctx.vRb("podcasts", "Falar o pedido") { runCatching { speak.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "pt-BR").putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "O que você quer ouvir?")) }.onFailure { ctx.tToast("Esse celular não tem o reconhecimento de voz do Google. Escreve o pedido") } }, 52, 52, l = 10) }, MATCH, l = 18, t = 6, r = 18)
            put(pad(MSheets.white(ctx, "Montar") { wishTurn = 0; ask(wished) }.apply { minimumHeight = dp(50) }, 12), MATCH) }.also { wishTop = it }
        val out = mutableListOf<TItem>(TItem.Block(top)); val m = wish
        when {
            wishing -> out += TItem.Block(keep("w") { TSkeleton(ctx) })
            m != null -> { out += TItem.Block(pad(ctx.col { put(ctx.tText(m.title, 21f, 900, lines = 2, lineHeight = 1.2f), MATCH); val min = m.songs.sumOf { it.sec } / 60; put(ctx.tText("${m.songs.size} músicas" + (if (min > 0) " · ${VWeek.long(min)}" else "") + "\n" + m.said, 13f, 600, T.MUT, lineHeight = 1.5f), MATCH, t = 4)
                    put(ctx.row { put(ctx.vRed("play", "Tocar") { host?.play(m.songs, 0, m.title) }, h = 50, weight = 1f); put(ctx.vLine("plus", "Salvar") { MSheets.name(ctx, "Salvar a playlist", m.title) { MLib.addList(it, m.songs); ctx.tToast("Salva na sua biblioteca") } }, h = 50, weight = 1f, l = 9) }, MATCH, t = 14)
                    put(ctx.vLine("vshuffle", "Montar outra versão") { wishTurn++; ask(wished) }, MATCH, 48, t = 9) }, 18))
                m.songs.forEachIndexed { i, s -> out += TItem.Track(s) { host?.play(m.songs, i, m.title) } } }
            wished.isNotEmpty() && (wishBad || wishTurn > 0 || job != null) && !wishing && job?.isCompleted == true -> out += TItem.Block(pad(ctx.vEmpty("search", if (wishBad) "Não carregou agora" else "Não achei nada pra esse pedido", if (wishBad) "Confere a internet e tenta de novo." else "Tenta com menos palavras, tipo o estilo ou o clima."), 16))
            else -> { out += head("Pra começar"); out += TItem.Block(TFlow(ctx, 9).apply { padDp(18, 0, 18, 0); listOf("Pagode anos 90", "Funk pra treinar, 45 minutos", "Sertanejo sem sofrência", "Rap nacional", "Louvor pra orar", "Piseiro pra faxina", "MPB calma pra dormir").forEach { n -> addView(ctx.vChip(n, false) { wishField?.input?.setText(n); wished = n; wishTurn = 0; ask(n) }) } })
                out += TItem.Block(note("O Vibe entende o pedido e procura no YouTube Music. Pra falar, usa o reconhecimento de voz do Google do seu celular.")) }
        }
        list?.show(out)
    }

    // ---- Trazer do Spotify
    private class Come(val line: VSpot.Line, var song: Song? = null, var state: Int = 0)
    private var spotName = ""; private var coming2: List<Come>? = null; private var spotBusy = false
    private val spotFile = registerForActivityResult(ActivityResultContracts.GetContent()) { u -> val c = ctx.applicationContext; if (u != null) viewLifecycleOwner.lifecycleScope.launch {
        val t = withContext(Dispatchers.IO) { runCatching { c.contentResolver.openInputStream(u)!!.use { i -> i.readNBytesUpTo(3_000_000).toString(Charsets.UTF_8) } }.getOrNull() }?.takeIf { '\u0000' !in it }.orEmpty(); val l = VSpot.read(t); if (l.isEmpty()) c.tToast("Não achei músicas nesse arquivo") else fetch("Do Spotify", l) } }
    private fun fetch(name: String, l: List<VSpot.Line>) {
        spotName = name; val all = l.map { Come(it) }; coming2 = all; draw(); list?.scrollToPosition(0); job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch { val gate = kotlinx.coroutines.sync.Semaphore(3)
            all.map { c -> launch { gate.acquire(); try { val r = tTry { VSpot.match(c.line) }; c.song = r.getOrNull(); c.state = if (r.isFailure) 3 else if (c.song == null) 2 else 1 } finally { gate.release() }; if (all.indexOf(c) % 4 == 0 || all.none { it.state == 0 }) draw() } }.forEach { it.join() }; draw() } }
    private fun spot() {
        val l = coming2
        if (l == null) { val clip = { (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty() }
            page(keep("sph") { ctx.vHead("Trazer do Spotify") { onBack() } }, say("Sua playlist do Spotify vira uma playlist do Vibe. Não precisa entrar na conta."),
                if (spotBusy) keep("w") { TSkeleton(ctx) } else ctx.vList {
                    vIt("share", "Colar o link da playlist", "No Spotify: Compartilhar > Copiar link. Depois toca aqui") { val t = clip(); if (com.github.libretube.helpers.VOff.on) ctx.tToast("Desliga o modo sem internet primeiro") else if (!VSpot.isLink(t) && !TDemo.on) ctx.tToast("Copia primeiro o link da playlist no Spotify") else { spotBusy = true; draw(); viewLifecycleOwner.lifecycleScope.launch {
                        val r = tTry { VSpot.open(t) }; spotBusy = false; val b = r.getOrNull(); if (b == null || b.lines.isEmpty()) { draw(); ctx.tToast("O Spotify não abriu essa playlist. Ela precisa ser pública") } else { if (b.lines.size >= 100) ctx.tToast("O link mostra só as 100 primeiras"); fetch(b.name, b.lines) } } } }
                    vIt("list", "Colar uma lista de músicas", "Uma por linha: Artista - Música") { val t = clip(); val n = if (VSpot.isLink(t)) emptyList() else VSpot.read(t); if (n.isEmpty()) ctx.tToast("Copia primeiro a lista com as músicas") else MSheets.ask(ctx, if (n.size == 1) "Procurar 1 música?" else "Procurar ${n.size} músicas?", "A primeira é ${n[0].title}.", "Procurar") { fetch("Do Spotify", n) } }
                    vIt("navDown", "Escolher um arquivo", "O .csv do site Exportify, bom pra playlist com mais de 100") { runCatching { spotFile.launch("*/*") }.onFailure { ctx.tToast("O celular não abriu a escolha de arquivo") } } },
                note("A playlist precisa ser pública no Spotify. Pelo link vêm só as 100 primeiras, porque a página deles não mostra mais. As curtidas não têm link: passa elas pra uma playlist antes."))
            return }
        val wait = l.count { it.state == 0 }; val yes = l.filter { it.state == 1 }; val no = l.count { it.state == 2 }; val mute = l.count { it.state == 3 }
        val out = mutableListOf<TItem>(TItem.Block(keep("sph2") { ctx.vHead("Playlist encontrada") { coming2 = null; job?.cancel(); draw() } }), TItem.Block(say("$spotName: ${l.size} músicas." + (if (wait > 0) " Procurando, faltam $wait…" else " Achei ${yes.size}.") + (if (no > 0) " $no não achei." else "") + if (mute > 0) " $mute não responderam." else "")),
            TItem.Block(pad(MSheets.white(ctx, if (wait > 0) "Procurando…" else if (yes.isEmpty()) "Voltar" else "Salvar com ${yes.size} músicas") { if (wait > 0) ctx.tToast("Espera terminar de procurar") else if (yes.isEmpty()) { coming2 = null; draw() } else MSheets.name(ctx, "Salvar a playlist", spotName) { MLib.addList(it, yes.mapNotNull { x -> x.song }); ctx.tToast("Playlist salva na sua biblioteca"); coming2 = null; host?.pop() } }.apply { minimumHeight = dp(52) }, 8)))
        if (wait == 0 && mute > 0) out += TItem.Block(pad(ctx.vLine("loop", "Tentar as que não responderam") { val again = l.filter { it.state == 3 }; again.forEach { it.state = 0 }; draw(); job = viewLifecycleOwner.lifecycleScope.launch { again.forEach { c -> val r = tTry { VSpot.match(c.line) }; c.song = r.getOrNull(); c.state = if (r.isFailure) 3 else if (c.song == null) 2 else 1; draw() } } }, 4))
        // what wasn't found first, because it is what matters to see
        l.filter { it.state >= 2 }.let { x -> if (wait == 0 && x.isNotEmpty()) { out += head("Ficaram de fora"); x.forEach { c -> out += TItem.Block(ctx.row { padDp(18, 7, 18, 7); put(ctx.tIcon("close", 17f, T.MUT2), 17, 17, r = 14); put(ctx.col { put(ctx.tText(c.line.title, 14.5f, 700, lines = 1), MATCH); put(ctx.tText(c.line.artist, 12.5f, 600, T.MUT, 1), MATCH, t = 1) }, weight = 1f) }) } } }
        val s = yes.mapNotNull { it.song }; if (s.isNotEmpty()) { out += head("Vão entrar"); s.forEachIndexed { i, x -> out += TItem.Track(x) { host?.play(s, i, spotName) } } }
        list?.show(out)
    }

    private fun local() {
        val t = title("Música local", "Arquivos de música que já estão no seu celular.")
        if (!VLocal.allowed(ctx)) { show(t, ctx.emptyBlock("Precisa da sua permissão", "O Vibe só lê os arquivos de áudio. Nada sai do celular.", "Permitir") { ask.launch(VLocal.permission) }); return }
        if (local.isEmpty()) { val c = ctx.applicationContext; viewLifecycleOwner.lifecycleScope.launch { local = withContext(Dispatchers.IO) { VLocal.load(c) }
            if (list == null) return@launch
            if (local.isEmpty()) show(t, pad(ctx.vEmpty("folder", "Nenhuma música no celular", "Quando tiver arquivos de áudio na memória, eles aparecem aqui."), 16)) else songs(t, local, "Música local") }; show(t) } else songs(t, local, "Música local")
    }
    private fun songs(t: View, l: List<Song>, from: String) {
        val out = mutableListOf<TItem>(TItem.Block(keep("back") { ctx.vBack { onBack() } }), TItem.Block(t), TItem.Block(ctx.row { padDp(18, 14, 18, 8); put(ctx.vRed("play", "Tocar tudo") { host?.play(l, 0, from) }, h = 52, weight = 1.35f); put(ctx.vLine("vshuffle", "Aleatório") { host?.play(l, 0, from, shuffled = true) }, h = 52, weight = 1f, l = 10) }))
        l.forEachIndexed { i, s -> out += TItem.Track(s) { host?.play(l, i, from) } }; list?.show(out)
    }

    private fun widget() = page(keep("wh") { ctx.vHead("Widgets") { onBack() } }, say("Pra tela inicial do celular. Toca num pra colocar."),
        ctx.vList { listOf(Triple("widget", "Grande", "O que está tocando e o que ficou pela metade"), Triple("music", "Faixa", "O que está tocando, com os botões"), Triple("disc", "Só a capa", "Quadrado, com o play"), Triple("all", "Atalhos", "Buscar, baixados, playlists e timer"),
            Triple("playlist", "Minha playlist", "Um quadrado pra cada playlist"), Triple("play", "Vídeos novos", "Dos canais em que você é inscrito"), Triple("podcasts", "Episódios novos", "Dos programas que você segue"), Triple("alarm", "Despertador", "O próximo, com o botão de ligar"))
            .forEachIndexed { i, (icon, t, sub) -> vIt(icon, t, sub, context.tIcon("plus", 20f, T.MUT, 2f).apply { minimumWidth = dp(20); minimumHeight = dp(20) }) { val m = android.appwidget.AppWidgetManager.getInstance(ctx)
                if (m.isRequestPinAppWidgetSupported && runCatching { m.requestPinAppWidget(android.content.ComponentName(ctx, VWidget.all[i]), null, null) }.getOrDefault(false)) ctx.tToast("Confirma na janela do celular") else ctx.tToast("Segura a tela inicial, toca em Widgets e procura Vibe") } } },
        note("Se a janela não aparecer (acontece em alguns Xiaomi), segura um espaço vazio da tela inicial, toca em Widgets e procura Vibe. A letra dos widgets é a do celular, porque o Android não deixa usar a do app."))

    // ---- Procurar só no que é seu
    private var ask2 = ""; private var box: View? = null
    private fun mine() {
        val top = box ?: ctx.col { put(ctx.vHead("Procurar no que é seu") { onBack() }, MATCH); put(MField(ctx, "Música, artista ou playlist") { ask2 = it; if (list != null) mine() }, MATCH, 52, l = 18, t = 12, r = 18, b = 6) }.also { box = it }
        fun f(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
        val q = f(ask2.trim())
        val s = MLib.saved; val all = (s.likes + MApi.account.likes + s.lists.flatMap { it.songs } + MLib.downloads.values + MLib.recent).distinctBy { it.id }
        val out = mutableListOf<TItem>(TItem.Block(top)); val songs = all.filter { q.isEmpty() || q in f(it.title + " " + it.artist + " " + it.album.orEmpty()) }.take(if (q.isEmpty()) 30 else 80)
        val cards = if (q.isEmpty()) emptyList() else (MusicLibraryFragment.playlists() + (s.albums + MApi.account.albums).distinctBy { it.id } + MusicLibraryFragment.artists()).filter { q in f(it.title + " " + it.sub) }.take(8)
        cards.forEach { c -> out += TItem.Lib(c.title, c.sub, c.art, c.kind == "artist") { open(c) } }
        if (songs.isNotEmpty()) { out += head(if (q.isEmpty()) "Curtidas, playlists, baixadas e recentes" else "Músicas"); songs.forEachIndexed { i, x -> out += TItem.Track(x) { host?.play(songs, i, "Sua biblioteca") } } }
        if (songs.isEmpty() && cards.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("search", if (q.isEmpty()) "Sua biblioteca está vazia" else "Nada seu com \"${ask2.trim()}\"", "Aqui só entra o que você curtiu, salvou, baixou ou ouviu."), 20))
        list?.show(out)
    }

    // ---- Seus momentos
    private fun moments() {
        val l = VMoments.all; val out = mutableListOf<TItem>(TItem.Block(keep("mh") { ctx.vHead("Seus momentos") { onBack() } }))
        if (l.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("bookmark", "Nenhum momento marcado", "Ouvindo um episódio, toca em Marcar momento e ele fica guardado aqui."), 30))
        l.groupBy { it.ep.id }.values.forEach { g -> val e = g[0].ep; out += TItem.Block(pad(ctx.col { background = shape(T.V1, dp(24).toFloat()); padDp(14, 14, 6, 8)
            put(ctx.row { put(MCover(ctx, 12f).apply { set(e.art ?: e.showArt) }, 46, 46, r = 12); put(ctx.col { put(ctx.tText(e.title, 14.5f, 800, lines = 2, lineHeight = 1.25f), MATCH); put(ctx.tText(e.showTitle, 12.5f, 600, T.MUT, 1), MATCH, t = 2) }, weight = 1f, r = 8) }, MATCH, b = 6)
            g.sortedBy { it.ms }.forEach { m -> put(ctx.row { put(ctx.row { minimumHeight = dp(46); put(ctx.tText(TFmt.time(m.ms / 1000), 13f, 900, T.ACC, 1), 62); put(ctx.tText(m.note.ifEmpty { "Sem nome" }, 14.5f, 700, if (m.note.isEmpty()) T.MUT else T.TXT, 2), weight = 1f); contentDescription = "Ouvir o momento " + m.note.ifEmpty { TFmt.time(m.ms / 1000) }; tap { VMoments.go(ctx, m) } }, weight = 1f)
                put(ctx.tIcon("dots", 19f, T.MUT2).apply { contentDescription = "Opções do momento"; tap { VMoments.menu(ctx, m) } }, 44, 44) }, MATCH) } }, 12)) }
        list?.show(out)
    }

    // ---- Sua playlist, que se monta sozinha
    private var made: List<Episode>? = null
    private fun auto() {
        fun again() { made = null; draw() }
        if (made == null) { job?.cancel(); job = viewLifecycleOwner.lifecycleScope.launch { made = tTry { VAuto.build() }.getOrDefault(emptyList()); draw() } }
        val l = made; val f = PLib.follows
        val out = mutableListOf<TItem>(TItem.Block(keep("xmh") { ctx.vHead("Sua playlist") { onBack() } }), TItem.Block(say("Ela se monta sozinha com os episódios novos de quem você segue, sem repetir o que você já ouviu.")),
            TItem.Block(ctx.vList {
                fun pick(t: String, names: List<String>, now: Int, act: (Int) -> Unit) { put(context.tText(t, 14.5f, 800), MATCH, t = 13, b = 9); put(context.vSeg(names, now) { act(it); again() }, MATCH, b = 5) }
                val d = listOf(3, 7, 14, 0); pick("Episódios de até", listOf("3 dias", "1 semana", "2 semanas", "Tudo"), d.indexOf(VAuto.days)) { VAuto.days = d[it] }
                val t = listOf(0, 30, 60, 120); pick("Duração", listOf("Qualquer", "30 min", "1 hora", "2 horas"), t.indexOf(VAuto.long)) { VAuto.long = t[it] }
                val n = listOf(1, 2, 5); pick("Por programa", listOf("Só 1", "Até 2", "Até 5"), n.indexOf(VAuto.each)) { VAuto.each = n[it] }
                vIt("podcasts", "Programas", if (f.isEmpty()) "Você ainda não segue nenhum" else "${f.count { it.id !in VAuto.out }} de ${f.size} entram") { if (f.isNotEmpty()) { val s = TSheet(ctx); s.title("Quem entra"); s.body.put(ctx.vList { f.forEach { x -> vSw("podcasts", x.title, on = x.id !in VAuto.out) { on -> VAuto.out = if (on) VAuto.out - x.id else VAuto.out + x.id } } }, MATCH); s.setOnDismissListener { if (list != null) again() }; s.show() } }
            }))
        if (l == null) out += TItem.Block(keep("w") { TSkeleton(ctx) })
        else if (l.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("podcasts", "Nada pra montar agora", if (f.isEmpty()) "Segue um programa e volta aqui." else "Aumenta os dias ou a duração."), 16))
        else { out += TItem.Block(pad(ctx.vRed("play", "Tocar tudo") { VAuto.play(ctx, l) }.apply { minimumHeight = dp(52) }, 16, 8)); l.forEach { out += TItem.Ep(it, "Sua playlist") } }
        list?.show(out)
    }

    // ---- Fones e Bluetooth
    private val nearby = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) ctx.tToast("Sem essa permissão o celular não avisa quando um fone conecta"); draw() }
    private fun blue() {
        val a = requireActivity() as com.github.libretube.ui.base.BaseActivity; val l = VBlue.known; val now = VBlue.now
        page(keep("blh") { ctx.vHead("Fones e Bluetooth") { onBack() } }, say("O que o Vibe faz quando um fone, caixa ou carro conecta, e o som de cada um."),
            if (VBlue.allowed(ctx)) null else FrameLayout(ctx).apply { put(ctx.vList { vIt("info", "Falta uma permissão", "O Android só avisa que um aparelho conectou se você deixar o Vibe ver os dispositivos próximos") { if (android.os.Build.VERSION.SDK_INT >= 31) nearby.launch(android.Manifest.permission.BLUETOOTH_CONNECT) } }, MATCH, WRAP, b = 12) },
            ctx.vList { put(ctx.tText("Quando conectar um Bluetooth", 15f, 800), MATCH, t = 14, b = 10); val box = FrameLayout(context); fun seg() { box.removeAllViews(); box.put(context.vSeg(listOf("Nada", "Perguntar", "Continuar"), VBlue.general) { VBlue.general = it; seg() }, MATCH) }; seg(); put(box, MATCH, b = 6)
                put(ctx.tText("Continuar toca sozinho de onde parou, música ou podcast, até com o app fechado.", 12.5f, 600, T.MUT, lineHeight = 1.4f), MATCH, b = 12)
                vSw("vol", "Pausar no volume zero", "Aumentou de novo, volta sozinho", VBlue.muteStop) { VBlue.muteStop = it }
                vSw("eq", "Um som pra cada", "Cada fone guarda o próprio equalizador. Desligado, vale o mesmo pra todos", VBlue.each) { VBlue.each = it }
                vIt("sliders", "Equalizador", if (VBlue.each) "Agora: " + (VBlue.eqName ?: "") else V.preset) { host?.page("extras") } },
            if (l.isEmpty()) note("Os aparelhos aparecem aqui depois que conectam uma vez com o Vibe aberto.") else group("Já conectados") { l.forEach { o -> vIt(if (o.blue) "podcasts" else "music", o.name + if (o.id == now?.id) " · agora" else "",
                listOfNotNull(if (!o.blue) "Com fio" else if (o.mode < 0) "Igual ao geral" else VBlue.modes[o.mode], if (VBlue.each && o.eq != null) "som próprio" else null).joinToString(" · ")) { device(o) } } },
            if (VNotice.xiaomi) group("No Xiaomi") { vIt("gear", "Início automático", "Sem ele, o celular pode não acordar o Vibe quando o fone conecta") { VNotice.background(a) } } else null)
    }
    private fun device(o: VOut) { val s = TSheet(ctx); s.title(o.name); val g = MSheets.group(s)
        with(MSheets) { if (o.blue) (listOf("Igual ao geral") + VBlue.modes).forEachIndexed { i, t -> g.item(listOf("gear", "ban", "words", "play")[i], t, "", o.mode == i - 1) { s.dismiss(); VBlue.mode(o.id, i - 1) } }
            g.item("trash", "Esquecer", "Apaga o som e a escolha dele") { s.dismiss(); VBlue.forget(o.id) } }
        s.show() }

    // ---- Vem aí
    private var coming: List<MApi.Soon>? = null
    private fun soon() {
        if (coming == null) viewLifecycleOwner.lifecycleScope.launch { val r = tTry { VSoon.load() }; coming = r.getOrDefault(emptyList()); failed = r.isFailure; draw() }
        val l = coming
        page(keep("snh") { ctx.vHead("Vem aí") { onBack() } }, say("Lançamentos com data marcada, dos artistas que você segue ou mais ouve."),
            if (l == null) keep("w") { TSkeleton(ctx) } else if (l.isEmpty()) pad(ctx.vEmpty("disc", if (failed) "Não respondeu agora" else "Nada marcado por enquanto", if (failed) "Confere a internet e tenta mais tarde." else "Quando um artista seu marcar a data de um álbum ou single, aparece aqui."), 16)
            else ctx.vList { l.forEach { x -> vIt("disc", x.title, "${x.artist} · ${x.kind} · ${VSoon.day(x.day)}") { MusicSearchFragment.pending = x.artist; host?.tab(R.id.musicSearchFragment) } } },
            note("As datas vêm do MusicBrainz, um cadastro aberto feito por voluntários. Pode faltar lançamento, principalmente brasileiro."))
    }

    // ---- Despertador
    private var edit: VWake? = null
    private fun alarms() {
        val e = edit; if (e != null) { wake(e); return }
        val l = VAlarm.list; val a = requireActivity() as com.github.libretube.ui.base.BaseActivity
        page(keep("ah") { ctx.vHead("Despertador") { onBack() } }, say("Acorda com a sua música ou podcast."),
            VSource.blocks(a).takeIf { it.isNotEmpty() && l.isNotEmpty() }?.let { b -> FrameLayout(ctx).apply { put(ctx.vList { b.forEach { (t, s, f) -> vIt("info", t, s) { f() } } }, MATCH, WRAP, b = 12) } },
            ctx.col { padDp(18, 0, 18, 0); l.forEach { w -> put(ctx.row { background = shape(T.V1, dp(24).toFloat()); padDp(16, 13, 16, 13)
                put(ctx.col { put(ctx.tText(w.clock, 38f, 900, if (w.on) T.TXT else T.MUT2, 1, tracking = -1f), MATCH); put(ctx.tText(w.when_() + (if (w.on) " · em " + VAlarm.left(w.next()) else ""), 12.5f, 600, T.MUT, 1), MATCH, t = 2); put(ctx.tText(w.title, 12.5f, 600, T.MUT, 1), MATCH, t = 1)
                    contentDescription = "Mudar o despertador das ${w.clock}"; tap { edit = w; draw(); list?.scrollToPosition(0) } }, weight = 1f, r = 12)
                put(TToggle(ctx).apply { set(w.on, false); contentDescription = "Despertador das ${w.clock}, " + if (w.on) "ligado" else "desligado"; tap { VAlarm.set(ctx, w.copy(on = !w.on)); if (!w.on) ctx.tToast("Toca em " + VAlarm.left(w.next())) } }) }, MATCH, b = 10) } },
            pad(ctx.vLine("plus", "Novo despertador") { val f = VAlarm.fresh(); edit = suggestions(f).firstOrNull()?.let { x -> f.copy(title = x.title, sub = x.sub, art = x.art, songs = x.songs, show = x.show, mix = x.mix) } ?: f; draw(); list?.scrollToPosition(0) }.apply { minimumHeight = dp(54) }, 6),
            if (l.isEmpty()) null else FrameLayout(ctx).apply { put(ctx.vList {
                vIt("play", "Testar", "Toca daqui a 10 segundos. Pode apagar a tela") { VAlarm.soon()?.let { VAlarm.nap(ctx, it.id, 10_000, test = true); ctx.tToast("Toca em 10 segundos") } }
                if (VNotice.saving(ctx) || VNotice.xiaomi) vIt("gear", "Deixar tocar com o Vibe fechado", if (VNotice.xiaomi) "Início automático e bateria, nos ajustes do Xiaomi" else "Ajuste de bateria do celular") { VNotice.background(a) } }, MATCH, WRAP, t = 14) },
            note("Funciona com o Vibe fechado, mas não com o celular desligado. Se o celular reiniciar de noite, precisa ser desbloqueado uma vez. Testa num dia sem compromisso antes de confiar nele."))
    }
    private fun wake(w: VWake) {
        fun up(x: VWake) { edit = x; draw() }
        fun num(t: String, say: String, d: (Int) -> Unit) = ctx.col { gravity = Gravity.CENTER_HORIZONTAL; fun b(i: String, k: Int) = ctx.tIcon(i, 20f).apply { background = shape(T.V1, dp(99).toFloat()); contentDescription = (if (k > 0) "Mais " else "Menos ") + say; tap { d(k) } }
            put(b("plus", 1), 92, 44); put(ctx.tText(t, 62f, 900, lines = 1, tracking = -2f).apply { gravity = Gravity.CENTER }, 104); put(b("minus", -1), 92, 44) }
        val opts = suggestions(w)
        page(ctx.vHead(if (VAlarm.list.any { it.id == w.id }) "Mudar despertador" else "Novo despertador") { onBack() },
            ctx.row { gravity = Gravity.CENTER; padDp(18, 10, 18, 14); put(num("%02d".format(w.h), "uma hora") { up(w.copy(h = (w.h + it + 24) % 24)) }); put(ctx.tText(":", 50f, 900, T.MUT2, 1), l = 4, r = 4); put(num("%02d".format(w.m), "cinco minutos") { up(w.copy(m = ((w.m / 5 * 5 + if (it > 0) 5 else if (w.m % 5 > 0) 0 else -5) + 60) % 60)) })
                contentDescription = "Hora"; },
            ctx.row { padDp(18, 0, 18, 0); listOf("D", "S", "T", "Q", "Q", "S", "S").forEachIndexed { i, t -> if (i > 0) put(View(ctx), h = 1, weight = 1f); val on = w.has(i)
                put(ctx.tText(t, 14f, 900, if (on) T.ONT else T.MUT, 1).apply { gravity = Gravity.CENTER; background = oval(if (on) T.ON else T.V1); isSelected = on; contentDescription = VAlarm.names[i] + if (on) ", escolhido" else ""; tap { up(w.copy(days = w.days xor (1 shl i))) } }, 44, 44) } },
            ctx.tText(w.when_() + " · toca em " + VAlarm.left(w.next()), 12.5f, 600, T.MUT).apply { gravity = Gravity.CENTER; padDp(18, 12, 18, 0) },
            group("Acordar com") {
                opts.forEachIndexed { i, x -> if (i > 0) put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1); val on = x.title == w.title && x.sub == w.sub && w.title.isNotEmpty()
                    put(context.row { padDp(0, 9, 0, 9); put(MCover(context, 12f).apply { set(x.art) }, 46, 46, r = 13); put(context.col { put(context.tText(x.title, 15f, 800, lines = 2, lineHeight = 1.25f), MATCH); put(context.tText(x.sub, 12.5f, 600, T.MUT, 1), MATCH, t = 1) }, weight = 1f, r = 10)
                        if (on) put(context.tIcon("check", 20f, T.ACC), 20, 20); contentDescription = x.title + if (on) ", escolhido" else ""; tap { up(w.copy(title = x.title, sub = x.sub, art = x.art, songs = x.songs, show = x.show, mix = x.mix)) } }, MATCH) }
                vIt("search", "Escolher outro", "Playlist, álbum, música ou podcast") { val c = ctx; VSource.pick(c, "Acordar com") { m, s -> viewLifecycleOwner.lifecycleScope.launch { val now = edit ?: w; val x = VSource.into(now, m, s); if (list == null) return@launch
                    if (x == null) c.tToast("Não deu pra abrir isso agora. Confere a internet") else { fav = x; up(x) } } } } },
            group("Como toca") {
                vSw("vol", "Volume subindo aos poucos", "Leva 1 minuto até o volume cheio", w.grow) { edit = edit?.copy(grow = it) }
                vSw("bell", "Vibrar junto", on = w.shake) { edit = edit?.copy(shake = it) }
                put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1); put(context.tText("Soneca: quanto tempo a mais", 15f, 800), MATCH, t = 14, b = 10)
                val naps = listOf(5, 10, 15); put(context.vSeg(naps.map { "$it min" }, naps.indexOf(w.nap)) { up((edit ?: w).copy(nap = naps[it])) }, MATCH, b = 14) },
            note("O volume é o de alarme do celular, não o de música. Sem internet na hora, toca o que está baixado. Se não tiver nada, toca o som de alarme do celular. Nunca fica em silêncio."),
            pad(MSheets.white(ctx, "Salvar") { val x = (edit ?: w).copy(on = true); if (x.title.isEmpty()) ctx.tToast("Escolhe com o que acordar") else { VAlarm.set(ctx, x); val ok = VAlarm.arm(ctx); edit = null; draw(); list?.scrollToPosition(0); val b = VSource.blocks(requireActivity() as com.github.libretube.ui.base.BaseActivity)
                if (!ok || b.isNotEmpty()) MSheets.ask(ctx, b.firstOrNull()?.first ?: "O celular não deixou", b.firstOrNull()?.second ?: "Libera os alarmes do Vibe nos ajustes do celular", "Liberar") { b.firstOrNull()?.third?.invoke() } else ctx.tToast("Toca em " + VAlarm.left(x.next())) } }.apply { minimumHeight = dp(54) }, 18),
            if (VAlarm.list.any { it.id == w.id }) pad(ctx.vLine("trash", "Apagar este despertador") { VAlarm.drop(ctx, w.id); edit = null; draw() }.apply { minimumHeight = dp(52) }, 10) else null)
    }
    private var fav: VWake? = null
    /** what is chosen, what was playing here, the likes and the first program: only what exists */
    private fun suggestions(w: VWake): List<VWake> {
        val p = MLib.place; val likes = (MLib.saved.likes + MApi.account.likes).distinctBy { it.id }; val b = VWake(0)
        return listOfNotNull(w.takeIf { it.title.isNotEmpty() }, fav, p.queue.takeIf { it.size > 1 && !Now.pod }?.let { q -> val n = p.origin.ifEmpty { "O que você ouviu por último" }; b.copy(title = n, sub = "Música · " + MSheets.count(q.size), art = MLib.cover(q[0]), songs = q.take(80), mix = true) },
            likes.takeIf { it.isNotEmpty() }?.let { b.copy(title = "Músicas curtidas", sub = "Playlist · " + MSheets.count(it.size), art = MLib.cover(it[0]), songs = it.take(80), mix = true) },
            PLib.follows.firstOrNull()?.let { s -> b.copy(title = "Último episódio de ${s.title}", sub = "Podcast", art = s.art, show = s) }).distinctBy { it.title + it.sub }.take(4).let { l -> if (l.any { it.songs.isEmpty() && it.show == null }) l else l + b.copy(title = "Som de alarme do celular", sub = "O de sempre, sem música") }
    }

    // ---- Atualização
    private fun update() {
        val a = requireActivity(); val n = VUp.new
        page(keep("uh") { ctx.vHead("Atualização") { onBack() } }, VUp.card(a), FrameLayout(ctx).apply { put(ctx.vList {
            vIt("dlSimple", "Você está no Vibe ${com.github.libretube.BuildConfig.VERSION_NAME}", if (VUp.at == 0L) "Ainda não procurei" else "Procurei " + TFmt.ago(VUp.at), android.widget.Space(context)) {}
            if (n != null && !VUp.card) vIt("newForYou", "Vibe ${n.name} chegou", if (VUp.ready) "Já baixou. Toca pra instalar" else "Toca pra ver o que mudou") { VUp.sheet(a) }
            vIt("search", "Procurar agora") { val c = ctx; if (com.github.libretube.helpers.VOff.none) c.tToast("Sem internet agora") else { c.tToast("Procurando"); viewLifecycleOwner.lifecycleScope.launch { val r = VUp.look(true); if (r == null) c.tToast("Não deu pra procurar agora") else if (!r) c.tToast("Você já está na versão mais nova") else if (list != null) VUp.sheet(a); draw() } } }
            vSw("bell", "Avisar quando sair versão nova", "Só um cartão no Início, sem notificação", VUp.tell) { VUp.tell = it }
            vSw("navDown", "Baixar só no Wi-Fi", on = VUp.wifi) { VUp.wifi = it }
            vIt("list", "O que mudou em cada versão", "Abre a página do Vibe no GitHub") { com.github.libretube.helpers.IntentHelper.openLinkFromHref(ctx, childFragmentManager, "https://github.com/eualexsantos1353-code/lumen-tube/releases") } }, MATCH, WRAP, t = 12) },
            note("Procura quando você abre o Vibe, no máximo uma vez por hora, na página do Vibe no GitHub. Não manda nenhum dado seu. Antes de instalar, o Android sempre pergunta."))
    }

    private fun car() = show(title("Android Auto", "Controlar pelo carro, com botões grandes."),
        ctx.col { padDp(18, 16, 18, 0)
            put(ctx.vText("O que aparece no carro", "Recentes, Biblioteca, Downloads e Podcast, com capa e botões grandes. Dá pra pedir uma música pela voz."), MATCH)
            put(ctx.vText("Antes da primeira vez", "Como o Vibe não vem da Play Store, o Android Auto esconde ele até você liberar:\n\n1. Abre as configurações do Android Auto no celular.\n2. Desce até Versão e toca nela 10 vezes, até ligar o modo de desenvolvedor.\n3. No menu ⋮, abre Configurações do desenvolvedor.\n4. Liga Fontes desconhecidas.\n5. Em Personalizar tela de início, marca o Vibe."), MATCH, t = 14)
            put(ctx.vText("Bom saber", "Essa trava é do Android Auto, não do Vibe. Em alguns carros ele pode continuar escondido mesmo com isso ligado."), MATCH, t = 14) })

    private var pic: Pair<String, android.graphics.Bitmap>? = null
    private fun party() {
        val l = VParty.link
        if (l == null) { show(title("Modo festa", "A galera põe música na sua fila, cada um do seu celular."),
            ctx.col { padDp(18, 16, 18, 0)
                put(ctx.vRed("party", "Começar a festa") { VParty.start()?.let { ctx.tToast(it) } }, MATCH, 54)
                put(ctx.vText("Como funciona", "Aparece um código na tela. Quem estiver no mesmo Wi-Fi que você aponta a câmera, abre a página e escolhe as músicas. Não precisa ter o Vibe nem conta."), MATCH, t = 14); put(ctx.vText("O que eles podem fazer", "Os convidados só procuram e põem música na fila. Eles não veem nada da sua conta, não pausam e não tiram o que está tocando."), MATCH, t = 14) }); return }
        val qr = pic?.takeIf { it.first == l }?.second ?: runCatching { VParty.qr(l, ctx.dp(260)) }.getOrNull()?.also { pic = l to it }
        val add = VParty.added; val g = VParty.guests()
        show(title("Modo festa", if (g == 0) "Ninguém entrou ainda." else if (g == 1) "1 celular na festa." else "$g celulares na festa."),
            ctx.col { gravity = Gravity.CENTER_HORIZONTAL; padDp(18, 18, 18, 0)
                if (qr != null) put(android.widget.ImageView(ctx).apply { setImageBitmap(qr); setBackgroundColor(T.W); round(24f); contentDescription = "Código da festa" }, 260, 260)
                put(ctx.tText("Aponta a câmera, no mesmo Wi-Fi", 15f, 800).apply { gravity = Gravity.CENTER }, MATCH, t = 14)
                put(ctx.tText(l.removePrefix("http://"), 13.5f, 600, T.MUT, 1).apply { gravity = Gravity.CENTER }, MATCH, t = 4)
                put(ctx.row { put(ctx.vLine("share", "Mandar o link") { MSheets.share(ctx, "Põe uma música na minha festa (tem que estar no mesmo Wi-Fi):", l) }, h = 52, weight = 1.2f); put(ctx.vLine("close", "Encerrar") { VParty.stop() }, h = 52, weight = 1f, l = 10) }, MATCH, t = 18) },
            if (add.isEmpty()) null else ctx.col { put(ctx.vSection("Quem pôs o quê"), MATCH); add.take(20).forEach { x -> put(ctx.row { padDp(18, 7, 18, 7); put(ctx.tIcon("music", 19f, T.ACC).apply { background = oval(T.red(0x29)) }, 40, 40, r = 12); put(ctx.col { put(ctx.tText(x.title, 14.5f, 700, lines = 1), MATCH); put(ctx.tText("Pedida por ${x.who}", 12.5f, 600, T.MUT, 1), MATCH, t = 2) }, weight = 1f) }, MATCH) } },
            ctx.vNote("A festa funciona enquanto o Vibe estiver aberto ou tocando. Em alguns Wi-Fi (de hotel, loja ou visitante) os celulares não se enxergam: aí liga o roteador do seu celular e a galera conecta nele. O código muda a cada festa."))
    }

    private fun category() {
        val n = kind.drop(4); val out = mutableListOf<TItem>(TItem.Block(keep("back") { ctx.vBack { onBack() } }), TItem.Block(title(n, "Os podcasts mais ouvidos no Brasil, pela Apple Podcasts.")))
        if (shows.isEmpty()) out += TItem.Block(if (failed) ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Voltar") { onBack() } else keep("w") { TSkeleton(ctx) })
        else { val l = shows; out += TItem.Block(ctx.vCovers(l.map { MCard(it.id, "show", it.title, it.author, it.art) }) { c -> host?.openShow(l.first { it.id == c.id }) }); if (eps.isNotEmpty()) { out += head("Episódios pra começar"); eps.forEach { out += TItem.Ep(it, n) } } }
        list?.show(out)
    }

    private fun all(k: String) {
        val s = MLib.saved; val a = MApi.account
        val (t, l) = when (k) { "device" -> "No dispositivo" to VLocal.albums(VLocal.load(ctx)); "lists" -> "Playlists" to MusicLibraryFragment.playlists(); "albums" -> "Álbuns" to (s.albums + a.albums).distinctBy { it.id }; "artists" -> "Artistas" to MusicLibraryFragment.artists(); else -> "Inscrições" to VSubs.list }
        val x = l.take(shown)
        show(title(t, when (k) { "device" -> "Álbuns que já estão no seu celular."; "subs" -> "Canais que você segue no YouTube."; else -> "${l.size} no total" }),
            if (k == "lists") pad(ctx.vLine("plus", "Nova playlist") { MSheets.name(ctx, "Nova playlist", "") { MLib.createList(it) } }.apply { minimumHeight = dp(52) }, 14) else null,
            if (l.isEmpty()) pad(ctx.vEmpty("music", "Nada aqui ainda", "Quando você salvar, aparece aqui."), 16) else ctx.vCovers(x.map { if (k == "subs") it.copy(kind = "artist") else it }, k != "subs" && k != "artists") { c -> if (k == "subs") com.github.libretube.helpers.NavigationHelper.navigateChannel(cx, c.id) else open(c) },
            if (l.size > shown) FrameLayout(ctx).apply { put(ctx.vChip("Ver mais · ${l.size - shown}", false) { shown += 60; draw() }, WRAP, 46, Gravity.CENTER_HORIZONTAL) } else null)
    }
    companion object { fun args(k: String) = bundleOf("kind" to k) }
}
