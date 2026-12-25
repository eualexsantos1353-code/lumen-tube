package com.github.libretube.music

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TState
import com.github.libretube.ui.tubio.tToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/** a program; [id] is Apple's number, or "VL…" when it comes from the YouTube account ([own]) */
@Serializable data class Show(val id: String, val title: String, val author: String = "", val art: String? = null, val feed: String? = null, val genre: String = "", val own: Boolean = false, val notify: Boolean = true, val auto: Boolean = false)
@Serializable data class Mark(val sec: Int, val title: String)
@Serializable data class Episode(
    val id: String, val showId: String, val showTitle: String, val title: String, val url: String, val date: Long = 0, val sec: Int = 0, val art: String? = null,
    val desc: String = "", val chapUrl: String? = null, val marks: List<Mark> = emptyList(), /** the sound is a video of YouTube */ val yt: Boolean = false, val showArt: String? = null, val links: List<PLink> = emptyList()
)
class PPage(val show: Show, val desc: String, val eps: List<Episode>)

/** the open catalog of Apple Podcasts (no key, no login) and the RSS of each program */
object PApi {
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).callTimeout(40, java.util.concurrent.TimeUnit.SECONDS).build() }
    private const val UA = "Vibe/1.0 (Android; podcast)"
    /** the categories of the prototype -> Apple's genre numbers */
    val cats = listOf("Comédia" to 1303, "Esportes" to 1545, "Notícias" to 1489, "Tecnologia" to 1318, "Crime real" to 1488, "Negócios" to 1321, "Saúde" to 1512, "História" to 1487)

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}"); r.body?.string().orEmpty() }
    }
    private fun enc(t: String) = java.net.URLEncoder.encode(t, "UTF-8")
    private fun list(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
    private fun big(o: JSONObject) = o.str("artworkUrl600").ifEmpty { o.str("artworkUrl160").ifEmpty { o.str("artworkUrl100") } }.ifEmpty { null }

    private fun show(o: JSONObject): Show? = o.str("collectionId").ifEmpty { null }?.let {
        Show(it, o.str("collectionName").ifEmpty { o.str("trackName") }, o.str("artistName"), big(o), o.str("feedUrl").ifEmpty { null }, o.str("primaryGenreName")) }?.takeIf { it.title.isNotEmpty() }
    private fun episode(o: JSONObject): Episode? {
        val url = o.str("episodeUrl").ifEmpty { return null }
        return Episode(o.str("episodeGuid").ifEmpty { url }, o.str("collectionId"), o.str("collectionName"), o.str("trackName"), url, iso(o.str("releaseDate")), (o.optLong("trackTimeMillis") / 1000).toInt(), big(o), o.str("description"))
    }
    private fun iso(t: String) = runCatching { java.time.Instant.parse(t).toEpochMilli() }.getOrDefault(0L)

    suspend fun search(q: String): List<Show> = if (TDemo.on) PDemo.shows.filter { q.lowercase() in it.title.lowercase() } else
        list(JSONObject(get("https://itunes.apple.com/search?media=podcast&entity=podcast&country=BR&limit=25&term=${enc(q)}")).optJSONArray("results")).mapNotNull { show(it) }
    suspend fun searchEpisodes(q: String): List<Episode> = if (TDemo.on) PDemo.all.filter { q.lowercase() in it.title.lowercase() } else
        list(JSONObject(get("https://itunes.apple.com/search?media=podcast&entity=podcastEpisode&country=BR&limit=25&term=${enc(q)}")).optJSONArray("results")).mapNotNull { episode(it) }

    private val kept = HashMap<String, Pair<Long, Any>>()
    @Suppress("UNCHECKED_CAST")
    private suspend fun <R : Any> keep(k: String, min: Int, f: suspend () -> R): R {
        kept[k]?.let { (t, v) -> if (SystemClock.elapsedRealtime() - t < min * 60_000L) return v as R }
        return f().also { kept[k] = SystemClock.elapsedRealtime() to it }
    }

    /** Apple's chart for Brazil, whole or of one category */
    suspend fun top(genre: Int? = null, n: Int = 24): List<Show> = if (TDemo.on) PDemo.shows else keep("top$genre", 180) {
        // the chart in its two addresses and, if both fail, a plain search: one of them closing doesn't empty the screen
        val l = runCatching { chart(genre, n) }.getOrDefault(emptyList()).ifEmpty { if (genre == null) runCatching { chart2(n) }.getOrDefault(emptyList()) else emptyList() }
            .ifEmpty { search(if (genre == null) "podcast brasil" else cats.first { it.second == genre }.first) }
        if (l.isEmpty()) error("sem parada")
        l
    }
    suspend fun show(id: String): Show? = byIds(listOf(id)).firstOrNull()
    private suspend fun byIds(ids: List<String>): List<Show> {
        if (ids.isEmpty()) return emptyList()
        val by = list(JSONObject(get("https://itunes.apple.com/lookup?country=BR&id=${ids.joinToString(",")}")).optJSONArray("results")).mapNotNull { show(it) }.associateBy { it.id }
        return ids.mapNotNull { by[it] }
    }
    private suspend fun chart2(n: Int) = byIds(list(JSONObject(get("https://rss.marketingtools.apple.com/api/v2/br/podcasts/top/${if (n <= 10) 10 else 25}/podcasts.json")).optJSONObject("feed")?.optJSONArray("results")).map { it.optString("id") }.filter { it.isNotEmpty() })
    private suspend fun chart(genre: Int?, n: Int): List<Show> {
        val r = JSONObject(get("https://itunes.apple.com/br/rss/toppodcasts/limit=$n${if (genre != null) "/genre=$genre" else ""}/json")).optJSONObject("feed")
        val ids = (r?.opt("entry").let { if (it is JSONArray) list(it) else listOfNotNull(it as? JSONObject) }).mapNotNull { it.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id")?.ifEmpty { null } }
        return byIds(ids)
    }
    /** the newest episode of each program of the chart */
    suspend fun trending(genre: Int? = null, n: Int = 8): List<Episode> = if (TDemo.on) PDemo.all.take(6) else keep("ep$genre", 60) { latest(top(genre).take(n)) }
    suspend fun latest(l: List<Show>): List<Episode> = coroutineScope { l.map { s -> async { runCatching { page(s).eps.firstOrNull() }.getOrNull() } }.awaitAll().filterNotNull() }

    private val pages = HashMap<String, Pair<Long, PPage>>()
    suspend fun page(s: Show, force: Boolean = false): PPage {
        if (TDemo.on) return PDemo.page(s)
        if (!force) pages[s.id]?.let { (t, p) -> if (SystemClock.elapsedRealtime() - t < 20 * 60_000L) return p }
        val p = if (s.own) PPage(s, "", TubioAccount.playlistVideos(s.id).mapNotNull { i ->
            val id = i.url?.toID()?.takeIf { it.length == 11 } ?: return@mapNotNull null
            Episode(id, s.id, s.title, i.title.orEmpty(), id, i.uploaded.coerceAtLeast(0), (i.duration ?: 0).toInt().coerceAtLeast(0), i.thumbnail ?: s.art, yt = true, showArt = s.art) })
        else {
            val feed = s.feed ?: list(JSONObject(get("https://itunes.apple.com/lookup?country=BR&id=${s.id}")).optJSONArray("results")).firstNotNullOfOrNull { show(it) }?.feed ?: error("sem feed")
            rss(s.copy(feed = feed), feed)
        }
        pages[s.id] = SystemClock.elapsedRealtime() to p
        while (pages.size > 40) pages.remove(pages.keys.first())
        return p
    }

    /** every episode of a programme, oldest first; without the texts, which would be too much */
    suspend fun whole(s: Show): List<Episode> {
        if (TDemo.on) return PDemo.page(s).eps.reversed()
        if (s.own) return page(s).eps.reversed()
        val feed = s.feed ?: show(s.id)?.feed ?: error("sem feed")
        return rss(s.copy(feed = feed), feed, 4000).eps.reversed()
    }

    /** only the beginning of a feed: who it is, without reading hundreds of episodes */
    suspend fun face(url: String): Show = withContext(Dispatchers.IO) {
        if (TDemo.on) { if ("fora" in url) error("HTTP 404"); val s = PDemo.shows.getOrNull(url.hashCode().mod(4))!!; return@withContext s.copy(id = "rss:" + url.hashCode(), feed = url) }
        fun ask(u: String) = http.newCall(Request.Builder().url(u).header("User-Agent", UA).build()).execute()
        val u = url.trim().replace(" ", "%20")
        (runCatching { ask(u) }.getOrElse { if (u.startsWith("http://", true)) ask("https://" + u.substring(7)) else throw it }).use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val x = android.util.Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(r.body!!.byteStream(), null) }
            runCatching { x.setProperty("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
            var t = ""; var a = ""; var img: String? = null; var feed = false
            while (true) { val e = x.next(); if (e == XmlPullParser.END_DOCUMENT) break; if (e != XmlPullParser.START_TAG) continue
                when (x.name) { "item" -> break; "rss", "channel" -> feed = true
                    "title" -> { val v = runCatching { x.nextText() }.getOrDefault("").trim(); if (t.isEmpty()) t = v }
                    "itunes:author" -> { val v = runCatching { x.nextText() }.getOrDefault("").trim(); if (a.isEmpty()) a = v }
                    "itunes:image" -> img = x.getAttributeValue(null, "href") ?: img
                    "url" -> { val v = runCatching { x.nextText() }.getOrDefault("").trim(); if (img == null && v.startsWith("http")) img = v } } }
            if (!feed || t.isEmpty()) error("não é um podcast")
            Show("rss:" + java.math.BigInteger(1, java.security.MessageDigest.getInstance("MD5").digest(VOpml.key(url).toByteArray())).toString(16), t, a, img, u)
        }
    }

    private val dates = listOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, dd MMM yyyy HH:mm Z", "dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy")
    private fun date(t: String): Long { for (f in dates) runCatching { return SimpleDateFormat(f, Locale.US).parse(t.trim())!!.time }; return iso(t.trim()) }
    fun secs(t: String): Int { val p = t.trim().substringBefore('.').split(":"); return p.fold(0) { a, x -> a * 60 + (x.trim().toIntOrNull() ?: return 0) } }
    private fun plain(t: String) = androidx.core.text.HtmlCompat.fromHtml(t, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()

    private suspend fun rss(s: Show, url: String, max: Int = 400): PPage = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val x = android.util.Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(r.body!!.byteStream(), null) }
            runCatching { x.setProperty("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
            var desc = ""; var author = s.author; var img: String? = null; val eps = mutableListOf<Episode>()
            var item = false; var title = ""; var link = ""; var pub = ""; var dur = ""; var guid = ""; var text = ""; var art: String? = null; var chap: String? = null; var marks = mutableListOf<Mark>()
            fun read() = runCatching { x.nextText() }.getOrDefault("")
            while (true) {
                // a broken feed keeps what was read up to there
                val e = try { x.next() } catch (e: Exception) { if (eps.isEmpty()) throw e else XmlPullParser.END_DOCUMENT }
                if (e == XmlPullParser.END_DOCUMENT || eps.size >= max) break
                if (e == XmlPullParser.START_TAG) when (x.name) {
                    "item" -> { item = true; title = ""; link = ""; pub = ""; dur = ""; guid = ""; text = ""; art = null; chap = null; marks = mutableListOf() }
                    "title" -> if (item && title.isEmpty()) title = read().trim()
                    "description", "itunes:summary", "content:encoded" -> { val t = read(); if (item) { if (t.length > text.length) text = t } else if (desc.isEmpty()) desc = t }
                    "itunes:author" -> { val t = read(); if (!item && t.isNotBlank()) author = t.trim() }
                    "itunes:image" -> { val h = x.getAttributeValue(null, "href"); if (item) art = h else img = h }
                    "enclosure" -> if (item && link.isEmpty()) link = x.getAttributeValue(null, "url").orEmpty().trim()
                    "pubDate" -> { val t = read(); if (item) pub = t }
                    "itunes:duration" -> if (item) dur = read()
                    "guid" -> if (item) guid = read().trim()
                    "podcast:chapters" -> if (item) chap = x.getAttributeValue(null, "url")
                    "psc:chapter" -> if (item) marks += Mark(secs(x.getAttributeValue(null, "start").orEmpty()), x.getAttributeValue(null, "title").orEmpty())
                } else if (e == XmlPullParser.END_TAG && x.name == "item") {
                    item = false
                    if (link.isNotEmpty() && max > 400) eps += Episode(guid.ifEmpty { link }, s.id, s.title, title.ifEmpty { "Episódio" }, link, date(pub), secs(dur), art ?: img ?: s.art, showArt = s.art ?: img)
                    else if (link.isNotEmpty()) { val d = plain(text.take(12_000))
                        eps += Episode(guid.ifEmpty { link }, s.id, s.title, title.ifEmpty { "Episódio" }, link, date(pub), secs(dur), art ?: img ?: s.art, d.take(3000), chap, marks.ifEmpty { fromText(d) }, showArt = s.art ?: img, links = VLinks.read(text.take(20_000))) }
                }
            }
            PPage(s.copy(author = author, art = s.art ?: img), plain(desc), eps.sortedByDescending { it.date })
        }
    }

    /** "12:30 Tema" lines that many programs write in the text of the episode */
    private fun fromText(t: String): List<Mark> = Regex("""(?m)^\W{0,3}((?:\d{1,2}:)?\d{1,2}:\d{2})\)?\s*[-–—:|]?\s*(\S.{1,90})$""").findAll(t).map { Mark(secs(it.groupValues[1]), it.groupValues[2].trim()) }
        .toList().takeIf { l -> l.size >= 3 && l.zipWithNext().all { (a, b) -> b.sec > a.sec } }.orEmpty()

    suspend fun marks(e: Episode): List<Mark> {
        if (e.marks.isNotEmpty()) return e.marks
        val u = e.chapUrl ?: return emptyList()
        return list(JSONObject(get(u)).optJSONArray("chapters")).filter { it.optBoolean("toc", true) }.map { Mark(it.optDouble("startTime", 0.0).toInt(), it.str("title")) }.filter { it.title.isNotEmpty() }
    }

    @Volatile var own: List<Show> = emptyList(); private set
    private var ownAt = 0L
    /** podcasts saved in the YouTube account: only read, shown with the seal */
    suspend fun account(force: Boolean = false): List<Show> {
        if (TDemo.on) return PDemo.shows.take(1).map { it.copy(own = true) }.also { own = it }
        if (!TubioAccount.isLoggedIn) return emptyList<Show>().also { own = it }
        if (!force && System.currentTimeMillis() - ownAt < 15 * 60_000L) return own
        runCatching { TubioAccount.musicLibrary(0, setOf("Podcasts")) }.onSuccess { m -> ownAt = System.currentTimeMillis()
            own = m["Podcasts"].orEmpty().filter { it.kind == "podcast" || it.kind == "playlist" }.map { Show(it.id, it.title, it.lines.firstOrNull().orEmpty(), it.thumb, own = true) } }
        return own
    }
}

@Serializable data class PHeard(val ep: Episode, val ms: Long, val at: Long, val done: Boolean = false)
@Serializable data class PDown(val ep: Episode, /** the phone's download manager, only in what was asked before 1.0.38 */ val dm: Long = -1, val ok: Boolean = false, val err: String? = null)
@Serializable data class News(val id: String, val who: String, val kind: String, val title: String, val at: Long, val art: String? = null, val card: MCard? = null, val ep: Episode? = null)

/** follows (in the backup), points of each episode, queue, history and downloads: all on this phone */
object PLib {
    private val json = Json { ignoreUnknownKeys = true }
    private val local by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_podcast", Context.MODE_PRIVATE) }
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)
    fun touch() = bump()
    private inline fun <reified T> read(k: String, d: T): T = runCatching { json.decodeFromString<T>(local.getString(k, "").orEmpty()) }.getOrDefault(d)
    private inline fun <reified T> write(k: String, v: T) { local.edit().putString(k, json.encodeToString(v)).apply(); bump() }

    private const val KEY = "vibe_podcast_follows"
    val follows: List<Show> get() = runCatching { json.decodeFromString<List<Show>>(PreferenceHelper.getString(KEY, "[]")) }.getOrDefault(emptyList())
    private fun save(l: List<Show>) { PreferenceHelper.putString(KEY, json.encodeToString(l)); bump() }
    fun follow(id: String) = follows.firstOrNull { it.id == id }
    fun toggleFollow(c: Context, s: Show) {
        val on = follow(s.id) == null
        save(if (on) listOf(s.copy(notify = true, auto = V.autoPod)) + follows else follows.filter { it.id != s.id })
        c.tToast(if (on) "Seguindo ${s.title} neste celular" else "Você deixou de seguir ${s.title}")
        if (on) VNews.schedule(c, first = "p" + s.id)
    }
    /** programs brought from another app. They come in quietly: what is already out isn't news */
    fun followAll(c: Context, l: List<Show>) { val has = follows.map { it.id }.toSet(); val n = l.filter { it.id !in has }; save(n.map { it.copy(notify = true, auto = V.autoPod) } + follows); n.forEach { VNews.schedule(c, first = "p" + it.id) } }
    fun autoAll(on: Boolean) { V.autoPod = on; save(follows.map { it.copy(auto = on) }) }
    fun update(s: Show) = save(follows.map { if (it.id == s.id) s else it })

    private var heardCache: List<PHeard>? = null
    val heard: List<PHeard> get() = heardCache ?: read("heard", emptyList<PHeard>()).also { heardCache = it }
    fun at(id: String): PHeard? = heard.firstOrNull { it.ep.id == id }
    fun point(e: Episode, ms: Long, done: Boolean = false, quiet: Boolean = false) {
        if (done || ms > 15_000) VClean.episode(e.id, done)
        // history off: only what is still in the middle is kept, to go on from the same point
        if (done && !V.histPod) { val x = heard.filter { it.ep.id != e.id }; heardCache = x; local.edit().putString("heard", json.encodeToString(x)).apply(); if (!quiet) bump(); return }
        val l = (listOf(PHeard(e.copy(desc = e.desc.take(400), links = e.links.take(8)), ms, System.currentTimeMillis(), done)) + heard.filter { it.ep.id != e.id }).take(150)
        heardCache = l; local.edit().putString("heard", json.encodeToString(l)).apply(); if (!quiet) bump()
    }
    /** half heard: what "Continuar ouvindo" shows */
    val going get() = heard.filter { !it.done && it.ms > 15_000 }

    var queue: List<Episode> get() = read("queue", emptyList<Episode>()); set(v) = write("queue", v)
    fun inQueue(id: String) = queue.any { it.id == id }
    fun toggleQueue(c: Context, e: Episode) { val on = !inQueue(e.id); queue = if (on) queue + e else queue.filter { it.id != e.id }; c.tToast(if (on) "Entrou na fila" else "Saiu da fila") }

    // ---------------- downloads ----------------
    private var dl: Map<String, PDown>? = null
    val downloads: Map<String, PDown> get() = dl ?: read("downloads", emptyMap<String, PDown>()).also { dl = it }
    fun setDl(id: String, f: (PDown) -> PDown) { downloads[id]?.let { saveDl(downloads + (id to f(it))) } }
    private fun saveDl(m: Map<String, PDown>) { dl = m; write("downloads", m) }
    private val dir get() = File(LibreTubeApp.instance.getExternalFilesDir(null) ?: LibreTubeApp.instance.filesDir, "podcasts").apply { mkdirs() }
    fun fileOf(id: String) = File(dir, java.math.BigInteger(1, java.security.MessageDigest.getInstance("MD5").digest(id.toByteArray())).toString(16) + ".mp3")
    /** out of the list, but the file stays (see [VClean]) */
    fun take(id: String) = saveDl(downloads - id)
    fun give(d: PDown) = saveDl(downloads - d.ep.id + (d.ep.id to d))
    fun usedBytes() = downloads.values.filter { !it.ep.yt }.sumOf { bytes(it.ep.id) }
    fun bytes(id: String) = fileOf(id).let { f -> f.length().takeIf { it > 0 } ?: File(f.path + ".part").length() }

    /** 0..100, or null when it is not coming */
    fun progress(c: Context, id: String): Int? {
        val d = downloads[id] ?: return null
        if (d.ep.yt) return if (MLib.downloaded(id)) 100 else 0
        return when { d.ok -> if (fileOf(id).length() > 0) 100 else -1; d.err != null -> -1; d.dm >= 0 -> oldState(c.getSystemService(DownloadManager::class.java), d.dm).takeIf { it == 100 } ?: 0; id == PodDl.now -> PodDl.percent; else -> 0 }
    }
    /** what was asked to the phone's download manager by the older versions: 100 = it is here */
    fun oldState(m: DownloadManager?, dm: Long): Int = runCatching { m?.query(DownloadManager.Query().setFilterById(dm))?.use { q -> if (q.moveToFirst() && q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL) 100 else 0 } }.getOrNull() ?: 0
    fun downloaded(c: Context, id: String) = id in downloads && (TDemo.on || progress(c, id) == 100)
    fun file(c: Context, id: String): File? = fileOf(id).takeIf { id in downloads && it.length() > 0 && progress(c, id) == 100 }

    fun download(c: Context, e: Episode, quiet: Boolean = false): Boolean {
        if (VClean.back(e.id)) { if (!quiet) c.tToast("Ainda estava aqui: voltou pros Downloads"); return true }
        V.blocked()?.let { if (!quiet || "limite" in it) c.tToast(it); return false }
        if (e.yt) { saveDl(downloads + (e.id to PDown(e, -1))); MLib.download(c, listOf(Song(e.id, e.title, e.showTitle, sec = e.sec, art = e.art, video = true))); return true }
        val busy = PodDl.now != null && PodDl.now != e.id
        saveDl(downloads - e.id + (e.id to PDown(e))); PodDl.wake(c)
        if (!quiet) c.tToast(if (busy) "Entrou na fila dos downloads" else "Baixando ${e.title}")
        return true
    }
    fun remove(c: Context, id: String) {
        val d = downloads[id] ?: return
        saveDl(downloads - id)
        if (d.ep.yt) MLib.remove(c, listOf(id)) else { if (d.dm >= 0) runCatching { c.getSystemService(DownloadManager::class.java)?.remove(d.dm) }; PodDl.drop(id); c.tToast("Download removido deste celular") }
    }
    fun test(c: Context, base: String) {
        val l = listOf("ok" to "Oito desvios", "cai" to "Conexão que cai", "404" to "Fora do ar", "html" to "Página no lugar", "lento" to "Devagar").map { (k, t) -> Episode("t$k", "x", "Teste", t, "$base/$k.mp3", System.currentTimeMillis(), 60, null) }
        saveDl(l.associate { it.id to PDown(it, 999_999) }); PodDl.wake(c)
    }
    fun toggleDownload(c: Context, e: Episode) { if (e.id in downloads && progress(c, e.id) != -1) remove(c, e.id) else download(c, e) }

    // ---------------- search and news ----------------
    fun searches(pod: Boolean) = read(if (pod) "s_pod" else "s_music", emptyList<String>())
    fun searched(pod: Boolean, q: String) { if (q.length > 1) write(if (pod) "s_pod" else "s_music", (listOf(q) + searches(pod).filter { !it.equals(q, true) }).take(8)) }
    fun forget(pod: Boolean, q: String) = write(if (pod) "s_pod" else "s_music", searches(pod).filter { it != q })
    var news: List<News> get() = read("news", emptyList<News>()); set(v) = write("news", v.take(60))
    var known: Map<String, List<String>> get() = read("known", emptyMap<String, List<String>>()); set(v) = write("known", v)
    var seen: Long get() = local.getLong("seen", 0); set(v) { local.edit().putLong("seen", v).apply(); bump() }
}

/** the podcast player: one episode at a time, its point always saved */
@SuppressLint("UnsafeOptInUsageError")
@androidx.annotation.OptIn(UnstableApi::class)
object Pod {
    private val app: Context get() = LibreTubeApp.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    val changed = MutableLiveData(0)
    private fun bump() { changed.value = (changed.value ?: 0) + 1; Now.bump(); if (Now.pod) Mus.service?.refresh() }

    var ep: Episode? = null; private set
    var from = ""; private set
    var wanted = false; private set
    var loading = false; private set
    var marks: List<Mark> = emptyList(); private set
    var speed = 1f; private set
    internal var p: ExoPlayer? = null; private set
    private var job: Job? = null
    private var startMs = 0L
    /** parts of a YouTube episode marked by the community (intro, sponsor, end), in ms */
    private var cuts: List<Triple<String, Long, Long>> = emptyList()
    private val jumped = HashSet<Long>()

    /** the sound comes from this phone */
    var saved = false; private set
    private val quiet = VQuiet()
    /** how much time the cut silences saved since this episode was opened */
    var cutMs = 0L; private set
    fun cutSay(): String? { val s = cutMs / 1000; return if (s < 1 || quiet.level == 0) null else "Silêncios cortados: " + (if (s < 60) "$s s" else "${s / 60} min") + " a menos até aqui" }

    val position: Long get() = p?.currentPosition ?: startMs
    val duration: Long get() = p?.duration?.takeIf { it > 0 } ?: ((ep?.sec ?: 0) * 1000L)
    val playing get() = p?.isPlaying == true

    fun play(e: Episode, from: String, at: Long = -1) {
        if (e.id == ep?.id && p != null) { if (at >= 0) seek(at); if (!wanted) resume(); return }
        val file = if (TDemo.on) null else PLib.file(app, e.id)
        if (file == null && !(TDemo.on && e.id in PLib.downloads) && !(e.yt && MLib.downloaded(e.id)) && com.github.libretube.helpers.VOff.none) { app.tToast("Sem internet: esse episódio não está baixado"); return }
        savePoint(); drop()
        ep = e; this.from = from; marks = e.marks; cuts = emptyList(); jumped.clear(); wanted = true; loading = true; Now.pod = true; cutMs = 0; saved = file != null || e.yt && MLib.downloaded(e.id)
        Mus.yieldTo(); PLib.queue.let { q -> if (q.any { it.id == e.id }) PLib.queue = q.filter { it.id != e.id } }
        val old = PLib.at(e.id); startMs = if (at >= 0) at else if (old == null || old.done) 0 else (old.ms - 2000).coerceAtLeast(0)
        VMarathon.opened(e)
        Mus.wakeService(); bump()
        job = scope.launch {
            val x = ExoPlayer.Builder(app, quiet.renderers(app)).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Vibe/1.0"))))
                .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).setSeekBackIncrementMs(15_000).setSeekForwardIncrementMs(15_000).build()
            try {
                if (Sound.session != 0) x.setAudioSessionId(Sound.session)
                x.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
                val meta = MediaMetadata.Builder().setTitle(e.title).setArtist(e.showTitle).setArtworkUri((e.art ?: e.showArt)?.toUri()).setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE).build()
                if (e.yt && !TDemo.on) Mus.sourceOf(x, e.id, meta)
                else x.setMediaItem(MediaItem.Builder().setMediaId(e.id).setUri(if (TDemo.on) "asset:///demo/v.mp4".toUri() else file?.toUri() ?: e.url.toUri()).setMediaMetadata(meta).build())
                if (TDemo.on) { x.repeatMode = Player.REPEAT_MODE_ONE; x.volume = 0f }
            } catch (c: CancellationException) { x.release(); throw c } catch (c: Exception) { x.release(); fail(); return@launch }
            x.addListener(listener); quiet.level = V.cutOf(e.showId); quiet.taken(); x.skipSilenceEnabled = quiet.level > 0; x.playbackParameters = PlaybackParameters(speed)
            if (!TDemo.on) x.seekTo(startMs)
            p = x; x.playWhenReady = wanted; x.prepare(); Sound.apply()
            Mus.service?.attach(); tick(); bump()
            launch { runCatching { PApi.marks(e) }.getOrNull()?.takeIf { ep?.id == e.id && it.isNotEmpty() }?.let { marks = it; bump() } }
            if (e.yt && !TDemo.on && (V.skipIntro || V.skipSponsor || V.skipOutro)) launch {
                withContext(Dispatchers.IO) { runCatching { MediaServiceRepository.instance.getSegments(e.id, listOf("sponsor", "selfpromo", "intro", "outro")).segments }.getOrNull() }?.let { l ->
                    if (ep?.id == e.id) cuts = l.map { Triple(it.category, (it.segmentStartAndEnd.first * 1000).toLong(), (it.segmentStartAndEnd.second * 1000).toLong()) } }
            }
        }
    }
    private fun fail() { loading = false; wanted = false; app.tToast(if (NetworkHelper.isNetworkAvailable(app)) "Não deu pra tocar esse episódio agora" else "Sem internet agora"); bump() }
    private fun drop() { job?.cancel(); p?.let { it.removeListener(listener); it.release() }; p = null }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(s: Int) {
            if (s == Player.STATE_READY && loading) { loading = false }
            if (s == Player.STATE_ENDED) ended()
            bump()
        }
        override fun onIsPlayingChanged(on: Boolean) { if (on) tick() else savePoint(); bump() }
        override fun onPlayWhenReadyChanged(on: Boolean, r: Int) { if (on != wanted) { wanted = on; if (on) { Now.pod = true; Mus.yieldTo() }; bump() } }
        override fun onPlayerError(e: PlaybackException) { val x = ep; startMs = position; savePoint(); val again = wanted; drop(); VTrail.add("episódio parou em ${startMs / 1000}s: ${e.errorCodeName}"); if (again && x != null) back(x) else fail() }
    }
    private var backs = 0; private var backAt = 0L
    /** the sound fell: waits for the internet and goes on from the same point */
    private fun back(e: Episode) {
        if (startMs > backAt + 8_000 || startMs < backAt - 8_000) backs = 0
        backAt = startMs; loading = true; bump()
        job = scope.launch {
            var n = 0; val gone = com.github.libretube.helpers.VOff.none && !com.github.libretube.helpers.VOff.on
            if (gone) app.tToast("A internet caiu. O episódio volta sozinho quando ela voltar")
            while (com.github.libretube.helpers.VOff.none && n < 600 && wanted) { kotlinx.coroutines.delay(1000); n++ }
            if (!wanted) { loading = false; bump(); return@launch }
            if (com.github.libretube.helpers.VOff.none || backs >= 7) { fail(); return@launch }
            kotlinx.coroutines.delay(listOf(300L, 1000, 2000, 4000, 8000, 15_000, 25_000)[backs++])
            val left = sleepAt; if (ep?.id == e.id && wanted) { ep = null; scope.launch { play(e, from); sleepAt = left } }
        }
    }
    private fun ended() {
        val e = ep ?: return
        PLib.point(e, 0, done = true); VStats.episode(); TState.scope.launch { runCatching { VClean.run() } }
        if (sleepAt < 0) { slept("Dormir: episódio terminou"); return }
        val n = PLib.queue.firstOrNull() ?: VMarathon.after(e)
        if (n != null) play(n, if (VMarathon.has(n.id)) "Maratona" else "Fila") else { wanted = false; p?.pause(); p?.seekTo(0) }
    }

    fun toggle() { if (wanted) pause() else resume() }
    fun pause() { wanted = false; p?.pause(); savePoint(); bump() }
    fun resume() {
        val e = ep ?: PLib.going.firstOrNull()?.ep ?: return
        val x = p ?: run { ep = null; play(e, from); return }
        wanted = true; Now.pod = true; Sound.apply(); Mus.yieldTo(); Mus.wakeService(); if (x.playbackState == Player.STATE_ENDED) x.seekTo(0); x.play(); Mus.service?.attach(); tick(); bump()
    }
    fun yieldTo() { if (wanted) pause() }
    fun seek(ms: Long) { p?.seekTo(ms.coerceIn(0, duration.coerceAtLeast(0))); if (sleepAt == -2L) chapter(); savePoint(); bump() }
    fun seekBy(s: Int) = seek(position + s * 1000L)
    fun next() { val n = PLib.queue.firstOrNull() ?: ep?.let { VMarathon.after(it) }; if (n == null) app.tToast("A fila de episódios está vazia") else play(n, "Fila") }
    fun speed(v: Float) { speed = v; p?.playbackParameters = PlaybackParameters(v); bump() }
    fun applySilence() { val n = V.cutOf(ep?.showId); if (n == quiet.level) return; quiet.level = n; p?.skipSilenceEnabled = false; p?.skipSilenceEnabled = n > 0; bump() }

    // ---- timer: 0 off, > 0 when it stops, -1 at the end of the episode, -2 at the end of the chapter
    var sleepAt = 0L; private set
    var sleepMin = 0; private set
    private var chapEnd = 0L; private var stopped = 0L
    private fun chapter() { chapEnd = marks.firstOrNull { it.sec * 1000L > position + 1000 }?.let { it.sec * 1000L } ?: duration }
    fun sleep(min: Int) {
        sleepMin = min; stopped = 0; if (min == -2) chapter()
        sleepAt = when (min) { 0 -> 0L; -1, -2 -> min.toLong(); else -> SystemClock.elapsedRealtime() + min * 60_000L }
        volume(1f); listen(); tick(); bump()
    }
    /** real time until it stops */
    private fun left(): Long = when { sleepAt > 0 -> sleepAt - SystemClock.elapsedRealtime(); sleepAt == -1L -> ((duration - position) / speed).toLong(); sleepAt == -2L -> ((chapEnd - position) / speed).toLong(); else -> Long.MAX_VALUE }
    private fun volume(v: Float) { p?.let { if (!TDemo.on && it.volume != v) it.volume = v } }
    fun sleepSay() = when { sleepAt > 0 -> "Para em ${maxOf(1, (left() + 59_999) / 60_000)} minutos."; sleepAt == -1L -> "Para no fim do episódio."; sleepAt == -2L -> "Para no fim do capítulo."; else -> "" }
    fun sleepShort(): String? = when { sleepAt == 0L -> null; sleepAt < 0 -> "No fim"; else -> "${maxOf(1, (left() + 59_999) / 60_000)} min" }
    fun sleepLabel(): String? = if (sleepAt == 0L) null else if (sleepAt == -1L) "Dormir: pausa no fim do episódio" else if (sleepAt == -2L) "Dormir: pausa no fim do capítulo" else { val s = (left() / 1000).coerceAtLeast(0); "Dormir: pausa em %d:%02d".format(s / 60, s % 60) }
    /** it stopped by itself: for one minute the phone still notices if it is shaken */
    private fun slept(t: String) {
        sleepAt = 0; pause(); volume(1f); stopped = SystemClock.elapsedRealtime(); app.tToast(t); listen()
        if (V.sleepShake) { runCatching { app.getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "vibe:sacudir").acquire(62_000) }; handler.postDelayed({ if (SystemClock.elapsedRealtime() - stopped >= 60_000) { stopped = 0; listen() } }, 60_500) }
    }
    private val shake = VShake { shook() }
    fun listen() = shake.set(V.sleepShake && (sleepAt != 0L || stopped != 0L))
    private fun shook() {
        val now = SystemClock.elapsedRealtime()
        if (sleepAt != 0L) { if (left() > 60_000) return; sleepAt = if (sleepAt > 0) sleepAt + 300_000 else now + 300_000; sleepMin = 5; volume(1f); app.tToast("Mais 5 minutos"); bump() }
        else if (stopped != 0L && now - stopped < 60_000) { stopped = 0; resume(); sleepAt = now + 300_000; sleepMin = 5; app.tToast("Mais 5 minutos"); listen(); tick(); bump() }
    }

    private fun savePoint() { val e = ep ?: return; if (p != null && position > 5000 && p?.playbackState != Player.STATE_ENDED) PLib.point(if (e.sec == 0 && duration > 0) e.copy(sec = (duration / 1000).toInt()) else e, position, duration > 0 && position > duration - 20_000, quiet = playing) }

    private fun kind(t: String): String? { val x = t.lowercase()
        return when { Regex("^(intro|abertura|vinheta|introdu)").containsMatchIn(x) -> "intro"; Regex("patroc|an[uú]ncio|publi|merchan|sponsor|apoio|jab[aá]").containsMatchIn(x) -> "sponsor"
            Regex("encerramento|cr[eé]ditos|^outro|despedida|finaliza").containsMatchIn(x) -> "outro"; else -> null } }
    private fun tick() { handler.removeCallbacks(ticker); handler.post(ticker) }
    private val ticker = object : Runnable {
        private var last = 0L
        override fun run() {
            val x = p ?: return; val now = SystemClock.elapsedRealtime()
            if (sleepAt > 0 && now >= sleepAt || sleepAt == -2L && chapEnd in 1..x.currentPosition + 150) slept("Dormir: podcast pausado")
            else if (sleepAt != 0L) volume(if (V.sleepFade && x.isPlaying) (left() / 60_000f).coerceIn(.04f, 1f) else 1f)
            quiet.taken().let { n -> if (n > 0) cutMs += n * 1000 / (x.audioFormat?.sampleRate?.takeIf { it > 0 } ?: 44_100) }
            if (x.isPlaying) {
                VStats.tick()
                val at = x.currentPosition
                // each marked part is jumped once: going back by hand lets it play
                val parts = cuts + marks.mapIndexedNotNull { i, m -> kind(m.title)?.let { Triple(it, m.sec * 1000L, marks.getOrNull(i + 1)?.let { n -> n.sec * 1000L } ?: duration) } }
                parts.firstOrNull { (k, a, b) -> at in a..(b - 1500) && a !in jumped && when (k) { "intro" -> V.skipIntro; "outro" -> V.skipOutro; else -> V.skipSponsor } }?.let { (k, a, b) ->
                    jumped += a; app.tToast(when (k) { "intro" -> "Pulou a intro"; "outro" -> "Pulou o encerramento"; else -> "Pulou o patrocínio" }); x.seekTo(if (b >= duration - 1000) duration else b) }
                if (now - last > 5000) { last = now; savePoint() }
            }
            if (wanted || x.isPlaying) handler.postDelayed(this, 400)
        }
    }
    fun stop() { savePoint(); wanted = false; drop(); ep = null; sleepAt = 0; stopped = 0; listen(); Now.pod = false; Sound.apply(); bump() }
}

/** example programs for the screenshots of the test build */
object PDemo {
    private fun img(n: Int) = "file:///android_asset/demo/t$n.jpg"
    val shows = listOf(Show("1", "Conversa Aberta", "PapoCast", img(9), "x", "Comédia"), Show("2", "Apito Final", "Redação", img(3), "x", "Esportes"), Show("3", "Manhã em Foco", "Vibe Notícias", img(4), "x", "Notícias"), Show("4", "Circuito", "Dupla do Som", img(7), "x", "Tecnologia"))
    private val names = listOf("Histórias que ninguém acredita", "O convidado que chegou atrasado", "Perguntas da plateia", "Especial de fim de ano")
    private fun eps(s: Show) = names.mapIndexed { i, t -> Episode("${s.id}-$i", s.id, s.title, t, "x", System.currentTimeMillis() - (i * 3L + s.id.toInt()) * 86_400_000L, 2040 + i * 300, s.art, "Bate-papo leve com convidados.",
        marks = listOf(Mark(0, "Abertura"), Mark(6, "Primeiro assunto"), Mark(300, "Conversa principal"), Mark(1800, "Encerramento")), showArt = s.art, links = listOf(PLink("Livro citado no episódio", "https://example.com/livro"), PLink("instagram.com", "https://instagram.com/"))) }
    val all get() = shows.flatMap { eps(it).take(2) }
    fun page(s: Show) = PPage(s, "Bate-papo leve e engraçado com convidados diferentes toda semana.", eps(s))
}
