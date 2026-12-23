package com.github.libretube.prova

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.github.libretube.BuildConfig
import com.github.libretube.api.TubioAuthStreams
import com.github.libretube.api.obj.Streams
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.player.SabrMediaSource
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.ui.tubio.col
import com.github.libretube.ui.tubio.dp
import com.github.libretube.ui.tubio.put
import com.github.libretube.ui.tubio.shape
import com.github.libretube.ui.tubio.tText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.StreamInfo
import kotlin.math.abs

/** Lumen Prova: three measured proofs before the music mode is built. Reads only; writes nothing to the account. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ProvaActivity : ComponentActivity() {
    private val red = 0xFFFF1F1F.toInt()
    private val dim = 0xFFB4B4BC.toInt()
    private lateinit var body: LinearLayout
    private lateinit var video: PlayerView
    private lateinit var now: TextView
    private lateinit var lyric: TextView
    private lateinit var log: TextView
    private lateinit var main: TextView
    private lateinit var copy: TextView
    private lateinit var again: TextView
    private lateinit var own: EditText
    private val report = StringBuilder()
    private val players = mutableListOf<ExoPlayer>()
    private var job: Job? = null
    private var auto = false

    private val fixed = listOf("Evidências Chitãozinho & Xororó", "Ai Se Eu Te Pego Michel Teló", "Shape of You Ed Sheeran", "Despacito Luis Fonsi")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        auto = BuildConfig.DEBUG && intent.getBooleanExtra("auto", false)
        body = col { setPadding(dp(20), dp(56), dp(20), dp(60)) }
        body.put(tText("Lumen Prova", 32f, 900))
        body.put(tText("O que o login de TV consegue abrir da Música. Só lê: não curte, não salva e não grava nada na sua conta.", 14f, 500, dim), t = 6)
        video = PlayerView(this).apply { useController = false; setBackgroundColor(Color.BLACK); setShutterBackgroundColor(Color.BLACK) }
        body.put(video, -1, 200, t = 18)
        now = tText("", 15f, 700); body.put(now, t = 12)
        lyric = tText("", 21f, 800, red); body.put(lyric, t = 8)
        own = EditText(this).apply {
            hint = "Uma música sua (opcional)"; setHintTextColor(dim); setTextColor(Color.WHITE); textSize = 15f; isSingleLine = true
            background = shape(0xFF1D1D20.toInt(), dp(16).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        body.put(own, -1, t = 14)
        main = button("", red) { onMain() }; body.put(main, -1, 54, t = 12)
        again = button("Repetir as três primeiras provas", 0xFF1D1D20.toInt()) { run() }; body.put(again, -1, 54, t = 10)
        copy = button("Copiar resultado", 0xFF1D1D20.toInt()) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lumen Prova", report.toString()))
            copy.text = "Copiado! Cola na conversa"
        }.apply { visibility = View.GONE }
        body.put(copy, -1, 54, t = 10)
        log = tText("", 14f, 500).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.25f) }
        body.put(log, -1, t = 18)
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF050506.toInt()); isFillViewport = true; addView(body) })
        refresh()
        if (auto) matrix()
    }

    private fun button(t: String, color: Int, act: () -> Unit) = tText(t, 16f, 800).apply {
        gravity = Gravity.CENTER; background = shape(color, dp(27).toFloat()); isClickable = true; setOnClickListener { act() }
    }

    private fun refresh() {
        main.text = when { job?.isActive == true -> "Parar"; TubioAccount.isLoggedIn -> "Começar a prova do login"; else -> "Entrar com código" }
        again.visibility = if (TubioAccount.isLoggedIn && job?.isActive != true) View.VISIBLE else View.GONE
        if (job?.isActive == true) copy.visibility = View.GONE
        own.visibility = if (TubioAccount.isLoggedIn && job?.isActive != true) View.VISIBLE else View.GONE
    }

    private fun onMain() {
        if (job?.isActive == true) { job?.cancel(); return }
        if (TubioAccount.isLoggedIn) matrix() else login()
    }

    private fun login() {
        job = lifecycleScope.launch {
            try {
                now.text = "Pedindo o código…"
                val code = TubioAccount.requestCode()
                now.text = "Abra ${code.url.substringAfter("//")} e digite:"
                lyric.text = code.userCode
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("código", code.userCode))
                log.text = "O código já está copiado. Abrindo a página do YouTube. Depois de autorizar, volte para cá."
                delay(1800)
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(code.url))) }
                val ok = TubioAccount.waitForLogin(code)
                lyric.text = ""; log.text = ""
                now.text = if (ok) "Conta conectada. Pode começar." else "O código venceu. Tente de novo."
            } catch (e: CancellationException) { now.text = "Parado."; lyric.text = ""; throw e }
            catch (e: Throwable) { now.text = "Não deu para entrar: ${clean(e.message)}" }
            finally { job = null; refresh() }
        }
        refresh()
    }

    // ---------------------------------------------------------------- report
    private fun clean(s: String?) = s.orEmpty().replace(Regex("https?://\\S+"), "[link]").replace("\n", " ").take(260)
    private fun say(s: String) {
        report.append(s).append('\n'); log.text = report
        android.util.Log.i("PROVA", s)
    }

    private class Song(val id: String, val title: String, val artist: String, val album: String, val sec: Int)

    private fun run() {
        val list = (listOf(own.text.toString().trim()).filter { it.isNotEmpty() } + fixed)
        report.clear(); log.text = ""; copy.text = "Copiar resultado"
        job = lifecycleScope.launch {
            try { proofs(list) }
            catch (e: CancellationException) { say("\nParado antes do fim."); throw e }
            catch (e: Throwable) { say("\nErro geral: ${e.javaClass.simpleName} ${clean(e.message)}") }
            finally { release(); now.text = "Terminou. Copie o resultado e mande na conversa."; lyric.text = ""; job = null; refresh(); copy.visibility = View.VISIBLE }
        }
        refresh()
    }

    /** proof 1 of the second round: what the TV sign-in opens, on both addresses. Only counts and shelf names. */
    private fun matrix() {
        report.clear(); log.text = ""; copy.text = "Copiar resultado"
        job = lifecycleScope.launch {
            try {
                say("LUMEN PROVA 2 · o que o login de TV abre")
                say("Conta: ${if (TubioAccount.isLoggedIn) "conectada" else "sem login"}")
                val token = tryIo { TubioAccount.accessToken() }.getOrNull()
                for ((host, ids) in listOf(
                    "music.youtube.com" to listOf("VLLM", "FEmusic_home", "FEmusic_library_landing", "FEmusic_liked_playlists", "FEmusic_history", "FEmusic_explore"),
                    "www.youtube.com" to listOf("VLLM", "FEmusic_home", "FEmusic_library_landing", "FEmusic_liked_playlists", "FEmusic_history", "FEwhat_to_watch", "FElibrary", "FEsubscriptions", "FEhistory", "FEtopics_music"))) {
                    say("\n$host (cliente de TV)")
                    for (id in ids) { now.text = "$host · $id"; say(tryIo { Yt.tv(host, id, token) }.fold({ "$id: $it" }, { "$id: falhou, ${clean(it.message)}" })) }
                }
                say("\nFIM DA PROVA 1")
            } catch (e: CancellationException) { say("\nParado antes do fim."); throw e }
            catch (e: Throwable) { say("\nErro geral: ${e.javaClass.simpleName} ${clean(e.message)}") }
            finally { now.text = "Terminou. Copie o resultado e mande na conversa."; job = null; refresh(); copy.visibility = View.VISIBLE }
        }
        refresh()
    }

    private suspend fun proofs(queries: List<String>) {
        say("LUMEN PROVA ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
        say("Conta: ${if (TubioAccount.isLoggedIn) "conectada" else "sem login"}\n")

        // ------------------------------------------------ 1
        say("PROVA 1 · Músicas abrem na conta")
        val songs = mutableListOf<Song>(); var ok1 = 0
        for (q in queries) {
            now.text = "Prova 1: $q"
            val s = tryIo { Yt.song(q) }.getOrElse { say("✗ $q: busca falhou, ${clean(it.message)}"); null } ?: continue
            songs += s
            val st = load(s.id)
            val streams = st.getOrElse { say("✗ ${s.title}: ${clean(it.message)}"); null } ?: continue
            val p = player(streams, videoOn = false)
            val t0 = SystemClock.elapsedRealtime()
            p.seekTo(mark(p, streams)); p.play()
            val err = p.waitPlaying(20_000)
            val open = SystemClock.elapsedRealtime() - t0
            val a = p.currentPosition; delay(5000); val adv = p.currentPosition - a
            val good = err == null && adv > 4000
            if (good) ok1++
            say(if (good) "✓ ${s.title} · ${s.artist}: tocou (abriu em $open ms, andou ${adv} ms em 5 s) · ${way(streams)} · ${quality(streams)}"
                else "✗ ${s.title}: não tocou ${clean(err)} (andou $adv ms)")
            drop(p)
        }
        say("Resultado 1: $ok1 de ${queries.size}")
        now.text = "Prova 1: caminho sem conta"
        songs.firstOrNull()?.let { s ->
            val r = tryIo { StreamInfo.getInfo("https://www.youtube.com/watch?v=${s.id}") }
            say("Extra, sem conta: " + r.fold({ "abre, ${it.audioStreams.size} áudios" }, { "não abre, ${clean(it.message)}" }))
        }
        if (TubioAccount.isLoggedIn) {
            say("Extra, playlists da conta: " + tryIo { TubioAccount.accountPlaylists().size }.fold({ "$it lidas" }, { "falhou, ${clean(it.message)}" }))
            for (id in listOf("FEmusic_home", "FEmusic_liked_playlists"))
                say("Extra, $id com a conta: " + tryIo { Yt.accountMusic(id, TubioAccount.accessToken()) }.fold({ it }, { "falhou, ${clean(it.message)}" }))
        }

        // ------------------------------------------------ 2
        say("\nPROVA 2 · Música | Clipe no mesmo ponto")
        var ok2 = 0; var tried = 0
        for (s in songs) {
            if (tried == 3) break
            now.text = "Prova 2: procurando o clipe de ${s.title}"
            val c = tryIo { Yt.clip(s) }.getOrNull()
            if (c == null) { say("– ${s.title}: sem clipe oficial na busca (a chave some)"); continue }
            tried++
            say("• ${s.title}: clipe \"${c.title}\" · música ${s.sec}s, clipe ${c.sec}s, diferença ${c.sec - s.sec}s")
            val same = abs(c.sec - s.sec) <= 2
            val clipStreams = load(c.id).getOrElse { say("  ✗ clipe não abriu: ${clean(it.message)}"); null } ?: continue
            val soundStreams = if (same) load(s.id).getOrNull() ?: clipStreams else clipStreams
            say("  som usado: ${if (soundStreams === clipStreams) "do clipe (durações diferentes)" else "da música (mesma duração)"}")
            val one = sameStream(clipStreams)
            val two = twoPlayers(soundStreams, clipStreams)
            if (one || two) ok2++
        }
        say("Resultado 2: $ok2 de $tried clipes")

        // ------------------------------------------------ 3
        say("\nPROVA 3 · Letra com tempo")
        var ok3 = 0; var show: Pair<Song, List<Line>>? = null
        for (s in songs) {
            now.text = "Prova 3: letra de ${s.title}"
            val yt = tryIo { Yt.lyrics(s.id) }
            val lr = tryIo { Yt.lrclib(s) }
            val y = yt.getOrNull(); val l = lr.getOrNull()
            if (!y?.lines.isNullOrEmpty() || !l.isNullOrEmpty()) ok3++
            say("${if (!y?.lines.isNullOrEmpty() || !l.isNullOrEmpty()) "✓" else "✗"} ${s.title}: YouTube Music ${y?.let { "${it.lines.size} linhas (${it.source})" } ?: "falhou ${clean(yt.exceptionOrNull()?.message)}"} · " +
                "LRCLIB ${l?.let { "${it.size} linhas" } ?: "não achou ${clean(lr.exceptionOrNull()?.message)}"}")
            if (show == null) (l?.takeIf { it.isNotEmpty() } ?: y?.lines?.takeIf { it.isNotEmpty() })?.let { show = s to it }
        }
        say("Resultado 3: $ok3 de ${songs.size}")
        show?.let { (s, lines) ->
            val st = load(s.id).getOrNull() ?: return@let
            now.text = "Ouça: a letra tem que acompanhar · ${s.title}"
            val p = player(st, videoOn = false)
            p.seekTo((lines.first().ms - 2500).coerceAtLeast(0)); p.play()
            if (p.waitPlaying(20_000) == null) {
                val end = SystemClock.elapsedRealtime() + if (auto) 6000 else 30_000
                var changes = 0; var last = ""
                while (SystemClock.elapsedRealtime() < end) {
                    val line = lines.lastOrNull { it.ms <= p.currentPosition }?.text.orEmpty()
                    if (line != last) { last = line; lyric.text = line.ifEmpty { "♪" }; changes++ }
                    delay(80)
                }
                say("Letra ao vivo: $changes linhas acenderam em 30 s. Acompanhou a voz? Só você pode dizer.")
            }
            drop(p); lyric.text = ""
        }
        say("\nRESUMO: músicas $ok1/${queries.size} · troca $ok2/$tried · letra $ok3/${songs.size}")
    }

    /** way A: one player with the clip; "Música" hides the video track, "Clipe" turns it on */
    private suspend fun sameStream(clip: Streams): Boolean {
        now.text = "Prova 2, jeito A: um player só"
        val p = player(clip, videoOn = false)
        try {
            video.player = p
            p.seekTo(mark(p, clip)); p.play()
            p.waitPlaying(20_000)?.let { say("  A) não tocou: ${clean(it)}"); return false }
            delay(4000)
            var frame = false
            val l = object : Player.Listener { override fun onRenderedFirstFrame() { frame = true } }
            p.addListener(l)
            val on = p.measure(8000) { p.video(true) }
            val off = p.measure(4000) { p.video(false) }
            val ok = frame && on.stall < 400 && off.stall < 400 && on.back < 150 && off.back < 150
            say("  ${if (ok) "✓" else "✗"} A) um player: ida pausou ${on.stall} ms, volta ${off.stall} ms, voltou no tempo ${maxOf(on.back, off.back)} ms, imagem ${if (frame) "apareceu" else "não apareceu"}")
            return ok
        } finally { drop(p) }
    }

    /** way B: the sound never stops; a second, silent player brings only the picture and joins at the same point */
    private suspend fun twoPlayers(sound: Streams, clip: Streams): Boolean {
        now.text = "Prova 2, jeito B: som contínuo, imagem entra junto"
        val a = player(sound, videoOn = false)
        val v = player(clip, videoOn = true, soundOn = false)
        try {
            val start = minOf(mark(a, sound), mark(v, clip))
            a.seekTo(start); a.play()
            a.waitPlaying(20_000)?.let { say("  B) som não tocou: ${clean(it)}"); return false }
            delay(3000)
            var frame = false
            v.addListener(object : Player.Listener { override fun onRenderedFirstFrame() { frame = true } })
            video.player = v
            var stall: Slip? = null; var wait = 0L; val drift = mutableListOf<Long>()
            stall = a.measure(0) {
                val t = SystemClock.elapsedRealtime()
                var ahead = 1500L
                repeat(3) {
                    if (drift.isNotEmpty()) return@repeat
                    val target = a.currentPosition + ahead
                    v.playWhenReady = false; v.seekTo(target)
                    val ready = withTimeoutOrNull(15_000) { while (v.playbackState != Player.STATE_READY) { v.playerError?.let { return@withTimeoutOrNull false }; delay(20) }; true } == true
                    if (!ready) return@repeat
                    if (a.currentPosition > target + 40) { ahead += a.currentPosition - target + 1000; return@repeat } // sound passed it: aim further
                    while (a.currentPosition < target - 30) delay(8)
                    v.play(); wait = SystemClock.elapsedRealtime() - t
                    delay(1200)
                    repeat(24) { drift += a.currentPosition - v.currentPosition; delay(200) }
                }
            }
            video.player = null; v.pause()
            val back = a.measure(2500) {}
            val worst = drift.maxOfOrNull { abs(it) } ?: -1
            val ok = frame && drift.isNotEmpty() && stall.stall < 250 && back.stall < 250 && worst < 200
            say("  ${if (ok) "✓" else "✗"} B) som contínuo: som pausou ${stall.stall} ms, imagem entrou em $wait ms, diferença som/imagem até $worst ms, imagem ${if (frame) "apareceu" else "não apareceu"}${v.playerError?.let { " · " + clean(it.message) } ?: ""}")
            return ok
        } finally { drop(a); drop(v) }
    }

    // ---------------------------------------------------------------- player
    private class Slip(val stall: Long, val back: Long)

    /** how much the clock ran more than the music while [act] happened (plus [ms] after it), and the largest jump back */
    private suspend fun ExoPlayer.measure(ms: Long, act: suspend () -> Unit): Slip {
        val t0 = SystemClock.elapsedRealtime(); val p0 = currentPosition
        var last = p0; var back = 0L
        val watch = lifecycleScope.launch { while (true) { val p = currentPosition; if (p < last) back = maxOf(back, last - p); last = p; delay(25) } }
        try { act(); delay(ms) } finally { watch.cancel() }
        return Slip(((SystemClock.elapsedRealtime() - t0) - (currentPosition - p0)).coerceAtLeast(0), back)
    }

    private fun ExoPlayer.video(on: Boolean) {
        trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
    }

    /** null when it plays; the reason otherwise */
    private suspend fun ExoPlayer.waitPlaying(ms: Long): String? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            playerError?.let { e: PlaybackException -> return "${e.errorCodeName} ${e.cause?.message.orEmpty()}" }
            if (isPlaying) return null
            delay(30)
        }
        return "demorou demais (estado $playbackState)"
    }

    private fun mark(p: ExoPlayer, s: Streams): Long = if (s.title == DEMO) 1000 else minOf(40_000, s.duration * 1000 / 3)

    private fun player(s: Streams, videoOn: Boolean, soundOn: Boolean = true): ExoPlayer {
        val sel = DefaultTrackSelector(this)
        sel.setParameters(sel.buildUponParameters().setMaxVideoSize(1280, 720)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !videoOn).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !soundOn))
        val p = PlayerHelper.createPlayer(this, sel)
        if (!soundOn) { p.setAudioAttributes(AudioAttributes.DEFAULT, false); p.volume = 0f }
        players += p
        val url = s.serverAbrStreamingUrl; val cfg = s.videoPlaybackUstreamerConfig
        when {
            s.title == DEMO -> { p.setMediaItem(MediaItem.fromUri("asset:///demo/v.mp4")); p.repeatMode = Player.REPEAT_MODE_ONE }
            url != null && cfg != null -> p.setMediaSource(SabrMediaSource.Factory(SabrManifest(ids[s]!!, s)).createMediaSource(
                MediaItem.Builder().setUri(url.toUri()).setMimeType("application/vnd.yt-ump").build()))
            s.videoStreams.isNotEmpty() -> p.setMediaItem(MediaItem.Builder().setUri(PlayerHelper.createDashSource(s, this)).setMimeType(MimeTypes.APPLICATION_MPD).build())
            s.hls != null -> p.setMediaItem(MediaItem.Builder().setUri(s.hls.toUri()).setMimeType(MimeTypes.APPLICATION_M3U8).build())
        }
        p.prepare()
        return p
    }

    private val ids = java.util.IdentityHashMap<Streams, String>()
    private suspend fun load(id: String): Result<Streams> {
        val r = tryIo { TubioAuthStreams.streams(id, null) }
        r.getOrNull()?.let { ids[it] = id }
        if (auto && r.isFailure) { // only in the test build: measures the player with a local video
            say("  (teste) ${clean(r.exceptionOrNull()?.message)}")
            return Result.success(Streams(title = DEMO, description = "", uploader = "", uploaderUrl = null, thumbnailUrl = "", category = "", uploaderVerified = false, duration = 20))
        }
        return r
    }

    private fun way(s: Streams) = if (s.title == DEMO) "demo" else if (s.serverAbrStreamingUrl != null) "pela conta" else "por link"
    private fun quality(s: Streams) = "melhor áudio " + (s.audioStreams.maxOfOrNull { it.bitrate ?: 0 }?.div(1000) ?: 0) + " kbps (" +
        s.audioStreams.mapNotNull { it.itag }.distinct().sorted().joinToString(",") + ")"

    private suspend fun <R> tryIo(f: suspend () -> R): Result<R> = withContext(Dispatchers.IO) {
        try { Result.success(f()) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }

    private fun drop(p: ExoPlayer) { if (video.player === p) video.player = null; players -= p; p.release() }
    private fun release() { video.player = null; players.toList().forEach { drop(it) } }
    override fun onDestroy() { release(); super.onDestroy() }

    private companion object { const val DEMO = "::demo::" }

    class Line(val ms: Long, val text: String)
    class Lyrics(val lines: List<Line>, val source: String)
    class Found(val id: String, val title: String, val sec: Int)

    /** public answers of YouTube Music and LRCLIB, read without the account */
    private object Yt {
        private val http = okhttp3.OkHttpClient.Builder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
        private const val WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        private const val APP = "com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 11) gzip"

        private fun call(url: String, ua: String, body: JSONObject?, token: String? = null): String {
            val b = okhttp3.Request.Builder().url(url).header("User-Agent", ua)
            if (body != null) b.post(okhttp3.RequestBody.create(null, body.toString().toByteArray())).header("Content-Type", "application/json").header("Origin", "https://music.youtube.com")
            token?.let { b.header("Authorization", "Bearer $it") }
            http.newCall(b.build()).execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}"); return r.body?.string().orEmpty() }
        }
        private fun yt(ep: String, extra: JSONObject, app: Boolean = false, token: String? = null): JSONObject {
            val client = JSONObject().put("hl", "pt").put("gl", "BR")
            if (app) client.put("clientName", "ANDROID_MUSIC").put("clientVersion", "7.21.50").put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
            else client.put("clientName", "WEB_REMIX").put("clientVersion", "1.20261201.01.00")
            return JSONObject(call("https://music.youtube.com/youtubei/v1/$ep?prettyPrint=false", if (app) APP else WEB,
                extra.put("context", JSONObject().put("client", client)), token))
        }
        private fun all(node: Any?, key: String, out: MutableList<Any> = mutableListOf()): List<Any> {
            when (node) {
                is JSONObject -> node.keys().forEach { k -> val v = node.get(k); if (k == key) out += v; all(v, key, out) }
                is org.json.JSONArray -> for (i in 0 until node.length()) all(node.get(i), key, out)
            }
            return out
        }
        private fun runs(o: Any?): String { val r = (o as? JSONObject)?.optJSONArray("runs") ?: return ""; return (0 until r.length()).joinToString("") { r.getJSONObject(it).optString("text") } }
        private fun secs(t: String) = t.split(":").fold(0) { a, x -> a * 60 + (x.trim().toIntOrNull() ?: 0) }

        private fun search(q: String, params: String): List<Pair<JSONObject, List<String>>> =
            all(yt("search", JSONObject().put("query", q).put("params", params)), "musicResponsiveListItemRenderer").map { it as JSONObject }.map { r ->
                r to all(r.optJSONArray("flexColumns"), "text").filterIsInstance<JSONObject>().map { runs(it) } }

        fun song(q: String): Song {
            val (r, c) = search(q, "EgWKAQIIAWoKEAkQBRAKEAMQBA==").firstOrNull() ?: error("nada na busca")
            val p = c.getOrElse(1) { "" }.split(" • ")
            return Song(all(r, "videoId").first().toString(), c[0], p.first(), p.getOrElse(1) { "" }, secs(p.last()))
        }
        /** official clip only (MUSIC_VIDEO_TYPE_OMV) with the song's name in the title */
        fun clip(s: Song): Found? {
            fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
            val name = norm(s.title.substringBefore("(").trim())
            val artist = norm(s.artist).split(" ").first { it.isNotEmpty() }
            val (r, c) = search("${s.title} ${s.artist}", "EgWKAQIQAWoKEAkQChAFEAMQBA==").firstOrNull { (r, c) ->
                all(r, "musicVideoType").any { it == "MUSIC_VIDEO_TYPE_OMV" } && name in norm(c[0]) && artist in norm(c.joinToString(" ")) } ?: return null
            return Found(all(r, "videoId").first().toString(), c[0], secs(c.getOrElse(1) { "" }.split(" • ").last()))
        }
        fun lyrics(id: String): Lyrics {
            val n = yt("next", JSONObject().put("videoId", id).put("playlistId", "RDAMVM$id").put("isAudioOnly", true))
            val b = all(n, "browseId").map { it.toString() }.firstOrNull { it.startsWith("MPLY") } ?: error("sem letra")
            val l = yt("browse", JSONObject().put("browseId", b), app = true)
            val d = all(l, "timedLyricsData").firstOrNull() as? org.json.JSONArray ?: error("só letra sem tempo")
            return Lyrics((0 until d.length()).map { d.getJSONObject(it) }.map { Line(it.getJSONObject("cueRange").getString("startTimeMilliseconds").toLong(), it.optString("lyricLine")) },
                all(l, "sourceMessage").firstOrNull()?.toString() ?: "sem fonte")
        }
        fun lrclib(s: Song): List<Line> {
            fun e(t: String) = java.net.URLEncoder.encode(t, "UTF-8")
            val a = org.json.JSONArray(call("https://lrclib.net/api/search?track_name=${e(s.title)}&artist_name=${e(s.artist)}", "LumenProva/1.0", null))
            val best = (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.isNull("syncedLyrics") && abs(it.optDouble("duration") - s.sec) <= 3 }
                .minByOrNull { abs(it.optDouble("duration") - s.sec) } ?: error("nenhuma com a mesma duração")
            return Regex("""\[(\d+):(\d+(?:\.\d+)?)](.*)""").findAll(best.getString("syncedLyrics")).map {
                Line(((it.groupValues[1].toInt() * 60 + it.groupValues[2].toDouble()) * 1000).toLong(), it.groupValues[3].trim()) }.toList()
        }
        fun tv(host: String, id: String, token: String?): String {
            val client = JSONObject().put("clientName", "TVHTML5").put("clientVersion", TubioAccount.TV_CLIENT_VERSION).put("hl", "pt").put("gl", "BR").put("userAgent", TubioAccount.TV_UA)
            val b = okhttp3.Request.Builder().url("https://$host/youtubei/v1/browse?prettyPrint=false").header("User-Agent", TubioAccount.TV_UA).header("Content-Type", "application/json")
                .post(okhttp3.RequestBody.create(null, JSONObject().put("browseId", id).put("context", JSONObject().put("client", client)).toString().toByteArray()))
            token?.let { b.header("Authorization", "Bearer $it") }
            http.newCall(b.build()).execute().use { r ->
                val t = r.body?.string().orEmpty()
                if (!r.isSuccessful) return "HTTP ${r.code} ${runCatching { JSONObject(t).getJSONObject("error").optString("status") }.getOrDefault("")}"
                val o = JSONObject(t)
                fun txt(x: Any?): String = (x as? JSONObject)?.let { it.optString("simpleText").ifEmpty { runs(it) } }.orEmpty()
                val kinds = listOf("tileRenderer", "lockupViewModel", "musicTwoRowItemRenderer", "musicResponsiveListItemRenderer", "gridVideoRenderer", "playlistVideoRenderer").map { it to all(o, it).size }.filter { it.second > 0 }
                val shelves = all(o, "shelfRenderer").mapNotNull { s -> all((s as? JSONObject)?.let { it.opt("headerRenderer") ?: it.opt("header") ?: it.opt("title") }, "title").firstOrNull()?.let { txt(it) } ?: txt((s as? JSONObject)?.opt("title")) }.filter { it.isNotBlank() }.distinct()
                val tabs = all(o, "tabRenderer").mapNotNull { (it as? JSONObject)?.optString("title") }.filter { it.isNotBlank() }.distinct()
                return "HTTP 200 · ${kinds.sumOf { it.second }} itens ${kinds.joinToString { it.first }}" + (if (shelves.isNotEmpty()) " · prateleiras: ${shelves.take(10)}" else "") + (if (tabs.isNotEmpty()) " · abas: ${tabs.take(10)}" else "") +
                    (if (all(o, "signInEndpoint").isNotEmpty()) " · pede login" else "")
            }
        }
        fun accountMusic(id: String, token: String): String {
            val r = yt("browse", JSONObject().put("browseId", id), token = token)
            val n = all(r, "musicTwoRowItemRenderer").size + all(r, "musicResponsiveListItemRenderer").size
            val out = all(r, "signInEndpoint").isNotEmpty()
            return "$n itens" + if (out) " (pede login)" else ""
        }
    }
}
