package com.github.libretube.music

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.net.toUri
import androidx.lifecycle.MutableLiveData
import com.github.libretube.BuildConfig
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** VIBE: looks for a new version on the app's own page, brings it and hands it to Android, which always asks before installing */
object VUp {
    class New(val name: String, val notes: List<String>, val url: String, val size: Long, val sha: String?)
    // the TV has its own list of versions, on the same page; "latest" is always the one of the phone
    private val PAGE = "https://api.github.com/repos/eualexsantos1353-code/lumen-tube/releases" + if (BuildConfig.TV) "?per_page=40" else "/latest"
    private val TAG = if (BuildConfig.TV) "vibe-tv-" else "lumen-tube-"
    private val app: Context get() = LibreTubeApp.instance
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build() }
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)

    var new: New? = null; private set
    /** -1 = not coming; 0..100 */
    var percent = -1; private set
    @Volatile private var got = 0L
    private var job: Job? = null
    val file get() = File(app.cacheDir, "update").apply { mkdirs() }.let { File(it, "Vibe.apk") }
    val ready get() = new != null && percent < 0 && file.length() > 0 && PreferenceHelper.getString(DONE, "") == new?.name

    private const val DONE = "vibe_up_done"; private const val SKIP = "vibe_up_skip"; private const val AT = "vibe_up_at"
    var tell get() = PreferenceHelper.getBoolean("vibe_up_tell", true); set(v) { PreferenceHelper.putBoolean("vibe_up_tell", v); bump() }
    var wifi get() = PreferenceHelper.getBoolean("vibe_up_wifi", true); set(v) = PreferenceHelper.putBoolean("vibe_up_wifi", v)
    val at get() = PreferenceHelper.getLong(AT, 0L)
    val card get() = new != null && tell && (percent >= 0 || ready || PreferenceHelper.getString(SKIP, "") != new?.name)

    private fun num(v: String) = v.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    fun newer(a: String, b: String): Boolean { val x = num(a); val y = num(b); for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (d != 0) return d > 0 }; return false }

    /** null = it couldn't be read; false = already the newest */
    suspend fun look(force: Boolean): Boolean? {
        if (TDemo.on) { new = New("1.0.41", listOf("Botão de fone na janelinha", "Widgets novos", "Despertador com música"), "", 24_000_000, null); bump(); return true }
        if (!force && (!tell || System.currentTimeMillis() - at < 3_600_000L && new == null && PreferenceHelper.getString("vibe_up_seen", "").let { it.isEmpty() || !newer(it, BuildConfig.VERSION_NAME) })) return false
        val r = tTry { withContext(Dispatchers.IO) { http.newCall(Request.Builder().url(PAGE).header("Accept", "application/vnd.github+json").header("User-Agent", "Vibe").build()).execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); it.body!!.string().let { t -> if (!BuildConfig.TV) JSONObject(t) else org.json.JSONArray(t).let { l -> (0 until l.length()).map { i -> l.getJSONObject(i) }.firstOrNull { x -> x.optString("tag_name").startsWith(TAG) } ?: JSONObject() } } } } }.getOrNull() ?: return null
        val name = r.optString("tag_name").substringAfter(TAG, ""); if (name.isEmpty()) return null
        PreferenceHelper.putLong(AT, System.currentTimeMillis()); PreferenceHelper.putString("vibe_up_seen", name)
        val a = r.optJSONArray("assets")?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") } }
        new = if (a == null || !newer(name, BuildConfig.VERSION_NAME)) null else New(name, r.optString("body").split("\n", "|").map { it.trim().trimStart('-', '*', '•', ' ') }.filter { it.isNotEmpty() }.take(14), a.optString("browser_download_url"), a.optLong("size"), a.optString("digest").removePrefix("sha256:").ifEmpty { null })
        if (new == null) runCatching { file.delete() }
        bump(); return new != null
    }
    fun later() { new?.let { PreferenceHelper.putString(SKIP, it.name) }; bump() }
    fun say() = if (percent < 0) "" else "${got / 1_000_000} de ${(new?.size ?: 0) / 1_000_000} MB. Pode continuar usando"

    fun bring(a: Activity) {
        val n = new ?: return; if (percent >= 0) return
        if (ready) { install(a); return }
        if (wifi && !TDemo.on && NetworkHelper.isNetworkMetered(a)) { MSheets.ask(a, "Baixar nos dados móveis?", "Você está sem Wi-Fi. A atualização tem ${n.size / 1_000_000} MB.", "Baixar") { fetch(a, n) }; return }
        fetch(a, n)
    }
    private fun fetch(a: Activity, n: New) {
        percent = 0; got = 0; bump()
        job = TState.scope.launch {
            try {
                if (TDemo.on) { while (got < n.size) { kotlinx.coroutines.delay(500); got += 4_000_000; percent = (got * 100 / n.size).toInt().coerceAtMost(100); bump() }; percent = -1; bump(); app.tToast("No teste não tem o que instalar"); return@launch }
                withContext(Dispatchers.IO) {
                    val f = file; f.delete(); val sum = java.security.MessageDigest.getInstance("SHA-256")
                    http.newCall(Request.Builder().url(n.url).header("User-Agent", "Vibe").build()).execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}")
                        val all = r.body!!.contentLength().takeIf { it > 0 } ?: n.size
                        r.body!!.byteStream().use { i -> f.outputStream().use { o -> val b = ByteArray(64 * 1024); while (true) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); sum.update(b, 0, k); got += k; val p = (got * 100 / maxOf(1, all)).toInt().coerceIn(0, 100); if (p != percent) { percent = p; bump() } } } }
                        if (got < all) error("incompleto") }
                    if (n.sha != null && sum.digest().joinToString("") { "%02x".format(it) } != n.sha) error("arquivo diferente")
                    if (!mine(f)) error("assinatura")
                }
                PreferenceHelper.putString(DONE, n.name); percent = -1; bump()
                if (!a.isDestroyed && a.hasWindowFocus()) install(a)
            } catch (e: CancellationException) { percent = -1; throw e } catch (e: Exception) {
                android.util.Log.w("Vibe", "atualização: ${e.javaClass.simpleName} ${e.message?.take(60)}"); runCatching { file.delete() }; percent = -1; bump()
                app.tToast(if (e.message == "assinatura" || e.message == "arquivo diferente") "O arquivo veio diferente do original e foi apagado" else "Não deu pra baixar agora. Confere a internet e tenta de novo") }
        }
    }
    /** only a file of this same app, signed by the same key */
    private fun mine(f: File): Boolean = runCatching {
        val m = app.packageManager
        fun signs(p: android.content.pm.PackageInfo?) = (if (Build.VERSION.SDK_INT >= 28) p?.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") p?.signatures)?.map { it.toCharsString() }?.toSet().orEmpty()
        @Suppress("DEPRECATION") val k = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val x = m.getPackageArchiveInfo(f.path, k); val own = signs(m.getPackageInfo(app.packageName, k))
        x != null && x.packageName == app.packageName && own.isNotEmpty() && signs(x) == own }.getOrDefault(false)

    fun install(a: Activity) {
        if (!a.packageManager.canRequestPackageInstalls()) {
            val s = TSheet(a); s.title("Deixar o Vibe atualizar?")
            s.body.put(a.tText("O Android pede essa permissão uma vez. Na tela que vai abrir, liga \"Permitir desta fonte\", volta e toca em Instalar.", 15f, 500, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22)
            s.body.put(MSheets.white(a, "Abrir a permissão") { s.dismiss(); runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${a.packageName}".toUri())) }.onFailure { a.tToast("Abre os Ajustes do celular e procura \"Instalar apps desconhecidos\"") } }, MATCH, 56, l = 20, t = 18, r = 20); s.show(); return
        }
        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(androidx.core.content.FileProvider.getUriForFile(a, a.packageName + ".fileprovider", file), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { a.tToast("O celular não abriu a instalação") }
    }

    fun sheet(a: Activity) {
        val n = new ?: return; val s = TSheet(a); s.title("Vibe ${n.name}")
        s.body.put(a.tText("${n.size / 1_000_000} MB. Seus downloads, playlists e conta continuam.", 13.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22, b = 10)
        n.notes.forEach { s.body.put(a.row { gravity = Gravity.TOP; put(View(context).apply { background = oval(T.RED) }, 6, 6, t = 8, r = 11); put(context.tText(it, 14.5f, 600, lineHeight = 1.45f), weight = 1f) }, MATCH, l = 24, t = 5, r = 22) }
        s.body.put(MSheets.white(a, if (ready) "Instalar" else "Baixar e instalar") { s.dismiss(); bring(a) }, MATCH, 56, l = 20, t = 18, r = 20)
        if (!ready) s.body.put(a.vLine(null, "Depois") { later(); s.dismiss(); a.tToast("Fica em Configurações › Atualização") }, MATCH, 52, l = 20, t = 10, r = 20)
        s.show()
    }

    /** the card of Início; it is not there while there is nothing new */
    fun card(a: Activity): View? {
        if (!card) return null; val n = new ?: return null; val on = percent >= 0
        return FrameLayout(a).apply { put(a.row { background = grad(if (T.light) 0xFFFFE3DF.toInt() else 0xFF3A1210.toInt(), if (T.light) 0xFFFFF3F1.toInt() else 0xFF17100F.toInt(), r = dp(24).toFloat()); padDp(16, 15, 16, 15)
            put(android.widget.ImageView(context).apply { setImageResource(R.drawable.vibe_sphere) }, 50, 50, r = 13)
            put(a.col { put(a.tText(if (on) "Baixando o Vibe ${n.name}" else "Vibe ${n.name} chegou", 16f, 900, lines = 1), MATCH)
                put(a.tText(if (on) say() else if (ready) "Já baixou. Falta só instalar" else "Toca pra ver o que mudou", 12.5f, 600, T.MUT, 2, 1.4f), MATCH, t = 2)
                if (on) put(FrameLayout(a).apply { background = shape(T.TRACK, dp(9).toFloat()); clipToOutline = true; put(View(a).apply { setBackgroundColor(T.RED); pivotX = 0f; scaleX = percent / 100f }, MATCH, MATCH) }, MATCH, 5, t = 9) }, weight = 1f)
            if (!on) put(a.tText(if (ready) "Instalar" else "Ver", 13.5f, 900, T.ONT, 1).apply { gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat()); padDp(16, 0, 16, 0) }, WRAP, 42, l = 8)
            contentDescription = if (on) "Baixando a atualização" else "Atualização do Vibe"; if (!on) tap { if (ready) install(a) else sheet(a) } }, MATCH, WRAP, l = 18, t = 8, r = 18) }
    }
}

/** a list of names, one on each line ("Nome (autor)"), looked for in the catalog of podcasts */
object VNames {
    class Line(val name: String, val who: String)
    fun read(t: String): List<Line> = t.lines().map { it.trim().trimStart('-', '*', '•', ' ').replace(Regex("""^\d{1,3}[.)]\s+"""), "") }.filter { it.length in 2..120 && !it.startsWith("<") }.map { l ->
        val m = Regex("""^(.+?)\s*\(([^()]+)\)$""").find(l); if (m != null) Line(m.groupValues[1].trim(), m.groupValues[2].trim()) else Line(l, "") }.distinctBy { norm(it.name) + norm(it.who) }.take(200)
    fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    /** the one that surely is it, or the ones it may be */
    class Hit(val sure: Show?, val maybe: List<Show>)
    fun choose(l: Line, found: List<Show>): Hit {
        val n = norm(l.name); val by = norm(l.who).split(" ").filter { it.length > 2 }.toSet()
        fun pts(s: Show): Int { val t = norm(s.title); val a = norm(s.author).split(" ").toSet()
            val x = if (t == n) 10 else if (t.replace(" ", "") == n.replace(" ", "")) 9 else if (t.startsWith("$n ") || n.startsWith("$t ") && t.length > 4) 6 else if (" $n " in " $t ") 5 else { val q = n.split(" ").filter { it.length > 2 }; val k = t.split(" ").toSet(); if (q.size > 1 && q.all { it in k }) 4 else 0 }
            return if (x == 0) 0 else x + if (by.any { it in a }) 5 else 0 }
        val r = found.distinctBy { it.id }.map { it to pts(it) }.filter { it.second > 0 }.sortedByDescending { it.second }; val top = r.firstOrNull() ?: return Hit(null, emptyList())
        val tie = r.getOrNull(1)?.second ?: 0
        // the same name and, when there are two with it, also the author
        return if (top.second >= 14 && tie < top.second || top.second in 9..10 && tie < 9 && by.isEmpty()) Hit(top.first, emptyList()) else Hit(null, r.take(6).map { it.first })
    }
    /** the catalog refuses who asks too fast: the first ones go quickly, then one every three seconds */
    suspend fun search(i: Int, l: Line): List<Show>? {
        if (i > 14 && !TDemo.on) kotlinx.coroutines.delay(3_100)
        repeat(4) { k -> val r = tTry { PApi.search(l.name) }; r.getOrNull()?.let { return it }
            val m = r.exceptionOrNull()?.message.orEmpty(); kotlinx.coroutines.delay(if ("403" in m || "429" in m) 25_000L else 2_000L * (k + 1)) }
        return null
    }
}
