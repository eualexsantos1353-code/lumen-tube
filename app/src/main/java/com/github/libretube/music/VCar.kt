package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.tubio.*

/** VIBE: "Modo carro": few and very big buttons, screen always on, standing or lying. Only sound, never video. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class VCar(private val a: BaseActivity, private val onClose: () -> Unit) : FrameLayout(a) {
    var opened = false; private set
    private val title = a.dText("", 30f, 900, lines = 2, lineHeight = 1.15f).apply { gravity = Gravity.CENTER }
    private val sub = a.dText("", 20f, 700, 0xFFBDBDBD.toInt(), 1).apply { gravity = Gravity.CENTER }
    private fun round(icon: String, size: Float, label: String, red: Boolean = false, act: () -> Unit) = a.dIcon(icon, size, stroke = 2.2f).apply { background = if (red) grad(*RED_GRAD, r = dp(99).toFloat()) else shape(0xFF1D1D20.toInt(), dp(99).toFloat(), dp(1), 0xFF38383C.toInt()); contentDescription = label; tap { T.vibrate(this, 18); act() } }
    private val play = round("play", 74f, "Tocar ou pausar", true) { if (Now.active) Now.toggle() else recent() }
    private val prev = round("vprev", 50f, "Anterior") { if (Now.active) Now.prev() }
    private val next = round("vnext", 50f, "Próxima") { if (!Now.active) recent() else if (Now.pod) Pod.seekBy(15) else Mus.next() }
    private val pages = listOf(big("clock", "Recentes") { recent() }, big("vheartFull", "Curtidas") { songs((MLib.saved.likes + MApi.account.likes).distinctBy { it.id }, "Músicas curtidas", "Curte umas músicas primeiro") },
        big("dlSimple", "Baixadas") { songs(MLib.downloads.values.filter { MLib.downloaded(it.id) }, "Downloads", "Nenhuma música baixada ainda") }, big("podcasts", "Podcast") { pod() })
    private fun big(icon: String, t: String, act: () -> Unit) = a.row { gravity = Gravity.CENTER; background = shape(0xFF1D1D20.toInt(), dp(26).toFloat(), dp(1), 0xFF38383C.toInt()); put(a.dIcon(icon, 32f, 0xFFFF6B61.toInt(), 2.1f), 34, 34, r = 12); put(a.dText(t, 21f, 800, lines = 1)); contentDescription = t; tap { T.vibrate(this, 18); act() } }
    private val out = a.row { gravity = Gravity.CENTER; background = shape(0xFF1D1D20.toInt(), dp(99).toFloat()); padDp(22, 0, 24, 0); put(a.dIcon("close", 26f, stroke = 2.4f), 28, 28, r = 10); put(a.dText("Sair", 19f, 800)); contentDescription = "Sair do modo carro"; tap { close() } }
    private val note = a.dText("Escolhe antes de sair. Dirigindo, deixa o celular no suporte.", 14f, 600, 0xFF8A8A8A.toInt(), 2).apply { gravity = Gravity.CENTER }

    init { setBackgroundColor(T.K); isClickable = true; visibility = GONE; elevation = dp(60).toFloat() }

    private fun recent() = songs(if (TDemo.on) MDemo.recent else MLib.recent.ifEmpty { MApi.account.recentRow?.second.orEmpty() }, "Recentes", "Ainda não tem música recente aqui")
    private fun songs(l: List<Song>, from: String, none: String) { if (l.isEmpty()) a.tToast(none) else Mus.play(l, 0, from) }
    private fun pod() { val e = PLib.going.firstOrNull()?.ep ?: PLib.queue.firstOrNull() ?: PLib.downloads.values.lastOrNull()?.ep ?: if (TDemo.on) PDemo.all.first() else null
        if (e == null) a.tToast("Nenhum episódio começado, na fila ou baixado") else Pod.play(e, "Modo carro") }

    private fun build() {
        removeAllViews(); listOf(title, sub, play, prev, next, out, note).plus(pages).forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        val land = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val side = if (land) 96 else 88; val mid = if (land) 124 else 132
        val now = a.col { gravity = Gravity.CENTER; put(title, MATCH); put(sub, MATCH, t = 8)
            put(a.row { gravity = Gravity.CENTER; put(prev, side, side); put(play, mid, mid, l = 18, r = 18); put(next, side, side) }, MATCH, t = if (land) 18 else 34) }
        val grid = a.col { gravity = Gravity.CENTER; pages.chunked(2).forEach { p -> put(a.row { put(p[0], h = if (land) 84 else 92, weight = 1f, r = 7); put(p[1], h = if (land) 84 else 92, weight = 1f, l = 7) }, MATCH, b = 14) } }
        val head = a.row { put(a.dText("Modo carro", 20f, 900), weight = 1f); put(out, h = 60) }
        val page = if (land) a.col { put(head, MATCH); addView(a.row { put(now, weight = 1.1f, r = 20); put(grid, weight = 1f) }, LinearLayout.LayoutParams(MATCH, 0, 1f)) }
            else a.col { put(head, MATCH); addView(now, LinearLayout.LayoutParams(MATCH, 0, 1f)); put(grid, MATCH); put(note, MATCH, t = 4) }
        page.setPadding(dp(20), statusInset() + dp(14), dp(20), navInset() + dp(16))
        addView(page, LayoutParams(MATCH, MATCH)); draw()
    }
    private var sig = ""
    private fun draw() {
        if (!opened) return
        title.text = Now.title ?: "Nada tocando"; sub.text = if (Now.active) Now.sub.orEmpty() else "Toca num botão pra começar"
        val s = "${Now.wanted && Now.active}${Now.pod}"; if (s == sig) return; sig = s
        play.setDIcon(if (Now.wanted && Now.active) "pause" else "play", 74f)
        prev.setDIcon(if (Now.pod) "back15" else "vprev", 50f, stroke = 1.9f); next.setDIcon(if (Now.pod) "fwd15" else "vnext", 50f, stroke = 1.9f)
        prev.contentDescription = if (Now.pod) "Voltar 15 segundos" else "Anterior"; next.contentDescription = if (Now.pod) "Avançar 15 segundos" else "Próxima"
    }
    private val watch = androidx.lifecycle.Observer<Int> { draw() }

    fun open() {
        if (opened) return; opened = true; sig = ""; visibility = VISIBLE; bringToFront()
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        TToast.push(this); build(); Now.changed.observe(a, watch)
    }
    fun back(): Boolean { if (!opened) return false; close(); return true }
    fun close() {
        if (!opened) return; opened = false; Now.changed.removeObserver(watch); TToast.pop(this)
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); a.requestedOrientation = a.screenOrientationPref
        visibility = GONE; removeAllViews(); onClose()
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration?) { super.onConfigurationChanged(c); if (opened) post { if (opened) { sig = ""; build() } } }

    /** a finger sliding anywhere changes the song, without aiming at a button */
    private var x0 = 0f; private var y0 = 0f
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY }
        return e.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.abs(e.rawX - x0) > dp(40) && kotlin.math.abs(e.rawX - x0) > kotlin.math.abs(e.rawY - y0) * 1.5f
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY }
        if (e.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(e.rawX - x0) > dp(80) && Now.active) { T.vibrate(this, 18); if (e.rawX < x0) (if (Now.pod) Pod.seekBy(15) else Mus.next()) else Now.prev() }
        return true
    }
}
