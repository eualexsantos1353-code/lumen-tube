package com.github.libretube.helpers

import android.content.Context
import com.github.libretube.R
import com.github.libretube.ui.tubio.tToast
import com.github.libretube.util.PlayingQueue
import com.github.libretube.extensions.toID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * LUMEN TUBIO: "Mandar pra TV". Same protocol the official YouTube app uses for "Conectar com código de TV"
 * (YouTube Lounge). Pair once with the code shown on the Lumen Tubio TV (Ajustes › Controle remoto), then any
 * video can be thrown to the TV. Only the screen id is stored (private prefs, not in backups).
 */
object TubioCast {
    private const val PREFS = "tubio_account"
    private const val KEY_SCREEN = "tubio_tv_screen_id"
    private const val KEY_NAME = "tubio_tv_name"
    private const val KEY_DEVICE = "tubio_tv_device_id"
    private const val BASE = "https://www.youtube.com/api/lounge"

    private val http = OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).callTimeout(20, TimeUnit.SECONDS).build()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun isPaired(c: Context) = prefs(c).getString(KEY_SCREEN, null) != null
    fun tvName(c: Context) = prefs(c).getString(KEY_NAME, null) ?: "TV"

    private fun form(url: String, vararg fields: Pair<String, String>, headers: Map<String, String> = emptyMap()): String {
        val body = FormBody.Builder().apply { fields.forEach { add(it.first, it.second) } }.build()
        val req = Request.Builder().url(url).post(body).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return text
        }
    }

    /** code typed by the user (12 digits shown on the TV) -> stores the screen */
    private suspend fun pair(c: Context, code: String) = withContext(Dispatchers.IO) {
        val digits = code.filter { it.isDigit() }
        val screen = JSONObject(form("$BASE/pairing/get_screen", "pairing_code" to digits)).getJSONObject("screen")
        prefs(c).edit()
            .putString(KEY_SCREEN, screen.getString("screenId"))
            .putString(KEY_NAME, screen.optString("name").ifBlank { "TV" })
            .apply()
    }

    private fun loungeToken(screenId: String): String {
        val json = JSONObject(form("$BASE/pairing/get_lounge_token_batch", "screen_ids" to screenId))
        return json.getJSONArray("screens").getJSONObject(0).getString("loungeToken")
    }

    /** opens a lounge session and sends setPlaylist(videoId) */
    private suspend fun play(c: Context, videoId: String, startSeconds: Long, after: List<String> = emptyList()) = withContext(Dispatchers.IO) {
        val p = prefs(c)
        val screenId = p.getString(KEY_SCREEN, null) ?: error("not paired")
        val device = p.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also {
            p.edit().putString(KEY_DEVICE, it).apply()
        }
        val token = loungeToken(screenId)
        val common = "VER=8&CVER=1&device=REMOTE_CONTROL&id=$device&name=Vibe&app=android-phone" +
            "&mdx-version=3&loungeIdToken=$token"
        val headers = mapOf("X-YouTube-LoungeId-Token" to token)

        val bind = form("$BASE/bc/bind?RID=1&$common", "count" to "0", headers = headers)
        val sid = Regex("\"c\",\"([^\"]+)\"").find(bind)?.groupValues?.get(1) ?: error("no session")
        val gsession = Regex("\"S\",\"([^\"]+)\"").find(bind)?.groupValues?.get(1) ?: error("no session")

        form(
            "$BASE/bc/bind?RID=2&SID=$sid&gsessionid=$gsession&$common",
            "count" to "1",
            "ofs" to "0",
            "req0__sc" to "setPlaylist",
            "req0_videoId" to videoId,
            "req0_videoIds" to (listOf(videoId) + after).distinct().take(40).joinToString(","),
            "req0_currentTime" to startSeconds.toString(),
            "req0_currentIndex" to "0",
            "req0_listId" to "",
            headers = headers
        )
    }

    // ---------------- UI ----------------

    /** cast button / chip: send what is playing, or manage the TV */
    fun openMenu(c: Context) {
        val current = PlayingQueue.getCurrent()?.url?.toID()
        if (!isPaired(c)) {
            askCode(c) { current?.let { send(c, it) } }
            return
        }
        com.github.libretube.ui.tubio.TTv.connected(c, tvName(c), buildList {
            if (current != null) add(Triple("play", "Mandar o vídeo que está tocando") { send(c, current) })
            add(Triple("tv", "Conectar outra TV") { askCode(c) {} })
            add(Triple("close", "Desconectar esta TV") {
                prefs(c).edit().remove(KEY_SCREEN).remove(KEY_NAME).apply()
                c.tToast("TV desconectada")
            })
        })
    }

    /** "⋯ › Mandar pra TV" on a video */
    fun send(c: Context, videoId: String, startSeconds: Long = 0, after: List<String> = emptyList(), done: () -> Unit = {}) {
        if (!isPaired(c)) {
            askCode(c) { send(c, videoId, startSeconds, after, done) }
            return
        }
        TubioAccount.scope.launch {
            val r = runCatching { play(c, videoId, startSeconds, after) }
            if (r.isSuccess) done() else android.util.Log.e("Vibe", "tv: ${r.exceptionOrNull()?.javaClass?.simpleName}")
            c.tToast(
                if (!r.isSuccess) "Não deu pra mandar pra TV. Ela está ligada com o Vibe da TV aberto?"
                else if (startSeconds > 5) "Continuando na TV a partir de ${com.github.libretube.ui.tubio.TFmt.time(startSeconds)}" else c.getString(R.string.tubio_tv_sent, tvName(c))
            )
        }
    }

    private fun askCode(c: Context, then: () -> Unit) =
        com.github.libretube.ui.tubio.TTv.code(c, { pair(c, it) }) {
            c.tToast(c.getString(R.string.tubio_tv_connected, tvName(c)))
            then()
        }
}
