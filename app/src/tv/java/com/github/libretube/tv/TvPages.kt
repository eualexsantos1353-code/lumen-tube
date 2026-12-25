package com.github.libretube.tv

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.SubscriptionHelper
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.enums.WatchHistoryStatus
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.*
import com.github.libretube.music.*
import com.github.libretube.obj.ChannelIdentifier
import com.github.libretube.repo.FeedRefresh
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** where each line of the TV comes from; a line without anything real doesn't show */
object TvData {
    private fun time(i: StreamItem) = if (i.isLive) "AO VIVO" else TFmt.time(i.duration ?: 0)
    fun video(a: TvActivity, i: StreamItem, at: Long = -1, all: List<StreamItem> = emptyList()): Tile = Tile(i.url.orEmpty(), i.title.orEmpty(), TFmt.channel(i), i.thumbnail, time(i), -1f, TFmt.meta(i), video = i, hold = { hold(a, i) }) {
        a.video(i, at, all.dropWhile { it.url != i.url }.drop(1).filter { !it.isLive }) }
    fun videos(a: TvActivity, l: List<StreamItem>) = l.filter { !it.isShort && !it.isUpcoming }.let { x -> x.map { video(a, it, all = x) } }
    fun song(a: TvActivity, l: List<Song>, i: Int, from: String) = l[i].let { s -> Tile(s.id, s.title, s.artist, MLib.cover(s), square = true, hold = { hold(a, s) }) { a.songs(l, i, from) } }
    fun songs(a: TvActivity, l: List<Song>, from: String) = l.indices.map { song(a, l, it, from) }
    fun card(a: TvActivity, c: MCard) = Tile(c.kind + c.id, c.title, c.sub, c.art, square = true, round = c.kind == "artist") { TvPages.open(a, c) }
    fun episode(a: TvActivity, e: Episode, from: String): Tile { val h = PLib.at(e.id)?.takeIf { !it.done && it.ms > 15_000 }; val left = if (h != null && e.sec > 0) (e.sec - h.ms / 1000).coerceAtLeast(60) else 0
        return Tile(e.id, e.title, e.showTitle, e.art ?: e.showArt, null, if (h != null && e.sec > 0) h.ms / (e.sec * 1000f) else -1f, if (left > 0) "faltam " + TFmt.mins(left) else if (e.sec > 0) TFmt.mins(e.sec.toLong()) else "", true,
            hold = { a.panel(e.title, listOf(Opt("queue", if (PLib.inQueue(e.id)) "Tirar da fila" else "Pôr na fila") { PLib.toggleQueue(a, e) }, Opt("podcasts", "Ver o programa", e.showTitle) { TvPages.show(a, PLib.follow(e.showId) ?: Show(e.showId, e.showTitle, "", e.showArt ?: e.art, own = e.yt)) })) }) { a.episode(e, from) } }
    fun show(a: TvActivity, s: Show) = Tile("s" + s.id, s.title, s.author.ifEmpty { s.genre }, s.art, square = true, hold = { a.panel(s.title, listOf(Opt(if (PLib.follow(s.id) != null) "userX" else "plus", if (PLib.follow(s.id) != null) "Deixar de seguir" else "Seguir") { PLib.toggleFollow(a, s) })) }) { TvPages.show(a, s) }

    fun hold(a: TvActivity, i: StreamItem) { val id = i.url?.toID().orEmpty(); a.panel(i.title.orEmpty(), listOfNotNull(
        i.uploaderUrl?.let { u -> Opt("person", "Ver o canal", TFmt.channel(i)) { TvPages.channel(a, u.toID(), TFmt.channel(i)) } }, Opt("clock", if (id in TState.saved) "Tirar do Assistir mais tarde" else "Assistir mais tarde") { TState.toggleSaved(a, i) },
        Opt("eyeOff", "Não tenho interesse", "Some daqui e avisa o YouTube") { TubioHidden.hideVideo(i); TubioAccount.sendFeedback(id, false); a.say("Certo. Esse não aparece mais"); a.home?.let { h -> h.go(h.mode) } },
        Opt("ban", "Não recomendar o canal", TFmt.channel(i)) { TubioHidden.hideChannel(i); TubioAccount.sendFeedback(id, true); a.say("Certo. Esse canal não aparece mais"); a.home?.let { h -> h.go(h.mode) } })) }
    fun hold(a: TvActivity, s: Song): Unit = a.panel(s.title, listOfNotNull(Opt("vheart", if (MLib.liked(s.id)) "Tirar das curtidas" else "Curtir") { MLib.toggleLike(a, s) }, if (Mus.song != null) Opt("queue", "Pôr na fila", "Toca depois da que está tocando") { Mus.addToQueue(s) } else null,
        s.artistId?.let { id -> Opt("person", "Ver o artista", s.artist) { TvPages.open(a, MCard(id, "artist", s.artist.substringBefore(","))) } }, s.albumId?.let { id -> Opt("disc", "Ver o álbum", s.album.orEmpty()) { TvPages.open(a, MCard(id, "album", s.album.orEmpty(), s.artist, s.art)) } }, Opt("newForYou", "Tocar parecidas") { a.lifecycleScope.launch { val l = tTry { MApi.radio(s) }.getOrDefault(emptyList()); if (l.isEmpty()) a.say("Não achei parecidas agora") else a.songs(l, 0, "Parecidas com ${s.title}") } }))

    /** what was left in the middle, of each mode; null = that mode has none of its own */
    suspend fun going(a: TvActivity, m: Int): Shelf? = when (m) {
        0 -> Shelf("Continuar assistindo", "", false, VGo.videos().map { x -> val i = x.item; val total = (i.duration ?: 1).coerceAtLeast(1); Tile(i.url.orEmpty(), i.title.orEmpty(), TFmt.channel(i), i.thumbnail, null, (x.positionSec.toFloat() / total).coerceAtLeast(.02f), "faltam ${((total - x.positionSec + 59) / 60).coerceAtLeast(1)} min", video = i,
            hold = { a.panel(i.title.orEmpty(), listOfNotNull(Opt("history", "Começar de novo") { a.video(i, 0) }, i.uploaderUrl?.let { u -> Opt("person", "Ver o canal", TFmt.channel(i)) { TvPages.channel(a, u.toID(), TFmt.channel(i)) } }, Opt("trash", "Tirar daqui") { TState.scope.launch { withContext(Dispatchers.IO) { runCatching { UserDataRepositoryHelper.userDataRepository.removeFromWatchHistory(i.url!!.toID()) } }; a.home?.shown() } })) }) { a.video(i, x.positionSec) } })
        1 -> { val mine = if (TDemo.on && !TDemo.empty) MDemo.recent else MLib.recent; val l = mine.ifEmpty { MApi.account.recentRow?.second.orEmpty() }.take(20); Shelf("Ouvir de novo", "", true, songs(a, l, "Ouvir de novo")) }
        else -> Shelf("Continuar ouvindo", "", true, PLib.going.take(12).map { episode(a, it.ep, "Continuar ouvindo") })
    }

    suspend fun video(a: TvActivity, show: suspend (List<Shelf>) -> Unit) = coroutineScope {
        var go = going(a, 0)!!; var recs = emptyList<StreamItem>(); var news = emptyList<StreamItem>(); var list = emptyList<Shelf>(); val busy = go.tiles.mapNotNull { it.video?.url?.toID() }.toMutableSet()
        suspend fun out() { val seen = busy.toSet(); val r = recs.filter { !it.isShort }; val rank = VTaste.rank(r, seen).ifEmpty { r }
            show(listOf(go) + listOf(Shelf("Pra você", if (TubioAccount.isLoggedIn || TDemo.on) "" else "em alta no Brasil", false, videos(a, rank.take(24)))) + Shelf("Inscrições", if (news.any { TFmt.isNew(it) }) "novos de hoje" else "", false, videos(a, news.take(24))) + (if (rank.size > 28) listOf(Shelf("Mais pra você", "", false, videos(a, rank.drop(24).take(24)))) else emptyList()) + list) }
        if (go.tiles.isNotEmpty()) out()
        val x = launch { recs = tTry { TvLoad.recs() }.getOrDefault(emptyList()); out() }
        val y = launch { news = tTry { feed() }.getOrDefault(emptyList()); if (news.isNotEmpty()) { x.join(); out() } }
        x.join(); y.join()
        if (TubioAccount.isLoggedIn) { VGo.account = tTry { TubioAccount.continueWatching() }.getOrDefault(VGo.account); go = going(a, 0)!!; out() }
        val m = ArrayList<Shelf>(); for (c in listOf("Ao vivo", "Música", "Jogos")) { val l = tTry { com.github.libretube.ui.tubio.TData.category(c) }.getOrDefault(emptyList()); if (l.isNotEmpty()) m += Shelf(if (c == "Ao vivo") "Ao vivo agora" else "$c em alta", "no Brasil", false, videos(a, l.filter { c != "Ao vivo" || it.isLive }.take(16))) }
        list = m; if (m.isNotEmpty()) out()
    }
    suspend fun feed(force: Boolean = false): List<StreamItem> = withContext(Dispatchers.IO) { SubscriptionHelper.getFeed(if (force) FeedRefresh.All else FeedRefresh.Automatically).filter { !it.isShort && !it.isUpcoming }.let { TubioHidden.filter(it) }.sortedByDescending { it.uploaded } }

    suspend fun music(a: TvActivity, show: suspend (List<Shelf>) -> Unit) = coroutineScope {
        var ex = MApi.Explore(); var top = emptyList<Song>(); var mix = emptyList<Song>(); var part: VMix.Moment? = null
        suspend fun out() { val acc = MApi.account; val own = MLib.saved.lists.filter { it.songs.isNotEmpty() }.map { l -> Tile("l" + l.id, l.name, if (l.songs.size == 1) "1 música" else "${l.songs.size} músicas", l.songs[0].art, square = true) { TvPages.songs(a, l.name, l.songs) } }
            show(listOf(going(a, 1)!!, Shelf("Feito pra você", "com o que você ouve", true, songs(a, mix.take(20), "Feito pra você")), Shelf(part?.title.orEmpty().ifEmpty { "Agora" }, "", true, songs(a, part?.songs.orEmpty().take(20), part?.title.orEmpty())),
                Shelf("Suas playlists", if (acc.lists.isNotEmpty()) "da sua conta" else "", true, own + acc.lists.map { card(a, it) }), Shelf(acc.artistRow?.first ?: "Seus artistas", "", true, (acc.artistRow?.second ?: acc.artists).map { card(a, it) }), Shelf("Lançamentos", "", true, ex.albums.take(20).map { card(a, it) }), Shelf("Mais tocadas", "no Brasil", true, songs(a, top.take(30), "Mais tocadas")))) }
        out()
        listOf(launch { tTry { MApi.explore() }.getOrNull()?.let { ex = it; out() } }, launch { tTry { MApi.top() }.getOrNull()?.let { top = it; out() } }, launch { tTry { VMix.moment() }.getOrNull()?.let { part = it; out() } }, launch { tTry { MApi.loadAccount() }; out()
            val s = ((if (TDemo.on) MDemo.recent else MLib.recent) + MLib.saved.likes + MApi.account.recentRow?.second.orEmpty() + MApi.account.likes).distinctBy { it.id }; if (s.isNotEmpty()) { mix = tTry { MApi.similar(s.take(12).shuffled()) }.getOrDefault(emptyList()).filter { !VMix.resting(it.id) }; out() } }).forEach { it.join() }
    }
    suspend fun pod(a: TvActivity, show: suspend (List<Shelf>) -> Unit) = coroutineScope {
        var fresh = emptyList<Episode>(); var hot = emptyList<Show>(); var auto = emptyList<Episode>()
        suspend fun out() { show(listOf(going(a, 2)!!, Shelf("Episódios novos", "de quem você segue", true, fresh.filter { PLib.at(it.id) == null }.take(20).map { episode(a, it, "Episódios novos") }), Shelf("Sua playlist", VAuto.rule(), true, auto.take(20).map { episode(a, it, "Sua playlist") }), Shelf("Seus programas", "", true, PLib.follows.map { show(a, it) }), Shelf("Em alta", "no Brasil", true, hot.map { show(a, it) }))) }
        out(); listOf(launch { val l = PLib.follows; if (l.isNotEmpty()) { fresh = tTry { PApi.latest(l.take(24)) }.getOrDefault(emptyList()).sortedByDescending { it.date }; out(); auto = tTry { VAuto.build() }.getOrDefault(emptyList()); out() } }, launch { hot = tTry { PApi.top() }.getOrDefault(emptyList()); out() }).forEach { it.join() }
    }
}
private object TvLoad { suspend fun recs() = com.github.libretube.ui.tubio.TData.recommendations(false) }

/** a page of cards: a channel, a playlist, the history… The top has the name and what can be done with all of it */
@SuppressLint("ViewConstructor")
class TvGrid(a: TvActivity, private val title: String, private val sub: String = "", private val art: String? = null, private val round: Boolean = false, private val empty: String = "Nada por aqui ainda", private val load: suspend TvGrid.() -> List<Shelf>) : TvScreen(a), TvLive {
    class Act(val icon: String, val text: String, val run: () -> Unit)
    var acts: List<Act> = emptyList(); var words = sub; private var shelves = emptyList<Shelf>(); private var job: Job? = null
    private val body = a.col { clipChildren = false; clipToPadding = false }; private val rows = ArrayList<List<TvCard>>(); private val tops = ArrayList<Int>()
    init { clipChildren = false; setBackgroundColor(T.K); addView(TvTall(a, false).apply { clipChildren = false; addView(body, LayoutParams(MATCH, WRAP)) }, LayoutParams(MATCH, MATCH)); again() }
    fun again() { job?.cancel(); waiting(); job = a.lifecycleScope.launch { val r = tTry { load() }; if (r.isFailure) fail() else { shelves = r.getOrThrow().filter { it.tiles.isNotEmpty() }; draw() } } }
    private fun head() { body.put(a.row { padDp(56, 44, 56, 22); if (art != null) put(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(if (round) 48f else 22f); ImageHelper.loadImage(art, this) }, 96, 96, r = 24)
        put(a.col { put(a.dText(title, 40f, 900, lines = 1, tracking = -.8f), MATCH); if (words.isNotEmpty()) put(a.dText(words, 18f, 600, GREY, 2, 1.35f), MATCH, t = 5) }, weight = 1f, r = 20)
        acts.forEach { x -> val b = TvBtn(a, x.icon, x.text, 60, size = 19f, base = shape(0x2EFFFFFF, dp(99).toFloat()), iconSize = 24f); put(b, WRAP, 60, l = 12); node("acts", b) { x.run() } } }, MATCH) }
    private fun clean() { body.removeAllViews(); lines.clear(); rows.clear(); tops.clear(); body.translationY = 0f }
    private fun waiting() { clean(); acts = emptyList(); head(); body.put(TvWait(a), 64, 64, l = 608, t = 180) }
    private fun fail() { clean(); acts = listOf(Act("loop", "Tentar de novo") { again() }); words = "Não carregou agora. Confere a internet da TV."; head(); focus("acts", 0) }
    fun draw() { val l = line; val c = col; clean(); head(); if (shelves.isEmpty()) body.put(a.dText(empty, 22f, 700, GREY).apply { gravity = Gravity.CENTER }, MATCH, t = 150)
        var n = 0; shelves.forEach { s -> if (s.title.isNotEmpty()) body.put(a.dText(s.title, 24f, 900, lines = 1), MATCH, l = 56, t = if (n == 0) 0 else 6, b = 14)
            val per = if (s.square) 6 else 4; s.tiles.chunked(per).forEach { part -> val r = a.row { gravity = Gravity.TOP; clipChildren = false }; val cards = part.map { t -> TvCard(a, t) }; cards.forEachIndexed { i, k -> r.put(k, k.wide, l = if (i == 0) 0 else 22); node("g$n", k, { k.lit(it) }, k.t.hold) { k.t.act() } }; body.put(r, WRAP, if (s.square) 262 else 236, l = 56); rows += cards; n++ } }
        focus(if (l in lines) l else if (rows.isNotEmpty()) "g0" else "acts", if (l in lines) c else 0); near() }
    private fun near() { val r = if (line.startsWith("g")) line.drop(1).toInt() else 0; rows.forEachIndexed { i, l -> l.forEach { it.near(i in r - 2..r + 3) } } }
    override fun moved(n: Node) { near(); post { val y = if (line == "acts") 0 else { val v = n.v.parent as View; (v.top - dp(150)).coerceIn(0, maxOf(0, body.height - height + dp(40))) }; body.animate().translationY(-y.toFloat()).setDuration(260).setInterpolator(EASE).start() } }
    override fun enter(l: String) = if (l == "acts" || line == "acts") mem[l] ?: 0 else col
    override fun edge(k: Key) = true
    override fun gone() { job?.cancel() }
}

object TvPages {
    private fun who(id: String): ChannelIdentifier = if (id.startsWith("@")) ChannelIdentifier.Handle(id.drop(1)) else ChannelIdentifier.Id(id)
    private suspend fun hist() = withContext(Dispatchers.IO) { UserDataRepositoryHelper.userDataRepository.getWatchHistory(100, null, WatchHistoryStatus.ALL).first.map { it.video } }
    fun history(a: TvActivity, m: Int): Unit = when (m) {
        0 -> a.push(TvGrid(a, "Histórico", "O que você viu aqui na TV") { listOf(Shelf("", "", false, TvData.videos(a, hist()))) })
        1 -> a.push(TvGrid(a, "Histórico", "O que você ouviu aqui na TV") { listOf(Shelf("", "", true, TvData.songs(a, if (TDemo.on) MDemo.recent else MLib.recent, "Histórico"))) })
        else -> a.push(TvGrid(a, "Histórico", "Episódios que você ouviu aqui na TV") { listOf(Shelf("", "", true, PLib.heard.map { TvData.episode(a, it.ep, "Histórico") })) })
    }
    fun follows(a: TvActivity, m: Int): Unit = when (m) {
        0 -> a.push(TvGrid(a, "Inscrições", "Os vídeos dos seus canais, do mais novo pro mais antigo", empty = "Entra com a conta pra ver os vídeos dos seus canais") {
            if (TubioAccount.isLoggedIn && SubscriptionHelper.getSubscriptionChannelIds().isEmpty()) tTry { TubioAccount.saveChannels(TubioAccount.subscribedChannels()) }
            acts = listOf(TvGrid.Act("person", "Canais") { channels(a) }, TvGrid.Act("loop", "Atualizar") { a.lifecycleScope.launch { a.say("Procurando vídeos novos…"); tTry { TvData.feed(true) }; again() } }); listOf(Shelf("", "", false, TvData.videos(a, TvData.feed().take(120)))) })
        1 -> a.push(TvGrid(a, "Seus artistas") { tTry { MApi.loadAccount(full = true) }; listOf(Shelf("", "", true, (MLib.saved.artists + MApi.account.artists).distinctBy { it.id }.map { TvData.card(a, it) })) })
        else -> a.push(TvGrid(a, "Seus programas", empty = "Busca um podcast e escolhe Seguir") { listOf(Shelf("", "", true, PLib.follows.map { TvData.show(a, it) })) })
    }
    private fun channels(a: TvActivity): Unit = a.push(TvGrid(a, "Canais") { listOf(Shelf("", "", true, withContext(Dispatchers.IO) { SubscriptionHelper.getSubscriptions() }.sortedBy { it.name.lowercase() }.map { s -> Tile(s.url, s.name, "", s.avatar, square = true, round = true) { channel(a, s.url.toID(), s.name) } })) })
    fun lists(a: TvActivity, m: Int): Unit = when (m) {
        0 -> a.push(TvGrid(a, "Suas playlists", if (TubioAccount.isLoggedIn) "da sua conta" else "", empty = "Entra com a conta pra ver suas playlists") { val l = if (TubioAccount.isLoggedIn) TubioAccount.accountPlaylists() else emptyList()
            listOf(Shelf("", "", false, (if (TubioAccount.isLoggedIn) listOf(Tile("LL", "Vídeos curtidos", "da sua conta", null) { videos(a, "Vídeos curtidos") { TubioAccount.likedVideos() } }) else emptyList()) + l.map { p -> Tile(p.browseId, p.title, p.sub, p.thumb) { videos(a, p.title) { TubioAccount.playlistVideos(p.browseId) } } })) })
        1 -> a.push(TvGrid(a, "Suas playlists") { tTry { MApi.loadAccount(full = true) }; val liked = MLib.saved.likes; listOf(Shelf("", "", true, (if (liked.isNotEmpty()) listOf(Tile("likes", "Curtidas", "${liked.size} músicas", liked[0].art, square = true) { songs(a, "Curtidas", liked) }) else emptyList()) + MLib.saved.lists.filter { it.songs.isNotEmpty() }.map { l -> Tile("l" + l.id, l.name, "${l.songs.size} músicas", l.songs[0].art, square = true) { songs(a, l.name, l.songs) } } + MApi.account.lists.map { TvData.card(a, it) } + MApi.account.albums.map { TvData.card(a, it) })) })
        else -> a.push(TvGrid(a, "Suas playlists") { listOf(Shelf("Sua playlist, ${VAuto.rule()}", "", true, tTry { VAuto.build() }.getOrDefault(emptyList()).map { TvData.episode(a, it, "Sua playlist") }), Shelf("Na fila", "", true, PLib.queue.map { TvData.episode(a, it, "Fila") })) })
    }
    fun later(a: TvActivity): Unit = videos(a, "Assistir mais tarde") { (TState.savedVideos(a) + if (TubioAccount.isLoggedIn) tTry { TubioAccount.watchLater() }.getOrDefault(emptyList()) else emptyList()).distinctBy { it.url?.toID() } }
    fun videos(a: TvActivity, title: String, load: suspend () -> List<StreamItem>): Unit = a.push(TvGrid(a, title) { val l = load().filter { !it.isUpcoming }; words = if (l.size == 1) "1 vídeo" else "${l.size} vídeos"; if (l.isNotEmpty()) acts = listOf(TvGrid.Act("play", "Assistir tudo") { a.video(l[0], after = l.drop(1)) }, TvGrid.Act("vshuffle", "Aleatório") { val s = l.shuffled(); a.video(s[0], after = s.drop(1)) }); listOf(Shelf("", "", false, l.map { TvData.video(a, it, all = l) })) })
    fun songs(a: TvActivity, title: String, l: List<Song>, sub: String = "", art: String? = null, more: List<Shelf> = emptyList(), acts2: List<TvGrid.Act> = emptyList()): Unit = a.push(TvGrid(a, title, sub, art) { page(a, title, l, more, acts2) })
    private fun TvGrid.page(a: TvActivity, title: String, l: List<Song>, more: List<Shelf>, acts2: List<TvGrid.Act> = emptyList()): List<Shelf> { if (l.isNotEmpty()) acts = listOf(TvGrid.Act("play", "Tocar") { a.songs(l, 0, title) }, TvGrid.Act("vshuffle", "Aleatório") { a.songs(VMix.shuffle(l), 0, title) }) + acts2; return listOf(Shelf("", "", true, TvData.songs(a, l, title))) + more }
    fun open(a: TvActivity, c: MCard): Unit = a.push(TvGrid(a, c.title, c.sub, c.art, c.kind == "artist") {
        val p = MApi.open(c); if (p.facts.isNotEmpty()) words = p.facts.joinToString("  ·  ") { it.second }
        val f = if (c.kind == "artist") listOf(TvGrid.Act(if (MLib.follows(c.id)) "check" else "plus", if (MLib.follows(c.id)) "Seguindo" else "Seguir") { MLib.toggleFollow(a, c); again() }) else if (c.kind == "album") listOf(TvGrid.Act(if (MLib.hasAlbum(c.id)) "check" else "plus", if (MLib.hasAlbum(c.id)) "Salvo" else "Salvar") { MLib.toggleAlbum(a, c); again() }) else emptyList()
        page(a, c.title, p.songs, p.rows.map { (t, l) -> Shelf(t, "", true, l.map { TvData.card(a, it) }) }, f) })
    fun channel(a: TvActivity, id: String, name: String): Unit = a.push(TvGrid(a, name, "", TAvatars.of(id), true) {
        val ch = withContext(Dispatchers.IO) { if (TDemo.on) TDemo.channel(who(id)) else MediaServiceRepository.instance.getChannel(who(id)) }
        if (ch.subscriberCount > 0) words = TFmt.count(ch.subscriberCount) + " inscritos"; val url = "/channel/$id"
        acts = listOf(TvGrid.Act(if (TState.isSubscribed(url)) "check" else "plus", if (TState.isSubscribed(url)) "Inscrito aqui" else "Seguir aqui") { TState.toggleSubscribed(a, url, ch.name ?: name, ch.avatarUrl, ch.verified) { again() } })
        listOf(Shelf("", "", false, TvData.videos(a, ch.relatedStreams.map { if (it.uploaderName.isNullOrEmpty()) it.copy(uploaderName = ch.name ?: name, uploaderUrl = url) else it }))) })
    fun show(a: TvActivity, s: Show): Unit = a.push(TvGrid(a, s.title, s.author, s.art) { val p = PApi.page(s); val on = PLib.follow(s.id) != null; words = listOf(s.author, "${p.eps.size} episódios").filter { it.isNotEmpty() }.joinToString("  ·  ")
        acts = listOfNotNull(p.eps.firstOrNull()?.let { e -> TvGrid.Act("play", "Ouvir o mais novo") { a.episode(e, s.title) } }, TvGrid.Act(if (on) "check" else "plus", if (on) "Seguindo" else "Seguir") { PLib.toggleFollow(a, p.show); again() }); listOf(Shelf("", "", true, p.eps.take(150).map { TvData.episode(a, it, s.title) })) })

    // ---------------- timer ----------------
    private var stopAt = 0L; private var stop: Job? = null; var endOfVideo = false
    fun sleep(a: TvActivity) {
        val left = if (stopAt > 0) ((stopAt - System.currentTimeMillis() + 59_999) / 60_000).toInt() else 0
        a.panel("Timer de dormir" + if (left > 0) "\nfaltam $left min" else "", listOf(Opt("close", "Desligado", on = left == 0 && !endOfVideo) { set(a, 0) }) + listOf(15, 30, 45, 60, 90).map { m -> Opt("moon", if (m < 60) "$m minutos" else if (m == 60) "1 hora" else "1 hora e meia") { set(a, m) } } + Opt("moon", "Quando este acabar", "No fim do vídeo, da música ou do episódio", endOfVideo) { set(a, 0, false); endOfVideo = true; if (Now.wanted) { if (Now.pod) Pod.sleep(-1) else Mus.sleep(-1) }; a.say("Para quando este acabar") }) }
    private fun set(a: TvActivity, m: Int, say: Boolean = true) { stop?.cancel(); endOfVideo = false; stopAt = 0; if (Mus.sleepAt != 0L) Mus.sleep(0); if (Pod.sleepAt != 0L) Pod.sleep(0); if (m == 0) { if (say) a.say("Timer desligado"); return }
        stopAt = System.currentTimeMillis() + m * 60_000L; a.say("Para em $m minutos")
        stop = TState.scope.launch { delay(m * 60_000L); stopAt = 0; Mus.pause(); Pod.pause(); TvVideo.asleep?.invoke(); a.awake(false); a.say("Timer: pausado. Boa noite") } }
}
