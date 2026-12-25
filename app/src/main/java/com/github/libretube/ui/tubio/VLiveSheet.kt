package com.github.libretube.ui.tubio

import android.content.Context
import com.github.libretube.music.MSheets
import com.github.libretube.player.VLive

/** VIBE: going back in a live and choosing its picture */
object VLiveSheet {
    fun back(c: Context) {
        val s = TSheet(c); s.title("Voltar no ao vivo"); val r = VLive.reach(); val now = VLive.late()
        s.body.put(c.tText(if (r < 15_000) "Esse ao vivo não deixa voltar." else (if (now < 5_000) "Você está no ao vivo." else "Você está ${VLive.say(now)} atrás.") + " Dá pra voltar até ${VLive.say(r)}.", 14f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22, b = 12)
        val g = MSheets.group(s)
        with(MSheets) {
            if (now >= 5_000) g.item("live", "Ir pro ao vivo", "O que está passando agora") { s.dismiss(); VLive.go(0, c) }
            listOf(30, 60, 300, 600, 1800, 3600).filter { now + it * 1000L <= r + 5_000 }.forEach { n -> g.item("history", "Voltar " + VLive.say(n * 1000L)) { s.dismiss(); VLive.go(now + n * 1000L, c) } }
            if (r > 60_000) g.item("restart", "Desde o começo", if (r > 3 * 3600_000L) "O mais antigo que o canal guardou" else "") { s.dismiss(); VLive.go(r, c) }
        }
        s.show()
    }
    fun quality(c: Context) {
        val s = TSheet(c); s.title("Qualidade do ao vivo"); val g = MSheets.group(s)
        with(MSheets) { g.item("screen", "Automática", "Abaixa sozinha se a internet ficar fraca", VLive.lines == 0) { s.dismiss(); VLive.quality(0) }
            VLive.heights.filter { it <= 1080 }.forEach { h -> g.item("screen", "Até ${h}p", "", VLive.lines == h) { s.dismiss(); VLive.quality(h) } } }
        s.body.put(c.tText("Vale só pra esse ao vivo. Trocar leva uns segundos.", 12.5f, 600, T.MUT), MATCH, l = 24, t = 6, r = 24); s.show()
    }
}
