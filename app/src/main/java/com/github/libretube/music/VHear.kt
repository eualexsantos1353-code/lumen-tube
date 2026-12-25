package com.github.libretube.music

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

@Serializable data class VHeard(val title: String, val artist: String, val art: String? = null, val song: Song? = null, val at: Long = 0)

/**
 * VIBE: "Que música é essa?". The microphone listens for up to 12 seconds, the phone makes a print of the sound and asks Shazam who
 * it is. The recording never leaves the phone and isn't kept. It is not an official service: it may stop answering one day.
 */
object VHear {
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build() }
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs by lazy { com.github.libretube.LibreTubeApp.instance.getSharedPreferences("vibe_heard", Context.MODE_PRIVATE) }
    var past: List<VHeard>
        get() = runCatching { json.decodeFromString<List<VHeard>>(prefs.getString("l", "[]")!!) }.getOrDefault(emptyList())
        private set(v) { prefs.edit().putString("l", json.encodeToString(v)).apply() }
    fun forget() { past = emptyList() }
    fun allowed(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private const val RATE = 16_000
    private class Busy(m: String) : Exception(m)

    /** null = nobody knows this song */
    @SuppressLint("MissingPermission")
    suspend fun listen(level: (Float) -> Unit): VHeard? = withContext(Dispatchers.IO) {
        if (TDemo.on) { check(); delay(2500); return@withContext VHeard(MDemo.all[4].title, MDemo.all[4].artist, MDemo.all[4].art) }
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("O microfone não abriu. Vê se outro app está usando") }
        val all = ShortArray(RATE * 12); var n = 0; var heard = 0; var found: VHeard? = null; var wrong: Exception? = null
        try {
            r.startRecording(); val b = ShortArray(1600)
            coroutineScope {
                val asks = ArrayList<Job>()
                while (isActive && n < all.size && found == null) {
                    val k = r.read(b, 0, minOf(b.size, all.size - n)); if (k <= 0) error("O microfone parou")
                    System.arraycopy(b, 0, all, n, k); n += k; var top = 0; for (i in 0 until k) top = maxOf(top, kotlin.math.abs(b[i].toInt())); heard = maxOf(heard, top); level(top / 32768f)
                    // asks with 4 s, and again with more of it while there is no answer
                    val sec = n / RATE.toFloat()
                    if (sec >= listOf(4f, 7.5f, 11.8f).getOrElse(asks.size) { 99f } && asks.none { it.isActive }) { val piece = all.copyOf(n); asks += launch { try { ask(piece)?.let { found = it }; wrong = null } catch (e: CancellationException) { throw e } catch (e: Exception) { wrong = e } } }
                }
                if (found == null) asks.forEach { it.join() }
                asks.forEach { it.cancel() }
            }
        } finally { runCatching { r.stop() }; r.release() }
        if (found == null && heard < 250) error("Não ouvi nada. Chega o celular mais perto do som")
        if (found == null) wrong?.let { Log.w("VibeHear", "não respondeu: ${it.message?.take(80)}"); error(if (it is Busy) it.message!! else "O serviço não respondeu agora. Confere a internet e tenta de novo") }
        found
    }
    private fun ask(pcm: ShortArray): VHeard? {
        val now = System.currentTimeMillis()
        val body = JSONObject().put("geolocation", JSONObject().put("altitude", 0).put("latitude", 0).put("longitude", 0)).put("timestamp", now).put("timezone", "America/Sao_Paulo")
            .put("signature", JSONObject().put("samplems", pcm.size * 1000L / RATE).put("timestamp", now).put("uri", VPrint.of(pcm)))
        val u = "https://amp.shazam.com/discovery/v5/pt/BR/android/-/tag/${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"
        val t = http.newCall(Request.Builder().url(u).header("User-Agent", System.getProperty("http.agent") ?: "Dalvik/2.1.0 (Linux; U; Android)").header("Content-Language", "pt_BR").post(body.toString().toRequestBody("application/json".toMediaType())).build()).execute().use { r ->
            if (r.code == 404) return null
            if (r.code == 429) throw Busy("Muitas buscas seguidas. Espera um pouco e tenta de novo")
            if (!r.isSuccessful) error("HTTP ${r.code}"); r.body.string() }
        val x = JSONObject(t).optJSONObject("track") ?: return null; val i = x.optJSONObject("images")
        return VHeard(x.optString("title"), x.optString("subtitle"), i?.optString("coverarthq")?.ifEmpty { null } ?: i?.optString("coverart")?.ifEmpty { null }).takeIf { it.title.isNotBlank() }
    }
    /** the same sound always gives the same print (value known from SongRec's own test) */
    private fun check() { var z = 12345; val s = ShortArray(RATE * 12) { z = z * 1664525 + 1013904223; (z ushr 16).toShort() }; val p = VPrint.of(s); Log.i("VibeHear", "impressão ${if (p.length == 13241 && p.hashCode() == -771824122) "certa" else "ERRADA ${p.length} ${p.hashCode()}"}") }

    private fun bare(t: String) = java.text.Normalizer.normalize(t.lowercase().substringBefore("(").substringBefore(" - "), java.text.Normalizer.Form.NFD).replace(Regex("[^a-z0-9]"), "")
    private fun near(a: String, b: String): Boolean { val x = bare(a); val y = bare(b); return x.isNotEmpty() && y.isNotEmpty() && (x in y || y in x) }

    fun sheet(a: BaseActivity) {
        val s = TSheet(a); s.title("Que música é essa?"); var job: Job? = null; var beat: ValueAnimator? = null
        if (Now.wanted) { Now.toggle(); a.tToast("Pausei o som pra ouvir") }
        fun rows(l: List<VHeard>, t: String) { if (l.isEmpty()) return; s.body.put(a.tText(t, 16f, 900), MATCH, l = 22, t = 20, r = 22, b = 6)
            l.take(8).forEach { h -> s.body.put(a.row { padDp(22, 6, 22, 6); put(MCover(a, 13f).apply { set(h.art) }, 50, 50, r = 12); put(a.col { put(a.tText(h.title, 15f, 700, lines = 1), MATCH); put(a.tText(h.artist, 13f, 500, T.MUT, 1), MATCH, t = 2) }, weight = 1f)
                contentDescription = "Tocar ${h.title}"; tap { s.dismiss(); open(a, h) } }, MATCH) } }
        fun calm() { beat?.cancel(); beat = null }
        fun idle(said: String, button: String, start: () -> Unit) { calm(); s.body.removeAllViews()
            s.body.put(a.tText(said, 14.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22, b = 14); s.body.put(MSheets.white(a, button) { start() }, MATCH, 54, l = 20, r = 20)
            rows(past, "Já reconhecidas") }
        fun go() {
            if (com.github.libretube.helpers.VOff.none) { idle("Precisa de internet pra reconhecer.", "Tentar de novo") { go() }; return }
            s.body.removeAllViews(); val ring = View(a).apply { background = oval(T.red(0x33)) }
            val txt = a.tText("Ouvindo…", 17f, 900, lines = 2).apply { gravity = Gravity.CENTER }
            s.body.put(FrameLayout(a).apply { clipChildren = false; put(ring, 150, 150, Gravity.CENTER); put(a.dIcon("podcasts", 42f).apply { background = oval(T.RED) }, 104, 104, Gravity.CENTER) }, MATCH, 200)
            s.body.put(txt, MATCH, l = 22, t = 4, r = 22); s.body.put(a.tText("Chega o celular perto do som. Leva até 12 segundos.", 13.5f, 600, T.MUT).apply { gravity = Gravity.CENTER }, MATCH, l = 22, t = 6, r = 22, b = 14)
            s.body.put(a.vLine(null, "Cancelar") { s.dismiss() }, MATCH, 52, l = 20, r = 20)
            var loud = 0f
            if (!T.reduceMotion(a)) beat = ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; repeatCount = -1; repeatMode = ValueAnimator.REVERSE; addUpdateListener { v -> val k = .86f + (v.animatedValue as Float) * .12f + minOf(.3f, loud); ring.scaleX = k; ring.scaleY = k }; start() }
            job?.cancel(); job = TState.scope.launch {
                val r = try { Result.success(listen { loud = loud * .6f + it * .4f }) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
                val h = r.getOrNull()
                if (h == null) { idle(if (r.isFailure) r.exceptionOrNull()?.message ?: "Não deu agora" else "Não reconheci essa. Pode ser ao vivo, muito baixa, ou não estar no catálogo.", "Tentar de novo") { go() }; return@launch }
                txt.text = "Achei. Procurando no YouTube Music…"
                val l = runCatching { MApi.songs("${h.title} ${h.artist}") }.getOrDefault(emptyList()); val song = if (TDemo.on) MDemo.all[4] else l.firstOrNull { near(it.title, h.title) && near(it.artist.substringBefore(","), h.artist.substringBefore("&").substringBefore(",").substringBefore("feat")) }
                val w = h.copy(song = song, at = System.currentTimeMillis()); past = (listOf(w) + past.filter { it.title != w.title || it.artist != w.artist }).take(30)
                calm(); s.body.removeAllViews()
                s.body.put(a.row { padDp(22, 4, 22, 16); put(MCover(a, 20f).apply { set(song?.art ?: w.art) }, 96, 96, r = 16); put(a.col { put(a.tText(w.title, 20f, 900, lines = 3, lineHeight = 1.2f), MATCH); put(a.tText(w.artist, 14.5f, 600, T.MUT, 2), MATCH, t = 4); put(a.tText("Reconhecida pelo Shazam", 12f, 700, T.MUT2, 1), MATCH, t = 6) }, weight = 1f) }, MATCH)
                if (song != null) { s.body.put(MSheets.white(a, "Tocar") { s.dismiss(); open(a, w) }, MATCH, 54, l = 20, r = 20)
                    s.body.put(a.row { put(a.vLine(if (MLib.liked(song.id)) "vheartFull" else "vheart", "Curtir") { if (!MLib.liked(song.id)) MLib.toggleLike(a, song) else a.tToast("Já está nas curtidas") }, h = 52, weight = 1f); put(a.vLine("playlist", "Playlist") { MSheets.pick(a, song) }, h = 52, weight = 1f, l = 10) }, MATCH, l = 20, t = 10, r = 20) }
                else s.body.put(MSheets.white(a, "Procurar no Vibe") { s.dismiss(); open(a, w) }, MATCH, 54, l = 20, r = 20)
                s.body.put(a.vLine(null, "Reconhecer outra") { go() }, MATCH, 52, l = 20, t = 10, r = 20)
            }
        }
        fun ask() {
            if (allowed(a) || TDemo.on) { go(); return }
            ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.RECORD_AUDIO), 94)
            job?.cancel(); job = TState.scope.launch { var n = 0; while (n++ < 240 && !allowed(a)) delay(250); if (allowed(a)) go() }
        }
        if (allowed(a)) go() else idle("O Vibe ouve pelo microfone só enquanto essa tela está aberta. A gravação não sai do celular: só um resumo do som vai pro Shazam dizer o nome.", "Ouvir agora") { ask() }
        s.setOnDismissListener { job?.cancel(); calm() }
        s.show()
    }
    private fun open(a: BaseActivity, h: VHeard) {
        val host = MHost.of(a) ?: return
        if (h.song != null) host.play(listOf(h.song), 0, "Reconhecida") else { MusicSearchFragment.pending = "${h.title} ${h.artist}"; if (host.mode != 1) host.toMode(1, 1); host.tab(com.github.libretube.R.id.musicSearchFragment) }
    }
}
