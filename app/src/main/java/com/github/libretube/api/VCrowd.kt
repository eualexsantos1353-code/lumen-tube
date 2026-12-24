package com.github.libretube.api

import android.content.Context
import android.widget.ImageView
import android.widget.TextView
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.sha256Sum
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.VOff
import com.github.libretube.music.V
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** VIBE: what other people say about a video: a plain title and picture (DeArrow) and how many didn't like it (Return YouTube Dislike) */
object VCrowd {
    class Face(val title: String?, val at: Double?) { var ok = false }
    private val NONE = Face(null, null)
    private val http by lazy { OkHttpClient.Builder().addInterceptor(VOff.gate).callTimeout(12, TimeUnit.SECONDS).build() }
    private val local by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_crowd", Context.MODE_PRIVATE) }
    private val faces = java.util.concurrent.ConcurrentHashMap<String, Face>()
    private val gate = Semaphore(4)
    private const val DAY = 86_400_000L

    /** null = the answer isn't on the phone yet */
    fun known(id: String): Face? = faces[id] ?: local.getString(id, null)?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o ->
        val f = Face(o.optString("t").ifEmpty { null }, if (o.has("s")) o.getDouble("s") else null)
        if (System.currentTimeMillis() - o.optLong("w") > if (f.title == null && f.at == null) DAY / 2 else 3 * DAY) null else f.also { x -> faces[id] = x }
    }
    suspend fun face(id: String): Face {
        known(id)?.let { return it }
        if (TDemo.on) return (TDemo.crowd(id)?.let { Face(it, null) } ?: NONE).also { faces[id] = it }
        if (id.length != 11 || VOff.on) return NONE
        return withContext(Dispatchers.IO) { gate.withPermit {
            known(id) ?: runCatching {
                // only the first letters of the code of the video are sent: the site doesn't know which one it is
                http.newCall(Request.Builder().url("https://sponsor.ajay.app/api/branding/" + id.sha256Sum().substring(0, 4)).build()).execute().use { r ->
                    if (r.code == 404) NONE else { if (!r.isSuccessful) error("HTTP ${r.code}"); read(JSONObject(r.body?.string().orEmpty()).optJSONObject(id)) }
                }
            }.getOrNull()?.also { f -> faces[id] = f
                if (local.all.size > 1500) local.edit().clear().apply()
                local.edit().putString(id, JSONObject().put("w", System.currentTimeMillis()).apply { f.title?.let { put("t", it) }; f.at?.let { put("s", it) } }.toString()).apply()
            } ?: NONE
        } }
    }
    /** the first of each list is the one to trust, when nobody voted it down; "original" means that the channel's own is fine */
    internal fun read(o: JSONObject?): Face {
        if (o == null) return NONE
        fun first(k: String) = o.optJSONArray(k)?.optJSONObject(0)?.takeIf { (it.optBoolean("locked") || it.optInt("votes") >= 0) && !it.optBoolean("original") }
        val t = first("titles")?.optString("title")?.replace(Regex("(^|\\s)>(?=\\S)"), "$1")?.trim()?.ifEmpty { null }
        val s = first("thumbnails")?.let { if (it.isNull("timestamp")) null else it.optDouble("timestamp").takeIf { d -> !d.isNaN() } }
        return if (t == null && s == null) NONE else Face(t, s)
    }

    /** the title and the picture of the community on a card, when they exist; the rest of the card is left alone */
    fun dress(i: StreamItem, title: TextView?, pic: ImageView?) {
        val id = i.url?.toID().orEmpty(); title?.tag = id; pic?.tag = id
        if (!V.clearTitle && !V.clearCover || i.isLive || id.length != 11 || (i.duration ?: 1) <= 0) return
        fun here() = (title?.tag ?: pic?.tag) == id
        fun put(f: Face) {
            if (V.clearTitle && f.title != null) title?.text = f.title
            if (V.clearCover && f.at != null && pic != null) { val u = cover(id, f.at)
                if (f.ok) ImageHelper.loadImage(u, pic)
                // the scene is made by the site when it is asked for: the picture only changes once it really exists
                else TState.scope.launch { val b = runCatching { ImageHelper.getImage(pic.context.applicationContext, u) }.getOrNull(); if (b != null && b.width > 40) { f.ok = true; if (here() && pic.tag == id) ImageHelper.loadImage(u, pic) } } }
        }
        val k = known(id)
        if (k != null) put(k) else TState.scope.launch { val f = face(id); if (f !== NONE && here()) put(f) }
    }
    fun cover(id: String, at: Double) = "https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID=$id&time=$at"

    private val votes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** estimate of how many didn't like it; null = there isn't one, and then nothing is shown */
    suspend fun dislikes(id: String): Long? {
        votes[id]?.let { return it.takeIf { n -> n > 0 } }
        if (TDemo.on) return if (id.endsWith("3")) null else 1_240L
        if (id.length != 11 || VOff.on) return null
        return withContext(Dispatchers.IO) { runCatching {
            http.newCall(Request.Builder().url("https://returnyoutubedislikeapi.com/votes?videoId=$id").header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}"); val o = JSONObject(r.body?.string().orEmpty()); if (o.optBoolean("deleted")) 0L else o.optLong("dislikes") }
        }.getOrNull() }?.also { if (votes.size > 300) votes.clear(); votes[id] = it }?.takeIf { it > 0 }
    }
}
