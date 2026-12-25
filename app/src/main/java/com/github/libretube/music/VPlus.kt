package com.github.libretube.music

import com.github.libretube.ui.tubio.TDemo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.Normalizer

private fun bare(t: String) = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

/** VIBE: a playlist made from what was asked in the user's own words. No robot behind it: it reads the length, what to leave out and searches the rest */
object VAsk {
    class Made(val title: String, val said: String, val songs: List<Song>)
    /** the words of the request itself; what is between the others stays, because it helps the search ("funk pra treinar") */
    private val fill = Regex("""(?<![\p{L}\p{N}])(eu|quero|queria|gostaria|me|fa[zç]a?|fazer|monta|monte|montar|cria|crie|toca|toque|bota|coloca|playlists?|lista|sele[cç][aã]o|m[uú]sicas?|por favor|a[ií]|vibe|ouvir|escutar)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
    private val edge = setOf("uma", "um", "umas", "uns", "a", "o", "as", "os", "com", "de", "do", "da", "dos", "das", "e", "pra", "para", "só", "so", "bem", "por", "que", "tipo")
    /** what was understood, to be shown */
    class Read(val look: String, val count: Int, val minutes: Int, val out: List<String>)
    fun read(t: String): Read {
        var x = " ${t.trim()} "; var count = 0; var min = 0
        Regex("""(\d{1,3}|uma|duas|tr[eê]s|meia)\s*(h|horas?|minutos?|min)\b(\s*e\s*meia)?""", RegexOption.IGNORE_CASE).find(x)?.let { m -> val hour = m.groupValues[2].startsWith("h", true)
            val n = when (m.groupValues[1].lowercase()) { "uma" -> 1; "duas" -> 2; "três", "tres" -> 3; "meia" -> 0; else -> m.groupValues[1].toInt() }
            min = (if (m.groupValues[1].equals("meia", true)) 30 else if (hour) n * 60 else n) + if (m.groupValues[3].isNotEmpty()) 30 else 0; x = x.removeRange(m.range) }
        Regex("""(\d{1,3})\s*(m[uú]sicas?|faixas?|sons)""", RegexOption.IGNORE_CASE).find(x)?.let { count = it.groupValues[1].toInt(); x = x.removeRange(it.range) }
        val out = Regex("""\bsem\s+(.+?)(?=\s+(?:com|e sem|pra|para)\b|[,.;]|\s*$)""", RegexOption.IGNORE_CASE).findAll(x).toList(); val no = out.flatMap { it.groupValues[1].split(Regex("""\s+(?:e|nem|ou)\s+|,""")) }.map { bare(it) }.filter { it.length > 1 }
        out.reversed().forEach { x = x.removeRange(it.range) }
        val look = x.replace(Regex("[,.;!?]"), " ").replace(fill, " ").trim().split(Regex("\\s+")).dropWhile { it.lowercase() in edge }.dropLastWhile { it.lowercase() in edge }.joinToString(" ")
        return Read(look.ifEmpty { x.trim() }, count.coerceIn(0, 100), min.coerceIn(0, 600), no)
    }
    suspend fun make(t: String, turn: Int = 0): Made? = coroutineScope {
        val r = read(t); if (r.look.length < 2) return@coroutineScope null
        if (TDemo.on) return@coroutineScope Made(r.look, "Montada com \"Festa em casa\", do YouTube Music", MDemo.all)
        val direct = async { runCatching { MApi.songs(r.look) }.getOrDefault(emptyList()) }
        val lists = runCatching { MApi.search(r.look, "Playlists").lists }.getOrDefault(emptyList())
        // two playlists that people made about it; asking again takes the next two
        val pick = (0..1).mapNotNull { lists.getOrNull((turn * 2 + it) % maxOf(1, lists.size)) }.distinctBy { it.id }
        val from = pick.map { c -> async { c to runCatching { MApi.playlist(c, 1).songs }.getOrDefault(emptyList()) } }.map { it.await() }.filter { it.second.isNotEmpty() }
        val own = direct.await(); val want = bare(r.look)
        // the name of somebody was asked: only his songs
        val who = own.map { bare(it.artist.substringBefore(",")) }.groupingBy { it }.eachCount().entries.firstOrNull { it.key.length > 2 && it.key == want }?.key
        val pool = (if (who != null) own.filter { who in bare(it.artist) } + from.flatMap { it.second }.filter { who in bare(it.artist) } else from.flatMap { it.second } + own.take(if (from.isEmpty()) 30 else 6))
            .distinctBy { it.id }.distinctBy { bare(it.title.substringBefore("(")) + bare(it.artist.substringBefore(",")) }.filter { s -> !VMix.resting(s.id) && r.out.none { it in bare(s.artist + " " + s.title) } }
        if (pool.isEmpty()) return@coroutineScope null
        val mixed = VMix.shuffle(pool); val l = when { r.minutes > 0 -> { var sec = 0; mixed.takeWhile { val go = sec < r.minutes * 60; sec += if (it.sec > 0) it.sec else 200; go } }; r.count > 0 -> mixed.take(r.count); else -> mixed.take(40) }
        val said = (if (who == null && from.isNotEmpty()) "Montada com " + from.joinToString(" e ") { "\"${it.first.title}\"" } + ", do YouTube Music" else "Montada com a busca do YouTube Music") + if (r.out.isEmpty()) "" else ", sem ${r.out.joinToString(", ")}"
        Made(r.look.replaceFirstChar { it.uppercase() }, said, l)
    }
}

/** VIBE: a playlist brought from Spotify by its link (what the public page shows, without any login) or by a list of names */
object VSpot {
    class Line(val title: String, val artist: String)
    class Brought(val name: String, val lines: List<Line>, val art: String?)
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build() }
    private val link = Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]{16,30})""")
    /** the short links of the share button lead to the long one */
    private val brief = Regex("""https?://spotify\.(?:link|app\.link)/\S+""")
    fun isLink(t: String) = link.containsMatchIn(t) || brief.containsMatchIn(t)
    suspend fun open(t: String): Brought = withContext(Dispatchers.IO) {
        if (TDemo.on) return@withContext Brought("Resenha", MDemo.all.map { Line(it.title, it.artist) } + Line("Uma que não existe", "Ninguém"), null)
        fun get(u: String) = http.newCall(Request.Builder().url(u).header("Accept-Language", "pt-BR,pt").build()).execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); it.request.url.toString() to it.body.string() }
        val m = link.find(t) ?: brief.find(t)?.let { b -> val (u, page) = get(b.value); link.find(u) ?: link.find(page) } ?: error("link")
        val page = get("https://open.spotify.com/embed/${m.groupValues[1]}/${m.groupValues[2]}").second
        val raw = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(page)?.groupValues?.get(1) ?: error("página")
        val e = find(JSONObject(raw)) ?: error("lista"); val a = e.getJSONArray("trackList")
        val art = e.optJSONObject("coverArt")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url")?.ifEmpty { null }
        Brought(e.optString("name").ifEmpty { e.optString("title") }.ifEmpty { "Do Spotify" }, (0 until a.length()).map { i -> a.getJSONObject(i).let { Line(it.optString("title"), it.optString("subtitle").replace('\u00a0', ' ')) } }.filter { it.title.isNotBlank() }, art)
    }
    /** the object that holds the list, wherever they put it */
    private fun find(o: JSONObject): JSONObject? { if (o.optJSONArray("trackList") != null) return o; for (k in o.keys()) o.optJSONObject(k)?.let { x -> find(x)?.let { return it } }; return null }

    /** one song per line: "Artista - Música", "Música - Artista", or the file of Exportify */
    fun read(t: String): List<Line> {
        val rows = t.lines().map { it.trim() }.filter { it.isNotEmpty() }; if (rows.isEmpty()) return emptyList()
        val h = cells(rows[0]).map { bare(it) }; val x = h.indexOfFirst { it == "track name" || it == "nome da musica" || it == "nome da faixa" }; val y = h.indexOfFirst { it.startsWith("artist name") || it.startsWith("nome do artista") || it.startsWith("nome s do s artista") }
        if (x >= 0 && y >= 0) return rows.drop(1).mapNotNull { r -> val c = cells(r); if (c.size > maxOf(x, y) && c[x].isNotBlank()) Line(c[x], c[y].replace(";", ", ")) else null }.take(1000)
        return rows.map { it.trimStart('-', '*', '•', ' ').replace(Regex("""^\d{1,4}[.)]\s+"""), "") }.filter { it.length in 2..200 }.map { l -> val p = l.split(Regex("""\s+[-–—]\s+"""), 2); if (p.size == 2) Line(p[1], p[0]) else Line(l, "") }.take(1000)
    }
    private fun cells(r: String): List<String> { val out = ArrayList<String>(); val b = StringBuilder(); var q = false; var i = 0
        while (i < r.length) { val c = r[i]; if (c == '"') { if (q && r.getOrNull(i + 1) == '"') { b.append('"'); i++ } else q = !q } else if (c == ',' && !q) { out += b.toString(); b.setLength(0) } else b.append(c); i++ }
        out += b.toString(); return out }

    private fun name(t: String) = bare(t.substringBefore("(").substringBefore("[").substringBefore(" - ")).ifEmpty { bare(t) }
    private fun same(a: String, b: String) = a.isNotEmpty() && b.isNotEmpty() && (a == b || a.length > 3 && " $a " in " $b " || b.length > 3 && " $b " in " $a ")
    /** the same song in YouTube Music; null = nothing that surely is it */
    suspend fun match(l: Line): Song? {
        val r = try { MApi.songs("${l.title} ${l.artist}".trim()) } catch (e: CancellationException) { throw e } catch (e: Exception) { kotlinx.coroutines.delay(1500); MApi.songs("${l.title} ${l.artist}".trim()) }
        val t = name(l.title); val by = l.artist.split(",", "&", ";").map { bare(it) }.filter { it.length > 1 }
        fun fits(s: Song, n: String, w: List<String>) = same(name(s.title), n) && (w.isEmpty() || w.any { x -> x in bare(s.artist) })
        // a remix or a live one only when it was the one asked for
        fun odd(s: Song) = listOf("remix", "ao vivo", "live", "karaoke", "cover", "sped up", "slowed").count { it in bare(s.title) != it in bare(l.title) }
        return r.filter { fits(it, t, by) }.minByOrNull { odd(it) * 10 + r.indexOf(it) }
            ?: if (l.artist.isEmpty()) null else r.firstOrNull { fits(it, name(l.artist), listOf(bare(l.title))) }
    }
}
