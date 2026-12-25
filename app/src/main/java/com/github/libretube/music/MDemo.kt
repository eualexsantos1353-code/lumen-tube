package com.github.libretube.music

/** LUMEN: example music for the screenshots of the test build; never used in the real app (see TDemo.on) */
object MDemo {
    private fun img(n: Int) = "file:///android_asset/demo/t$n.jpg"
    private fun s(n: Int, t: String, a: String, al: String, sec: Int, art: Int) = Song("demom%06d".format(n), t, a, "UCm$a", al, "MPREdemo$art", sec, img(art))
    val all = listOf(
        s(0, "Rito Riba — sessão acústica", "Rito Riba", "Sessão Acústica", 364, 0), s(1, "Dilruba Dilnasheen", "Play DMF", "Dilruba (single)", 178, 1),
        s(2, "Apni Bhi Zindagi", "Tips Official", "Apni Bhi Zindagi", 222, 5), s(3, "Canção de Natal em família", "Maria Alves", "Natal em Casa", 243, 6),
        s(4, "Guzarish", "Satinder Sartaaj", "Guzarish (single)", 291, 7), s(5, "Casa Tupka Anthem", "Tips Official", "Casa Tupka", 186, 4),
        s(6, "Noite de Festa (Ao Vivo)", "Tips Official", "Ao Vivo em Festa", 252, 10), s(7, "Dai Dai", "Play DMF", "Grandes Sucessos", 167, 2))
    fun songs(q: String) = all.filter { q.lowercase() in (it.title + " " + it.artist + " " + it.album).lowercase() }
    private val albums get() = listOf(0, 3, 7, 1).map { all[it] }.map { MCard(it.albumId!!, "album", it.album!!, "Álbum · ${it.artist}", it.art) }
    private val artists get() = all.distinctBy { it.artist }.map { MCard(it.artistId!!, "artist", it.artist, "Artista", it.art) }
    private val lists get() = listOf("Pagodin" to 6, "TikTok Songs" to 5, "My Reggaeton" to 1, "Pra dirigir" to 10).map { (n, i) -> MCard("VLdemo$i", "playlist", n, "Particular", img(i), own = true) }
    fun search(q: String, cat: String) = MFound(if (cat in listOf("Tudo", "Músicas")) songs(q) else emptyList(), if (cat in listOf("Tudo", "Álbuns")) albums.filter { q.lowercase() in it.toString().lowercase() } else emptyList(),
        if (cat in listOf("Tudo", "Artistas")) artists.filter { q.lowercase() in it.title.lowercase() } else emptyList(), if (cat == "Playlists") lists else emptyList())
    fun account() = if (com.github.libretube.ui.tubio.TDemo.empty) MApi.Account() else MApi.Account(lists, albums.take(2), artists.take(3), all.takeLast(3), "Seus artistas favoritos" to artists, "Reproduzida recentemente" to listOf(4, 2, 5, 6).map { all[it] })
    private fun facts(l: List<Song>) = listOf("disc" to "${l.size} músicas", "clock" to MApi.long(l.sumOf { it.sec }))
    fun album(c: MCard): MPage { val f = all.first { it.albumId == c.id }; val l = all.filter { it.artist == f.artist } + all.filter { it.artist != f.artist }.take(3)
        return MPage(c, l, "Gravado em uma tarde só, com voz e violão. Quatro faixas novas e duas regravações.", facts(l), c.art, f.artist to f.artistId, listOf("Mais álbuns" to albums.filter { it.id != c.id })) }
    fun playlist(c: MCard) = MPage(c, all, "", facts(all), c.art)
    fun artist(n: String): MPage { val f = all.firstOrNull { it.artist == n } ?: all[0]; val l = all.filter { it.artist == f.artist } + all.filter { it.artist != f.artist }.take(3)
        return MPage(MCard(f.artistId!!, "artist", f.artist, "Artista", f.art), l, "Voz e violão, sessões ao vivo e aquele clima de fim de tarde.", listOf("bg" to "1,2 mi de ouvintes mensais", "person" to "7,1 mi de inscritos"), f.art, f.artist to f.artistId,
            listOf("Álbuns" to albums, "Os fãs também podem gostar de…" to artists.filter { it.title != f.artist }), clips = l.take(4).map { it.copy(video = true) }) }
    fun radio(s: Song) = listOf(s) + all.filter { it.id != s.id }
    fun clip(s: Song) = if (s.id == all[4].id) null else Clip(s.id, s.sec)
    fun lyrics(s: Song, sec: Int) = if (s.id == all[5].id) null else (if (s.id == all[1].id) listOf("(example lyrics)", "The night is falling over the city", "And the music comes through the window", "Every note is a little memory", "That we keep and never throw away", "If the chorus comes back again", "Sing with me, there is no hurry") else listOf("(letra de exemplo)", "A noite cai devagar na cidade", "E o som atravessa a janela", "Cada nota conta uma saudade", "Que a gente guarda e revela", "Se o refrão voltar de novo", "Canta junto, sem pressa"))
        .let { l -> Lyrics(l.mapIndexed { i, t -> LyricLine(i * 4000L, t) }, "Fonte: exemplo") }
    fun explore() = MApi.Explore(albums, all.drop(2), all.take(5).map { it.copy(video = true) })
    val recent get() = listOf(0, 1, 3, 7, 2).map { all[it] }
}
