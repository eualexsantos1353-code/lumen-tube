package com.github.libretube.helpers

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.github.libretube.R
import com.github.libretube.util.PlayingQueue
import com.github.libretube.extensions.toID
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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

    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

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
    private suspend fun play(c: Context, videoId: String, startSeconds: Long) = withContext(Dispatchers.IO) {
        val p = prefs(c)
        val screenId = p.getString(KEY_SCREEN, null) ?: error("not paired")
        val device = p.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also {
            p.edit().putString(KEY_DEVICE, it).apply()
        }
        val token = loungeToken(screenId)
        val common = "VER=8&CVER=1&device=REMOTE_CONTROL&id=$device&name=Lumen%20Tubio&app=android-phone" +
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
            "req0_videoIds" to videoId,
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
        val items = buildList {
            if (current != null) add(c.getString(R.string.tubio_tv_send_current))
            add(c.getString(R.string.tubio_tv_change))
            add(c.getString(R.string.tubio_tv_forget))
        }
        MaterialAlertDialogBuilder(c)
            .setTitle(c.getString(R.string.tubio_tv_connected, tvName(c)))
            .setItems(items.toTypedArray()) { _, which ->
                when (items[which]) {
                    c.getString(R.string.tubio_tv_send_current) -> send(c, current!!)
                    c.getString(R.string.tubio_tv_change) -> askCode(c) {}
                    else -> prefs(c).edit().remove(KEY_SCREEN).remove(KEY_NAME).apply()
                }
            }
            .show()
    }

    /** "⋯ › Mandar pra TV" on a video */
    fun send(c: Context, videoId: String, startSeconds: Long = 0) {
        if (!isPaired(c)) {
            askCode(c) { send(c, videoId, startSeconds) }
            return
        }
        TubioAccount.scope.launch {
            val r = runCatching { play(c, videoId, startSeconds) }
            Toast.makeText(
                c,
                if (r.isSuccess) c.getString(R.string.tubio_tv_sent, tvName(c))
                else c.getString(R.string.tubio_tv_failed, r.exceptionOrNull()?.message ?: ""),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun askCode(c: Context, then: () -> Unit) {
        val input = EditText(c).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "000 000 000 000"
        }
        val pad = (20 * c.resources.displayMetrics.density).toInt()
        val box = FrameLayout(c).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        MaterialAlertDialogBuilder(c)
            .setTitle(R.string.tubio_tv_pair_title)
            .setMessage(R.string.tubio_tv_pair_help)
            .setView(box)
            .setPositiveButton(R.string.tubio_tv_pair_ok) { _, _ ->
                TubioAccount.scope.launch {
                    val r = runCatching { pair(c, input.text.toString()) }
                    if (r.isSuccess) {
                        Toast.makeText(c, c.getString(R.string.tubio_tv_connected, tvName(c)), Toast.LENGTH_SHORT).show()
                        then()
                    } else {
                        Toast.makeText(c, R.string.tubio_tv_pair_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
