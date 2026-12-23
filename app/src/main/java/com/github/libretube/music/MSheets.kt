package com.github.libretube.music

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.github.libretube.ui.tubio.*

/** LUMEN: the sheets of Música (options of a song, playlists of this phone, sleep timer, settings) */
object MSheets {
    fun share(c: Context, text: String, url: String) = runCatching {
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$text\n$url"), "Compartilhar"))
    }

    fun group(sheet: TSheet) = sheet.context.col { background = shape(T.PANEL, dp(24).toFloat(), dp(1), T.LINE); padDp(0, 6, 0, 6) }.also { sheet.body.put(it, MATCH, l = 20, t = 4, r = 20, b = 8) }
    fun LinearLayout.item(icon: String, title: String, sub: String = "", on: Boolean = false, act: () -> Unit) {
        put(context.row {
            padDp(18, 10, 16, 10); minimumHeight = dp(58)
            put(context.tIcon(icon, 22f), 22, 22, r = 16)
            put(context.col { put(context.tText(title, 16f, 700, lines = 1), MATCH); if (sub.isNotEmpty()) put(context.tText(sub, 13f, 500, T.MUT, 2), MATCH, t = 3) }, weight = 1f)
            if (on) put(context.tIcon("check", 20f, 0xFFFF5A52.toInt(), 2.2f), 20, 20, l = 10)
            contentDescription = title; tap { act() }
        }, MATCH)
    }
    fun LinearLayout.setting(title: String, sub: String, value: String? = null, on: Boolean? = null, act: () -> Unit) {
        put(context.row {
            padDp(18, 14, 18, 14)
            put(context.col { put(context.tText(title, 16f, 700), MATCH); put(context.tText(sub, 13f, 500, T.MUT, lineHeight = 1.45f), MATCH, t = 3) }, weight = 1f)
            if (value != null) { put(context.tText(value, 14f, 700, T.MUT, 1), l = 12); put(context.tIcon("chev", 17f, T.MUT, 2f), 17, 17, l = 3) }
            if (on != null) put(TToggle(context).apply { set(on, false) }, l = 14)
            contentDescription = title; tap { act() }
        }, MATCH)
    }

    /** ⋯ of the player and long press on any song; [list] = the playlist of this phone it was opened from */
    fun song(c: Context, s: Song, list: MList? = null, player: Boolean = false) {
        val sheet = TSheet(c)
        sheet.body.put(c.row {
            padDp(22, 2, 22, 16)
            put(MCover(c, 16f).apply { set(MLib.cover(s)) }, 72, 72, r = 14)
            put(c.col { put(c.tText(s.title, 17f, 800, lines = 2, lineHeight = 1.25f), MATCH); put(c.tText(listOfNotNull(s.artist, s.album).joinToString(" · "), 13f, 500, T.MUT, 2), MATCH, t = 4) }, weight = 1f)
        }, MATCH)
        val g = group(sheet)
        fun row(icon: String, t: String, sub: String = "", on: Boolean = false, act: () -> Unit) = g.item(icon, t, sub, on) { sheet.dismiss(); act() }
        if (!player) {
            val q = Mus.inQueue(s.id)
            row("queue", if (q) "Tirar da fila" else "Adicionar à fila", "Toca depois da música atual", q) { Mus.addToQueue(s) }
            row(if (MLib.liked(s.id)) "heartFull" else "heart", if (MLib.liked(s.id)) "Tirar das curtidas" else "Curtir", "Só neste celular", MLib.liked(s.id)) { MLib.toggleLike(c, s) }
        }
        val dl = s.id in MLib.downloads
        row("download", if (MLib.downloaded(s.id)) "Baixada neste celular" else if (dl) "Baixando" else "Baixar neste celular", if (dl) "Toque pra remover o download" else "Som, capa e letra, pra ouvir sem internet", dl) { MLib.toggleDownload(c, s) }
        row("playlist", "Adicionar à playlist", "Playlists deste celular", MLib.saved.lists.any { l -> l.songs.any { it.id == s.id } }) { pick(c, s) }
        if (list != null) row("close", "Tirar desta playlist", list.name) { MLib.toggleIn(list.id, s) }
        if (player) row("moon", "Sleep timer", Mus.sleepLabel(), Mus.sleepAt != 0L) { sleep(c) }
        row("share", "Compartilhar", "Mandar essa música pra alguém") { share(c, "${s.title} · ${s.artist}", "https://music.youtube.com/watch?v=${s.id}") }
        if (s.artistId != null) row("person", "Ir pro artista", s.artist) { MHost.of(c)?.open(MCard(s.artistId, "artist", s.artist.substringBefore(","))) }
        if (s.albumId != null) row("disc", "Ir pro álbum", s.album.orEmpty()) { MHost.of(c)?.open(MCard(s.albumId, "album", s.album.orEmpty(), "Álbum · ${s.artist}", s.art)) }
        sheet.show()
    }

    fun pick(c: Context, s: Song) {
        val sheet = TSheet(c); sheet.title("Adicionar à playlist")
        val g = group(sheet)
        g.item("plus", "Nova playlist", "Fica só neste celular") { sheet.dismiss(); name(c, "Nova playlist", "") { n -> MLib.createList(n, s); c.tToast("Salva em $n") } }
        MLib.saved.lists.forEach { l ->
            val on = l.songs.any { it.id == s.id }
            g.item("playlists", l.name, count(l.songs.size), on) { sheet.dismiss(); val added = MLib.toggleIn(l.id, s); c.tToast(if (added) "Salva em ${l.name}" else "Saiu de ${l.name}") }
        }
        sheet.show()
    }
    fun count(n: Int) = if (n == 1) "1 música" else "$n músicas"

    fun name(c: Context, title: String, now: String, done: (String) -> Unit) {
        val sheet = TSheet(c); sheet.title(title)
        val f = MField(c, "Nome da playlist") {}
        (f.getChildAt(0) as android.widget.ImageView).setTIcon("edit", 20f, T.MUT)
        f.input.setText(now); f.input.setSelection(now.length); f.input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        fun ok() { val n = f.input.text?.toString().orEmpty().trim(); if (n.isEmpty()) { c.tToast("Escreve um nome"); return }; f.hideKeys(); sheet.dismiss(); done(n) }
        f.input.setOnEditorActionListener { _, _, _ -> ok(); true }
        sheet.body.put(f, MATCH, 58, l = 20, t = 4, r = 20)
        sheet.body.put(white(c, "Salvar") { ok() }, MATCH, 56, l = 20, t = 14, r = 20)
        sheet.show(); f.postDelayed({ f.showKeys() }, 350)
    }
    fun white(c: Context, t: String, act: () -> Unit) = c.tText(t, 16f, 900, 0xFF000000.toInt(), 1).apply { gravity = Gravity.CENTER; background = shape(0xFFFFFFFF.toInt(), c.dp(99).toFloat()); tap { act() } }

    fun ask(c: Context, title: String, text: String, yes: String, act: () -> Unit) {
        val sheet = TSheet(c); sheet.title(title)
        sheet.body.put(c.tText(text, 15f, 500, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22)
        sheet.body.put(white(c, yes) { sheet.dismiss(); act() }, MATCH, 56, l = 20, t = 18, r = 20); sheet.show()
    }

    fun sleep(c: Context) {
        val sheet = TSheet(c); sheet.title("Sleep timer")
        val g = group(sheet)
        if (Mus.sleepAt != 0L) g.item("close", "Desligar", Mus.sleepLabel()) { sheet.dismiss(); Mus.sleep(0) }
        listOf(5, 15, 30, 45, 60).forEach { m -> g.item("moon", "$m minutos") { sheet.dismiss(); Mus.sleep(m) } }
        g.item("music", "Fim da música", "Para quando essa acabar", Mus.sleepAt < 0) { sheet.dismiss(); Mus.sleep(-1) }
        sheet.show()
    }

    fun options(c: Context, title: String, rows: List<Triple<String, Pair<String, String>, () -> Unit>>) {
        val sheet = TSheet(c); sheet.title(title); val g = group(sheet)
        rows.forEach { (i, t, act) -> g.item(i, t.first, t.second) { sheet.dismiss(); act() } }
        sheet.show()
    }

    /** the same rows at the end of Biblioteca and in Ajustes */
    fun settings(box: LinearLayout) {
        val c = box.context
        fun again() { box.removeAllViews(); settings(box) }
        fun cycle(v: Int) = (v + 1) % (MLib.topQuality + 1)
        box.setting("Qualidade no Wi-Fi", "Pra tocar e baixar em casa", MLib.qualityNames[MLib.qualityWifi]) { MLib.qualityWifi = cycle(MLib.qualityWifi); again(); c.tToast("Vale a partir da próxima música") }
        box.setting("Qualidade nos dados", "Fora do Wi-Fi, economiza internet", MLib.qualityNames[MLib.qualityData]) { MLib.qualityData = cycle(MLib.qualityData); again(); c.tToast("Vale a partir da próxima música") }
        val fades = listOf(0, 3, 6, 9, 12)
        box.setting("Crossfade", "Uma música entra enquanto a outra sai", if (MLib.crossfade == 0) "Desligado" else "${MLib.crossfade} s") { MLib.crossfade = fades[(fades.indexOf(MLib.crossfade) + 1) % fades.size]; again() }
        box.setting("Clipe em loop nos dados", "No Wi-Fi ele já toca atrás do player", on = MLib.loopOnData) { MLib.loopOnData = !MLib.loopOnData; again(); Mus.image.follow() }
        if (MApi.signedIn) box.setting("Gravar no histórico da conta", "O que você ouve aqui pode mudar as recomendações do modo Vídeo", on = MLib.history) { MLib.history = !MLib.history; again() }
        box.setting("Sleep timer", "Para a música sozinho", Mus.sleepLabel()) { sleep(c) }
    }
    fun settingsSheet(c: Context) { val s = TSheet(c); s.title("Ajustes de música"); settings(group(s)); s.show() }
}
