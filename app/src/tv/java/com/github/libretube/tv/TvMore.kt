package com.github.libretube.tv

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import com.github.libretube.BuildConfig
import com.github.libretube.R
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.enums.SbSkipOptions
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.*
import com.github.libretube.music.*
import com.github.libretube.ui.tubio.*
import com.github.libretube.util.VSkip
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** the keyboard at the left, what was found at the right */
@SuppressLint("ViewConstructor")
class TvSearch(a: TvActivity) : TvScreen(a) {
    private var q = ""; private var job: Job? = null; private var soon = false; private val text = a.dText("", 24f, 800, lines = 1).apply { ellipsize = android.text.TextUtils.TruncateAt.START }; private val out = a.col { clipChildren = false }; private val side = TvTall(a); private var lists = ArrayList<TvLine>(); private val find = VFind(a) { draw() }
    init {
        setBackgroundColor(T.K); val left = a.col(); left.put(a.row { background = shape(0xFF1A1A1D.toInt(), dp(99).toFloat()); padDp(26, 0, 26, 0); put(a.tIcon("search", 26f, T.W, 1.9f), 26, 26, r = 16); put(text, weight = 1f) }, MATCH, 70, b = 22)
        "abcdefghijklmnopqrstuvwxyz1234567890".chunked(6).forEachIndexed { r, s -> left.put(a.row { s.forEachIndexed { i, c -> val b = TvBtn(a, null, c.uppercase(), 60, 0, 23f, 800, 0, base = shape(0xFF1A1A1D.toInt(), dp(16).toFloat()), grow = 1f, radius = 16); put(b, h = 60, weight = 1f, l = if (i == 0) 0 else 8); node("k$r", b) { type(c.toString()) } } }, MATCH, b = 8) }
        left.put(a.row { listOf<Triple<String, String?, () -> Unit>>(Triple("Falar", "podcasts") { a.listen { set(it) } }, Triple("Espaço", null) { type(" ") }, Triple("Apagar", null) { set(q.dropLast(1)) }).forEachIndexed { i, (t, ic, f) -> val b = TvBtn(a, ic, if (ic != null) null else t, 60, 0, 18f, 800, 0, 26f, shape(if (i == 0) RED else 0xFF1A1A1D.toInt(), dp(16).toFloat()), grow = 1f, radius = 16); b.contentDescription = t; put(b, h = 60, weight = 1f, l = if (i == 0) 0 else 8); node("k6", b, hold = if (i == 2) ({ set("") }) else null, act = f) } }, MATCH)
        side.addView(out, LayoutParams(MATCH, WRAP)); put(side, MATCH, MATCH, l = 530, t = 52); put(left, 440, WRAP, l = 56, t = 52); set(""); focus("k0", 0)
    }
    private fun type(c: String) { if (q.length < 60 && !(c == " " && q.isEmpty())) set(q + c) }
    fun set(t: String) { q = t.lowercase(); text.text = q.ifEmpty { "Buscar no Vibe" }; text.setTextColor(if (q.isEmpty()) 0xFF8D8D95.toInt() else T.W); job?.cancel(); find.clear(); soon = true; draw(); if (q.trim().length < 2) return
        job = a.lifecycleScope.launch { delay(650); soon = false; find.ask(this, q.trim()); PLib.searched(false, q.trim()) } }
    private fun draw() {
        val at = line; val c = col; lines.keys.filter { it[0] == 'r' }.forEach { lines.remove(it) }; out.removeAllViews(); lists = ArrayList(); val sh = ArrayList<Shelf>()
        if (q.trim().length < 2) { val r = PLib.searches(false); if (r.isNotEmpty()) { out.put(a.dText("Buscas recentes", 24f, 900), l = 18, b = 14); r.take(7).forEachIndexed { i, x -> val b = TvBtn(a, "history", x, 58, size = 20f, weight = 800, pad = 22, iconSize = 23f, base = shape(0xFF1A1A1D.toInt(), dp(99).toFloat()), grow = 1f); out.put(b, WRAP, 58, l = 18, b = 10); node("r$i", b, hold = { PLib.forget(false, x); draw() }) { set(x) } } } }
        else {
            val v = TubioHidden.filter(find.videos.orEmpty().filter { it.type == StreamItem.TYPE_STREAM }.map { it.toStreamItem() }); val ch = find.videos.orEmpty().filter { it.type == StreamItem.TYPE_CHANNEL }.take(4)
            sh += Shelf("Vídeos", "", false, TvData.videos(a, (find.lives + v).distinctBy { it.url?.toID() }.take(24))); val m = find.music
            sh += Shelf("Músicas e podcasts", "", true, m?.let { TvData.songs(a, it.songs.take(12), "Buscar") }.orEmpty() + find.shows.orEmpty().take(8).map { TvData.show(a, it) })
            sh += Shelf("Canais e artistas", "", true, ch.map { x -> Tile(x.url, x.name.orEmpty(), if (x.subscribers > 0) TFmt.count(x.subscribers) + " inscritos" else "Canal", x.thumbnail, square = true, round = true) { TvPages.channel(a, x.url.toID(), x.name.orEmpty()) } } + m?.artists.orEmpty().take(6).map { TvData.card(a, it) })
            sh += Shelf("Álbuns e playlists", "", true, (m?.albums.orEmpty().take(8) + m?.lists.orEmpty().take(8)).map { TvData.card(a, it) }); sh += Shelf("Episódios", "", true, find.eps.take(16).map { TvData.episode(a, it, "Buscar") })
            sh.removeAll { it.tiles.isEmpty() }; sh.forEachIndexed { i, s -> val l = TvLine(a, s, 18); lists += l; out.put(l, MATCH, if (s.square) 290 else 268); l.cards.forEach { k -> node("r$i", k, { k.lit(it) }, k.t.hold) { k.t.act() } } }
            if (sh.isEmpty()) { if (find.busy || soon) out.put(TvWait(a), 60, 60, l = 300, t = 220) else { out.put(a.dText("Nada com \"${q.trim()}\"", 28f, 900), l = 18, t = 200); out.put(a.dText(if (find.failed > 0) "A busca não respondeu. Confere a internet da TV." else "Confere se escreveu certo.", 19f, 600, GREY), l = 18, t = 8) } }
        }
        focus(if (at in lines) at else if (at.startsWith("r")) "k0" else at, c); place()
    }
    private fun place() { val r = if (line.startsWith("r")) line.drop(1).toInt() else 0; val y = lists.take(r).sumOf { if (it.shelf.square) 290 else 268 }; out.animate().translationY(-dp(y).toFloat()).setDuration(240).setInterpolator(EASE).start(); lists.forEachIndexed { i, l -> l.alpha = if (i < r) 0f else 1f; l.look(if ("r$i" == line) col else mem["r$i"] ?: 0, i in r - 1..r + 2, 732) } }
    override fun moved(n: Node) = place()
    override fun key(k: Key, repeat: Int): Boolean {
        val kb = line.startsWith("k"); when {
            k == Key.RIGHT && kb && col == lines[line]!!.size - 1 -> { if ("r0" in lines) focus("r0", mem["r0"] ?: 0); return true }
            k == Key.LEFT && !kb && (col == 0 || lists.isEmpty()) -> { focus("k0", 5); return true }
            k == Key.DOWN && line == "k5" -> { focus("k6", col / 2); return true }; k == Key.UP && line == "k6" -> { focus("k5", col * 2); return true }
            (k == Key.DOWN || k == Key.UP) && kb -> { val n = line.drop(1).toInt() + if (k == Key.UP) -1 else 1; if (n in 0..6) focus("k$n", col); return true }
            (k == Key.DOWN || k == Key.UP) -> { val n = line.drop(1).toInt() + if (k == Key.UP) -1 else 1; if ("r$n" in lines) focus("r$n", mem["r$n"] ?: 0); return true } }
        super.key(k, repeat); return true
    }
    override fun back(): Boolean { if (line.startsWith("r")) { focus("k0", 0); return true }; return false }
    override fun gone() { job?.cancel() }
}

/** Configurações */
@SuppressLint("ViewConstructor")
class TvConfig(a: TvActivity) : TvScreen(a) {
    private val body = a.col(); private val box = TvTall(a)
    init { setBackgroundColor(T.K); put(a.dText("Configurações", 44f, 900, lines = 1, tracking = -.8f), l = 56, t = 52); box.addView(body, LayoutParams(MATCH, WRAP)); put(box, 760, MATCH, l = 56, t = 132); put(a.dText("Vibe da TV ${BuildConfig.VERSION_NAME}", 17f, 700, 0xFF77777F.toInt(), 1), g = Gravity.END or Gravity.BOTTOM, r = 56, b = 40); draw() }
    private fun draw() {
        val at = line; body.removeAllViews(); lines.clear(); var n = 0
        fun row(ic: String, t: String, s: String, on: Boolean? = null, end: String = "", act: () -> Unit) {
            val x = a.tIcon(ic, 30f, T.W, 1.9f); val h = a.dText(t, 21f, 800, lines = 1); val m = a.dText(s, 17f, 600, GREY, 1); val e = a.dText(end, 19f, 800, 0xFFFF8279.toInt(), 1); val knob = if (on != null) FrameLayout(a).apply { background = shape(if (on) RED else 0xFF48484C.toInt(), dp(99).toFloat()); put(View(a).apply { background = oval(T.W) }, 26, 26, Gravity.CENTER_VERTICAL, l = if (on) 28 else 4) } else null
            val r = a.row { padDp(26, 10, 26, 10); put(x, 30, 30, r = 20); put(a.col { put(h, MATCH); put(m, MATCH, t = 1) }, weight = 1f); if (knob != null) put(knob, 58, 34, l = 14) else if (end.isNotEmpty()) put(e, l = 14) }; body.put(r, MATCH, 82, b = 9)
            node("c${n++}", r, { f -> r.background = shape(if (f) T.W else 0xFF141416.toInt(), dp(22).toFloat()); h.setTextColor(if (f) T.K else T.W); m.setTextColor(if (f) 0xFF555555.toInt() else GREY); e.setTextColor(if (f) 0xFFC5221A.toInt() else 0xFFFF8279.toInt()); x.setTIcon(ic, 30f, if (f) T.K else T.W, 1.9f) }) { act() }; r.background = shape(0xFF141416.toInt(), dp(22).toFloat()) }
        row("next", "Pular patrocínio sozinho", "Trechos marcados pela comunidade", VSkip.mode("sponsor") == 0) { VSkip.mode("sponsor", if (VSkip.mode("sponsor") == 0) 1 else 0); draw() }
        row("tag", "Título e capa sem clickbait", "Os que a comunidade escreveu", V.clearTitle) { val v = !V.clearTitle; V.clearTitle = v; V.clearCover = v; draw() }
        row("play", "Começar a tocar sozinho", "Quando você abre um vídeo, e o próximo no fim", TvSet.auto) { TvSet.auto = !TvSet.auto; draw() }
        row("screen", "Prévia ao parar numa capa", "O vídeo roda atrás, sem som", TvSet.peek) { TvSet.peek = !TvSet.peek; draw() }
        row("history", "Contar no histórico da conta", "Ajuda o YouTube a acertar o \"Pra você\"", TubioAccount.historyEnabled) { PreferenceHelper.putBoolean(TubioAccount.KEY_HISTORY, !TubioAccount.historyEnabled); draw() }
        row("sliders", "Pular outros trechos", "Abertura, divulgação, pedido de inscrição…", end = "Escolher") { parts() }
        row("share", "Ligar com o celular", "Manda o vídeo do celular pra cá", end = "Ver código") { a.push(TvCode(a)) }
        row("person", "Perfis", VPeople.all(a).firstOrNull { it.id == VPeople.current(a) }?.name ?: "Entrar com a conta", end = "Trocar") { a.push(TvWho(a)) }
        row("dlSimple", "Atualização", if (VUp.new != null) "Vibe ${VUp.new!!.name} chegou" else "Procura uma versão nova do Vibe da TV", end = if (VUp.new != null) "Atualizar" else "Procurar") { if (VUp.new != null) TvSet.update(a) else { a.say("Procurando…"); a.lifecycleScope.launch { val r = VUp.look(true); if (r == null) a.say("Não deu pra procurar agora") else if (!r) a.say("Você já está na versão mais nova") else { draw(); TvSet.update(a) } } } }
        row("words", "Alguma coisa parou sozinha?", "Mostra o motivo num código, pra ler com o celular", end = "Mostrar") { a.push(TvReport(a)) }
        focus(if (at in lines) at else "c0", 0)
    }
    private fun parts() { val names = listOf("Pula", "Mostra o botão", "Não faz nada"); a.panel("Pular trechos", VSkip.kinds.map { k -> Opt("next", k.name, names[VSkip.mode(k.key)]) { a.panel(k.name, names.mapIndexed { i, t -> Opt(null, t, on = VSkip.mode(k.key) == i) { VSkip.mode(k.key, i); parts() } }) } }) }
    override fun moved(n: Node) { post { val h = box.height - dp(40); val y = (n.v.top - h / 2 + n.v.height / 2).coerceIn(0, maxOf(0, body.height - h)); body.animate().translationY(-y.toFloat()).setDuration(180).start() } }
    override fun shown() { if (lines.isNotEmpty()) draw() }
    override fun edge(k: Key) = true
}

/** the code that the phone types once */
class TvCode(a: TvActivity) : TvScreen(a) {
    private val box = a.col { gravity = Gravity.CENTER_HORIZONTAL }; private var job: Job? = null
    init { setBackgroundColor(T.K); put(box, 900, WRAP, Gravity.CENTER); box.put(TvWait(a), 64, 64); ask() }
    private fun ask() { job = a.lifecycleScope.launch { val c = tTry { TvLink.code() }.getOrNull(); box.removeAllViews()
        if (c == null) { box.put(a.dText("Não consegui o código agora", 34f, 900)); box.put(a.dText("Confere a internet da TV e abre de novo.", 20f, 600, GREY), t = 10); return@launch }
        box.put(a.tIcon("tv", 52f, RED, 1.9f), 52, 52, b = 20); box.put(a.dText("Ligar com o celular", 40f, 900, tracking = -.8f)); box.put(a.dText("No Vibe do celular, abre um vídeo, toca no botão da TV e digita:", 21f, 600, 0xFFCFCFD6.toInt()), t = 10); box.put(a.dText(c, 66f, 900, lines = 1, tracking = 2f), t = 26)
        box.put(a.dText("Só precisa uma vez. Depois é só mandar o vídeo, com o Vibe aberto na TV.\nO código vale uns 5 minutos.", 19f, 600, GREY, lineHeight = 1.5f).apply { gravity = Gravity.CENTER }, t = 26) } }
    override fun gone() { job?.cancel() }
    override fun edge(k: Key) = true
}

/** the notes of what stopped, in a code that the phone reads as text */
class TvReport(a: TvActivity) : TvScreen(a) {
    init { setBackgroundColor(T.K); val t = VTrail.text().lines().let { l -> (l.take(1) + l.drop(1).takeLast(14)).joinToString("\n") }.take(1100); val q = runCatching { VParty.qr(t, dp(430)) }.getOrNull()
        put(a.row { if (q != null) put(ImageView(a).apply { setImageBitmap(q); setBackgroundColor(T.W); round(26f) }, 440, 440, r = 56); put(a.col { put(a.dText("Alguma coisa parou?", 40f, 900, lines = 2, tracking = -.8f), MATCH); put(a.dText("Aponta a câmera do celular pro código. Aparece um texto: copia e cola na conversa com o Claude.", 21f, 600, 0xFFCFCFD6.toInt(), lineHeight = 1.45f), MATCH, t = 14); put(a.dText("Não leva link nem nada da sua conta.", 18f, 600, GREY), MATCH, t = 14) }, 560) }, WRAP, WRAP, Gravity.CENTER) }
    override fun edge(k: Key) = true
}

/** the new version coming */
class TvUpdate(a: TvActivity) : TvScreen(a), TvLive {
    private val bar = TvBar(a); private val t = a.dText("Baixando", 34f, 900, lines = 1); private val s = a.dText("", 20f, 600, GREY, 1); private var began = false
    init { setBackgroundColor(T.K); val n = VUp.new; put(a.col { gravity = Gravity.CENTER_HORIZONTAL; put(ImageView(a).apply { setImageResource(R.drawable.vibe_sphere) }, 90, 90, b = 24); t.text = "Vibe ${n?.name.orEmpty()}"; put(t); put(s, t = 8); put(bar, 640, 40, t = 22); n?.notes?.take(8)?.forEach { x -> put(a.row { gravity = Gravity.TOP; put(View(a).apply { background = oval(RED) }, 7, 7, t = 9, r = 13); put(a.dText(x, 19f, 600, 0xFFCFCFD6.toInt(), 2, 1.35f), weight = 1f) }, 640, t = 10) } }, WRAP, WRAP, Gravity.CENTER)
        val b = TvBtn(a, null, "Voltar", 58, base = shape(0x2EFFFFFF, dp(99).toFloat())); put(b, WRAP, 58, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, b = 34); node("b", b) { a.pop(this) }; focus("b", 0) }
    override fun tick() { val p = VUp.percent; if (p >= 0) { began = true; bar.set(p / 100f); s.text = "Baixando, ${VUp.say().substringBefore(".")}" } else if (VUp.ready) { bar.set(1f); s.text = "Pronto. A TV vai perguntar se pode instalar" } else if (began) { s.text = "Não deu pra baixar agora. Tenta de novo daqui a pouco" } }
    override fun edge(k: Key) = true
}
