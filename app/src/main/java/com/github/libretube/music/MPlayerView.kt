package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** colors of the player: glass over the picture, in the two themes */
internal object G {
    private fun c(d: Long, l: Long) = (if (T.light) l else d).toInt()
    val text get() = c(0xFFFFFFFF, 0xFF16222E); val mut get() = c(0xD1FFFFFF, 0xFF3D5A73); val faint get() = c(0x9EFFFFFF, 0xFF64798C)
    val card get() = c(0x94121214, 0xA8FFFFFF); val edge get() = c(0x33FFFFFF, 0xB3FFFFFF); val circle get() = c(0x940A0A0C, 0xDBFFFFFF); val pill get() = c(0xB80C0C0E, 0xE6FFFFFF)
    val inner get() = c(0x12FFFFFF, 0x0F16222E); val menu get() = c(0xF7161619, 0xFAFFFFFF); val play get() = c(0xFFFFFFFF, 0xFF16222E); val playT get() = c(0xFF171717, 0xFFFFFFFF)
    val shade get() = if (T.light) intArrayOf(0x61FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x57FFFFFF) else intArrayOf(0x66000000, 0, 0, 0x73000000)
}

/** frosted glass: a tiny copy of what is behind, blurred, moved to match the place of the card */
@SuppressLint("ViewConstructor")
private class Frost(private val a: BaseActivity, private val behind: (Canvas) -> Unit, private val back: View) : View(a) {
    private var shot: Bitmap? = null; private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val me = IntArray(2); private val it = IntArray(2)
    init { if (android.os.Build.VERSION.SDK_INT >= 31) setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(20).toFloat(), dp(20).toFloat(), android.graphics.Shader.TileMode.CLAMP)) }
    fun snap() {
        if (back.width == 0 || !isShown) return
        val w = 60; val h = (60 * back.height / back.width).coerceIn(20, 160)
        val b = shot?.takeIf { x -> x.width == w && x.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { x -> shot = x }
        val cv = Canvas(b); cv.drawColor(T.BG); cv.scale(w / back.width.toFloat(), h / back.height.toFloat()); runCatching { behind(cv) }; invalidate()
    }
    override fun onDraw(cv: Canvas) {
        val b = shot ?: return; getLocationInWindow(me); back.getLocationInWindow(it)
        cv.save(); cv.translate((it[0] - me[0]).toFloat(), (it[1] - me[1]).toFloat()); cv.scale(back.width / b.width.toFloat(), back.height / b.height.toFloat()); cv.drawBitmap(b, 0f, 0f, p); cv.restore()
    }
}

/** VIBE: the music player of the prototype: picture or loop over the whole screen and one card of glass floating below */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class MPlayerView(private val a: BaseActivity, private val onClose: () -> Unit) : FrameLayout(a) {
    private val far = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = .5f }
    private val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.MATRIX }
    private val clip = object : TextureView(a) { override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); fit() } }.apply { alpha = 0f }
    /** the sharp picture; [end] = where it melts into the soft copy behind it (0 = it goes to the edges) */
    private inner class Pic : FrameLayout(a) {
        var end = 0f; set(v) { if (field != v) { field = v; invalidate() } }
        private val p = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
        override fun dispatchDraw(cv: Canvas) {
            if (end <= 0f) { super.dispatchDraw(cv); return }
            val s = cv.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null); super.dispatchDraw(cv)
            p.shader = android.graphics.LinearGradient(0f, end - dp(110), 0f, end, 0xFF000000.toInt(), 0, android.graphics.Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p); cv.restoreToCount(s)
        }
    }
    private val pic = Pic().apply { addView(cover, LayoutParams(MATCH, MATCH)); addView(clip, LayoutParams(MATCH, MATCH)) }
    private val art = FrameLayout(a).apply { addView(far, LayoutParams(MATCH, MATCH)); addView(pic, LayoutParams(MATCH, MATCH)) }
    private val shade = View(a).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, G.shade) }
    private fun circle(icon: String, size: Float, label: String, act: () -> Unit) = a.tIcon(icon, size, G.text, 2.2f).apply { background = oval(G.circle, dp(1), G.edge); contentDescription = label; tap { act() } }

    // ---- top: only close, Música|Clipe and, in Clipe, the discreet turn
    private val swMusic = side("music", "Música") { Mus.setClip(false) }; private val swClip = side("clip", "Clipe") { Mus.setClip(true) }
    private val switch = a.row { background = shape(G.pill, dp(99).toFloat(), dp(1), G.edge); padDp(4, 4, 4, 4); put(swMusic, h = 40); put(swClip, h = 40) }
    private val turn = circle("expand", 19f, "Girar o clipe") { rotate() }
    private val top = a.row { padDp(16, 14, 16, 0); put(circle("down", 20f, "Fechar o player") { close() }, 42, 42); put(FrameLayout(a).apply { put(switch, WRAP, WRAP, Gravity.CENTER) }, weight = 1f); put(FrameLayout(a).apply { put(turn, MATCH, MATCH) }, 42, 42) }
    private val hint = a.row { background = shape(0x8C0A0A0C.toInt(), dp(99).toFloat(), dp(1), 0x38FFFFFF); padDp(13, 8, 13, 8); put(a.dIcon("swipe", 18f, stroke = 2.2f), 18, 18, r = 8); put(a.dText("Deslize na arte pra trocar de música", 12.5f, 800, lines = 1)); visibility = GONE }

    // ---- the card
    private val title = a.tText("", 28f, 900, G.text, 2, tracking = -.5f, lineHeight = 1.12f); private val artist = a.tText("", 15.5f, 700, G.mut, 1).apply { tap { goArtist() } }
    private val album = a.tText("", 12.5f, 700, G.faint, 1); private val albumRow = a.row { put(a.tIcon("disc", 15f, G.faint, 2f), 15, 15, r = 6); put(album, weight = 1f) }
    private val seek = MSeek(a, 8, G.text); private val gone = a.tText("0:00", 12.5f, 700, G.mut); private val remain = a.tText("", 12.5f, 700, G.mut)
    private val main = a.tIcon("play", 25f, G.playT).apply { background = oval(G.play); contentDescription = "Tocar ou pausar"; tap { Mus.toggle() } }
    private val heart = round("vheart", "Curtir neste celular") { Mus.song?.let { MLib.toggleLike(a, it) } }
    private val down = round("dlSimple", "Baixar") { Mus.song?.let { if (it.local) a.tToast("Essa já está no seu celular") else MLib.toggleDownload(a, it) } }
    private val shuffle = round("vshuffle", "Aleatório") { Mus.toggleShuffle() }; private val repeat = round("loop", "Repetir") { Mus.cycleRepeat() }; private val dots = round("dotsH", "Mais opções do player") { menu() }
    private val one = a.dText("1", 10f, 900, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.RED, dp(8).toFloat()) }
    private val lines = List(5) { a.tText("", 17f, 800, G.faint, lines = 2, lineHeight = 1.3f).apply { padDp(0, 5, 0, 5) } }
    private val trans = a.tText("Traduzir", 12.5f, 800, G.text, 1).apply { gravity = Gravity.CENTER; padDp(13, 0, 13, 0); visibility = GONE; tap { V.translate = !V.translate; if (V.translate) translate(true) else { said.visibility = GONE; draw() }; stay() } }
    private val said = a.tText("", 11.5f, 700, G.faint, 2, 1.4f).apply { visibility = GONE }
    private val words = a.col { background = shape(G.inner, dp(18).toFloat()); padDp(17, 10, 17, 12); put(a.row { put(a.tText("Letra", 14f, 800, G.text), weight = 1f); put(trans, h = 36) }, MATCH); put(said, MATCH, t = 2, b = 3); lines.forEach { put(it, MATCH) }; visibility = GONE }
    // the lyrics in Portuguese, below each line
    private var transOf: Lyrics? = null; private var tag: String? = null; private var pt: List<String>? = null; private var transJob: Job? = null
    private fun translate(asked: Boolean) {
        val l = Mus.lyrics ?: return; val t = tag ?: return
        if (pt != null) { say(t); return }
        if (transJob?.isActive == true && !asked) return
        transJob?.cancel(); transJob = TState.scope.launch {
            val has = runCatching { VTrans.has(t) }.getOrDefault(false)
            if (!has && com.github.libretube.helpers.NetworkHelper.isNetworkMetered(a) && !TDemo.on) {
                if (!asked) { note("Pra traduzir ${VTrans.name(t)} falta baixar o idioma. Toca em Traduzir"); V.translate = false; return@launch }
                MSheets.ask(a, "Baixar o idioma?", "Pra traduzir, o celular baixa um pacote de uns 30 MB por idioma, uma vez só. Você está nos dados móveis.", "Baixar assim mesmo") { get(l, t) }
                return@launch
            }
            if (!has) note("Baixando o idioma, só na primeira vez (uns 30 MB)…") else note("Traduzindo…")
            get(l, t)
        }
    }
    private fun get(l: Lyrics, t: String) { transJob = TState.scope.launch { val r = runCatching { VTrans.lines(l, t) }; if (Mus.lyrics !== l) return@launch
        if (r.isSuccess) { pt = r.getOrNull(); say(t) } else { V.translate = false; note("Não deu pra traduzir agora. Confere a internet e tenta de novo") }; draw() } }
    private fun note(t: String) { said.text = t; said.visibility = VISIBLE }
    private fun say(t: String) = note("Tradução automática do ${VTrans.name(t)}, feita no celular. Pode ter erros.")
    /** a new song: finds out its language; Portuguese shows no button at all */
    private fun language() {
        val l = Mus.lyrics; if (l === transOf) return
        transOf = l; tag = null; pt = null; transJob?.cancel(); trans.visibility = GONE; said.visibility = GONE
        if (l != null) TState.scope.launch { val t = runCatching { VTrans.language(l) }.getOrNull(); if (Mus.lyrics !== l) return@launch; tag = t; trans.visibility = if (t == null) GONE else VISIBLE; if (t != null && V.translate && wordsOn) translate(false) }
    }
    private var queue: MQueueView? = null; private val queueBox = FrameLayout(a).apply { visibility = GONE }
    private val card: FrameLayout; private val body: LinearLayout; private val frost: Frost
    private var artOf: String? = null; private var ticks: Job? = null; private var full = false; private var wordsOn = false; private var pop: View? = null; private var pipOn = false
    var opened = false; private set

    private fun side(icon: String, label: String, act: () -> Unit) = a.row { gravity = Gravity.CENTER; padDp(14, 0, 15, 0); tag = icon; put(a.tIcon(icon, 16f, stroke = 2.1f), 16, 16, r = 6); put(a.tText(label, 13.5f, 800, lines = 1)); contentDescription = label; tap { act(); stay() } }
    private fun round(icon: String, label: String, act: () -> Unit) = a.tIcon(icon, 20f, G.text, 2f).apply { background = oval(G.inner); contentDescription = label; tap { act(); stay() } }
    private fun step(icon: String, label: String, act: () -> Unit) = a.tIcon(icon, 25f, G.text).apply { contentDescription = label; tap { act(); stay() } }

    init {
        setBackgroundColor(T.BG); isClickable = true; visibility = GONE; elevation = dp(40).toFloat()
        if (android.os.Build.VERSION.SDK_INT >= 31) far.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(24).toFloat(), dp(24).toFloat(), android.graphics.Shader.TileMode.CLAMP))
        addView(art, LayoutParams(MATCH, MATCH)); addView(shade, LayoutParams(MATCH, MATCH))
        body = a.col {
            padDp(20, 20, 20, 14); clipToPadding = false; clipChildren = false
            put(title, MATCH); put(artist, MATCH, t = 6); put(albumRow, MATCH, t = 3)
            put(seek, MATCH, 36, l = -6, t = 6, r = -6); put(a.row { put(gone, weight = 1f); put(remain) }, MATCH, t = -4)
            put(a.row { gravity = Gravity.CENTER; put(step("vprev", "Anterior") { Mus.prev() }, 48, 48); put(main, 56, 56, l = 18, r = 18); put(step("vnext", "Próxima") { Mus.next() }, 48, 48) }, MATCH, t = 8)
            put(a.row { listOf(heart, down, shuffle, FrameLayout(a).apply { put(repeat, MATCH, MATCH); put(one, 16, 16, Gravity.TOP or Gravity.END) }, dots).forEachIndexed { i, v -> if (i > 0) put(View(a), h = 1, weight = 1f); put(v, 42, 42) } }, MATCH, t = 10)
            put(words, MATCH, t = 14); put(queueBox, MATCH, 300, t = 14)
        }
        frost = Frost(a, ::paint, this)
        card = FrameLayout(a).apply { addView(frost, LayoutParams(MATCH, 0)); addView(View(a).apply { background = shape(G.card, dp(28).toFloat(), dp(1), G.edge) }, LayoutParams(MATCH, 0)); addView(body, LayoutParams(MATCH, WRAP)); round(28f); isClickable = true }
        // the glass takes the size of what is written on it
        body.addOnLayoutChangeListener { _, _, _, _, b, _, _, _, _ -> for (i in 0..1) card.getChildAt(i).let { if (it.layoutParams.height != b) { it.layoutParams.height = b; it.post { it.requestLayout(); fit(); frost.snap() } } } }
        card.addOnLayoutChangeListener { _, _, t, _, _, _, ot, _, _ -> if (t != ot) post { fit() } }
        addView(top, LayoutParams(MATCH, WRAP)); addView(hint, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL)); addView(card, LayoutParams(MATCH, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        seek.onSeek = { f -> Mus.seek((f * Mus.duration).toLong()); stay() }
        seek.onDrag = { f -> if (f != null) gone.text = TFmt.time((f * Mus.duration / 1000).toLong()) }
    }

    /** what the glass sees: the cover or the frame of the clip */
    private fun paint(cv: Canvas) {
        far.draw(cv); if (cover.alpha > 0f) cover.draw(cv)
        if (clip.alpha > 0f && clip.isAvailable && !Mus.clipMode) clip.getBitmap(64, 36)?.let { b -> cv.drawBitmap(b, null, at, null); b.recycle() }
    }

    fun open() {
        if (opened) return
        opened = true; full = false; visibility = VISIBLE; bringToFront(); place(); bars(true, 0)
        translationY = resources.displayMetrics.heightPixels.toFloat(); animate().translationY(0f).setDuration(if (T.reduceMotion(context)) 0L else 300L).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        TToast.push(this, card)
        Mus.image.attach(clip); Mus.changed.observe(a, watch); MLib.changed.observe(a, watch)
        ticks = TState.scope.launch { while (true) { time(); if (clip.alpha > 0f && Mus.playing) frost.snap(); delay(160) } }
        if (!PreferenceHelper.getBoolean("vibe_swipe_hint", false)) { hint.visibility = VISIBLE; hint.alpha = 1f; hint.postDelayed({ noHint() }, 6000) }
    }
    private fun noHint() { if (hint.visibility != VISIBLE) return; PreferenceHelper.putBoolean("vibe_swipe_hint", true); hint.animate().alpha(0f).setDuration(400).withEndAction { hint.visibility = GONE }.start() }
    private fun place() {
        val s = statusInset(); top.setPadding(dp(16), s + dp(14), dp(16), 0); (hint.layoutParams as LayoutParams).topMargin = s + dp(72)
        (card.layoutParams as LayoutParams).apply { width = minOf(resources.displayMetrics.widthPixels - dp(32), dp(if (land) 460 else 520)); bottomMargin = navInset() + dp(16) }; card.requestLayout()
    }
    private val watch = androidx.lifecycle.Observer<Int> { draw() }

    fun back(): Boolean { if (!opened) return false; if (pop != null) { closeMenu(); return true }; if (queue != null) { closeQueue(); return true }; if (wordsOn) { wordsOn = false; draw(); return true }; if (land) { rotate(); return true }; close(); return true }
    fun close() {
        if (!opened) return
        opened = false; closeMenu(); if (land) rotate(); closeQueue(); if (Mus.clipMode) Mus.setClip(false)
        ticks?.cancel(); removeCallbacks(hide); Mus.changed.removeObserver(watch); MLib.changed.removeObserver(watch); TToast.pop(this)
        Mus.image.detach(clip); clip.alpha = 0f
        animate().translationY(height.toFloat()).setDuration(if (T.reduceMotion(context)) 0L else 240L).withEndAction { if (!opened) visibility = GONE }.start()
        onClose()
    }

    private val land get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    private fun rotate() { a.requestedOrientation = if (land) a.screenOrientationPref else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
    override fun onConfigurationChanged(c: android.content.res.Configuration?) {
        super.onConfigurationChanged(c); if (a.isInPictureInPictureMode) return
        val w = a.window; val ctl = androidx.core.view.WindowCompat.getInsetsController(w, w.decorView)
        if (land && opened) { ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; ctl.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
        else ctl.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        if (land) { closeQueue(); wordsOn = false }
        // standing up again, everything that hid by itself comes back
        full = land && Mus.clipMode; removeCallbacks(hide); post { if (opened) { place(); bars(!full, 0); draw() } }; postDelayed({ if (opened) { place(); fit() } }, 450)
    }
    /** floating window: only the clip */
    fun pip(on: Boolean) { pipOn = on; closeMenu(); listOf(top, card, shade).forEach { it.visibility = if (on) GONE else VISIBLE }; hint.visibility = GONE; if (!on) { full = false; bars(true, 0) }; post { fit() } }
    val floats get() = opened && Mus.clipMode && Mus.wanted && Mus.image.shown && V.floating

    // ---------------- picture ----------------
    private val at = RectF(); private var moving: android.animation.ValueAnimator? = null
    /** how a picture can be shown without being stretched beyond what it really has: whole screen, down to the card, or whole */
    private val FULL = 0; private val TOP = 1; private val WHOLE = 2
    private fun bottom() = if (land || card.height == 0) height.toFloat() else card.top.toFloat()
    private fun mid(iw: Float, ih: Float, f: Float, cy: Float) = RectF(width / 2f - iw * f / 2, cy - ih * f / 2, width / 2f + iw * f / 2, cy + ih * f / 2)
    private fun whole(iw: Float, ih: Float, top: Float, end: Float) = mid(iw, ih, minOf(width / iw, (end - top).coerceAtLeast(dp(60).toFloat()) / ih), (top + end) / 2)
    private fun room(iw: Float, ih: Float): Pair<Int, RectF> {
        val w = width.toFloat(); val h = height.toFloat()
        val all = maxOf(w / iw, h / ih); if (all <= 1.35f) return FULL to mid(iw, ih, all, h / 2)
        val b = if (land) h else (bottom() + dp(44)).coerceAtMost(h); val upper = maxOf(w / iw, b / ih); if (upper <= 1.6f) return (if (land) FULL else TOP) to mid(iw, ih, upper, b / 2)
        return WHOLE to whole(iw, ih, (statusInset() + dp(72)).toFloat(), bottom() - dp(14))
    }
    /** the loop only shows when it is sharp enough for its place; otherwise the cover stays */
    private var loopOk = false
    /**
     * Clipe: the whole picture, always between the top buttons and the card, never under it (with everything hidden it takes
     * the middle of the screen). Música: the loop or the cover, as big as its real size allows.
     */
    private fun fit() {
        if (width == 0 || height == 0) return
        val d = cover.drawable; var kind = WHOLE
        if (d != null && d.intrinsicWidth > 0) { val iw = d.intrinsicWidth.toFloat(); val ih = d.intrinsicHeight.toFloat(); val x = room(iw, ih); kind = x.first
            cover.imageMatrix = Matrix().apply { setRectToRect(RectF(0f, 0f, iw, ih), x.second, Matrix.ScaleToFit.FILL) } }
        val s = Mus.image.size; val iw = s.width * s.pixelWidthHeightRatio; val ih = s.height.toFloat()
        loopOk = false
        if (iw > 0 && ih > 0) {
            if (Mus.clipMode) { loopOk = true; kind = WHOLE; move(if (pipOn || full || land) whole(iw, ih, 0f, height.toFloat()) else whole(iw, ih, (statusInset() + dp(72)).toFloat(), bottom() - dp(14)), true) }
            else { val x = room(iw, ih); if (x.first != WHOLE) { loopOk = true; kind = x.first; move(x.second, false) } }
        }
        pic.end = if (kind == TOP) (bottom() + dp(44)).coerceAtMost(height.toFloat()) else 0f
    }
    private fun lay(r: RectF) { at.set(r); clip.setTransform(Matrix().apply { setRectToRect(RectF(0f, 0f, clip.width.toFloat(), clip.height.toFloat()), r, Matrix.ScaleToFit.FILL) }); clip.invalidate() }
    private fun move(to: RectF, soft: Boolean) {
        moving?.cancel(); val from = RectF(at)
        if (!soft || from.isEmpty || clip.alpha == 0f || T.reduceMotion(context) || abs(from.top - to.top) < 2 && abs(from.width() - to.width()) < 2) { lay(to); return }
        moving = android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(240).apply { interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { v -> val f = v.animatedValue as Float; lay(RectF(from.left + (to.left - from.left) * f, from.top + (to.top - from.top) * f, from.right + (to.right - from.right) * f, from.bottom + (to.bottom - from.bottom) * f)) }; start() }
    }
    private fun picture(s: Song) {
        if (artOf == s.id) return
        artOf = s.id; val own = MLib.cover(s)
        // the biggest one that exists: square covers up to 2160, videos in their HD thumb
        val best = listOfNotNull(own?.takeIf { "=w544-h544" in it }?.replace("=w544-h544", "=w2160-h2160"), if (s.video && !s.local && !TDemo.on) "https://i.ytimg.com/vi/${s.id}/maxresdefault.jpg" else null, own?.replace("=w544-h544", "=w1080-h1080"), own)
        TState.scope.launch {
            var got: Bitmap? = null
            for (u in best) { got = runCatching { ImageHelper.getImage(a, u) }.getOrNull(); if (got != null) break }
            val b = got?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
            if (artOf != s.id) return@launch
            cover.setImageBitmap(b); far.setImageBitmap(if (b == null || android.os.Build.VERSION.SDK_INT >= 31) b else runCatching { Bitmap.createScaledBitmap(b, 24, 24 * b.height / b.width.coerceAtLeast(1), true) }.getOrDefault(b))
            if (b == null) cover.background = grad(0xFFFF5C6C.toInt(), 0xFFA4133C.toInt()) else cover.background = null
            cover.post { fit(); frost.snap() }
        }
    }

    // ---------------- drawing ----------------
    private fun draw() {
        val s = Mus.song ?: run { close(); return }
        picture(s); val c = Mus.clipMode; val has = Mus.clip != null && !Mus.offline
        switch.visibility = if (has) VISIBLE else GONE; turn.visibility = if (c && has) VISIBLE else GONE; turn.setTIcon(if (land) "shrink" else "expand", 19f, G.text, 2.2f)
        listOf(swMusic to !c, swClip to c).forEach { (v, on) -> v.background = if (on) grad(0xFFFF5A4E.toInt(), 0xFFD81E10.toInt(), r = dp(99).toFloat()) else null; v.isSelected = on; val col = if (on) T.W else G.mut; (v.getChildAt(1) as TextView).setTextColor(col); (v.getChildAt(0) as ImageView).setTIcon(v.tag as String, 16f, col, 2.1f) }
        fit(); val seen = Mus.image.shown && has && loopOk; clip.animate().alpha(if (seen) 1f else 0f).setDuration(350).withEndAction { cover.alpha = if (seen) 0f else 1f; frost.snap() }.start()
        if (!seen) cover.alpha = 1f
        title.text = s.title; artist.text = s.artist; artist.contentDescription = "Ir pro artista: ${s.artist}"
        val al = listOfNotNull(s.album, if (Mus.offline && MLib.downloaded(s.id)) "sem internet" else null).joinToString(" • "); album.text = al; albumRow.visibility = if (al.isEmpty()) GONE else VISIBLE
        val liked = MLib.liked(s.id); heart.setTIcon(if (liked) "vheartFull" else "vheart", 20f, if (liked) T.RED else G.text, 1.9f)
        val dl = MLib.downloaded(s.id); val wait = MLib.waiting(s.id)
        down.setTIcon(if (dl) "check" else if (wait) "clock" else "dlSimple", 20f, if (dl) T.W else if (wait) T.RED else G.text, if (dl) 2.4f else 2f); down.background = if (dl) grad(*RED_GRAD, r = dp(21).toFloat()) else oval(G.inner); down.contentDescription = if (dl) "Baixada" else if (wait) "Baixando" else "Baixar"
        shuffle.setTIcon("vshuffle", 20f, if (Mus.shuffle) T.RED else G.text, 2f); repeat.setTIcon("loop", 20f, if (Mus.repeat > 0) T.RED else G.text, 2f); one.visibility = if (Mus.repeat == 2) VISIBLE else GONE
        shuffle.contentDescription = "Aleatório: " + if (Mus.shuffle) "ligado" else "desligado"; repeat.contentDescription = "Repetir: " + listOf("desligado", "tudo", "esta música")[Mus.repeat]
        main.setTIcon(if (Mus.wanted) "pause" else "play", 25f, G.playT); main.alpha = if (Mus.loading) .6f else 1f
        language(); if (wordsOn && V.translate && pt == null && tag != null && transJob?.isActive != true) translate(false)
        trans.background = shape(if (V.translate) T.RED else G.inner, dp(99).toFloat(), dp(1), G.edge); trans.setTextColor(if (V.translate) T.W else G.text); trans.contentDescription = if (V.translate) "Tradução ligada" else "Traduzir a letra"
        if (Mus.lyrics == null) wordsOn = false; words.visibility = if (wordsOn) VISIBLE else GONE
        queue?.draw(); time()
    }
    private fun time() {
        val p = Mus.position; val d = Mus.duration
        if (d > 0) { seek.fraction = p.toFloat() / d; remain.text = "-" + TFmt.time((d - p).coerceAtLeast(0) / 1000) }
        gone.text = TFmt.time(p / 1000); val l = Mus.lyrics
        if (wordsOn && l != null) {
            val at = l.lines.indexOfLast { it.ms <= p + 150 }; val from = (at - 1).coerceAtLeast(0)
            val p2 = if (V.translate) pt else null
            lines.forEachIndexed { i, v -> val k = from + i; val t = l.lines.getOrNull(k)?.text?.takeIf { p2 == null || i < 4 }; v.visibility = if (t == null) GONE else VISIBLE; val o = t?.ifEmpty { "♪" }.orEmpty(); val y = p2?.getOrNull(k)?.takeIf { it.isNotBlank() && !it.equals(o, true) }; val x = if (y == null) o else "$o\n$y"
                if (v.text.toString() != x) { v.maxLines = if (y == null) 2 else 4; v.text = if (y == null) x else android.text.SpannableString(x).apply { setSpan(android.text.style.RelativeSizeSpan(.8f), o.length, x.length, 0); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), o.length, x.length, 0) } }; v.setTextColor(if (k == at) G.text else G.faint) }
        }
    }
    private fun goArtist() { val s = Mus.song ?: return; val id = s.artistId ?: run { a.tToast("Essa música não diz qual é o artista no YouTube Music"); return }; close(); MHost.of(a)?.open(MCard(id, "artist", s.artist.substringBefore(","))) }

    // ---------------- one touch hides everything ----------------
    private val hide = Runnable { if (opened && land && Mus.playing && pop == null) { full = true; bars(false) } }
    private fun stay() { removeCallbacks(hide); if (land) postDelayed(hide, 3500) }
    private fun bars(on: Boolean, ms: Long = 350) {
        fun go(v: View, y: Float) { v.animate().cancel(); if (on) v.visibility = if (pipOn) GONE else VISIBLE; v.animate().alpha(if (on) 1f else 0f).translationY(if (on) 0f else y).setDuration(ms).withEndAction { if (!on) v.visibility = INVISIBLE }.start() }
        go(top, -dp(14).toFloat()); go(card, dp(26).toFloat()); shade.animate().alpha(if (on) 1f else 0f).setDuration(ms).start(); if (on) stay(); if (Mus.clipMode) fit()
    }

    private var x0 = 0f; private var y0 = 0f; private var way = 0; private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private fun inside(v: View, e: MotionEvent): Boolean { if (v.visibility != VISIBLE) return false; val l = IntArray(2); v.getLocationOnScreen(l); return e.rawX >= l[0] && e.rawX <= l[0] + v.width && e.rawY >= l[1] && e.rawY <= l[1] + v.height }
    /** pulling the card up opens the queue, down closes the player */
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (pop != null) return e.actionMasked == MotionEvent.ACTION_DOWN && !inside(pop!!, e).also { x0 = e.rawX; y0 = e.rawY; way = 0 }
        if (queue != null) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY; way = 0 }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && !inside(seek, e) && abs(e.rawY - y0) > slop * 2 && abs(e.rawY - y0) > abs(e.rawX - x0) * 1.4f) return true
        return false
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = e.rawX - x0; val dy = e.rawY - y0
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; way = 0 }
            MotionEvent.ACTION_MOVE -> { if (way == 0 && (abs(dx) > slop || abs(dy) > slop)) way = if (abs(dx) > abs(dy)) 1 else 2
                if (way == 1) art.translationX = dx * .35f else if (way == 2 && !land) translationY = dy.coerceAtLeast(0f) }
            MotionEvent.ACTION_UP -> {
                if (pop != null) closeMenu()
                else if (way == 0) { if (queue != null) closeQueue() else { full = !full; bars(!full) } }
                else if (way == 1) { if (abs(dx) >= dp(56) && queue == null) { noHint(); val d = if (dx < 0) -1 else 1; art.animate().translationX(d * width * .4f).alpha(.2f).setDuration(140).withEndAction { if (d < 0) Mus.next() else Mus.prev(); art.translationX = -d * width * .25f; art.animate().translationX(0f).alpha(1f).setDuration(220).start() }.start() } else art.animate().translationX(0f).setDuration(180).start() }
                else if (dy < -dp(60)) { if (queue == null && !land) openQueue() } else if (dy > height * .14f && !land) close()
                if (opened) animate().translationY(0f).setDuration(200).start()
            }
            MotionEvent.ACTION_CANCEL -> { art.translationX = 0f; translationY = 0f }
        }
        return true
    }

    // ---------------- … ----------------
    private fun menu() {
        if (pop != null) { closeMenu(); return }
        val s = Mus.song ?: return
        val box = a.col { padDp(8, 8, 8, 8) }
        box.put(a.col { padDp(14, 10, 14, 8); if (Mus.origin.isNotEmpty()) { put(a.tText("Tocando de", 12.5f, 700, T.MUT)); put(a.tText(Mus.origin, 14f, 700, lines = 1)) } else put(a.tText("Opções", 14f, 800)) }, MATCH)
        fun item(icon: String, t: String, st: String = "", on: Boolean = false, act: () -> Unit) = box.put(a.row { padDp(14, 12, 14, 12); minimumHeight = dp(50); put(a.tIcon(icon, 22f, T.RED, 2f), 22, 22, r = 12); put(a.tText(t, 15f, 800, if (on) T.ACC else T.TXT, 1), weight = 1f); if (st.isNotEmpty()) put(a.tText(st, 12.5f, 800, T.ACC, 1), l = 8); contentDescription = t; tap { closeMenu(); act() } }, MATCH)
        item("upnext", "A seguir") { openQueue() }
        item("words", "Letra", if (Mus.lyrics == null) "Sem letra" else "", wordsOn) { if (Mus.lyrics == null) a.tToast("Não achei letra pra essa música") else { closeQueue(); wordsOn = !wordsOn; draw() } }
        item("eq", "Equalizador", if (V.preset == "Normal") "" else V.preset) { close(); MHost.of(a)?.page("eq") }
        item("moon", "Dormir", if (Mus.sleepAt == 0L) "" else Mus.sleepLabel(), Mus.sleepAt != 0L) { MSheets.sleep(a) }
        item("loop", "Loop na arte", if (V.loop) "Ligado" else "Desligado", V.loop) { V.loop = !V.loop; Mus.image.follow(); a.tToast(if (V.loop) "Loop ligado (só no Wi-Fi)" else "Loop desligado: capa parada") }
        if (!s.local) item("tv", "Continuar na TV") { com.github.libretube.helpers.TubioCast.send(a, s.id, Mus.position / 1000, Mus.queue.drop(Mus.index + 1).filter { !it.local }.map { it.id }) { Mus.pause() } }
        item("party", "Modo festa", if (VParty.on) "Ligado" else "", VParty.on) { close(); MHost.of(a)?.page("party") }
        item("car", "Modo carro") { close(); MHost.of(a)?.car() }
        item("gear", "Ajustes do player") { close(); MHost.of(a)?.page("player") }
        box.put(View(a).apply { setBackgroundColor(T.LINE) }, MATCH, 1, l = 14, t = 4, r = 14, b = 4)
        item("playlist", "Adicionar à playlist") { MSheets.pick(a, s) }
        if (s.artistId != null) item("person", "Ir pro artista") { goArtist() }
        if (s.albumId != null) item("disc", "Ir pro álbum") { close(); MHost.of(a)?.open(MCard(s.albumId, if (s.local) "device" else "album", s.album.orEmpty(), s.artist, s.art)) }
        if (!s.local) item("share", "Compartilhar") { MSheets.share(a, "${s.title} · ${s.artist}", "https://music.youtube.com/watch?v=${s.id}") }
        val v = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false; background = shape(G.menu, dp(22).toFloat(), dp(1), T.LINE); clipToOutline = true; elevation = dp(30).toFloat(); isClickable = true; addView(box) }
        pop = v; val room = height - statusInset() - navInset() - dp(170)
        v.measure(MeasureSpec.makeMeasureSpec(dp(300), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(room, dp(200)), MeasureSpec.AT_MOST))
        addView(v, LayoutParams(dp(300), v.measuredHeight, Gravity.BOTTOM or Gravity.END).apply { rightMargin = (this@MPlayerView.width - card.width) / 2 + dp(14); bottomMargin = navInset() + dp(16 + 68) })
        v.alpha = 0f; v.translationY = dp(14).toFloat(); v.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }
    private fun closeMenu() { pop?.let { removeView(it) }; pop = null }

    // ---------------- queue, inside the glass ----------------
    fun openQueue(atEnd: Boolean = false) {
        if (queue != null) return
        if (land) rotate(); wordsOn = false; full = false; bars(true)
        val q = MQueueView(a) { closeQueue() }
        queue = q; queueBox.layoutParams.height = (height * if (Mus.clipMode) .32f else .44f).toInt().coerceIn(dp(230), dp(420)); queueBox.addView(q, LayoutParams(MATCH, MATCH)); queueBox.visibility = VISIBLE; draw(); if (atEnd) q.toEnd()
    }
    private fun closeQueue() { val q = queue ?: return; queue = null; q.hideKeys(); queueBox.removeAllViews(); queueBox.visibility = GONE }
}

/** "A seguir": search and add, drag to reorder, X to take out; what the smart queue brought is marked apart */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged", "ClickableViewAccessibility")
class MQueueView(a: BaseActivity, close: () -> Unit) : FrameLayout(a) {
    private val found = a.col(); private var job: Job? = null
    private val field = MField(a, "Adicionar música à fila…") { q -> look(q) }
    private val label = a.tText("A seguir", 15f, 800, G.text, 1)
    private val head = a.col { padDp(12, 10, 6, 4); put(a.row { put(a.tIcon("list", 20f, T.RED, 2f), 20, 20, r = 8); put(label, weight = 1f); put(a.tIcon("close", 18f, G.mut).apply { contentDescription = "Fechar a fila"; tap { close() } }, 42, 42) }, MATCH); put(field, MATCH, 48, r = 6, b = 4); put(found, MATCH) }
    private val note = a.tText("", 12.5f, 600, G.mut, lineHeight = 1.5f); private val smart = TToggle(a)
    private val foot = a.col { padDp(12, 8, 12, 14); put(note, MATCH); put(a.row { padDp(0, 12, 0, 0); put(a.col { put(a.tText("Fila inteligente", 14.5f, 800, G.text), MATCH); put(a.tText("Continuar com parecidas quando acabar", 12.5f, 600, G.mut), MATCH, t = 2) }, weight = 1f, r = 12); put(smart); contentDescription = "Fila inteligente"; tap { smart.on = !smart.on; Mus.setSmart(smart.on) } }, MATCH) }
    private var moving: Int? = null; private val list = RecyclerView(a); private var shown: List<Song> = emptyList(); private var firstSimilar = -1
    private class H(v: View) : RecyclerView.ViewHolder(v)
    private val ad: RecyclerView.Adapter<H> = object : RecyclerView.Adapter<H>() {
        override fun getItemCount() = shown.size + 2
        override fun getItemViewType(p: Int) = if (p == 0) 0 else if (p == shown.size + 1) 2 else 1
        override fun onCreateViewHolder(p: android.view.ViewGroup, t: Int) = H((if (t == 0) head else if (t == 2) foot else line()).also { it.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP) })
        override fun onBindViewHolder(h: H, p: Int) {
            if (getItemViewType(p) != 1) return
            val s = shown[p - 1]; val box = h.itemView as LinearLayout; val r = box.getChildAt(1) as LinearLayout
            box.getChildAt(0).visibility = if (p - 1 == firstSimilar) VISIBLE else GONE
            (r.getChildAt(0) as MCover).set(MLib.cover(s)); (r.getChildAt(1) as LinearLayout).let { (it.getChildAt(0) as TextView).text = s.title; (it.getChildAt(1) as TextView).text = listOf(s.artist, clock(s.sec)).filter { x -> x.isNotEmpty() }.joinToString(" · ") }
            r.contentDescription = "Tocar ${s.title}"; r.setOnClickListener { Mus.jump(Mus.index + h.bindingAdapterPosition) }
            r.getChildAt(2).setOnClickListener { Mus.removeAt(Mus.index + h.bindingAdapterPosition) }
            r.getChildAt(3).setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) helper.startDrag(h); true }
        }
    }
    private fun line() = context.col {
        put(context.tText("Parecidas · do YouTube Music", 12.5f, 800, T.ACC, 1).apply { padDp(12, 10, 12, 6) }, MATCH)
        put(context.row { padDp(12, 6, 2, 6); put(MCover(context, 12f), 46, 46, r = 11); put(context.col { put(context.tText("", 14.5f, 700, G.text, 1), MATCH); put(context.tText("", 12.5f, 500, G.mut, 1), MATCH, t = 2) }, weight = 1f)
            put(context.tIcon("close", 16f, G.mut).apply { contentDescription = "Tirar da fila" }, 42, 46); put(context.tIcon("drag", 20f, G.mut).apply { contentDescription = "Arrastar pra mudar a ordem" }, 42, 46); isClickable = true }, MATCH)
    }
    private val helper: ItemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun isLongPressDragEnabled() = false
        override fun onMove(r: RecyclerView, h: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean {
            val x = h.bindingAdapterPosition - 1; val y = t.bindingAdapterPosition - 1
            if (x !in shown.indices || y !in shown.indices) return false
            if (moving == null) moving = x
            shown = shown.toMutableList().apply { add(y, removeAt(x)) }; ad.notifyItemMoved(x + 1, y + 1); return true
        }
        override fun clearView(r: RecyclerView, h: RecyclerView.ViewHolder) { super.clearView(r, h); val start = moving ?: return; moving = null; val end = h.bindingAdapterPosition - 1; if (end in shown.indices && end != start) Mus.move(Mus.index + 1 + start, Mus.index + 1 + end) }
        override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) {}
    })

    init {
        background = shape(G.inner, dp(18).toFloat()); clipToOutline = true; isClickable = true; field.background = shape(G.inner, dp(99).toFloat(), dp(1), G.edge); field.input.setTextColor(G.text); field.input.setHintTextColor(G.faint)
        list.layoutManager = LinearLayoutManager(a); list.adapter = ad; list.itemAnimator = null; list.overScrollMode = OVER_SCROLL_NEVER; helper.attachToRecyclerView(list); addView(list, LayoutParams(MATCH, MATCH))
    }
    fun hideKeys() = field.hideKeys()
    fun toEnd() { post { list.scrollToPosition(ad.itemCount - 1) } }
    fun draw() {
        if (moving != null) return
        val next = Mus.queue.drop(Mus.index + 1); label.text = if (next.isEmpty()) "Nada depois dessa" else "A seguir · ${next.size}"; smart.set(V.smart, false)
        note.text = listOfNotNull(if (Mus.origin.isNotEmpty()) "Tocando de: ${Mus.origin}." else null, if (V.crossfade > 0) "Crossfade de ${V.crossfade}s entre as músicas." else null).joinToString(" "); note.visibility = if (note.text.isEmpty()) GONE else VISIBLE
        firstSimilar = next.indexOfFirst { it.id in Mus.similar }; if (next != shown) { shown = next; ad.notifyDataSetChanged() }
        for (i in 0 until found.childCount) (found.getChildAt(i).tag as? Song)?.let { mark(found.getChildAt(i) as LinearLayout, it) }
    }
    private fun look(q: String) {
        job?.cancel(); if (q.length < 2) { found.removeAllViews(); return }
        job = TState.scope.launch {
            delay(400); val r = runCatching { MApi.songs(q) }.getOrDefault(emptyList()).take(5); found.removeAllViews()
            if (r.isEmpty()) found.put(context.tText("Nada pra essa busca.", 13f, 600, G.mut), MATCH, l = 4, t = 8, b = 8)
            r.forEach { s -> found.put(context.row { tag = s; padDp(0, 5, 0, 5); put(MCover(context, 12f).apply { set(s.art) }, 44, 44, r = 11); put(context.col { put(context.tText(s.title, 14.5f, 700, G.text, 1), MATCH); put(context.tText("${s.artist} · ${clock(s.sec)}", 12.5f, 500, G.mut, 1), MATCH, t = 2) }, weight = 1f); put(context.tIcon("plus", 20f).apply { tap { Mus.addToQueue(s) } }, 42, 42, l = 8); mark(this, s) }, MATCH) }
        }
    }
    private fun mark(r: LinearLayout, s: Song) { val on = Mus.inQueue(s.id); (r.getChildAt(2) as ImageView).apply { setTIcon(if (on) "check" else "plus", 20f, if (on) T.W else G.text); background = oval(if (on) T.RED else G.inner); contentDescription = (if (on) "Tirar da fila: " else "Adicionar à fila: ") + s.title } }
}

/** VIBE: the player of an episode, with the drawing of the prototype */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PPlayerView(private val a: BaseActivity, private val onClose: () -> Unit) : FrameLayout(a) {
    private val from = a.tText("", 13f, 700, lines = 1).apply { gravity = Gravity.CENTER }; private val cover = MCover(a, 28f)
    private val title = a.tText("", 21f, 900, lines = 4, lineHeight = 1.25f).apply { gravity = Gravity.CENTER }; private val show = a.tText("", 14.5f, 600, T.MUT, 2).apply { gravity = Gravity.CENTER; tap { goShow() } }
    private val seek = MSeek(a, 8); private val gone = a.tText("0:00", 12f, 700, T.MUT2); private val rest = a.tText("", 12f, 700, T.MUT2)
    private val main = a.tIcon("play", 34f, T.ONT).apply { background = oval(T.ON); contentDescription = "Tocar ou pausar o episódio"; tap { Pod.toggle() } }
    private fun skip(icon: String, label: String, s: Int) = a.col { gravity = Gravity.CENTER; background = oval(T.PANEL, dp(1), T.LINE); put(a.tIcon(icon, 24f, stroke = 1.9f), 26, 26); put(a.tText("15", 11f, 900, lines = 1)); contentDescription = label; tap { Pod.seekBy(s) } }
    private val speeds = a.row { gravity = Gravity.CENTER }
    private val chapBtn = act("list", "Ver os capítulos") { chapOn = !chapOn; draw() }; private val moon = act("moon", "Dormir") { val o = Pod.sleepOpts; Pod.sleep(o[(o.indexOf(asked) + 1) % o.size].also { asked = it }); a.tToast(if (asked == 0) "Dormir desligado" else "Dormir em $asked min") }; private val down = act("dlSimple", "Baixar este episódio") { Pod.ep?.let { PLib.toggleDownload(a, it); draw() } }
    private val sleep = a.tText("", 12.5f, 800, T.ACC, 1).apply { gravity = Gravity.CENTER; visibility = GONE }
    private val chaps = a.col { background = shape(T.PANEL, dp(20).toFloat(), dp(1), T.LINE); padDp(10, 16, 10, 10); visibility = GONE }
    private val queue = a.col { background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(4, 16, 4, 12) }
    private var asked = 0; private var chapOn = false; private var ticks: Job? = null; var opened = false; private set
    private fun act(icon: String, label: String, f: () -> Unit) = a.tIcon(icon, 26f, T.SOFT, 1.9f).apply { contentDescription = label; tap { f() } }
    private val page = a.col {
        padDp(18, 12, 18, 26); clipToPadding = false; clipChildren = false
        put(a.row { put(a.tIcon("down", 24f, stroke = 2.2f).apply { contentDescription = "Fechar o player"; tap { close() } }, 44, 44); put(a.col { put(a.tText("Tocando de", 12f, 600, T.MUT, 1).apply { gravity = Gravity.CENTER }, MATCH); put(from, MATCH) }, weight = 1f); put(View(a), 44, 1) }, MATCH)
        put(object : FrameLayout(a) { override fun onMeasure(w: Int, h: Int) { val s = minOf(MeasureSpec.getSize(w) * 86 / 100, dp(322)); super.onMeasure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY)) } }.apply { put(cover, MATCH, MATCH) }, MATCH, t = 22, g = Gravity.CENTER_HORIZONTAL)
        put(title, MATCH, t = 20); put(show, MATCH, t = 5); put(seek, MATCH, 44, l = -8, t = 8, r = -8); put(a.row { put(gone, weight = 1f); put(rest) }, MATCH, t = -6)
        put(a.row { gravity = Gravity.CENTER; put(skip("back15", "Voltar 15 segundos", -15), 60, 60); put(main, 76, 76, l = 24, r = 24); put(skip("fwd15", "Avançar 15 segundos", 15), 60, 60) }, MATCH, t = 14)
        put(speeds, MATCH, t = 18); put(a.row { gravity = Gravity.CENTER; put(chapBtn, 48, 48); put(moon, 48, 48, l = 44, r = 44); put(down, 48, 48) }, MATCH, t = 20); put(sleep, MATCH, t = 8); put(chaps, MATCH, t = 16); put(queue, MATCH, t = 18)
    }
    private val scroll = object : android.widget.ScrollView(a) {
        private var y0 = 0f
        /** pulling down from the top closes, like the music player */
        override fun dispatchTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN) y0 = if (scrollY == 0) e.rawY else Float.MAX_VALUE; if (e.actionMasked == MotionEvent.ACTION_UP && scrollY == 0 && y0 != Float.MAX_VALUE && e.rawY - y0 > dp(140)) close(); return super.dispatchTouchEvent(e) }
    }.apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(page, LayoutParams(MATCH, WRAP)) }
    init { setBackgroundColor(T.BG); isClickable = true; visibility = GONE; elevation = dp(40).toFloat(); addView(scroll, LayoutParams(MATCH, MATCH)); seek.onSeek = { f -> Pod.seek((f * Pod.duration).toLong()) }; seek.onDrag = { f -> scroll.requestDisallowInterceptTouchEvent(f != null); if (f != null) gone.text = TFmt.time((f * Pod.duration / 1000).toLong()) } }
    private val watch = androidx.lifecycle.Observer<Int> { draw() }
    fun open() {
        if (opened) return; opened = true; visibility = VISIBLE; bringToFront(); scroll.scrollTo(0, 0); scroll.setPadding(0, statusInset(), 0, navInset())
        translationY = resources.displayMetrics.heightPixels.toFloat(); animate().translationY(0f).setDuration(if (T.reduceMotion(context)) 0L else 300L).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        TToast.push(this); Pod.changed.observe(a, watch); PLib.changed.observe(a, watch); ticks = TState.scope.launch { while (true) { time(); delay(400) } }
    }
    fun back(): Boolean { if (!opened) return false; close(); return true }
    fun close() { if (!opened) return; opened = false; ticks?.cancel(); Pod.changed.removeObserver(watch); PLib.changed.removeObserver(watch); TToast.pop(this); animate().translationY(height.toFloat()).setDuration(if (T.reduceMotion(context)) 0L else 240L).withEndAction { if (!opened) visibility = GONE }.start(); onClose() }
    private fun goShow() { val e = Pod.ep ?: return; if (e.showId.isEmpty()) return; close(); MHost.of(a)?.openShow(PLib.follow(e.showId) ?: Show(e.showId, e.showTitle, "", e.showArt ?: e.art, own = e.yt)) }
    private fun time() { val p = Pod.position; val d = Pod.duration; if (d > 0) { seek.fraction = p.toFloat() / d; rest.text = "-" + TFmt.time((d - p).coerceAtLeast(0) / 1000) }; gone.text = TFmt.time(p / 1000)
        val s = Pod.sleepLabel(); sleep.text = s.orEmpty(); sleep.visibility = if (s == null) GONE else VISIBLE; if (s == null) asked = 0; mark() }
    private fun mark() { if (!chapOn) return; val now = Pod.marks.indexOfLast { it.sec * 1000L <= Pod.position + 300 }; for (i in 1 until chaps.childCount) { val on = i - 1 == now; chaps.getChildAt(i).background = if (on) shape(T.red(0x29), dp(14).toFloat()) else null } }
    private var sig = ""
    private fun draw() {
        val e = Pod.ep ?: run { close(); return }
        from.text = Pod.from.ifEmpty { e.showTitle }; if (cover.tag != e.id) { cover.tag = e.id; cover.set((e.art ?: e.showArt)) }
        title.text = e.title; show.text = listOf(e.showTitle, e.date.vAgo()).filter { it.isNotEmpty() }.joinToString(" • ")
        main.setTIcon(if (Pod.wanted) "pause" else "play", 34f, T.ONT); main.alpha = if (Pod.loading) .6f else 1f
        val k = "${Pod.speed}|${e.id}|${Pod.marks.size}|$chapOn|${PLib.queue.joinToString { it.id }}"
        if (k != sig) { sig = k
            speeds.removeAllViews(); listOf(1f, 1.25f, 1.5f, 2f).forEachIndexed { i, v -> speeds.put(a.vChip((if (v % 1 == 0f) "${v.toInt()}" else "$v".replace(".", ",")) + "x", Pod.speed == v) { Pod.speed(v) }, l = if (i == 0) 0 else 8) }
            chaps.visibility = if (chapOn) VISIBLE else GONE; chaps.removeAllViews(); chaps.put(a.tText("Capítulos", 14f, 800), l = 8, b = 6)
            if (Pod.marks.isEmpty()) chaps.put(a.tText("Este episódio não trouxe capítulos.", 13.5f, 500, T.MUT), MATCH, l = 8, b = 8)
            Pod.marks.forEach { m -> chaps.put(a.row { padDp(8, 11, 8, 11); put(a.tText(TFmt.time(m.sec.toLong()), 12.5f, 800, T.ACC, 1), 58); put(a.tText(m.title, 14f, 700, lines = 2), weight = 1f); contentDescription = "Ir para ${m.title}"; tap { Pod.seek(m.sec * 1000L); if (!Pod.wanted) Pod.resume() } }, MATCH) }
            queue.removeAllViews(); queue.put(a.row { padDp(12, 0, 12, 6); put(a.tIcon("list", 20f, T.RED, 2f), 20, 20, r = 8); put(a.tText("A seguir na fila", 15f, 800)) }, MATCH)
            val q = PLib.queue.filter { it.id != e.id }; if (q.isEmpty()) queue.put(a.vEmpty("list", "Fila vazia", "Adicione episódios à fila pra continuarem depois deste."), MATCH, l = 10, r = 10, b = 4) else { q.take(6).forEach { x -> queue.put(VEpRow(a).apply { bind(x, "Fila") }, MATCH) }; queue.put(a.tText("Depois deste episódio, toca o próximo da fila.", 12.5f, 600, T.MUT2), MATCH, l = 12, t = 4) }
        }
        queue.eachEp { it.mark() }; val d = e.id in PLib.downloads
        chapBtn.setTIcon("list", 26f, if (chapOn) T.RED else T.SOFT, 1.9f); chapBtn.background = if (chapOn) oval(T.red(0x29)) else null; moon.setTIcon("moon", 26f, if (Pod.sleepAt != 0L) T.RED else T.SOFT, 1.9f); moon.background = if (Pod.sleepAt != 0L) oval(T.red(0x29)) else null
        down.setTIcon(if (d) "check" else "dlSimple", 26f, if (d) T.RED else T.SOFT, 1.9f); down.background = if (d) oval(T.red(0x29)) else null; time()
    }
}
