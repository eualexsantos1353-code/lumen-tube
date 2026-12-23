package com.github.libretube.music

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.TState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** VIBE: the widget of the home screen: cover, name, previous, play and next, without opening the app */
class VWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = refresh()
    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        when (i.action) { TOGGLE -> Now.toggle(); NEXT -> Now.next(); PREV -> Now.prev() }
        if (i.action in setOf(TOGGLE, NEXT, PREV)) refresh()
    }

    companion object {
        private const val TOGGLE = "app.vibe.TOGGLE"; private const val NEXT = "app.vibe.NEXT"; private const val PREV = "app.vibe.PREV"
        private var job: Job? = null
        private var artOf: String? = null; private var art: Bitmap? = null

        /** many changes in a row become one drawing */
        fun refresh() {
            job?.cancel()
            job = TState.scope.launch { delay(150); runCatching { draw(LibreTubeApp.instance) } }
        }
        fun any(c: Context) = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, VWidget::class.java)).isNotEmpty()

        private suspend fun draw(c: Context) {
            val m = AppWidgetManager.getInstance(c); val ids = m.getAppWidgetIds(ComponentName(c, VWidget::class.java))
            if (ids.isEmpty()) return
            // nothing playing: the last song or episode of this phone
            val place = MLib.place.let { it.queue.getOrNull(it.index) }
            val title = Now.title ?: place?.title ?: "Toca uma música"; val sub = Now.sub ?: place?.artist ?: "Abre o Vibe pra começar"; val url = Now.art ?: place?.let { MLib.cover(it) }
            if (url != artOf) { art = url?.let { u -> runCatching { ImageHelper.getImage(c, u) }.getOrNull()?.let { b -> square(b) } }; artOf = url }
            fun act(a: String) = PendingIntent.getBroadcast(c, a.hashCode(), Intent(c, VWidget::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val v = RemoteViews(c.packageName, R.layout.vibe_widget).apply {
                setTextViewText(R.id.vw_title, title); setTextViewText(R.id.vw_sub, sub)
                art?.let { setImageViewBitmap(R.id.vw_art, it) } ?: setImageViewResource(R.id.vw_art, R.drawable.vibe_sphere)
                setImageViewResource(R.id.vw_play, if (Now.wanted) R.drawable.vw_pause else R.drawable.vw_play)
                setContentDescription(R.id.vw_play, if (Now.wanted) "Pausar" else "Tocar")
                setOnClickPendingIntent(R.id.vw_play, act(TOGGLE)); setOnClickPendingIntent(R.id.vw_next, act(NEXT)); setOnClickPendingIntent(R.id.vw_prev, act(PREV))
                val open = PendingIntent.getActivity(c, 8, Intent(c, MainActivity::class.java).putExtra(MusicService.OPEN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                setOnClickPendingIntent(R.id.vw_art, open); setOnClickPendingIntent(R.id.vw_text, open)
            }
            m.updateAppWidget(ids, v)
        }
        private fun square(b: Bitmap): Bitmap {
            val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
            val s = minOf(soft.width, soft.height); val cut = Bitmap.createBitmap(soft, (soft.width - s) / 2, (soft.height - s) / 2, s, s)
            val n = 160; val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(out)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            p.shader = android.graphics.BitmapShader(Bitmap.createScaledBitmap(cut, n, n, true), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            cv.drawRoundRect(0f, 0f, n.toFloat(), n.toFloat(), 40f, 40f, p); return out
        }
    }
}
