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

/** colors of the player: white over the picture, the same in the two themes */
internal object G {
    private fun c(v: Long) = v.toInt()
    val text = c(0xFFFFFFFF); val mut = c(0xFFCFCFD4); val faint = c(0xFFAAAAAA); val edge = c(0x24FFFFFF); val circle = c(0xC7101013); val inner = c(0x21FFFFFF); val shade = intArrayOf(0x66000000, 0, 0, 0)
}

/** VIBE: the music player of the prototype: picture or loop over the whole screen, and what is written melts in from below */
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
    private fun circle(icon: String, size: Float, label: String, act: () -> Unit) = a.tIcon(icon, size, G.text, 2.2f).apply { background = oval(G.circle); contentDescription = label; tap { act() } }

    // ---- top: close, Música|Clipe and the options; in Clipe, the discreet turn below them
    private val swMusic = side("music", "Música") { Mus.setClip(false) }; private val swClip = side("clip", "Clipe") { Mus.setClip(true) }
    private val switch = a.row { background = shape(G.circle, dp(99).toFloat()); padDp(4, 4, 4, 4); put(swMusic, h = 36); put(swClip, h = 36) }
    private val turn = circle("expand", 19f, "Girar o clipe") { rotate() }
    private val top = a.row { padDp(16, 14, 16, 0); put(circle("down", 20f, "Fechar o player") { close() }, 42, 42); put(FrameLayout(a).apply { put(switch, WRAP, WRAP, Gravity.CENTER) }, weight = 1f); put(circle("dotsH", 21f, "Mais opções do player") { menu() }, 42, 42) }
    private val hint = a.row { background = shape(0x8C0A0A0C.toInt(), dp(99).toFloat(), dp(1), 0x38FFFFFF); padDp(13, 8, 13, 8); put(a.dIcon("swipe", 18f, stroke = 2.2f), 18, 18, r = 8); put(a.dText("Deslize na arte pra trocar de música", 12.5f, 800, lines = 1)); visibility = GONE }

    // ---- the card
    private val title = a.tText("", 22f, 900, G.text, 2, tracking = -.3f, lineHeight = 1.15f); private val artist = a.tText("", 14.5f, 600, G.mut, 1).apply { tap { goArtist() } }
    private val fromIcon = a.dIcon("music", 15f, stroke = 2f); private val fromText = a.dText("", 12f, 800, lines = 1)
    private val from = a.row { background = shape(G.inner, dp(99).toFloat()); padDp(13, 0, 13, 0); put(fromIcon, 15, 15, r = 7); put(fromText); tap { sourceSheet(); stay() } }
    private fun sourceSheet() { val x = Mus.source() ?: return; val s = TSheet(a); s.title("De onde vem o som")
        s.body.put(a.tText(x.said, 13.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22, b = 8)
        listOf("Origem" to (if (x.from == "Baixada") "Baixada pelo Vibe" else x.from), "Formato" to x.format, "Taxa" to x.rate, "Profundidade" to x.bits, "Frequência" to x.hertz).forEach { (n, v) -> if (v != null) { s.body.put(View(a).apply { setBackgroundColor(T.LN) }, MATCH, 1, l = 22, r = 22)
            s.body.put(a.row { padDp(22, 0, 22, 0); put(a.tText(n, 15f, 800, lines = 1), weight = 1f); put(a.tText(v, 14f, 600, T.MUT, 1)) }, MATCH, 50) } }
        s.show() }
    private fun source() { val x = Mus.source(); val t = x?.short.orEmpty(); if (fromText.text.toString() == t) return
        fromText.text = t; from.contentDescription = "De onde vem o som: $t"; fromIcon.setTIcon(if (x?.from == "Arquivo do celular") "folder" else if (x?.from == "Baixada") "check" else "music", 15f, G.text, 2f); from.visibility = if (t.isEmpty()) INVISIBLE else VISIBLE }
    private val seek = MSeek(a, 8); private val gone = a.tText("0:00", 12f, 700, G.faint); private val remain = a.tText("", 12f, 700, G.faint)
    private val main = a.dIcon("play", 34f).apply { background = oval(T.RED); contentDescription = "Tocar ou pausar"; tap { Mus.toggle() } }
    private val heart = step("vheart", "Curtir neste celular") { Mus.song?.let { MLib.toggleLike(a, it) } }
    private val shuffle = step("vshuffle", "Aleatório") { Mus.toggleShuffle() }; private val repeat = step("loop", "Repetir") { Mus.cycleRepeat() }
    private fun pill(icon: String, t: String, act: () -> Unit) = a.row { gravity = Gravity.CENTER; background = shape(G.inner, dp(99).toFloat()); tag = icon; put(a.dIcon(icon, 18f, stroke = 2f), 18, 18, r = 7); put(a.dText(t, 13.5f, 800, lines = 1)); contentDescription = t; tap { act(); stay() } }
    private fun LinearLayout.say(icon: String, t: String, col: Int) { (getChildAt(0) as ImageView).setTIcon(icon, 18f, col, 2f); (getChildAt(1) as TextView).let { it.text = t; it.setTextColor(col) }; contentDescription = t }
    private val pWords = pill("words", "Letra") { if (Mus.lyrics == null) a.tToast("Não achei letra pra essa música") else { closeQueue(); wordsOn = !wordsOn; draw() } }
    private val pDown = pill("dlSimple", "Baixar") { Mus.song?.let { if (it.local) a.tToast("Essa já está no seu celular") else MLib.toggleDownload(a, it) } }
    private val pNext = pill("upnext", "A seguir") { if (queue == null) openQueue() else closeQueue() }
    private val one = a.dText("1", 10f, 900, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.RED, dp(8).toFloat()) }
    private val lines = List(5) { a.tText("", 17f, 800, G.faint, lines = 2, lineHeight = 1.25f).apply { padDp(0, 5, 0, 5) } }
    /** always the same height, so the player doesn't jump at each line */
    private val linesBox = a.col { gravity = Gravity.CENTER_VERTICAL; clipChildren = true }
    private val sungCol = 0xFFFF5A4E.toInt()
    private val trans = a.tText("Traduzir", 12.5f, 800, G.text, 1).apply { gravity = Gravity.CENTER; padDp(13, 0, 13, 0); visibility = GONE; tap { V.translate = !V.translate; if (V.translate) translate(true) else { said.visibility = GONE; draw() }; stay() } }
    private val said = a.tText("", 11.5f, 700, G.faint, 2, 1.4f).apply { visibility = GONE }
    private val wordsName = a.tText("Letra", 14f, 800, G.text, 1)
    /** "Texto parado": all of it, scrolled by hand */
    private val stillText = a.tText("", 16f, 700, G.text, lineHeight = 1.55f).apply { padDp(0, 4, 0, 16) }; private var stillOf: String? = null
    private val still = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(26)); addView(stillText); visibility = GONE }
    private val words = a.col { background = shape(G.inner, dp(18).toFloat()); padDp(17, 10, 17, 12); put(a.row { put(wordsName, weight = 1f); put(trans, h = 36); put(a.tText("Aa", 15f, 900, G.text, 1).apply { gravity = Gravity.CENTER; contentDescription = "Jeito de mostrar a letra"; tap { kinds(); stay() } }, 44, 36, l = 4, r = -8) }, MATCH); put(said, MATCH, t = 2, b = 3); lines.forEach { linesBox.put(it, MATCH) }; put(linesBox, MATCH, 214); put(still, MATCH, 250); visibility = GONE }
    /** each way shows itself with the line that is playing now */
    private fun kinds() { val s = TSheet(a); s.title("Jeito da letra"); val l = Mus.lyrics?.lines.orEmpty(); val timed = l.any { it.words.isNotEmpty() }
        val now = l.lastOrNull { it.ms <= Mus.position + 150 && it.text.length > 8 }?.text ?: l.firstOrNull { it.text.length > 8 }?.text ?: "A noite cai devagar na cidade"; val t = now.split(" ").take(6).joinToString(" "); val half = t.indexOf(' ', t.length / 2).let { if (it < 0) t.length / 2 else it }; val word = t.lastIndexOf(' ', half - 1) + 1
        fun paint(vararg p: Triple<Int, Int, Int>) = android.text.SpannableString(t).apply { p.forEach { (x, y, c) -> if (y > x) setSpan(android.text.style.ForegroundColorSpan(c), x, y.coerceAtMost(length), 0) } }
        val soft = 0x66FFFFFF; val pace = if (timed) "" else " Nessa música o ritmo é aproximado."
        listOf(paint(Triple(0, t.length, T.W)) to "A linha de agora fica grande, uma de cada vez.", paint(Triple(0, word, T.W), Triple(word, half, sungCol), Triple(half, t.length, 0x1FFFFFFF)) to "As palavras aparecem uma a uma, e a de agora fica vermelha.$pace", paint(Triple(0, half, sungCol), Triple(half, t.length, soft)) to "A frase já está escrita e vai enchendo de vermelho.$pace", paint(Triple(0, t.length, 0xE6FFFFFF.toInt())) to "A letra inteira, pra você rolar com o dedo.").forEachIndexed { i, (x, d) ->
            s.body.put(a.col { background = shape(if (V.words == i) 0xFF2A1413.toInt() else 0xFF17171A.toInt(), dp(20).toFloat(), dp(if (V.words == i) 2 else 1), if (V.words == i) T.RED else 0x1FFFFFFF); padDp(17, 14, 17, 14)
                put(a.row { put(a.dText(V.wordKinds[i], 14f, 900, lines = 1), weight = 1f); if (V.words == i) put(a.dIcon("check", 18f, T.RED, 2.6f), 18, 18) }, MATCH)
                put(a.dText("", listOf(21f, 20f, 18f, 14.5f)[i], 900, lines = if (i == 3) 2 else 1).apply { text = if (i == 3) l.map { it.text }.filter { it.isNotEmpty() }.take(2).joinToString("\n").ifEmpty { t } else x }, MATCH, t = 9); put(a.dText(d, 12.5f, 600, 0xFFAAAAB0.toInt()), MATCH, t = 7)
                contentDescription = V.wordKinds[i]; tap { s.dismiss(); V.words = i; stillOf = null; if (!wordsOn && Mus.lyrics != null) { closeQueue(); wordsOn = true }; draw() } }, MATCH, l = 18, r = 18, b = 10) }
        s.show() }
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
    private val card: FrameLayout; private val body: LinearLayout
    // ---- lying down, in Música: the cover (or the lyrics) at the left, everything else at the right
    private val side = FrameLayout(a).apply { addView(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }, LayoutParams(MATCH, MATCH)); round(26f); visibility = GONE }
    private val sideWords = FrameLayout(a).apply { visibility = GONE }
    private val lying get() = land && !Mus.clipMode; private var lay = false
    private fun lie() {
        val on = lying && !pipOn; if (on == lay) return; lay = on
        (words.parent as? android.view.ViewGroup)?.removeView(words)
        if (on) sideWords.addView(words, LayoutParams(MATCH, WRAP, Gravity.CENTER_VERTICAL)) else body.put(words, MATCH, t = 14).also { body.removeView(queueBox); body.put(queueBox, MATCH, 300, t = 14) }
        place(); card.background?.invalidateSelf()
    }
    private val making = a.row { background = shape(0x8C0A0A0C.toInt(), dp(99).toFloat(), dp(1), 0x38FFFFFF); padDp(13, 8, 14, 8); put(a.dIcon("clip", 16f, stroke = 2.2f), 16, 16, r = 8); put(a.dText("Preparando o clipe…", 12.5f, 800, lines = 1)); visibility = GONE }
    private var artOf: String? = null; private var ticks: Job? = null; private var full = false; private var wordsOn = false; private var pop: View? = null; private var pipOn = false
    var opened = false; private set

    private fun side(icon: String, label: String, act: () -> Unit) = a.row { gravity = Gravity.CENTER; padDp(17, 0, 17, 0); put(a.tText(label, 13.5f, 800, lines = 1)); contentDescription = label; tap { act(); stay() } }
    private fun step(icon: String, label: String, act: () -> Unit) = a.tIcon(icon, 28f, G.text).apply { contentDescription = label; tap { act(); stay() } }

    init {
        setBackgroundColor(T.K); isClickable = true; visibility = GONE; elevation = dp(40).toFloat()
        if (android.os.Build.VERSION.SDK_INT >= 31) far.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(24).toFloat(), dp(24).toFloat(), android.graphics.Shader.TileMode.CLAMP))
        addView(art, LayoutParams(MATCH, MATCH)); addView(shade, LayoutParams(MATCH, MATCH))
        body = a.col {
            padDp(22, 80, 22, 22); clipToPadding = false; clipChildren = false
            put(a.row { put(a.col { put(title, MATCH); put(artist, MATCH, t = 4) }, weight = 1f, r = 12); put(heart, 48, 48, r = -8) }, MATCH)
            put(from, WRAP, 32, t = 10)
            put(seek, MATCH, 40, l = -8, t = 8, r = -8); put(a.row { put(gone, weight = 1f); put(remain) }, MATCH, t = -5)
            put(a.row { listOf(shuffle to 48, step("vprev", "Anterior") { Mus.prev() } to 48, main to 72, step("vnext", "Próxima") { Mus.next() } to 48, FrameLayout(a).apply { put(repeat, MATCH, MATCH); put(one, 16, 16, Gravity.TOP or Gravity.END, t = 6, r = 4) } to 48).forEachIndexed { i, (v, s) -> if (i > 0) put(View(a), h = 1, weight = 1f); put(v, s, s) } }, MATCH, t = 10)
            put(a.row { put(pWords, h = 50, weight = 1f); put(pDown, h = 50, weight = 1f, l = 8); put(pNext, h = 50, weight = 1f, l = 8) }, MATCH, t = 16)
            put(words, MATCH, t = 14); put(queueBox, MATCH, 300, t = 14)
        }
        card = FrameLayout(a).apply { background = object : android.graphics.drawable.Drawable() {
            private val p = Paint()
            override fun draw(cv: Canvas) { if (lay) return; val h = bounds.height().toFloat(); p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, intArrayOf(0, 0xCC000000.toInt(), T.K, T.K), floatArrayOf(0f, (dp(118) / h).coerceAtMost(.4f), .75f, 1f), android.graphics.Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, bounds.width().toFloat(), h, p) }
            override fun setAlpha(x: Int) {}
            override fun setColorFilter(f: android.graphics.ColorFilter?) {}
            @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }; addView(body, LayoutParams(MATCH, WRAP)); isClickable = true }
        card.addOnLayoutChangeListener { _, _, t, _, _, _, ot, _, _ -> if (t != ot) post { fit() } }
        addView(side, LayoutParams(0, 0)); addView(sideWords, LayoutParams(0, MATCH)); addView(making, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        addView(top, LayoutParams(MATCH, WRAP)); addView(turn, LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END)); addView(hint, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL)); addView(card, LayoutParams(MATCH, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        seek.onSeek = { f -> Mus.seek((f * Mus.duration).toLong()); stay() }
        seek.onDrag = { f -> if (f != null) gone.text = TFmt.time((f * Mus.duration / 1000).toLong()) }
    }

    fun open() {
        if (opened) return
        opened = true; full = false; visibility = VISIBLE; bringToFront(); place(); bars(true, 0); clock(false)
        translationY = resources.displayMetrics.heightPixels.toFloat(); animate().translationY(0f).setDuration(if (T.reduceMotion(context)) 0L else 300L).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        TToast.push(this, card)
        Mus.image.attach(clip); Mus.changed.observe(a, watch); MLib.changed.observe(a, watch)
        ticks = TState.scope.launch { while (true) { time(); delay(if (wordsOn && V.words in 1..2) 60 else 160) } }
        if (!PreferenceHelper.getBoolean("vibe_swipe_hint", false)) { hint.visibility = VISIBLE; hint.alpha = 1f; hint.postDelayed({ noHint() }, 6000) }
    }
    /** in Claro the clock of the phone is dark, and over the picture it has to be white */
    private fun clock(app: Boolean) { if (T.light) androidx.core.view.WindowCompat.getInsetsController(a.window, a.window.decorView).isAppearanceLightStatusBars = app }
    private fun noHint() { if (hint.visibility != VISIBLE) return; PreferenceHelper.putBoolean("vibe_swipe_hint", true); hint.animate().alpha(0f).setDuration(400).withEndAction { hint.visibility = GONE }.start() }
    private fun place() {
        val s = statusInset(); top.setPadding(dp(16), s + dp(14), dp(16), 0); (hint.layoutParams as LayoutParams).topMargin = s + dp(72); (turn.layoutParams as LayoutParams).apply { topMargin = s + dp(66); rightMargin = dp(16) }
        val w = resources.displayMetrics.widthPixels; val h = resources.displayMetrics.heightPixels; (making.layoutParams as LayoutParams).topMargin = s + dp(72)
        if (lay) {
            val q = minOf(h - dp(92), (w * .36f).toInt()); side.layoutParams = LayoutParams(q, q, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = (w * .25f).toInt() - q / 2; topMargin = dp(16) }
            sideWords.layoutParams = LayoutParams((w * .44f).toInt(), LayoutParams.MATCH_PARENT, Gravity.START).apply { leftMargin = dp(28); topMargin = dp(62); bottomMargin = dp(14) }
            (card.layoutParams as LayoutParams).apply { width = (w * .47f).toInt(); gravity = Gravity.END or Gravity.CENTER_VERTICAL; topMargin = dp(22) }; body.setPadding(dp(8), dp(6), dp(30), dp(4))
        } else { (card.layoutParams as LayoutParams).apply { width = if (land) dp(480) else LayoutParams.MATCH_PARENT; gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; topMargin = 0 }; body.setPadding(dp(22), dp(80), dp(22), navInset() + dp(22)) }
        // lying down it goes beside the options, away from the heart
        (turn.layoutParams as LayoutParams).apply { topMargin = s + dp(if (lay) 14 else 66); rightMargin = dp(if (lay) 68 else 16) }; turn.requestLayout()
        card.requestLayout()
    }
    private val watch = androidx.lifecycle.Observer<Int> { draw() }

    fun back(): Boolean { if (!opened) return false; if (pop != null) { closeMenu(); return true }; if (queue != null) { closeQueue(); return true }; if (wordsOn) { wordsOn = false; draw(); return true }; if (land) { rotate(); return true }; close(); return true }
    fun close() {
        if (!opened) return
        opened = false; clock(true); closeMenu(); if (land) rotate(); closeQueue(); if (Mus.clipMode) Mus.setClip(false)
        ticks?.cancel(); drift.cancel(); removeCallbacks(hide); removeCallbacks(hold); Mus.changed.removeObserver(watch); MLib.changed.removeObserver(watch); TToast.pop(this)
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
        if (land) { closeQueue(); if (Mus.clipMode) wordsOn = false }
        // standing up again, everything that hid by itself comes back
        full = land && Mus.clipMode; removeCallbacks(hide); post { if (opened) { place(); bars(!full, 0); draw() } }; postDelayed({ if (opened) { place(); fit() } }, 450)
    }
    /** floating window: only the clip */
    fun pip(on: Boolean) { pipOn = on; closeMenu(); listOf(top, card, shade, turn).forEach { it.visibility = if (on) GONE else VISIBLE }; hint.visibility = GONE; making.visibility = GONE; if (on) { side.visibility = GONE; sideWords.visibility = GONE }; if (!on) { full = false; bars(true, 0) }; post { fit() } }
    val floats get() = opened && Mus.clipMode && Mus.wanted && Mus.image.shown && V.floating

    // ---------------- picture ----------------
    private val at = RectF(); private var moving: android.animation.ValueAnimator? = null
    /** how a picture can be shown without being stretched beyond what it really has: whole screen, down to the card, or whole */
    private val FULL = 0; private val TOP = 1; private val WHOLE = 2
    private fun bottom() = if (land || card.height == 0) height.toFloat() else (card.top + dp(if (Mus.clipMode) 14 else 66)).toFloat()
    private fun mid(iw: Float, ih: Float, f: Float, cy: Float) = RectF(width / 2f - iw * f / 2, cy - ih * f / 2, width / 2f + iw * f / 2, cy + ih * f / 2)
    /** as big as [f], with the people of the picture in the middle, never leaving an empty side */
    private var people: List<Float>? = null
    private fun aim(iw: Float, ih: Float, f: Float, cy: Float): RectF { val r = mid(iw, ih, f, cy); val x = people ?: return r; val w = r.width(); if (w <= width + 1) return r; val go = (width / 2f - w * VLoop.between(x, width / w)).coerceIn(width - w, 0f); r.offsetTo(go, r.top); return r }
    private fun whole(iw: Float, ih: Float, top: Float, end: Float) = mid(iw, ih, minOf(width / iw, (end - top).coerceAtLeast(dp(60).toFloat()) / ih), (top + end) / 2)
    private fun room(iw: Float, ih: Float): Pair<Int, RectF> {
        val w = width.toFloat(); val h = height.toFloat()
        val all = maxOf(w / iw, h / ih); if (all <= 2.4f) return FULL to aim(iw, ih, all, h / 2)
        val b = if (land) h else (bottom() + dp(44)).coerceAtMost(h); val upper = maxOf(w / iw, b / ih); if (upper <= 4.6f) return (if (land) FULL else TOP) to aim(iw, ih, upper, b / 2)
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
            else if (!land) { loopOk = true; kind = FULL; move(mid(iw, ih, maxOf(width / iw, height / ih), height / 2f), false) }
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
            val who = if (b != null && b.width > b.height * 1.2f) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { VLoop.faces(b) } else null
            if (artOf != s.id) return@launch
            people = who; cover.setImageBitmap(b); (side.getChildAt(0) as ImageView).setImageBitmap(b); far.setImageBitmap(if (b == null || android.os.Build.VERSION.SDK_INT >= 31) b else runCatching { Bitmap.createScaledBitmap(b, 24, 24 * b.height / b.width.coerceAtLeast(1), true) }.getOrDefault(b))
            if (b == null) cover.background = grad(0xFFFF5C6C.toInt(), 0xFFA4133C.toInt()) else cover.background = null
            cover.post { fit() }
        }
    }

    // ---------------- drawing ----------------
    private fun draw() {
        val s = Mus.song ?: run { close(); return }
        picture(s); val c = Mus.clipMode; val has = Mus.clip != null && !Mus.offline
        switch.visibility = if (has) VISIBLE else GONE; turn.visibility = if (!c || has) VISIBLE else GONE; turn.contentDescription = if (land) "Voltar em pé" else "Deitar o player"; lie(); making.visibility = if (!c && !land && !pipOn && !Mus.image.shown && VLoop.busy(s.id) && hint.visibility != VISIBLE) VISIBLE else GONE; turn.setTIcon(if (land) "shrink" else "expand", 19f, G.text, 2.2f)
        listOf(swMusic to !c, swClip to c).forEach { (v, on) -> v.background = if (on) shape(T.W, dp(99).toFloat()) else null; v.isSelected = on; (v.getChildAt(0) as TextView).setTextColor(if (on) T.K else T.W) }
        fit(); val seen = Mus.image.shown && (has || !c) && loopOk; drifting(opened && !c && !seen && (V.back == 0 || V.back == 2) && Mus.wanted); clip.animate().alpha(if (seen) 1f else 0f).setDuration(350).withEndAction { cover.alpha = if (seen) 0f else 1f }.start()
        if (!seen) cover.alpha = 1f
        title.text = s.title; artist.text = s.artist; artist.contentDescription = "Ir pro artista: ${s.artist}"
        val liked = MLib.liked(s.id); heart.setTIcon(if (liked) "vheartFull" else "vheart", 28f, if (liked) T.RED else G.text, 1.9f)
        val dl = MLib.downloaded(s.id); val wait = MLib.waiting(s.id)
        pDown.say(if (dl) "check" else if (wait) "clock" else "dlSimple", if (dl) "Baixada" else if (wait) "Baixando" else "Baixar", if (dl) 0xFFFF6B61.toInt() else T.W)
        pWords.say("words", "Letra", if (wordsOn) 0xFFFF6B61.toInt() else T.W); pWords.alpha = if (Mus.lyrics == null) .45f else 1f; pNext.say("upnext", "A seguir", if (queue != null) 0xFFFF6B61.toInt() else T.W)
        shuffle.setTIcon("vshuffle", 24f, if (Mus.shuffle) T.RED else G.text, 2f); repeat.setTIcon("loop", 24f, if (Mus.repeat > 0) T.RED else G.text, 2f); one.visibility = if (Mus.repeat == 2) VISIBLE else GONE
        shuffle.contentDescription = "Aleatório: " + if (Mus.shuffle) "ligado" else "desligado"; repeat.contentDescription = "Repetir: " + listOf("desligado", "tudo", "esta música")[Mus.repeat]
        main.setTIcon(if (Mus.wanted) "pause" else "play", 34f, T.W); main.alpha = if (Mus.loading) .6f else 1f
        language(); if (wordsOn && V.translate && pt == null && tag != null && transJob?.isActive != true) translate(false)
        trans.background = shape(if (V.translate) T.RED else G.inner, dp(99).toFloat(), dp(1), G.edge); trans.setTextColor(if (V.translate) T.W else G.text); trans.contentDescription = if (V.translate) "Tradução ligada" else "Traduzir a letra"
        if (wordsOn && Mus.lyrics == null) wordsOn = false; words.visibility = if (wordsOn) VISIBLE else GONE
        if (!pipOn) { val w = lay && wordsOn; side.visibility = if (lay && !w) VISIBLE else GONE; sideWords.visibility = if (w) VISIBLE else GONE; pic.visibility = if (lay) INVISIBLE else VISIBLE; far.alpha = if (lay) .42f else .5f }
        queue?.draw(); time()
    }
    private fun time() {
        source(); val p = Mus.position; val d = Mus.duration
        if (d > 0) { seek.fraction = p.toFloat() / d; remain.text = "-" + TFmt.time((d - p).coerceAtLeast(0) / 1000) }
        gone.text = TFmt.time(p / 1000); val l = Mus.lyrics
        if (wordsOn && l != null) {
            val kind = V.words; val timed = l.lines.any { it.words.isNotEmpty() }
            wordsName.text = "Letra" + if (timed || kind == 0 || kind == 3) "" else " · ritmo aproximado"
            still.visibility = if (kind == 3) VISIBLE else GONE; linesBox.visibility = if (kind == 3) GONE else VISIBLE
            if (kind == 3) { val p2 = if (V.translate) pt else null; val k = "${Mus.song?.id}|${l.source}|${p2 != null}"
                if (stillOf != k) { stillOf = k; stillText.text = l.lines.withIndex().joinToString("\n") { (i, x) -> x.text.ifEmpty { "" } + (p2?.getOrNull(i)?.takeIf { it.isNotBlank() && !it.equals(x.text, true) }?.let { "\n   $it" } ?: "") } + "\n\n" + l.source; still.scrollTo(0, 0) }
                return }
            val at = l.lines.indexOfLast { it.ms <= p + 150 }; val from = (at - 1).coerceAtLeast(0); val p2 = if (V.translate) pt else null
            // word by word: only the line before and the one of now, because the next ones didn't come yet
            val many = if (kind == 1) 2 else if (p2 != null) 3 else if (kind == 0) 4 else 5
            lines.forEachIndexed { i, v -> val k = from + i; val t = l.lines.getOrNull(k)?.text?.takeIf { i < many && (kind != 1 || k <= maxOf(at, 0)) }; v.visibility = if (t == null) GONE else VISIBLE; if (t == null) return@forEachIndexed
                val o = t.ifEmpty { "♪" }; val y = p2?.getOrNull(k)?.takeIf { it.isNotBlank() && !it.equals(o, true) }; val now = k == at; val done = if (now && kind > 0 && t.isNotEmpty()) sung(l, k, p) else -1
                val key = "$k|$o|$y|$now|$done|$kind"; if (v.tag == key) return@forEachIndexed; v.tag = key
                v.sizePx(if (!now) 15.5f else if (o.length > 44) 20f else listOf(25f, 24f, 21f)[kind]); v.maxLines = if (y == null) (if (now) 3 else 1) else 4
                v.setTextColor(if (now) (if (done < 0) G.text else if (kind == 1) 0x14FFFFFF else 0x6BFFFFFF) else if (k < at) 0x73FFFFFF else 0x9EFFFFFF.toInt())
                val x = android.text.SpannableString(if (y == null) o else "$o\n$y")
                if (done >= 0) { val n = done.coerceAtMost(o.length)
                    if (kind == 1) { val w = o.lastIndexOf(' ', (n - 1).coerceAtLeast(0)) + 1; if (w > 0) x.setSpan(android.text.style.ForegroundColorSpan(G.text), 0, w, 0); if (n > w) x.setSpan(android.text.style.ForegroundColorSpan(sungCol), w, n, 0) }
                    else if (n > 0) x.setSpan(android.text.style.ForegroundColorSpan(sungCol), 0, n, 0) }
                if (y != null) { x.setSpan(android.text.style.RelativeSizeSpan(.72f), o.length, x.length, 0); x.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), o.length, x.length, 0); x.setSpan(android.text.style.ForegroundColorSpan(if (now) G.mut else G.faint), o.length, x.length, 0) }
                v.text = x }
        }
    }
    /** how many letters of line [k] were already sung; -1 = the whole line at once */
    private fun sung(l: Lyrics, k: Int, p: Long): Int {
        val x = l.lines[k]; val now = p + 100; val end = l.lines.getOrNull(k + 1)?.ms ?: (x.ms + 5000)
        if (x.words.isNotEmpty()) { val i = x.words.indexOfLast { it.ms <= now }; if (i < 0) return 0; val w = x.words[i]; if (V.words == 1) return w.end
            val a0 = if (i == 0) 0 else x.words[i - 1].end; val next = x.words.getOrNull(i + 1)?.ms ?: minOf(end, w.ms + 900); return a0 + ((w.end - a0) * ((now - w.ms).toFloat() / (next - w.ms).coerceAtLeast(1)).coerceIn(0f, 1f)).toInt() }
        // nobody timed the words: they go at the pace of the line, and the title says it is not exact
        val long = minOf((end - x.ms - 150).coerceAtLeast(300), maxOf(1200L, x.text.length * 95L)); val n = (x.text.length * ((now - x.ms).toFloat() / long).coerceIn(0f, 1f)).toInt()
        return if (V.words == 1) x.text.indexOf(' ', n).let { if (it < 0) x.text.length else it } else n
    }

    // ---------------- what is behind: the cover that moves, and the part of the clip ----------------
    private val drift = android.animation.ValueAnimator.ofFloat(0f, 6.2832f).apply { duration = 34_000; repeatCount = -1; interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { v -> val t = v.animatedValue as Float; val s = 1.075f - kotlin.math.cos(t) * .045f; cover.scaleX = s; cover.scaleY = s; cover.translationX = kotlin.math.sin(t) * cover.width * .018f; cover.translationY = kotlin.math.sin(t * 2) * cover.height * .009f } }
    private fun drifting(on: Boolean) {
        if (on && !T.reduceMotion(context)) { if (!drift.isStarted) drift.start() else if (drift.isPaused) drift.resume() }
        else if (V.back == 3 || V.back == 1 || Mus.clipMode) { if (drift.isStarted) drift.cancel(); if (cover.scaleX != 1f) { cover.scaleX = 1f; cover.scaleY = 1f; cover.translationX = 0f; cover.translationY = 0f } }
        else if (drift.isRunning && !drift.isPaused) drift.pause()
    }
    private fun behind() { val s = TSheet(a); s.title("Fundo do player"); val g = MSheets.group(s)
        with(MSheets) { listOf("O trecho do clipe. Sem clipe, a capa com movimento", "Um trecho calmo, sem som. Sem clipe, a capa parada", "Nada de clipe, só a capa andando devagar", "A capa, sem mexer").forEachIndexed { i, t -> g.item(listOf("loop", "clip", "disc", "pause")[i], V.backs[i], t, V.back == i) { s.dismiss(); V.back = i; Mus.image.follow(); draw() } } }
        s.body.put(a.tText("O trecho é feito no Wi-Fi e fica guardado no celular (até 300 MB). Depois roda em qualquer lugar.", 12.5f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 24, t = 8, r = 24); s.show() }
    /** the parts of the clip that may be used, to choose by hand */
    private fun excerpt() {
        val s = Mus.song ?: return; val c = Mus.clip ?: run { a.tToast("Essa música não tem clipe oficial"); return }
        if (V.back > 1) { a.tToast("O fundo está sem o clipe. Muda em ⋮ > Fundo do player"); return }
        if (!VLoop.may()) { a.tToast("Trocar o trecho precisa do Wi-Fi"); return }
        T.vibrate(this, 18); val sh = TSheet(a); sh.title("Escolher o trecho"); val wait = a.tText("Olhando o clipe…", 14.5f, 600, T.MUT).apply { gravity = Gravity.CENTER }; sh.body.put(wait, MATCH, l = 22, t = 24, r = 22, b = 30)
        val job = TState.scope.launch {
            val l = runCatching { VLoop.scenes(if (TDemo.on) TDemo.clip() else Mus.streamsOf(c.id), c.sec) }.getOrNull().orEmpty()
            sh.body.removeAllViews()
            if (l.isEmpty()) { sh.body.put(a.tText("Não consegui ver as cenas desse clipe agora.", 14.5f, 600, T.MUT).apply { gravity = Gravity.CENTER }, MATCH, l = 22, t = 24, r = 22, b = 30); return@launch }
            sh.body.put(a.tText("Vale só pra essa música.", 13.5f, 600, T.MUT), MATCH, l = 22, r = 22, b = 12); val mine = VLoop.chosen(s.id)
            l.withIndex().chunked(2).forEach { two -> sh.body.put(a.row { padDp(20, 0, 20, 0); gravity = Gravity.TOP; two.forEachIndexed { n, (i, x) -> put(a.col {
                put(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(x.thumb); round(16f); if (kotlin.math.abs(x.ms - mine) < 1500) foreground = shape(0, dp(16).toFloat(), dp(3), T.RED) }, MATCH, 96)
                put(a.tText(TFmt.time(x.ms / 1000) + if (i == 0) " · Vibe escolheu" else "", 13f, 800, lines = 1), MATCH, t = 7, b = 14); contentDescription = "Trecho de " + TFmt.time(x.ms / 1000)
                tap { sh.dismiss(); VLoop.choose(s.id, x.ms); Mus.image.release(); Mus.image.follow(); a.tToast("Preparando o trecho. Aparece em uns 15 segundos") } }, weight = 1f, l = if (n == 1) 12 else 0) }; if (two.size == 1) put(View(a), h = 1, weight = 1f, l = 12) }, MATCH) }
        }
        sh.setOnDismissListener { job.cancel() }; sh.show()
    }
    private var held = false
    private val hold = Runnable { if (opened && way == 0 && !Mus.clipMode && pop == null && queue == null && !land) { held = true; excerpt() } }

    private fun goArtist() { val s = Mus.song ?: return; val id = s.artistId ?: run { a.tToast("Essa música não diz qual é o artista no YouTube Music"); return }; close(); MHost.of(a)?.open(MCard(id, "artist", s.artist.substringBefore(","))) }

    // ---------------- one touch hides everything ----------------
    private val hide = Runnable { if (opened && land && Mus.clipMode && Mus.playing && pop == null) { full = true; bars(false) } }
    private fun stay() { removeCallbacks(hide); if (land && Mus.clipMode) postDelayed(hide, 3500) }
    private fun bars(on: Boolean, ms: Long = 350) {
        fun go(v: View, y: Float) { v.animate().cancel(); if (on) v.visibility = if (pipOn) GONE else VISIBLE; v.animate().alpha(if (on) 1f else 0f).translationY(if (on) 0f else y).setDuration(ms).withEndAction { if (!on) v.visibility = INVISIBLE }.start() }
        turn.animate().alpha(if (on) 1f else 0f).setDuration(ms).start(); go(top, -dp(14).toFloat()); go(card, dp(26).toFloat()); if (lay) listOf(side, sideWords).forEach { it.animate().alpha(1f).setDuration(ms).start() }; shade.animate().alpha(if (on) 1f else 0f).setDuration(ms).start(); if (on) stay(); if (Mus.clipMode) fit()
    }

    private var x0 = 0f; private var y0 = 0f; private var way = 0; private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private fun inside(v: View, e: MotionEvent): Boolean { if (v.visibility != VISIBLE) return false; val l = IntArray(2); v.getLocationOnScreen(l); return e.rawX >= l[0] && e.rawX <= l[0] + v.width && e.rawY >= l[1] && e.rawY <= l[1] + v.height }
    /** pulling the card up opens the queue, down closes the player */
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (pop != null) return e.actionMasked == MotionEvent.ACTION_DOWN && !inside(pop!!, e).also { x0 = e.rawX; y0 = e.rawY; way = 0 }
        if (queue != null) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY; way = 0 }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && !inside(seek, e) && !(still.isShown && inside(still, e)) && abs(e.rawY - y0) > slop * 2 && abs(e.rawY - y0) > abs(e.rawX - x0) * 1.4f) return true
        return false
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = e.rawX - x0; val dy = e.rawY - y0
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; way = 0; held = false; removeCallbacks(hold); postDelayed(hold, 600) }
            MotionEvent.ACTION_MOVE -> { if (way == 0 && (abs(dx) > slop || abs(dy) > slop)) { way = if (abs(dx) > abs(dy)) 1 else 2; removeCallbacks(hold) }
                if (way == 1) art.translationX = dx * .35f else if (way == 2 && !land) translationY = dy.coerceAtLeast(0f) }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                if (held) held = false
                else if (pop != null) closeMenu()
                else if (way == 0) { if (queue != null) closeQueue() else if (!lay) { full = !full; bars(!full) } }
                else if (way == 1) { if (abs(dx) >= dp(56) && queue == null) { noHint(); val d = if (dx < 0) -1 else 1; art.animate().translationX(d * width * .4f).alpha(.2f).setDuration(140).withEndAction { if (d < 0) Mus.next() else Mus.prev(); art.translationX = -d * width * .25f; art.animate().translationX(0f).alpha(1f).setDuration(220).start() }.start() } else art.animate().translationX(0f).setDuration(180).start() }
                else if (dy < -dp(60)) { if (queue == null && !land) openQueue() } else if (dy > height * .14f && !land) close()
                if (opened) animate().translationY(0f).setDuration(200).start()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); art.translationX = 0f; translationY = 0f }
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
        item("eq", "Equalizador", if (V.preset == "Normal") "" else V.preset) { close(); MHost.of(a)?.page("extras") }
        item("moon", "Dormir", if (Mus.sleepAt == 0L) "" else Mus.sleepLabel(), Mus.sleepAt != 0L) { MSheets.sleep(a) }
        item(if (land) "shrink" else "expand", if (land) "Player em pé" else "Player deitado") { rotate() }
        item("loop", "Fundo", V.backs[V.back].substringBefore(" com")) { behind() }
        if (V.back < 2 && Mus.clip != null && !Mus.clipMode) item("clip", "Trocar o trecho do clipe") { excerpt() }
        item("words", "Jeito da letra") { kinds() }
        if (!s.local) item("tv", "Continuar na TV") { com.github.libretube.helpers.TubioCast.send(a, s.id, Mus.position / 1000, Mus.queue.drop(Mus.index + 1).filter { !it.local }.map { it.id }) { Mus.pause() } }
        item("party", "Modo festa", if (VParty.on) "Ligado" else "", VParty.on) { close(); MHost.of(a)?.page("party") }
        item("car", "Modo carro") { close(); MHost.of(a)?.car() }
        item("gear", "Ajustes do player") { close(); MHost.of(a)?.page("player") }
        box.put(View(a).apply { setBackgroundColor(T.LINE) }, MATCH, 1, l = 14, t = 4, r = 14, b = 4)
        item("playlist", "Adicionar à playlist") { MSheets.pick(a, s) }
        if (s.artistId != null) item("person", "Ir pro artista") { goArtist() }
        if (s.albumId != null) item("disc", "Ir pro álbum") { close(); MHost.of(a)?.open(MCard(s.albumId, if (s.local) "device" else "album", s.album.orEmpty(), s.artist, s.art)) }
        if (!s.local) item("share", "Compartilhar") { MSheets.share(a, "${s.title} · ${s.artist}", "https://music.youtube.com/watch?v=${s.id}") }
        val v = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false; background = shape(T.SHEET, dp(22).toFloat(), dp(1), T.LINE); clipToOutline = true; elevation = dp(30).toFloat(); isClickable = true; addView(box) }
        pop = v; val room = height - statusInset() - navInset() - dp(170)
        v.measure(MeasureSpec.makeMeasureSpec(dp(300), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(room, dp(200)), MeasureSpec.AT_MOST))
        addView(v, LayoutParams(dp(300), v.measuredHeight, Gravity.TOP or Gravity.END).apply { rightMargin = dp(16); topMargin = statusInset() + dp(64) })
        v.alpha = 0f; v.translationY = -dp(14).toFloat(); v.animate().alpha(1f).translationY(0f).setDuration(180).start()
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
    private val cover = MCover(a, 26f)
    private val title = a.tText("", 22f, 900, lines = 4, lineHeight = 1.2f).apply { gravity = Gravity.CENTER }; private val show = a.tText("", 14.5f, 600, T.MUT, 2).apply { gravity = Gravity.CENTER; tap { goShow() } }
    private val seek = MSeek(a, 8); private val gone = a.tText("0:00", 12f, 700, T.MUT2); private val rest = a.tText("", 12f, 700, T.MUT2)
    private val main = a.dIcon("play", 36f).apply { background = oval(T.RED); contentDescription = "Tocar ou pausar o episódio"; tap { Pod.toggle() } }
    private fun skip(icon: String, label: String, s: Int) = a.col { gravity = Gravity.CENTER; background = oval(T.PANEL); put(a.tIcon(icon, 24f, stroke = 1.9f), 26, 26); put(a.tText("15", 11f, 900, lines = 1)); contentDescription = label; tap { Pod.seekBy(s) } }
    // the four things under the buttons, each with its name
    private inner class Tool(icon: String?, private val label: String, f: () -> Unit) { val mark: View = if (icon == null) a.tText("1x", 16f, 900, lines = 1).apply { gravity = Gravity.CENTER } else a.tIcon(icon, 24f, T.TXT, 1.9f); val name = a.tText(label, 11.5f, 600, T.MUT, 1)
        val view = a.col { gravity = Gravity.CENTER_HORIZONTAL; padDp(0, 8, 0, 8); put(mark, MATCH, 25); put(name, t = 6); contentDescription = label; tap { f() } }
        fun set(icon: String, on: Boolean, t: String = label) { (mark as ImageView).setTIcon(icon, 24f, if (on) T.ACC else T.TXT, 1.9f); name.text = t; name.setTextColor(if (on) T.ACC else T.MUT); view.contentDescription = t } }
    private val rates = listOf(1f, 1.25f, 1.5f, 2f)
    private val speed = Tool(null, "Velocidade") { Pod.speed(rates[(rates.indexOf(Pod.speed) + 1) % rates.size]) }; private val chap = Tool("list", "Capítulos") { chapOn = !chapOn; draw() }
    private val voice = Tool("eq", "Voz") { VPodSheets.voice(a) { draw() } }
    private val moon = Tool("moon", "Timer") { VPodSheets.timer(a) { draw() } }; private val down = Tool("dlSimple", "Baixar") { Pod.ep?.let { PLib.toggleDownload(a, it); draw() } }
    private val cutText = a.tText("", 12.5f, 600, T.SOFT, 1); private val cut = a.row { gravity = Gravity.CENTER; put(a.tIcon("clock", 15f, T.MUT), 15, 15, r = 8); put(cutText); visibility = GONE }
    private val sleep = a.tText("", 12.5f, 800, T.ACC, 1).apply { gravity = Gravity.CENTER; visibility = GONE }
    private val chaps = a.col { background = shape(T.FLAT, dp(20).toFloat()); padDp(10, 16, 10, 10); visibility = GONE }
    private val mine = a.col { background = shape(T.FLAT, dp(20).toFloat()); padDp(10, 16, 10, 10); visibility = GONE }
    private val links = a.col { background = shape(T.FLAT, dp(20).toFloat()); padDp(10, 16, 10, 10); visibility = GONE }; private var linkOn = false
    private val linkKey: View = a.vLine("info", "Neste episódio") { linkOn = !linkOn; draw(); if (linkOn) scroll.post { scroll.smoothScrollTo(0, links.top - dp(80)) } }
    private var chapOn = false; private var ticks: Job? = null; var opened = false; private set
    private val page = a.col {
        padDp(20, 10, 20, 30); clipToPadding = false; clipChildren = false
        put(a.tIcon("down", 24f, stroke = 2.2f).apply { contentDescription = "Fechar o player"; tap { close() } }, 48, 48, l = -10)
        put(object : FrameLayout(a) { override fun onMeasure(w: Int, h: Int) { val s = minOf(MeasureSpec.getSize(w) * 78 / 100, dp(300)); super.onMeasure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY)) } }.apply { put(cover, MATCH, MATCH) }, MATCH, t = 14, g = Gravity.CENTER_HORIZONTAL)
        put(title, MATCH, t = 20); put(show, MATCH, t = 5); put(seek, MATCH, 44, l = -8, t = 8, r = -8); put(a.row { put(gone, weight = 1f); put(rest) }, MATCH, t = -6)
        put(a.row { gravity = Gravity.CENTER; put(skip("back15", "Voltar 15 segundos", -15), 60, 60); put(main, 76, 76, l = 24, r = 24); put(skip("fwd15", "Avançar 15 segundos", 15), 60, 60) }, MATCH, t = 14)
        put(a.row { listOf(speed, voice, chap, moon, down).forEach { put(it.view, weight = 1f) } }, MATCH, t = 20); put(a.row { put(a.vLine("bookmark", "Marcar momento") { VMoments.mark(a) }, h = 48, weight = 1f); put(linkKey, h = 48, weight = 1f, l = 10) }, MATCH, t = 14)
        put(cut, MATCH, t = 6); put(sleep, MATCH, t = 8); put(chaps, MATCH, t = 14); put(mine, MATCH, t = 14); put(links, MATCH, t = 14)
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
    private var said = ""
    private fun fetched() {
        val e = Pod.ep ?: return; val d = PLib.downloads[e.id]; val n = if (d == null) -2 else PLib.progress(a, e.id) ?: -2
        val t = when { n == -2 -> "Baixar"; n == 100 -> "Baixado"; n < 0 -> "Falhou"; e.yt || e.id == PodDl.now && n == 0 -> "Baixando"; e.id == PodDl.now -> "Baixando $n%"; else -> "Na fila" }
        if (t == said) return; said = t; down.set(if (n == 100) "check" else if (n >= 0) "clock" else "dlSimple", n >= 0, t)
    }
    private fun time() { fetched(); val p = Pod.position; val d = Pod.duration; if (d > 0) { seek.fraction = p.toFloat() / d; rest.text = "-" + TFmt.time((d - p).coerceAtLeast(0) / 1000) }; gone.text = TFmt.time(p / 1000)
        val q = Pod.cutSay(); cutText.text = q.orEmpty(); cut.visibility = if (q == null) GONE else VISIBLE; moon.set("moon", Pod.sleepAt != 0L, Pod.sleepShort() ?: "Timer")
        val s = Pod.sleepLabel(); sleep.text = s.orEmpty(); sleep.visibility = if (s == null) GONE else VISIBLE; mark() }
    private fun mark() { if (!chapOn) return; val now = Pod.marks.indexOfLast { it.sec * 1000L <= Pod.position + 300 }; for (i in 1 until chaps.childCount) { val on = i - 1 == now; chaps.getChildAt(i).background = if (on) shape(T.red(0x29), dp(14).toFloat()) else null } }
    private var sig = ""; private var sig2 = ""
    private fun draw() {
        val e = Pod.ep ?: run { close(); return }
        if (cover.tag != e.id) { cover.tag = e.id; cover.set((e.art ?: e.showArt)) }
        title.text = e.title; show.text = e.showTitle + (VMarathon.of(e.showId)?.takeIf { r -> r.eps.firstOrNull()?.id == e.id }?.let { " · Maratona ${it.done + 1} de ${it.total}" } ?: "")
        main.setTIcon(if (Pod.wanted) "pause" else "play", 36f, T.W); main.alpha = if (Pod.loading) .6f else 1f
        val k = "${e.id}|${Pod.marks.size}|$chapOn"
        if (k != sig) { sig = k
            chaps.visibility = if (chapOn) VISIBLE else GONE; chaps.removeAllViews(); chaps.put(a.tText("Capítulos", 14f, 800), l = 8, b = 6)
            if (Pod.marks.isEmpty()) chaps.put(a.tText("Este episódio não trouxe capítulos.", 13.5f, 500, T.MUT), MATCH, l = 8, b = 8)
            Pod.marks.forEach { m -> chaps.put(a.row { padDp(8, 11, 8, 11); put(a.tText(TFmt.time(m.sec.toLong()), 12.5f, 800, T.ACC, 1), 58); put(a.tText(m.title, 14f, 700, lines = 2), weight = 1f); contentDescription = "Ir para ${m.title}"; tap { Pod.seek(m.sec * 1000L); if (!Pod.wanted) Pod.resume() } }, MATCH) }
        }
        val k2 = "${e.id}|$linkOn|${VMoments.of(e.id)}"
        if (k2 != sig2) { sig2 = k2; val m = VMoments.of(e.id); linkKey.visibility = if (e.links.isEmpty()) GONE else VISIBLE
            links.visibility = if (linkOn && e.links.isNotEmpty()) VISIBLE else GONE; links.removeAllViews(); links.put(a.tText("Neste episódio", 14f, 800), l = 8, b = 4); links.put(a.tText("O que o programa deixou na descrição.", 12.5f, 600, T.MUT), l = 8, b = 6); VLinks.rows(links, e.links)
            mine.visibility = if (m.isEmpty()) GONE else VISIBLE; mine.removeAllViews(); mine.put(a.tText("Seus momentos", 14f, 800), l = 8, b = 6)
            m.forEach { x -> mine.put(a.row { padDp(8, 4, 0, 4); put(a.row { minimumHeight = dp(44); put(a.tText(TFmt.time(x.ms / 1000), 12.5f, 800, T.ACC, 1), 58); put(a.tText(x.note.ifEmpty { "Sem nome" }, 14f, 700, if (x.note.isEmpty()) T.MUT else T.TXT, 2), weight = 1f); contentDescription = "Ir pro momento " + x.note; tap { VMoments.go(a, x) } }, weight = 1f)
                put(a.tIcon("dots", 19f, T.MUT2).apply { contentDescription = "Opções do momento"; tap { VMoments.menu(a, x) } }, 44, 44) }, MATCH) } }
        (speed.mark as TextView).text = (if (Pod.speed % 1 == 0f) "${Pod.speed.toInt()}" else "${Pod.speed}".replace(".", ",")) + "x"; speed.view.contentDescription = "Velocidade ${(speed.mark as TextView).text}"
        chap.set("list", chapOn); voice.set("eq", V.voice || V.cutOf(e.showId) > 0); fetched(); time()
    }
}
