package com.github.libretube.ui.tubio

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.activities.SettingsActivity

/** Notificações: new videos of the channels the user follows, from the feed that is already on the phone */
object TNotifs {
    private const val KEY = "tubio_bell_seen"
    private const val DAYS = 7 * 86_400_000L
    private fun recent(feed: List<StreamItem>) = feed.filter { !it.isShort && !it.isUpcoming && it.uploaded > System.currentTimeMillis() - DAYS }.take(30)
    private val seen get() = PreferenceHelper.getLong(KEY, 0L)

    fun unread(feed: List<StreamItem>): Int {
        if (!PreferenceHelper.getBoolean(PreferenceKeys.NOTIFICATION_ENABLED, true)) return 0
        // first use: only what arrives from now on counts as new
        if (seen == 0L) { PreferenceHelper.putLong(KEY, System.currentTimeMillis() - 86_400_000L) }
        return recent(feed).count { it.uploaded > seen }
    }

    fun open(c: Context, feed: List<StreamItem>) {
        val before = seen
        PreferenceHelper.putLong(KEY, System.currentTimeMillis())
        TSheet(c).apply {
            title("Notificações")
            val items = recent(feed)
            if (items.isEmpty()) body.put(c.emptyBlock("Nada novo por aqui", "Quando um canal que você segue postar, aparece aqui."), MATCH)
            items.forEach { i ->
                body.put(c.row {
                    gravity = Gravity.TOP
                    padDp(22, 14, 22, 14)
                    put(TAvatar(c).apply { set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl, i.url) }, 46, 46, r = 14)
                    put(c.col {
                        put(c.tText(TFmt.channel(i) + (if (i.isLive) " está ao vivo: " else " postou: ") + i.title.orEmpty(), 14.5f, 700, lines = 3, lineHeight = 1.4f), MATCH)
                        put(c.tText(TFmt.ago(i.uploaded), 13f, 500, T.MUT), MATCH, t = 3)
                    }, weight = 1f)
                    if (i.uploaded > before) put(View(c).apply { background = oval(T.RED) }, 9, 9, l = 14, t = 7)
                    tap { dismiss(); c.openVideo(i) }
                }, MATCH)
            }
            show()
        }
    }
}

/** Ajustes: the four options of the prototype and "Avançado" with everything else */
class TSettingsSheet(c: Context, private val onAutoplay: () -> Unit = {}) : TSheet(c) {
    private val qualities = listOf("" to "Automática", "1080p" to "1080p", "720p" to "720p", "480p" to "480p", "360p" to "360p")

    init { title("Ajustes"); render() }

    private fun line(title: String, sub: String, right: View?, act: () -> Unit) {
        body.put(context.row {
            padDp(22, 16, 22, 16)
            put(context.col {
                put(context.tText(title, 16f, 700), MATCH)
                put(context.tText(sub, 13f, 500, T.MUT, lineHeight = 1.45f), MATCH, t = 3)
            }, weight = 1f)
            right?.let { put(it, l = 14) }
            tap { act() }
        }, MATCH)
    }

    private fun toggle(on: Boolean) = TToggle(context).apply { set(on, false) }
    private fun value(text: String) = context.row {
        if (text.isNotEmpty()) put(context.tText(text, 14f, 700, T.MUT, 1))
        put(context.tIcon("chev", 17f, T.MUT, 2f), 17, 17, l = 3)
    }

    private fun quality() = PreferenceHelper.getString(PreferenceKeys.DEFAULT_RESOLUTION, "")
    private fun applyQuality(q: String) {
        PreferenceHelper.putString(PreferenceKeys.DEFAULT_RESOLUTION, q)
        PreferenceHelper.putString(PreferenceKeys.DEFAULT_RESOLUTION + "_no_fullscreen", q)
        applyMobile()
    }
    private fun applyMobile() {
        val q = if (saver) "360p" else quality()
        PreferenceHelper.putString(PreferenceKeys.DEFAULT_RESOLUTION_MOBILE, q)
        PreferenceHelper.putString(PreferenceKeys.DEFAULT_RESOLUTION_MOBILE + "_no_fullscreen", q)
    }
    private var saver
        get() = PreferenceHelper.getBoolean("tubio_save_data", false)
        set(v) = PreferenceHelper.putBoolean("tubio_save_data", v)

    private fun render() {
        body.removeAllViews()
        val notif = PreferenceHelper.getBoolean(PreferenceKeys.NOTIFICATION_ENABLED, true)
        line("Notificações", "Avisar quando um canal postar vídeo novo", toggle(notif)) {
            PreferenceHelper.putBoolean(PreferenceKeys.NOTIFICATION_ENABLED, !notif)
            com.github.libretube.helpers.NotificationHelper.enqueueWork(context.applicationContext, androidx.work.ExistingPeriodicWorkPolicy.UPDATE)
            if (!notif && android.os.Build.VERSION.SDK_INT >= 33) context.act?.let {
                androidx.core.app.ActivityCompat.requestPermissions(it, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 77)
            }
            render(); context.tToast(if (!notif) "Notificações ligadas" else "Notificações desligadas")
        }
        val q = quality()
        line("Qualidade do vídeo", "Vale pros próximos vídeos", value(qualities.firstOrNull { it.first == q }?.second ?: q)) {
            val next = qualities[(qualities.indexOfFirst { it.first == q } + 1) % qualities.size]
            applyQuality(next.first); render(); context.tToast("Qualidade: ${next.second}")
        }
        line("Economizar dados", "Qualidade menor fora do Wi-Fi", toggle(saver)) {
            saver = !saver; applyMobile(); render(); context.tToast(if (saver) "Economizar dados ligado" else "Economizar dados desligado")
        }
        line("Reprodução automática", "Tocar o próximo vídeo sozinho", toggle(PlayerHelper.autoPlayEnabled)) {
            PlayerHelper.autoPlayEnabled = !PlayerHelper.autoPlayEnabled
            onAutoplay(); render()
            context.tToast(if (PlayerHelper.autoPlayEnabled) "Reprodução automática ligada" else "Reprodução automática desligada")
        }
        extra?.invoke(this)
        if (extra == null) line("Configurações do Vibe", "Áudio, reprodução, podcast, downloads, avisos e tema", value("")) { dismiss(); com.github.libretube.music.MHost.of(context)?.page("config") }
        line("Avançado", "Player, conta, downloads, aparência e o resto", value("")) {
            dismiss(); context.startActivity(Intent(context, SettingsActivity::class.java))
        }
    }

    /** video tools (velocidade, legenda, só áudio…) shown above when the sheet opens from the video */
    private var extra: ((TSettingsSheet) -> Unit)? = null
    fun withVideoTools(tools: List<Triple<String, String, () -> Unit>>): TSettingsSheet = apply {
        extra = { s -> tools.forEach { (t, sub, act) -> s.line(t, sub, s.value("")) { dismiss(); act() } } }
        render()
    }
}

/** "Próximo vídeo": cover, Continuar / Cancelar and the next three of the queue */
class TNextSheet(c: Context, private val queueAfter: (StreamItem) -> List<StreamItem>, private val onPlay: (StreamItem) -> Unit) : TSheet(c) {
    init { title("Próximo vídeo") }
    fun open(i: StreamItem): TNextSheet = apply {
        body.removeAllViews()
        val c = context
        val th = TThumb(c, 9f / 16f, 22f)
        ImageHelper.loadImage(i.thumbnail, th.image)
        if ((i.duration ?: 0) > 0) th.put(c.tText(TFmt.time(i.duration!!), 13f, 700).apply { background = shape(T.BLACK85, dp(7).toFloat()); padDp(8, 3, 8, 3) },
            g = Gravity.BOTTOM or Gravity.END, r = 10, b = 10)
        body.put(th, MATCH, l = 20, r = 20)
        body.put(c.tText(i.title.orEmpty(), 19f, 800, lines = 3, lineHeight = 1.3f), MATCH, l = 22, t = 16, r = 22)
        body.put(c.tText(TFmt.line(i), 13.5f, 500, T.MUT, 2), MATCH, l = 22, t = 6, r = 22)
        body.put(c.dText("Continuar", 16f, 800).apply { gravity = Gravity.CENTER; background = shape(T.RED, dp(99).toFloat()); tap { dismiss(); onPlay(i) } }, MATCH, 54, l = 20, t = 18, r = 20)
        body.put(c.tText("Cancelar", 15f, 700).apply { gravity = Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat()); tap { dismiss() } }, MATCH, 52, l = 20, t = 10, r = 20)
        val q = queueAfter(i).take(3)
        if (q.isNotEmpty()) {
            body.put(c.tText("Fila de reprodução", 18f, 900), MATCH, l = 22, t = 24, r = 22, b = 8)
            q.forEach { n -> body.addView(TNextItem(c).apply { bind(n) { open(n) } }, LinearLayout.LayoutParams(MATCH, WRAP)) }
        }
        scroll.scrollTo(0, 0)
        if (!isShowing) show()
    }
}
