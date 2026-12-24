package com.github.libretube.music

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.MutableLiveData
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "Avisos": what is new from whom the user follows, video, music and podcast together. Read or not is kept on this phone. */
object TNotices {
    /** [mode] 0 vídeo, 1 música, 2 podcast */
    class N(val id: String, val mode: Int, val who: String, val title: String, val at: Long, val art: String?, val open: (Context) -> Unit)
    private const val BASE = "vibe_notices_base"; private const val READ = "vibe_notices_read"; private const val DAYS = 7 * 86_400_000L
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)
    var feed: List<StreamItem> = emptyList(); set(v) { field = v; bump() }

    // on the first use only what arrives from now on counts as new
    private val base: Long get() = PreferenceHelper.getLong(BASE, 0L).let { if (it != 0L) it else (System.currentTimeMillis() - 86_400_000L).also { n -> PreferenceHelper.putLong(BASE, n) } }
    private var readCache: List<String>? = null
    private val read: List<String> get() = readCache ?: PreferenceHelper.getString(READ, "").split("|").filter { it.isNotEmpty() }.also { readCache = it }
    fun isRead(n: N) = n.at <= base || n.id in read
    fun read(n: N) { if (isRead(n)) return; readCache = (listOf(n.id) + read).take(200); PreferenceHelper.putString(READ, readCache!!.joinToString("|")); bump() }
    fun readAll() { PreferenceHelper.putLong(BASE, System.currentTimeMillis()); readCache = emptyList(); PreferenceHelper.putString(READ, ""); bump() }

    fun all(): List<N> {
        val now = System.currentTimeMillis()
        val v = if (!VNotice.video) emptyList() else TubioHidden.filter(feed).filter { !it.isShort && !it.isUpcoming && it.uploaded > now - DAYS && it.uploaded <= now + 60_000 }.take(40).map { i ->
            N("v" + i.url.orEmpty().toID(), 0, TFmt.channel(i) + if (i.isLive) " está ao vivo" else " postou um vídeo", i.title.orEmpty(), i.uploaded, i.thumbnail) { it.openVideo(i) } }
        val m = PLib.news.filter { it.at > now - 4 * DAYS }.map { n ->
            if (n.card != null) N("n" + n.id, 1, n.who + if ("ingle" in n.kind) " lançou um single" else " lançou um álbum", n.title, n.at, n.art) { MHost.of(it)?.openNews(n.id) }
            else N("n" + n.id, 2, "Episódio novo de ${n.who}", n.title, n.at, n.art ?: n.ep?.showArt) { c -> n.ep?.let { e -> Pod.play(e, "Avisos"); MHost.of(c)?.openPlayer() } } }
        return (v + m).sortedByDescending { it.at }
    }
    fun unread() = all().count { !isRead(it) }
}

/** "Timer pra dormir" for whatever is playing: video, music or podcast */
object VSleep {
    private var job: Job? = null; private var until = 0L
    private val live get() = job?.isActive == true
    fun label(): String? = when {
        live -> "Para em ${maxOf(1, (until - SystemClock.elapsedRealtime() + 59_999) / 60_000)} min"
        Now.active && !Now.pod && Mus.sleepAt != 0L -> if (Mus.sleepAt < 0) "No fim da música" else "Para em " + Mus.sleepLabel().removePrefix("faltam ")
        Now.active && Now.pod && Pod.sleepAt != 0L -> if (Pod.sleepAt == -2L) "No fim do capítulo" else if (Pod.sleepAt < 0) "No fim do episódio" else Pod.sleepSay().trimEnd('.')
        else -> null
    }
    fun off() { job?.cancel(); job = null; if (Mus.sleepAt != 0L) Mus.sleep(0); if (Pod.sleepAt != 0L) Pod.sleep(0) }
    private fun set(a: MainActivity, min: Int) {
        off(); until = SystemClock.elapsedRealtime() + min * 60_000L
        job = TState.scope.launch { delay(min * 60_000L)
            if (Mus.wanted) Mus.pause(); if (Pod.wanted) Pod.pause()
            if (!a.isDestroyed) a.runOnPlayerFragment { pauseForSleep(); true }
            a.applicationContext.tToast("Timer pra dormir: parei de tocar") }
        a.tToast("Para em $min minutos")
    }
    fun sheet(a: MainActivity, done: () -> Unit) {
        val rows = mutableListOf<Triple<String, Pair<String, String>, () -> Unit>>()
        label()?.let { rows += Triple("close", "Desligar" to it) { off(); a.tToast("Timer desligado"); done() } }
        listOf(15 to "Em 15 minutos", 30 to "Em 30 minutos", 60 to "Em 1 hora").forEach { (m, t) -> rows += Triple("moon", t to "") { set(a, m); done() } }
        if (Now.active) rows += Triple("check", "No fim do que está tocando" to "") { off(); if (Now.pod) { Pod.sleep(-1); a.tToast("Para quando esse episódio acabar") } else Mus.sleep(-1); done() }
        MSheets.options(a, "Parar de tocar", rows)
    }
}
