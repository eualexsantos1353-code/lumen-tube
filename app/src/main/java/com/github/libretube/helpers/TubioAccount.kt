package com.github.libretube.helpers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * LUMEN TUBIO: "Entrar com código" — the same device sign-in the YouTube TV app (and Tubio/SmartTube) uses.
 * The user types a short code at youtube.com/activate; no password ever passes through the app.
 * Only the refresh token is kept, in the app's private preferences, and it is never shown or logged.
 */
object TubioAccount {
    /** sync keeps running when the user leaves the screen */
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

    /**
     * Saves the account's channels right away (name/photo when the answer has them). Channels saved without a name
     * get their details later, in the background, by the app's own subscriptions loader. Returns how many are new.
     */
    suspend fun saveChannels(channels: List<Channel>): Int = withContext(Dispatchers.IO) {
        val dao = com.github.libretube.db.DatabaseHolder.Database.localSubscriptionDao()
        val existing = dao.getAll().map { it.channelId }.toSet()
        val fresh = channels.filter { it.id !in existing }
        if (fresh.isNotEmpty()) {
            dao.insertAll(fresh.map {
                com.github.libretube.db.obj.LocalSubscription(
                    channelId = it.id,
                    name = it.name.ifEmpty { null },
                    avatar = if (it.name.isEmpty()) null else it.avatar
                )
            })
        }
        fresh.size
    }

    private const val KEY_REFRESH = "tubio_refresh_token"
    private const val KEY_CLIENT_ID = "tubio_client_id"
    private const val KEY_CLIENT_SECRET = "tubio_client_secret"
    private const val KEY_DEVICE_ID = "tubio_device_id"
    const val KEY_NAME = "tubio_account_name"
    const val KEY_AVATAR = "tubio_account_avatar"
    const val KEY_HANDLE = "tubio_account_handle"

    const val TV_UA = "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold " +
        "(unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) " +
        "com.amazon.firetv.youtube/22.3.r2.v66.0"
    const val TV_CLIENT_VERSION = "7.20260901.15.00"

    /** videos whose SABR stream came from the TV answer: the SABR client must introduce itself as the TV app */
    val sabrTvVideos: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private const val SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
    private const val GRANT_DEVICE = "http://oauth.net/grant_type/device/1.0"
    private val JSON = "application/json".toMediaType()

    private val http by lazy {
        OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    class DeviceCode(val deviceCode: String, val userCode: String, val url: String, val intervalSec: Int, val expiresInSec: Int)
    class Channel(val id: String, val name: String, val avatar: String?)

    /**
     * Account data lives in its own private file, kept out of the app's "Backup e restauração" export and out of
     * Android's automatic backup (res/xml/tubio_backup_rules.xml + tubio_data_extraction_rules.xml).
     */
    private const val PREFS_FILE = "tubio_account"
    private val store: android.content.SharedPreferences by lazy {
        val app = com.github.libretube.LibreTubeApp.instance
        val p = app.getSharedPreferences(PREFS_FILE, android.content.Context.MODE_PRIVATE)
        // move anything an older version left in the main settings (which the backup exports)
        val old = PreferenceHelper.settings
        // only the account's own keys: everything else (hidden videos, favorites, stats, switches) stays where it is
        val accountKeys = setOf(KEY_REFRESH, KEY_CLIENT_ID, KEY_CLIENT_SECRET, KEY_DEVICE_ID, KEY_NAME, KEY_AVATAR, KEY_HANDLE)
        val keys = old.all.keys.filter { it in accountKeys }
        if (keys.isNotEmpty()) {
            val e = p.edit()
            keys.forEach { k -> (old.all[k] as? String)?.let { e.putString(k, it) } }
            e.apply()
            old.edit().apply { keys.forEach { remove(it) } }.apply()
        }
        p
    }
    private fun read(key: String) = store.getString(key, "").orEmpty()
    private fun write(key: String, value: String) = store.edit().putString(key, value).apply()

    /** "Contar no histórico da conta" (Ajustes) */
    const val KEY_HISTORY = "tubio_send_history"

    val isLoggedIn: Boolean get() = read(KEY_REFRESH).isNotEmpty()
    val name: String get() = read(KEY_NAME)
    val avatar: String get() = read(KEY_AVATAR)
    val handle: String get() = read(KEY_HANDLE)

    fun logout() {
        cachedToken = null
        recsCache = emptyList()
        store.edit().remove(KEY_REFRESH).remove(KEY_NAME).remove(KEY_AVATAR).remove(KEY_HANDLE).apply()
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", TV_UA).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    private fun post(url: String, body: JSONObject, token: String? = null): JSONObject {
        val b = Request.Builder().url(url).header("User-Agent", TV_UA)
            .post(body.toString().toRequestBody(JSON))
        token?.let { b.header("Authorization", "Bearer $it") }
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", "HTTP ${r.code}") }
        }
    }

    /** client id/secret live in the TV app's base script, same as SmartTube reads them */
    private fun clientKeys(): Pair<String, String> {
        val cachedId = read(KEY_CLIENT_ID)
        val cachedSecret = read(KEY_CLIENT_SECRET)
        if (cachedId.isNotEmpty() && cachedSecret.isNotEmpty()) return cachedId to cachedSecret

        val page = get("https://www.youtube.com/tv")
        val src = Regex("id=\"base-js\" src=\"(.*?)\"").find(page)?.groupValues?.get(1)
            ?: Regex("\\.src = '(.*?m=base)'").find(page)?.groupValues?.get(1)
            ?: error("base script not found")
        val scriptUrl = if (src.startsWith("http")) src else "https://www.youtube.com$src"
        val js = get(scriptUrl)
        val m = Regex("clientId:\"([-\\w]+\\.apps\\.googleusercontent\\.com)\",\\n?[\$\\w]+:\"(\\w+)\"").find(js)
            ?: error("client keys not found")
        val (id, secret) = m.destructured
        write(KEY_CLIENT_ID, id)
        write(KEY_CLIENT_SECRET, secret)
        return id to secret
    }

    private fun deviceId(): String {
        val saved = read(KEY_DEVICE_ID)
        if (saved.isNotEmpty()) return saved
        return UUID.randomUUID().toString().also { write(KEY_DEVICE_ID, it) }
    }

    suspend fun requestCode(): DeviceCode = withContext(Dispatchers.IO) {
        val (id, _) = clientKeys()
        val res = post(
            "https://www.youtube.com/o/oauth2/device/code",
            JSONObject().put("client_id", id).put("device_id", deviceId()).put("model_name", "ytlr::").put("scope", SCOPE)
        )
        if (!res.has("user_code")) {
            // keys may have rotated: drop the cache so the next try reads them again
            write(KEY_CLIENT_ID, ""); write(KEY_CLIENT_SECRET, "")
            error(res.optString("error", "no code"))
        }
        DeviceCode(
            deviceCode = res.getString("device_code"),
            userCode = res.getString("user_code"),
            url = res.optString("verification_url", "https://www.youtube.com/activate"),
            intervalSec = res.optInt("interval", 5).coerceAtLeast(3),
            expiresInSec = res.optInt("expires_in", 1800)
        )
    }

    /** Polls until the user typed the code. Returns true when signed in, false when the code expired. */
    suspend fun waitForLogin(code: DeviceCode): Boolean = withContext(Dispatchers.IO) {
        val (id, secret) = clientKeys()
        val deadline = System.currentTimeMillis() + code.expiresInSec * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(code.intervalSec * 1000L)
            val res = post(
                "https://www.youtube.com/o/oauth2/token",
                JSONObject().put("code", code.deviceCode).put("client_id", id).put("client_secret", secret)
                    .put("grant_type", GRANT_DEVICE)
            )
            val refresh = res.optString("refresh_token")
            if (refresh.isNotEmpty()) {
                write(KEY_REFRESH, refresh)
                return@withContext true
            }
            when (res.optString("error")) {
                "authorization_pending", "slow_down", "" -> continue
                "expired_token", "access_denied" -> return@withContext false
            }
        }
        false
    }

    // access token kept in memory until shortly before it expires (avoids one refresh per request)
    @Volatile private var cachedToken: String? = null
    @Volatile private var cachedUntil = 0L

    @Synchronized
    fun accessToken(): String {
        val now = System.currentTimeMillis()
        cachedToken?.let { if (now < cachedUntil) return it }
        val (id, secret) = clientKeys()
        val res = post(
            "https://www.youtube.com/o/oauth2/token",
            JSONObject().put("refresh_token", read(KEY_REFRESH)).put("client_id", id)
                .put("client_secret", secret).put("grant_type", "refresh_token")
        )
        val token = res.optString("access_token").ifEmpty { error(res.optString("error", "no token")) }
        cachedToken = token
        cachedUntil = now + (res.optLong("expires_in", 3600) - 120).coerceAtLeast(60) * 1000
        return token
    }

    private fun tvBody(extra: JSONObject): JSONObject {
        val client = JSONObject().put("clientName", "TVHTML5").put("clientVersion", TV_CLIENT_VERSION)
            .put("hl", "pt").put("gl", "BR").put("userAgent", TV_UA).put("clientScreen", "WATCH")
            .put("tvAppInfo", JSONObject().put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION").put("zylonLeftNav", true))
            .put("webpSupport", false).put("animatedWebpSupport", true)
        val body = JSONObject().put("context", JSONObject().put("client", client))
        extra.keys().forEach { body.put(it, extra.get(it)) }
        return body
    }

    private fun text(o: JSONObject?): String {
        if (o == null) return ""
        o.optString("simpleText").takeIf { it.isNotEmpty() }?.let { return it }
        o.optString("content").takeIf { it.isNotEmpty() }?.let { return it }
        val runs = o.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
    }

    private fun lastThumb(arr: JSONArray?): String? {
        if (arr == null || arr.length() == 0) return null
        val url = arr.optJSONObject(arr.length() - 1)?.optString("url").orEmpty()
        return when {
            url.isEmpty() -> null
            url.startsWith("//") -> "https:$url"
            else -> url
        }
    }

    /** Name and photo of the signed-in account (shown on the "Eu" screen) */
    suspend fun refreshProfile() = withContext(Dispatchers.IO) {
        val token = accessToken()
        val res = post(
            "https://www.youtube.com/youtubei/v1/account/accounts_list",
            tvBody(JSONObject().put("accountReadMask", JSONObject().put("returnOwner", true).put("returnBrandAccounts", true))),
            token
        )
        val items = res.optJSONArray("contents")?.optJSONObject(0)
            ?.optJSONObject("accountSectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
            ?.optJSONObject("accountItemSectionRenderer")?.optJSONArray("contents") ?: return@withContext
        var chosen: JSONObject? = null
        for (i in 0 until items.length()) {
            val acc = items.optJSONObject(i)?.optJSONObject("accountItem") ?: continue
            if (chosen == null || acc.optBoolean("isSelected")) chosen = acc
        }
        chosen ?: return@withContext
        write(KEY_NAME, text(chosen.optJSONObject("accountName")))
        write(KEY_HANDLE, text(chosen.optJSONObject("channelHandle")))
        lastThumb(chosen.optJSONObject("accountPhoto")?.optJSONArray("thumbnails"))?.let { write(KEY_AVATAR, it) }
    }

    /**
     * Channels the account follows. The TV answer changes shape between app versions, so instead of one fixed path
     * the whole answer is scanned for channel links (browseId "UC…"), first with the TV client and then with the
     * web "channels" page as a fallback.
     */
    suspend fun subscribedChannels(): List<Channel> = withContext(Dispatchers.IO) {
        val token = accessToken()
        val found = LinkedHashMap<String, Channel>()
        val ownChannel = runCatching { ownChannelId(token) }.getOrNull()

        val tv = post("https://www.youtube.com/youtubei/v1/browse", tvBody(JSONObject().put("browseId", "FEsubscriptions")), token)
        collectChannels(tv, found)
        // TV "channels" page, then continuations if the list is long
        val tvChannels = post("https://www.youtube.com/youtubei/v1/browse", tvBody(JSONObject().put("browseId", "FEchannels")), token)
        collectChannels(tvChannels, found)
        var continuation = findContinuation(tvChannels)
        var pages = 0
        while (continuation != null && pages < 30) {
            val next = post("https://www.youtube.com/youtubei/v1/browse", tvBody(JSONObject().put("continuation", continuation)), token)
            val before = found.size
            collectChannels(next, found)
            continuation = findContinuation(next)?.takeIf { found.size > before }
            pages++
        }
        ownChannel?.let { found.remove(it) }
        found.values.toList()
    }

    private fun ownChannelId(token: String): String? {
        val res = post(
            "https://www.youtube.com/youtubei/v1/account/accounts_list",
            tvBody(JSONObject().put("accountReadMask", JSONObject().put("returnOwner", true))),
            token
        )
        val ids = LinkedHashMap<String, Channel>()
        collectChannels(res, ids)
        return ids.keys.firstOrNull()
    }

    private fun collectChannels(node: Any?, out: MutableMap<String, Channel>) {
        when (node) {
            is JSONObject -> {
                // a renderer that has both a channel link and a title/thumbnail (tabRenderer, tileRenderer, …)
                val endpoint = node.optJSONObject("endpoint") ?: node.optJSONObject("navigationEndpoint")
                    ?: node.optJSONObject("onSelectCommand")
                val ownId = endpoint?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                if (ownId.startsWith("UC") && ownId.length == 24) {
                    val title = node.opt("title").let { if (it is JSONObject) text(it) else (it as? String).orEmpty() }
                        .ifEmpty { text(node.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")?.optJSONObject("title")) }
                    val thumb = lastThumb(node.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                        ?: lastThumb(node.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
                            ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                    val old = out[ownId]
                    if (old == null || (old.name.isEmpty() && title.isNotEmpty())) out[ownId] = Channel(ownId, title, thumb ?: old?.avatar)
                }
                val id = node.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                if (id.startsWith("UC") && id.length == 24 && id !in out) {
                    out[id] = Channel(id, "", null)
                }
                node.keys().forEach { collectChannels(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectChannels(node.opt(i), out)
        }
    }

    private fun findContinuation(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("nextContinuationData")?.optString("continuation")?.takeIf { it.isNotEmpty() }?.let { return it }
                node.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotEmpty() }?.let { return it }
                for (k in node.keys()) findContinuation(node.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findContinuation(node.opt(i))?.let { return it }
        }
        return null
    }

    // ---------------- recommendations ("Pra você") ----------------

    private class Shelf(val title: String, val items: Map<String, com.github.libretube.api.obj.StreamItem>, val more: String?)

    @Volatile private var recsCache: List<com.github.libretube.api.obj.StreamItem> = emptyList()
    @Volatile private var recsAt = 0L

    /**
     * The account's own YouTube home, in YouTube's order (it is already ranked for this account): the
     * "Recomendados" shelf with its continuation, then the topic shelves YouTube made for the account
     * ("Grand Theft Auto", "Ciências e mais"…) taking turns, so that no single topic takes over.
     * Kept for a while, so that going back to Início neither flashes nor asks again.
     */
    suspend fun homeRecommendations(force: Boolean = false): List<com.github.libretube.api.obj.StreamItem> = withContext(Dispatchers.IO) {
        if (!force && recsCache.isNotEmpty() && System.currentTimeMillis() - recsAt < 20 * 60_000L) return@withContext recsCache
        val token = accessToken()
        fun browse(key: String, value: String) =
            post("https://www.youtube.com/youtubei/v1/browse", tvBody(JSONObject().put(key, value)), token)

        val home = browse("browseId", "default")
        val shelves = mutableListOf<Shelf>()
        collectShelves(home, shelves)
        // the next page of the whole home (not the "see more" of a single shelf)
        sectionContinuation(home)?.let { c -> runCatching { collectShelves(browse("continuation", c), shelves) } }

        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        if (shelves.isEmpty()) {
            collectVideos(home, out)
        } else {
            val first = shelves.firstOrNull { it.title.contains("recomendad", true) && !it.title.contains("rie", true) } ?: shelves.first()
            out.putAll(first.items)
            var next = first.more
            var pages = 0
            while (next != null && out.size < 60 && pages < 5) {
                val res = runCatching { browse("continuation", next!!) }.getOrNull() ?: break
                val before = out.size
                collectVideos(res, out)
                if (out.size == before) break
                next = findContinuation(res)
                pages++
            }
            // shelves the user already has elsewhere in the app, or that aren't recommendations
            val skip = Regex("(?i)(assistir mais tarde|watch later|playlist|shorts|s[ée]ries recomend|assistir novamente|watch it again)")
            val topics = shelves.filter { it !== first && !skip.containsMatchIn(it.title) }.map { it.items.entries.toList() }
            for (i in 0 until (topics.maxOfOrNull { it.size } ?: 0)) {
                topics.forEach { t -> t.getOrNull(i)?.let { (k, v) -> out.putIfAbsent(k, v) } }
            }
        }
        out.values.filter { !it.isShort }.also { if (it.isNotEmpty()) { recsCache = it; recsAt = System.currentTimeMillis() } }
    }

    /** "A seguir" for this account (same list the TV app shows next to the video) */
    suspend fun related(videoId: String): List<com.github.libretube.api.obj.StreamItem> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        collectVideos(post("https://www.youtube.com/youtubei/v1/next", tvBody(JSONObject().put("videoId", videoId)), accessToken()), out)
        out.remove("/watch?v=$videoId")
        TubioHidden.filter(out.values.filter { !it.isShort }).take(30)
    }

    private fun collectShelves(node: Any?, out: MutableList<Shelf>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("shelfRenderer")?.let { shelf ->
                    val items = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
                    collectVideos(shelf, items)
                    val row = shelf.optJSONObject("content")?.optJSONObject("horizontalListRenderer")
                    if (items.isNotEmpty()) out += Shelf(shelfTitle(shelf), items, findContinuation(row?.optJSONArray("continuations") ?: shelf))
                }
                node.keys().forEach { if (it != "shelfRenderer") collectShelves(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectShelves(node.opt(i), out)
        }
    }

    private fun sectionContinuation(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("sectionListRenderer")?.optJSONArray("continuations")?.let { c -> findContinuation(c)?.let { return it } }
                for (k in node.keys()) sectionContinuation(node.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) sectionContinuation(node.opt(i))?.let { return it }
        }
        return null
    }

    /** first non-empty "title" inside the shelf's header (its place changes between versions) */
    private fun shelfTitle(shelf: JSONObject): String {
        fun find(node: Any?): String? {
            when (node) {
                is JSONObject -> {
                    text(node.optJSONObject("title")).ifEmpty { node.opt("title") as? String ?: "" }
                        .trim().takeIf { it.isNotEmpty() }?.let { return it }
                    for (k in node.keys()) find(node.opt(k))?.let { return it }
                }
                is JSONArray -> for (i in 0 until node.length()) find(node.opt(i))?.let { return it }
            }
            return null
        }
        return find(shelf.opt("headerRenderer") ?: shelf.opt("header")) ?: text(shelf.optJSONObject("title"))
    }

    private fun parseDuration(text: String): Long? {
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0L) { acc, p -> acc * 60 + p }
    }

    private fun collectVideos(node: Any?, out: MutableMap<String, com.github.libretube.api.obj.StreamItem>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("tileRenderer")?.let { tile -> tileToItem(tile)?.let { if (it.url!! !in out) { out[it.url!!] = it; rememberFeedback(it.url!!, tile) } } }
                node.optJSONObject("lockupViewModel")?.let { l -> lockupToItem(l)?.let { if (it.url!! !in out) { out[it.url!!] = it; rememberFeedback(it.url!!, l) } } }
                node.keys().forEach { if (it != "tileRenderer" && it != "lockupViewModel") collectVideos(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectVideos(node.opt(i), out)
        }
    }

    private fun tileToItem(tile: JSONObject): com.github.libretube.api.obj.StreamItem? {
        val videoId = tile.optJSONObject("onSelectCommand")?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
        if (videoId.length != 11) return null // channels, playlists, Shorts shelves without a video
        val meta = tile.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")
        val title = text(meta?.optJSONObject("title"))
        // each "line" holds pieces like channel, views, date
        val lines = mutableListOf<String>()
        meta?.optJSONArray("lines")?.let { arr ->
            for (i in 0 until arr.length()) {
                val items = arr.optJSONObject(i)?.optJSONObject("lineRenderer")?.optJSONArray("items") ?: continue
                val pieces = (0 until items.length()).mapNotNull { j ->
                    text(items.optJSONObject(j)?.optJSONObject("lineItemRenderer")?.optJSONObject("text")).trim()
                        .takeIf { it.isNotEmpty() && it != "•" }
                }
                if (pieces.isNotEmpty()) lines += pieces.joinToString(" · ")
            }
        }
        val header = tile.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
        val thumb = lastThumb(header?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        var duration: Long? = null
        var live = false
        header?.optJSONArray("thumbnailOverlays")?.let { ov ->
            for (i in 0 until ov.length()) {
                ov.optJSONObject(i)?.optJSONObject("thumbnailOverlayResumePlaybackRenderer")?.optInt("percentDurationWatched", -1)
                    ?.takeIf { it >= 0 }?.let { progress[videoId] = it }
                val ts = ov.optJSONObject(i)?.optJSONObject("thumbnailOverlayTimeStatusRenderer") ?: continue
                if (ts.optString("style") == "LIVE") live = true
                parseDuration(text(ts.optJSONObject("text")))?.let { duration = it }
            }
        }
        if (duration == null && !live) return null // no length and not live = premiere/scheduled: can't play yet
        val isShort = tile.optString("contentType").contains("SHORT", ignoreCase = true) ||
            tile.optString("style").contains("SHORTS", ignoreCase = true)
        return com.github.libretube.api.obj.StreamItem(
            url = "/watch?v=$videoId",
            type = "stream",
            title = title,
            thumbnail = thumb,
            uploaderName = lines.joinToString(" · ").ifEmpty { null },
            uploaderUrl = findChannelId(tile)?.let { "/channel/$it" },
            duration = if (live) -1L else duration,
            isShort = isShort
        )
    }

    // ---------------- history ----------------
    private val reported = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    val historyEnabled: Boolean get() = PreferenceHelper.getBoolean(KEY_HISTORY, true)

    /**
     * Same reports the TV app sends while you watch, so the video lands in the account's history and the
     * recommendations learn from it. Called once per video, only after ~30s watched. Failures are silent.
     */
    fun reportWatched(videoId: String, positionSec: Long, lengthSec: Long, allowed: Boolean = historyEnabled) {
        if (!isLoggedIn || !allowed || !reported.add(videoId)) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val token = accessToken()
                val player = post("https://www.youtube.com/youtubei/v1/player", tvBody(JSONObject().put("videoId", videoId)), token)
                val tracking = player.optJSONObject("playbackTracking") ?: error("no tracking")
                val playback = tracking.optJSONObject("videostatsPlaybackUrl")?.optString("baseUrl").orEmpty()
                val watchtime = tracking.optJSONObject("videostatsWatchtimeUrl")?.optString("baseUrl").orEmpty()
                if (playback.isEmpty()) error("no playback url")
                val cpnChars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
                val cpn = (1..16).map { cpnChars.random() }.joinToString("")
                val len = lengthSec.coerceAtLeast(1)
                ping("$playback&ver=2&cpn=$cpn&cmt=0&len=$len", token)
                if (watchtime.isNotEmpty()) {
                    ping("$watchtime&ver=2&cpn=$cpn&st=0&et=$positionSec&cmt=$positionSec&len=$len&state=playing&final=1", token)
                }
            }.onFailure {
                reported.remove(videoId)
                android.util.Log.e("TubioHistory", "report failed: ${it.javaClass.simpleName}")
            }
        }
    }

    private fun ping(url: String, token: String) {
        val req = Request.Builder().url(url).header("User-Agent", TV_UA).header("Authorization", "Bearer $token").build()
        http.newCall(req).execute().close()
    }

    /** newer YouTube "lockup" cards (same fields as SmartTube's LockupItem) */
    private fun lockupToItem(l: JSONObject): com.github.libretube.api.obj.StreamItem? {
        val type = l.optString("contentType")
        if (type.contains("PLAYLIST") || type.contains("CHANNEL")) return null
        val videoId = l.optJSONObject("rendererContext")?.optJSONObject("commandContext")?.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")?.optJSONObject("watchEndpoint")?.optString("videoId")
            ?.takeIf { it.length == 11 } ?: l.optString("contentId").takeIf { it.length == 11 } ?: return null
        val meta = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = text(meta?.optJSONObject("title"))
        val rows = meta?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        val lines = mutableListOf<String>()
        if (rows != null) for (i in 0 until rows.length()) {
            val parts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
            val p = (0 until parts.length()).mapNotNull { j -> text(parts.optJSONObject(j)?.optJSONObject("text")).trim().takeIf { it.isNotEmpty() } }
            if (p.isNotEmpty()) lines += p.joinToString(" · ")
        }
        val tv = l.optJSONObject("contentImage")?.let {
            it.optJSONObject("thumbnailViewModel")
                ?: it.optJSONObject("collectionThumbnailViewModel")?.optJSONObject("primaryThumbnail")?.optJSONObject("thumbnailViewModel")
        }
        val thumb = lastThumb(tv?.optJSONObject("image")?.optJSONArray("sources"))
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        var duration: Long? = null
        var live = false
        tv?.optJSONArray("overlays")?.let { ov ->
            for (i in 0 until ov.length()) {
                val o = ov.optJSONObject(i) ?: continue
                o.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONObject("progressBar")
                    ?.optJSONObject("thumbnailOverlayProgressBarViewModel")?.optInt("startPercent", -1)
                    ?.takeIf { it >= 0 }?.let { progress[videoId] = it }
                val badges = o.optJSONObject("thumbnailOverlayBadgeViewModel")?.optJSONArray("thumbnailBadges")
                    ?: o.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONArray("badges") ?: continue
                for (j in 0 until badges.length()) {
                    val bvm = badges.optJSONObject(j)?.optJSONObject("thumbnailBadgeViewModel") ?: continue
                    if (bvm.optString("badgeStyle").contains("LIVE")) live = true
                    parseDuration(bvm.optString("text"))?.let { duration = it }
                }
            }
        }
        if (duration == null && !live) return null // premiere/scheduled
        return com.github.libretube.api.obj.StreamItem(
            url = "/watch?v=$videoId",
            type = "stream",
            title = title,
            thumbnail = thumb,
            uploaderName = lines.joinToString(" · ").ifEmpty { null },
            uploaderUrl = findChannelId(l)?.let { "/channel/$it" },
            duration = if (live) -1L else duration,
            isShort = type.contains("SHORT")
        )
    }

    // ---------------- playback with the account (TV client) ----------------

    /** "Tocar com a sua conta" (Ajustes). Off = always the anonymous NewPipe engine. */
    const val KEY_AUTH_PLAYBACK = "tubio_auth_playback"
    val authPlaybackEnabled: Boolean get() = isLoggedIn && PreferenceHelper.getBoolean(KEY_AUTH_PLAYBACK, true)

    /**
     * Asks YouTube for the video as the signed-in TV app does. Returns the raw player answer (formats + details),
     * or throws when YouTube refuses. Stream URLs still need [deobfuscate] before playing.
     */
    /**
     * Player answer for [videoId], trying in order: the TV app with the account (SABR), then the VR app (no
     * account). If all fail, the error lists why each one failed.
     */
    /** YouTube is asking the account's TV way for a proof that only its own app makes: until then the other ways come first */
    private var tvRefusedKept: Long? = null
    val tvRefused get() = System.currentTimeMillis() < (tvRefusedKept ?: PreferenceHelper.getLong("vibe_tv_refused", 0L).also { tvRefusedKept = it })
    /** kept for half a day, also when the app is closed: the songs after this one already begin by the way that plays */
    fun refuseTv() { if (tvRefused) return; val t = System.currentTimeMillis() + 12 * 3_600_000L; tvRefusedKept = t; PreferenceHelper.putLong("vibe_tv_refused", t) }

    /** the sound of an answer really opens up to its end. A link that stops after the first minute doesn't serve */
    private fun opens(videoId: String, res: JSONObject, ua: String): Boolean = runCatching {
        val f = res.optJSONObject("streamingData")!!.optJSONArray("adaptiveFormats")!!; val a = (0 until f.length()).map { f.getJSONObject(it) }.filter { it.optString("mimeType").startsWith("audio") }.maxByOrNull { it.optInt("bitrate") }!!
        val u = deobfuscate(videoId, a)!!; val n = a.optString("contentLength").toLong()
        http.newCall(Request.Builder().url(u).header("User-Agent", ua).header("Range", "bytes=${(n - 1024).coerceAtLeast(0)}-${n - 1}").build()).execute().use { it.code == 206 }
    }.getOrDefault(false)

    /** [links]: only answers with plain links that open to the end, without the TV app */
    fun tvPlayer(videoId: String, links: Boolean = false): JSONObject {
        val token = runCatching { accessToken() }.getOrNull()
        val errors = mutableListOf<String>(); var liveNow = false
        // must come from the TV's own player script (the website's number makes the server refuse the links)
        val sts = runCatching { TubioTvPlayer.current().sts }.onFailure { errors += "player TV: ${it.message}" }.getOrNull()

        fun attempt(name: String, client: JSONObject, ua: String, auth: Boolean, extraCtx: JSONObject? = null, withSts: Boolean = true, linksOnly: Boolean = false): JSONObject? {
            if (auth && token == null) { errors += "$name: sem login"; return null }
            val ctx = JSONObject().put("client", client)
            extraCtx?.keys()?.forEach { ctx.put(it, extraCtx.get(it)) }
            val body = JSONObject().put("context", ctx).put("videoId", videoId)
                .put("racyCheckOk", true).put("contentCheckOk", true)
            if (withSts && sts != null) {
                body.put("playbackContext", JSONObject().put("contentPlaybackContext",
                    JSONObject().put("signatureTimestamp", sts).put("html5Preference", "HTML5_PREF_WANTS")))
            }
            val res = runCatching { postAs(ua, "https://www.youtube.com/youtubei/v1/player", body, if (auth) token else null) }
                .getOrElse { errors += "$name: ${it.javaClass.simpleName}"; return null }
            val status = res.optJSONObject("playabilityStatus")
            if (status?.optString("status") != "OK") {
                errors += "$name: ${status?.optString("status")} ${status?.optString("reason")?.take(40).orEmpty()}".trim()
                return null
            }
            val formats = res.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            val usable = formats != null && (0 until formats.length()).any { i ->
                val fm = formats.optJSONObject(i)
                fm != null && (fm.has("url") || fm.has("signatureCipher") || fm.has("cipher"))
            }
            val sabr = !res.optJSONObject("streamingData")?.optString("serverAbrStreamingUrl").isNullOrEmpty() &&
                ustreamerConfig(res) != null && name == "TV" && !linksOnly
            // a live stream needs its own list (HLS or DASH): the loose pieces can't be played one by one. The answer doesn't
            // always say it is live; its pieces do: each has a target length and no index
            val sd = res.optJSONObject("streamingData"); val details = res.optJSONObject("videoDetails")
            val pieces = formats != null && (0 until formats.length()).any { i -> (formats.optJSONObject(i)?.optDouble("targetDurationSec", 0.0) ?: 0.0) > 0 }
            val live = details?.optBoolean("isLive") == true || pieces
            if (live) {
                liveNow = true
                val why = lists(name, ua, sd)
                if (sd?.optString("hlsManifestUrl").isNullOrEmpty() && sd?.optString("dashManifestUrl").isNullOrEmpty()) {
                    // no list: with the account's TV app the pieces themselves can be asked for (see VLive)
                    if (name == "TV" && !sd?.optString("serverAbrStreamingUrl").isNullOrEmpty() && ustreamerConfig(res) != null && formats != null) return res.put("_tubioClient", name).put("_tubioLive", true).put("_tubioPieces", true)
                    errors += "$name: ao vivo, $why"; return null
                }
                return res.put("_tubioClient", name).put("_tubioLive", true)
            }
            if (!usable && !sabr && res.optJSONObject("streamingData")?.optString("hlsManifestUrl").isNullOrEmpty() && sd?.optString("dashManifestUrl").isNullOrEmpty()) {
                errors += "$name: sem links (SABR)"
                return null
            }
            if (links && !(usable && opens(videoId, res, ua))) { errors += "$name: link recusado"; return null }
            return res.put("_tubioClient", name)
        }

        val tv = JSONObject().put("clientName", "TVHTML5").put("clientVersion", TV_CLIENT_VERSION)
            .put("hl", "pt").put("gl", "BR").put("userAgent", TV_UA).put("clientScreen", "WATCH")
            .put("tvAppInfo", JSONObject().put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION").put("zylonLeftNav", true))
        if (!links) attempt("TV", tv, TV_UA, auth = true)?.let { return it }
        // the same TV app in its older version (still gets plain links and lists), with the account and as a Samsung TV without it;
        // then the Apple headset app, which needs neither script nor extra proof
        fun others(): JSONObject? {
            val oldUa = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
            val old = JSONObject().put("clientName", "TVHTML5").put("clientVersion", "5.20260707").put("userAgent", oldUa).put("hl", "pt").put("gl", "BR")
            attempt("TV antiga", old, oldUa, auth = true, linksOnly = true)?.let { return it }
            val samUa = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"
            val sam = JSONObject(old.toString()).put("userAgent", samUa).put("deviceMake", "Samsung").put("deviceModel", "UKS9800").put("osName", "Tizen").put("osVersion", "2.4.0")
            attempt("TV Samsung", sam, samUa, auth = false, linksOnly = true)?.let { return it }
            val visUa = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
            val vis = JSONObject().put("clientName", "VISIONOS").put("clientVersion", "1.02").put("deviceMake", "Apple").put("deviceModel", "RealityDevice17,1")
                .put("osName", "visionOS").put("osVersion", "26.5.23O471").put("userAgent", visUa).put("hl", "pt").put("gl", "BR")
            return attempt("visionOS", vis, visUa, auth = false, withSts = false)
        }
        if (liveNow) {
            others()?.let { return it }
            // last: its list may stop after some seconds
            val iosUa = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
            val ios = JSONObject().put("clientName", "IOS").put("clientVersion", "21.26.4").put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone").put("osVersion", "18.3.2.22D82").put("userAgent", iosUa).put("hl", "pt").put("gl", "BR")
            attempt("iOS", ios, iosUa, auth = false, withSts = false)?.let { return it }
            error("conta: " + errors.joinToString(" | "))
        }

        val vrUa = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        val vr = JSONObject().put("clientName", "ANDROID_VR").put("clientVersion", "1.62.27")
            .put("deviceMake", "Oculus").put("deviceModel", "Quest 3").put("androidSdkVersion", 32)
            .put("osName", "Android").put("osVersion", "12L").put("userAgent", vrUa).put("hl", "pt").put("gl", "BR")
        attempt("VR", vr, vrUa, auth = false, withSts = false)?.let { return it }
        // the first answer may not have come at all: it can still be a live stream
        others()?.let { return it }

        error("conta: " + errors.joinToString(" | "))
    }

    /** leaves in [sd] only the lists of a live stream that really open, ready to play. @return why the others don't */
    private fun lists(name: String, ua: String, sd: JSONObject?): String {
        val why = mutableListOf<String>()
        fun get(u: String): Pair<Int, String> = http.newCall(Request.Builder().url(u).header("User-Agent", ua).build()).execute().use { r -> r.code to if (r.isSuccessful) r.body.string() else "" }
        for (k in listOf("hlsManifestUrl", "dashManifestUrl")) {
            val raw = sd?.optString(k).orEmpty(); val kind = k.take(4).removeSuffix("M").uppercase()
            if (raw.isEmpty()) { why += "sem $kind"; continue }
            val r = runCatching {
                val u = if (name.startsWith("TV")) TubioTvPlayer.solveList(raw) else raw
                val (code, body) = get(u); if (code != 200) error("lista $code")
                if (k.startsWith("hls")) body.lines().firstOrNull { it.startsWith("http") }?.let { v -> val c = get(v).first; if (c != 200) error("qualidade $c") }
                u
            }
            r.onSuccess { sd?.put(k, it) }.onFailure { sd?.remove(k); why += "$kind ${it.message?.takeIf { m -> m.length < 40 && "http" !in m } ?: it.javaClass.simpleName}" }
        }
        return why.joinToString(", ")
    }

    private fun postAs(ua: String, url: String, body: JSONObject, token: String?): JSONObject {
        val b = Request.Builder().url(url).header("User-Agent", ua)
            .post(body.toString().toRequestBody(JSON))
        token?.let { b.header("Authorization", "Bearer $it") }
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("playabilityStatus", JSONObject().put("status", "HTTP ${r.code}")) }
        }
    }

    /** signatureCipher + "n" throttling, same as NewPipe does for its own streams */
    fun deobfuscate(videoId: String, format: JSONObject): String? {
        var url = format.optString("url")
        if (url.isEmpty()) {
            val cipher = format.optString("signatureCipher").ifEmpty { format.optString("cipher") }
            if (cipher.isEmpty()) return null
            val params = cipher.split("&").associate {
                val i = it.indexOf('=')
                if (i < 0) it to "" else it.substring(0, i) to java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }
            val base = params["url"] ?: return null
            val sig = org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                .deobfuscateSignature(videoId, params["s"] ?: return null)
            url = base + "&" + (params["sp"] ?: "signature") + "=" + java.net.URLEncoder.encode(sig, "UTF-8")
        }
        if (url.contains("c=ANDROID_VR")) return url // app links don't use the web "n" parameter
        return org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
            .getUrlWithThrottlingParameterDeobfuscated(videoId, url)
    }

    // ---------------- "Não tenho interesse" / "Não recomendar o canal" ----------------
    /** videoId -> (not interested token, don't recommend channel token), taken from each card's own menu */
    private val feedback = java.util.concurrent.ConcurrentHashMap<String, Pair<String?, String?>>()

    private fun findToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("feedbackEndpoint")?.optString("feedbackToken")?.takeIf { it.isNotEmpty() }?.let { return it }
                for (k in node.keys()) findToken(node.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findToken(node.opt(i))?.let { return it }
        }
        return null
    }

    private fun rememberFeedback(url: String, card: JSONObject) {
        var notInterested: String? = null
        var channel: String? = null
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val label = (node.opt("text") ?: node.opt("title"))?.let { if (it is JSONObject) text(it) else it.toString() }.orEmpty().lowercase()
                    if (label.isNotEmpty() && (label.length < 60)) {
                        val token = node.keys().asSequence().filter { it != "text" && it != "title" }.mapNotNull { findToken(node.opt(it)) }.firstOrNull()
                        if (token != null) {
                            if (("canal" in label || "channel" in label) && channel == null) channel = token
                            else if (("interesse" in label || "interest" in label) && notInterested == null) notInterested = token
                        }
                    }
                    node.keys().forEach { walk(node.opt(it)) }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(card)
        if (notInterested != null || channel != null) feedback[url.substringAfter("v=")] = notInterested to channel
    }

    /** Tells YouTube (only when the card came from the account and carried the option). Silent on failure. */
    fun sendFeedback(videoId: String, channel: Boolean) {
        if (!isLoggedIn) return
        val tokens = feedback[videoId] ?: return
        val token = (if (channel) tokens.second else tokens.first) ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                post("https://www.youtube.com/youtubei/v1/feedback",
                    tvBody(JSONObject().put("feedbackTokens", JSONArray().put(token)).put("isFeedbackTokenUnencrypted", false).put("shouldMerge", false)),
                    accessToken())
            }.onFailure { android.util.Log.e("TubioFeedback", "failed: ${it.javaClass.simpleName}") }
        }
    }

    // ---------------- account playlists + "Assistir mais tarde" (read only) ----------------
    class AccountPlaylist(val browseId: String, val title: String, val thumb: String?, val sub: String)

    /** the answer of a browse request, or the reason why there is none (never the token or the raw answer) */
    private fun browseOrThrow(body: JSONObject, token: String): JSONObject {
        val res = post("https://www.youtube.com/youtubei/v1/browse", tvBody(body), token)
        res.opt("error")?.let { e ->
            error("YouTube recusou: " + ((e as? JSONObject)?.let { it.optString("status").ifEmpty { "erro ${it.optInt("code")}" } } ?: e.toString()))
        }
        return res
    }

    /** the last list read was longer than what is asked for */
    @Volatile var cut = false; private set
    private suspend fun browseVideos(browseId: String, token: String, maxPages: Int = 6): List<com.github.libretube.api.obj.StreamItem> {
        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        var res = browseOrThrow(JSONObject().put("browseId", browseId), token)
        collectVideos(res, out)
        var pages = 0
        while (pages < maxPages) {
            val c = findContinuation(res) ?: break
            res = post("https://www.youtube.com/youtubei/v1/browse", tvBody(JSONObject().put("continuation", c)), token)
            val before = out.size
            collectVideos(res, out)
            if (out.size == before) break
            pages++
        }
        cut = maxPages > 6 && pages >= maxPages && findContinuation(res) != null
        return out.values.toList()
    }

    /**
     * The videos of a playlist of the account. The playlist page comes first; when it brings nothing, the same list
     * is asked the way the TV app does when it plays it. Throws with the reason when none of the two could be read.
     */
    private suspend fun playlistItems(id: String): List<com.github.libretube.api.obj.StreamItem> {
        val token = accessToken()
        val page = runCatching { browseVideos("VL$id", token, maxPages = 10) }
        page.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        val res = post("https://www.youtube.com/youtubei/v1/next", tvBody(JSONObject().put("playlistId", id)), token)
        val panel = panelOf(res)
        collectPanel(panel, out)
        if (out.isEmpty()) collectVideos(panel, out)
        if (out.isEmpty()) {
            page.exceptionOrNull()?.let { throw it }
            // something came but none of it could be read: say so instead of showing an empty list
            val cards = Regex("\"videoId\"").findAll(panel?.toString().orEmpty()).count()
            if (cards > 0) error("a lista veio num formato novo ($cards)")
        }
        return out.values.toList()
    }

    /** the list being played inside a watch page (never the suggestions beside it) */
    private fun panelOf(node: Any?): JSONObject? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("playlist")?.let { p -> if (p.has("contents") || p.has("playlist")) return p }
                node.optJSONObject("playlistPanelRenderer")?.let { return it }
                for (k in node.keys()) panelOf(node.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) panelOf(node.opt(i))?.let { return it }
        }
        return null
    }

    private fun collectPanel(node: Any?, out: MutableMap<String, com.github.libretube.api.obj.StreamItem>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("playlistPanelVideoRenderer")?.let { v ->
                    val id = v.optString("videoId")
                    val length = parseDuration(text(v.optJSONObject("lengthText")))
                    if (id.length == 11 && length != null) out.putIfAbsent("/watch?v=$id", com.github.libretube.api.obj.StreamItem(
                        url = "/watch?v=$id", type = "stream", title = text(v.optJSONObject("title")),
                        thumbnail = lastThumb(v.optJSONObject("thumbnail")?.optJSONArray("thumbnails")) ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                        uploaderName = text(v.optJSONObject("shortBylineText") ?: v.optJSONObject("longBylineText")).ifEmpty { null },
                        uploaderUrl = findChannelId(v)?.let { "/channel/$it" }, duration = length
                    ))
                    return
                }
                node.keys().forEach { collectPanel(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectPanel(node.opt(i), out)
        }
    }

    suspend fun watchLater(): List<com.github.libretube.api.obj.StreamItem> = withContext(Dispatchers.IO) { playlistItems("WL") }

    /** what was liked in the account; only read, a like given in this app stays on the phone */
    suspend fun likedVideos(): List<com.github.libretube.api.obj.StreamItem> = withContext(Dispatchers.IO) { playlistItems("LL") }

    /** playlist behind a card: on TV it usually opens as "watch" with a playlist id, sometimes as a "VL…" page */
    private fun playlistId(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val id = node.optJSONObject("watchEndpoint")?.optString("playlistId")?.ifEmpty { null }
                    ?: node.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId")?.ifEmpty { null }
                    ?: node.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("VL") }?.removePrefix("VL")
                if (id != null) return id
                for (k in node.keys()) playlistId(node.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) playlistId(node.opt(i))?.let { return it }
        }
        return null
    }

    /** the account's own and saved playlists, read when they are opened; nothing is written */
    suspend fun accountPlaylists(): List<AccountPlaylist> = withContext(Dispatchers.IO) {
        val token = accessToken()
        val found = LinkedHashMap<String, AccountPlaylist>()
        fun add(card: JSONObject, title: String, sub: String, thumb: String?) {
            val id = playlistId(card.opt("onSelectCommand")) ?: playlistId(card.opt("rendererContext")) ?: playlistId(card.opt("navigationEndpoint"))
                ?: card.optString("contentId").removePrefix("VL").takeIf { it.length > 12 && !it.startsWith("UC") }
                ?: playlistId(card.opt("menu")) ?: playlistId(card.opt("onLongPressCommand"))
            // "Assistir mais tarde" has its own place; liked videos and mixes are not playlists of the user
            if (id == null || title.isEmpty() || id == "WL" || id == "LL" || id.startsWith("RD")) return
            found.putIfAbsent(id, AccountPlaylist("VL$id", title, thumb, sub))
        }
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> node.keys().forEach { k ->
                    val o = node.optJSONObject(k)
                    if (k == "tileRenderer" && o != null) {
                        val m = o.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")
                        val sub = m?.optJSONArray("lines")?.let { l ->
                            (0 until l.length()).flatMap { i ->
                                val it2 = l.optJSONObject(i)?.optJSONObject("lineRenderer")?.optJSONArray("items")
                                if (it2 == null) emptyList() else (0 until it2.length()).map { j -> text(it2.optJSONObject(j)?.optJSONObject("lineItemRenderer")?.optJSONObject("text")).trim() }
                            }.filter { it.isNotEmpty() && it != "•" }.joinToString(" · ")
                        }.orEmpty()
                        val h = o.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
                        add(o, text(m?.optJSONObject("title")), sub, lastThumb(h?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")))
                    } else if (k == "lockupViewModel" && o != null) {
                        val m = o.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                        val image = o.optJSONObject("contentImage")?.let {
                            it.optJSONObject("thumbnailViewModel")
                                ?: it.optJSONObject("collectionThumbnailViewModel")?.optJSONObject("primaryThumbnail")?.optJSONObject("thumbnailViewModel")
                        }
                        add(o, text(m?.optJSONObject("title")), "", lastThumb(image?.optJSONObject("image")?.optJSONArray("sources")))
                    } else walk(node.opt(k))
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        var res = browseOrThrow(JSONObject().put("browseId", "FEplaylist_aggregation"), token)
        walk(res)
        for (page in 0 until 4) {
            val before = found.size
            val c = findContinuation(res) ?: break
            res = runCatching { browseOrThrow(JSONObject().put("continuation", c), token) }.getOrNull() ?: break
            walk(res)
            if (found.size == before) break
        }
        found.values.toList()
    }

    // ---------------- Música: library and shelves of the account, only read ----------------
    /** kind: song, album, artist or playlist; [id] is the video or the page that opens it */
    class MusicTile(val kind: String, val id: String, val title: String, val lines: List<String>, val thumb: String?, val sec: Int)

    private fun musicTile(tile: JSONObject): MusicTile? {
        val select = tile.optJSONObject("onSelectCommand")
        val page = select?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
        val list = playlistId(select)
        val video = select?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
        val content = tile.optString("contentId")
        val (kind, id) = when {
            page.startsWith("MPSP") -> "podcast" to "VL" + page.removePrefix("MPSP")
            page.startsWith("MPRE") -> "album" to page
            page.startsWith("UC") -> "artist" to page
            page.startsWith("MPLAUC") -> "artist" to page.removePrefix("MPLA")
            list != null && list.startsWith("OLAK") -> "album" to "VL$list"
            video.length == 11 && !tile.optString("contentType").contains("PLAYLIST") -> "song" to video
            list != null && !list.startsWith("RD") && list != "WL" && list != "LM" && list != "LL" -> "playlist" to "VL$list"
            content.startsWith("UC") -> "artist" to content
            else -> return null
        }
        val m = tile.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")
        val title = text(m?.optJSONObject("title")).ifEmpty { return null }
        val lines = m?.optJSONArray("lines")?.let { l ->
            (0 until l.length()).flatMap { i ->
                val it2 = l.optJSONObject(i)?.optJSONObject("lineRenderer")?.optJSONArray("items")
                if (it2 == null) emptyList() else (0 until it2.length()).map { j -> text(it2.optJSONObject(j)?.optJSONObject("lineItemRenderer")?.optJSONObject("text")).trim() }
            }.filter { it.isNotEmpty() && it != "•" }
        }.orEmpty()
        val h = tile.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
        var sec = 0
        h?.optJSONArray("thumbnailOverlays")?.let { ov -> for (i in 0 until ov.length()) ov.optJSONObject(i)?.optJSONObject("thumbnailOverlayTimeStatusRenderer")?.let { t -> parseDuration(text(t.optJSONObject("text")))?.let { sec = it.toInt() } } }
        return MusicTile(kind, id, title, lines, lastThumb(h?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))?.replace(Regex("=w\\d+-h\\d+"), "=w544-h544"), sec)
    }

    private fun musicTiles(node: Any?, out: MutableMap<String, MusicTile>) {
        when (node) {
            is JSONObject -> node.keys().forEach { k ->
                val o = node.optJSONObject(k)
                if (k == "tileRenderer" && o != null) musicTile(o)?.let { out.putIfAbsent(it.kind + it.id, it) } else musicTiles(node.opt(k), out)
            }
            is JSONArray -> for (i in 0 until node.length()) musicTiles(node.opt(i), out)
        }
    }

    private fun nodes(node: Any?, key: String, out: MutableList<JSONObject> = mutableListOf()): List<JSONObject> {
        when (node) {
            is JSONObject -> node.keys().forEach { k -> node.optJSONObject(k)?.takeIf { k == key }?.let { out += it }; nodes(node.opt(k), key, out) }
            is JSONArray -> for (i in 0 until node.length()) nodes(node.opt(i), key, out)
        }
        return out
    }

    /** "Clipes recomendados", "Reproduzida recentemente", "Seus artistas favoritos"… with YouTube's own names */
    suspend fun musicShelves(): List<Pair<String, List<MusicTile>>> = withContext(Dispatchers.IO) {
        nodes(browseOrThrow(JSONObject().put("browseId", "FEtopics_music"), accessToken()), "shelfRenderer").mapNotNull { s ->
            val m = LinkedHashMap<String, MusicTile>().also { musicTiles(s, it) }
            shelfTitle(s).takeIf { it.isNotEmpty() && m.isNotEmpty() }?.let { it to m.values.toList() }
        }
    }

    /** tabs of the YouTube Music library (Playlists, Álbuns, Artistas…) -> what each one holds */
    suspend fun musicLibrary(more: Int = 0, want: Set<String> = setOf("Playlists", "Álbuns", "Artistas")): Map<String, List<MusicTile>> = withContext(Dispatchers.IO) {
        val token = accessToken()
        val res = browseOrThrow(JSONObject().put("browseId", "FEmusic_library_landing"), token)
        val out = LinkedHashMap<String, List<MusicTile>>()
        for (tab in nodes(res, "tabRenderer")) {
            val name = tab.optString("title")
            if (name !in want) continue
            val m = LinkedHashMap<String, MusicTile>().also { musicTiles(tab.opt("content"), it) }
            var from: Any? = tab.opt("content")
            if (m.isEmpty()) {
                val e = nodes(tab.opt("endpoint"), "browseEndpoint").firstOrNull() ?: continue
                val body = JSONObject().put("browseId", e.optString("browseId"))
                e.optString("params").takeIf { it.isNotEmpty() }?.let { body.put("params", it) }
                from = runCatching { browseOrThrow(body, token) }.getOrNull() ?: continue
                musicTiles(from, m)
            }
            for (page in 0 until more) {
                val before = m.size
                val c = findContinuation(from) ?: break
                from = runCatching { browseOrThrow(JSONObject().put("continuation", c), token) }.getOrNull() ?: break
                musicTiles(from, m)
                if (m.size == before) break
            }
            out[name] = m.values.toList()
        }
        if (out.isEmpty() && "Podcasts" !in want) { // the answer came without tabs: sort by what each card is
            val m = LinkedHashMap<String, MusicTile>().also { musicTiles(res, it) }
            m.values.groupBy { it.kind }.forEach { (k, l) -> mapOf("playlist" to "Playlists", "album" to "Álbuns", "artist" to "Artistas")[k]?.let { out[it] = l } }
        }
        out
    }

    /** songs of an account page (a playlist, "Músicas que gostei"), even when a card comes without its length */
    suspend fun musicSongs(browseId: String): List<MusicTile> = withContext(Dispatchers.IO) {
        val token = accessToken()
        val m = LinkedHashMap<String, MusicTile>()
        var res = browseOrThrow(JSONObject().put("browseId", browseId), token)
        musicTiles(res, m)
        for (page in 0 until 10) {
            val before = m.size
            val c = findContinuation(res) ?: break
            res = runCatching { browseOrThrow(JSONObject().put("continuation", c), token) }.getOrNull() ?: break
            musicTiles(res, m)
            if (m.size == before) break
        }
        m.values.filter { it.kind == "song" }
    }

    suspend fun playlistVideos(browseId: String) = withContext(Dispatchers.IO) { playlistItems(browseId.removePrefix("VL")) }

    /** Copies "Assistir mais tarde" of the account into the app's own (adds only what is missing) */
    suspend fun syncPlaylists(context: android.content.Context): Int = withContext(Dispatchers.IO) {
        var added = 0
        suspend fun fill(name: String, items: List<com.github.libretube.api.obj.StreamItem>) {
            if (items.isEmpty()) return
            var id = com.github.libretube.api.PlaylistsHelper.getPlaylists().firstOrNull { it.name == name }?.id
            if (id == null) {
                com.github.libretube.api.PlaylistsHelper.createPlaylist(name)
                id = com.github.libretube.api.PlaylistsHelper.getPlaylists().firstOrNull { it.name == name }?.id ?: return
            }
            val existing = runCatching {
                com.github.libretube.api.PlaylistsHelper.getPlaylist(id, com.github.libretube.enums.PlaylistType.PRIVATE)
                    .relatedStreams.mapNotNull { it.url?.substringAfter("v=") }.toSet()
            }.getOrDefault(emptySet())
            val missing = items.filter { it.url?.substringAfter("v=") !in existing }
            if (missing.isNotEmpty()) {
                com.github.libretube.api.PlaylistsHelper.addToPlaylist(id, *missing.toTypedArray())
                added += missing.size
            }
        }
        runCatching { fill(context.getString(com.github.libretube.R.string.tubio_watch_later), watchLater()) }
        // the other playlists of the account are read when "Suas playlists" is opened, not copied
        added
    }

    // ---------------- continue on this phone what you started elsewhere ----------------
    /** videoId -> % watched, from the progress bar YouTube draws on each card */
    val progress = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Account history items started but not finished (on the TV, the PC, the official app…) */
    suspend fun continueWatching(): List<com.github.libretube.api.obj.StreamItem> = withContext(Dispatchers.IO) {
        browseVideos("FEhistory", accessToken(), maxPages = 1)
            .filter { val p = progress[it.url!!.substringAfter("v=")] ?: 0; p in 3..94 }
            .take(15)
            .also { items ->
                // resume where you stopped: seed the local position when this phone has none yet
                val dao = com.github.libretube.db.DatabaseHolder.Database.watchPositionDao()
                items.forEach { item ->
                    val id = item.url!!.substringAfter("v=")
                    val len = item.duration ?: 0
                    if (len > 1 && runCatching { dao.findById(id) }.getOrNull() == null) {
                        runCatching { dao.insert(com.github.libretube.db.obj.WatchPosition(id, len * 1000 * (progress[id] ?: 0) / 100)) }
                    }
                }
            }
    }

    /** first channel id (UC…) found inside a card: its menu / channel button points to the uploader */
    private fun findChannelId(node: Any?, depth: Int = 0): String? {
        if (depth > 14) return null
        when (node) {
            is JSONObject -> {
                node.optString("browseId").takeIf { it.startsWith("UC") && it.length == 24 }?.let { return it }
                for (k in node.keys()) findChannelId(node.opt(k), depth + 1)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findChannelId(node.opt(i), depth + 1)?.let { return it }
        }
        return null
    }

    /** SABR playback config from a player answer (URL-safe base64, as the SABR client decodes it) */
    fun ustreamerConfig(res: JSONObject): String? =
        res.optJSONObject("playerConfig")?.optJSONObject("mediaCommonConfig")
            ?.optJSONObject("mediaUstreamerRequestConfig")?.optString("videoPlaybackUstreamerConfig")
            ?.takeIf { it.isNotEmpty() }?.replace('+', '-')?.replace('/', '_')

    /** SABR server link with its "n" solved by the TV player script; without that the server answers 403 */
    fun sabrUrl(res: JSONObject): String? =
        res.optJSONObject("streamingData")?.optString("serverAbrStreamingUrl")?.takeIf { it.isNotEmpty() }
            ?.let { TubioTvPlayer.solveUrl(it) }

    /** title / channel / thumbnail when the player answer has no details (public oEmbed, no bot check) */
    fun oembed(videoId: String): JSONObject? = runCatching {
        JSONObject(get("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$videoId"))
    }.getOrNull()

    /** YouTube's own news page for Brazil (public, no login). Empty when YouTube doesn't answer: the category then isn't shown. */
    suspend fun news(): List<com.github.libretube.api.obj.StreamItem> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("browseId", "FEnews_destination")
            .put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", "2.20250925.01.00").put("hl", "pt").put("gl", "BR")))
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36")
            .post(body.toString().toRequestBody(JSON)).build()
        val res = http.newCall(req).execute().use { r -> JSONObject(r.body?.string().orEmpty()) }
        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("lockupViewModel")?.let { l -> lockupToItem(l)?.let { out.putIfAbsent(it.url!!, it) } }
                    (node.optJSONObject("videoRenderer") ?: node.optJSONObject("gridVideoRenderer"))?.let { v -> webVideo(v)?.let { out.putIfAbsent(it.url!!, it) } }
                    node.keys().forEach { walk(node.opt(it)) }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(res)
        TubioHidden.filter(out.values.toList()).take(40)
    }

    /** what is live now in a page of the website (public, no login) */
    private fun livesOf(path: String, extra: JSONObject): List<com.github.libretube.api.obj.StreamItem> {
        val body = extra.put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", "2.20250925.01.00").put("hl", "pt").put("gl", "BR")))
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/$path?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36")
            .post(body.toString().toRequestBody(JSON)).build()
        val res = http.newCall(req).execute().use { r -> JSONObject(r.body?.string().orEmpty()) }
        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("lockupViewModel")?.let { l -> lockupToItem(l)?.let { out.putIfAbsent(it.url!!, it) } }
                    (node.optJSONObject("videoRenderer") ?: node.optJSONObject("gridVideoRenderer"))?.let { v -> webVideo(v)?.let { out.putIfAbsent(it.url!!, it) } }
                    node.keys().forEach { walk(node.opt(it)) }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(res); return out.values.filter { it.isLive }
    }
    /** YouTube's own "Ao vivo" filter of the search */
    fun liveSearch(q: String) = livesOf("search", JSONObject().put("query", q).put("params", "EgJAAQ=="))
    /** the "Ao vivo" tab of a channel */
    fun liveOf(channelId: String) = livesOf("browse", JSONObject().put("browseId", channelId).put("params", "EgdzdHJlYW1z8gYECgJ6AA=="))
    /** what the followed channels of the account have live, in one request (only reads) */
    suspend fun liveFollowing(): List<com.github.libretube.api.obj.StreamItem> {
        val out = LinkedHashMap<String, com.github.libretube.api.obj.StreamItem>()
        collectVideos(browseOrThrow(JSONObject().put("browseId", "FEsubscriptions"), accessToken()), out)
        return out.values.filter { it.isLive }
    }

    private fun webVideo(v: JSONObject): com.github.libretube.api.obj.StreamItem? {
        val id = v.optString("videoId").takeIf { it.length == 11 } ?: return null
        val channel = text(v.optJSONObject("ownerText") ?: v.optJSONObject("shortBylineText") ?: v.optJSONObject("longBylineText"))
        val live = v.optJSONArray("badges")?.toString()?.contains("LIVE") == true || v.optJSONArray("thumbnailOverlays")?.toString()?.contains("\"style\":\"LIVE\"") == true
        val meta = listOf(channel, text(v.optJSONObject("viewCountText")), text(v.optJSONObject("publishedTimeText"))).filter { it.isNotEmpty() }
        return com.github.libretube.api.obj.StreamItem(
            url = "/watch?v=$id", type = "stream", title = text(v.optJSONObject("title")),
            thumbnail = lastThumb(v.optJSONObject("thumbnail")?.optJSONArray("thumbnails")) ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            uploaderName = meta.joinToString(" · "), uploaderUrl = findChannelId(v)?.let { "/channel/$it" },
            uploaderAvatar = null, duration = if (live) -1L else parseDuration(text(v.optJSONObject("lengthText"))) ?: return null
        )
    }

    /** public data of the watch page (no login, nothing of the account is sent) */
    fun webNext(videoId: String): JSONObject {
        val body = JSONObject().put("videoId", videoId).put("contentCheckOk", true).put("racyCheckOk", true)
            .put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", "2.20250925.01.00").put("hl", "pt").put("gl", "BR")))
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36")
            .header("X-YouTube-Client-Name", "1").header("X-YouTube-Client-Version", "2.20250925.01.00")
            .post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r -> return JSONObject(com.github.libretube.util.YtPt.read(r.body?.string().orEmpty())) }
    }

    fun warmUpPlayback() {
        scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(5_000) // let the app open first
            if (authPlaybackEnabled) TubioTvPlayer.warmUp()
        }
    }
}
