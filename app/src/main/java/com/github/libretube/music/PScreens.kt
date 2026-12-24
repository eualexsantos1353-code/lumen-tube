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
    private lateinit var top: LinearLayout; private lateinit var bell: View; private lateinit var panel: LinearLayout; private lateinit var chips: TChips
    private var fresh: List<Episode> = emptyList(); private var hot: List<Episode> = emptyList(); private var cat = 0; private var failed = false; private var busy = false; private var catJob: Job? = null; private var of = ""
    override fun onBack() { activity?.moveTaskToBack(true) }
    override fun build() {
        bell = bell(0, "Episódios novos dos podcasts que você segue") { val on = panel.visibility != View.VISIBLE; panel.visibility = if (on) View.VISIBLE else View.GONE; if (on) { fill(); PLib.seen = System.currentTimeMillis(); host?.askNotices() } }
        top = ctx.vTop("O que você quer ouvir?", "Podcast", false, bell, ctx.themeButton()); host?.let { m -> top.getChildAt(0).holdForMenu(600) { m.switchMode() } }
        panel = ctx.col { visibility = View.GONE; background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(8, 16, 8, 12) }
        chips = TChips(ctx, round = true) { i -> cat = i; hot = emptyList(); trend(); draw() }.apply { set(listOf("Tudo") + PApi.cats.map { it.first }, emptyList(), cat) }
        PLib.changed.observe(viewLifecycleOwner) { val k = PLib.follows.joinToString { it.id }; if (k != of) follows(false); draw() }
        load(false)
    }
    override fun onRefresh() = load(true)
    private fun load(force: Boolean) { follows(force); trend(); draw() }
    private fun follows(force: Boolean) {
        of = PLib.follows.joinToString { it.id }; job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch { val l = PLib.follows; fresh = tTry { if (force) l.take(20).forEach { runCatching { PApi.page(it, true) } }; PApi.latest(l.take(20)) }.getOrDefault(emptyList()).sortedByDescending { it.date }; refresh?.isRefreshing = false; draw() }
    }
    private fun trend() {
        catJob?.cancel(); busy = true; failed = false
        catJob = viewLifecycleOwner.lifecycleScope.launch { val r = tTry { PApi.trending(PApi.cats.getOrNull(cat - 1)?.second) }; busy = false; failed = r.isFailure || r.getOrNull().isNullOrEmpty(); hot = r.getOrDefault(emptyList()); draw() }
    }
    private fun epNews() = PLib.news.filter { it.ep != null }
    private fun fill() {
        panel.removeAllViews(); panel.put(ctx.tText("Episódios novos", 17.5f, 800), l = 10, b = 4)
        val l = epNews().take(10); l.forEach { n -> panel.put(VEpRow(ctx).apply { bind(n.ep!!, "Episódios novos") }, MATCH) }
        if (l.isEmpty()) panel.put(ctx.tText(if (PLib.follows.isEmpty()) "Segue um podcast e os episódios novos dele aparecem aqui." else "Nada novo por enquanto dos seus podcasts.", 14f, 600, lineHeight = 1.5f), MATCH, l = 10, t = 6, r = 10, b = 6)
        panel.put(ctx.tText("Quando um podcast que você segue lançar episódio novo, aparece aqui e chega notificação no celular. O app confere de tempos em tempos em segundo plano, então pode atrasar um pouco.", 12.5f, 600, T.MUT, lineHeight = 1.55f), MATCH, l = 10, t = 8, r = 10)
    }
    private fun draw() {
        if (list == null) return
        count(bell, epNews().count { it.at > PLib.seen })
        val out = mutableListOf<TItem>(TItem.Block(top), TItem.Block(keep("panel") { pad(panel, 16) }))
        val go = PLib.going.take(6)
        out += head("Continuar ouvindo", FROM_PHONE)
        if (go.isEmpty()) out += TItem.Block(keep("nogo") { pad(ctx.vEmpty("podcasts", "Nada pela metade", "Quando você pausar um episódio no meio, ele aparece aqui pra continuar de onde parou.")) })
        else out += TItem.Block(ctx.col { padDp(18, 0, 18, 0); go.forEach { h -> put(ctx.vContinue(h) { Pod.play(h.ep, "Continuar ouvindo"); host?.openPlayer() }, MATCH, b = 10) } })
        out += head("Novos episódios dos seus podcasts")
        if (PLib.follows.isEmpty()) out += TItem.Block(keep("nofol") { pad(ctx.vEmpty("vbell", "Nenhum podcast seguido", "Siga um podcast e os episódios novos dele aparecem aqui.")) })
        else if (fresh.isEmpty()) out += TItem.Block(keep("w1") { ctx.vNote(if (job?.isActive == true) "Buscando…" else "Não carregou agora. Puxa a tela pra tentar de novo.") }) else fresh.take(6).forEach { out += TItem.Ep(it, "Novos episódios") }
        out += TItem.Block(chips); out += head("Em alta", "Apple Podcasts Brasil", top = 14)
        when { hot.isNotEmpty() -> hot.forEachIndexed { i, e -> out += TItem.Ep(e, "Em alta", i + 1) }; busy -> out += TItem.Block(keep("w2") { TSkeleton(ctx) })
            failed -> out += TItem.Block(keep("f") { ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { trend(); draw() } }) }
        out += TItem.Block(keep("foot") { ctx.vNote("Seus podcasts, Baixados, Fila e Histórico moram na Biblioteca.") })
        list?.show(out)
    }
}

// ---------------------------------------------------------------- Podcast: Explorar
class PodExploreFragment : MScreen() {
    override fun build() {
        list?.show(listOf(TItem.Block(ctx.vTop("Explorar", "Escolhe uma categoria pra descobrir podcasts.", true, ctx.themeButton()).also { t -> host?.let { h -> t.getChildAt(0).holdForMenu(600) { h.switchMode() } } }),
            TItem.Block(ctx.vGrid(POD_TINTS) { m -> host?.page("cat:" + m.title) }), TItem.Block(ctx.vNote("Tocando numa categoria abre os podcasts dela."))))
    }
}

// ---------------------------------------------------------------- Podcast: Pesquisar
class PodSearchFragment : MScreen() {
    private var q = ""; private var shows: List<Show> = emptyList(); private var eps: List<Episode> = emptyList(); private var busy = false; private var failed = false; private var hot: List<Episode> = emptyList()
    private lateinit var header: View; private lateinit var field: MField; private lateinit var more: VFind; private lateinit var chips: TChips; private var kind = 0; private val kinds = listOf("Tudo", "Podcasts", "Músicas", "Vídeos")
    override fun build() {
        more = VFind(ctx) { draw() }; field = MField(ctx, "Podcast, música ou vídeo") { if (it != q) { q = it; last = it; look(500) } }
        chips = TChips(ctx, round = true) { i -> kind = i; draw() }.apply { set(kinds, emptyList(), kind) }
        header = ctx.col { put(ctx.vTop("Pesquisar", null, true, ctx.themeButton()), MATCH); put(field, MATCH, 58, l = 18, t = 14, r = 18); put(chips, MATCH) }
        if (last.isNotEmpty()) field.input.setText(last)
        PLib.changed.observe(viewLifecycleOwner) { if (q.length < 2) draw() }
        viewLifecycleOwner.lifecycleScope.launch { hot = tTry { PApi.trending() }.getOrDefault(emptyList()); if (q.length < 2) draw() }
        draw()
    }
    private fun look(ms: Long) {
        job?.cancel(); if (q.length < 2) { more.clear(); busy = false; draw(); return }
        busy = true; failed = false; draw()
        job = viewLifecycleOwner.lifecycleScope.launch { delay(ms); more.ask(this, q, pod = false)
            val a = async { tTry { PApi.search(q) } }; val b = async { tTry { PApi.searchEpisodes(q) } }
            val x = a.await(); val y = b.await(); shows = x.getOrDefault(emptyList()); eps = y.getOrDefault(emptyList()); failed = x.isFailure && y.isFailure; busy = false; draw() }
    }
    private fun draw() {
        val out = mutableListOf<TItem>(TItem.Block(header)); chips.visibility = if (q.length < 2) View.GONE else View.VISIBLE
        fun to(k: Int): () -> Unit = { kind = k; chips.select(k); draw(); list?.scrollToPosition(0) }
        when {
            q.length < 2 -> {
                val r = PLib.searches(true)
                if (r.isNotEmpty()) { out += head("Buscas recentes"); out += TItem.Block(MusicSearchFragment.recents(ctx, r, true) { field.input.setText(it) }) }
                out += head("Categorias"); out += TItem.Block(keep("cats") { TFlow(ctx, 9).apply { padDp(18, 0, 18, 0); PApi.cats.forEach { (n, _) -> addView(ctx.vChip(n, false) { host?.page("cat:$n") }) } } })
                if (hot.isNotEmpty()) { out += head("Em alta", "Apple Podcasts Brasil"); hot.take(5).forEach { out += TItem.Ep(it, "Em alta") } }
            }
            kind > 1 -> { out += if (kind == 2) more.musicRows(true, null) else more.videoRows(true, null); if (out.size == 1) out += TItem.Block(if (busy || more.busy) keep("w") { TSkeleton(ctx) } else pad(ctx.vEmpty("search", "Nada com \"$q\"", "Confere se escreveu certo."), 16)) }
            busy -> out += TItem.Block(keep("w") { TSkeleton(ctx) })
            failed && (kind == 1 || more.nothing) -> out += TItem.Block(ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { look(0) })
            shows.isEmpty() && eps.isEmpty() && (kind == 1 || more.nothing) -> out += TItem.Block(pad(ctx.vEmpty("search", "Nada com \"$q\"", "Tenta o nome do programa ou de quem apresenta."), 16))
            else -> {
                val s = shows; if (s.isNotEmpty()) out += shelf("shows", "Podcasts", null, 136, s.size, { VCard(cx) }) { v, i -> v.bind(s[i].title, s[i].author, s[i].art) { PLib.searched(true, q); field.hideKeys(); host?.openShow(s[i]) } }
                if (eps.isNotEmpty()) { out += head("Episódios"); eps.take(if (kind == 0) 6 else 25).forEach { out += TItem.Ep(it, "Pesquisar") } }
                if (kind == 0) { out += more.musicRows(false, to(2)); out += more.videoRows(false, to(3)) }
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
        top = ctx.vTop("Biblioteca", null, true, ctx.themeButton()).also { t -> host?.let { h -> t.getChildAt(0).holdForMenu(600) { h.switchMode() } } }
        rows = ctx.col { padDp(18, 16, 18, 0); put(ctx.vRow("dlSimple", RED_GRAD, "Downloads", "Vídeos, músicas e podcasts") { DownloadsFragment.filter = "Tudo"; host?.go(R.id.downloadsFragment) }, MATCH) }
        PLib.changed.observe(viewLifecycleOwner) { draw() }
        job = viewLifecycleOwner.lifecycleScope.launch { tTry { PApi.account() }; draw() }
        draw()
    }
    private fun draw() {
        if (list == null) return
        val out = mutableListOf<TItem>(TItem.Block(top), TItem.Block(rows))
        val f = PLib.follows; val own = PApi.own
        fun none(k: String, i: String, t: String, s: String) { out += TItem.Block(keep(k) { pad(ctx.vEmpty(i, t, s)) }) }
        if (f.isNotEmpty() || own.isEmpty()) { if (f.isEmpty()) { out += head("Seus podcasts", FROM_PHONE); none("n1", "podcasts", "Nenhum podcast ainda", "Procura um programa e toca em Seguir.") } else out += shelf("f", "Seus podcasts", FROM_PHONE, 136, f.size, { VCard(cx) }) { v, i -> v.bind(f[i].title, f[i].author, f[i].art) { host?.openShow(f[i]) } } }
        if (own.isNotEmpty()) out += shelf("own", "Podcasts", FROM_ACCOUNT, 136, own.size, { VCard(cx) }) { v, i -> v.bind(own[i].title, own[i].author, own[i].art) { host?.openShow(own[i]) } }
        out += head("Baixados"); val d = PLib.downloads.values.toList().reversed()
        if (d.isEmpty()) none("n2", "dlSimple", "Nada baixado", "Baixa um episódio e ouve sem internet.") else d.take(5).forEach { out += TItem.Ep(it.ep, "Baixados") }
        out += head("Fila"); val q = PLib.queue
        if (q.isEmpty()) none("n3", "list", "Fila vazia", "Adicione episódios à fila pra continuarem depois do que está tocando.") else q.forEach { out += TItem.Ep(it, "Fila") }
        out += head("Histórico de episódios", FROM_PHONE); val h = PLib.heard
        if (h.isEmpty()) none("n4", "clock", "Nenhum episódio ouvido", "O que você ouvir aparece aqui.") else h.take(20).forEach { out += TItem.Ep(it.ep, "Histórico") }
        list?.show(out)
    }
}

// ---------------------------------------------------------------- o programa
class PodShowFragment : MScreen() {
    private lateinit var show: Show; private var page: PPage? = null; private var error = false; private var shown = 40
    private lateinit var face: VThisIs; private lateinit var under: LinearLayout
    override fun onCreate(s: Bundle?) { super.onCreate(s); show = Json.decodeFromString(requireArguments().getString("show")!!) }
    override fun onBack() { host?.pop() }
    override fun build() {
        face = VThisIs(ctx); under = ctx.col { padDp(18, 0, 18, 0) }
        PLib.changed.observe(viewLifecycleOwner) { drawUnder() }
        if (page == null) load(); draw()
    }
    private fun load() { error = false; viewLifecycleOwner.lifecycleScope.launch { val r = tTry { PApi.page(show) }; page = r.getOrNull(); error = r.isFailure; draw() } }
    private var sig = ""
    private fun drawUnder() {
        val p = page; val s = p?.show ?: show; val f = PLib.follow(s.id); val k = "$f${p?.eps?.size}"; if (k == sig && under.childCount > 0) return; sig = k
        under.removeAllViews()
        if (s.own) under.put(ctx.vBadge(FROM_ACCOUNT), t = 10)
        if (!p?.desc.isNullOrBlank()) under.put(ctx.vText("Sobre", p!!.desc), MATCH, t = 14)
        under.put(ctx.row { if (!p?.eps.isNullOrEmpty()) put(ctx.vRed("play", "Ouvir o mais novo") { Pod.play(p!!.eps.first(), s.title); host?.openPlayer() }, h = 52, weight = 1.35f, r = 10)
            put(ctx.vLine(null, if (f != null) "Seguindo" else "Seguir", f != null) { PLib.toggleFollow(ctx, s); if (PLib.follow(s.id) != null) { host?.askNotices(); p?.let { PLib.known = PLib.known + ("p" + s.id to it.eps.take(60).map { e -> e.id }) } } }, h = 52, weight = 1f) }, MATCH, t = 18)
        if (f != null) under.put(ctx.vOptCard {
            vSwitch("Avisar de episódio novo", "Notificação no celular quando sair episódio novo deste programa", f.notify) { on -> PLib.follow(s.id)?.let { PLib.update(it.copy(notify = on)) } }
            vSwitch("Baixar sozinho no Wi-Fi", "Episódio novo baixa sozinho quando você estiver no Wi-Fi", f.auto) { on -> PLib.follow(s.id)?.let { PLib.update(it.copy(auto = on)) } }
            put(ctx.tText("O app confere de tempos em tempos em segundo plano, então o aviso e o download podem atrasar um pouco.", 12.5f, 600, T.MUT, lineHeight = 1.55f), MATCH, b = 8) }, MATCH, t = 12)
    }
    private fun draw() {
        val p = page; val s = p?.show ?: show
        face.bind(listOf("Podcast", s.genre).filter { it.isNotEmpty() }.joinToString(" • "), s.title, listOf(s.author, if (p != null) "${p.eps.size}${if (p.eps.size >= 400) "+" else ""} episódios" else "").filter { it.isNotEmpty() }.joinToString(" • "), s.art); drawUnder()
        val out = mutableListOf<TItem>(TItem.Block(keep("back") { ctx.vBack { onBack() } }), TItem.Block(keep("face") { pad(face.view, 14) }), TItem.Block(under))
        if (p == null) out += TItem.Block(if (error) ctx.emptyBlock("Não carregou agora", "O programa pode estar fora do ar. Tenta de novo.", "Tentar de novo") { load(); draw() } else keep("w") { TSkeleton(ctx) })
        else { out += head("Episódios"); p.eps.take(shown).forEach { out += TItem.Ep(it, s.title) }
            if (p.eps.isEmpty()) out += TItem.Block(pad(ctx.vEmpty("podcasts", "Nenhum episódio", "Este programa não publicou episódios abertos.")))
            if (p.eps.size > shown) out += TItem.Block(FrameLayout(ctx).apply { put(ctx.vChip("Ver mais · ${p.eps.size - shown}", false) { shown += 60; draw() }, WRAP, 46, Gravity.CENTER_HORIZONTAL, t = 12) }) }
        list?.show(out)
    }
    companion object { fun args(s: Show) = bundleOf("show" to Json.encodeToString(s)) }
}

// ---------------------------------------------------------------- Sua conta, Configurações, Equalizador, Retrospectiva, Ver tudo…
class VibePageFragment : MScreen() {
    private val kind get() = requireArguments().getString("kind")!!
    private var local: List<Song> = emptyList(); private var shows: List<Show> = emptyList(); private var eps: List<Episode> = emptyList(); private var shown = 40; private var failed = false
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { draw() }
    override fun onBack() { host?.pop() }
    /** coming back from the phone's settings, what changed there shows */
    private var blocked = false
    override fun onPause() { blocked = !VNotice.allowed(ctx); super.onPause() }
    override fun onResume() { super.onResume(); if (kind == "config" && blocked && VNotice.allowed(ctx)) draw() }
    override fun build() {
        if (kind.startsWith("cat:")) { val g = PApi.cats.firstOrNull { it.first == kind.drop(4) }?.second
            job = viewLifecycleOwner.lifecycleScope.launch { val r = tTry { PApi.top(g) }; shows = r.getOrDefault(emptyList()); failed = r.isFailure; draw(); eps = tTry { PApi.trending(g, 6) }.getOrDefault(emptyList()); draw() } }
        if (kind == "party") VParty.changed.observe(viewLifecycleOwner) { draw() }
        if (kind == "all:lists") MLib.changed.observe(viewLifecycleOwner) { draw() }
        if (kind.startsWith("all:")) viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.loadAccount(false, full = true) }; draw() }
        draw()
    }
    private fun show(vararg v: View?) = list?.show(listOf(TItem.Block(keep("back") { ctx.vBack { onBack() } })) + v.filterNotNull().map { TItem.Block(it) })
    private fun title(t: String, sub: String? = null) = ctx.col { padDp(18, 4, 18, 0); put(ctx.tText(t, 27f, 800, tracking = -.5f, lineHeight = 1.15f), MATCH); if (sub != null) put(ctx.tText(sub, 13f, 500, T.MUT, lineHeight = 1.5f), MATCH, t = 4) }
    private fun group(t: String, f: LinearLayout.() -> Unit) = ctx.col { put(ctx.vSection(t, top = 24), MATCH); put(ctx.vOptCard(f), MATCH, l = 18, r = 18) }

    private fun draw() {
        if (list == null) return
        when {
            kind == "account" -> account(); kind == "config" -> config(); kind == "eq" -> eq(); kind == "player" -> player(); kind == "retro" -> retro(); kind == "local" -> local(); kind == "widget" -> widget(); kind == "car" -> car(); kind == "party" -> party()
            kind.startsWith("cat:") -> category(); kind.startsWith("all:") -> all(kind.drop(4))
        }
    }

    private fun account() {
        val on = TubioAccount.isLoggedIn || TDemo.on
        show(title("Sua conta", "Um login só, o mesmo do modo Vídeo."),
            ctx.col { padDp(18, 14, 18, 0); put(ctx.vRow("person", RED_GRAD, if (on) TubioAccount.name.ifEmpty { if (TDemo.on) "Alexsandro" else "Conta conectada" } else "Entrar com a conta do YouTube", if (on) "Conta, histórico, tempo de tela e sair" else "Com o código, igual na TV") { host?.go(R.id.libraryFragment) }, MATCH)
                put(ctx.vText("De onde vem cada coisa", "Na Música: Recentes, Playlists e Artistas. No Podcast: os podcasts salvos na conta. Esses trazem o selo \"da sua conta\" e são só leitura — o Vibe não curte, não comenta e não mexe nas suas playlists por você. O resto é montado no app, neste celular."), MATCH, t = 14) },
            ctx.vSection("Extras"), ctx.col { padDp(18, 0, 18, 0); put(ctx.vRow("car", RED_GRAD, "Modo carro", "Botões bem grandes, sem olhar muito") { host?.car() }, MATCH, b = 10); put(ctx.vRow("party", VIOLET_GRAD, "Modo festa", "A galera põe música na sua fila") { host?.page("party") }, MATCH, b = 10); put(ctx.vRow("widget", BLUE_GRAD, "Widget na tela inicial", "Dar play sem abrir o app") { host?.page("widget") }, MATCH); put(ctx.vRow("car", VIOLET_GRAD, "Android Auto", "Controlar pelo carro") { host?.page("car") }, MATCH, t = 10) },
            ctx.vSection("Configurações"), ctx.col { padDp(18, 0, 18, 0); put(ctx.vRow("gear", RED_GRAD, "Configurações", "Áudio, reprodução, podcast, downloads, avisos e aparência") { host?.page("config") }, MATCH)
                put(ctx.vRow("sliders", intArrayOf(0xFF64748B.toInt(), 0xFF1E293B.toInt()), "Avançado", "Backup, player de vídeo e o resto") { startActivity(android.content.Intent(ctx, SettingsActivity::class.java)) }, MATCH, t = 10) },
            ctx.vNote("O backup leva quem você segue, suas playlists, curtidas e estas configurações. A senha e o acesso à conta nunca entram."))
    }

    private fun config() = show(title("Configurações"),
        VGuard.report?.let { r -> group("Reparo automático") {
            vLink("A tela ficou vazia e o Vibe consertou", "Toca pra copiar o que aconteceu e colar na conversa. Não leva nada da sua conta") {
                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Vibe", r)); VGuard.forget(); ctx.tToast("Copiado. É só colar na conversa") }
        } },
        group("Áudio") {
            vChoices("Qualidade do áudio", "Som melhor gasta mais internet. Vale a partir da próxima música", listOf("Alta", "Média", "Economizar dados"), V.quality) { V.quality = it }
            vSwitch("Volume igualado", "Deixa as músicas com volumes parecidos. Aproxima, não fica idêntico", V.level) { V.level = it }
            vLink("Equalizador", "Grave, médio e agudo • ${V.preset}") { host?.page("eq") }
        },
        group("Reprodução") {
            vSwitch("Tocar com a tela apagada", "A música continua com o celular no bolso", V.screenOff) { V.screenOff = it }
            vSwitch("Janela flutuante", "O clipe continua numa janelinha quando você sai do app", V.floating) { V.floating = it }
            vRange("Crossfade", "Uma música entra na outra sem corte", 0, 12, V.crossfade, { if (it == 0) "Desligado" else "${it}s" }) { V.crossfade = it }
            vSwitch("Fila inteligente", "Continuar com parecidas quando a fila acabar", V.smart) { Mus.setSmart(it) }
        },
        group("Tradução") {
            vSwitch("Vídeos em português", "Título, descrição e capítulos de vídeo em outro idioma. Toca no título pra ver o original", V.transVideo) { V.transVideo = it }
            vSwitch("Letras em português", "A tradução aparece embaixo de cada linha da letra", V.translate) { V.translate = it }
            put(ctx.tText("É tradução automática, feita no próprio celular, e pode ter erros. Cada idioma baixa uns 30 MB uma vez só; sozinho, só no Wi-Fi.", 12.5f, 600, T.MUT, lineHeight = 1.55f), MATCH, t = 2, b = 8)
        },
        group("Podcast") {
            vSwitch("Pular silêncio", "Acelera nas pausas longas da conversa", V.skipSilence) { V.skipSilence = it }
            vSwitch("Pular intro", "Começa direto no assunto, quando o episódio marcar", V.skipIntro) { V.skipIntro = it }
            vSwitch("Pular patrocínio", "Pula o anúncio marcado no episódio", V.skipSponsor) { V.skipSponsor = it }
            vSwitch("Pular encerramento", "Termina antes dos créditos finais", V.skipOutro) { V.skipOutro = it }
            put(ctx.tText("Os três últimos só funcionam quando o episódio traz essas partes marcadas. Muitos programas não marcam.", 12.5f, 600, T.MUT, lineHeight = 1.55f), MATCH, t = 2, b = 8)
        },
        group("Downloads") {
            vSwitch("Baixar só no Wi-Fi", "Nada de gastar seus dados baixando", V.wifiOnly) { V.wifiOnly = it }
            vChoices("Qualidade do download", "Pra músicas. Qualidade maior ocupa mais espaço", listOf("Alta", "Média", "Economizar espaço"), V.dlQuality) { V.dlQuality = it }
            vRange("Limite de espaço", "Quando encher, para de baixar e avisa. Nada é apagado sozinho", 1, 16, V.limitGb, { "$it GB" }) { V.limitGb = it }
        },
        group("Avisos") {
            vSwitch("Vídeo novo", "Avisar quando um canal que você segue postar vídeo", VNotice.video) { VNotice.video = it; if (it) host?.askNotices() }
            vSwitch("Lançamento de música", "Avisar quando um artista que você segue lançar álbum ou single", V.noticeMusic) { V.noticeMusic = it; if (it) host?.askNotices() }
            vSwitch("Episódio novo", "Avisar quando sair episódio novo dos seus podcasts", V.noticePod) { V.noticePod = it; if (it) host?.askNotices() }
        },
        ctx.vNote("O app confere de tempos em tempos em segundo plano, então o aviso pode atrasar um pouco.", false),
        pad(ctx.vOptCard {
            val a = requireActivity() as com.github.libretube.ui.base.BaseActivity
            if (!VNotice.allowed(ctx)) vLink("Os avisos estão bloqueados", "O celular ainda não deixa o Vibe avisar. Toca pra liberar") { VNotice.explain(a) }
            vLink("Testar aviso", "Manda um aviso agora, pra ver se chega neste celular") { VNotice.test(a) }
            vLink("Conferir agora", if (VNotice.last == 0L) "Ainda não conferiu nenhuma vez" + VNotice.watching() else "Última conferência " + TFmt.ago(VNotice.last).let { if (it == "agora") "agora há pouco" else it } + VNotice.watching()) { VNotice.checkNow(ctx); ctx.tToast("Conferindo. Se tiver novidade, o aviso chega em instantes") }
            vLink("Conferir com o app fechado", if (VNotice.xiaomi) "Ajustes do Xiaomi que deixam o aviso chegar" else "Bateria e segundo plano") { VNotice.background(a) }
        }, 10),
        if (MApi.signedIn) group("Conta") { vSwitch("Gravar músicas no histórico da conta", "O que você ouve aqui pode mudar as recomendações do modo Vídeo", MLib.history) { MLib.history = it } } else null,
        group("Aparência") { vChoices("Tema", "AMOLED é o preto puro; Branca é a versão clara", listOf("AMOLED", "Branca"), if (T.light) 1 else 0) { T.choose(requireActivity(), it == 1) } })

    private fun player() = show(title("Ajustes do player", "Como a música toca."),
        ctx.col { padDp(18, 14, 18, 0); put(ctx.vOptCard {
            vRange("Crossfade", "Uma música entra na outra sem corte, no fim dela. Não vale no Clipe nem em álbum na ordem", 0, 12, V.crossfade, { if (it == 0) "Desligado" else "${it}s" }) { V.crossfade = it }
            vSwitch("Fila inteligente", "Continuar com parecidas quando a fila acabar", V.smart) { Mus.setSmart(it) }
            vSwitch("Loop na arte", "O clipe roda atrás do player, sem som. Só no Wi-Fi", V.loop) { V.loop = it; Mus.image.follow() }
            vLink("Equalizador", "Grave, médio e agudo • ${V.preset}") { host?.page("eq") }
        }, MATCH) })

    private fun eq() {
        val names = listOf("Grave" to "O peso da música, o tambor e o baixo", "Médio" to "A voz e os instrumentos do meio", "Agudo" to "O brilho, o prato e os detalhes finos")
        val bars = object : View(ctx) {
            override fun onDraw(cv: android.graphics.Canvas) {
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(), RED_GRAD, null, android.graphics.Shader.TileMode.CLAMP) }
                val g = dp(6).toFloat(); val w = (width - 11 * g) / 12; val e = List(3) { V.eq(it) }
                for (i in 0..11) { val t = i / 11f; val v = if (t < .5f) e[0] + (e[1] - e[0]) * t * 2 else e[1] + (e[2] - e[1]) * (t - .5f) * 2; val h = (.46f + v * .05f + (i % 3 - 1) * .07f).coerceIn(.12f, 1f) * height; cv.drawRoundRect(i * (w + g), height - h, i * (w + g) + w, height.toFloat(), dp(5).toFloat(), dp(5).toFloat(), p) }
            }
        }
        show(title("Equalizador", "Ajusta o som do seu jeito. Vale pra música e podcast."),
            pad(FrameLayout(ctx).apply { background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(16, 14, 16, 14); put(bars, MATCH, 46) }, 16),
            TFlow(ctx, 8).apply { padDp(18, 16, 18, 0); (Sound.presets.map { it.first } + if (V.preset == "Personalizado") listOf("Personalizado") else emptyList()).forEach { n -> addView(ctx.vChip(n, V.preset == n) { Sound.presets.firstOrNull { it.first == n }?.second?.forEachIndexed { i, v -> V.eq(i, v) }; V.preset = n; eq() }) } },
            pad(ctx.vOptCard { names.forEachIndexed { b, (n, s) -> vRange(n, s, -10, 10, V.eq(b), { if (it > 0) "+$it" else "$it" }) { V.eq(b, it); V.preset = "Personalizado"; eq() } } }, 16), ctx.vNote("O ajuste muda o som na hora e fica salvo."))
    }

    private fun retro() {
        val d = VStats.data; val art = d.artists.maxByOrNull { it.value }; val song = d.songs.firstOrNull(); val w = VStats.week(); val max = maxOf(1, w.max()); val days = listOf("seg", "ter", "qua", "qui", "sex", "sáb", "dom"); val m = VStats.minutes
        fun tile(k: String, v: String, s: String, pic: String? = null, big: Boolean = false) = ctx.col { background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(16, 16, 16, 16)
            if (pic != null) put(MCover(ctx, 14f).apply { set(pic) }, 52, 52, b = 12); put(ctx.tText(k.uppercase(), 11f, 800, T.MUT2, 2, tracking = .7f), MATCH); put(ctx.tText(v, if (big) 34f else 17f, 900, lines = 3, lineHeight = 1.2f), MATCH, t = 4); put(ctx.tText(s, 12.5f, 600, T.MUT, 3, 1.45f), MATCH, t = 3) }
        fun two(a: View, b: View) = ctx.row { gravity = Gravity.FILL_VERTICAL; padDp(18, 12, 18, 0); put(a, h = MATCH, weight = 1f); put(b, h = MATCH, weight = 1f, l = 12) }
        show(title("Sua retrospectiva", "Contado só do que você ouviu no Vibe, neste celular."),
            pad(ctx.col { background = statsGrad(dp(26).toFloat()); padDp(22, 22, 22, 22); put(ctx.dText("MINUTOS OUVIDOS", 11f, 800, 0xFFFFD9D4.toInt(), 1, tracking = 1f)); put(ctx.dText("%,d".format(m).replace(",", "."), 52f, 900, lines = 1, tracking = -1.5f), t = 8); put(ctx.dText(if (m >= 60) "São ${m / 60} ${if (m / 60 == 1) "hora" else "horas"} de música e podcast." else "Começa a ouvir e o número cresce.", 14f, 700, 0xFFFFE9E5.toInt()), t = 8) }, 16),
            if (art != null && song != null) two(tile("Artista mais ouvido", art.key, "${art.value} reproduções", d.songs.firstOrNull { it.song.artist.startsWith(art.key) }?.song?.art ?: ""), tile("Música mais ouvida", song.song.title, "${song.song.artist} • ${song.n} ${if (song.n == 1) "vez" else "vezes"}", song.song.art ?: "")) else null,
            two(tile("Dias seguidos", VStats.streak.let { if (it == 1) "1 dia" else "$it dias" }, "Ouvindo todo dia, sem falhar", big = true), tile("Reproduções", "${d.plays}", "Músicas e episódios", big = true)),
            pad(ctx.col { background = shape(T.PANEL, dp(20).toFloat(), dp(1), T.LINE); padDp(17, 17, 17, 17); put(ctx.tText("Sua semana", 15.5f, 800))
                put(ctx.row { gravity = Gravity.BOTTOM; w.forEachIndexed { i, v -> put(ctx.col { gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM; put(View(ctx).apply { background = grad(0xFFFF5A4E.toInt(), 0xFFD81E10.toInt(), r = dp(6).toFloat()); contentDescription = "${days[i]}: $v minutos" }, 30, maxOf(4, v * 84 / max)); put(ctx.tText(days[i], 11.5f, 800, T.MUT, 1), t = 7) }, h = 112, weight = 1f) } }, MATCH, t = 8)
                val best = w.indices.maxByOrNull { w[it] }!!; put(ctx.tText(if (w[best] == 0) "Nada ouvido nesta semana ainda." else listOf("Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado", "Domingo")[best] + " foi seu dia mais musical, com ${w[best]} min.", 13.5f, 500, T.MUT), MATCH, t = 10) }, 14))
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

    private fun widget() = show(title("Widget na tela inicial", "Dar play sem abrir o app."),
        ctx.col { padDp(18, 16, 18, 0)
            put(ctx.vRed("widget", "Colocar na tela inicial") { val m = android.appwidget.AppWidgetManager.getInstance(ctx); val n = android.content.ComponentName(ctx, VWidget::class.java)
                if (m.isRequestPinAppWidgetSupported && runCatching { m.requestPinAppWidget(n, null, null) }.getOrDefault(false)) ctx.tToast("Confirma na janela do celular") else ctx.tToast("Segura a tela inicial, toca em Widgets e procura Vibe") }, MATCH, 54)
            put(ctx.vText("Como funciona", "Mostra a capa, o nome e os botões de anterior, play e próxima da música ou do episódio. Tocar na capa abre o player.\n\nSe a janela não aparecer (acontece em alguns Xiaomi), segura um espaço vazio da tela inicial, toca em Widgets e procura Vibe."), MATCH, t = 14) })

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
        show(title(t, when (k) { "device" -> "Álbuns que já estão no seu celular."; "subs" -> "Canais que você segue no YouTube."; else -> "${l.size} no total. As da sua conta são só leitura." }),
            if (k == "lists") pad(ctx.vLine("plus", "Nova playlist") { MSheets.name(ctx, "Nova playlist", "") { MLib.createList(it) } }.apply { minimumHeight = dp(52) }, 14) else null,
            if (l.isEmpty()) pad(ctx.vEmpty("music", "Nada aqui ainda", "Quando você salvar, aparece aqui."), 16) else ctx.vCovers(x.map { if (k == "subs") it.copy(kind = "artist") else it }, k != "subs" && k != "artists") { c -> if (k == "subs") com.github.libretube.helpers.NavigationHelper.navigateChannel(cx, c.id) else open(c) },
            if (l.size > shown) FrameLayout(ctx).apply { put(ctx.vChip("Ver mais · ${l.size - shown}", false) { shown += 60; draw() }, WRAP, 46, Gravity.CENTER_HORIZONTAL) } else null)
    }
    companion object { fun args(k: String) = bundleOf("kind" to k) }
}
