package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.sheets.VideoOptionsBottomSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** opening a video always shows the cover first; it only plays after "Assistir" */
fun Context.openVideo(item: StreamItem, offline: Boolean = false, autoStart: Boolean = false, list: List<StreamItem>? = null) {
    val id = item.url?.toID() ?: return
    if (list != null) TSeq.set(list) else if (!TSeq.has(id)) TSeq.clear()
    // Shorts have their own screen; inside a playlist they play like the rest of it
    if (item.isShort && !offline && list == null && !com.github.libretube.helpers.VOff.none) { TShorts.open(this, item); return }
    TShorts.cancel()
    if (autoStart) TPlay.startNext()
    TPlay.item = item
    NavigationHelper.navigateVideo(this, PlayerData(videoId = id, isOffline = offline))
}

fun Context.openVideoMenu(item: StreamItem) {
    val a = act as? BaseActivity ?: return
    if (a.supportFragmentManager.isStateSaved) return
    VideoOptionsBottomSheet.of(item).show(a.supportFragmentManager)
}

/** 16:9 (or any ratio) frame with rounded corners */
class TThumb(c: Context, private val ratio: Float, radius: Float) : FrameLayout(c) {
    val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    init { setBackgroundColor(T.THUMB); addView(image, LayoutParams(MATCH, MATCH)); round(radius) }
    override fun onMeasure(w: Int, h: Int) {
        val ww = MeasureSpec.getSize(w)
        super.onMeasure(MeasureSpec.makeMeasureSpec(ww, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((ww * ratio).toInt(), MeasureSpec.EXACTLY))
    }
}

/** round channel picture; the channel's initial while there is no picture */
class TAvatar(c: Context, private val letterSize: Float = 16f, letterColor: Int = T.SOFT) : FrameLayout(c) {
    private val letter = c.tText("", letterSize, 800, letterColor, 1).apply { gravity = Gravity.CENTER }
    private val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    init {
        background = oval(T.PANEL2)
        put(letter, MATCH, MATCH); put(img, MATCH, MATCH)
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
    }
    private var want: String? = null
    /** [video] = a video of this channel: when nothing brought the picture, the owner of that video says it */
    fun set(url: String?, name: String?, channelId: String? = null, video: String? = null) {
        letter.text = name?.trim()?.firstOrNull()?.uppercase().orEmpty()
        val u = url?.takeIf { it.isNotEmpty() } ?: TAvatars.of(channelId, name)
        ImageHelper.loadImage(u, img)
        val me = "$channelId|$name|$video"; want = me
        if (u == null && video != null) TAvatars.find(video, channelId, name) { found -> if (want == me) ImageHelper.loadImage(found, img) }
    }
}

/**
 * the picture of each channel, kept on the phone. The cards of the account come without it: then the page of the card's own
 * video is asked who its owner is, once per channel. That way it is always the picture of the right channel; the initial
 * only stays when there is really none.
 */
object TAvatars {
    private val prefs by lazy { com.github.libretube.LibreTubeApp.instance.getSharedPreferences("vibe_channels", Context.MODE_PRIVATE) }
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var loaded = false
    private fun norm(n: String?) = n.orEmpty().trim().lowercase()
    private fun all(): MutableMap<String, String> { if (!loaded) synchronized(this) { if (!loaded) { prefs.all.forEach { (k, v) -> (v as? String)?.let { map.putIfAbsent(k, it) } }; loaded = true } }; return map }
    private fun ids(id: String?, name: String?): List<String> { val n = norm(name); val i = id?.toID().orEmpty(); return listOfNotNull(if (i.isNotEmpty() && n.isNotEmpty()) "$i|$n" else null, if (i.isNotEmpty() && n.isEmpty()) i else null, if (n.isNotEmpty()) "|$n" else null) }

    fun of(channelUrl: String?, name: String? = null): String? { val m = all(); return ids(channelUrl, name).firstNotNullOfOrNull { m[it] } }
    fun learn(url: String?, avatar: String?, name: String? = null) {
        if (avatar.isNullOrEmpty() || !avatar.startsWith("http") && !TDemo.on) return
        val m = all(); val i = url?.toID().orEmpty(); val n = norm(name); val new = HashMap<String, String>()
        if (i.isNotEmpty()) { new[i] = avatar; if (n.isNotEmpty()) new["$i|$n"] = avatar }
        if (n.isNotEmpty()) new["|$n"] = avatar
        val changed = new.filter { m[it.key] != it.value }; if (changed.isEmpty()) return
        m.putAll(changed); if (TDemo.on) return
        prefs.edit().apply { if (prefs.all.size > 3000) clear(); changed.forEach { (k, v) -> putString(k, v) } }.apply()
    }

    private val gate = kotlinx.coroutines.sync.Semaphore(3)
    private val asking = HashMap<String, MutableList<(String) -> Unit>>(); private val missed = HashMap<String, Long>()
    /** always on the main thread */
    fun find(video: String, channelId: String?, name: String?, got: (String) -> Unit) {
        val id = video.toID(); if (id.length != 11 || TDemo.on) return
        val k = norm(name).ifEmpty { channelId ?: id }
        if (System.currentTimeMillis() - (missed[k] ?: 0L) < 10 * 60_000L) return
        asking[k]?.let { it += got; return }
        asking[k] = mutableListOf(got)
        TState.scope.launch {
            val d = withContext(Dispatchers.IO) { gate.acquire(); try { runCatching { com.github.libretube.api.TubioDetails.load(id) }.getOrNull() } finally { gate.release() } }
            val pic = d?.avatar?.replace(Regex("=s\\d+"), "=s176")
            if (pic != null) { learn(d.channelId ?: channelId, pic, d.channel); learn(channelId, pic, name) } else missed[k] = System.currentTimeMillis()
            asking.remove(k)?.let { l -> if (pic != null) l.forEach { it(pic) } }
        }
    }
}

private fun Context.seal(size: Float = 13f, bg: Int = T.BLACK85, weight: Int = 700, radius: Float = 7f, h: Int = 8, v: Int = 3) =
    dText("", size, weight, lines = 1).apply { background = shape(bg, dp(radius).toFloat()); padDp(h, v, h, v) }

/** duration on the right, AO VIVO / Novo on the left */
private class Seals(c: Context, f: FrameLayout, small: Boolean = false) {
    val dur = c.seal(if (small) 12f else 13f, h = if (small) 6 else 8)
    val live = c.seal(bg = T.RED, weight = 800, h = 9).apply { text = "AO VIVO"; letterSpacing = 0.03f }
    val fresh = c.seal(h = 9).apply { text = "Novo" }
    init {
        f.put(dur, g = Gravity.BOTTOM or Gravity.END, r = 10, b = 10)
        f.put(live, l = 10, t = 10); f.put(fresh, l = 10, t = 10)
    }
    fun bind(i: StreamItem, showNew: Boolean = true) {
        val isLive = i.isLive && !i.isUpcoming
        live.visibility = if (isLive) View.VISIBLE else View.GONE
        fresh.visibility = if (showNew && !isLive && TFmt.isNew(i)) View.VISIBLE else View.GONE
        dur.visibility = if (isLive || (i.duration ?: 0) <= 0) View.GONE else View.VISIBLE
        dur.text = TFmt.time(i.duration ?: 0)
    }
}

/** "Pra você" card: big thumb, avatar, title, meta and ⋮ */
@SuppressLint("ViewConstructor")
class TBigCard(c: Context) : LinearLayout(c) {
    private val thumb = TThumb(c, 9f / 16f, 24f)
    private val seals = Seals(c, thumb)
    private val av = TAvatar(c)
    private val title = c.tText("", 16.5f, 700, lines = 2, lineHeight = 1.32f)
    private val meta = c.tText("", 13.5f, 500, T.MUT, 2, 1.4f)
    private var item: StreamItem? = null
    var onOpen: ((StreamItem) -> Unit)? = null

    init {
        orientation = VERTICAL
        isClickable = true
        put(thumb, MATCH)
        put(c.row {
            gravity = Gravity.TOP
            put(av, 38, 38, r = 12)
            put(c.col { put(title, MATCH); put(meta, MATCH, t = 4) }, weight = 1f)
            put(c.tIcon("dots", 22f, T.MUT).apply {
                contentDescription = "Opções do vídeo"
                tap { item?.let { c.openVideoMenu(it) } }
            }, 44, 48, t = -10, r = -12)
        }, MATCH, l = 2, t = 14, r = 2)
        setOnClickListener { item?.let { i -> onOpen?.invoke(i) ?: c.openVideo(i) } }
        holdForMenu { item?.let { c.openVideoMenu(it) } }
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(20), 0, dp(20), dp(26)) }
    }

    fun bind(i: StreamItem) {
        item = i
        ImageHelper.loadImage(i.thumbnail, thumb.image)
        seals.bind(i)
        av.set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl, i.url)
        title.text = i.title
        meta.text = TFmt.brief(i); com.github.libretube.api.VCrowd.dress(i, title, thumb.image)
        contentDescription = "Assistir ${i.title}"
    }
}

/** card of "Continuar": how much is left over the picture, the red line, one line of title and where it is from */
@SuppressLint("ViewConstructor")
class TWideCard(c: Context) : LinearLayout(c) {
    private val thumb = TThumb(c, 149f / 264f, 20f)
    private val left = c.seal(12.5f, radius = 8f, h = 9, v = 4)
    private val track = FrameLayout(c).apply { setBackgroundColor(0x52FFFFFF) }
    private val fill = View(c).apply { setBackgroundColor(T.RED); pivotX = 0f }
    private val title = c.tText("", 14.5f, 700, lines = 1)
    private val meta = c.tText("", 13f, 500, T.MUT, 1)
    private var item: StreamItem? = null
    private var go: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        isClickable = true
        put(thumb, MATCH)
        thumb.put(left, g = Gravity.BOTTOM or Gravity.START, l = 10, b = 13)
        track.addView(fill, FrameLayout.LayoutParams(MATCH, MATCH))
        thumb.put(track, MATCH, 4, Gravity.BOTTOM)
        put(title, MATCH, l = 2, t = 10, r = 2); put(meta, MATCH, l = 2, t = 2, r = 2)
        setOnClickListener { go?.invoke() ?: item?.let { c.openVideo(it) } }
        holdForMenu { go?.invoke() ?: item?.let { c.openVideoMenu(it) } }
    }

    fun bind(x: TContinue) {
        val i = x.item; item = i; go = x.open
        ImageHelper.loadImage(i.thumbnail, thumb.image)
        title.text = i.title
        meta.text = if (x.kind == null) TFmt.channel(i) else x.sub
        val total = (i.duration ?: 0).coerceAtLeast(1)
        left.text = "faltam ${((total - x.positionSec + 59) / 60).coerceAtLeast(1)} min"
        fill.scaleX = (x.positionSec.toFloat() / total).coerceIn(0.02f, 1f); if (x.kind == null) com.github.libretube.api.VCrowd.dress(i, title, thumb.image) else { title.tag = null; thumb.image.tag = null }
        contentDescription = "Continuar ${i.title}"
    }
}

/** vertical poster of Shorts / "Pra você explorar" */
@SuppressLint("ViewConstructor")
class TShortCard(c: Context) : FrameLayout(c) {
    private val thumb = TThumb(c, 270f / 169f, 20f)
    private val title = c.dText("", 14.5f, 800, lines = 3, lineHeight = 1.28f)
    private val meta = c.tText("", 13f, 600, 0xFFDCDCE2.toInt(), 2, 1.35f)
    private var item: StreamItem? = null
    init {
        isClickable = true
        addView(thumb, LayoutParams(MATCH, WRAP))
        thumb.addView(View(c).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE0000000.toInt(), 0x66000000, 0, 0))
        }, LayoutParams(MATCH, MATCH))
        thumb.put(c.col { put(title, MATCH); put(meta, MATCH, t = 5) }, MATCH, WRAP, Gravity.BOTTOM, 12, 0, 12, 12)
        setOnClickListener { item?.let { c.openVideo(it) } }
        holdForMenu { item?.let { c.openVideoMenu(it) } }
    }
    fun bind(i: StreamItem, sub: String) {
        item = i
        ImageHelper.loadImage(i.thumbnail, thumb.image)
        title.text = i.title; meta.text = sub
        meta.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
        contentDescription = "Assistir ${i.title}"
    }
}

/** big picture with the name over it: what plays next */
@SuppressLint("ViewConstructor")
class TOver(c: Context) : FrameLayout(c) {
    private val thumb = TThumb(c, 9f / 16f, 24f); private val tag = c.dText("", 11f, 900, lines = 1, tracking = .4f).apply { background = shape(T.RED, dp(99).toFloat()); padDp(11, 5, 11, 5) }
    private val title = c.dText("", 18f, 900, lines = 2, lineHeight = 1.2f); private val meta = c.dText("", 12.5f, 600, 0xFFE4E4E8.toInt(), 1); private var item: StreamItem? = null; private var open: (StreamItem) -> Unit = {}
    init {
        addView(thumb, LayoutParams(MATCH, WRAP)); thumb.put(View(c).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE0000000.toInt(), 0x59000000, 0, 0)) }, MATCH, MATCH)
        thumb.put(tag, l = 12, t = 12); thumb.put(c.col { put(title, MATCH); put(meta, MATCH, t = 4) }, MATCH, WRAP, Gravity.BOTTOM, 16, 0, 16, 15)
        tap { item?.let { open(it) } }; holdForMenu { item?.let { c.openVideoMenu(it) } }
    }
    fun bind(i: StreamItem, mark: String, act: (StreamItem) -> Unit) { item = i; open = act; tag.text = if (i.isLive) "AO VIVO" else mark; ImageHelper.loadImage(i.thumbnail, thumb.image); title.text = i.title; meta.text = TFmt.brief(i); com.github.libretube.api.VCrowd.dress(i, title, thumb.image); contentDescription = "Próximo: ${i.title}" }
}

/** half width: picture, name, channel and views */
@SuppressLint("ViewConstructor")
class TSmall(c: Context) : LinearLayout(c) {
    private val thumb = TThumb(c, 9f / 16f, 18f); private val seals = Seals(c, thumb, small = true); private val title = c.tText("", 14.5f, 800, lines = 2, lineHeight = 1.28f); private val meta = c.tText("", 12.5f, 600, T.MUT, 2, 1.35f); private var item: StreamItem? = null; private var open: (StreamItem) -> Unit = {}
    init {
        orientation = VERTICAL; put(thumb, MATCH)
        put(c.row { gravity = Gravity.TOP; put(c.col { put(title, MATCH); put(meta, MATCH, t = 3) }, weight = 1f); put(c.tIcon("dots", 19f, T.MUT).apply { contentDescription = "Opções do vídeo"; tap { item?.let { c.openVideoMenu(it) } } }, 28, 40, t = -6, r = -6) }, MATCH, t = 9)
        tap { item?.let { open(it) } }; holdForMenu { item?.let { c.openVideoMenu(it) } }
    }
    fun bind(i: StreamItem, act: (StreamItem) -> Unit) { item = i; open = act; ImageHelper.loadImage(i.thumbnail, thumb.image); seals.bind(i, false); title.text = i.title; com.github.libretube.api.VCrowd.dress(i, title, thumb.image); meta.text = listOf(TFmt.channel(i), TFmt.meta(i).substringBefore(" · ")).filter { it.isNotEmpty() }.joinToString("\n"); contentDescription = "Assistir ${i.title}" }
}

/** compact row: A seguir, Baixados, Histórico, listas */
@SuppressLint("ViewConstructor")
class TNextItem(c: Context) : LinearLayout(c) {
    private val thumb = TThumb(c, 9f / 16f, 16f)
    private val seals = Seals(c, thumb)
    private val title = c.tText("", 15.5f, 700, lines = 2, lineHeight = 1.32f)
    private val meta = c.tText("", 13f, 500, T.MUT, 2, 1.45f)
    private var item: StreamItem? = null
    private var open: (StreamItem) -> Unit = { c.openVideo(it) }
    private val dl = com.github.libretube.music.VDl(c); private val dots = c.tIcon("dots", 22f, T.MUT).apply { contentDescription = "Opções do vídeo"; tap { item?.let { c.openVideoMenu(it) } } }
    init {
        orientation = HORIZONTAL; gravity = Gravity.TOP
        isClickable = true
        padDp(20, 10, 12, 10)
        put(thumb, 148, r = 12)
        put(c.col { put(title, MATCH); put(meta, MATCH, t = 5) }, weight = 1f)
        put(dots, 48, 42, l = 2); put(dl, 48, 42, l = 2)
        setOnClickListener { item?.let { open(it) } }
        holdForMenu { item?.let { c.openVideoMenu(it) } }
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
    }
    fun bind(i: StreamItem, sub: String = TFmt.short(i), own: Boolean = false, onOpen: ((StreamItem) -> Unit)? = null) {
        item = i; dots.visibility = if (own) GONE else VISIBLE; if (own) dl.bind(i) else dl.visibility = GONE
        open = onOpen ?: { context.openVideo(it) }
        ImageHelper.loadImage(i.thumbnail, thumb.image)
        seals.bind(i, showNew = false)
        // channel on one line, views and date on the other: a "·" never starts or ends a line
        title.text = i.title; com.github.libretube.api.VCrowd.dress(i, title, thumb.image); meta.text = sub.replaceFirst(" · ", "\n")
        contentDescription = "Assistir ${i.title}"
    }
}

/** a horizontal row that never leaves the first card glued to the edge (snap keeps the 20 dp margin) */
class TRow<V : View>(c: Context, private val widthDp: Int, gapDp: Int = 16, snap: Boolean = true, private val pad: Int = 20, private val make: () -> V, private val bind: (V, Int) -> Unit) : RecyclerView(c) {
    private var count = 0
    private val ad = object : Adapter<ViewHolder>() {
        override fun getItemCount() = count
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : ViewHolder(make().apply {
            layoutParams = LayoutParams(dp(widthDp), WRAP).apply { marginEnd = dp(gapDp) }
        }) {}
        @Suppress("UNCHECKED_CAST")
        override fun onBindViewHolder(holder: ViewHolder, position: Int) = bind(holder.itemView as V, position)
    }
    init {
        layoutManager = LinearLayoutManager(c, HORIZONTAL, false)
        adapter = ad
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        padDp(pad, 2, 4, 8)
        isNestedScrollingEnabled = false
        itemAnimator = null
        if (snap) StartSnap().attachToRecyclerView(this)
    }
    @SuppressLint("NotifyDataSetChanged")
    fun show(n: Int) { count = n; ad.notifyDataSetChanged() }

    private class StartSnap : LinearSnapHelper() {
        override fun calculateDistanceToFinalSnap(lm: LayoutManager, target: View): IntArray =
            intArrayOf(lm.getDecoratedLeft(target) - lm.paddingLeft, 0)
        override fun findSnapView(lm: LayoutManager): View? {
            if (lm !is LinearLayoutManager) return null
            // the end of the row stays where it is
            if (lm.findLastCompletelyVisibleItemPosition() == lm.itemCount - 1) return null
            return (0 until lm.childCount).mapNotNull { lm.getChildAt(it) }.minByOrNull { kotlin.math.abs(lm.getDecoratedLeft(it) - lm.paddingLeft) }
        }
    }
}

/** rows of a screen: fixed blocks (headers, horizontal rows) + recycled video cards */
sealed class TItem {
    class Block(val view: View) : TItem()
    class Big(val item: StreamItem) : TItem()
    class Next(val item: StreamItem, val sub: String? = null, /** inside a channel: only the download at the right */ val own: Boolean = false, val open: ((StreamItem) -> Unit)? = null) : TItem()
    class Posters(val a: StreamItem, val b: StreamItem?) : TItem()
    class Track(val song: com.github.libretube.music.Song, val rank: Int = 0, val sub: String? = null, val cover: Boolean = true, val more: (() -> Unit)? = null, val open: () -> Unit) : TItem()
    class Lib(val title: String, val sub: String, val art: String?, val round: Boolean = false, val hold: (() -> Unit)? = null, val open: () -> Unit) : TItem()
    class Ep(val ep: com.github.libretube.music.Episode, val from: String, val rank: Int = 0) : TItem()
}

class TList(c: Context) : RecyclerView(c) {
    init { keepLaidOut() }
    private var items: List<TItem> = emptyList()
    private val blocks = HashMap<View, Int>()
    private val byType = HashMap<Int, View>()

    private val ad = object : Adapter<ViewHolder>() {
        override fun getItemCount() = items.size
        override fun getItemViewType(position: Int): Int = when (val i = items[position]) {
            is TItem.Big -> 1
            is TItem.Next -> 2
            is TItem.Posters -> 3
            is TItem.Track -> 4
            is TItem.Lib -> 5
            is TItem.Ep -> 6
            is TItem.Block -> blocks.getOrPut(i.view) { (100 + blocks.size).also { byType[it] = i.view } }
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v: View = when (viewType) {
                1 -> TBigCard(parent.context)
                2 -> TNextItem(parent.context)
                4 -> com.github.libretube.music.MTrackRow(parent.context)
                5 -> com.github.libretube.music.MLibRow(parent.context)
                6 -> com.github.libretube.music.VEpRow(parent.context)
                3 -> parent.context.row {
                    gravity = Gravity.TOP
                    layoutParams = LayoutParams(MATCH, WRAP)
                    padDp(20, 0, 20, 22)
                    put(TShortCard(context), weight = 1f, r = 7); put(TShortCard(context), weight = 1f, l = 7)
                }
                else -> FrameLayout(parent.context).apply { layoutParams = LayoutParams(MATCH, WRAP) }
            }
            return object : ViewHolder(v) {}
        }
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            when (val i = items[position]) {
                is TItem.Big -> (holder.itemView as TBigCard).bind(i.item)
                is TItem.Next -> (holder.itemView as TNextItem).bind(i.item, i.sub ?: TFmt.short(i.item), i.own, i.open)
                is TItem.Track -> (holder.itemView as com.github.libretube.music.MTrackRow).bind(i)
                is TItem.Lib -> (holder.itemView as com.github.libretube.music.MLibRow).bind(i)
                is TItem.Ep -> (holder.itemView as com.github.libretube.music.VEpRow).bind(i.ep, i.from, i.rank)
                is TItem.Posters -> (holder.itemView as LinearLayout).let { row ->
                    (row.getChildAt(0) as TShortCard).bind(i.a, sub(i.a))
                    (row.getChildAt(1) as TShortCard).let { p -> p.visibility = if (i.b == null) View.INVISIBLE else View.VISIBLE; i.b?.let { p.bind(it, sub(it)) } }
                }
                is TItem.Block -> (holder.itemView as FrameLayout).let { f ->
                    if (i.view.parent !== f) {
                        (i.view.parent as? ViewGroup)?.removeView(i.view)
                        f.removeAllViews(); f.addView(i.view, FrameLayout.LayoutParams(MATCH, WRAP))
                    }
                }
            }
        }
        private fun sub(i: StreamItem) = TFmt.channel(i)
    }

    init {
        layoutManager = LinearLayoutManager(c)
        adapter = ad
        itemAnimator = null
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        setBackgroundColor(T.BG)
        // this list already leaves its own room for the floating bar (see applyTubioBottomRoom)
        setTag(com.github.libretube.R.id.tubioNavAvatar, true)
    }

    /** the activity keeps the insets to itself, so the list asks for them when it gets on screen */
    override fun onAttachedToWindow() { super.onAttachedToWindow(); room(); post { room() }; com.github.libretube.music.MHost.up.observeForever(up) }
    override fun onDetachedFromWindow() { com.github.libretube.music.MHost.up.removeObserver(up); super.onDetachedFromWindow() }
    private val up = androidx.lifecycle.Observer<Boolean> { room() }

    /** first visible row and how much of it is hidden; used when the screen is built again */
    var spot: Pair<Int, Int>? = null
    fun where(): Pair<Int, Int>? { val m = layoutManager as LinearLayoutManager; val p = m.findFirstVisibleItemPosition(); val v = m.findViewByPosition(p) ?: return null; return if (p == 0 && v.top >= paddingTop) null else p to v.top - paddingTop }
    override fun onScrollStateChanged(state: Int) { if (state == SCROLL_STATE_DRAGGING) spot = null }
    /** the melted picture behind the top of the calm screens; it goes up with the list */
    private var lamp: android.graphics.Bitmap? = null; private var lampOf: String? = null; private var glow = 0f; private var gone = 0
    val lit get() = lamp != null
    var onLit: () -> Unit = {}
    fun light(url: String?) {
        if (url == lampOf) return; lampOf = url
        TState.scope.launch {
            val b = TLight.of(context, url); if (lampOf != url) return@launch
            lamp = b; invalidate(); onLit(); if (b == null) return@launch
            if (T.reduceMotion(context)) { glow = 1f; return@launch }
            android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(600).apply { addUpdateListener { glow = it.animatedValue as Float; invalidate() }; start() }
        }
    }
    val lampTop: Int get() { val m = layoutManager as LinearLayoutManager; if (m.findFirstVisibleItemPosition() == 0) m.findViewByPosition(0)?.let { gone = paddingTop - it.top }; return gone }
    override fun onScrolled(dx: Int, dy: Int) { super.onScrolled(dx, dy); gone += dy; if (lamp != null) invalidate() }
    override fun onDraw(cv: android.graphics.Canvas) { lamp?.let { TLight.draw(cv, this, it, -lampTop.toFloat(), glow) }; super.onDraw(cv) }

    /** profile and album pages: the picture goes up to the top edge and two fixed buttons stay at the bottom */
    var bleed = false
    /** Música and Podcast keep a taller mini player over the bar */
    var tall = false
    private fun room() {
        val t = if (bleed) 0 else statusInset(); val b = navInset() + dp(if (bleed) 210 else if (com.github.libretube.music.MHost.up.value == true) 178 else 112)
        if (paddingTop != t || paddingBottom != b) setPadding(0, t, 0, b)
    }

    /** the blocks that stay at the top are left alone: redrawing them would take the focus off the search field while typing */
    fun show(list: List<TItem>) {
        val old = items
        items = list
        var same = 0
        while (same < old.size && same < list.size) {
            val a = old[same]; val b = list[same]
            if (a is TItem.Block && b is TItem.Block && a.view === b.view) same++ else break
        }
        val before = old.size - same; val now = list.size - same
        val both = minOf(before, now)
        if (both > 0) ad.notifyItemRangeChanged(same, both)
        if (now > before) ad.notifyItemRangeInserted(same + both, now - before)
        if (before > now) ad.notifyItemRangeRemoved(same + both, before - now)
        spot?.let { (p, y) -> if (p < list.size) { spot = null; (layoutManager as LinearLayoutManager).scrollToPositionWithOffset(p, y) } }
    }
}

/** "nothing here" text with its white button */
fun Context.emptyBlock(title: String, text: String, button: String? = null, onTap: () -> Unit = {}): LinearLayout = col {
    gravity = Gravity.CENTER_HORIZONTAL
    padDp(34, 52, 34, 52)
    put(tText(title, 18f, 800).apply { gravity = Gravity.CENTER })
    put(tText(text, 15f, 500, T.MUT, lineHeight = 1.6f).apply { gravity = Gravity.CENTER }, t = 6)
    if (button != null) put(tText(button, 14f, 800, T.ONT).apply {
        background = shape(T.ON, dp(99).toFloat()); gravity = Gravity.CENTER; padDp(22, 0, 22, 0); tap { onTap() }
    }, WRAP, 48, t = 16)
}

/** grey shimmering blocks while something loads */
class TSkeleton(c: Context, private val big: Boolean = false) : View(c) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var x = 0f
    private val anim = android.animation.ValueAnimator.ofFloat(-1f, 2f).apply {
        duration = 1100; repeatCount = android.animation.ValueAnimator.INFINITE; interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { x = it.animatedValue as Float; invalidate() }
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), if (big) dp(560) else dp(6 + 250 + 16 + 250 + 6))
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!T.reduceMotion(context)) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onDraw(cv: android.graphics.Canvas) {
        val w = width.toFloat()
        p.shader = android.graphics.LinearGradient(w * x, 0f, w * (x + .6f), 0f, intArrayOf(T.PANEL, T.PANEL2, T.PANEL), null, android.graphics.Shader.TileMode.CLAMP)
        val r = dp(20).toFloat(); val m = dp(20).toFloat(); val g = dp(14)
        if (big) {
            val hh = (w - 2 * m) * 9 / 16
            for (i in 0..1) { val y = i * (hh + dp(90)); cv.drawRoundRect(m, y, w - m, y + hh, dp(24).toFloat(), dp(24).toFloat(), p); cv.drawRoundRect(m, y + hh + dp(16), w * .7f, y + hh + dp(34), dp(8).toFloat(), dp(8).toFloat(), p) }
        } else {
            val cw = (w - 2 * m - g) / 2
            for (i in 0..3) { val l = m + (i % 2) * (cw + g); val t = dp(6) + (i / 2) * dp(266).toFloat(); cv.drawRoundRect(l, t, l + cw, t + dp(250), r, r, p) }
        }
    }
}

/** "Continuar assistindo" with the saved position of each video */
class TContinue(val item: StreamItem, val positionSec: Long, val sub: String, /** null = video */ val kind: String? = null, val at: Long = 0, val open: (() -> Unit)? = null)

suspend fun continueList(local: List<StreamItem>, account: List<StreamItem>): List<TContinue> = withContext(Dispatchers.IO) {
    val ids = local.mapNotNull { it.url?.toID() }.toSet()
    suspend fun of(i: StreamItem, where: String): TContinue? {
        val total = i.duration ?: 0
        if (total <= 0) return null
        val pos = (DatabaseHelper.getWatchPosition(i.url!!.toID()) ?: 0L) / 1000
        if (pos <= 5 || pos >= total * 0.95) return null
        return TContinue(i, pos, listOf(TFmt.channel(i), where).filter { it.isNotEmpty() }.joinToString(" · "), at = com.github.libretube.helpers.VTaste.at(i.url!!.toID()))
    }
    local.mapNotNull { of(it, "neste celular") } + account.filter { it.url?.toID() !in ids }.mapNotNull { of(it, "em outro aparelho") }
}
