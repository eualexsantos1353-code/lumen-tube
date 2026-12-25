package com.github.libretube.music

import com.github.libretube.helpers.TubioAccount
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TFmt
import com.github.libretube.extensions.toID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

@Serializable
data class Song(
    val id: String, val title: String, val artist: String, val artistId: String? = null, val album: String? = null,
    val albumId: String? = null, val sec: Int = 0, val art: String? = null, /** a normal video (playlists of the account) */ val video: Boolean = false
)

/** album, artist or playlist; [id] is the YouTube Music page */
@Serializable
data class MCard(val id: String, val kind: String, val title: String, val sub: String = "", val art: String? = null, /** comes from the account */ val own: Boolean = false)

class Clip(val id: String, val sec: Int)
/** a word: when it starts and where it ends in the line */
@Serializable class LyricWord(val ms: Long, val end: Int)
@Serializable class LyricLine(val ms: Long, val text: String, /** only when the source times each word */ val words: List<LyricWord> = emptyList())
@Serializable class Lyrics(val lines: List<LyricLine>, val source: String)

class MPage(
    val card: MCard, val songs: List<Song> = emptyList(), val desc: String = "", val facts: List<Pair<String, String>> = emptyList(),
    val hero: String? = null, val artist: Pair<String, String?>? = null, val rows: List<Pair<String, List<MCard>>> = emptyList(), val moreSongs: String? = null, val clips: List<Song> = emptyList()
)
class MFound(val songs: List<Song> = emptyList(), val albums: List<MCard> = emptyList(), val artists: List<MCard> = emptyList(), val lists: List<MCard> = emptyList()) {
    val empty get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && lists.isEmpty()
}

/** LUMEN: public pages of YouTube Music (search, album, artist, radio, lyrics), always read without the account */
object MApi {
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build() }
    private val JSON = "application/json".toMediaType()
    private const val WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
    private const val APP = "com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 11) gzip"
    private const val P_SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="
    private const val P_VIDEOS = "EgWKAQIQAWoKEAkQChAFEAMQBA=="
    private const val P_ALBUMS = "EgWKAQIYAWoKEAkQChAFEAMQBA=="
    private const val P_ARTISTS = "EgWKAQIgAWoKEAkQChAFEAMQBA=="
    private const val P_LISTS = "Eg-KAQwIABAAGAAgACgBMABqChAEEAMQCRAFEAo="

    private fun fetch(url: String, ua: String, body: JSONObject?): String {
        val b = Request.Builder().url(url).header("User-Agent", ua)
        if (body != null) b.post(body.toString().toRequestBody(JSON)).header("Origin", "https://music.youtube.com")
        http.newCall(b.build()).execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}"); return r.body?.string().orEmpty() }
    }

    private suspend fun yt(ep: String, extra: JSONObject, app: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        val client = JSONObject().put("hl", "pt").put("gl", "BR")
        if (app) client.put("clientName", "ANDROID_MUSIC").put("clientVersion", "7.21.50").put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
        else client.put("clientName", "WEB_REMIX").put("clientVersion", "1.20261201.01.00")
        JSONObject(fetch("https://music.youtube.com/youtubei/v1/$ep?prettyPrint=false", if (app) APP else WEB, extra.put("context", JSONObject().put("client", client))))
    }

    // ---------------- reading the answers ----------------
    private fun all(node: Any?, key: String, out: MutableList<Any> = mutableListOf()): List<Any> {
        when (node) {
            is JSONObject -> node.keys().forEach { k -> val v = node.get(k); if (k == key) out += v; all(v, key, out) }
            is JSONArray -> for (i in 0 until node.length()) all(node.get(i), key, out)
        }
        return out
    }
    private fun objs(node: Any?, key: String) = all(node, key).filterIsInstance<JSONObject>()
    private fun runList(o: JSONObject?): List<JSONObject> { val r = o?.optJSONArray("runs") ?: return emptyList(); return (0 until r.length()).mapNotNull { r.optJSONObject(it) } }
    private fun text(o: JSONObject?) = runList(o).joinToString("") { it.optString("text") }
    private fun page(run: JSONObject): Pair<String, String>? {
        val e = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") ?: return null
        return e.optString("browseId") to (all(e, "pageType").firstOrNull()?.toString().orEmpty())
    }
    private fun secs(t: String): Int = if (!Regex("\\d+(:\\d\\d)+").matches(t.trim())) 0 else t.trim().split(":").fold(0) { a, x -> a * 60 + x.toInt() }
    /** the largest cover; Google's covers accept the size in the address */
    private fun art(node: Any?): String? {
        val t = all(node, "thumbnails").firstOrNull() as? JSONArray ?: return null
        val u = t.optJSONObject(t.length() - 1)?.optString("url").orEmpty().ifEmpty { return null }
        return u.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
    }

    private fun song(r: JSONObject, cover: String? = null, albumOf: Pair<String, String>? = null, artistOf: Pair<String, String?>? = null): Song? {
        val id = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty().ifEmpty { objs(r, "watchEndpoint").firstOrNull()?.optString("videoId").orEmpty() }
        if (id.isEmpty()) return null
        val cols = objs(r.optJSONArray("flexColumns"), "text")
        val title = text(cols.firstOrNull()).ifEmpty { return null }
        val rest = cols.drop(1).flatMap { runList(it) }
        val artists = rest.filter { page(it)?.second == "MUSIC_PAGE_TYPE_ARTIST" }
        val album = rest.firstOrNull { page(it)?.second == "MUSIC_PAGE_TYPE_ALBUM" }
        val name = artists.joinToString(", ") { it.optString("text") }.ifEmpty { text(cols.getOrNull(1)).substringBefore(" • ") }.ifEmpty { artistOf?.first.orEmpty() }
        val dur = (objs(r.optJSONArray("fixedColumns"), "text").map { text(it) } + rest.map { it.optString("text") }).map { secs(it) }.firstOrNull { it > 0 } ?: 0
        return Song(id, title, name, artists.firstOrNull()?.let { page(it)?.first } ?: artistOf?.second, album?.optString("text") ?: albumOf?.second,
            album?.let { page(it)?.first } ?: albumOf?.first, dur, art(r.optJSONObject("thumbnail")) ?: cover)
    }

    private fun card(r: JSONObject): MCard? {
        val e = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") ?: return null
        val type = all(e, "pageType").firstOrNull()?.toString().orEmpty()
        val kind = when { "ALBUM" in type || "AUDIOBOOK" in type -> "album"; "ARTIST" in type || "USER_CHANNEL" in type -> "artist"; "PLAYLIST" in type -> "playlist"; else -> return null }
        val row = r.has("title")
        val title = if (row) text(r.optJSONObject("title")) else text(objs(r.optJSONArray("flexColumns"), "text").firstOrNull())
        val sub = if (row) text(r.optJSONObject("subtitle")) else text(objs(r.optJSONArray("flexColumns"), "text").getOrNull(1))
        if (title.isEmpty()) return null
        return MCard(e.optString("browseId"), kind, title, sub.replace(" • ", " · "), art(r.optJSONObject("thumbnail") ?: r.optJSONObject("thumbnailRenderer")))
    }

    // ---------------- search ----------------
    private suspend fun find(q: String, params: String) = objs(yt("search", JSONObject().put("query", q).put("params", params)), "musicResponsiveListItemRenderer")

    /** a clip card: opens a video, not a page */
    private fun video(r: JSONObject): Song? {
        val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifEmpty { null } ?: return null
        val by = runList(r.optJSONObject("subtitle")); val a = by.filter { page(it)?.second == "MUSIC_PAGE_TYPE_ARTIST" }
        return Song(id, text(r.optJSONObject("title")).ifEmpty { return null }, a.joinToString(", ") { it.optString("text") }.ifEmpty { by.firstOrNull()?.optString("text").orEmpty() }, a.firstOrNull()?.let { page(it)?.first },
            art = art(r.optJSONObject("thumbnailRenderer"))?.replace("=w544-h544", "=w720-h405"), video = true)
    }

    /** the public pages of YouTube Music for Brazil; a part that fails or changes simply stays out */
    class Explore(val albums: List<MCard> = emptyList(), val hot: List<Song> = emptyList(), val clips: List<Song> = emptyList())
    private var explored: Explore? = null; private var exploredAt = 0L
    suspend fun explore(force: Boolean = false): Explore {
        if (TDemo.on) return MDemo.explore()
        explored?.let { if (!force && System.currentTimeMillis() - exploredAt < 3 * 3_600_000L) return it }
        val r = yt("browse", JSONObject().put("browseId", "FEmusic_explore")); val o = objs(r, "musicCarouselShelfRenderer").map { it.optJSONArray("contents") }
        val e = Explore(o.firstNotNullOfOrNull { c -> objs(c, "musicTwoRowItemRenderer").mapNotNull { card(it) }.filter { it.kind == "album" }.ifEmpty { null } }.orEmpty(),
            o.firstNotNullOfOrNull { c -> objs(c, "musicResponsiveListItemRenderer").mapNotNull { song(it) }.ifEmpty { null } }.orEmpty(),
            o.firstNotNullOfOrNull { c -> objs(c, "musicTwoRowItemRenderer").mapNotNull { video(it) }.ifEmpty { null } }.orEmpty())
        explored = e; exploredAt = System.currentTimeMillis(); return e
    }
    private var tops: List<Song> = emptyList(); private var topsAt = 0L
    suspend fun top(force: Boolean = false): List<Song> {
        if (TDemo.on) return MDemo.all.reversed()
        if (!force && tops.isNotEmpty() && System.currentTimeMillis() - topsAt < 6 * 3_600_000L) return tops
        val r = yt("browse", JSONObject().put("browseId", "FEmusic_charts").put("formData", JSONObject().put("selectedValues", JSONArray().put("BR"))))
        val c = objs(r, "musicTwoRowItemRenderer").mapNotNull { card(it) }.firstOrNull { it.kind == "playlist" } ?: return emptyList()
        tops = playlist(c, 1).songs; topsAt = System.currentTimeMillis(); return tops
    }

    private var moodParams: Map<String, String> = emptyMap()
    /** the playlists YouTube Music keeps for a mood ("Festa", "Foco"…) */
    suspend fun mood(name: String): List<MCard> {
        if (TDemo.on) return MDemo.account().lists
        if (moodParams.isEmpty()) moodParams = objs(yt("browse", JSONObject().put("browseId", "FEmusic_moods_and_genres")), "musicNavigationButtonRenderer").mapNotNull { b ->
            val e = objs(b, "browseEndpoint").firstOrNull() ?: return@mapNotNull null; norm(text(b.optJSONObject("buttonText"))) to e.optString("params") }.filter { it.second.isNotEmpty() }.toMap()
        val k = norm(name); val p = moodParams[k] ?: moodParams.entries.firstOrNull { k in it.key || it.key in k }?.value
        val l = if (p == null) emptyList() else objs(yt("browse", JSONObject().put("browseId", "FEmusic_moods_and_genres_category").put("params", p)), "musicTwoRowItemRenderer").mapNotNull { card(it) }.filter { it.kind == "playlist" }
        return l.ifEmpty { find("$name playlist", P_LISTS).mapNotNull { card(it) } }.distinctBy { it.id }
    }

    /** songs like the ones heard here, taking turns between a few of them */
    suspend fun similar(seeds: List<Song>, n: Int = 30): List<Song> = coroutineScope {
        if (TDemo.on) return@coroutineScope MDemo.all
        val l = seeds.filter { !it.local }.distinctBy { it.artist }.take(4).map { s -> async { runCatchingIo { radio(s) }.orEmpty().drop(1) } }.map { it.await() }
        val own = seeds.map { it.id }.toSet()
        (0 until (l.maxOfOrNull { it.size } ?: 0)).flatMap { i -> l.mapNotNull { it.getOrNull(i) } }.distinctBy { it.id }.filter { it.id !in own }.take(n)
    }

    suspend fun songs(q: String): List<Song> = if (TDemo.on) MDemo.songs(q) else find(q, P_SONGS).mapNotNull { song(it) }

    suspend fun search(q: String, cat: String): MFound = coroutineScope {
        if (TDemo.on) return@coroutineScope MDemo.search(q, cat)
        val whole = cat == "Tudo"
        suspend fun cards(p: String) = find(q, p).mapNotNull { card(it) }
        val s = async { if (whole || cat == "Músicas") songs(q).take(if (whole) 6 else 30) else emptyList() }
        val a = async { if (whole || cat == "Artistas") cards(P_ARTISTS).take(if (whole) 3 else 20) else emptyList() }
        val b = async { if (whole || cat == "Álbuns") cards(P_ALBUMS).take(if (whole) 4 else 20) else emptyList() }
        val l = async { if (whole || cat == "Playlists") cards(P_LISTS).take(if (whole) 3 else 20) else emptyList() }
        MFound(s.await(), b.await(), a.await(), l.await())
    }

    // ---------------- pages ----------------
    suspend fun album(c: MCard): MPage {
        if (TDemo.on) return MDemo.album(c)
        val r = yt("browse", JSONObject().put("browseId", c.id))
        val h = objs(r, "musicResponsiveHeaderRenderer").firstOrNull() ?: JSONObject()
        val cover = art(h.optJSONObject("thumbnail")) ?: c.art
        val by = runList(h.optJSONObject("straplineTextOne"))
        val artist = by.joinToString("") { it.optString("text") }.ifEmpty { c.sub.substringAfter(" · ", "") } to by.firstNotNullOfOrNull { page(it)?.first }
        val title = text(h.optJSONObject("title")).ifEmpty { c.title }
        val songs = objs(objs(r, "musicShelfRenderer").firstOrNull(), "musicResponsiveListItemRenderer").mapNotNull { song(it, cover, c.id to title, artist) }
        val sub = text(h.optJSONObject("subtitle")).replace(" • ", " · ")
        return MPage(MCard(c.id, "album", title, listOf(sub, artist.first).filter { it.isNotEmpty() }.joinToString(" · "), cover), songs, description(h),
            facts(songs, text(h.optJSONObject("secondSubtitle"))), cover, artist, listOf("Mais álbuns" to objs(r, "musicTwoRowItemRenderer").mapNotNull { card(it) }.filter { it.kind == "album" && it.id != c.id }))
    }

    private fun description(h: JSONObject) = text(objs(h, "description").firstOrNull { it.has("runs") }).trim()

    private fun facts(songs: List<Song>, second: String): List<Pair<String, String>> {
        val parts = second.split(" • ").map { it.trim() }
        val n = parts.firstOrNull { "música" in it || "faixa" in it } ?: songs.size.let { if (it == 1) "1 música" else "$it músicas" }
        val total = songs.sumOf { it.sec }
        val time = parts.firstOrNull { "minuto" in it || "hora" in it } ?: if (total > 0) long(total) else null
        return listOfNotNull("disc" to n, time?.let { "clock" to it })
    }
    fun long(sec: Int) = if (sec >= 3600) "${sec / 3600} h ${sec % 3600 / 60} min" else "${maxOf(1, sec / 60)} min"

    suspend fun playlist(c: MCard, pages: Int = 3): MPage {
        if (TDemo.on) return MDemo.playlist(c)
        val r = yt("browse", JSONObject().put("browseId", c.id))
        val h = objs(r, "musicResponsiveHeaderRenderer").firstOrNull() ?: JSONObject()
        val shelf = objs(r, "musicPlaylistShelfRenderer").firstOrNull() ?: objs(r, "musicShelfRenderer").firstOrNull()
        val songs = objs(shelf, "musicResponsiveListItemRenderer").mapNotNull { song(it) }.toMutableList()
        fun next(n: Any?) = objs(objs(n, "continuationItemRenderer").firstOrNull(), "continuationCommand").firstOrNull()?.optString("token")?.ifEmpty { null }
        var token = next(shelf); var k = 1
        while (token != null && k++ < pages) {
            val more = try { yt("browse", JSONObject().put("continuation", token)) } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            songs += objs(more, "musicResponsiveListItemRenderer").mapNotNull { song(it) }
            token = next(more)
        }
        val cover = art(h.optJSONObject("thumbnail")) ?: c.art ?: songs.firstOrNull()?.art
        val list = songs.distinctBy { it.id }
        return MPage(MCard(c.id, "playlist", text(h.optJSONObject("title")).ifEmpty { c.title }, c.sub.ifEmpty { "Playlist do YouTube Music" }, cover), list, description(h), facts(list, ""), cover)
    }

    suspend fun artist(id: String, name: String): MPage {
        if (TDemo.on) return MDemo.artist(name)
        val r = yt("browse", JSONObject().put("browseId", id))
        val h = r.optJSONObject("header")?.let { x -> x.keys().asSequence().firstNotNullOfOrNull { x.optJSONObject(it) } } ?: JSONObject()
        val big = art(h.optJSONObject("thumbnail"))
        val shelf = objs(r, "musicShelfRenderer").firstOrNull()
        val title = text(h.optJSONObject("title")).ifEmpty { name }
        val rows = objs(r, "musicCarouselShelfRenderer").mapNotNull { s ->
            val t = text(objs(s.optJSONObject("header"), "title").firstOrNull())
            val cards = objs(s.optJSONArray("contents"), "musicTwoRowItemRenderer").mapNotNull { card(it) }
            if (t.isEmpty() || cards.isEmpty()) null else t to cards
        }
        val monthly = text(h.optJSONObject("monthlyListenerCount")).substringBefore(" •").trim()
        val subs = text(objs(h, "longSubscriberCountText").firstOrNull())
        return MPage(MCard(id, "artist", title, "Artista", big), objs(shelf, "musicResponsiveListItemRenderer").mapNotNull { song(it, artistOf = title to id) },
            text(h.optJSONObject("description")).trim(),
            listOfNotNull(monthly.ifEmpty { null }?.let { "bg" to it }, subs.ifEmpty { null }?.let { "person" to it }), big, title to id, rows,
            shelf?.let { objs(it.optJSONObject("bottomEndpoint"), "browseEndpoint").firstOrNull()?.optString("browseId") ?: objs(it.optJSONObject("title"), "browseEndpoint").firstOrNull()?.optString("browseId") }?.ifEmpty { null },
            clips = objs(r, "musicCarouselShelfRenderer").firstNotNullOfOrNull { s -> objs(s.optJSONArray("contents"), "musicTwoRowItemRenderer").mapNotNull { video(it) }.ifEmpty { null } }.orEmpty())
    }

    /** what a link of YouTube is, as YouTube Music sees it: "song", "podcast" or "video" (clips included), with its name and author */
    suspend fun whatIs(id: String): Pair<String, Song>? {
        if (TDemo.on) return MDemo.all.firstOrNull { it.id == id }?.let { "song" to it }
        val n = yt("next", JSONObject().put("videoId", id).put("isAudioOnly", false))
        val v = objs(n, "playlistPanelVideoRenderer").firstOrNull { it.optString("videoId") == id } ?: return null
        val by = runList(v.optJSONObject("longBylineText")); val a = by.filter { page(it)?.second == "MUSIC_PAGE_TYPE_ARTIST" }; val al = by.firstOrNull { page(it)?.second == "MUSIC_PAGE_TYPE_ALBUM" }
        val t = all(v, "musicVideoType").firstOrNull()?.toString().orEmpty()
        val kind = when { "PODCAST" in t -> "podcast"; t.endsWith("_ATV") -> "song"; else -> "video" }
        return kind to Song(id, text(v.optJSONObject("title")), a.joinToString(", ") { it.optString("text") }.ifEmpty { text(v.optJSONObject("longBylineText")).substringBefore(" • ") }, a.firstOrNull()?.let { page(it)?.first },
            al?.optString("text"), al?.let { page(it)?.first }, secs(text(v.optJSONObject("lengthText"))), art(v.optJSONObject("thumbnail")), video = kind != "song")
    }

    /** songs like [s]; only when the user asks (mixes, "Continuar com parecidas") */
    suspend fun radio(s: Song): List<Song> {
        if (TDemo.on) return MDemo.radio(s)
        val n = yt("next", JSONObject().put("videoId", s.id).put("playlistId", "RDAMVM${s.id}").put("isAudioOnly", true).put("enablePersistentPlaylistPanel", true))
        return objs(n, "playlistPanelVideoRenderer").mapNotNull { v ->
            val by = runList(v.optJSONObject("longBylineText"))
            val artists = by.filter { page(it)?.second == "MUSIC_PAGE_TYPE_ARTIST" }
            val album = by.firstOrNull { page(it)?.second == "MUSIC_PAGE_TYPE_ALBUM" }
            Song(v.optString("videoId").ifEmpty { return@mapNotNull null }, text(v.optJSONObject("title")),
                artists.joinToString(", ") { it.optString("text") }.ifEmpty { text(v.optJSONObject("longBylineText")).substringBefore(" • ") },
                artists.firstOrNull()?.let { page(it)?.first }, album?.optString("text"), album?.let { page(it)?.first }, secs(text(v.optJSONObject("lengthText"))),
                art(v.optJSONObject("thumbnail")))
        }
    }

    // ---------------- the account (read only) ----------------
    private fun fromTile(t: TubioAccount.MusicTile): Song {
        val by = t.lines.firstOrNull().orEmpty().substringBefore(" • ").trim()
        // songs come with a square cover; the ones with a 16:9 picture are videos
        val square = t.thumb?.contains("googleusercontent") == true
        return Song(t.id, t.title, by.removeSuffix(" - Topic"), sec = t.sec, art = t.thumb, video = !square && !by.endsWith(" - Topic"))
    }

    suspend fun accountSongs(browseId: String): List<Song> {
        if (TDemo.on) return MDemo.all.take(6)
        val direct = runCatchingIo { TubioAccount.musicSongs(browseId) }.orEmpty()
        if (direct.isNotEmpty()) return direct.map { fromTile(it) }
        return TubioAccount.playlistVideos(browseId).mapNotNull { i ->
            val id = i.url?.toID() ?: return@mapNotNull null
            val by = TFmt.channel(i)
            Song(id, i.title.orEmpty(), by.removeSuffix(" - Topic"), sec = (i.duration ?: 0).toInt().coerceAtLeast(0), art = i.thumbnail, video = !by.endsWith(" - Topic"))
        }
    }

    class Account(val lists: List<MCard> = emptyList(), val albums: List<MCard> = emptyList(), val artists: List<MCard> = emptyList(), val likes: List<Song> = emptyList(),
        /** artists and songs of the account's music page, with the title YouTube gives them */
        val artistRow: Pair<String, List<MCard>>? = null, val recentRow: Pair<String, List<Song>>? = null, val clipRow: Pair<String, List<Song>>? = null, val full: Boolean = false)
    @Volatile var account = Account(); private set
    private var accountAt = 0L
    val signedIn get() = TubioAccount.isLoggedIn || TDemo.on

    /** each part is read on its own: one that fails just stays out */
    suspend fun loadAccount(force: Boolean = false, full: Boolean = false): Account = coroutineScope {
        if (TDemo.on) { account = MDemo.account(); return@coroutineScope account }
        if (!signedIn) { account = Account(); return@coroutineScope account }
        if (!force && System.currentTimeMillis() - accountAt < 15 * 60_000L && (account.full || !full) && accountAt > 0) return@coroutineScope account
        val lib = async { runCatchingIo { TubioAccount.musicLibrary(if (full) 6 else 0) }.orEmpty() }
        val sh = async { runCatchingIo { TubioAccount.musicShelves() }.orEmpty() }
        val lk = async { runCatchingIo { accountSongs("VLLM") }.orEmpty() }
        fun cards(l: List<TubioAccount.MusicTile>?, kind: String) = l.orEmpty().filter { it.kind == kind }.map { MCard(it.id, kind, it.title, it.lines.joinToString(" · "), it.thumb, own = true) }
        val l = lib.await()
        val lists = cards(l["Playlists"], "playlist").ifEmpty {
            runCatchingIo { TubioAccount.accountPlaylists() }.orEmpty().map { MCard(it.browseId, "playlist", it.title, it.sub, it.thumb, own = true) }
        }
        val shelves = sh.await()
        val ar = shelves.firstOrNull { s -> s.second.any { it.kind == "artist" } }?.let { it.first to cards(it.second, "artist") }
        val rc = shelves.firstOrNull { "recente" in it.first.lowercase() }?.let { s -> s.first to s.second.filter { it.kind == "song" }.map { fromTile(it) } }?.takeIf { it.second.isNotEmpty() }
        val cl = shelves.firstOrNull { "recomendad" in it.first.lowercase() }?.let { s -> s.first to s.second.filter { it.kind == "song" }.map { fromTile(it) } }?.takeIf { it.second.isNotEmpty() }
        // a part that failed this time keeps what it had
        val o = account
        account = Account(lists.ifEmpty { o.lists }, cards(l["Álbuns"], "album").ifEmpty { o.albums }, cards(l["Artistas"], "artist").ifEmpty { o.artists }, lk.await().ifEmpty { o.likes }, ar, rc, cl, full)
        accountAt = if (l.isEmpty() && shelves.isEmpty()) 0L else System.currentTimeMillis()
        account
    }

    /** opens any card, from the public pages or from the account */
    suspend fun open(c: MCard): MPage = when {
        c.kind == "artist" -> artist(c.id, c.title)
        c.id.startsWith("MPRE") -> album(c)
        c.own && !c.id.startsWith("VLOLAK") && !TDemo.on -> accountSongs(c.id).let { l -> MPage(c.copy(art = c.art ?: l.firstOrNull()?.art), l, "", facts(l, ""), c.art ?: l.firstOrNull()?.art) }
        c.kind == "album" && !TDemo.on -> playlist(c).let { p -> MPage(p.card.copy(kind = "album", sub = c.sub.ifEmpty { "Álbum" }), p.songs, p.desc, p.facts, p.hero, p.songs.firstOrNull()?.let { it.artist to it.artistId }) }
        c.kind == "album" -> album(c)
        else -> playlist(c)
    }

    // ---------------- clip and lyrics ----------------
    private fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()

    /** only the official clip, with the song's name and artist on it; null = this song has none */
    suspend fun clip(s: Song): Clip? {
        if (TDemo.on) return MDemo.clip(s)
        if (s.video) return Clip(s.id, s.sec)
        val name = norm(s.title.substringBefore("(").trim())
        val artist = norm(s.artist).split(Regex("[^a-z0-9]+")).filter { it.length > 1 }.maxByOrNull { it.length } ?: norm(s.artist)
        val r = find("${s.title} ${s.artist}", P_VIDEOS).firstOrNull { r ->
            val c = objs(r.optJSONArray("flexColumns"), "text").map { text(it) }
            all(r, "musicVideoType").any { it == "MUSIC_VIDEO_TYPE_OMV" } && name in norm(c.firstOrNull().orEmpty()) && artist in norm(c.joinToString(" "))
        } ?: return null
        val x = song(r) ?: return null
        return Clip(x.id, x.sec)
    }

    /** line by line, for a sound that lasts [sec] seconds: YouTube Music's own first, then LRCLIB */
    suspend fun lyrics(s: Song, sec: Int, own: Boolean): Lyrics? {
        if (TDemo.on) return MDemo.lyrics(s, sec)
        if (own && !s.video) runCatchingIo { ytLyrics(s.id) }?.takeIf { it.lines.isNotEmpty() }?.let { return it }
        return runCatchingIo { lrclib(s, sec) }?.takeIf { it.lines.isNotEmpty() }
    }

    private suspend fun <R> runCatchingIo(f: suspend () -> R): R? = try { withContext(Dispatchers.IO) { f() } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private suspend fun ytLyrics(id: String): Lyrics? {
        val n = yt("next", JSONObject().put("videoId", id).put("playlistId", "RDAMVM$id").put("isAudioOnly", true))
        val b = all(n, "browseId").map { it.toString() }.firstOrNull { it.startsWith("MPLY") } ?: return null
        val l = yt("browse", JSONObject().put("browseId", b), app = true)
        val d = all(l, "timedLyricsData").firstOrNull() as? JSONArray ?: return null
        return Lyrics((0 until d.length()).mapNotNull { d.optJSONObject(it) }.map { LyricLine(it.getJSONObject("cueRange").getString("startTimeMilliseconds").toLong(), it.optString("lyricLine").trim()) },
            all(l, "sourceMessage").firstOrNull()?.toString().orEmpty())
    }

    private fun lrclib(s: Song, sec: Int): Lyrics? {
        fun e(t: String) = java.net.URLEncoder.encode(t, "UTF-8")
        val a = JSONArray(fetch("https://lrclib.net/api/search?track_name=${e(s.title.substringBefore(" ("))}&artist_name=${e(s.artist.substringBefore(","))}", "Vibe/1.0", null))
        val best = (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.isNull("syncedLyrics") && abs(it.optDouble("duration") - sec) <= 3 }
            .minByOrNull { abs(it.optDouble("duration") - sec) } ?: return null
        return Lyrics(Regex("""\[(\d+):(\d+(?:\.\d+)?)](.*)""").findAll(best.getString("syncedLyrics")).map { line(time(it.groupValues[1], it.groupValues[2]), it.groupValues[3].trim()) }.toList(), "Fonte: LRCLIB")
    }
    private fun time(m: String, s: String) = ((m.toInt() * 60 + s.toDouble()) * 1000).toLong()
    /** some lyrics bring the time of each word: <00:12.30>word */
    private fun line(ms: Long, t: String): LyricLine {
        val r = Regex("""<(\d+):(\d+(?:\.\d+)?)>"""); val marks = r.findAll(t).toList(); if (marks.isEmpty()) return LyricLine(ms, t)
        val out = StringBuilder(t.substring(0, marks[0].range.first)); val w = ArrayList<LyricWord>()
        marks.forEachIndexed { i, m -> val part = t.substring(m.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: t.length); if (part.isNotBlank()) { out.append(part); w += LyricWord(time(m.groupValues[1], m.groupValues[2]), out.trimEnd().length) } }
        return LyricLine(ms, out.toString().trimEnd(), if (w.size > 1) w else emptyList())
    }

    // ---------------- finding by a piece of the lyrics ----------------
    /** [line] = the words found in the lyrics of LRCLIB; null = YouTube Music brought it, and nobody confirmed the words */
    class ByWords(val song: Song, val line: String?)
    private fun bare(t: String) = norm(t).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex(" +"), " ").trim()
    suspend fun byWords(q: String): List<ByWords> = coroutineScope {
        if (TDemo.on) return@coroutineScope MDemo.all.take(4).mapIndexed { i, s -> ByWords(s, if (i < 2) "E o som atravessa a janela" else null) }
        val want = bare(q); val l = songs(q).take(12)
        l.mapIndexed { i, s -> async { val t = if (i < 8) runCatchingIo { plain(s) } else null
            val rows = t?.lines().orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
            // the piece may run over two lines
            val at = rows.indices.firstOrNull { k -> want in bare(rows[k]) || k + 1 < rows.size && want in bare(rows[k] + " " + rows[k + 1]) }
            ByWords(s, at?.let { k -> if (want in bare(rows[k])) rows[k] else rows[k] + " / " + rows[k + 1] }) } }.map { it.await() }.sortedBy { it.line == null }
    }
    private fun plain(s: Song): String? {
        fun e(t: String) = java.net.URLEncoder.encode(t, "UTF-8")
        val a = JSONArray(fetch("https://lrclib.net/api/search?track_name=${e(s.title.substringBefore(" ("))}&artist_name=${e(s.artist.substringBefore(","))}", "Vibe/1.0", null))
        return (0 until a.length()).firstNotNullOfOrNull { k -> a.getJSONObject(k).let { if (it.isNull("plainLyrics")) null else it.optString("plainLyrics") } }
    }

    // ---------------- what is about to come out ----------------
    @Serializable class Soon(val artist: String, val title: String, val kind: String, val day: String, val id: String)
    /** albums and singles with a date still to come, from MusicBrainz (open and free). Only what somebody registered there shows up */
    suspend fun soon(artists: List<String>): List<Soon> {
        val l = artists.map { it.replace(Regex("[\"\\\\]"), "").trim() }.filter { it.length > 1 }.distinctBy { it.lowercase() }.take(25); if (l.isEmpty()) return emptyList()
        if (TDemo.on) return listOf(Soon(l[0], "Depois da chuva", "Álbum", java.time.LocalDate.now().plusDays(12).toString(), "1"), Soon(l.last(), "Volta", "Single", java.time.LocalDate.now().plusDays(1).toString(), "2"))
        val t = java.time.LocalDate.now(); val q = "firstreleasedate:[${t.plusDays(1)} TO ${t.plusYears(1)}] AND (" + l.joinToString(" OR ") { "artistname:\"$it\"" } + ")"
        val r = withContext(Dispatchers.IO) { JSONObject(fetch("https://musicbrainz.org/ws/2/release-group?fmt=json&limit=50&query=" + java.net.URLEncoder.encode(q, "UTF-8"), "Vibe/1.0 ( https://github.com/eualexsantos1353-code/lumen-tube )", null)) }
        val names = l.map { bare(it) }.toSet(); val a = r.optJSONArray("release-groups") ?: return emptyList()
        return (0 until a.length()).mapNotNull { k -> val o = a.getJSONObject(k); val c = o.optJSONArray("artist-credit"); val who = (0 until (c?.length() ?: 0)).map { c!!.getJSONObject(it).optString("name") }
            val day = o.optString("first-release-date"); if (who.none { bare(it) in names } || day.length != 10 || day <= t.toString()) null
            else Soon(who.joinToString(", "), o.optString("title"), when (o.optString("primary-type")) { "Album" -> "Álbum"; "Single" -> "Single"; "EP" -> "EP"; else -> "Lançamento" }, day, o.optString("id")) }.distinctBy { it.artist + it.title }.sortedBy { it.day }
    }
}
