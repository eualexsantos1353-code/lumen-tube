package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Matrix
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
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** LUMEN: the full music player of the contract. The clip runs behind everything; no square cover, no volume bar. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class MPlayerView(private val a: BaseActivity, private val onClose: () -> Unit) : FrameLayout(a) {
    private val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val clip = object : TextureView(a) { override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); fit() } }.apply { alpha = 0f }
    private val shade = View(a); private val dark = View(a).apply { setBackgroundColor(0xFF050506.toInt()); alpha = .3f }
    private fun glass(v: ImageView, label: String, act: () -> Unit) = v.apply { background = oval(0xB8141416.toInt(), dp(1), 0x24FFFFFF); contentDescription = label; tap { act() } }

    private val swMusic = side("music", "Música") { Mus.setClip(false) }
    private val swClip = side("clip", "Clipe") { Mus.setClip(true) }
    private val switch = a.row { background = shape(0xC7141416.toInt(), dp(99).toFloat(), dp(1), 0x29FFFFFF); padDp(4, 4, 4, 4); put(swMusic, h = 44); put(swClip, h = 44, l = 2) }
    private val topRow = a.row {
        padDp(12, 14, 12, 4)
        put(glass(a.tIcon("down", 24f), "Fechar o player") { close() }, 48, 48)
        put(FrameLayout(a).apply { put(switch, WRAP, WRAP, Gravity.CENTER) }, weight = 1f)
        put(glass(a.tIcon("dotsH", 23f), "Mais opções") { Mus.song?.let { MSheets.song(a, it, player = true) } }, 48, 48)
    }
    private val title = a.tText("", 29f, 900, lines = 2, tracking = -0.4f, lineHeight = 1.15f).apply { setShadowLayer(dp(14).toFloat(), 0f, dp(3).toFloat(), 0xBF000000.toInt()) }
    private val artist = a.tText("", 16.5f, 600, 0xFFE3E3E8.toInt(), 1).apply { gravity = Gravity.CENTER_VERTICAL; setShadowLayer(dp(10).toFloat(), 0f, dp(2).toFloat(), 0xCC000000.toInt()); tap { goArtist() } }
    private val heart = glass(a.tIcon("heart", 24f), "Curtir neste celular") { Mus.song?.let { MLib.toggleLike(a, it) } }
    private val seal = a.tText("", 13f, 800, 0xFFE3E3E8.toInt(), 1).apply { background = shape(0xB8141416.toInt(), dp(99).toFloat(), dp(1), 0x24FFFFFF); padDp(12, 6, 12, 6) }
    private val info = a.row { gravity = Gravity.TOP; padDp(24, 0, 24, 0); put(a.col { put(title, MATCH); put(artist, h = 48) }, weight = 1f); put(heart, 48, 48, l = 12, t = 2) }

    private val lines = List(4) { a.tText("", 20f, 800, lines = 3, lineHeight = 1.35f).apply { padDp(0, 6, 0, 6) } }
    private val words = a.col { background = shape(0x9E0A0A0C.toInt(), dp(24).toFloat(), dp(1), 0x21FFFFFF); padDp(22, 14, 22, 14); lines.forEach { put(it, MATCH) } }
    private var wordsOn = false
    private val wordsBtn = a.row { padDp(10, 0, 10, 0); tap { toggleWords() }; contentDescription = "Letra" }
    private val clipWords = a.row { background = shape(0xC7141416.toInt(), dp(99).toFloat(), dp(1), 0x29FFFFFF); padDp(15, 0, 15, 0); tap { toggleWords() }; contentDescription = "Letra sobre o clipe" }
    private val seek = MSeek(a); private val gone = a.tText("0:00", 13.5f, 700); private val remain = a.tText("", 13.5f, 700, 0xFFE3E3E8.toInt())
    private val times = a.row { padDp(24, 0, 24, 0); put(gone, weight = 1f); put(remain) }

    private val shuffle = dot("shuffle", 24f, "Aleatório") { Mus.toggleShuffle() }
    private val repeat = dot("repeat", 24f, "Repetir") { Mus.cycleRepeat() }
    private val one = a.tText("1", 13f, 900, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.RED, dp(9).toFloat()) }
    private val main = a.tIcon("play", 36f).apply { background = oval(T.RED); contentDescription = "Tocar ou pausar"; tap { Mus.toggle() } }
    private val clipMain = a.tIcon("play", 30f).apply { background = oval(T.RED); contentDescription = "Tocar ou pausar o clipe"; tap { Mus.toggle(); showBars() } }
    private val controls = a.row {
        padDp(16, 12, 16, 2)
        fun gap() = put(View(a), h = 1, weight = 1f)
        put(shuffle, 52, 52); gap(); put(a.tIcon("prev", 32f).apply { contentDescription = "Anterior"; tap { Mus.prev() } }, 52, 52); gap()
        put(main, 80, 80); gap(); put(a.tIcon("next", 32f).apply { contentDescription = "Próxima"; tap { Mus.next() } }, 52, 52); gap(); put(FrameLayout(a).apply { put(repeat, MATCH, MATCH); put(one, 18, 18, Gravity.TOP or Gravity.END, t = 4, r = 4) }, 52, 52)
    }
    private val nextArt = MCover(a, 9f); private val nextText = a.tText("", 14.5f, 700, lines = 1); private val nextHead = a.tText("A seguir", 13f, 800, 0xFFFF8A80.toInt(), 1)
    private val nextRow = a.row {
        padDp(16, 8, 16, 0)
        put(a.row {
            background = shape(0x9E141416.toInt(), dp(16).toFloat(), dp(1), 0x1FFFFFFF); padDp(12, 6, 12, 6)
            put(nextArt, 40, 40, r = 10); put(a.col { put(nextHead, MATCH); put(nextText, MATCH, t = 2) }, weight = 1f); put(a.tIcon("chev", 20f, 0xFFD8D8DE.toInt()), 20, 20, l = 6)
            contentDescription = "A seguir. Abrir a fila"; tap { openQueue() }
        }, h = 54, weight = 1f)
        put(glass(a.tIcon("queue", 24f), "Fila") { openQueue() }, 52, 52, l = 6)
    }
    private val clipBar = a.row {
        padDp(20, 14, 20, 2)
        put(glass(a.tIcon("prev", 26f), "Anterior") { Mus.prev(); showBars() }, 52, 52); put(clipMain, 64, 64, l = 10); put(glass(a.tIcon("next", 26f), "Próxima") { Mus.next(); showBars() }, 52, 52, l = 10)
        put(clipWords, h = 52, l = 10); put(View(a), h = 1, weight = 1f)
        put(glass(a.tIcon("expand", 23f), "Girar o clipe") { rotate() }, 52, 52, l = 8)
    }
    private val space = View(a)
    private val page = a.col {
        put(topRow, MATCH); put(space, MATCH, 0); (space.layoutParams as LinearLayout.LayoutParams).weight = 1f
        put(words, MATCH, l = 20, t = 14, r = 20, b = 10); put(seal, l = 24, b = 10); put(info, MATCH)
        put(a.row { padDp(16, 0, 16, 0); put(wordsBtn, h = 48) }, MATCH); put(seek, MATCH, 48); put(times, MATCH, t = -6)
        put(controls, MATCH); put(nextRow, MATCH); put(clipBar, MATCH)
    }
    private var queueView: MQueueView? = null
    private var artOf: String? = null
    private var ticks: Job? = null
    private val hide = Runnable { if (Mus.clipMode && Mus.playing) bars(false) }
    private var barsOn = true
    var opened = false; private set

    private fun side(icon: String, label: String, act: () -> Unit) = a.row { gravity = Gravity.CENTER; padDp(13, 0, 13, 0); tag = icon; put(a.tIcon(icon, 18f), 18, 18, r = 6); put(a.tText(label, 14.5f, 800, lines = 1)); contentDescription = label; tap { act(); showBars() } }
    private fun dot(icon: String, size: Float, label: String, act: () -> Unit) = a.tIcon(icon, size).apply { contentDescription = label; tap { act() } }

    init {
        setBackgroundColor(T.BG); isClickable = true; visibility = GONE; elevation = dp(40).toFloat()
        if (android.os.Build.VERSION.SDK_INT >= 31) cover.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(14).toFloat(), dp(14).toFloat(), android.graphics.Shader.TileMode.CLAMP))
        addView(cover, LayoutParams(MATCH, MATCH)); addView(clip, LayoutParams(MATCH, MATCH)); addView(dark, LayoutParams(MATCH, MATCH)); addView(shade, LayoutParams(MATCH, MATCH)); addView(page, LayoutParams(MATCH, MATCH))
        seek.onSeek = { f -> Mus.seek((f * Mus.duration).toLong()); showBars() }
        seek.onDrag = { f -> if (f != null) { gone.text = TFmt.time((f * Mus.duration / 1000).toLong()); removeCallbacks(hide) } }
    }

    fun open() {
        if (opened) return
        opened = true; visibility = VISIBLE; bringToFront()
        page.setPadding(0, statusInset(), 0, navInset() + dp(18))
        val d = if (T.reduceMotion(context)) 0L else 300L
        translationY = resources.displayMetrics.heightPixels.toFloat(); animate().translationY(0f).setDuration(d).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        TToast.push(this, info) // messages stay above the title, never over the buttons
        Mus.image.attach(clip); Mus.changed.observe(a, watch); MLib.changed.observe(a, watch)
        ticks = TState.scope.launch { while (true) { time(); delay(200) } }
    }
    private val watch = androidx.lifecycle.Observer<Int> { draw() }

    fun back(): Boolean { if (!opened) return false; if (queueView != null) { closeQueue(); return true }; if (land) { rotate(); return true }; close(); return true }
    fun close() {
        if (!opened) return
        opened = false; if (land) rotate(); closeQueue(); if (Mus.clipMode) Mus.setClip(false)
        ticks?.cancel(); removeCallbacks(hide); Mus.changed.removeObserver(watch); MLib.changed.removeObserver(watch); TToast.pop(this)
        Mus.image.detach(clip); clip.alpha = 0f
        animate().translationY(height.toFloat()).setDuration(if (T.reduceMotion(context)) 0L else 240L).withEndAction { if (!opened) visibility = GONE }.start()
        onClose()
    }

    private val land get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    private fun rotate() { a.requestedOrientation = if (land) a.screenOrientationPref else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
    override fun onConfigurationChanged(c: android.content.res.Configuration?) {
        super.onConfigurationChanged(c)
        val w = a.window; val ctl = androidx.core.view.WindowCompat.getInsetsController(w, w.decorView)
        if (land && opened) { ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; ctl.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
        else ctl.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        post { page.setPadding(if (land) dp(24) else 0, statusInset(), if (land) dp(24) else 0, navInset() + dp(18)); draw() }
    }

    // ---------------- picture ----------------
    /** behind the player the clip fills the screen (its sides are cut); in Clipe it shows whole */
    private fun fit() {
        val s = Mus.image.size; val w = clip.width.toFloat(); val h = clip.height.toFloat()
        if (s.width == 0 || w == 0f) return
        val r = s.width * s.pixelWidthHeightRatio / s.height; val v = w / h
        val whole = Mus.clipMode
        val sx: Float; val sy: Float
        if ((r > v) == whole) { sx = 1f; sy = v / r } else { sx = r / v; sy = 1f }
        clip.setTransform(Matrix().apply { setScale(sx, sy, w / 2, h / 2) })
    }

    private fun art(s: Song) {
        val u = MLib.cover(s)
        if (artOf == s.id) return
        artOf = s.id; cover.setImageDrawable(null)
        TState.scope.launch {
            val b = runCatching { ImageHelper.getImage(a, u) }.getOrNull() ?: return@launch
            if (artOf != s.id) return@launch
            // older phones have no blur: a tiny copy stretched over the screen looks the same
            cover.setImageBitmap(if (android.os.Build.VERSION.SDK_INT >= 31) b else runCatching { Bitmap.createScaledBitmap(b, 24, 24 * b.height / b.width.coerceAtLeast(1), true) }.getOrDefault(b))
        }
    }

    // ---------------- drawing ----------------
    private fun draw() {
        val s = Mus.song ?: run { close(); return }
        art(s)
        val c = Mus.clipMode; val has = Mus.clip != null && !Mus.offline
        switch.visibility = if (has) VISIBLE else GONE
        listOf(swMusic to !c, swClip to c).forEach { (v, on) -> v.background = if (on) shape(T.RED, dp(99).toFloat()) else null; v.isSelected = on; val col = if (on) T.TXT else 0xFFD8D8DE.toInt(); (v.getChildAt(1) as TextView).setTextColor(col); (v.getChildAt(0) as ImageView).setTIcon(v.tag as String, 18f, col) }
        fit()
        clip.animate().alpha(if (Mus.image.shown && has) 1f else 0f).setDuration(350).start()
        dark.alpha = if (c) (if (Mus.image.shown) 0f else .3f) else if (has) .34f else .42f
        cover.alpha = if (c && Mus.image.shown) .35f else 1f
        shade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (c) intArrayOf(0x8C050506.toInt(), 0x00050506, 0x00050506, 0x59050506, 0xE6050506.toInt()) else intArrayOf(0xA8050506.toInt(), 0x1F050506, 0x33050506, 0x9E050506.toInt(), 0xF5050506.toInt()))
        title.text = s.title; artist.text = s.artist; artist.contentDescription = "Ir pro artista: ${s.artist}"
        val liked = MLib.liked(s.id)
        heart.setTIcon(if (liked) "heartFull" else "heart", 24f, if (liked) 0xFFFF4D4D.toInt() else T.TXT)
        val off = Mus.offline; val dl = MLib.downloaded(s.id)
        seal.text = if (off) (if (dl) "Baixada · sem internet" else "Sem internet") else "Baixada"
        seal.visibility = if (!c && (dl || off)) VISIBLE else GONE
        val lyr = Mus.lyrics
        if (lyr == null) wordsOn = false
        words.visibility = if (wordsOn) VISIBLE else GONE
        (wordsBtn.parent as View).visibility = if (lyr != null && !c) VISIBLE else GONE
        clipWords.visibility = if (lyr != null) VISIBLE else GONE
        val wc = if (wordsOn) 0xFFFF5A52.toInt() else T.TXT
        wordsBtn.removeAllViews(); wordsBtn.put(a.tIcon("music", 21f, wc), 21, 21, r = 9); wordsBtn.put(a.tText("Letra", 16f, 800, wc)); wordsBtn.put(a.tIcon("chev", 18f, 0xFFD8D8DE.toInt()).apply { rotation = if (wordsOn) 90f else 0f }, 18, 18, l = 7)
        clipWords.removeAllViews(); clipWords.put(a.tIcon("music", 20f, wc), 20, 20, r = 8); clipWords.put(a.tText("Letra", 15f, 800, wc))
        info.visibility = if (c) GONE else VISIBLE; controls.visibility = info.visibility; nextRow.visibility = info.visibility; clipBar.visibility = if (c) VISIBLE else GONE
        val icon = if (Mus.wanted) "pause" else "play"
        main.setTIcon(icon, 36f); clipMain.setTIcon(icon, 30f); main.alpha = if (Mus.loading) .6f else 1f
        tint(shuffle, "shuffle", Mus.shuffle); tint(repeat, "repeat", Mus.repeat > 0); one.visibility = if (Mus.repeat == 2) VISIBLE else GONE
        val n = Mus.queue.getOrNull(Mus.index + 1) ?: Mus.queue.firstOrNull()?.takeIf { Mus.repeat == 1 && Mus.queue.size > 1 }
        nextHead.text = if (n != null) "A seguir" else "Fim da fila"; nextText.text = n?.let { "${it.title} · ${it.artist}" } ?: "Adicionar músicas"
        nextArt.visibility = if (n != null) VISIBLE else GONE; if (n != null && nextArt.tag != n.id) { nextArt.tag = n.id; nextArt.set(MLib.cover(n)) }
        queueView?.draw()
        time(); if (!c) bars(true) else if (barsOn) showBars()
    }
    private fun tint(v: ImageView, icon: String, on: Boolean) = v.setTIcon(icon, 24f, if (on) 0xFFFF5A52.toInt() else T.TXT)

    private fun time() {
        val p = Mus.position; val d = Mus.duration
        if (d > 0) { seek.fraction = p.toFloat() / d; val r = (d - p).coerceAtLeast(0) / 1000; remain.text = "faltam " + if (r >= 60) "${maxOf(1, (r + 30) / 60)} min" else "$r s" }
        gone.text = TFmt.time(p / 1000)
        val l = Mus.lyrics
        if (wordsOn && l != null) {
            val at = l.lines.indexOfLast { it.ms <= p + 150 }
            val from = (at - 1).coerceAtLeast(0)
            lines.forEachIndexed { i, v ->
                val k = from + i; val t = l.lines.getOrNull(k)?.text
                v.visibility = if (t == null) GONE else VISIBLE
                val shown = t?.ifEmpty { "♪" }.orEmpty(); if (v.text != shown) v.text = shown
                v.setTextColor(if (k == at) T.TXT else if (kotlin.math.abs(k - at) == 1) 0xA8FFFFFF.toInt() else 0x6BFFFFFF)
            }
        }
    }

    private fun toggleWords() { wordsOn = !wordsOn; draw(); showBars() }
    private fun goArtist() { val s = Mus.song ?: return; val id = s.artistId ?: run { MSheets.song(a, s, player = true); return }; close(); MHost.of(a)?.open(MCard(id, "artist", s.artist.substringBefore(","))) }

    // ---------------- the clip's controls go away in 3 s ----------------
    private fun showBars() { bars(true); removeCallbacks(hide); if (Mus.clipMode) postDelayed(hide, 3000) }
    private fun bars(on: Boolean) {
        barsOn = on
        listOf(topRow, seek, times, clipBar).forEach { v -> v.animate().alpha(if (on) 1f else 0f).setDuration(300).start() }
    }

    private var x0 = 0f; private var y0 = 0f; private var pulling = false
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (queueView != null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; pulling = false; if (Mus.clipMode && !barsOn) return true }
            MotionEvent.ACTION_MOVE -> if (!land && e.rawY - y0 > slop * 1.5f && e.rawY - y0 > kotlin.math.abs(e.rawX - x0) * 1.3f) { pulling = true; return true }
        }
        return false
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY }
            MotionEvent.ACTION_MOVE -> { if (!land && !pulling && e.rawY - y0 > slop * 1.5f) pulling = true; if (pulling) translationY = (e.rawY - y0).coerceAtLeast(0f) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pulling) { if (e.rawY - y0 > height * .16f) close() else animate().translationY(0f).setDuration(200).start() }
                else if (Mus.clipMode && queueView == null) { if (barsOn) { removeCallbacks(hide); bars(false) } else showBars() }
                pulling = false
            }
        }
        return true
    }

    // ---------------- queue ----------------
    fun openQueue(atEnd: Boolean = false) {
        if (queueView != null) return
        val q = MQueueView(a) { closeQueue() }
        queueView = q; addView(q, LayoutParams(MATCH, MATCH)); q.draw()
        q.translationY = height.toFloat(); q.animate().translationY(0f).setDuration(260).start()
        if (atEnd) q.toEnd()
    }
    private fun closeQueue() { val q = queueView ?: return; queueView = null; q.hideKeys(); q.animate().translationY(height.toFloat()).setDuration(220).withEndAction { removeView(q) }.start() }
}

/** "Fila": search and add with +, drag to reorder, X to take out, and at the end the only door to similar songs */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged", "ClickableViewAccessibility")
class MQueueView(a: BaseActivity, close: () -> Unit) : FrameLayout(a) {
    private val found = a.col()
    private var job: Job? = null
    private val field = MField(a, "Adicionar música à fila…") { q -> look(q) }
    private val from = a.tText("", 13f, 600, T.MUT, 2)
    private val label = a.tText("A seguir", 18f, 900).apply { padDp(20, 22, 20, 8) }
    private val head = a.col {
        put(a.row { padDp(20, 14, 12, 0); put(a.tText("Fila", 25f, 900, tracking = -0.4f), weight = 1f); put(a.mIcon("close", "Fechar a fila", close), 48, 48) }, MATCH)
        put(from, MATCH, l = 20, r = 20); put(field, MATCH, 58, l = 20, t = 14, r = 20, b = 4); put(found, MATCH); put(label, MATCH)
    }
    private val foot = a.col {
        padDp(20, 16, 20, 40)
        put(a.tText("A fila para aqui.", 14f, 600, T.MUT).apply { gravity = Gravity.CENTER }, MATCH)
        put(MSheets.white(a, "Continuar com parecidas") { Mus.continueWithSimilar() }, MATCH, 54, t = 12)
    }
    private var moving: Int? = null
    private val list = RecyclerView(a)
    private class H(v: View) : RecyclerView.ViewHolder(v)
    private var shown: List<Song> = emptyList()
    private val ad: RecyclerView.Adapter<H> = object : RecyclerView.Adapter<H>() {
        override fun getItemCount() = shown.size + 2
        override fun getItemViewType(p: Int) = if (p == 0) 0 else if (p == shown.size + 1) 2 else 1
        override fun onCreateViewHolder(p: android.view.ViewGroup, t: Int) = H(if (t == 0) head.also { it.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP) } else if (t == 2) foot.also { it.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP) } else row())
        override fun onBindViewHolder(h: H, p: Int) {
            if (getItemViewType(p) != 1) return
            val s = shown[p - 1]; val r = h.itemView as LinearLayout
            (r.getChildAt(0) as MCover).set(MLib.cover(s))
            (r.getChildAt(1) as LinearLayout).let { (it.getChildAt(0) as TextView).text = s.title; (it.getChildAt(1) as TextView).text = listOf(s.artist, clock(s.sec)).filter { x -> x.isNotEmpty() }.joinToString(" · ") }
            r.contentDescription = "Tocar ${s.title}"
            r.setOnClickListener { Mus.jump(Mus.index + h.bindingAdapterPosition) }
            r.getChildAt(2).setOnClickListener { Mus.removeAt(Mus.index + h.bindingAdapterPosition) }
            r.getChildAt(3).setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) helper.startDrag(h); true }
        }
    }
    private fun row() = context.row {
        background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(14, 10, 6, 10); minimumHeight = dp(76)
        put(MCover(context, 14f), 52, 52, r = 12)
        put(context.col { put(context.tText("", 15.5f, 700, lines = 1), MATCH); put(context.tText("", 13f, 500, T.MUT, 1), MATCH, t = 3) }, weight = 1f)
        put(context.tIcon("close", 18f, T.MUT).apply { contentDescription = "Tirar da fila" }, 48, 48); put(context.tIcon("drag", 21f, T.MUT).apply { contentDescription = "Arrastar pra mudar a ordem" }, 48, 48)
        isClickable = true
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(20), dp(4), dp(20), dp(4)) }
    }
    private val helper: ItemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun isLongPressDragEnabled() = false
        override fun onMove(r: RecyclerView, h: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean {
            val x = h.bindingAdapterPosition - 1; val y = t.bindingAdapterPosition - 1
            if (x !in shown.indices || y !in shown.indices) return false
            if (moving == null) moving = x
            shown = shown.toMutableList().apply { add(y, removeAt(x)) }; ad.notifyItemMoved(x + 1, y + 1); return true
        }
        override fun clearView(r: RecyclerView, h: RecyclerView.ViewHolder) {
            super.clearView(r, h)
            val start = moving ?: return; moving = null
            val end = h.bindingAdapterPosition - 1
            if (end in shown.indices && end != start) Mus.move(Mus.index + 1 + start, Mus.index + 1 + end)
        }
        override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) {}
    })

    init {
        setBackgroundColor(T.BG); isClickable = true
        list.layoutManager = LinearLayoutManager(a); list.adapter = ad; list.itemAnimator = null; list.clipToPadding = false; list.overScrollMode = OVER_SCROLL_NEVER
        helper.attachToRecyclerView(list); addView(list, LayoutParams(MATCH, MATCH))
        post { list.setPadding(0, statusInset(), 0, navInset() + dp(20)) }
    }
    fun hideKeys() = field.hideKeys()
    fun toEnd() { post { list.scrollToPosition(ad.itemCount - 1) } }
    fun draw() {
        if (moving != null) return
        val next = Mus.queue.drop(Mus.index + 1)
        from.text = if (Mus.origin.isNotEmpty()) "Tocando de ${Mus.origin}" else ""; from.visibility = if (Mus.origin.isNotEmpty()) VISIBLE else GONE
        label.text = if (next.isEmpty()) "Nada depois dessa" else "A seguir · ${next.size}"
        if (next != shown) { shown = next; ad.notifyDataSetChanged() }
        for (i in 0 until found.childCount) (found.getChildAt(i).tag as? Song)?.let { mark(found.getChildAt(i) as LinearLayout, it) }
    }
    private fun look(q: String) {
        job?.cancel()
        if (q.length < 2) { found.removeAllViews(); return }
        job = TState.scope.launch {
            delay(400)
            val r = runCatching { MApi.songs(q) }.getOrDefault(emptyList()).take(6)
            found.removeAllViews()
            if (r.isEmpty()) found.put(context.tText("Nada pra essa busca.", 13f, 600, T.MUT), MATCH, l = 22, t = 10)
            r.forEach { s ->
                found.put(context.row {
                    tag = s; background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(14, 10, 12, 10)
                    put(MCover(context, 14f).apply { set(s.art) }, 52, 52, r = 12)
                    put(context.col { put(context.tText(s.title, 15f, 700, lines = 1), MATCH); put(context.tText("${s.artist} · ${clock(s.sec)}", 13f, 500, T.MUT, 1), MATCH, t = 3) }, weight = 1f)
                    put(context.tIcon("plus", 22f).apply { tap { Mus.addToQueue(s) } }, 48, 48, l = 8); mark(this, s)
                }, MATCH, l = 20, t = 8, r = 20)
            }
        }
    }
    private fun mark(r: LinearLayout, s: Song) { val on = Mus.inQueue(s.id); (r.getChildAt(2) as ImageView).apply { setTIcon(if (on) "check" else "plus", 22f); background = oval(if (on) T.RED else T.PANEL2, dp(1), T.LINE); contentDescription = (if (on) "Tirar da fila: " else "Adicionar à fila: ") + s.title } }
}
