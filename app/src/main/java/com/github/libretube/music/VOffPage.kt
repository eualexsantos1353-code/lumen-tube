package com.github.libretube.music

import android.content.Context
import android.view.Gravity
import android.view.View
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.helpers.VOff
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** the big switch, the same on every screen where it shows */
fun Context.vOffSwitch(): View { val on = VOff.on
    return row {
        background = shape(if (on) T.red(0x29) else T.V1, dp(22).toFloat()); padDp(16, 13, 16, 13)
        put(tIcon("ban", 23f, if (on) T.ACC else T.MUT, 1.9f), 23, 23, r = 13)
        put(col { put(tText("Modo sem internet", 15.5f, 900, lines = 1), MATCH); put(tText(if (on) "Ligado. Só toca o que está baixado" else "Corta a internet do Vibe e só toca o baixado", 12.5f, 600, T.MUT, lineHeight = 1.4f), MATCH, t = 2) }, weight = 1f, r = 12)
        val t = TToggle(context).apply { set(on, false) }; put(t); contentDescription = "Modo sem internet" + if (on) ", ligado" else ", desligado"; tap { t.on = !t.on; postDelayed({ VOff.set(context, t.on) }, 180) }
    }
}

/**
 * VIBE: what a screen shows when nothing can come from the internet: only what is downloaded.
 * [kind] -1 everything, 0 videos, 1 music, 2 podcasts.
 */
class VOffPage(private val c: Context, private val scope: CoroutineScope, private val kind: Int, private val redraw: () -> Unit) {
    private class One(val kind: Int, val art: String?, val title: String, val meta: String, val open: () -> Unit)
    private var all: List<One>? = null; private var job: Job? = null
    val on get() = VOff.none

    fun load() {
        if (job?.isActive == true) return
        job = scope.launch {
            val h = MHost.of(c); val db = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }.reversed()
            fun line(vararg s: String) = s.filter { it.isNotEmpty() }.joinToString(" · ")
            val whole = db.filter { d -> d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished } }.map { it.download.videoId }.toSet()
            val v = db.filter { d -> val id = d.download.videoId; id !in MLib.downloads && id !in PLib.downloads && !VClean.hidden(id) && d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished } }
                .map { d -> val i = d.download.toStreamItem(); One(0, i.thumbnail, i.title.orEmpty(), line(TFmt.channel(i), if ((i.duration ?: 0) > 0) TFmt.mins(i.duration!!) else "")) { c.openVideo(i, offline = true) } }
            val songs = MLib.downloads.values.toList().reversed().filter { it.id !in PLib.downloads && it.id in whole }
            val m = songs.mapIndexed { k, s -> One(1, MLib.cover(s), s.title, s.artist) { h?.play(songs, k, "Downloads") } }
            val p = PLib.downloads.values.toList().reversed().filter { PLib.downloaded(c, it.ep.id) }
                .map { d -> One(2, d.ep.art ?: d.ep.showArt, d.ep.title, line(d.ep.showTitle, if (d.ep.sec > 0) TFmt.mins(d.ep.sec.toLong()) else "")) { Pod.play(d.ep, "Downloads"); h?.openPlayer() } }
            all = (v + m + p).filter { kind < 0 || it.kind == kind }; redraw()
        }
    }
    private fun row(o: One) = TItem.Block(c.row { padDp(18, 8, 18, 8)
        put(MCover(c, 13f).apply { set(o.art) }, if (o.kind == 0) 98 else 56, 56, r = 13)
        put(c.col { put(c.tText(o.title, 14.5f, 800, lines = 2, lineHeight = 1.28f), MATCH); put(c.tText(o.meta, 12.5f, 600, T.MUT, 2, 1.4f), MATCH, t = 3) }, weight = 1f, r = 10)
        put(c.tIcon("play", 20f, T.MUT), 20, 20); contentDescription = "Tocar ${o.title}"; tap { o.open() } })
    private fun wide(v: View, t: Int = 10, b: Int = 0) = TItem.Block(android.widget.FrameLayout(c).apply { put(v, MATCH, WRAP, l = 18, t = t, r = 18, b = b) })
    private fun note(t: String) = TItem.Block(c.tText(t, 12.5f, 600, T.MUT, lineHeight = 1.5f).apply { padDp(22, 12, 22, 0) })
    /** the switch, or the simple fact that the phone has no internet */
    private fun state(): TItem = if (VOff.on) wide(c.vOffSwitch()) else wide(c.row { background = shape(T.V1, dp(22).toFloat()); padDp(16, 13, 16, 13); put(c.tIcon("ban", 23f, T.MUT, 1.9f), 23, 23, r = 13)
        put(c.col { put(c.tText("Você está sem internet", 15.5f, 900, lines = 1), MATCH); put(c.tText("Quando ela voltar, esta tela volta sozinha", 12.5f, 600, T.MUT, lineHeight = 1.4f), MATCH, t = 2) }, weight = 1f) })

    fun home(): List<TItem> {
        if (all == null) load()
        val l = all.orEmpty(); val out = mutableListOf(state())
        if (l.isNotEmpty()) { out += TItem.Block(c.vH("Dá pra tocar agora", top = 24)); l.mapTo(out) { row(it) } }
        else if (all != null) out += wide(c.vEmpty("dlSimple", "Nada baixado ainda", "O que você baixar aparece aqui, pronto pra tocar sem internet."), 24)
        if (VOff.on) out += note("As recomendações voltam quando você desligar o modo sem internet.")
        return out
    }
    fun search(q: String): List<TItem> {
        if (all == null) load()
        fun plain(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val w = plain(q.trim()).split(" ").filter { it.isNotEmpty() }; val l = if (w.isEmpty()) emptyList() else all.orEmpty().filter { o -> val t = plain(o.title + " " + o.meta); w.all { it in t } }
        if (l.isNotEmpty()) return listOf<TItem>(TItem.Block(c.vH("Nos seus downloads", top = 22))) + l.map { row(it) }
        return listOf(wide(c.col { gravity = Gravity.CENTER_HORIZONTAL; background = shape(T.V1, dp(24).toFloat()); padDp(22, 26, 22, 22)
            put(c.tIcon("ban", 34f, T.ACC, 1.9f), 34, 34, b = 12)
            put(c.tText(if (w.isNotEmpty()) "Nada baixado com \"${q.trim()}\"" else if (VOff.on) "A busca na internet está desligada" else "Você está sem internet", 18f, 900).apply { gravity = Gravity.CENTER })
            put(c.tText((if (VOff.on) "O modo sem internet está ligado. " else "") + "Aqui você procura só no que já baixou.", 14f, 600, T.MUT, lineHeight = 1.5f).apply { gravity = Gravity.CENTER }, t = 7)
            if (VOff.on) put(MSheets.white(c, "Desligar o modo sem internet") { VOff.set(c, false) }, MATCH, 52, t = 18) }, 26))
    }
}
