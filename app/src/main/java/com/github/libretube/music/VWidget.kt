package com.github.libretube.music

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.api.SubscriptionHelper
import com.github.libretube.constants.IntentData
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.repo.FeedRefresh
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** a line of the widgets of news, kept so that they still show something without internet */
@Serializable data class VLine(val id: String, val title: String, val sub: String, val art: String? = null, val at: Long = 0, val ep: Episode? = null)
@Serializable data class VLines(val at: Long = 0, val l: List<VLine> = emptyList())

/** VIBE: the eight widgets of the home screen. This one is the bar with previous, play and next, and receives the touches of all of them */
class VWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = refresh()
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle?) = refresh()
    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        val k = i.data?.lastPathSegment.orEmpty()
        when (i.action) {
            TOGGLE -> Now.toggle(); NEXT -> Now.next(); PREV -> Now.prev()
            MUSIC -> Mus.resumePlace()
            EP -> (PLib.going.map { it.ep } + lines(EPS).l.mapNotNull { it.ep }).firstOrNull { it.id == k }?.let { Pod.play(it, "Widget") }
            LIST -> { val r = goAsync(); TState.scope.launch { try { playList(k) } finally { r.finish() } } }
            ALARM -> k.toIntOrNull()?.let { id -> VAlarm.list.firstOrNull { it.id == id }?.let { VAlarm.set(c, it.copy(on = !it.on)) } }
            NEWS -> { c.tToast("Atualizando"); VWork.ask(c, k, force = true) }
            else -> return
        }
        refresh()
    }

    companion object {
        private const val TOGGLE = "app.vibe.TOGGLE"; private const val NEXT = "app.vibe.NEXT"; private const val PREV = "app.vibe.PREV"; private const val MUSIC = "app.vibe.MUSIC"
        private const val EP = "app.vibe.EP"; private const val LIST = "app.vibe.LIST"; private const val ALARM = "app.vibe.ALARM"; private const val NEWS = "app.vibe.NEWS"
        const val VIDEOS = "videos"; const val EPS = "eps"
        /** what a touch opens inside the app (see MHost.goTo) */
        const val GO = "vibe_go"
        private val json = Json { ignoreUnknownKeys = true }
        internal val prefs by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_widgets", Context.MODE_PRIVATE) }
        fun lines(k: String): VLines = runCatching { json.decodeFromString<VLines>(prefs.getString("news_$k", "").orEmpty()) }.getOrDefault(VLines())
        fun lines(k: String, v: VLines) = prefs.edit().putString("news_$k", json.encodeToString(v)).apply()
        fun chosen(id: Int): MCard? = runCatching { json.decodeFromString<MCard>(prefs.getString("list_$id", "").orEmpty()) }.getOrNull()
        fun chosen(id: Int, c: MCard) = prefs.edit().putString("list_$id", json.encodeToString(c)).apply()

        val all = listOf(VWBig::class.java, VWidget::class.java, VWCover::class.java, VWKeys::class.java, VWList::class.java, VWVideos::class.java, VWEps::class.java, VWAlarm::class.java)
        private fun ids(c: Context, k: Class<*>) = runCatching { AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, k)) }.getOrDefault(IntArray(0))

        private var job: Job? = null
        /** many changes in a row become one drawing; while something plays, the line of the big one walks */
        fun refresh() {
            job?.cancel()
            job = TState.scope.launch {
                delay(150); val c = LibreTubeApp.instance
                try { draw(c) } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Vibe", "widget: ${e.javaClass.simpleName}") }
                while (Now.wanted && ids(c, VWBig::class.java).isNotEmpty()) { delay(20_000); runCatching { line(c) } }
            }
        }

        // ---------------- pieces ----------------
        private fun act(c: Context, a: String, k: String = "x") = PendingIntent.getBroadcast(c, 0, Intent(c, VWidget::class.java).setAction(a).setData(Uri.parse("vibe://w/$a/").buildUpon().appendPath(k).build()), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        private fun open(c: Context, k: String, more: Intent.() -> Unit = {}) = PendingIntent.getActivity(c, ("w$k").hashCode(), Intent(c, MainActivity::class.java).setData(Uri.parse("vibe://go/").buildUpon().appendPath(k).build()).putExtra(GO, k).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).apply(more), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        private fun video(c: Context, id: String) = open(c, "video:$id") { removeExtra(GO); putExtra(IntentData.videoId, id) }

        private val pics = object : LinkedHashMap<String, Bitmap>(16, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>) = size > 24 }
        /** the picture cut to [w]x[h] with round corners */
        private suspend fun pic(c: Context, url: String?, w: Int, h: Int, r: Float): Bitmap? {
            if (url.isNullOrEmpty()) return null
            val k = "$url|$w|$h|$r"; pics[k]?.let { return it }
            val b = withContext(Dispatchers.IO) { runCatching { ImageHelper.getImage(c, url) }.getOrNull() } ?: return null
            return withContext(Dispatchers.Default) { cut(soft(b), w, h, r) }.also { pics[k] = it }
        }
        private fun soft(b: Bitmap) = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        private fun cut(b: Bitmap, w: Int, h: Int, r: Float): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val s = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(android.graphics.Matrix().apply { setScale(s, s); postTranslate((w - b.width * s) / 2, (h - b.height * s) / 2) }) }
            Canvas(out).drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, p); return out
        }
        /** the color of the cover, melted and dark, behind the words */
        private suspend fun melt(c: Context, url: String?): Bitmap? {
            if (url == null || Build.VERSION.SDK_INT < 31) return null // older phones don't round it
            pics["melt|$url"]?.let { return it }
            val b = pic(c, url, 160, 160, 0f) ?: return null
            return withContext(Dispatchers.Default) {
                val tiny = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, 24, 24, true), 5, 4, true); val out = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
                val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(1.25f); postConcat(android.graphics.ColorMatrix().apply { setScale(.42f, .42f, .42f, 1f) }) }) }
                Canvas(out).drawBitmap(tiny, null, android.graphics.Rect(0, 0, 160, 100), p); out }.also { pics["melt|$url"] = it }
        }

        private class Playing(val title: String, val sub: String, val art: String?, val on: Boolean, val part: Int)
        /** what plays now; with nothing playing, what stopped last on this phone */
        private fun playing(): Playing {
            if (Now.active) return Playing(Now.title.orEmpty(), if (Now.wanted) Now.sub.orEmpty() else "Parou em " + TFmt.time((if (Now.pod) Pod.position else Mus.position) / 1000), Now.art, Now.wanted, (Now.fraction.coerceIn(0f, 1f) * 1000).toInt())
            val p = MLib.place; val s = p.queue.getOrNull(p.index) ?: return Playing("Toca uma música", "Abre o Vibe pra começar", null, false, 0)
            return Playing(s.title, if (p.ms > 5000) "Parou em " + TFmt.time(p.ms / 1000) else s.artist, MLib.cover(s), false, if (s.sec > 0) (p.ms / s.sec).toInt().coerceIn(0, 1000) else 0)
        }
        private suspend fun RemoteViews.bar(c: Context, n: Playing) {
            setTextViewText(R.id.vw_title, n.title); setTextViewText(R.id.vw_sub, n.sub)
            pic(c, n.art, 170, 170, 46f)?.let { setImageViewBitmap(R.id.vw_art, it) } ?: setImageViewResource(R.id.vw_art, R.drawable.vibe_sphere)
            melt(c, n.art)?.let { setImageViewBitmap(R.id.vw_back, it) }
            play(c, n.on); setOnClickPendingIntent(R.id.vw_next, act(c, NEXT)); setOnClickPendingIntent(R.id.vw_prev, act(c, PREV))
            for (v in intArrayOf(R.id.vw_art, R.id.vw_text)) setOnClickPendingIntent(v, open(c, "player"))
        }
        private fun RemoteViews.play(c: Context, on: Boolean) { setImageViewResource(R.id.vw_play, if (on) R.drawable.vw_pause else R.drawable.vw_play); setContentDescription(R.id.vw_play, if (on) "Pausar" else "Tocar"); setOnClickPendingIntent(R.id.vw_play, act(c, TOGGLE)) }
        private fun line(c: Context) = AppWidgetManager.getInstance(c).partiallyUpdateAppWidget(ids(c, VWBig::class.java), RemoteViews(c.packageName, R.layout.vw_big).apply { setProgressBar(R.id.vw_line, 1000, playing().part, false) })

        private class Tile(val kind: Int, val art: String?, val title: String, val sub: String, val part: Int, val go: PendingIntent)
        /** one of each mode: what was left in the middle, and only what is real */
        private suspend fun tiles(c: Context): List<Tile> {
            fun left(s: Long) = "faltam " + TFmt.mins(s.coerceAtLeast(60))
            val out = mutableListOf<Tile>()
            val vids = VGo.videos(); val eps = PLib.going.filter { !Now.pod || it.ep.id != Pod.ep?.id }
            fun video(v: TContinue) { val id = v.item.url?.toID() ?: return; val d = v.item.duration ?: 0
                out += Tile(R.drawable.vw_t_video, v.item.thumbnail, v.item.title.orEmpty(), left(d - v.positionSec), if (d > 0) (v.positionSec * 1000 / d).toInt() else 0, video(c, id)) }
            vids.firstOrNull()?.let { video(it) }
            // what is already in the bar above doesn't come twice
            val p = MLib.place; if (Now.active && Now.pod) p.queue.getOrNull(p.index)?.let { s -> out += Tile(R.drawable.vw_t_music, MLib.cover(s), s.title, if (p.queue.size > 1) "faixa ${p.index + 1} de ${p.queue.size}" else s.artist, if (s.sec > 0) (p.ms / s.sec).toInt().coerceIn(0, 1000) else 0, act(c, MUSIC)) }
            fun ep(h: PHeard) { val d = h.ep.sec
                out += Tile(R.drawable.vw_t_pod, h.ep.art ?: h.ep.showArt, h.ep.title, if (d > 0) left(d - h.ms / 1000) else h.ep.showTitle, if (d > 0) (h.ms / d).toInt().coerceIn(0, 1000) else 0, act(c, EP, h.ep.id)) }
            eps.firstOrNull()?.let { ep(it) }; vids.drop(1).take(3 - out.size.coerceAtMost(3)).forEach { video(it) }; eps.drop(1).take(3 - out.size.coerceAtMost(3)).forEach { ep(it) }
            return out.take(3)
        }

        private suspend fun draw(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            fun has(k: Class<*>) = ids(c, k).takeIf { it.isNotEmpty() }
            fun views(l: Int) = RemoteViews(c.packageName, l)
            val n = playing()
            // a narrow one keeps the room for the name
            has(VWidget::class.java)?.forEach { id -> m.updateAppWidget(id, views(R.layout.vibe_widget).apply { bar(c, n); val w = m.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH); setViewVisibility(R.id.vw_prev, if (w in 1..279) android.view.View.GONE else android.view.View.VISIBLE) }) }
            has(VWBig::class.java)?.let { w -> m.updateAppWidget(w, views(R.layout.vw_big).apply {
                bar(c, n); setProgressBar(R.id.vw_line, 1000, n.part, false); removeAllViews(R.id.vw_tiles)
                val t = tiles(c)
                t.forEach { x -> addView(R.id.vw_tiles, views(R.layout.vw_tile).apply {
                    pic(c, x.art, 300, 210, if (Build.VERSION.SDK_INT < 31) 40f else 0f)?.let { setImageViewBitmap(R.id.vw_tile_art, it) }
                    setImageViewResource(R.id.vw_tile_kind, x.kind); setProgressBar(R.id.vw_tile_bar, 1000, x.part, false); setTextViewText(R.id.vw_tile_t, x.title); setTextViewText(R.id.vw_tile_s, x.sub); setOnClickPendingIntent(R.id.vw_tile, x.go) }) }
                if (t.isEmpty()) addView(R.id.vw_tiles, views(R.layout.vw_row).apply { setTextViewText(R.id.vw_row_t, "O que você deixar pela metade aparece aqui"); setViewVisibility(R.id.vw_row_art, android.view.View.GONE); setOnClickPendingIntent(R.id.vw_row, open(c, "home")) })
            }) }
            has(VWCover::class.java)?.let { m.updateAppWidget(it, views(R.layout.vw_cover).apply {
                setTextViewText(R.id.vw_title, n.title); setTextViewText(R.id.vw_sub, n.sub); play(c, n.on)
                pic(c, n.art, 480, 480, if (Build.VERSION.SDK_INT < 31) 60f else 0f)?.let { b -> setImageViewBitmap(R.id.vw_art, b) }
                for (v in intArrayOf(R.id.vw_art, R.id.vw_text)) setOnClickPendingIntent(v, open(c, "player")) }) }
            has(VWKeys::class.java)?.let { m.updateAppWidget(it, views(R.layout.vw_keys).apply { listOf(R.id.vw_k0 to "search", R.id.vw_k1 to "down", R.id.vw_k2 to "lists", R.id.vw_k3 to "timer").forEach { (v, k) -> setOnClickPendingIntent(v, open(c, k)) } }) }
            has(VWList::class.java)?.forEach { id -> val l = chosen(id)
                m.updateAppWidget(id, views(R.layout.vw_list).apply {
                    val pick = PendingIntent.getActivity(c, id, Intent(c, VPickActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    setTextViewText(R.id.vw_title, l?.title ?: "Escolhe a playlist"); setTextViewText(R.id.vw_sub, l?.sub?.substringBefore(" · ") ?: "Toca aqui")
                    pic(c, l?.art, 480, 480, if (Build.VERSION.SDK_INT < 31) 60f else 0f)?.let { b -> setImageViewBitmap(R.id.vw_art, b) }
                    setImageViewResource(R.id.vw_play, R.drawable.vw_play); setOnClickPendingIntent(R.id.vw_play, if (l == null) pick else act(c, LIST, "$id"))
                    for (v in intArrayOf(R.id.vw_art, R.id.vw_text)) setOnClickPendingIntent(v, if (l == null) pick else open(c, "list:$id")) }) }
            has(VWAlarm::class.java)?.let { m.updateAppWidget(it, views(R.layout.vw_alarm).apply {
                val w = VAlarm.soon()
                setTextViewText(R.id.vw_title, w?.clock ?: "Despertador"); setTextViewText(R.id.vw_sub, if (w == null) "Toca aqui pra criar" else if (w.on) w.when_() + " · " + w.title else "Desligado")
                setTextColor(R.id.vw_title, if (w?.on == false) 0x80FFFFFF.toInt() else -1)
                pic(c, w?.art, 170, 170, 46f)?.let { b -> setImageViewBitmap(R.id.vw_art, b) } ?: setImageViewResource(R.id.vw_art, R.drawable.vibe_sphere); melt(c, w?.art)?.let { b -> setImageViewBitmap(R.id.vw_back, b) }
                setViewVisibility(R.id.vw_sw, if (w == null) android.view.View.GONE else android.view.View.VISIBLE); setImageViewResource(R.id.vw_sw, if (w?.on == true) R.drawable.vw_on else R.drawable.vw_off)
                if (w != null) setOnClickPendingIntent(R.id.vw_sw, act(c, ALARM, "${w.id}")); for (v in intArrayOf(R.id.vw_art, R.id.vw_text)) setOnClickPendingIntent(v, open(c, "alarm")) }) }
            for ((k, z, y) in listOf(Triple(VWVideos::class.java, VIDEOS, R.layout.vw_videos), Triple(VWEps::class.java, EPS, R.layout.vw_eps))) has(k)?.let { w ->
                val d = lines(z); val v = z == VIDEOS
                m.updateAppWidget(w, views(y).apply {
                    setTextViewText(R.id.vw_sub, if (d.at == 0L) "" else { val f = java.time.Instant.ofEpochMilli(d.at).atZone(java.time.ZoneId.systemDefault()); val h = "%02d:%02d".format(f.hour, f.minute); if (f.toLocalDate() == java.time.LocalDate.now()) "às $h" else "%02d/%02d às $h".format(f.dayOfMonth, f.monthValue) })
                    setOnClickPendingIntent(R.id.vw_upd, act(c, NEWS, z)); removeAllViews(R.id.vw_rows)
                    d.l.take(3).forEach { x -> addView(R.id.vw_rows, views(if (v) R.layout.vw_row else R.layout.vw_row_sq).apply {
                        pic(c, x.art, if (v) 276 else 156, 156, 34f)?.let { b -> setImageViewBitmap(R.id.vw_row_art, b) }
                        setTextViewText(R.id.vw_row_t, x.title); setTextViewText(R.id.vw_row_s, x.sub + if (x.at > 0) " · " + (if (v) TFmt.ago(x.at) else x.at.vAgo()) else "")
                        setOnClickPendingIntent(R.id.vw_row, if (v) video(c, x.id) else act(c, EP, x.id)) }) }
                    if (d.l.isEmpty()) addView(R.id.vw_rows, views(if (v) R.layout.vw_row else R.layout.vw_row_sq).apply { setTextViewText(R.id.vw_row_t, if (d.at == 0L) "Procurando…" else if (v) "Nada novo dos seus canais" else "Segue um programa e os episódios novos aparecem aqui"); setViewVisibility(R.id.vw_row_art, android.view.View.GONE); setOnClickPendingIntent(R.id.vw_row, open(c, "home")) })
                })
                if (System.currentTimeMillis() - d.at > 50 * 60_000L) VWork.ask(c, z)
            }
        }

        /** the songs of a playlist of the phone or of the account */
        suspend fun songsOf(l: MCard): List<Song> = when {
            l.kind == "likes" -> { runCatching { if (MApi.account.likes.isEmpty()) MApi.loadAccount() }; (MLib.saved.likes + MApi.account.likes).distinctBy { it.id } }
            l.kind == "local" -> MLib.list(l.id)?.songs.orEmpty()
            else -> tTry { MApi.open(l).songs }.getOrDefault(emptyList())
        }
        private suspend fun playList(id: String) {
            val c = LibreTubeApp.instance; val l = id.toIntOrNull()?.let { chosen(it) } ?: return
            val s = songsOf(l); if (s.isEmpty()) c.tToast("Não deu pra abrir essa playlist agora") else Mus.play(s, 0, l.title)
        }
    }
}
/** the other widgets: all of them are drawn by VWidget */
abstract class VWOther : AppWidgetProvider() { override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = VWidget.refresh() }
class VWBig : VWOther()
class VWCover : VWOther()
class VWKeys : VWOther()
class VWAlarm : VWOther()
class VWVideos : VWOther()
class VWEps : VWOther()
class VWList : VWOther() { override fun onDeleted(c: Context, ids: IntArray) { VWidget.prefs.edit().apply { ids.forEach { remove("list_$it") } }.apply() } }

/** looks for what is new for the two widgets of news */
class VWork(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val k = inputData.getString("k") ?: return Result.success()
        val l = if (k == VWidget.VIDEOS) tTry { SubscriptionHelper.getFeed(FeedRefresh.Automatically).filter { !it.isShort && !it.isUpcoming && !TubioHidden.isHidden(it) }.sortedByDescending { it.uploaded }.take(3).mapNotNull { v -> v.url?.toID()?.let { VLine(it, v.title.orEmpty(), TFmt.channel(v), v.thumbnail, v.uploaded) } } }
            else tTry { PApi.latest(PLib.follows.take(25)).sortedByDescending { it.date }.take(3).map { e -> VLine(e.id, e.title, e.showTitle + if (e.sec > 0) " · " + TFmt.mins(e.sec.toLong()) else "", e.art ?: e.showArt, e.date, e.copy(desc = e.desc.take(300))) } }
        // it failed, or nobody answered: what was there stays, with its own time
        l.getOrNull()?.takeIf { it.isNotEmpty() || k == VWidget.EPS && PLib.follows.isEmpty() || k == VWidget.VIDEOS && TState.subscribed.isEmpty() }?.let { VWidget.lines(k, VLines(System.currentTimeMillis(), it)) }
        withContext(Dispatchers.Main) { VWidget.refresh() }
        return Result.success()
    }
    companion object {
        private var last = HashMap<String, Long>()
        fun ask(c: Context, k: String, force: Boolean = false) {
            val now = System.currentTimeMillis(); if (!force && now - (last[k] ?: 0) < 10 * 60_000L) return; last[k] = now
            WorkManager.getInstance(c).enqueueUniqueWork("vibe_widget_$k", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<VWork>().setInputData(androidx.work.workDataOf("k" to k)).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}

/** which playlist the square plays */
class VPickActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0); setResult(RESULT_CANCELED); if (id == 0) { finish(); return }
        VSource.pick(this, "Qual playlist?", onlyLists = true, gone = { if (!isFinishing) finish() }) { c, _ ->
            VWidget.chosen(id, c); setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)); VWidget.refresh(); finish() }
    }
}
