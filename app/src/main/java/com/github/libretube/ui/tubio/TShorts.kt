package com.github.libretube.ui.tubio

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Observer
import coil3.load
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.parcelable.PlayerData
import kotlin.math.abs

/** LUMEN TUBIO: which Shorts are being watched. The list is what the followed channels posted: it has an end. */
object TShorts {
    class Start(val items: List<StreamItem>, val at: Int)
    /** Shorts of the followed channels, filled by Início */
    @Volatile var feed: List<StreamItem> = emptyList()
    private var pending: Start? = null
    val waiting get() = pending != null
    fun cancel() { pending = null }
    fun take(): Start? = pending.also { pending = null }

    fun open(c: Context, item: StreamItem) {
        val id = item.url?.toID() ?: return
        val at = feed.indexOfFirst { it.url?.toID() == id }
        pending = if (at >= 0) Start(feed, at) else Start(listOf(item) + feed, 0)
        TPlay.startNext()
        TPlay.item = item
        NavigationHelper.navigateVideo(c, PlayerData(videoId = id), forceVideo = true)
    }
}

/** the tall Shorts screen: the video is under this view, each page is transparent once its video is playing */
@SuppressLint("ViewConstructor")
class TShortsView(private val a: FragmentActivity, start: TShorts.Start, private val host: Host) : FrameLayout(a) {
    class Now(val id: String, val playing: Boolean, val wants: Boolean, val pos: Long, val total: Long, val w: Int, val h: Int, val failed: Boolean)
    interface Host {
        fun play(item: StreamItem)
        fun pause()
        fun toggle()
        fun state(): Now?
        fun fill(on: Boolean)
        fun leave()
        fun share(item: StreamItem)
    }

    private val items = start.items
    private var cur = start.at
    private var askedAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val changed = Observer<Int> { pages().forEach { it.sync() } }
    private val stage = FrameLayout(a)
    private var here: View? = null
    private var other: View? = null
    private var otherAt = -1
    private var y0 = 0f; private var x0 = 0f
    private var dragging = false
    private var moving = false
    private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private val topInset: Int
    private val bottomInset: Int

    init {
        val ins = ViewCompat.getRootWindowInsets(a.window.decorView)?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        topInset = ins?.top ?: 0; bottomInset = ins?.bottom ?: 0
        isClickable = true
        addView(stage, LayoutParams(MATCH, MATCH))
        show(cur)
        // the way out never depends on a gesture
        addView(a.row {
            padDp(16, 10, 16, 0)
            put(a.dIcon("back", 24f).apply { background = glass(); contentDescription = "Sair dos Shorts"; tap { host.leave() } }, 48, 48, r = 14)
            put(a.dText("Shorts", 24f, 900, lines = 1, tracking = -0.4f).apply { setShadowLayer(14f, 0f, 2f, 0x88000000.toInt()) }, weight = 1f)
            put(a.dIcon("dots", 22f).apply { background = glass(); contentDescription = "Opções do vídeo"; tap { items.getOrNull(cur)?.let { a.openVideoMenu(it) } } }, 48, 48)
        }, LayoutParams(MATCH, WRAP).apply { topMargin = topInset })
    }

    private fun glass() = oval(0xB8101013.toInt(), dp(1), 0x1FFFFFFF)

    // ---------------- pages: the current one and, while the finger moves, the one coming in ----------------
    private fun build(pos: Int): View = if (pos == items.size) end() else Page().apply { bind(items[pos]) }
    private fun show(pos: Int) {
        stage.removeAllViews(); other = null; otherAt = -1
        here = build(pos).also { stage.addView(it, LayoutParams(MATCH, MATCH)) }
    }
    private fun pages() = listOfNotNull(here as? Page, other as? Page)
    private fun page() = here as? Page

    private fun drag(dy: Float) {
        val want = if (dy < 0) cur + 1 else cur - 1
        if (want !in 0..items.size) { dropOther(); here?.translationY = dy / 4; return } // nothing on that side: it only gives a little
        if (otherAt != want) { dropOther(); otherAt = want; other = build(want).also { stage.addView(it, LayoutParams(MATCH, MATCH)) } }
        here?.translationY = dy
        other?.translationY = dy + if (dy < 0) height else -height
    }
    private fun dropOther() { other?.let { stage.removeView(it) }; other = null; otherAt = -1 }

    private fun drop(dy: Float, v: Float) {
        val next = other; val to = otherAt
        val go = next != null && (abs(dy) > height * 0.12f || abs(v) > a.dp(350)) && !(v * dy < 0 && abs(v) > a.dp(350))
        moving = true
        val end = if (!go) 0f else if (dy < 0) -height.toFloat() else height.toFloat()
        val rest = if (height > 0) abs(end - (here?.translationY ?: 0f)) / height else 0f
        ValueAnimator.ofFloat(here?.translationY ?: 0f, end).apply {
            duration = if (T.reduceMotion(a)) 0L else (120 + 160 * rest).toLong()
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { val t = it.animatedValue as Float; here?.translationY = t; if (next != null) next.translationY = t + if (dy < 0) height else -height }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    moving = false
                    if (go) { here?.let { stage.removeView(it) }; here = next; next!!.translationY = 0f; other = null; otherAt = -1; settle(to) }
                    else { here?.translationY = 0f; dropOther() }
                }
            })
            start()
        }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; dragging = false; speed?.recycle(); speed = VelocityTracker.obtain(); speed?.addMovement(e); return moving }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                if (!moving && abs(e.y - y0) > slop && abs(e.y - y0) > abs(e.x - x0)) { dragging = true; y0 = e.y; return true }
            }
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (moving && !dragging) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                if (!dragging && abs(e.y - y0) > slop) { dragging = true; y0 = e.y }
                if (dragging) drag(e.y - y0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                speed?.addMovement(e); speed?.computeCurrentVelocity(1000)
                drop(e.y - y0, speed?.yVelocity ?: 0f)
            }
        }
        return true
    }

    fun start() {
        askedAt = System.currentTimeMillis()
        TToast.push(this)
        TState.changed.observeForever(changed)
        handler.post(tick)
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        TState.changed.removeObserver(changed)
        TToast.pop(this)
    }

    private fun settle(pos: Int) {
        if (pos == cur) return
        cur = pos
        val i = items.getOrNull(pos)
        if (i == null) { host.pause(); return }
        askedAt = System.currentTimeMillis()
        val now = host.state()
        if (now?.id == i.url?.toID()) { if (now?.wants == false) host.toggle() } else { host.pause(); host.play(i) }
    }

    private val tick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, 120)
            val now = host.state() ?: return
            val p = page() ?: return
            if (now.id != p.id) return
            if (now.w > 0) host.fill(now.h > now.w * 1.2f)
            // the picture of the previous video never shows through
            if (now.w > 0 && now.pos > 0 && (now.playing || !now.wants) && System.currentTimeMillis() - askedAt > 250) p.cover(false)
            p.progress(if (now.total > 0) now.pos.toFloat() / now.total else 0f)
            p.paused(!now.wants)
            p.failed(now.failed)
        }
    }

    private inner class Page : FrameLayout(a) {
        var id: String? = null
        private var item: StreamItem? = null
        private val image = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(TD.BG) }
        private val like = side("like", "Curtir") { TState.toggleLiked(a, it) }
        private val save = side("plus", "Salvar") { TState.toggleSaved(a, it) }
        private val down = side("download", "Baixar") { TState.toggleDownload(a, it) }
        private val send = side("share", "Enviar") { host.share(it) }
        private val face = TAvatar(a, 15f)
        private val name = a.dText("", 15f, 700, lines = 1)
        private val follow = a.dText("", 13f, 800, lines = 1).apply { gravity = Gravity.CENTER; padDp(15, 0, 15, 0) }
        private val title = a.dText("", 20f, 900, lines = 3, lineHeight = 1.2f, tracking = -0.2f)
        private val views = a.dText("", 13.5f, 600, 0xFFDCDCE2.toInt(), 2, 1.35f)
        private val bar = View(a).apply { background = shape(TD.RED, a.dp(9).toFloat()); pivotX = 0f; scaleX = 0f }
        private val badge = a.dIcon("play", 38f).apply { background = oval(TD.RED); alpha = 0f; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        private val error = a.dText("Não deu pra tocar este Short agora.\nArrasta pra cima pra ver o próximo.", 15f, 700, lineHeight = 1.5f).apply {
            gravity = Gravity.CENTER; visibility = GONE; padDp(22, 16, 22, 16); background = shape(0xE6101013.toInt(), a.dp(22).toFloat())
        }

        init {
            addView(image, LayoutParams(MATCH, MATCH))
            addView(View(a).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x99000000.toInt(), 0, 0, 0, 0xD9000000.toInt()))
            }, LayoutParams(MATCH, MATCH))
            isClickable = true
            setOnClickListener { host.toggle() }
            holdForMenu(scaleTo = 1f) { item?.let { a.openVideoMenu(it) } }
            val foot = bottomInset / resources.displayMetrics.density
            put(a.col { gravity = Gravity.CENTER_HORIZONTAL; listOf(like, save, down, send).forEachIndexed { i, v -> put(v, t = if (i == 0) 0 else 15) } },
                WRAP, WRAP, Gravity.BOTTOM or Gravity.END, r = 12, b = 88 + foot.toInt())
            put(a.col {
                put(a.row {
                    put(face, 38, 38, r = 10)
                    put(name.apply { maxWidth = a.dp(170) })
                    put(follow, WRAP, 36, l = 11)
                }, MATCH)
                put(title, MATCH, t = 13); put(views, MATCH, t = 6)
            }, MATCH, WRAP, Gravity.BOTTOM, l = 18, r = 84, b = 30 + foot.toInt())
            put(FrameLayout(a).apply { background = shape(0x44FFFFFF, a.dp(9).toFloat()); addView(bar, LayoutParams(MATCH, MATCH)) },
                MATCH, 3, Gravity.BOTTOM, l = 18, r = 18, b = 14 + foot.toInt())
            put(badge, 84, 84, Gravity.CENTER)
            put(error, WRAP, WRAP, Gravity.CENTER, l = 30, r = 30)
            follow.tap { val i = item ?: return@tap; TState.toggleSubscribed(a, i.uploaderUrl ?: return@tap, TFmt.channel(i), i.uploaderAvatar, i.uploaderVerified == true) }
        }

        private fun side(icon: String, label: String, act: (StreamItem) -> Unit): LinearLayout = a.col {
            gravity = Gravity.CENTER_HORIZONTAL
            put(a.dIcon(icon, 25f).apply { background = glass() }, 52, 52)
            put(a.dText(label, 12f, 700, lines = 1).apply { setShadowLayer(8f, 0f, 1f, 0xFF000000.toInt()) }, t = 6)
            contentDescription = label
            tap { item?.let(act) }
        }

        fun bind(i: StreamItem) {
            item = i; id = i.url?.toID()
            cover(true); progress(0f); paused(false); failed(false)
            // the tall picture YouTube keeps for Shorts; the normal one when there is none
            val tall = "https://i.ytimg.com/vi/$id/oar2.jpg"
            if (TDemo.on) ImageHelper.loadImage(i.thumbnail, image)
            else image.load(tall) { listener(onError = { _, _ -> ImageHelper.loadImage(i.thumbnail, image) }) }
            face.set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl)
            name.text = TFmt.channel(i); title.text = i.title
            views.text = TFmt.meta(i); views.visibility = if (views.text.isEmpty()) GONE else VISIBLE
            contentDescription = "Pausar ou continuar ${i.title}"
            sync()
        }

        private fun mark(v: LinearLayout, on: Boolean, icon: String, filled: Boolean = false) = (v.getChildAt(0) as ImageView).let {
            it.background = if (on) oval(0xFFFFFFFF.toInt()) else glass()
            it.setDIcon(icon, 25f, if (on) 0xFF000000.toInt() else TD.TXT, filled = filled)
        }

        fun sync() {
            val i = item ?: return; val vid = id ?: return
            mark(like, vid in TState.liked, "like", vid in TState.liked)
            mark(save, vid in TState.saved, if (vid in TState.saved) "checkBig" else "plus")
            mark(down, vid in TState.downloaded, if (vid in TState.downloaded) "checkBig" else "download")
            down.alpha = if (vid in TState.downloading) 0.5f else 1f
            val on = TState.isSubscribed(i.uploaderUrl)
            follow.visibility = if (i.uploaderUrl.isNullOrEmpty()) GONE else VISIBLE
            follow.text = if (on) "Inscrito" else "Inscrever-se"
            follow.background = shape(if (on) 0xD91D1D20.toInt() else TD.RED, a.dp(99).toFloat())
        }

        private var covered = true
        fun cover(on: Boolean) {
            if (covered == on) return
            covered = on
            image.animate().cancel()
            if (on) image.alpha = 1f else image.animate().alpha(0f).setDuration(160).start()
        }
        fun progress(f: Float) { bar.scaleX = f.coerceIn(0f, 1f) }
        fun paused(on: Boolean) { val t = if (on) 1f else 0f; if (badge.alpha != t && badge.tag != t) { badge.tag = t; badge.animate().alpha(t).setDuration(160).start() } }
        fun failed(on: Boolean) { error.visibility = if (on) VISIBLE else GONE }
    }

    private fun end() = a.col {
        gravity = Gravity.CENTER; setBackgroundColor(TD.BG); padDp(34, 0, 34, 0)
        put(a.dText("Acabou por aqui", 28f, 900, tracking = -0.4f).apply { gravity = Gravity.CENTER }, MATCH)
        put(a.dText("Você viu todos os Shorts novos dos canais que segue.", 15f, 500, TD.MUT, lineHeight = 1.5f).apply { gravity = Gravity.CENTER }, MATCH, t = 10, b = 24)
        put(a.dText("Voltar pro Início", 16f, 800, 0xFF000000.toInt()).apply { gravity = Gravity.CENTER; background = shape(0xFFFFFFFF.toInt(), a.dp(99).toFloat()); tap { host.leave() } }, MATCH, 54)
        put(a.dText("Ver de novo", 16f, 800).apply { gravity = Gravity.CENTER; background = shape(TD.PANEL2, a.dp(99).toFloat()); tap { post { show(0); settle(0) } } }, MATCH, 54, t = 10)
    }
}
