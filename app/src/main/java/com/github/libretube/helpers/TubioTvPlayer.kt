package com.github.libretube.helpers

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.github.libretube.LibreTubeApp
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.withLock

/**
 * LUMEN TUBIO: the YouTube TV player script ("tcl" variant).
 *
 * Links given to the signed-in TV app only work (otherwise HTTP 403) when
 *  1. the player request carries this script's signatureTimestamp, with all its digits, and
 *  2. the link's "n" is replaced by what this same script computes from it.
 * NewPipe does both with the *website's* script, which never matches. The script is solved by yt-dlp's solver
 * (assets/ejs) inside a WebView worker without network access. The prepared script is kept in the cache folder:
 * the first solve of a new player version takes some seconds, the next ones are quick.
 */
object TubioTvPlayer {
    private const val TAG = "TubioTvPlayer"
    private const val RECHECK_MS = 6 * 3600_000L
    private const val IDLE_MS = 3 * 60_000L

    class Player(val key: String, val sts: Int)

    private val http = OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
    private val app get() = LibreTubeApp.instance
    private val main = Handler(Looper.getMainLooper())

    private var player: Player? = null
    private var checkedAt = 0L
    private var source: String? = null // raw script, only until it was prepared once

    private fun file(key: String) = File(File(app.cacheDir, "tubio_tv").apply { mkdirs() }, "$key.js")

    private fun get(url: String): String? = http.newCall(
        Request.Builder().url(url).header("User-Agent", TubioAccount.TV_UA).build()
    ).execute().use { r -> if (r.isSuccessful) r.body.string() else null }

    /** The TV player version YouTube serves now (looked up again every few hours). */
    @Synchronized
    fun current(): Player {
        player?.let { if (System.currentTimeMillis() - checkedAt < RECHECK_MS) return it }
        val page = get("https://www.youtube.com/tv") ?: error("página da TV não abriu")
        val id = Regex("/s/player/([0-9a-f]{8})/").find(page)?.groupValues?.get(1) ?: error("player da TV não encontrado")

        // same version as last time and already prepared: nothing to download
        file(id).parentFile?.listFiles()?.firstOrNull { it.name.startsWith("$id-") && it.length() > 100_000 }?.let { f ->
            f.nameWithoutExtension.substringAfterLast('-').toIntOrNull()?.let { sts ->
                return Player(f.nameWithoutExtension, sts).also { player = it; checkedAt = System.currentTimeMillis() }
            }
        }
        for (variant in listOf("tv-player-ias-tcl", "tv-player-es6-tcl")) {
            val js = get("https://www.youtube.com/s/player/$id/$variant.vflset/$variant.js") ?: continue
            val sts = Regex("(?:signatureTimestamp|sts)[=:](\\d{5,})").find(js)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val p = Player("$id-$sts", sts)
            source = js
            player = p
            checkedAt = System.currentTimeMillis()
            return p
        }
        error("script do player da TV não baixou")
    }

    /** Prepares the script ahead of time, so that the first video opens quickly. Never throws. */
    fun warmUp() {
        runCatching {
            val p = current()
            if (!file(p.key).exists()) ask(p, null)
        }.onFailure { Log.w(TAG, "warmUp: ${it.message}") }
    }

    /** [url] with its "n" solved. Throws when it can't be, since the server would answer 403 anyway. */
    fun solveUrl(url: String): String {
        val n = Regex("[?&]n=([^&]+)").find(url)?.groupValues?.get(1) ?: return url
        val solved = ask(current(), java.net.URLDecoder.decode(n, "UTF-8")) ?: error("n sem resposta")
        return url.replaceFirst(
            Regex("([?&]n=)[^&]+"),
            "$1" + Regex.escapeReplacement(java.net.URLEncoder.encode(solved, "UTF-8"))
        )
    }

    /** the list of a live stream carries its "n" in the path: .../n/XXXX/... */
    fun solveList(url: String): String {
        val n = Regex("/n/([^/?]+)").find(url)?.groupValues?.get(1) ?: return solveUrl(url)
        val solved = ask(current(), java.net.URLDecoder.decode(n, "UTF-8")) ?: error("n sem resposta")
        return url.replaceFirst("/n/$n", "/n/" + java.net.URLEncoder.encode(solved, "UTF-8"))
    }

    // ---------------- WebView side ----------------
    private class Job(val latch: CountDownLatch = CountDownLatch(1)) {
        @Volatile var n: String? = null
        @Volatile var error: String? = null
    }

    private val jobs = ConcurrentHashMap<Int, Job>()
    private val ids = AtomicInteger(1)
    private val askLock = java.util.concurrent.locks.ReentrantLock()

    // main thread only
    private var web: WebView? = null

    @Volatile private var ready: CountDownLatch? = null
    @Volatile private var loadedKey: String? = null // script the worker already holds
    @Volatile private var askedKey: String = ""
    @Volatile private var nextPrepared = ""
    @Volatile private var nextPlayer = ""

    /** frees the WebView after some idle time; skipped while a question is being answered */
    private val dispose = Runnable {
        if (askLock.tryLock()) try {
            web?.destroy()
            web = null
            ready = null
            loadedKey = null
        } finally {
            askLock.unlock()
        }
    }

    internal object Bridge {
        @JavascriptInterface
        fun asset(name: String): String = app.assets.open("ejs/$name").bufferedReader().use { it.readText() }

        @JavascriptInterface
        fun ready() { ready?.countDown() }

        @JavascriptInterface
        fun takePrepared(): String = nextPrepared.also { nextPrepared = "" }

        @JavascriptInterface
        fun takePlayer(): String = nextPlayer.also { nextPlayer = "" }

        @JavascriptInterface
        fun done(id: Int, n: String, prepared: String, error: String) {
            if (prepared.isNotEmpty()) runCatching {
                val f = file(askedKey)
                f.parentFile?.listFiles()?.forEach { it.delete() } // older player versions
                val tmp = File(f.path + ".tmp")
                tmp.writeText(prepared)
                tmp.renameTo(f)
                source = null
            }
            val targets = if (id == -1) jobs.values.toList() else listOfNotNull(jobs[id])
            targets.forEach {
                it.n = n.ifEmpty { null }
                it.error = error.ifEmpty { null }
                it.latch.countDown()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(): CountDownLatch {
        val latch = CountDownLatch(1)
        ready = latch
        loadedKey = null
        val html = app.assets.open("ejs/index.html").bufferedReader().use { it.readText() }
        main.post {
            runCatching {
                web?.destroy()
                web = WebView(app).apply {
                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true // it only computes, no internet needed
                    addJavascriptInterface(Bridge, "LumenN")
                    loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
                }
            }.onFailure { Log.e(TAG, "WebView: ${it.message}") }
        }
        return latch
    }

    /** One question at a time. [n] null = only prepare the script. Must not run on the main thread. */
    private fun ask(p: Player, n: String?): String? = askLock.withLock {
        main.removeCallbacks(dispose)
        try {
            val latch = ready ?: open()
            if (!latch.await(20, TimeUnit.SECONDS)) error("WebView não iniciou")
            if (loadedKey != p.key) {
                val f = file(p.key)
                if (f.exists()) nextPrepared = f.readText()
                else nextPlayer = source ?: run {
                    synchronized(this@TubioTvPlayer) { player = null }
                    val again = current()
                    if (again.key != p.key) error("player da TV mudou, tente de novo")
                    source ?: error("script do player da TV sumiu")
                }
                askedKey = p.key
            }
            val id = ids.getAndIncrement()
            val job = Job()
            jobs[id] = job
            val started = System.currentTimeMillis()
            val arg = n?.let { org.json.JSONObject.quote(it) } ?: "null"
            main.post { web?.evaluateJavascript("run($id, $arg)", null) }
            val answered = job.latch.await(90, TimeUnit.SECONDS)
            jobs.remove(id)
            if (!answered) error("n demorou demais")
            job.error?.let { error("n: $it") }
            loadedKey = p.key
            Log.i(TAG, "solved in ${System.currentTimeMillis() - started} ms (${p.key})")
            job.n
        } catch (e: Exception) {
            // start clean next time: a broken prepared script must not stay in the cache
            file(p.key).delete()
            ready = null // the next question opens a new WebView
            loadedKey = null
            synchronized(this@TubioTvPlayer) { player = null }
            throw e
        } finally {
            main.postDelayed(dispose, IDLE_MS)
        }
    }
}
