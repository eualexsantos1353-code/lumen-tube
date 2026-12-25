package com.github.libretube.tv

import android.content.Context
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.helpers.VPeople
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * VIBE for TV: the other end of "Mandar pra TV" of the phone. It is the same open door that the YouTube apps use between phone and TV:
 * the TV asks for a code, the phone types it once, and after that the phone's orders arrive here. No account goes through it.
 */
object TvLink {
    private const val BASE = "https://www.youtube.com/api/lounge"
    private val prefs get() = LibreTubeApp.instance.getSharedPreferences(VPeople.FILE, Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build(); private val long = OkHttpClient.Builder().readTimeout(70, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO); private var job: Job? = null; private var call: okhttp3.Call? = null; private var act: TvActivity? = null
    private val name get() = "Vibe da TV"
    private val device get() = prefs.getString("link_device", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("link_device", it).apply() }

    private fun send(url: String, vararg f: Pair<String, String>?): String = http.newCall(Request.Builder().url(url).apply { if (f.isNotEmpty()) post(FormBody.Builder().apply { f.filterNotNull().forEach { add(it.first, it.second) } }.build()) }.build()).execute().use { r -> val t = r.body.string(); if (!r.isSuccessful) error("HTTP ${r.code}"); t }
    private class Screen(val id: String, val secret: String?)
    private fun screen(): Screen { val old = prefs.getString("link_screen", null); if (old != null) return Screen(old, prefs.getString("link_secret", null))
        val o = JSONObject(send("$BASE/pairing/generate_screen_id?enable_screen_id_secret_generation=true")); val s = Screen(o.getString("screenId"), o.optString("screenIdSecret").ifEmpty { null }); prefs.edit().putString("link_screen", s.id).putString("link_secret", s.secret).commit(); return s }
    private fun token(s: Screen) = JSONObject(send("$BASE/pairing/get_lounge_token_batch", "screen_ids" to s.id)).getJSONArray("screens").getJSONObject(0).getString("loungeToken")

    suspend fun code(): String = withContext(Dispatchers.IO) { val s = screen(); val r = send("$BASE/pairing/get_pairing_code?ctx=pair", "lounge_token" to token(s), "screen_id" to s.id, s.secret?.let { "screenIdSecret" to it }, "enforce_screen_id_secret_validation" to "true", "screen_name" to name, "access_type" to "permanent", "app" to "lb-v4", "device_id" to device, "qr" to "1")
        val d = Regex("\\d{9,15}").find(r)?.value ?: error("sem código"); prefs.edit().putBoolean("link_on", true).apply(); withContext(Dispatchers.Main) { act?.let { start(it) } }; d.chunked(3).joinToString(" ") }

    /** only listens after a code was asked for once: a TV that never used it doesn't keep a line open */
    fun start(a: TvActivity) { act = a; if (job?.isActive == true || TDemo.on || !prefs.getBoolean("link_on", false)) return
        job = scope.launch { var bad = 0; while (isActive) { val ok = runCatching { listen() }.onFailure { android.util.Log.w("VibeTV", "celular: ${it.javaClass.simpleName} ${it.message?.take(60)}") }.isSuccess; bad = if (ok) 0 else (bad + 1).coerceAtMost(8); delay(1500L + bad * 4000L) } } }
    fun stop() { job?.cancel(); job = null; runCatching { call?.cancel() }; call = null; act = null }

    private var sid = ""; private var gs = ""; private var tok = ""; private var ofs = 0
    private fun url(s: Screen, rid: String) = "$BASE/bc/bind?device=LOUNGE_SCREEN&theme=cl&capabilities=dsp%2Cmic%2Cdpa&enforce_screen_id_secret_validation=true&mdxVersion=2&VER=8&v=2&t=1&app=lb-v4&AID=42&zx=xxxxxxxxxxxx&RID=$rid".toHttpUrl().newBuilder().addQueryParameter("name", name).addQueryParameter("id", device).addQueryParameter("loungeIdToken", tok).apply { s.secret?.let { addQueryParameter("screenIdSecret", it) } }
    private fun listen() {
        val s = screen(); tok = token(s); val first = send(url(s, "1337").build().toString(), "count" to "0")
        sid = Regex("\"c\",\\s*\"([^\"]+)\"").find(first)?.groupValues?.get(1) ?: error("sem sessão"); gs = Regex("\"S\",\\s*\"([^\"]+)\"").find(first)?.groupValues?.get(1) ?: error("sem sessão")
        val c = long.newCall(Request.Builder().url(url(s, "rpc").addQueryParameter("CI", "0").addQueryParameter("SID", sid).addQueryParameter("gsessionid", gs).build()).build()); call = c
        c.execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}"); val src = r.body.source()
            // each message comes after its size, in bytes
            while (true) { val n = src.readUtf8Line() ?: break; val size = n.trim().toLongOrNull() ?: continue; val t = src.readString(size, Charsets.UTF_8); runCatching { JSONArray(t) }.getOrNull()?.let { l -> for (i in 0 until l.length()) { val m = l.optJSONArray(i)?.optJSONArray(1) ?: continue; order(m.optString(0), m.optJSONObject(1)) } } } }
    }
    private fun post(cmd: String, vararg f: Pair<String, String>) { val s = runCatching { screen() }.getOrNull() ?: return; if (sid.isEmpty()) return; scope.launch { runCatching { send(url(s, "1337").addQueryParameter("SID", sid).addQueryParameter("gsessionid", gs).build().toString(), "count" to "1", "ofs" to "${ofs++}", "req0__sc" to cmd, *f.map { "req0_" + it.first to it.second }.toTypedArray()) } } }
    /** tells the phone what is on the TV */
    fun now(v: TvVideo?) { if (v == null) post("nowPlaying") else post("nowPlaying", "videoId" to v.nowId, "currentTime" to "${v.pos}", "duration" to "${v.length}", "state" to if (v.playing) "1" else "2", "loadedTime" to "0", "seekableStartTime" to "0", "seekableEndTime" to "${v.length}", "cpn" to "foo") }

    private fun order(k: String, o: JSONObject?) { scope.launch(Dispatchers.Main) { val a = act ?: return@launch; if (!a.front) return@launch; val v = a.top as? TvVideo
        when (k) {
            "setPlaylist", "updatePlaylist" -> { val id = o?.optString("videoId").orEmpty(); if (id.length != 11 || k == "updatePlaylist" && v != null) return@launch; val at = o?.optString("currentTime")?.toDoubleOrNull()?.toLong() ?: 0; val rest = o?.optString("videoIds").orEmpty().split(",").filter { it.length == 11 }.dropWhile { it != id }.drop(1).map { bare(it) }; came(a, id, at, rest) }
            "play" -> v?.play(); "pause" -> v?.pause(); "stopVideo" -> if (v != null) a.pop(v); "next" -> v?.next(false); "previous" -> v?.seekTo(0); "seekTo" -> o?.optString("newTime")?.toDoubleOrNull()?.let { v?.seekTo(it.toLong()) }
            "getNowPlaying" -> now(v); "remoteConnected" -> {}
        }
        if (k in listOf("play", "pause", "seekTo", "setPlaylist")) { delay(1200); now(a.top as? TvVideo) } } }
    private fun bare(id: String) = StreamItem(url = "/watch?v=$id", type = StreamItem.TYPE_STREAM, title = "", thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg", uploaderName = "")
    /** as in the drawing: a card at the right asks, and goes on by itself when nobody touches the remote */
    private suspend fun came(a: TvActivity, id: String, at: Long, rest: List<StreamItem>) {
        val x = withContext(Dispatchers.IO) { com.github.libretube.helpers.TubioAccount.oembed(id) }; val i = bare(id).copy(title = x?.optString("title").orEmpty().ifEmpty { "Vídeo do celular" }, uploaderName = x?.optString("author_name").orEmpty())
        while (a.top is TvAsk || a.top is TvPanel) a.pop()
        a.push(TvAsk(a, "tv", i.title.orEmpty(), if (at > 5) "Veio do seu celular, parado em ${TFmt.time(at)}" else "Veio do seu celular", "Continuar aqui", { a.video(i, at, rest) }, "Agora não", i.thumbnail, 6) {})
    }
}
