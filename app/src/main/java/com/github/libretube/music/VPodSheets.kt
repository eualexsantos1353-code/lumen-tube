package com.github.libretube.music

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.github.libretube.ui.tubio.*

/** pill with a few choices side by side: the chosen one is white. [now] = -1 for none */
fun Context.vSeg(l: List<String>, now: Int, off: Boolean = false, act: (Int) -> Unit): LinearLayout = row {
    background = shape(T.V2, dp(99).toFloat()); padDp(3, 3, 3, 3)
    l.forEachIndexed { i, t -> put(tText(t, 13f, 800, if (i == now) T.ONT else if (off) T.MUT2 else T.SOFT, 1).apply { gravity = Gravity.CENTER; background = shape(if (i == now) T.ON else 0, dp(99).toFloat()); isSelected = i == now
        contentDescription = t + if (i == now) ", escolhido" else ""; tap { act(i) } }, h = 42, weight = 1f) }
}
/** key inside a sheet */
private fun LinearLayout.key(icon: String, title: String, sub: String, on: Boolean, act: (Boolean) -> Unit) {
    put(View(context).apply { setBackgroundColor(T.LN) }, MATCH, 1, l = 22, r = 22)
    put(context.row { padDp(22, 11, 22, 11); minimumHeight = dp(60); put(context.tIcon(icon, 22f, T.MUT, 1.9f), 22, 22, r = 14)
        put(context.col { put(context.tText(title, 15f, 800, lineHeight = 1.3f), MATCH); put(context.tText(sub, 12.5f, 600, T.MUT, lineHeight = 1.4f), MATCH, t = 2) }, weight = 1f, r = 10)
        val t = TToggle(context).apply { set(on, false) }; put(t); contentDescription = title + if (on) ", ligado" else ", desligado"; tap { t.on = !t.on; act(t.on) } }, MATCH)
}

object VPodSheets {
    val cuts = listOf("Não", "Leve", "Médio", "Forte")
    /** silences and voice; inside the player, also only for this program */
    fun voice(c: Context, done: () -> Unit = {}) {
        val s = TSheet(c); s.title("Voz e silêncio"); val e = Pod.ep
        fun draw() {
            val b = s.body; b.removeAllViews()
            b.put(c.tText("Cortar silêncios", 15.5f, 900), MATCH, l = 22, r = 22)
            b.put(c.tText("Tira as pausas longas. No forte, a conversa pode soar apressada.", 13.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, t = 4, r = 22, b = 12)
            b.put(c.vSeg(cuts, V.cutOf(e?.showId)) { V.cut(it, e?.showId); draw(); done() }, MATCH, l = 20, r = 20, b = 14)
            if (e != null && e.showId.isNotEmpty()) b.key("podcasts", "Só no ${e.showTitle}", "Os outros programas seguem as Configurações", V.cutOnly(e.showId)) { V.cutOnly(e.showId, it); draw(); done() }
            if (android.os.Build.VERSION.SDK_INT >= 28) b.key("eq", "Realçar a voz", "Deixa a fala mais clara. Parte do som de fundo pode subir junto", V.voice) { V.voice = it; done() }
        }
        draw(); s.show()
    }
    fun timer(c: Context, done: () -> Unit = {}) {
        val s = TSheet(c); s.title("Timer de dormir"); val mins = listOf(15, 30, 45, 60)
        fun draw() {
            val b = s.body; b.removeAllViews(); val e = Pod.ep; val at = Pod.sleepAt
            if (e == null) b.put(c.tText("Pra ligar o timer, põe um episódio pra tocar.", 13.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22, b = 12)
            else {
                if (at != 0L) b.put(c.tText(Pod.sleepSay(), 13.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22, b = 12)
                b.put(c.vSeg(mins.map { "$it min" }, if (at > 0) mins.indexOf(Pod.sleepMin) else -1) { Pod.sleep(mins[it]); draw(); done() }, MATCH, l = 20, r = 20, b = 10)
                val chap = Pod.marks.isNotEmpty()
                b.put(c.vSeg(listOf("Fim do capítulo", "Fim do episódio"), if (at == -2L) 0 else if (at == -1L) 1 else -1) { if (it == 0 && !chap) c.tToast("Este episódio não trouxe capítulos") else { Pod.sleep(if (it == 0) -2 else -1); draw(); done() } }, MATCH, l = 20, r = 20, b = 14)
            }
            b.key("speed", "Abaixar o volume aos poucos", "No último minuto, até parar", V.sleepFade) { V.sleepFade = it; done() }
            b.key("swipe", "Sacudir ganha mais 5 minutos", "No último minuto e até 1 minuto depois de parar", V.sleepShake) { V.sleepShake = it; Pod.listen(); done() }
            if (at != 0L) b.put(c.tText("Desligar o timer", 16f, 900, T.TXT, 1).apply { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); tap { Pod.sleep(0); s.dismiss(); c.tToast("Timer desligado"); done() } }, MATCH, 52, l = 20, t = 12, r = 20)
        }
        draw(); s.show()
    }
}
