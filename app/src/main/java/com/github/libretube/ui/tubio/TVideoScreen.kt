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
 * VIBE: the video page (approved prototype "Luz do vídeo"). The video is a card and its colors are the light of the page; below
 * it the title, the channel, one capsule (heart, "···" and the big "Assistir"), the description and one comment side by side,
 * and "A seguir" with the next video big and the others in two columns.
 * Everything else opens over the page. [cover] is the picture of a video that still waits for "Assistir", in the player's place.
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
        fun quality(); fun speed(); fun captions()
        fun qualityName(): String; fun speedName(): String; fun captionsName(): String
        fun car()
        fun fullscreen()
    }

    private var item: StreamItem? = null
    private var streams: Streams? = null
    private var related: List<StreamItem> = emptyList()
    private var sameChannel: List<StreamItem>? = null
    private var filter = 0
    private var job: Job? = null

    val light = TLight(c, scope)

    // ---------------- cover ----------------
    private fun glass(icon: String, size: Float, label: String, act: () -> Unit) = c.dIcon(icon, size, stroke = 2f).apply { background = oval(0x73000000); contentDescription = label; tap { act() } }
    private fun mid(icon: String, size: Float, label: String, text: String? = null, act: () -> Unit) =
        c.dIcon(icon, size, stroke = 1.9f, text = text).apply { background = oval(0x85121212.toInt(), dp(1), 0x24FFFFFF); contentDescription = label; tap { act() } }
    private val coverImg = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val coverPlay = mid("play", 38f, "Assistir") { host.play() }.apply { background = oval(T.RED) }
    private val coverTime = c.dText("0:00", 12.5f, 700, lines = 1)
    private val seek = TSeek(c) { host.seekTo(it) }.apply { contentDescription = "Progresso do vídeo" }
    private val cover = object : FrameLayout(c) {
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec((MeasureSpec.getSize(w) * 9f / 16f).toInt(), MeasureSpec.EXACTLY))
    }.apply {
        setBackgroundColor(T.K); isClickable = true; round(26f)
        put(coverImg, MATCH, MATCH)
        put(View(c).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x80000000.toInt(), 0, 0, 0x99000000.toInt())) }, MATCH, MATCH)
        put(c.row {
            put(glass("back", 22f, "Voltar") { host.back() }, 40, 40)
            put(View(c), 1, 1, weight = 1f)
            put(glass("tv", 21f, "Mandar pra TV") { host.sendToTv() }, 40, 40, r = 8)
            put(glass("sliders", 21f, "Mais opções do vídeo") { openMore() }, 40, 40)
        }, MATCH, l = 14, t = 12, r = 14)
        val gap = 26
        put(c.row {
            put(mid("back10", 32f, "Voltar 10 segundos", "10") { host.seekBy(-10) }, 56, 56)
            put(coverPlay, 88, 88, l = gap, r = gap)
            put(mid("fwd10", 32f, "Avançar 10 segundos", "10") { host.seekBy(10) }, 56, 56)
        }, g = Gravity.CENTER)
        put(seek, MATCH, 48, Gravity.BOTTOM, -2, 0, -2, -12)
        put(c.row {
            put(coverTime, weight = 1f)
            put(c.dIcon("expand", 20f, stroke = 2.1f).apply { contentDescription = "Tela cheia"; tap { host.fullscreen() } }, 40, 40)
        }, MATCH, 40, Gravity.BOTTOM, 18, 0, 8, 16)
    }

    // ---------------- details ----------------
    private val title = c.tText("", 19f, 900, lines = 2, lineHeight = 1.25f, tracking = -0.2f)
    private val titleOrig = c.tText("", 12.5f, 600, T.MUT, lineHeight = 1.4f).apply { visibility = View.GONE }
    private val meta = c.tText("", 12.5f, 600, T.SOFT, 1).apply { gravity = Gravity.CENTER_VERTICAL }
    private val seal = TSeal(c).apply { visibility = View.GONE; tap { swap() } }
    private val avatar = TAvatar(c, 17f)
    private val name = c.tText("", 16f, 900, lines = 1)
    private val subs = c.tText("", 12f, 600, T.SOFT, 1)
    private val sub = c.tText("Inscrever-se", 13.5f, 800, lines = 1).apply { gravity = Gravity.CENTER; padDp(16, 0, 16, 0) }
    private val narrow = c.resources.configuration.screenWidthDp <= 380
    private val heartIcon = c.tIcon("vheart", 22f, stroke = 2f); private val heartText = c.tText("Curtir", 13.5f, 800, lines = 1)
    private val heart = c.row { gravity = Gravity.CENTER; if (narrow) padDp(10, 0, 10, 0) else padDp(14, 0, 14, 0); put(heartIcon, 22, 22, r = 7); put(heartText) }
    private val watchIcon = c.tIcon("play", 21f, T.ONT)
    private val watchLabel = c.tText("Assistir", if (narrow) 16.5f else 18.5f, 900, T.ONT, 1)
    private val watch = c.row { gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat()); put(watchIcon, 21, 21, r = 9); put(watchLabel); contentDescription = "Assistir"; tap { host.play() } }
    private val descLine = c.tText("", 13f, 600, T.SOFT, 4, 1.38f)
    private val firstFace = TAvatar(c, 11f); private val firstName = c.tText("", 12f, 800, lines = 1); private val firstLine = c.tText("", 13f, 600, T.SOFT, 3, 1.38f); private val firstCount = c.tText("Comentários", 14.5f, 900, lines = 1)
    private fun chev() = c.tIcon("chev", 18f, T.MUT2, 2.2f)
    private val auto = TToggle(c)
    private val nextChips = TChips(c, small = true) { i -> filter = i; renderNext() }.apply { topPadding(9) }
    private val nextList = c.col { padDp(0, 10, 0, 0) }

    private val comments: TComments = TComments(c, scope, { host.openReplies() }) { drawComment() }
    private fun tile(block: LinearLayout.() -> Unit) = c.col { background = shape(T.VEIL, dp(22).toFloat()); padDp(14, 13, 12, 13); block() }
    private val details: LinearLayout = c.col {
        put(c.col { put(title, MATCH); put(titleOrig, MATCH, t = 5); isClickable = true; setOnClickListener { swap() } }, MATCH, l = 18, t = 18, r = 18)
        put(TFlow(c, 6).apply { addView(meta, ViewGroup.LayoutParams(WRAP, dp(28))); addView(seal, ViewGroup.LayoutParams(WRAP, dp(28))) }, MATCH, l = 18, t = 6, r = 18)
        put(c.row {
            put(FrameLayout(c).apply { background = oval(0, dp(2), T.RED); put(avatar, 44, 44, Gravity.CENTER); contentDescription = "Abrir o canal"; tap { host.openChannel() } }, 52, 52, r = 11)
            put(c.col { gravity = Gravity.CENTER_VERTICAL; put(name, MATCH); put(subs, MATCH, t = 2); isClickable = true; setOnClickListener { host.openChannel() } }, h = 52, weight = 1f)
            put(sub, WRAP, 40, l = 9)
        }, MATCH, l = 18, t = 10, r = 18)
        put(c.row {
            background = shape(T.VEIL, dp(99).toFloat()); padDp(6, 6, 6, 6)
            put(heart, WRAP, 58)
            put(c.tIcon("dotsH", 24f).apply { contentDescription = "Mais opções: baixar, compartilhar e outras ações"; tap { openMore() } }, 48, 58)
            put(watch, h = 60, weight = 1f, l = 4)
        }, MATCH, l = 18, t = 16, r = 18)
        put(c.row {
            put(tile {
                put(c.row { put(c.tText("Descrição", 14.5f, 900, lines = 1), weight = 1f); put(chev(), 18, 18) }, MATCH, 26)
                put(descLine, MATCH, t = 8); contentDescription = "Abrir a descrição"; tap { openDesc() }
            }, h = 138, weight = 1f, r = 5)
            put(tile {
                put(c.row { put(firstFace, 26, 26, r = 8); put(firstCount, weight = 1f); put(chev(), 18, 18) }, MATCH, 26)
                put(firstName, MATCH, t = 8); put(firstLine, MATCH, t = 1); contentDescription = "Abrir os comentários"; tap { comments.open() }
            }, h = 138, weight = 1f, l = 5)
        }, MATCH, l = 18, t = 12, r = 18)
        put(c.row {
            put(c.tText("A seguir", 23f, 900, lines = 1, tracking = -0.3f), weight = 1f)
            put(c.row {
                put(c.tText("Automática", 12.5f, 700, T.MUT, 1), r = 10); put(auto)
                contentDescription = "Reprodução automática"
                tap {
                    PlayerHelper.autoPlayEnabled = !PlayerHelper.autoPlayEnabled
                    auto.on = PlayerHelper.autoPlayEnabled
                    c.tToast(if (auto.on) "Automática ligada: toca o próximo sozinho" else "Automática desligada")
                }
            }, WRAP, 40)
        }, MATCH, l = 18, t = 24, r = 18)
        put(nextChips, MATCH)
        put(nextList, MATCH)
    }

    init {
        nextChips.set(listOf("Tudo", "Do mesmo canal", "Relacionados"), emptyList(), 0)
        heart.tap { item?.let { TState.toggleLiked(c, it) } }
        sub.tap {
            val s = item ?: return@tap
            val ch = s.uploaderUrl ?: return@tap
            TState.toggleSubscribed(c, ch, TFmt.channel(s), s.uploaderAvatar, s.uploaderVerified == true)
        }
        auto.set(PlayerHelper.autoPlayEnabled, false)
    }

    fun attach(coverHost: FrameLayout, watchHost: FrameLayout) {
        coverHost.addView(cover, FrameLayout.LayoutParams(MATCH, WRAP)); watchHost.addView(details, FrameLayout.LayoutParams(MATCH, WRAP))
    }
    /** room for the floating bar at the end of the page */
    fun setInsets(bottom: Int) = details.setPadding(0, 0, 0, bottom + c.dp(124))

    /** what is known before the page loads (it came with the card) */
    fun preview(id: String, i: StreamItem?) {
        val known = i?.takeIf { it.url?.toID() == id } ?: StreamItem(url = id, title = "", thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg", duration = 1)
        closeSheets()
        transJob?.cancel(); tr = null; original = false; showOrig = false; ask = null; asking = null; VidTrans.use(null)
        VidTrans.of(id)?.let { if (com.github.libretube.music.V.transVideo) { tr = it; VidTrans.use(id) } }
        streams = null; related = emptyList(); sameChannel = null; filter = 0
        nextChips.select(0); nextList.removeAllViews()
        descLine.text = "Carregando…"; comments.clear("Carregando comentários…")
        bindItem(known)
        progress(0, (known.duration ?: 0).takeIf { it > 1 } ?: 0, false, false)
    }

    private fun bindItem(i: StreamItem) {
        item = i
        ImageHelper.loadImage(i.thumbnail, coverImg); light.show(i.thumbnail)
        avatar.set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl, i.url); name.text = TFmt.channel(i)
        val n = streams?.uploaderSubscriberCount?.takeIf { it > 0 } ?: i.uploaderUrl?.toID()?.let { TSubs.count(it) } ?: 0
        subs.text = if (n > 0) TFmt.count(n) + (if (n >= 1_000_000) " de inscritos" else " inscritos") else ""
        subs.visibility = if (n > 0) View.VISIBLE else View.GONE
        meta.text = TFmt.meta(i); meta.visibility = if (meta.text.isEmpty()) View.GONE else View.VISIBLE
        val likes = streams?.likes ?: 0
        heartText.text = if (likes > 0) TFmt.count(likes) else "Curtir"
        // a live stream has no end to go to
        seek.visibility = if (i.isLive) View.INVISIBLE else View.VISIBLE
        drawTitle(); sync()
    }

    // ---------------- in Portuguese ----------------
    private var tr: VidTrans.R? = null; private var transJob: Job? = null; private var ask: (() -> Unit)? = null; private var asking: String? = null
    /** the original below the title / instead of the description */
    private var showOrig = false; private var original = false
    private fun drawTitle() {
        val whole = item?.title.orEmpty(); val pt = tr?.title
        title.text = pt ?: whole
        title.maxLines = if (showOrig) 8 else 2
        titleOrig.text = "Original: $whole"; titleOrig.visibility = if (showOrig && pt != null) View.VISIBLE else View.GONE
        seal.text = asking ?: "Traduzido"; seal.visibility = if (asking != null || pt != null) View.VISIBLE else View.GONE
    }
    /** a touch on the title: the whole of it, with the original below */
    private fun swap() { ask?.let { it(); return }; showOrig = !showOrig; drawTitle() }
    private fun translate(id: String, s: Streams) {
        if (!com.github.libretube.music.V.transVideo || VidTrans.of(id)?.src == VidTrans.source(item?.title.orEmpty(), s.description, s.chapters)) return
        transJob?.cancel(); transJob = scope.launch {
            val title = item?.title.orEmpty()
            val plan = runCatching { VidTrans.plan(title, s.description) }.getOrNull() ?: return@launch
            val need = plan.languages; if (need.isEmpty() || item?.url?.toID() != id) return@launch
            suspend fun run() {
                val r = runCatching { VidTrans.make(id, title, s.description, s.chapters, plan) }.getOrNull()
                if (item?.url?.toID() != id) return
                if (asking != null) { asking = null; if (r == null) c.tToast("Não deu pra traduzir agora") }
                if (r != null) { tr = r; VidTrans.use(id) }
                drawTitle(); renderDesc()
            }
            val ready = need.all { runCatching { com.github.libretube.music.VTrans.has(it) }.getOrDefault(false) }
            if (!ready && com.github.libretube.helpers.NetworkHelper.isNetworkMetered(c) && !TDemo.on) {
                asking = "Traduzir · baixa uns 30 MB, uma vez só"
                ask = { ask = null; asking = "Baixando o idioma…"; drawTitle(); transJob = scope.launch { run() } }
                drawTitle(); return@launch
            }
            run()
        }
    }

    fun failed() {
        if (related.isEmpty()) { nextList.removeAllViews(); nextList.put(c.tText("Aparece quando o vídeo abrir.", 13f, 600, T.MUT2), MATCH, l = 18, t = 8, b = 8) }
        if (streams == null) { descLine.text = "Aparece quando o vídeo abrir"; comments.clear("Aparecem quando o vídeo abrir") }
        progress(0, 0, false, false)
    }

    fun setStreams(videoId: String, s: Streams, relatedStreams: List<StreamItem>) {
        val fresh = s.toStreamItem(videoId)
        // the next one of the queue comes without passing by a card: nothing of the last video may stay
        if (item?.url?.toID() != videoId) preview(videoId, fresh)
        streams = s
        val before = item
        // keep the card's cover on screen (same picture, already loaded) unless there was none
        bindItem(fresh.copy(thumbnail = before?.thumbnail ?: fresh.thumbnail, uploaderName = fresh.uploaderName?.ifEmpty { null } ?: before?.uploaderName))
        TAvatars.learn(s.uploaderUrl, s.uploaderAvatar, s.uploader)
        TSubs.learn(s.uploaderUrl?.toID(), s.uploaderSubscriberCount)
        related = relatedStreams.filter { !it.title.isNullOrBlank() }
        renderDesc(); renderNext(); comments.load(videoId, item?.title.orEmpty()); translate(videoId, s)
    }

    fun sync() {
        val id = item?.url?.toID() ?: return
        val liked = id in TState.liked
        heart.background = if (liked) shape(T.red(0x2E), c.dp(99).toFloat()) else null
        heartIcon.setTIcon(if (liked) "vheartFull" else "vheart", 22f, if (liked) T.RED else T.TXT, 2f)
        heartText.setTextColor(if (liked) T.ACC else T.TXT)
        heart.contentDescription = (if (liked) "Curtido" else "Curtir") + (streams?.likes?.takeIf { it > 0 }?.let { " · " + TFmt.count(it) + " curtidas" } ?: "")
        val on = TState.isSubscribed(item?.uploaderUrl)
        sub.text = if (on) "Inscrito ✓" else "Inscrever-se"
        sub.background = shape(if (on) T.VEIL else T.ON, c.dp(99).toFloat()); sub.setTextColor(if (on) T.TXT else T.ONT)
        sub.visibility = if (item?.uploaderUrl == null) View.GONE else View.VISIBLE
        auto.on = PlayerHelper.autoPlayEnabled
        drawMore()
    }

    fun progress(posSec: Long, totalSec: Long, playing: Boolean, buffering: Boolean) {
        seek.fraction = if (totalSec > 0) posSec.toFloat() / totalSec else 0f
        coverTime.text = if (streams?.isLive == true || streams == null && item?.isLive == true) "AO VIVO" else TFmt.time(posSec) + "  / " + if (totalSec > 0) TFmt.time(totalSec) else "–:––"
        val label = if (playing) "Pausar" else "Assistir"
        if (watchLabel.text != label) {
            watchLabel.text = label; watch.contentDescription = label
            watchIcon.setTIcon(if (playing) "pause" else "play", 20f, T.ONT)
        }
        watch.alpha = if (buffering && playing) 0.75f else 1f
    }

    // ---------------- sheets over the page ----------------
    private var moreSheet: TSheet? = null; private var descSheet: TSheet? = null; private var descText: TextView? = null; private var descSeal: TSeal? = null
    fun closeSheets() {
        moreSheet?.let { moreSheet = null; it.dismissNow() }
        descSheet?.let { descSheet = null; descText = null; descSeal = null; it.dismissNow() }
        comments.close()
    }

    /** "···": everything that left the page */
    fun openMore() {
        if (item == null || moreSheet != null) return
        moreSheet = TSheet(c).apply { title("Mais opções", 17f); setOnDismissListener { if (moreSheet === this) moreSheet = null } }
        drawMore(); moreSheet?.show()
    }
    private fun drawMore() {
        val s = moreSheet ?: return; val i = item ?: return; val id = i.url?.toID() ?: return
        s.body.removeAllViews()
        fun opt(icon: String, label: String, about: String, value: String = "", on: Boolean = false, flip: Boolean = false, hold: (() -> Unit)? = null, act: () -> Unit) {
            val color = if (on) T.ACC else T.TXT
            s.body.put(c.row {
                padDp(10, 6, 10, 6)
                put(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER; setImageDrawable(TIconDrawable(c, icon, 22f, color, 2f).apply { this.flip = flip }) }, 24, 24, r = 14)
                put(c.col { put(c.tText(label, 14.5f, 700, color, 1), MATCH); put(c.tText(about, 12f, 600, T.MUT, 1), MATCH, t = 1) }, weight = 1f)
                if (value.isNotEmpty()) put(c.tText(value, 13f, 800, if (on) T.ACC else T.MUT, 1), l = 12)
                contentDescription = "$label. $about" + if (value.isEmpty()) "" else ". $value"
                tap { act() }; hold?.let { h -> setOnLongClickListener { h(); true } }
            }, MATCH, 54, l = 10, r = 10)
        }
        fun away(act: () -> Unit): () -> Unit = { s.dismiss(); act() }
        val down = id in TState.downloaded; val busy = id in TState.downloading
        if (!i.isLive) opt("dlSimple", if (down) "Baixado" else "Baixar", if (down) "toca pra tirar do celular" else "pra assistir sem internet", if (down) "Baixado ✓" else if (busy) "Baixando…" else "", down, hold = away { host.downloadOptions() }) { TState.toggleDownload(c, i) }
        val queued = TQueue.has(id)
        opt("plus", "Adicionar à fila", "toca de novo depois do próximo", if (queued) "Na fila ✓" else "", queued) {
            if (queued) TQueue.remove(id) else TQueue.addNext(i)
            c.tToast(if (queued) "Removido da fila" else "Adicionado à fila"); drawMore()
        }
        val dis = id in TState.disliked
        opt("like", "Não gostei", "mostrar menos vídeos assim", if (dis) "Marcado ✓" else "", dis, flip = true) { TState.toggleDisliked(c, i) }
        opt("share", "Compartilhar", "mandar o link do vídeo", act = away { host.share() })
        val saved = id in TState.saved
        opt("bookmark", "Salvar", "guardar em Assistir mais tarde", if (saved) "Salvo ✓" else "", saved) { TState.toggleSaved(c, i) }
        opt("screen", "Qualidade", "resolução do vídeo", host.qualityName(), act = away { host.quality() })
        opt("speed", "Velocidade", "ritmo da reprodução", host.speedName(), act = away { host.speed() })
        opt("cc", "Legendas", "idioma da legenda", host.captionsName(), act = away { host.captions() })
        opt("car", "Modo carro", "botões grandes, só o som", act = away { host.car() })
        opt("sliders", "Mais ajustes", "só o áudio, janela flutuante, captura e outros", act = away { host.openSettings() })
    }

    // ---------------- description ----------------
    private fun words() = tr?.desc?.takeIf { !original } ?: streams?.description.orEmpty()
    private fun isHtml(t: String) = t.contains("<br") || t.contains("<a ")

    private fun renderDesc() {
        val s = streams ?: return
        val t = tr?.desc ?: s.description
        val flat = (if (isHtml(t)) t.take(1500).parseAsHtml().toString() else t.take(600)).replace(Regex("\\s+"), " ").trim()
        descLine.text = flat.ifEmpty { "Sem descrição" }
        val v = descText ?: return
        val raw = words()
        v.text = when {
            raw.isBlank() -> "Sem descrição."
            isHtml(raw) -> raw.parseAsHtml(tagHandler = HtmlParser(LinkHandler { host.openLink(it) }))
            else -> linkify(raw)
        }
        v.movementMethod = LinkMovementMethodCompat.getInstance()
        descSeal?.apply { visibility = if (tr?.desc == null) View.GONE else View.VISIBLE; text = if (original) "Original · ver tradução" else "Traduzido automaticamente · ver original" }
    }

    private fun openDesc() {
        if (streams == null || descSheet != null) return
        original = false
        descSeal = TSeal(c).apply { tap { original = !original; renderDesc() } }
        descText = c.tText("", 14f, 600, T.SOFT, 0, 1.6f)
        descSheet = TSheet(c).apply {
            title("Descrição", 17f)
            body.put(TFlow(c, 8).apply {
                addView(c.tText(TFmt.meta(item!!), 12.5f, 700, T.MUT).apply { gravity = Gravity.CENTER_VERTICAL }, ViewGroup.LayoutParams(WRAP, dp(28)))
                addView(descSeal, ViewGroup.LayoutParams(WRAP, dp(28)))
            }, MATCH, l = 20, r = 20, b = 12)
            body.put(descText!!, MATCH, l = 20, r = 20)
            setOnDismissListener { if (descSheet === this) { descSheet = null; descText = null; descSeal = null; original = false } }
        }
        renderDesc(); descSheet?.show()
    }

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
            span(m.range.first, m.range.last + 1) { descSheet?.dismiss(); host.seekToSec((h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + s.toLong()) }
        }
        return out
    }

    /** the one comment of the page */
    private fun drawComment() {
        val k = comments.first
        firstFace.visibility = if (k == null) View.GONE else View.VISIBLE; firstName.visibility = firstFace.visibility
        firstCount.text = if (comments.total > 0) TFmt.count(comments.total) else "Comentários"
        if (k == null) { firstLine.text = comments.note.orEmpty(); return }
        firstFace.set(k.thumbnail, k.author.removePrefix("@")); firstName.text = k.author
        firstLine.text = comments.textOf(k).replace(Regex("\\s+"), " ")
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

    private fun under(i: StreamItem) = if (!i.isLive && (i.views ?: 0) > 0) TFmt.channel(i) + " · " + TFmt.views(i.views!!) else TFmt.short(i)
    fun renderNext() {
        nextList.removeAllViews()
        val q = queueAfter(null)
        val l = when (filter) {
            1 -> (q.filter { isSameChannel(it) } + sameChannel.orEmpty()).filter { it.url?.toID() != item?.url?.toID() }.distinctBy { it.url?.toID() }
            2 -> related.filter { !isSameChannel(it) }
            else -> q
        }.take(7)
        fun card(i: StreamItem, big: Boolean) = TNextCard(c, big).apply { bind(i, under(i)) { host.openNext(it) } }
        l.firstOrNull()?.let { nextList.put(card(it, true), MATCH, l = 18, r = 18) }
        l.drop(1).chunked(2).forEach { two -> nextList.put(c.row {
            gravity = Gravity.TOP
            put(card(two[0], false), weight = 1f, r = 6)
            put(if (two.size > 1) card(two[1], false) else View(c), weight = 1f, l = 6)
        }, MATCH, l = 18, t = 20, r = 18) }
        if (l.isEmpty()) nextList.put(c.tText(if (streams == null) "Carregando…" else "Nada aqui — volta pra Tudo.", 13f, 500, T.MUT2), MATCH, l = 18, t = 8, b = 8)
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

    val current: StreamItem? get() = item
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
