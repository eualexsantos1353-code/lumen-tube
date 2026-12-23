package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.Observer
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** VIBE: one touch and it is downloading, on any card: arrow, turning ring, red check. [over] = on top of a picture */
@SuppressLint("ViewConstructor")
class VDl(c: Context, private val over: Boolean = false, private val size: Float = 20f) : FrameLayout(c) {
    private val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.2f).toFloat(); strokeCap = Paint.Cap.ROUND }
    private var video: StreamItem? = null; private var song: Song? = null; private var ep: Episode? = null
    private var state = -1; private var pct = 0; private var poll: Job? = null
    init { put(img, MATCH, MATCH); setWillNotDraw(false); tap { touch() } }

    fun bind(v: StreamItem) { video = v; song = null; ep = null; visibility = if (v.isLive || v.isUpcoming) GONE else VISIBLE; show(true) }
    fun bind(s: Song) { video = null; song = s; ep = null; visibility = if (s.local) GONE else VISIBLE; show(true) }
    fun bind(e: Episode) { video = null; song = null; ep = e; visibility = VISIBLE; show(true) }

    private fun now(): Int {
        video?.url?.toID()?.let { return if (it in TState.downloading) 1 else if (it in TState.downloaded) 2 else 0 }
        song?.id?.let { return if (MLib.downloaded(it)) 2 else if (it in MLib.downloads) 1 else 0 }
        ep?.let { e -> if (e.id !in PLib.downloads) return 0; if (TDemo.on) return 2; return if (state == 2 && asked == e.id) 2 else { ask(e); 1 } }
        return 0
    }
    /** the phone's download manager is asked away from the screen's thread */
    private var asked: String? = null
    private fun ask(e: Episode) {
        if (poll?.isActive == true && asked == e.id) return
        asked = e.id; poll?.cancel()
        poll = TState.scope.launch { while (ep?.id == e.id && e.id in PLib.downloads) {
            val r = withContext(Dispatchers.IO) { PLib.progress(context.applicationContext, e.id) ?: -1 }
            if (ep?.id != e.id) return@launch
            if (r == 100) { paint(2); return@launch }; if (r < 0) { paint(0); return@launch }
            pct = r; invalidate(); delay(1500) } }
    }
    private fun show(force: Boolean = false) { if (force) { state = -1; pct = 0 }; paint(now()) }
    private fun paint(n: Int) {
        if (n == state) return; state = n
        val fg = if (n == 2) (if (over) T.W else T.RED) else if (over) T.W else T.SOFT
        if (n == 1) img.setTIcon("dlSimple", size * .62f, fg, 2.2f) else img.setTIcon(if (n == 2) "check" else "dlSimple", size, fg, 2.1f)
        background = if (over) oval(if (n == 2) T.RED else 0xA6000000.toInt()) else if (n == 2) oval(T.red(0x29)) else null
        contentDescription = listOf("Baixar", "Baixando", "Baixado")[n]; invalidate()
    }
    override fun onDraw(cv: Canvas) {
        if (state != 1) return
        val r = minOf(width, height) / 2f - dp(if (over) 5 else 9); val x = width / 2f; val y = height / 2f
        p.color = if (over) 0x57FFFFFF else T.TRACK; cv.drawCircle(x, y, r, p); p.color = T.RED
        if (pct > 0) cv.drawArc(x - r, y - r, x + r, y + r, -90f, pct * 3.6f, false, p)
        else { val a = if (T.reduceMotion(context)) -90f else (System.currentTimeMillis() % 1100) / 1100f * 360f; cv.drawArc(x - r, y - r, x + r, y + r, a, 90f, false, p); if (isShown && !T.reduceMotion(context)) postInvalidateOnAnimation() }
    }
    private fun touch() {
        val c = context; val n = state
        fun off(t: String, act: () -> Unit) = MSheets.ask(c, if (n == 2) "Apagar o download?" else "Cancelar o download?", t, if (n == 2) "Apagar" else "Cancelar o download", act)
        video?.let { v -> if (n == 2) off(v.title.orEmpty()) { TState.toggleDownload(c, v) } else TState.toggleDownload(c, v) }
        song?.let { s -> if (n == 0) MLib.download(c, listOf(s)) else off(s.title) { MLib.remove(c, listOf(s.id)) } }
        ep?.let { e -> if (n == 0) PLib.download(c, e) else off(e.title) { PLib.remove(c, e.id) } }
        show()
    }
    private val watch = Observer<Int> { show() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); TState.changed.observeForever(watch); MLib.changed.observeForever(watch); PLib.changed.observeForever(watch) }
    override fun onDetachedFromWindow() { TState.changed.removeObserver(watch); MLib.changed.removeObserver(watch); PLib.changed.removeObserver(watch); poll?.cancel(); super.onDetachedFromWindow() }
}

/** VIBE: what was left in the middle, whatever it is: video, music and podcast, the last one first */
object VGo {
    /** the song or the episode stopped here, already as cards of "Continuar" */
    fun sound(c: Context): List<TContinue> {
        val out = mutableListOf<TContinue>()
        val p = MLib.place; val s = p.queue.getOrNull(p.index)
        if (s != null && s.sec > 0 && p.ms > 10_000 && p.ms < s.sec * 1000L - 15_000 && !(Mus.wanted && !Now.pod))
            out += TContinue(StreamItem(url = s.id, title = s.title, thumbnail = MLib.cover(s), uploaderName = s.artist, duration = s.sec.toLong()), p.ms / 1000, s.artist + " · neste celular", "Música", p.at) { Mus.resumePlace(); MHost.of(c)?.openPlayer() }
        PLib.going.filter { !(Pod.ep?.id == it.ep.id && Pod.wanted) && it.ep.sec > 0 }.take(4).forEach { h ->
            out += TContinue(StreamItem(url = h.ep.id, title = h.ep.title, thumbnail = h.ep.art ?: h.ep.showArt, uploaderName = h.ep.showTitle, duration = h.ep.sec.toLong()), h.ms / 1000, h.ep.showTitle + " · neste celular", "Podcast", h.at) { Pod.play(h.ep, "Continuar"); MHost.of(c)?.openPlayer() } }
        return out
    }
    /** the ones with a known hour by the hour; the others keep their order after them */
    fun mix(c: Context, videos: List<TContinue>): List<TContinue> { val l = videos + sound(c); return l.filter { it.at > 0 }.sortedByDescending { it.at } + l.filter { it.at <= 0 } }

    /** the videos stopped on this phone (and, when already read, on the other ones of the account) */
    suspend fun videos(): List<TContinue> {
        val local = withContext(Dispatchers.IO) { runCatching { com.github.libretube.repo.UserDataRepositoryHelper.userDataRepository.getWatchHistory(30, null, com.github.libretube.enums.WatchHistoryStatus.ALL).first.map { it.video } }.getOrDefault(emptyList()) }
        return continueList(local, account).filter { !com.github.libretube.helpers.TubioHidden.isHidden(it.item) }
    }
    @Volatile var account: List<StreamItem> = emptyList()
}
