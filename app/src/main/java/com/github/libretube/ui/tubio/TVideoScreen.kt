package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.text.method.LinkMovementMethodCompat
import androidx.core.text.parseAsHtml
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.Comment
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Streams
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.obj.ChannelIdentifier
import com.github.libretube.util.HtmlParser
import com.github.libretube.util.LinkHandler
import com.github.libretube.util.PlayingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * LUMEN TUBIO — video page (prototype 3, section 7). Two moments with the same details:
 *  - [cover]: tall bleeding cover, big title over it, waiting for "Assistir";
 *  - watching: the 16:9 player on top and the title right below it.
 */
@SuppressLint("SetTextI18n")
class TVideoScreen(private val c: Context, private val scope: CoroutineScope, private val host: Host) {
    interface Host {
        fun back()
        fun play()                     // "Assistir" / "Pausar" / big button
        fun seekBy(sec: Int)
        fun seekTo(fraction: Float)
        fun seekToSec(sec: Long)
        fun sendToTv()
        fun openSettings()
        fun share()
        fun openChannel()
        fun openLink(link: String)
        fun openReplies()
        fun downloadOptions()
        fun openNext(item: StreamItem)
    }

    private var item: StreamItem? = null
    private var streams: Streams? = null
    private var related: List<StreamItem> = emptyList()
    private var sameChannel: List<StreamItem>? = null
    private var filter = 0
    private var descOpen = false
    private var job: Job? = null
    private var commentsJob: Job? = null
    private var nextComments: String? = null

    // ---------------- cover ----------------
    private val coverImg = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val coverTitle = c.dText("", 38f, 900, lines = 4, lineHeight = 1.06f, tracking = -0.6f).apply { setShadowLayer(dp(12).toFloat(), 0f, dp(3).toFloat(), 0xA6000000.toInt()) }
    private val coverMeta = Meta(true)
    private val coverPlay = c.dIcon("play", 32f).apply { background = oval(0x80000000.toInt(), dp(1), 0x59FFFFFF); contentDescription = "Reproduzir ou pausar"; tap { host.play() } }
    private val coverTop: LinearLayout = c.row {
        padDp(16, 16, 16, 0)
        put(glass("back", "Voltar") { host.back() }, 48, 48)
        put(View(c), 1, 1, weight = 1f)
        put(glass("tv", "Continuar na TV") { host.sendToTv() }, 48, 48, r = 9)
        put(glass("sliders", "Ajustes do vídeo") { host.openSettings() }, 48, 48)
    }
    private val coverCtr = c.row {
        gravity = Gravity.CENTER
        put(c.dIcon("back10", 27f, text = "10").apply { background = oval(0x61000000); contentDescription = "Voltar 10 segundos"; tap { host.seekBy(-10) } }, 56, 56)
        put(coverPlay, 74, 74, l = 44, r = 44)
        put(c.dIcon("fwd10", 27f, text = "10").apply { background = oval(0x61000000); contentDescription = "Avançar 10 segundos"; tap { host.seekBy(10) } }, 56, 56)
    }
    val coverHeight: Int get() {
        val h = c.resources.displayMetrics.heightPixels
        return minOf((h * 0.56f).toInt(), c.dp(500)).coerceAtLeast(c.dp(430))
    }
    private val cover = FrameLayout(c).apply {
        setBackgroundColor(0xFF111111.toInt())
        put(coverImg, MATCH, MATCH)
        put(View(c).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, null).apply {
                val low = if (T.light) 0xF0050506.toInt() else T.BG // the title is white: it needs the dark under it in both themes
                val cs = intArrayOf(low, low, 0xB8050506.toInt(), 0x14050506, 0x57050506)
                if (android.os.Build.VERSION.SDK_INT >= 29) setColors(cs, floatArrayOf(0f, .02f, .30f, .58f, 1f)) else colors = intArrayOf(low, 0x99050506.toInt(), 0x14050506, 0x57050506)
            }
        }, MATCH, MATCH)
        put(c.col { put(coverTitle, MATCH); put(coverMeta.view, MATCH, t = 14) }, MATCH, WRAP, Gravity.BOTTOM, 20, 0, 20, 18)
        addView(coverCtr, FrameLayout.LayoutParams(MATCH, WRAP))
        put(coverTop, MATCH)
    }

    private fun glass(icon: String, label: String, act: () -> Unit) =
        c.dIcon(icon).apply { background = oval(0x7A000000); contentDescription = label; tap { act() } }

    /** avatar • channel • views • duration */
    private inner class Meta(val withLength: Boolean) {
        val avatar = TAvatar(c, 14f)
        val name = c.tText("", 14.5f, 600, if (withLength) T.W else T.SOFT, 1)
        val rest = c.tText("", 14.5f, 600, if (withLength) T.W else T.SOFT, 1)
        val view = c.row {
            put(avatar, 34, 34, r = 10)
            put(name)
            put(rest, weight = 1f, l = 10)
            isClickable = true; setOnClickListener { host.openChannel() }
        }
        fun bind(i: StreamItem) {
            avatar.set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl, i.url)
            name.text = TFmt.channel(i); name.maxWidth = c.dp(170)
            val v = i.views ?: 0
            rest.text = listOf(if (v > 0) TFmt.count(v) else i.uploaderName?.substringAfter(" · ", "")?.substringBefore(" de vis")?.substringBefore(" vis").orEmpty(),
                if (!withLength) (if (i.isLive) "AO VIVO" else "") else if ((i.duration ?: 0) > 0) TFmt.time(i.duration!!) else if (i.isLive) "AO VIVO" else "").filter { it.isNotEmpty() }.joinToString("") { "•   $it   " }.trim()
        }
    }

    // ---------------- details ----------------
    private val watchTitle = c.tText("", 24f, 900, lines = 3, lineHeight = 1.15f, tracking = -0.4f)
    private val watchMeta = Meta(false) // the total time is right below it; next to the buttons it got cut
    private val watchHead = c.col {
        put(watchTitle, MATCH, l = 20, t = 18, r = 20)
        put(c.row {
            put(watchMeta.view, weight = 1f)
            put(c.roundIcon("tv", "Continuar na TV") { host.sendToTv() }, 48, 48, l = 8)
            put(c.roundIcon("sliders", "Ajustes do vídeo") { host.openSettings() }, 48, 48, l = 8)
        }, MATCH, l = 20, t = 8, r = 20)
        visibility = View.GONE
    }
    private val seek = TSeek(c) { host.seekTo(it) }.apply { contentDescription = "Progresso do vídeo" }
    private val time = c.tText("0:00", 13f, 600, T.MUT, 1)
    private val watchIcon = c.tIcon("play", 19f, BLACK)
    private val watchLabel = c.tText("Assistir", 16.5f, 800, BLACK, 1)
    private val dl = c.tIcon("download"); private val save = c.tIcon("plus"); private val like = c.tIcon("like")
    private val actions = c.row {
        padDp(20, 16, 20, 4)
        put(c.row {
            gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat())
            put(watchIcon, 19, 19, r = 9); put(watchLabel)
            tap { host.play() }
        }, h = 56, weight = 1f)
        put(dl, 52, 52, l = 8); put(save, 52, 52, l = 8); put(like, 52, 52, l = 8)
    }
    private val sub = c.tText("Inscrever-se", 13.5f, 800, lines = 1).apply { gravity = Gravity.CENTER; padDp(20, 0, 20, 0) }
    private val dislikeIcon = c.tIcon("like", 20f); private val dislikeText = c.tText("Não gostei", 13.5f, 700, lines = 1)
    private val dislike = c.row { padDp(17, 0, 17, 0); put(dislikeIcon, 20, 20, r = 8); put(dislikeText) }
    private val likeCount = c.tText("", 13.5f, 700, T.MUT, 1)
    private val likePill = c.row { padDp(6, 0, 6, 0); put(c.tIcon("heart", 17f, T.MUT, 2f), 17, 17, r = 7); put(likeCount) }
    private val subRow = TFlow(c, 10).apply {
        padDp(20, 14, 20, 0)
        addView(sub, ViewGroup.LayoutParams(WRAP, dp(48)))
        addView(dislike, ViewGroup.LayoutParams(WRAP, dp(48)))
        addView(c.row {
            padDp(17, 0, 17, 0); background = shape(T.PANEL2, dp(99).toFloat())
            put(c.tIcon("share", 20f), 20, 20, r = 8); put(c.tText("Compartilhar", 13.5f, 700, lines = 1)); tap { host.share() }
        }, ViewGroup.LayoutParams(WRAP, dp(48)))
        addView(likePill, ViewGroup.LayoutParams(WRAP, dp(48)))
    }
    private val desc = c.tText("", 15f, 500, T.SOFT, 3, 1.55f)
    private val descMore = c.tText("", 13.5f, 700, T.MUT, 2)
    private val descBox = c.col { put(desc, MATCH); put(descMore, MATCH, t = 8); isClickable = true; setOnClickListener { toggleDesc() } }
    private val transNote = c.tText("", 12.5f, 700, T.MUT2, 5, 1.4f).apply { visibility = View.GONE; tap { swap() } }
    private val auto = TToggle(c)
    private val nextChips = TChips(c) { i -> filter = i; renderNext() }.apply { topPadding(8) }
    private val nextList = c.col { padDp(0, 10, 0, 0) }
    private val commentsTitle = c.tText("", 13.5f, 700, T.MUT, 1)
    private val commentList = c.col()
    private val commentsMore = c.tText("Mostrar mais comentários", 14f, 700).apply {
        gravity = Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat()); visibility = View.GONE; tap { moreComments() }
    }

    val details: LinearLayout = c.col {
        put(watchHead, MATCH)
        put(seek, MATCH, 48)
        put(time, MATCH, l = 20, t = -4, r = 20)
        put(actions, MATCH)
        put(subRow, MATCH)
        put(transNote, MATCH, l = 20, t = 16, r = 20)
        put(descBox, MATCH, l = 20, t = 14, r = 20)
        put(c.row {
            padDp(20, 30, 20, 2)
            put(c.tText("A seguir", 26f, 900, lines = 1, tracking = -0.4f), weight = 1f)
            put(c.row {
                put(c.tText("Automática", 13.5f, 700, T.MUT, 1), r = 10); put(auto)
                contentDescription = "Reprodução automática"
                tap {
                    PlayerHelper.autoPlayEnabled = !PlayerHelper.autoPlayEnabled
                    auto.on = PlayerHelper.autoPlayEnabled
                    c.tToast(if (auto.on) "Reprodução automática ligada" else "Reprodução automática desligada")
                }
            }, WRAP, 48)
        }, MATCH)
        put(nextChips, MATCH)
        put(nextList, MATCH)
        put(c.row {
            gravity = Gravity.BOTTOM
            put(c.tText("Comentários", 21f, 900, lines = 1)); put(commentsTitle, l = 8, b = 2)
        }, MATCH, l = 20, t = 24, r = 20, b = 4)
        put(commentList, MATCH, l = 20, r = 20)
        put(commentsMore, MATCH, 48, l = 20, t = 14, r = 20)
    }
    val coverPage: LinearLayout = c.col { addView(cover, LinearLayout.LayoutParams(MATCH, coverHeight)) }

    init {
        listOf(coverTitle, watchTitle).forEach { t -> t.setOnClickListener { swap() } }
        nextChips.set(listOf("Tudo", "Do mesmo canal", "Relacionados"), listOf("all", "person", "layers"), 0)
        save.tap { item?.let { TState.toggleSaved(c, it) } }
        like.tap { item?.let { TState.toggleLiked(c, it) } }
        dislike.tap { item?.let { TState.toggleDisliked(c, it) } }
        dl.tap { item?.let { TState.toggleDownload(c, it) } }
        dl.setOnLongClickListener { host.downloadOptions(); true }
        sub.tap {
            val s = item ?: return@tap
            val ch = s.uploaderUrl ?: return@tap
            TState.toggleSubscribed(c, ch, TFmt.channel(s), s.uploaderAvatar, s.uploaderVerified == true)
        }
        auto.set(PlayerHelper.autoPlayEnabled, false)
    }

    fun setInsets(top: Int, bottom: Int) {
        coverTop.setPadding(c.dp(16), top + c.dp(16), c.dp(16), 0)
        (coverCtr.layoutParams as FrameLayout.LayoutParams).topMargin = (coverHeight * .34f).toInt()
        coverCtr.requestLayout()
        details.setPadding(0, 0, 0, bottom + c.dp(124))
    }

    /** where the details are now */
    fun showCover(on: Boolean, coverHost: FrameLayout, watchHost: FrameLayout) {
        (details.parent as? ViewGroup)?.removeView(details)
        watchHead.visibility = if (on) View.GONE else View.VISIBLE
        if (on) {
            coverPage.addView(details, LinearLayout.LayoutParams(MATCH, WRAP))
            if (coverPage.parent !== coverHost) { (coverPage.parent as? ViewGroup)?.removeView(coverPage); coverHost.addView(coverPage, FrameLayout.LayoutParams(MATCH, WRAP)) }
        } else watchHost.addView(details, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    /** what is known before the page loads (it came with the card) */
    fun preview(id: String, i: StreamItem?) {
        val known = i?.takeIf { it.url?.toID() == id } ?: StreamItem(url = id, title = "", thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg", duration = 1)
        transJob?.cancel(); tr = null; original = false; ask = null; transNote.visibility = View.GONE; VidTrans.use(null)
        VidTrans.of(id)?.let { if (com.github.libretube.music.V.transVideo) { tr = it; VidTrans.use(id) } }
        streams = null; related = emptyList(); sameChannel = null; filter = 0; descOpen = false
        nextChips.select(0)
        nextList.removeAllViews(); commentList.removeAllViews(); commentsTitle.text = ""; commentsMore.visibility = View.GONE
        desc.text = ""; descMore.text = ""; likePill.visibility = View.GONE
        bindItem(known)
        progress(0, (known.duration ?: 0).takeIf { it > 1 } ?: 0, false, false)
    }

    private fun bindItem(i: StreamItem) {
        item = i
        ImageHelper.loadImage(i.thumbnail, coverImg)
        drawTitle()
        coverMeta.bind(i); watchMeta.bind(i)
        // a live stream has no end to go to and can't be kept
        dl.visibility = if (i.isLive) View.GONE else View.VISIBLE; seek.visibility = dl.visibility
        sync()
    }

    // ---------------- in Portuguese ----------------
    private var tr: VidTrans.R? = null; private var original = false; private var transJob: Job? = null; private var ask: (() -> Unit)? = null
    private fun drawTitle() {
        val t = tr?.title?.takeIf { !original } ?: item?.title.orEmpty()
        coverTitle.text = t; watchTitle.text = t
        coverTitle.sizePx(when { t.length <= 30 -> 38f; t.length <= 55 -> 31f; else -> 25f })
        val r = tr ?: return
        transNote.visibility = View.VISIBLE
        transNote.text = "Do ${com.github.libretube.music.VTrans.name(r.from)}, em tradução automática feita no celular. Pode ter erros.\n" + if (original) "Toca no título pra ver em português" else "Toca no título pra ver o original"
    }
    /** a touch on the title: original or Portuguese */
    private fun swap() { ask?.let { it(); return }; if (tr == null) return; original = !original; drawTitle(); renderDesc() }
    private fun translate(id: String, s: Streams) {
        if (!com.github.libretube.music.V.transVideo || VidTrans.of(id)?.src == VidTrans.source(item?.title.orEmpty(), s.description, s.chapters)) return
        transJob?.cancel(); transJob = scope.launch {
            val title = item?.title.orEmpty()
            val plan = runCatching { VidTrans.plan(title, s.description) }.getOrNull() ?: return@launch
            val need = plan.languages; if (need.isEmpty() || item?.url?.toID() != id) return@launch
            suspend fun run() {
                val r = runCatching { VidTrans.make(id, title, s.description, s.chapters, plan) }.getOrNull()
                if (item?.url?.toID() != id) return
                if (r == null) { if (tr == null) transNote.visibility = View.GONE; return }
                tr = r; VidTrans.use(id); drawTitle(); renderDesc()
            }
            val ready = need.all { runCatching { com.github.libretube.music.VTrans.has(it) }.getOrDefault(false) }
            if (!ready && com.github.libretube.helpers.NetworkHelper.isNetworkMetered(c) && !TDemo.on) {
                transNote.visibility = View.VISIBLE; transNote.text = "Pra ver em português falta baixar o idioma (uns 30 MB, uma vez só). Toca aqui pra baixar"
                ask = { ask = null; transNote.text = "Baixando o idioma…"; transJob = scope.launch { run() } }
                return@launch
            }
            run()
        }
    }

    fun failed() { if (related.isEmpty()) { nextList.removeAllViews(); nextList.put(c.tText("Aparece quando o vídeo abrir.", 13f, 500, T.MUT2), MATCH, l = 20, t = 8, b = 8) }; commentsJob?.cancel(); progress(0, 0, false, false) }

    fun setStreams(videoId: String, s: Streams, relatedStreams: List<StreamItem>) {
        streams = s
        val before = item
        val fresh = s.toStreamItem(videoId)
        // keep the card's cover on screen (same picture, already loaded) unless there was none
        bindItem(fresh.copy(
            thumbnail = before?.takeIf { it.url?.toID() == videoId }?.thumbnail ?: fresh.thumbnail,
            uploaderName = fresh.uploaderName?.ifEmpty { null } ?: before?.uploaderName
        ))
        TAvatars.learn(s.uploaderUrl, s.uploaderAvatar, s.uploader)
        TSubs.learn(s.uploaderUrl?.toID(), s.uploaderSubscriberCount)
        likePill.visibility = if (s.likes > 0) View.VISIBLE else View.GONE
        likeCount.text = TFmt.count(s.likes)
        related = relatedStreams.filter { !it.title.isNullOrBlank() }
        dl.visibility = if (s.isLive) View.GONE else View.VISIBLE
        seek.visibility = if (s.isLive) View.GONE else View.VISIBLE
        renderDesc(); renderNext(); loadComments(videoId); translate(videoId, s)
    }

    fun sync() {
        val id = item?.url?.toID() ?: return
        val down = id in TState.downloaded; val busy = id in TState.downloading
        fun round(v: ImageView, on: Boolean, red: Boolean) { v.background = if (on) oval(T.ON) else oval(0, v.dp(1.5f), if (red) T.RED else T.MUT2) }
        round(dl, down, true)
        dl.setTIcon(if (down) "checkBig" else "download", 24f, if (down) BLACK else T.ACC)
        dl.alpha = if (busy) 0.45f else 1f
        dl.contentDescription = if (down) "Remover download" else if (busy) "Baixando" else "Baixar"
        val saved = id in TState.saved
        round(save, saved, false)
        save.setTIcon(if (saved) "checkBig" else "plus", 24f, if (saved) BLACK else T.TXT)
        save.contentDescription = if (saved) "Remover dos salvos" else "Salvar pra depois"
        val liked = id in TState.liked
        round(like, liked, false)
        like.setTIcon("like", 24f, if (liked) BLACK else T.TXT, filled = liked)
        like.contentDescription = if (liked) "Curtido" else "Curtir"
        val dis = id in TState.disliked
        dislike.background = shape(if (dis) T.ON else T.PANEL2, c.dp(99).toFloat())
        dislikeText.setTextColor(if (dis) BLACK else T.TXT)
        dislikeIcon.setImageDrawable(TIconDrawable(c, "like", 20f, if (dis) BLACK else T.TXT).apply { flip = true })
        val on = TState.isSubscribed(item?.uploaderUrl)
        sub.text = if (on) "Inscrito" else "Inscrever-se"
        sub.background = shape(if (on) T.PANEL2 else T.RED, c.dp(99).toFloat()); sub.setTextColor(if (on) T.TXT else T.W)
        sub.visibility = if (item?.uploaderUrl == null) View.GONE else View.VISIBLE
        auto.on = PlayerHelper.autoPlayEnabled
    }

    fun progress(posSec: Long, totalSec: Long, playing: Boolean, buffering: Boolean) {
        seek.fraction = if (totalSec > 0) posSec.toFloat() / totalSec else 0f
        time.text = if (streams?.isLive == true || streams == null && item?.isLive == true) "AO VIVO" else TFmt.time(posSec) + " / " + if (totalSec > 0) TFmt.time(totalSec) else "–:––"
        val label = if (playing) "Pausar" else "Assistir"
        if (watchLabel.text != label) {
            watchLabel.text = label
            watchIcon.setTIcon(if (playing) "pause" else "play", 19f, BLACK)
            coverPlay.setTIcon(if (playing) "pause" else "play", 32f)
        }
        coverPlay.alpha = if (buffering && playing) 0.6f else 1f
    }

    // ---------------- description ----------------
    private fun meta() = listOf(streams?.views?.takeIf { it > 0 }?.let { TFmt.views(it) } ?: "", item?.uploaded?.takeIf { it > 0 }?.let { TFmt.ago(it) } ?: "").filter { it.isNotEmpty() }

    private fun renderDesc() {
        val s = streams ?: return
        // collapsed: no empty lines, so that the three lines really say something
        val text = tr?.desc?.takeIf { !original } ?: s.description
        val raw = if (descOpen) text else text.replace(Regex("\\n\\s*\\n+"), "\n").replace(Regex("(?:<br\\s*/?>\\s*){2,}"), "<br>")
        desc.text = when {
            raw.isBlank() -> "Sem descrição."
            raw.contains("<br") || raw.contains("<a ") -> raw.parseAsHtml(tagHandler = HtmlParser(LinkHandler { host.openLink(it) }))
            else -> linkify(raw)
        }
        desc.maxLines = if (descOpen) Int.MAX_VALUE else 3
        desc.movementMethod = if (descOpen) LinkMovementMethodCompat.getInstance() else null
        desc.isClickable = false
        val subs = s.uploaderSubscriberCount
        descMore.text = if (descOpen) listOf("Mostrar menos", if (subs > 0) TFmt.count(subs) + " inscritos" else "").filter { it.isNotEmpty() }.joinToString(" · ")
        else (listOf("…mais") + meta()).joinToString(" · ")
    }

    private fun toggleDesc() { descOpen = !descOpen; renderDesc() }

    /** links and "12:34" times become tappable */
    private fun linkify(t: String): CharSequence {
        val out = SpannableStringBuilder(t)
        fun span(from: Int, to: Int, act: () -> Unit) = out.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) = act()
            override fun updateDrawState(ds: TextPaint) { ds.color = T.ACC; ds.isUnderlineText = false }
        }, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        Regex("https?://[^\\s<>\"]+").findAll(t).forEach { m -> span(m.range.first, m.range.last + 1) { host.openLink(m.value.trimEnd('.', ',', ')')) } }
        Regex("(?<![\\d:/])(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})(?![\\d:])").findAll(t).forEach { m ->
            val (h, mi, s) = m.destructured
            span(m.range.first, m.range.last + 1) { host.seekToSec((h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + s.toLong()) }
        }
        return out
    }

    // ---------------- A seguir ----------------
    /** the user's queue first, then the playlist/channel being played, then the related ones */
    fun queueAfter(id: String?): List<StreamItem> {
        val cur = item?.url?.toID()
        val all = PlayingQueue.getStreams()
        val i = all.indexOfFirst { it.url?.toID() == cur }
        val following = if (i >= 0) all.drop(i + 1) else emptyList()
        return (TQueue.items() + TSeq.after(cur) + following + related).filter { it.url?.toID() != id && it.url?.toID() != cur }.distinctBy { it.url?.toID() }
    }

    private fun isSameChannel(i: StreamItem): Boolean {
        val cur = item ?: return false
        val a = i.uploaderUrl?.toID(); val b = cur.uploaderUrl?.toID()
        return if (a != null && b != null) a == b else TFmt.channel(i).equals(TFmt.channel(cur), true)
    }

    fun renderNext() {
        nextList.removeAllViews()
        val q = queueAfter(null)
        val l = when (filter) {
            1 -> (q.filter { isSameChannel(it) } + sameChannel.orEmpty()).filter { it.url?.toID() != item?.url?.toID() }.distinctBy { it.url?.toID() }
            2 -> related.filter { !isSameChannel(it) }
            else -> q
        }.take(6)
        l.forEach { i -> nextList.addView(TNextItem(c).apply { bind(i) { host.openNext(it) } }, LinearLayout.LayoutParams(MATCH, WRAP)) }
        if (l.isEmpty()) nextList.put(c.tText(if (streams == null) "Carregando…" else "Nada aqui — volta pra Tudo.", 13f, 500, T.MUT2), MATCH, l = 20, t = 8, b = 8)
        // the channel's own videos are asked only when this filter is used
        if (filter == 1 && sameChannel == null) {
            val ch = item?.uploaderUrl?.toID() ?: return
            sameChannel = emptyList()
            job?.cancel()
            job = scope.launch {
                sameChannel = withContext(Dispatchers.IO) {
                    runCatching { MediaServiceRepository.instance.getChannel(ChannelIdentifier.Id(ch)).relatedStreams.filter { !it.isShort }.take(8) }.getOrDefault(emptyList())
                }
                if (filter == 1) renderNext()
            }
        }
    }

    // ---------------- comments (read only) ----------------
    private fun loadComments(id: String) {
        commentsJob?.cancel()
        commentList.removeAllViews()
        commentsTitle.text = ""
        note("Carregando…")
        commentsJob = scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { if (TDemo.on) TDemo.comments() else MediaServiceRepository.instance.getComments(id) } }
            val p = r.getOrNull()
            commentList.removeAllViews()
            when {
                p == null -> note("Não deu pra carregar os comentários agora.")
                p.disabled -> note("Os comentários estão desativados neste vídeo.")
                p.comments.isEmpty() -> note("Nenhum comentário ainda.")
                else -> {
                    if (p.commentCount > 0) commentsTitle.text = TFmt.count(p.commentCount)
                    add(p.comments.take(6)); rest = p.comments.drop(6); nextComments = p.nextpage
                }
            }
            commentsMore.visibility = if (p != null && (rest.isNotEmpty() || nextComments != null)) View.VISIBLE else View.GONE
        }
    }

    private var rest: List<Comment> = emptyList()
    private fun note(t: String) { rest = emptyList(); nextComments = null; commentList.put(c.tText(t, 14.5f, 500, T.MUT), MATCH, t = 12, b = 12) }

    private fun moreComments() {
        if (rest.isNotEmpty()) { add(rest); rest = emptyList(); commentsMore.visibility = if (nextComments != null) View.VISIBLE else View.GONE; return }
        val page = nextComments ?: return
        val id = item?.url?.toID() ?: return
        nextComments = null
        commentsJob = scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { MediaServiceRepository.instance.getCommentsNextPage(id, page) }.getOrNull() }
            p?.let { add(it.comments); nextComments = it.nextpage }
            commentsMore.visibility = if (nextComments != null) View.VISIBLE else View.GONE
        }
    }

    private fun add(l: List<Comment>) = l.forEach { k ->
        commentList.put(c.row {
            gravity = Gravity.TOP; padDp(0, 14, 0, 14)
            put(TAvatar(c, 15f).apply { set(k.thumbnail, k.author.removePrefix("@")) }, 38, 38, r = 12)
            put(c.col {
                put(c.tText(SpannableStringBuilder(k.author).append(" · " + k.commentedTime, android.text.style.ForegroundColorSpan(T.MUT), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE), 13.5f, 700, lines = 1), MATCH)
                val text = c.tText(k.commentText.orEmpty().parseAsHtml().trim(), 14.5f, 500, lines = 6, lineHeight = 1.5f)
                text.setOnClickListener { text.maxLines = if (text.maxLines == 6) Int.MAX_VALUE else 6 }
                put(text, MATCH, t = 4, b = 6)
                put(c.row {
                    put(c.tIcon("heart", 14f, T.MUT, 2f), 14, 14, r = 4)
                    val n = k.replyCount
                    put(c.tText(TFmt.count(k.likeCount.coerceAtLeast(0)) + if (n > 0) " · $n " + (if (n == 1L) "resposta" else "respostas") else "", 13f, 600, T.MUT, 1))
                    if (n > 0) { isClickable = true; setOnClickListener { host.openReplies() } }
                }, MATCH)
            }, weight = 1f)
        }, MATCH)
        commentList.put(View(c).apply { setBackgroundColor(T.LINE) }, MATCH, 1)
    }

    val current: StreamItem? get() = item

    private companion object { val BLACK get() = T.ONT }
}

/** row that wraps to the next line, like the prototype's flex-wrap */
class TFlow(c: Context, private val gapDp: Int) : ViewGroup(c) {
    override fun onMeasure(w: Int, h: Int) {
        val max = MeasureSpec.getSize(w) - paddingLeft - paddingRight
        val g = dp(gapDp)
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); if (v.visibility == GONE) continue
            measureChild(v, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), h)
            if (x > 0 && x + v.measuredWidth > max) { y += line + g; x = 0; line = 0 }
            x += v.measuredWidth + g; line = maxOf(line, v.measuredHeight)
        }
        setMeasuredDimension(MeasureSpec.getSize(w), y + line + paddingTop + paddingBottom)
    }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val max = r - l - paddingLeft - paddingRight
        val g = dp(gapDp)
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); if (v.visibility == GONE) continue
            if (x > 0 && x + v.measuredWidth > max) { y += line + g; x = 0; line = 0 }
            v.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + v.measuredWidth, paddingTop + y + v.measuredHeight)
            x += v.measuredWidth + g; line = maxOf(line, v.measuredHeight)
        }
    }
}
