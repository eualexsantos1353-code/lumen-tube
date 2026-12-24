package com.github.libretube.music

import android.app.DownloadManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.constants.IntentData
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads the podcast episodes inside the app, one at a time. The phone's own download manager isn't used:
 * on Xiaomi it leaves everything waiting for ever, and it gives up on the many redirects of podcast links.
 */
object PodDl {
    private val app: Context get() = LibreTubeApp.instance
    /** up to 20 redirects, also between https and http */
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build() }
    private var job: Job? = null
    @Volatile private var call: Call? = null
    /** the episode that is coming now */
    @Volatile var now: String? = null; private set
    @Volatile private var got = 0L
    @Volatile private var total = 0L
    val running get() = job?.isActive == true
    val percent: Int get() = if (total > 0) (got * 100 / total).toInt().coerceIn(0, 99) else 0

    private class Stop(val why: String) : Exception(why)
    private class Wait : Exception()

    private fun pending() = PLib.downloads.values.filter { !it.ep.yt && !it.ok && it.err == null }
    private fun noNet() = !NetworkHelper.isNetworkAvailable(app)
    private fun noWifi() = V.wifiOnly && NetworkHelper.isNetworkMetered(app)

    /** in plain words, what is happening with it */
    fun say(d: PDown): String = when {
        d.err != null -> "falhou: ${d.err}. Toca pra tentar"
        d.ep.id == now -> if (total > 0) "baixando $percent%" else if (got > 0) "baixando ${V.size(got)}" else "começando"
        noNet() -> "esperando a internet"
        noWifi() -> "esperando o Wi-Fi"
        else -> "esperando a vez"
    }

    /** starts, or goes on with, what is still to come */
    fun wake(c: Context) {
        if (TDemo.on || running) return
        job = TState.scope.launch {
            adopt()
            if (pending().isEmpty()) return@launch
            plan(); watchNet()
            if (noNet() || noWifi()) return@launch
            PodService.start(app)
            val lock = runCatching { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vibe:podcast") }.getOrNull()
            try { work(lock) } finally { now = null; runCatching { if (lock?.isHeld == true) lock.release() }; PLib.touch(); PodService.finish() }
        }
    }
    suspend fun join() { job?.join() }
    fun pendingLeft() = pending().isNotEmpty()

    /** what the phone's download manager left behind: finished ones stay, the stuck ones come back to the line */
    private suspend fun adopt() {
        val old = PLib.downloads.values.filter { !it.ep.yt && !it.ok && it.dm >= 0 }; if (old.isEmpty()) return
        val m = app.getSystemService(DownloadManager::class.java)
        val done = withContext(Dispatchers.IO) { old.filter { d -> PLib.fileOf(d.ep.id).length() > 0 && PLib.oldState(m, d.dm) == 100 }.map { it.ep.id }.toSet() }
        old.forEach { d -> PLib.setDl(d.ep.id) { it.copy(dm = -1, ok = d.ep.id in done) } }
        TState.scope.launch(Dispatchers.IO) { old.filter { it.ep.id !in done }.forEach { runCatching { m?.remove(it.dm) } } }
    }

    private suspend fun work(lock: PowerManager.WakeLock?) {
        while (true) {
            val d = pending().firstOrNull() ?: return; val id = d.ep.id
            runCatching { lock?.acquire(60 * 60_000L) }
            now = id; got = 0; total = 0; PLib.touch(); PodService.show(d.ep.title, 0)
            var bad = 0; var tries = 0
            while (true) {
                val before = got
                val r = runCatching { withContext(Dispatchers.IO) { fetch(d.ep) } }; val e = r.exceptionOrNull()
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (id !in PLib.downloads) break
                if (e == null) { PLib.setDl(id) { it.copy(ok = true) }; break }
                if (e is Wait || noNet() || noWifi()) return
                if (e is Stop) { PLib.setDl(id) { it.copy(err = e.why) }; break }
                bad = if (got > before) 1 else bad + 1
                if (bad >= 5 || ++tries >= 15) { PLib.setDl(id) { it.copy(err = why(e)) }; break }
                delay(listOf(2000L, 5000L, 10_000L, 20_000L)[bad - 1])
                if (id !in PLib.downloads) break
            }
            now = null
        }
    }
    private fun why(e: Throwable) = when {
        e is java.net.UnknownHostException -> "o site do podcast não respondeu"
        e is java.net.SocketTimeoutException -> "o site do podcast demorou demais"
        e is javax.net.ssl.SSLException -> "a conexão segura com o site falhou"
        "follow-up" in e.message.orEmpty() -> "o link do episódio dá voltas demais"
        else -> "a conexão caiu várias vezes"
    }

    private fun fetch(e: Episode) {
        val end = PLib.fileOf(e.id); val part = File(end.path + ".part"); val mark = File(end.path + ".tag")
        // half a file is only used when the site proves that it is still the same audio (many change the ads at each request)
        val tag = runCatching { mark.readText() }.getOrDefault(""); var have = if (tag.isNotEmpty()) part.length() else 0L
        val url = e.url.trim().replace(" ", "%20")
        val q = runCatching { Request.Builder().url(url) }.getOrElse { throw Stop("o link do episódio veio quebrado") }.header("User-Agent", "Vibe/1.0").header("Accept-Encoding", "identity")
        if (have > 0) q.header("Range", "bytes=$have-").header("If-Range", tag)
        val k = http.newCall(q.build()); call = k
        try {
            k.execute().use { r ->
                when (r.code) {
                    200 -> have = 0
                    206 -> if (have == 0L || r.header("Content-Range")?.substringAfter("bytes ")?.substringBefore("-")?.toLongOrNull() != have) { part.delete(); mark.delete(); throw IOException("range") }
                    416 -> { part.delete(); mark.delete(); throw IOException("range") }
                    401, 403, 451 -> throw Stop("o site do podcast recusou (${r.code})")
                    404, 410 -> throw Stop("o episódio saiu do ar (${r.code})")
                    429, in 500..599 -> throw IOException("http ${r.code}")
                    else -> throw Stop("o site respondeu ${r.code}")
                }
                val type = r.header("Content-Type").orEmpty().lowercase()
                if ("text/html" in type || "json" in type) throw Stop("o site mandou uma página no lugar do áudio")
                if (have == 0L) { val t = r.header("ETag")?.takeIf { !it.startsWith("W/") } ?: r.header("Last-Modified"); if (t != null) mark.writeText(t) else mark.delete() }
                val body = r.body; val size = body.contentLength(); got = have; total = if (size > 0) have + size else 0
                val free = end.parentFile?.usableSpace ?: 0
                if (free in 1 until (size.coerceAtLeast(0) + 50_000_000L)) throw Stop("falta espaço no celular")
                FileOutputStream(part, have > 0).use { out ->
                    val b = ByteArray(64 * 1024); val s = body.byteStream(); var seen = SystemClock.elapsedRealtime()
                    while (true) {
                        val n = s.read(b); if (n < 0) break
                        out.write(b, 0, n); got += n
                        val t = SystemClock.elapsedRealtime()
                        if (t - seen > 1500) { seen = t; if (e.id !in PLib.downloads) throw Wait(); if (noWifi()) throw Wait(); PodService.show(e.title, percent) }
                    }
                }
                if (got == 0L) throw Stop("o áudio veio vazio")
                if (total > 0 && got != total) throw IOException("short")
                end.delete(); if (!part.renameTo(end)) throw Stop("não deu pra guardar no celular"); mark.delete()
            }
        } catch (x: IOException) {
            if ("ENOSPC" in x.message.orEmpty() || "No space" in x.message.orEmpty()) throw Stop("falta espaço no celular"); throw x
        } finally { call = null }
    }
    /** removed by the user */
    fun drop(id: String) { val f = PLib.fileOf(id); if (now == id) runCatching { val k = call; TState.scope.launch(Dispatchers.IO) { k?.cancel(); delay(300); if (id !in PLib.downloads) wipe(f) } }; wipe(f) }
    private fun wipe(f: File) { f.delete(); File(f.path + ".part").delete(); File(f.path + ".tag").delete() }

    // ---- going on by itself: when the internet is back, or later, even if the app was closed
    private var watching = false
    private fun watchNet() {
        if (watching) return
        watching = runCatching { app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { TState.scope.launch { delay(2500); if (!running && pendingLeft()) wake(app) } }
        }) }.isSuccess
    }
    private fun plan() = runCatching {
        WorkManager.getInstance(app).enqueueUniqueWork("vibe_podcast_dl", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<PodWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (V.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build()).setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES).build())
    }
}

class PodWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { withContext(Dispatchers.Main) { PodDl.wake(applicationContext); PodDl.join() }; return if (PodDl.pendingLeft()) Result.retry() else Result.success() }
}

/** keeps the download alive with the screen off, and shows how much is done */
class PodService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        me = this
        val ok = runCatching { ServiceCompat.startForeground(this, ID, note(this, title, pct), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0) }.isSuccess
        if (!ok || !PodDl.running) end()
        return START_NOT_STICKY
    }
    /** Android 15 gives a daily limit to this kind of service: the scheduled work goes on from there */
    override fun onTimeout(startId: Int, type: Int) = end()
    private fun end() { me = null; ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { if (me === this) me = null; super.onDestroy() }

    companion object {
        private const val ID = 77; private var me: PodService? = null; @Volatile private var title = ""; @Volatile private var pct = 0
        fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, PodService::class.java)) } }
        fun finish() { me?.end() }
        fun show(t: String, p: Int) { title = t; pct = p; val s = me ?: return; runCatching { @Suppress("MissingPermission") NotificationManagerCompat.from(s).notify(ID, note(s, t, p)) } }
        private fun note(c: Context, t: String, p: Int) = NotificationCompat.Builder(c, LibreTubeApp.DOWNLOAD_CHANNEL_NAME).setSmallIcon(R.drawable.vibe_status).setContentTitle("Baixando podcast").setContentText(t)
            .setProgress(100, p, p == 0).setOngoing(true).setOnlyAlertOnce(true).setPriority(NotificationCompat.PRIORITY_LOW).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java).putExtra(IntentData.OPEN_DOWNLOADS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
    }
}
