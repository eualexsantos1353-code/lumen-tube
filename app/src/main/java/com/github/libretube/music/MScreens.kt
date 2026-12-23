package com.github.libretube.music

import android.os.Bundle
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.fragments.DownloadsFragment
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** base of the three tabs of Música: the lists follow what is playing */
abstract class MScreen : TScreen() {
    protected val host get() = (activity as? MainActivity)?.music
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Mus.changed.observe(viewLifecycleOwner) { markRows(list) }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = onBack() })
    }
    protected open fun onBack() { host?.tab(R.id.musicHomeFragment) }
    protected fun open(c: MCard) { host?.open(c) }
    protected fun lib(c: MCard, sub: String = c.sub) = TItem.Lib(c.title, sub, c.art, c.kind == "artist") { open(c) }
}
fun markRows(l: TList?) { l ?: return; for (i in 0 until l.childCount) (l.getChildAt(i) as? MTrackRow)?.mark() }

// ---------------------------------------------------------------- Início
class MusicHomeFragment : MScreen() {
    override val canRefresh = true
    private lateinit var header: View
    private var job: Job? = null
    private val c get() = ctx
    private inner class Sec(val view: View, val row: TRow<MCardView>)
    private val secs = HashMap<String, Sec>()
    private var binds = HashMap<String, (MCardView, Int) -> Unit>()

    override fun onBack() { activity?.moveTaskToBack(true) }

    override fun build() {
        val name = SpannableString("Lumen Música").apply { setSpan(ForegroundColorSpan(T.RED), 6, 12, 0) }
        header = ctx.mHeader(name, "O que você ouve, do seu jeito", ctx.mIcon("search", "Buscar música") { host?.tab(R.id.musicSearchFragment, focus = true) })
        host?.let { h -> ((header as LinearLayout).getChildAt(0) as LinearLayout).getChildAt(0).holdForMenu(600) { h.switchMode() } }
        MLib.changed.observe(viewLifecycleOwner) { draw() }
        load(false)
    }
    override fun onRefresh() = load(true)
    override fun onDestroyView() { secs.clear(); super.onDestroyView() }

    private fun load(force: Boolean) {
        job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.loadAccount(force) }; refresh?.isRefreshing = false; draw() }
        draw()
    }

    private fun row(key: String, title: String, seal: String, more: String?, onMore: () -> Unit, n: Int, w: Int = 172, wide: Boolean = false, round: Boolean = false, play: Boolean = true, bind: (MCardView, Int) -> Unit): TItem {
        binds[key] = bind
        val s = secs.getOrPut(key + title) {
            val r = TRow(ctx, w, make = { MCardView(c, wide, round, play) }) { v, i -> binds[key]?.invoke(v, i) }
            Sec(ctx.col { put(ctx.mSection(title, seal, more, onMore = onMore), MATCH); put(r, MATCH) }, r)
        }
        s.row.show(n)
        return TItem.Block(s.view)
    }

    private fun draw() {
        if (list == null) return
        val acc = MApi.account
        val out = mutableListOf<TItem>(TItem.Block(header))
        val recent = if (TDemo.on && !TDemo.empty) MDemo.recent else MLib.recent
        if (recent.isNotEmpty()) {
            val l = recent.take(10); val place = MLib.place; val at = place.queue.getOrNull(place.index)
            out += row("recent", "Continuar ouvindo", FROM_PHONE, null, {}, l.size, 264, wide = true) { v, i ->
                val s = l[i]; val here = at?.id == s.id && Mus.song == null || Mus.song?.id == s.id
                val f = if (here && s.sec > 0) (if (Mus.song != null) Mus.position else place.ms) / (s.sec * 1000f) else -1f
                v.bind(s.title, s.artist, MLib.cover(s), f) { if (here) { Mus.resumePlace(); host?.openPlayer() } else host?.play(l, i, "Continuar ouvindo") }
                v.setOnLongClickListener { MSheets.song(c, s); true }
            }
        }
        val mixes = if (TDemo.on && !TDemo.empty) MDemo.recent.take(4) else MLib.mixes()
        if (mixes.size >= 2) out += row("mix", "Mixes do que você ouve", "montado aqui, a partir do que você ouviu e curtiu $FROM_PHONE", null, {}, mixes.size, play = false) { v, i ->
            val s = mixes[i]; val who = s.artist.substringBefore(",")
            v.bind("Mix de $who", "$who e parecidas", s.art) { open(MCard(s.id, "mix", "Mix de $who", "A partir de ${s.title}", s.art)) }
        }
        acc.artistRow?.takeIf { it.second.isNotEmpty() }?.let { (t, l) -> val x = l.take(12)
            out += row("artists", t, FROM_ACCOUNT, "Ver tudo", { library("Artistas") }, x.size, 132, round = true) { v, i -> v.bind(x[i].title, "", x[i].art) { open(x[i]) } } }
        acc.recentRow?.let { (t, l) -> val x = l.take(12)
            out += row("played", t, FROM_ACCOUNT, null, {}, x.size) { v, i -> v.bind(x[i].title, x[i].artist, x[i].art) { host?.play(x, i, t) }; v.setOnLongClickListener { MSheets.song(c, x[i]); true } } }
        if (acc.lists.isNotEmpty()) { val x = acc.lists.take(10)
            out += row("lists", "Suas playlists", FROM_ACCOUNT, "Ver tudo", { library("Playlists") }, x.size, play = false) { v, i -> v.bind(x[i].title, x[i].sub, x[i].art) { open(x[i]) } } }
        acc.clipRow?.let { (t, l) -> val x = l.take(12)
            out += row("clips", t, FROM_ACCOUNT, null, {}, x.size, 264, wide = true) { v, i -> v.bind(x[i].title, x[i].artist, x[i].art) { host?.play(x, i, t) } } }
        val likes = MLib.saved.likes
        if (likes.isNotEmpty() || acc.likes.isNotEmpty()) {
            val b = ctx.col {
                put(ctx.mSection("Curtidas"), MATCH)
                if (likes.isNotEmpty()) put(hero(likes, "Curtidas neste celular", "só neste aparelho", MCard("likes", "likes", "Curtidas neste celular", "", likes[0].art)), MATCH, l = 20, r = 20, b = 10)
                if (acc.likes.isNotEmpty()) put(hero(acc.likes, "Curtidas da sua conta", "só leitura", MCard("VLLM", "playlist", "Curtidas da sua conta", "", acc.likes[0].art, own = true)), MATCH, l = 20, r = 20)
            }
            out += TItem.Block(b)
        }
        if (out.size == 1) out += if (job?.isActive == true && MApi.signedIn) TItem.Block(TSkeleton(ctx)) else TItem.Block(ctx.emptyBlock("Ainda não tem nada seu aqui", "Procura uma música e toca. O Início se monta com o que você ouvir.", "Buscar música") { host?.tab(R.id.musicSearchFragment, focus = true) })
        list?.show(out)
    }
    private fun library(cat: String) { MusicLibraryFragment.cat = cat; host?.tab(R.id.musicLibraryFragment) }

    private fun hero(l: List<Song>, title: String, note: String, card: MCard) = ctx.row {
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF3D0A10.toInt(), T.PANEL, T.PANEL)).apply { cornerRadius = dp(26).toFloat(); setStroke(dp(1), 0x47FF5046) }
        padDp(16, 16, 16, 16)
        put(FrameLayout(ctx).apply {
            put(MCover(ctx, 16f).apply { set(MLib.cover(l[0])) }, 84, 84)
            put(FrameLayout(ctx).apply { background = oval(T.RED, dp(3), 0xFF1C0D10.toInt()); put(ctx.tIcon("heartFull", 18f), MATCH, MATCH) }, 36, 36, android.view.Gravity.BOTTOM or android.view.Gravity.END)
        }, 92, 92, r = 14)
        put(ctx.col { put(ctx.tText(title, 19f, 900, lines = 2, lineHeight = 1.2f), MATCH); put(ctx.tText("${MSheets.count(l.size)} · $note", 13.5f, 600, 0xFFD8D8DE.toInt()), MATCH, t = 5) }, weight = 1f)
        contentDescription = title; tap { open(card) }
    }
}

// ---------------------------------------------------------------- Buscar
class MusicSearchFragment : MScreen() {
    private val cats = listOf("Tudo", "Músicas", "Álbuns", "Artistas", "Playlists")
    private var cat = "Tudo"; private var q = ""; private var job: Job? = null
    private var found: MFound? = null; private var failed = false; private var busy = false
    private lateinit var header: View; private lateinit var field: MField; private lateinit var chips: TChips; private lateinit var wait: TSkeleton

    override fun build() {
        field = MField(ctx, "Músicas, álbuns, artistas…") { if (it != q) { q = it; look(450) } }
        chips = TChips(ctx) { i -> cat = cats[i]; look(0) }
        header = ctx.col { put(ctx.mHeader("Buscar", "Músicas, álbuns, artistas e playlists"), MATCH); put(field, MATCH, 58, l = 20, t = 18, r = 20); put(chips, MATCH) }
        wait = TSkeleton(ctx); chips.set(cats, emptyList(), cats.indexOf(cat)); if (q.isNotEmpty()) field.input.setText(q)
        MLib.changed.observe(viewLifecycleOwner) { draw() }
        pending?.let { field.input.setText(it); pending = null }
        if (MHost.focusSearch) { MHost.focusSearch = false; field.postDelayed({ if (list != null) field.showKeys() }, 350) }
    }
    private fun look(ms: Long) {
        job?.cancel()
        if (q.length < 2) { found = null; busy = false; draw(); return }
        busy = true; failed = false; draw()
        job = viewLifecycleOwner.lifecycleScope.launch {
            delay(ms)
            val r = tTry { MApi.search(q, cat) }
            busy = false; failed = r.isFailure; found = r.getOrNull(); draw()
        }
    }
    private val titles = HashMap<String, View>()
    private fun title(t: String) = TItem.Block(titles.getOrPut(t) { ctx.mSection(t, top = 26) })
    override fun onDestroyView() { titles.clear(); super.onDestroyView() }
    private fun draw() {
        val out = mutableListOf<TItem>(TItem.Block(header)); val f = found; val whole = cat == "Tudo"
        when {
            q.length < 2 -> { // nothing typed: what was played here
                val l = MLib.recent.take(8)
                if (l.isEmpty()) out += TItem.Block(ctx.emptyBlock("O que você quer ouvir?", "Escreve o nome da música, do artista ou do álbum."))
                else { out += title("Ouvidas neste celular"); l.forEachIndexed { i, s -> out += TItem.Track(s) { host?.play(l, i, "Ouvidas neste celular") } } }
            }
            busy -> out += TItem.Block(wait)
            failed -> out += TItem.Block(ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { look(0) })
            f == null || f.empty -> out += TItem.Block(ctx.emptyBlock("Nada encontrado", "Nada pra \"$q\".", "Limpar busca") { field.input.setText(""); field.showKeys() })
            else -> {
                if (f.songs.isNotEmpty()) { if (whole) out += title("Músicas"); f.songs.forEach { s -> out += TItem.Track(s) { field.hideKeys(); host?.play(listOf(s), 0, "") } } }
                fun cards(t: String, l: List<MCard>) { if (l.isNotEmpty()) { if (whole) out += title(t); l.forEach { out += lib(it) } } }
                cards("Artistas", f.artists); cards("Álbuns", f.albums); cards("Playlists", f.lists)
            }
        }
        list?.show(out)
    }
    companion object { var pending: String? = null }
}

// ---------------------------------------------------------------- Biblioteca
class MusicLibraryFragment : MScreen() {
    override val canRefresh = true
    private val cats = listOf("Tudo", "Playlists", "Álbuns", "Artistas", "Baixados", "Curtidas")
    private lateinit var header: View; private lateinit var chips: TChips; private lateinit var settings: LinearLayout; private lateinit var settingsBox: View
    private var shown = STEP; private var job: Job? = null

    override fun build() {
        chips = TChips(ctx) { i -> if (cats[i] == "Baixados") { chips.select(cats.indexOf(cat)); DownloadsFragment.filter = "Músicas"; host?.go(R.id.downloadsFragment) } else { cat = cats[i]; shown = STEP; draw() } }
        header = ctx.col { put(ctx.mHeader("Biblioteca", "Suas playlists, álbuns e artistas", ctx.mIcon("plus", "Nova playlist") { newList() }, ctx.mIcon("search", "Buscar música") { host?.tab(R.id.musicSearchFragment, focus = true) }), MATCH); put(chips, MATCH) }
        settings = ctx.col(); MSheets.settings(settings)
        settingsBox = ctx.col { background = shape(T.PANEL, dp(26).toFloat(), dp(1), T.LINE); padDp(0, 6, 0, 8); put(ctx.tText("Ajustes de música", 20f, 900), l = 18, t = 14, b = 6); put(settings, MATCH) }
        MLib.changed.observe(viewLifecycleOwner) { draw() }
        load(false)
    }
    override fun onResume() { super.onResume(); settings.removeAllViews(); MSheets.settings(settings) }
    override fun onRefresh() = load(true)
    private fun load(force: Boolean) {
        job?.cancel(); chips.set(cats, emptyList(), cats.indexOf(cat).coerceAtLeast(0))
        // the first page shows at once; the complete lists of the account come after it
        job = viewLifecycleOwner.lifecycleScope.launch { tTry { MApi.loadAccount(force) }; draw(); tTry { MApi.loadAccount(false, full = true) }; refresh?.isRefreshing = false; draw() }
        draw()
    }
    private fun newList() = MSheets.name(ctx, "Nova playlist", "") { MLib.createList(it); cat = "Playlists"; chips.select(1); draw() }

    private val titles = HashMap<String, View>()
    override fun onDestroyView() { titles.clear(); super.onDestroyView() }
    private fun part(out: MutableList<TItem>, title: String, seal: String, items: List<TItem>, few: Int) {
        if (items.isEmpty()) return
        out += TItem.Block(titles.getOrPut(title + seal) { ctx.mSection(title, seal, top = 24) })
        val n = if (cat == "Tudo") few else shown
        out += items.take(n)
        if (items.size > n) out += TItem.Block(ctx.row {
            gravity = android.view.Gravity.CENTER; padDp(20, 8, 20, 4)
            put(ctx.tText("Ver tudo · ${items.size}", 13.5f, 800).apply { gravity = android.view.Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat(), dp(1), T.LINE); padDp(18, 0, 18, 0)
                tap { if (cat == "Tudo") { cat = title; chips.select(cats.indexOf(title).coerceAtLeast(0)); shown = STEP } else shown += 60; draw() } }, WRAP, 48)
        })
    }

    private fun draw() {
        if (list == null) return
        val a = MApi.account; val s = MLib.saved
        val out = mutableListOf<TItem>(TItem.Block(header)); val all = cat == "Tudo"
        if (all || cat == "Playlists") {
            part(out, "Playlists", FROM_PHONE, s.lists.map { l -> TItem.Lib(l.name, MSheets.count(l.songs.size), l.songs.firstOrNull()?.let { MLib.cover(it) }, hold = { listMenu(ctx, l) }) { open(MCard(l.id, "local", l.name, "", l.songs.firstOrNull()?.art)) } }, 5)
            part(out, "Playlists", FROM_ACCOUNT, a.lists.map { lib(it) }, 5)
        }
        if (all || cat == "Álbuns") { part(out, "Álbuns", FROM_PHONE, s.albums.map { lib(it) }, 4); part(out, "Álbuns", FROM_ACCOUNT, a.albums.map { lib(it) }, 4) }
        if (all || cat == "Artistas") { part(out, "Artistas", FROM_PHONE, s.artists.map { lib(it, "Seguindo") }, 4); part(out, "Artistas", FROM_ACCOUNT, a.artists.map { lib(it) }, 4) }
        if (cat == "Curtidas") {
            part(out, "Curtidas", FROM_PHONE, s.likes.mapIndexed { i, x -> TItem.Track(x) { host?.play(s.likes, i, "Curtidas neste celular") } }, 5)
            part(out, "Curtidas", FROM_ACCOUNT, a.likes.mapIndexed { i, x -> TItem.Track(x) { host?.play(a.likes, i, "Curtidas da sua conta") } }, 5)
        }
        if (out.size == 1) out += TItem.Block(ctx.emptyBlock("Nada aqui ainda", when (cat) { "Curtidas" -> "Toca no coração de uma música e ela aparece aqui."; "Artistas" -> "Segue um artista e ele aparece aqui."; else -> "Quando você salvar, aparece aqui." }))
        if (all) out += TItem.Block(FrameLayout(ctx).apply { (settingsBox.parent as? ViewGroup)?.removeView(settingsBox); put(settingsBox, MATCH, WRAP, l = 20, t = 30, r = 20) })
        list?.show(out)
    }
    companion object {
        private const val STEP = 30
        var cat = "Tudo"
        fun listMenu(c: android.content.Context, l: MList, gone: () -> Unit = {}) = MSheets.options(c, l.name, listOfNotNull(
            Triple("edit", "Mudar o nome" to "") { MSheets.name(c, "Mudar o nome", l.name) { MLib.renameList(l.id, it) } },
            Triple("download", "Baixar tudo" to "Pra ouvir sem internet") { if (l.songs.isEmpty()) c.tToast("Essa playlist está vazia") else MLib.download(c, l.songs) },
            if (l.id == "fav") null else Triple("close", "Apagar playlist" to "As músicas baixadas continuam") { MSheets.ask(c, "Apagar ${l.name}?", "Ela sai deste celular. Isso não mexe na sua conta.", "Apagar") { MLib.deleteList(l.id); c.tToast("Playlist apagada"); gone() } }))
    }
}

// ---------------------------------------------------------------- álbum, playlist, artista, mix
class MusicPageFragment : Fragment() {
    private lateinit var card: MCard; private lateinit var p: MProfile; private var list: TList? = null; private var page: MPage? = null
    private var error: String? = null; private var expanded = false
    private val host get() = (activity as? MainActivity)?.music
    private val ctx get() = requireContext()
    private val artist get() = card.kind == "artist"

    override fun onCreate(s: Bundle?) { super.onCreate(s); card = Json.decodeFromString(requireArguments().getString("card")!!) }
    override fun onCreateView(i: LayoutInflater, box: ViewGroup?, s: Bundle?): View {
        val l = TList(ctx).apply { bleed = true }
        list = l; p = MProfile(ctx, artist, artist)
        return FrameLayout(ctx).apply { setBackgroundColor(T.BG); addView(l, FrameLayout.LayoutParams(MATCH, MATCH)); p.chrome(this, l, { activity?.onBackPressedDispatcher?.onBackPressed() }) { menu() } }
    }
    override fun onViewCreated(v: View, s: Bundle?) {
        list?.requestApplyInsets()
        Mus.changed.observe(viewLifecycleOwner) { markRows(list) }
        MLib.changed.observe(viewLifecycleOwner) { if (card.kind == "local" || card.kind == "likes") local(); draw() }
        if (card.kind == "local" || card.kind == "likes") local() else if (page == null) load() 
        draw()
    }
    override fun onDestroyView() { list = null; rows.clear(); super.onDestroyView() }

    private fun local() {
        val l = if (card.kind == "likes") MLib.saved.likes else MLib.list(card.id)?.let { card = card.copy(title = it.name); it.songs }.orEmpty()
        val t = l.sumOf { it.sec }
        page = MPage(card.copy(sub = FROM_PHONE.replaceFirstChar { it.uppercase() }, art = l.firstOrNull()?.let { MLib.cover(it) }), l, "", listOfNotNull("disc" to MSheets.count(l.size), if (t > 0) "clock" to MApi.long(t) else null))
    }
    private fun load() {
        error = null
        viewLifecycleOwner.lifecycleScope.launch {
            val r = tTry {
                if (card.kind == "mix") { val seed = (MLib.recent + MLib.saved.likes + MDemo.all).firstOrNull { it.id == card.id } ?: Song(card.id, card.title, ""); val l = MApi.radio(seed)
                    MPage(card, l, "", listOf("disc" to MSheets.count(l.size), "clock" to MApi.long(l.sumOf { it.sec }))) } else MApi.open(card)
            }
            page = r.getOrNull(); error = if (r.isFailure) "Confere a internet e tenta de novo." else null
            draw()
            // the other albums of who made this one
            val pg = page
            if (card.kind == "album" && pg?.artist?.second != null && pg.rows.all { it.second.isEmpty() }) {
                val more = tTry { MApi.artist(pg.artist.second!!, pg.artist.first) }.getOrNull()?.rows?.firstOrNull { it.second.any { c -> c.kind == "album" && c.id != card.id } }
                if (more != null) { page = MPage(pg.card, pg.songs, pg.desc, pg.facts, pg.hero, pg.artist, listOf("Mais álbuns" to more.second.filter { it.id != card.id })); draw() }
            }
        }
    }

    private val rows = HashMap<String, View>()
    private fun row(t: String, l: List<MCard>): TItem = TItem.Block(rows.getOrPut(t) {
        val round = l.first().kind == "artist"
        ctx.col { put(ctx.mSection(t), MATCH); put(TRow(ctx, if (round) 132 else 168, make = { MCardView(requireContext(), round = round, play = false) }) { v, i -> v.bind(l[i].title, if (round) "" else l[i].sub, l[i].art) { host?.open(l[i]) } }.apply { show(l.size) }, MATCH) }
    })

    private fun draw() {
        val l = list ?: return
        val pg = page; val c = pg?.card ?: card; val songs = pg?.songs.orEmpty()
        val tags = when (c.kind) { "artist" -> listOf("Artista"); "album" -> listOfNotNull(c.sub.substringBefore(" · ").ifEmpty { "Álbum" }, pg?.artist?.first); "mix" -> listOf("Mix"); "likes" -> listOf("Curtidas"); else -> listOf("Playlist", if (card.kind == "local") "Neste celular" else if (card.own) "Da sua conta" else "YouTube Music") }
        val note = when { card.kind == "mix" -> "Montado a partir do que você ouviu neste celular. As músicas parecidas vêm do YouTube Music."
            artist -> "Seguir fica só neste celular, nada muda na sua conta."; card.own -> "Só leitura: o Lumen não muda nada na sua conta."; card.kind == "local" || card.kind == "likes" -> "Fica só neste celular e entra no backup do app."; else -> "" }
        p.text(c.title, when (c.kind) { "artist" -> "Artista · YouTube Music"; "album" -> c.sub; "likes", "local" -> ""; else -> c.sub }, pg?.desc.orEmpty(), tags, pg?.facts.orEmpty(), note, pg?.hero ?: c.art, c.art)
        if (songs.isNotEmpty() && !artist) downloadPill(songs)
        val on = MLib.follows(c.id)
        if (artist) p.left(if (on) "check" else "plus", if (on) "Seguindo" else "Seguir", on) { MLib.toggleFollow(ctx, c) }
        else p.left("shuffle", "Aleatório", false) { if (songs.isNotEmpty()) host?.play(songs, 0, c.title, shuffled = true) }
        p.right(if (artist) "shuffle" else "play", "Tocar") { if (songs.isNotEmpty()) host?.play(songs, 0, c.title, ordered = c.kind == "album", shuffled = artist) }
        val out = mutableListOf<TItem>(TItem.Block(p.head))
        if (pg == null) { out += TItem.Block(if (error != null) ctx.emptyBlock("Não carregou agora", error!!, "Tentar de novo") { load(); draw() } else skeleton()); l.show(out); return }
        fun tracks(n: Int, ranked: Boolean) = songs.take(n).forEachIndexed { i, s -> out += TItem.Track(s, if (ranked) i + 1 else 0, if (ranked) s.artist else null, more = { MSheets.song(ctx, s, if (card.kind == "local") MLib.list(card.id) else null) }) { host?.play(songs, i, c.title, ordered = c.kind == "album") } }
        if (artist) {
            pg.rows.firstOrNull { it.second.any { x -> x.kind == "album" } }?.let { out += row(it.first, it.second) }
            if (songs.isNotEmpty()) out += TItem.Block(rows.getOrPut("::pop") { ctx.mSection("Populares", more = if (pg.moreSongs != null) "Ver tudo" else null) { host?.open(MCard(pg.moreSongs!!, "playlist", "Músicas de ${c.title}", "Playlist do YouTube Music", c.art)) } })
            tracks(5, true)
            pg.rows.filter { it.second.isNotEmpty() }.dropWhile { it.second.none { x -> x.kind == "album" } }.drop(1).take(4).forEach { out += row(it.first, it.second) }
        } else {
            pg.rows.firstOrNull { it.second.isNotEmpty() }?.let { out += row(it.first, it.second) }
            if (songs.isEmpty()) out += TItem.Block(ctx.emptyBlock(if (card.kind == "local") "Playlist vazia" else "Nada por aqui", if (card.kind == "local") "Segura uma música e toca em Adicionar à playlist." else "O YouTube não devolveu músicas aqui."))
            else { out += TItem.Block(rows.getOrPut("::songs") { ctx.mSection("Músicas") }); val n = if (expanded) songs.size else 60; tracks(n, false)
                if (songs.size > n) out += TItem.Block(ctx.row { gravity = android.view.Gravity.CENTER; padDp(20, 10, 20, 0); put(ctx.tText("Ver tudo · ${songs.size}", 14f, 800).apply { gravity = android.view.Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat(), dp(1), T.LINE); padDp(18, 0, 18, 0); tap { expanded = true; draw() } }, WRAP, 48) }) }
        }
        l.show(out)
    }
    private var wait: TSkeleton? = null
    private fun skeleton() = wait?.takeIf { it.context === ctx } ?: TSkeleton(ctx).also { wait = it }

    /** whole album or playlist, with how far it is and the way to cancel */
    private fun downloadPill(songs: List<Song>) {
        val done = songs.count { MLib.downloaded(it.id) }; val asked = songs.count { it.id in MLib.downloads }
        val run = MLib.progress != null && asked > done
        p.pill(if (run) "close" else "download", when { done == songs.size -> "Tudo baixado"; run -> "Baixando $done de $asked · cancelar"; asked > done -> "Continuar: $done de $asked"; done > 0 -> "Baixar o que falta"; else -> "Baixar tudo" }) {
            when { done == songs.size -> MSheets.ask(ctx, "Remover os downloads?", "${MSheets.count(done)} saem deste celular.", "Remover") { MLib.remove(ctx, songs.map { it.id }) }
                run -> { MLib.remove(ctx, songs.filter { it.id in MLib.downloads && !MLib.downloaded(it.id) }.map { it.id }, quiet = true); ctx.tToast("Download cancelado. O que já baixou continua") }
                else -> MLib.download(ctx, songs) }
        }
    }

    private fun menu() {
        val c = page?.card ?: card; val songs = page?.songs.orEmpty()
        if (card.kind == "local") { MLib.list(card.id)?.let { MusicLibraryFragment.listMenu(ctx, it) { activity?.onBackPressedDispatcher?.onBackPressed() } }; return }
        val r = mutableListOf<Triple<String, Pair<String, String>, () -> Unit>>()
        if (card.kind == "album") r += Triple(if (MLib.hasAlbum(c.id)) "check" else "library", (if (MLib.hasAlbum(c.id)) "Tirar da Biblioteca" else "Salvar na Biblioteca") to "Só neste celular") { MLib.toggleAlbum(ctx, c) }
        if (songs.isNotEmpty() && !artist) r += Triple("playlists", "Copiar pra uma playlist minha" to "Cria uma neste celular com essas músicas") { val l = MLib.createList(c.title); songs.forEach { MLib.toggleIn(l.id, it) }; ctx.tToast("Playlist criada: ${c.title}") }
        page?.artist?.takeIf { !artist && it.second != null }?.let { a -> r += Triple("person", "Ir pro artista" to a.first) { host?.open(MCard(a.second!!, "artist", a.first)) } }
        if (artist) r += Triple("search", "Buscar deste artista" to "Procurar sem sair do Lumen") { MusicSearchFragment.pending = c.title; host?.tab(R.id.musicSearchFragment) }
        val url = when { artist -> "channel/${c.id}"; c.id.startsWith("VL") -> "playlist?list=${c.id.drop(2)}"; c.id.startsWith("MPRE") -> "browse/${c.id}"; else -> null }
        if (url != null) r += Triple("share", "Compartilhar" to "Mandar pra alguém") { MSheets.share(ctx, c.title, "https://music.youtube.com/$url") }
        if (r.isEmpty()) ctx.tToast("Sem opções aqui") else MSheets.options(ctx, c.title, r)
    }
    companion object { fun args(c: MCard) = bundleOf("card" to Json.encodeToString(c)) }
}
