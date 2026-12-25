package com.github.libretube.music

import android.content.Context
import android.widget.LinearLayout
import com.github.libretube.LibreTubeApp
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** something the text of an episode points to */
@Serializable data class PLink(val name: String, val url: String)
@Serializable data class VMoment(val ep: Episode, val ms: Long, val note: String = "", val at: Long = 0)
/** a programme heard in order; [eps] = this one and the next ones, oldest first */
@Serializable data class VRun(val show: Show, val eps: List<Episode>, val done: Int, val total: Int, val at: Long = 0)

private val json = Json { ignoreUnknownKeys = true }
private fun small(e: Episode) = e.copy(desc = "", marks = emptyList(), links = emptyList())

/** VIBE: the points of the episodes the user wants to find again. They go along in the backup */
object VMoments {
    private const val KEY = "vibe_moments"
    private var cache: List<VMoment>? = null
    var all: List<VMoment>
        get() = cache ?: runCatching { json.decodeFromString<List<VMoment>>(PreferenceHelper.getString(KEY, "[]")) }.getOrDefault(emptyList()).also { cache = it }
        private set(v) { cache = v; PreferenceHelper.putString(KEY, json.encodeToString(v)); PLib.touch() }
    fun of(id: String) = all.filter { it.ep.id == id }.sortedBy { it.ms }
    fun has(id: String) = all.any { it.ep.id == id }
    fun mark(c: Context) {
        val e = Pod.ep ?: return; val ms = Pod.position
        if (of(e.id).any { kotlin.math.abs(it.ms - ms) < 3_000 }) { c.tToast("Esse momento já está marcado"); return }
        all = (listOf(VMoment(small(e), ms, "", System.currentTimeMillis())) + all).take(500); c.tToast("Momento marcado em ${TFmt.time(ms / 1000)}")
    }
    fun name(m: VMoment, t: String) { all = all.map { if (it == m) it.copy(note = t) else it } }
    fun drop(m: VMoment) { all = all - m }
    fun go(c: Context, m: VMoment) { if (Pod.ep?.id == m.ep.id) { Pod.seek(m.ms); if (!Pod.wanted) Pod.resume() } else { Pod.play(m.ep, "Seus momentos", m.ms); MHost.of(c)?.openPlayer() } }
    fun menu(c: Context, m: VMoment) = MSheets.options(c, m.note.ifEmpty { "Momento em " + TFmt.time(m.ms / 1000) }, listOf(
        Triple("play", "Ouvir daqui" to m.ep.title) { go(c, m) }, Triple("edit", (if (m.note.isEmpty()) "Dar um nome" else "Mudar o nome") to "") { MSheets.name(c, "Nome do momento", m.note, "Do que falavam?") { name(m, it) } },
        Triple("share", "Compartilhar" to "") { MSheets.share(c, "${m.ep.title} · ${m.ep.showTitle}, em ${TFmt.time(m.ms / 1000)}" + if (m.note.isEmpty()) "" else ": ${m.note}", if (m.ep.yt) "https://youtu.be/${m.ep.id}?t=${m.ms / 1000}" else m.ep.url) },
        Triple("trash", "Apagar o momento" to "") { drop(m); c.tToast("Momento apagado") }))
}

/** VIBE: "Maratona": a programme from the first episode to the last, each one calling the next */
object VMarathon {
    private const val KEY = "vibe_marathons"
    private var cache: List<VRun>? = null
    var all: List<VRun>
        get() = cache ?: runCatching { json.decodeFromString<List<VRun>>(PreferenceHelper.getString(KEY, "[]")) }.getOrDefault(emptyList()).also { cache = it }
        private set(v) { cache = v; PreferenceHelper.putString(KEY, json.encodeToString(v)); PLib.touch() }
    fun of(show: String) = all.firstOrNull { it.show.id == show }
    fun has(id: String) = all.any { r -> r.eps.any { it.id == id } }
    fun stop(show: String) { all = all.filter { it.show.id != show } }
    /** [from] = null starts at the very first */
    suspend fun start(c: Context, s: Show, from: String?): Boolean {
        val l = PApi.whole(s); if (l.isEmpty()) return false
        val i = if (from == null) 0 else l.indexOfFirst { it.id == from }.coerceAtLeast(0)
        put(s, l, i); val e = l[i]; Pod.play(e, "Maratona"); c.tToast("Maratona: ${i + 1} de ${l.size}"); return true
    }
    private fun put(s: Show, l: List<Episode>, i: Int) { all = listOf(VRun(s, l.drop(i).take(40).map { small(it) }, i, l.size, System.currentTimeMillis())) + all.filter { it.show.id != s.id } }
    /** what comes after [e] in its marathon; it also walks one step */
    fun after(e: Episode): Episode? {
        val r = of(e.showId) ?: return null; val i = r.eps.indexOfFirst { it.id == e.id }; if (i < 0) return null
        val n = r.eps.getOrNull(i + 1); if (n == null) { stop(e.showId); LibreTubeApp.instance.tToast("Fim da maratona de ${r.show.title}"); return null }
        walk(r, i + 1); return n
    }
    private fun walk(r: VRun, k: Int) {
        val x = r.copy(eps = r.eps.drop(k), done = r.done + k, at = System.currentTimeMillis()); all = all.map { if (it.show.id == r.show.id) x else it }
        // few left in hand: brings more of them
        if (x.eps.size < 8 && x.done + x.eps.size < x.total) TState.scope.launch { runCatching { val l = PApi.whole(r.show); val i = l.indexOfFirst { it.id == x.eps[0].id }; if (i >= 0 && of(r.show.id)?.eps?.firstOrNull()?.id == x.eps[0].id) put(r.show, l, i) } }
    }
    /** an episode of the marathon was opened by hand: it goes on from there */
    fun opened(e: Episode) { val r = of(e.showId) ?: return; val i = r.eps.indexOfFirst { it.id == e.id }; if (i > 0) walk(r, i) }
    fun resume(c: Context, r: VRun) { r.eps.firstOrNull()?.let { Pod.play(it, "Maratona"); MHost.of(c)?.openPlayer() } }
    fun ask(c: Context, s: Show) {
        val r = of(s.id)
        MSheets.options(c, "Maratona", listOfNotNull(
            r?.let { Triple("play", "Continuar" to "${it.done + 1} de ${it.total} · ${it.eps.firstOrNull()?.title.orEmpty()}") { resume(c, it) } },
            Triple("list", (if (r == null) "Do primeiro episódio" else "Recomeçar do primeiro") to "Toca na ordem em que saíram") { begin(c, s, null) },
            r?.let { Triple("close", "Parar a maratona" to "O que você já ouviu continua marcado") { stop(s.id); c.tToast("Maratona parada") } }))
    }
    fun begin(c: Context, s: Show, from: String?) { c.tToast("Procurando os episódios…"); TState.scope.launch { val ok = runCatching { start(c, s, from) }.getOrDefault(false); if (ok) MHost.of(c)?.openPlayer() else c.tToast("Não carregou agora. Confere a internet") } }
}

/** VIBE: the playlist that makes itself: new episodes of who is followed, by the rules the user chose */
object VAuto {
    private fun i(k: String, d: Int) = PreferenceHelper.getInt("vibe_auto_$k", d)
    var days get() = i("days", 14); set(v) = PreferenceHelper.putInt("vibe_auto_days", v)
    var long get() = i("long", 0); set(v) = PreferenceHelper.putInt("vibe_auto_long", v)
    var each get() = i("each", 2); set(v) = PreferenceHelper.putInt("vibe_auto_each", v)
    var out: Set<String> get() = PreferenceHelper.getString("vibe_auto_out", "").split("|").filter { it.isNotEmpty() }.toSet(); set(v) = PreferenceHelper.putString("vibe_auto_out", v.joinToString("|"))
    fun rule() = listOfNotNull(if (days == 0) "de qualquer data" else "dos últimos $days dias", if (long > 0) "até $long min" else null).joinToString(", ")
    suspend fun build(): List<Episode> = coroutineScope {
        val now = System.currentTimeMillis()
        PLib.follows.filter { it.id !in out }.take(30).map { s -> async { runCatching { PApi.page(s).eps }.getOrDefault(emptyList()).filter { e -> PLib.at(e.id)?.done != true && (days == 0 || now - e.date < days * 86_400_000L) && (long == 0 || e.sec in 1..long * 60) }.take(each) } }.awaitAll().flatten().sortedByDescending { it.date }.take(30)
    }
    fun play(c: Context, l: List<Episode>) { if (l.isEmpty()) return; val own = PLib.queue.filter { q -> l.none { it.id == q.id } }; Pod.play(l[0], "Sua playlist"); PLib.queue = l.drop(1).map { small(it) } + own; MHost.of(c)?.openPlayer() }
}

/** where an episode points to, in the player and in its sheet */
object VLinks {
    fun read(html: String): List<PLink> {
        val out = LinkedHashMap<String, PLink>()
        fun add(u: String, t: String) { val url = u.replace("&amp;", "&").trim().trimEnd('.', ',', ')', ';'); if (!url.startsWith("http") || url.length > 600) return
            val host = runCatching { java.net.URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault(""); if (host.isEmpty()) return
            val n = androidx.core.text.HtmlCompat.fromHtml(t, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT).toString().replace(Regex("\\s+"), " ").trim()
            val k = url.substringBefore("?").trimEnd('/').lowercase(); if (k !in out) out[k] = PLink(if (n.length < 3 || n.startsWith("http") || Regex("^(clique )?(aqui|here|link|saiba mais)\\W*$", RegexOption.IGNORE_CASE).matches(n)) host else n.take(90), url) }
        Regex("<a\\s[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(html).forEach { add(it.groupValues[1], it.groupValues[2]) }
        // written in the open; the words of the same line before it are its name
        html.replace(Regex("<a\\s.*?</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ").replace(Regex("<[^>]+>"), "\n").lines().forEach { l -> Regex("https?://[^\\s<>\"]+").findAll(l).forEach { m -> add(m.value, l.substring(0, m.range.first).substringAfterLast("http").trim(' ', '-', ':', '–', '|', '•', '(')) } }
        return out.values.take(15)
    }
    fun rows(b: LinearLayout, l: List<PLink>) = l.forEach { x -> b.put(b.context.row { padDp(8, 10, 8, 10); minimumHeight = dp(50); put(context.tIcon("share", 19f, T.ACC, 2f), 19, 19, r = 13)
        put(context.col { put(context.tText(x.name, 14.5f, 700, lines = 2, lineHeight = 1.3f), MATCH); val h = runCatching { java.net.URI(x.url).host.orEmpty().removePrefix("www.") }.getOrDefault(""); if (h.isNotEmpty() && h != x.name) put(context.tText(h, 12.5f, 600, T.MUT, 1), MATCH, t = 2) }, weight = 1f)
        contentDescription = "Abrir ${x.name}"; tap { open(context, x.url) } }, MATCH) }
    private fun open(c: Context, u: String) { val a = generateSequence(c) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is BaseActivity } as? BaseActivity; if (a != null) com.github.libretube.helpers.IntentHelper.openLinkFromHref(a, a.supportFragmentManager, u) }
}
