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
import com.github.libretube.api.YtTitle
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
 *  - [cover]: the picture in the place of the player, waiting for "Assistir";
 *  - watching: the 16:9 player there. What is written below is the same.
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
        fun quality()
        fun speed()
        fun captions()
        /** the title that is being shown, for the small player and the full screen */
        fun titled(t: String)
    }

    private var item: StreamItem? = null
    private var streams: Streams? = null
    private var related: List<StreamItem> = emptyList()
    private var job: Job? = null
    private var commentsJob: Job? = null
    private var nextComments: String? = null

    // ---------------- cover ----------------
    private val coverImg = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val coverPlay = c.dIcon("play", 38f).apply { background = oval(T.RED); contentDescription = "Reproduzir ou pausar"; tap { host.play() } }
    private val coverTime = c.dText("", 12.5f, 800, lines = 1)
    private val coverLine = TMiniProgress(c)
    private var insetTop = 0
    private val cardHeight get() = (c.resources.displayMetrics.widthPixels - c.dp(20)) * 9 / 16
    val coverHeight: Int get() = insetTop + c.dp(8) + cardHeight
    private val cover = FrameLayout(c).apply {
        setBackgroundColor(0xFF111111.toInt()); round(26f)
        put(coverImg, MATCH, MATCH)
        put(View(c).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x80000000.toInt(), 0, 0, 0xA6000000.toInt())) }, MATCH, MATCH)
        put(c.row {
            put(glass("back", "Voltar") { host.back() }, 44, 44)
            put(View(c), 1, 1, weight = 1f)
            put(glass("tv", "Continuar na TV") { host.sendToTv() }, 44, 44, r = 8)
            put(glass("sliders", "Ajustes do vídeo") { host.openSettings() }, 44, 44)
        }, MATCH, WRAP, Gravity.TOP, 12, 11, 12, 0)
        put(c.row {
            gravity = Gravity.CENTER
            put(c.dIcon("back10", 28f, text = "10").apply { background = oval(0x8C121212.toInt()); contentDescription = "Voltar 10 segundos"; tap { host.seekBy(-10) } }, 54, 54)
            put(coverPlay, 88, 88, l = 26, r = 26)
            put(c.dIcon("fwd10", 28f, text = "10").apply { background = oval(0x8C121212.toInt()); contentDescription = "Avançar 10 segundos"; tap { host.seekBy(10) } }, 54, 54)
        }, MATCH, WRAP, Gravity.CENTER)
        put(c.col { put(coverTime); put(coverLine, MATCH, 4, t = 8) }, MATCH, WRAP, Gravity.BOTTOM, 16, 0, 16, 13)
    }

    private fun glass(icon: String, label: String, act: () -> Unit) =
        c.dIcon(icon, 21f).apply { background = oval(0x8C121212.toInt()); contentDescription = label; tap { act() } }

    // ---------------- details ----------------
    private val title = c.tText("", 20f, 900, lines = 4, lineHeight = 1.15f, tracking = -0.2f)
    private val meta = c.tText("", 12.5f, 600, T.MUT, 2)
    private val sealText = c.tText("Traduzido", 11f, 800, lines = 1); private val sealIcon = c.tIcon("globe", 12f, T.ACC, 2.2f)
    private val seal = c.row { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); padDp(10, 0, 10, 0); minimumHeight = dp(26); put(sealIcon, 12, 12, r = 5); put(sealText); visibility = View.GONE; tap { swap() } }
    private val avatar = TAvatar(c, 18f)
    private val name = c.tText("", 16f, 900, lines = 1)
    private val fans = c.tText("", 13f, 600, T.MUT, 1)
    private val sub = c.tText("Inscrever-se", 14f, 900, lines = 1).apply { gravity = Gravity.CENTER; padDp(18, 0, 18, 0) }
    private val likeIcon = c.tIcon("vheart", 22f); private val likeCount = c.tText("", 11.5f, 800, lines = 1)
    private val disIcon = c.tIcon("like", 21f).apply { rotation = 180f }; private val disCount = c.tText("", 11.5f, 800, lines = 1)
    private fun thumb(icon: View, count: View, label: String, act: () -> Unit) = c.col { gravity = Gravity.CENTER; minimumWidth = dp(52); padDp(5, 0, 5, 0); put(icon, 22, 22); put(count, t = 3); contentDescription = label; tap { act() } }
    private val disBox = thumb(disIcon, disCount, "Não gostei") { item?.let { TState.toggleDisliked(c, it) } }
    /** the number is an estimate: it says so, always beside it */
    private val estimate = c.row { padDp(8, 0, 8, 0); put(c.tIcon("words", 15f, T.MUT), 15, 15, r = 6); put(c.tText("Não gostei: estimativa da comunidade", 12.5f, 600, T.MUT, 1)); visibility = View.GONE
        contentDescription = "Não gostei: estimativa da comunidade. Saber mais"; tap { estimateSheet() } }
    private val watchIcon = c.tIcon("play", 22f, BLACK)
    private val watchLabel = c.tText("Assistir", 17f, 900, BLACK, 1)
    private val actions = c.row {
        background = shape(T.V1, dp(99).toFloat()); padDp(6, 6, 6, 6)
        put(thumb(likeIcon, likeCount, "Curtir") { item?.let { TState.toggleLiked(c, it) } }, WRAP, 56)
        put(disBox, WRAP, 56)
        put(c.tIcon("dotsH", 22f).apply { contentDescription = "Mais opções"; tap { more() } }, 42, 56)
        put(c.row { gravity = Gravity.CENTER; background = shape(T.ON, dp(99).toFloat()); put(watchIcon, 22, 22, r = 9); put(watchLabel); tap { host.play() } }, h = 56, weight = 1f, l = 4)
    }
    private val desc = c.tText("", 13f, 600, T.MUT, 4, 1.38f)
    private val talk = c.tText("", 13f, 600, T.MUT, 4, 1.38f); private val talker = TAvatar(c, 11f)
    private fun half(t: String, face: View?, text: View, act: () -> Unit) = c.col {
        background = shape(T.V1, dp(22).toFloat()); padDp(14, 14, 14, 14)
        put(c.row { if (face != null) put(face, 24, 24, r = 8); put(c.tText(t, 14.5f, 900, lines = 1), weight = 1f); put(c.tIcon("chev", 17f, T.MUT, 1.9f), 17, 17) }, MATCH, 24)
        put(text, MATCH, t = 7); contentDescription = "Abrir ${t.lowercase()}"; tap { act() }
    }
    private val auto = TToggle(c)
    private val nextBox = c.col()

    val details: LinearLayout = c.col {
        padDp(0, 0, 0, 0)
        put(title, MATCH, l = 18, t = 18, r = 18)
        put(TFlow(c, 9).apply { addView(meta); addView(seal, ViewGroup.LayoutParams(WRAP, dp(26))) }, MATCH, l = 18, t = 7, r = 18)
        put(c.row {
            clipChildren = false
            put(FrameLayout(c).apply { background = oval(0, dp(2), T.RED); put(avatar, 46, 46, Gravity.CENTER) }, 54, 54, r = 9)
            put(c.col { put(name, MATCH); put(fans, MATCH, t = 1); tap { host.openChannel() } }, weight = 1f)
            put(sub, WRAP, 42, l = 10)
        }, MATCH, l = 18, t = 10, r = 18)
        put(actions, MATCH, l = 18, t = 14, r = 18)
        put(estimate, WRAP, 40, l = 18, t = 4)
        put(c.row { put(half("Descrição", null, desc) { descSheet() }, h = 134, weight = 1f); put(half("Comentários", talker, talk) { talkSheet() }, h = 134, weight = 1f, l = 10) }, MATCH, l = 18, t = 12, r = 18)
        put(c.row {
            padDp(18, 24, 18, 6)
            put(c.tText("A seguir", 22f, 900, lines = 1, tracking = -0.3f), weight = 1f)
            put(c.row {
                put(c.tText("Automática", 13f, 800, T.MUT, 1), r = 10); put(auto)
                contentDescription = "Reprodução automática"
                tap {
                    PlayerHelper.autoPlayEnabled = !PlayerHelper.autoPlayEnabled
                    auto.on = PlayerHelper.autoPlayEnabled
                    c.tToast(if (auto.on) "Reprodução automática ligada" else "Reprodução automática desligada")
                }
            }, WRAP, 48)
        }, MATCH)
        put(nextBox, MATCH)
    }
    private val coverTopGap = View(c)
    val coverPage: LinearLayout = c.col { put(coverTopGap, MATCH, 1); addView(cover, LinearLayout.LayoutParams(MATCH, cardHeight).apply { setMargins(dp(10), dp(8), dp(10), 0) }) }

    init {
        title.setOnClickListener { swap() }
        avatar.setOnClickListener { host.openChannel() }
        sub.tap {
            val s = item ?: return@tap
            val ch = s.uploaderUrl ?: return@tap
            TState.toggleSubscribed(c, ch, TFmt.channel(s), s.uploaderAvatar, s.uploaderVerified == true)
        }
        auto.set(PlayerHelper.autoPlayEnabled, false)
    }

    /** everything else about this video, one touch away */
    private fun more() {
        val i = item ?: return; val id = i.url?.toID() ?: return; val down = id in TState.downloaded; val saved = id in TState.saved; val dis = id in TState.disliked
        com.github.libretube.music.MSheets.options(c, "Mais opções", listOfNotNull(
            if (i.isLive) (if (com.github.libretube.player.VLive.reload == null) null else Triple("history", "Voltar no ao vivo" to "Ver o que já passou") { VLiveSheet.back(c) }) else Triple(if (down) "check" else "dlSimple", (if (down) "Baixado" else if (id in TState.downloading) "Baixando" else "Baixar") to if (down) "Toca pra apagar deste celular" else "") { TState.toggleDownload(c, i) },
            Triple(if (saved) "check" else "bookmark", (if (saved) "Salvo" else "Salvar") to "Em Assistir mais tarde") { TState.toggleSaved(c, i) },
            Triple("plus", "Adicionar à fila" to "") { TQueue.addLast(i); c.tToast("Entrou na fila") },
            if (com.github.libretube.music.V.dislikes) null else Triple("ban", (if (dis) "Tirar o não gostei" else "Não gostei") to "Só neste celular") { TState.toggleDisliked(c, i) },
            Triple("share", "Compartilhar" to "") { host.share() },
            Triple("screen", "Qualidade" to "") { host.quality() }, Triple("speed", "Velocidade" to "") { host.speed() }, Triple("cc", "Legendas" to "") { host.captions() },
            Triple("car", "Modo carro" to "Botões grandes, só o som") { com.github.libretube.music.MHost.of(c)?.car() }))
    }

    /** the picture of the video melted behind the page, whole behind the cover and from below the player while watching */
    private inner class Glow(private val from: () -> Int) : android.graphics.drawable.Drawable() {
        override fun draw(cv: android.graphics.Canvas) { lamp?.let { TLight.draw(cv, details, it, -from().toFloat(), 1f) } }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
    private var lamp: android.graphics.Bitmap? = null; private var lampOf: String? = null
    private fun light(url: String?) {
        if (url == lampOf) return; lampOf = url
        scope.launch { val b = TLight.of(c, url); if (lampOf == url) { lamp = b; details.invalidate(); coverPage.invalidate() } }
    }

    fun setInsets(top: Int, bottom: Int) {
        insetTop = top
        coverTopGap.layoutParams.height = top.coerceAtLeast(1); coverTopGap.requestLayout()
        details.setPadding(0, 0, 0, bottom + c.dp(124))
    }

    /** where the details are now */
    fun showCover(on: Boolean, coverHost: FrameLayout, watchHost: FrameLayout) {
        (details.parent as? ViewGroup)?.removeView(details)
        details.background = if (on) null else Glow { c.resources.displayMetrics.widthPixels * 9 / 16 }
        coverPage.background = if (on) Glow { 0 } else null
        if (on) {
            coverPage.addView(details, LinearLayout.LayoutParams(MATCH, WRAP))
            if (coverPage.parent !== coverHost) { (coverPage.parent as? ViewGroup)?.removeView(coverPage); coverHost.addView(coverPage, FrameLayout.LayoutParams(MATCH, WRAP)) }
        } else watchHost.addView(details, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    /** the card of a video that is about to come, if it was on this page */
    fun next(id: String): StreamItem? = (TQueue.items() + TSeq.after(item?.url?.toID()) + related).firstOrNull { it.url?.toID() == id }

    /** what is known before the page loads (it came with the card) */
    fun preview(id: String, i: StreamItem?) {
        val known = i?.takeIf { it.url?.toID() == id } ?: (if (TDemo.on) TDemo.card(id) else null) ?: StreamItem(url = id, title = "", thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg", duration = 1)
        transJob?.cancel(); tr = null; original = false; ask = null; seal.visibility = View.GONE; VidTrans.use(null); waiting.clear(); waits.clear()
        listed = known.title?.takeIf { it.isNotBlank() }; plainTitle = null; crowdJob?.cancel(); crowd = null; crowdPt = null; real = null; disCount.visibility = View.GONE; estimate.visibility = View.GONE
        VidTrans.of(id)?.let { if (com.github.libretube.music.V.transVideo) { tr = it; VidTrans.use(id) } }
        streams = null; related = emptyList(); talks = emptyList(); talkNext = null; talkTotal = 0; descSheet = null; talkSheet = null
        nextBox.removeAllViews(); talk.text = "Carregando…"; talker.visibility = View.GONE
        desc.text = "Carregando…"; likeCount.text = ""
        bindItem(known)
        progress(0, (known.duration ?: 0).takeIf { it > 1 } ?: 0, !TPlay.holding, true)
        if (!known.isLive) community(id)
    }

    private fun bindItem(i: StreamItem) {
        item = i
        ImageHelper.loadImage(i.thumbnail, coverImg); com.github.libretube.api.VCrowd.dress(i, null, coverImg)
        drawTitle()
        light(i.thumbnail)
        avatar.set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl, i.url); name.text = TFmt.channel(i)
        meta.text = (if (i.isLive) listOf("AO VIVO") else emptyList()).plus(if (streams != null) meta() else listOf(TFmt.meta(i))).filter { it.isNotEmpty() }.joinToString(" · ")
        val n = streams?.uploaderSubscriberCount?.takeIf { it > 0 } ?: TSubs.count(i.uploaderUrl?.toID().orEmpty()) ?: 0
        fans.text = if (n > 0) TFmt.count(n) + (if (n >= 1_000_000) " de" else "") + " inscritos" else ""; fans.visibility = if (n > 0) View.VISIBLE else View.GONE
        sync()
    }

    // ---------------- in Portuguese ----------------
    private var tr: VidTrans.R? = null; private var original = false; private var transJob: Job? = null; private var ask: (() -> Unit)? = null
    /** the title of the card that was tapped: YouTube's lists come in Portuguese, sometimes translated by YouTube itself */
    private var listed: String? = null
    /** shown without a seal: while it is being checked, or when it couldn't be */
    private var plainTitle: String? = null
    // ---- what the community says
    private var crowdJob: Job? = null; private var crowd: String? = null; private var crowdPt: String? = null
    /** the title of the channel, checked at the source; null = it couldn't be checked */
    private var real: String? = null
    /** first the title of the community, in Portuguese when it was written in another language; and how many didn't like the video */
    private fun community(id: String) {
        val V = com.github.libretube.music.V; val T = com.github.libretube.music.VTrans; val W = com.github.libretube.api.VCrowd
        crowdJob = scope.launch {
            if (V.dislikes) launch { val n = W.dislikes(id); if (item?.url?.toID() == id && n != null) { disCount.text = "≈ " + TFmt.count(n); disCount.visibility = View.VISIBLE; estimate.visibility = View.VISIBLE; disBox.contentDescription = "Não gostei, estimativa: " + TFmt.count(n) } }
            if (!V.clearTitle) return@launch
            val t = W.face(id).title ?: return@launch; val from = if (V.transVideo) T.usable(T.detect(t)) else null
            var pt: String? = null
            if (from != null) {
                // without the language on the phone, the title that is already there (in Portuguese) stays
                if (from !in T.okay && !runCatching { T.has(from) }.getOrDefault(false) && metered()) return@launch
                pt = runCatching { T.texts(listOf(t), from).first() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@launch
            }
            if (item?.url?.toID() != id) return@launch
            crowdPt = pt; crowd = t; drawTitle(); real = YtTitle.original(id); if (original) drawTitle()
        }
    }
    private fun estimateSheet() { val s = TSheet(c); s.title("Quantos não gostaram")
        s.body.put(c.tText("O YouTube esconde esse número. Este é calculado pela comunidade do Return YouTube Dislike e pode ser diferente do real.\n\nQuando não tem estimativa, o número não aparece.", 14f, 600, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22)
        s.body.put(c.tText("returnyoutubedislike.com", 14f, 800, T.ACC).apply { tap { s.dismiss(); com.github.libretube.helpers.IntentHelper.openLinkFromHref(c, (c.act as androidx.fragment.app.FragmentActivity).supportFragmentManager, "https://returnyoutubedislike.com") } }, WRAP, 44, l = 22, t = 6)
        s.show() }

    private fun drawTitle() {
        sealIcon.setTIcon(if (crowd != null && crowdPt == null) "tag" else "globe", 12f, T.ACC, 2.2f)
        if (crowd != null) {
            title.text = if (original) real ?: item?.title.orEmpty() else crowdPt ?: crowd
            if (streams != null) host.titled(title.text.toString())
            seal.visibility = View.VISIBLE
            sealText.text = if (original) (if (real != null) "Original" else "Do YouTube") + " · ver o da comunidade" else if (crowdPt != null) "Da comunidade · traduzido" else "Da comunidade"
            seal.contentDescription = if (original) "Ver o título da comunidade" else "Título escrito pela comunidade. Toca pra ver o original"
            return
        }
        title.text = tr?.title?.takeIf { !original } ?: plainTitle?.takeIf { !original } ?: item?.title.orEmpty()
        if (streams != null) host.titled(title.text.toString())
        val r = tr ?: return
        // a title already in Portuguese has no seal; the description has its own, inside its sheet
        if (r.title == null) { if (ask == null) seal.visibility = View.GONE; return }
        seal.visibility = View.VISIBLE; sealText.text = if (original) "Original · traduzir" else "Traduzido"
        val from = if (r.from.isEmpty()) "" else " do " + com.github.libretube.music.VTrans.name(r.from)
        seal.contentDescription = if (original) "Ver em português" else "Traduzido$from. Toca pra ver o original"
    }
    /** a touch on the seal or on the title: original or Portuguese */
    private fun swap() { if (tr?.title == null && crowd == null) { ask?.invoke(); return }; original = !original; drawTitle(); renderDesc() }

    /**
     * The title of the list against the one the channel wrote. Gives the title in Portuguese when it was YouTube that
     * translated it (and the language it came from); when the original can't be checked nothing is said about it.
     */
    private suspend fun byYouTube(id: String): Pair<String, String>? {
        val T = com.github.libretube.music.VTrans; val card = listed ?: return null
        if (YtTitle.same(card, item?.title.orEmpty())) { plainTitle = null; return null }
        val real = YtTitle.original(id); if (item?.url?.toID() != id) return null
        val pt = T.detect(card).startsWith("pt")
        if (real == null) { plainTitle = card.takeIf { pt }; return null }
        item = item?.copy(title = real); plainTitle = null
        if (!pt || YtTitle.same(card, real)) return null
        val from = T.detect(real); if (from.startsWith("pt")) return null
        return card to if (from == "und") "" else from
    }
    private fun translate(id: String, s: Streams) {
        val V = com.github.libretube.music.V
        transJob?.cancel(); transJob = scope.launch {
            val yt = runCatching { byYouTube(id) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; null }
            if (item?.url?.toID() != id) return@launch
            val title = item?.title.orEmpty(); val src = VidTrans.source(title, s.description, s.chapters)
            if (!V.transVideo) plainTitle = null
            if (VidTrans.of(id)?.src == src || !V.transVideo && !(V.transTalk && s.chapters.isNotEmpty())) { drawTitle(); return@launch }
            if (yt != null && V.transVideo) tr = VidTrans.R(yt.second, yt.first, null, emptyMap(), 0)
            drawTitle()
            val whole = runCatching { VidTrans.plan(title, s.description) }.getOrNull() ?: return@launch
            val plan = if (yt != null || plainTitle != null) whole.rest(s.chapters.isNotEmpty()) else whole
            val need = plan.languages; if (need.isEmpty() && yt == null || item?.url?.toID() != id) return@launch
            suspend fun run() {
                val r = runCatching { VidTrans.make(id, title, s.description, s.chapters, plan, yt?.first, yt?.second) }.getOrNull()
                if (item?.url?.toID() != id) return
                if (r == null) { if (tr == null && crowd == null) seal.visibility = View.GONE; return }
                VidTrans.use(id); if (V.transVideo) { tr = r; drawTitle(); renderDesc() }
            }
            val ready = need.all { it in VTransOk || runCatching { com.github.libretube.music.VTrans.has(it) }.getOrDefault(false) }
            if (!ready && metered()) {
                // a title that YouTube already translated keeps its seal; then only the description waits, inside its own sheet
                if (tr == null && crowd == null) { seal.visibility = View.VISIBLE; sealText.text = "Traduzir" }
                ask = { packages { ask = null; if (tr == null && crowd == null) sealText.text = "Baixando o idioma…"; VTransOk += need; transJob = scope.launch { run() } } }
                return@launch
            }
            run()
        }
    }
    private val VTransOk get() = com.github.libretube.music.VTrans.okay
    private fun metered() = com.github.libretube.helpers.NetworkHelper.isNetworkMetered(c) && !(TDemo.on && !TDemo.strict)
    private fun packages(yes: () -> Unit) = com.github.libretube.music.MSheets.ask(c, "Baixar o idioma?", "Pra ver em português, o celular baixa um pacote de uns 30 MB por idioma, uma vez só. Você está nos dados móveis.", "Baixar assim mesmo", yes)

    fun failed() { if (related.isEmpty()) { nextBox.removeAllViews(); nextBox.put(c.tText("Aparece quando o vídeo abrir.", 13f, 600, T.MUT2), MATCH, l = 18, t = 8, b = 8) }; if (streams == null) { desc.text = "Aparece quando o vídeo abrir."; talk.text = desc.text }; commentsJob?.cancel(); progress(0, 0, false, false) }

    fun setStreams(videoId: String, s: Streams, relatedStreams: List<StreamItem>) {
        // another video came by itself (the next one, a link): nothing of the one before stays, neither its title nor its seal
        if (item?.url?.toID() != videoId) preview(videoId, next(videoId))
        streams = s
        val before = item
        val fresh = s.toStreamItem(videoId)
        // the card's title stays until the original is checked: no blinking from one language to the other
        plainTitle = listed
        // keep the card's cover on screen (same picture, already loaded) unless there was none
        bindItem(fresh.copy(
            thumbnail = before?.takeIf { it.url?.toID() == videoId }?.thumbnail ?: fresh.thumbnail,
            uploaderName = fresh.uploaderName?.ifEmpty { null } ?: before?.uploaderName
        ))
        TAvatars.learn(s.uploaderUrl, s.uploaderAvatar, s.uploader)
        TSubs.learn(s.uploaderUrl?.toID(), s.uploaderSubscriberCount)
        likeCount.text = if (s.likes > 0) TFmt.count(s.likes) else ""; likeCount.visibility = if (s.likes > 0) View.VISIBLE else View.GONE
        related = relatedStreams.filter { !it.title.isNullOrBlank() }
        renderDesc(); renderNext(); loadComments(videoId); translate(videoId, s)
    }

    fun sync() {
        val id = item?.url?.toID() ?: return
        val liked = id in TState.liked
        likeIcon.setTIcon(if (liked) "vheartFull" else "vheart", 22f, if (liked) T.RED else T.TXT, 1.9f); (likeIcon.parent as View).contentDescription = if (liked) "Curtido" else "Curtir"
        disBox.visibility = if (com.github.libretube.music.V.dislikes) View.VISIBLE else View.GONE; disIcon.setTIcon("like", 21f, if (id in TState.disliked) T.ACC else T.TXT, 1.9f); disCount.setTextColor(if (id in TState.disliked) T.ACC else T.TXT)
        val on = TState.isSubscribed(item?.uploaderUrl)
        sub.text = if (on) "Inscrito ✓" else "Inscrever-se"
        sub.background = shape(if (on) T.V2 else T.ON, c.dp(99).toFloat()); sub.setTextColor(if (on) T.TXT else T.ONT)
        sub.visibility = if (item?.uploaderUrl == null) View.GONE else View.VISIBLE
        auto.on = PlayerHelper.autoPlayEnabled
    }

    fun progress(posSec: Long, totalSec: Long, playing: Boolean, buffering: Boolean) {
        val live = streams?.isLive == true || streams == null && item?.isLive == true
        coverLine.fraction = if (totalSec > 0) posSec.toFloat() / totalSec else 0f; coverLine.visibility = if (live) View.INVISIBLE else View.VISIBLE
        coverTime.text = if (live) "AO VIVO" else TFmt.time(posSec) + " / " + if (totalSec > 0) TFmt.time(totalSec) else "–:––"
        val label = if (playing) "Pausar" else "Assistir"
        if (watchLabel.text != label) {
            watchLabel.text = label
            watchIcon.setTIcon(if (playing) "pause" else "play", 22f, BLACK)
            coverPlay.setTIcon(if (playing) "pause" else "play", 38f, T.W)
        }
        coverPlay.alpha = if (buffering && playing) 0.6f else 1f
    }

    // ---------------- description ----------------
    private fun meta() = listOf(streams?.views?.takeIf { it > 0 }?.let { TFmt.views(it) } ?: "", item?.uploaded?.takeIf { it > 0 }?.let { TFmt.ago(it) } ?: "").filter { it.isNotEmpty() }

    private fun words(): String = (tr?.desc?.takeIf { !original } ?: streams?.description).orEmpty()
    private fun renderDesc() {
        if (streams == null) return
        // no empty lines, so that the four lines really say something
        val raw = words().replace(Regex("(?:<br\\s*/?>\\s*)+"), "\n").replace(Regex("\\n\\s*\\n+"), "\n")
        desc.text = if (raw.isBlank()) "Sem descrição." else raw.parseAsHtml().toString().ifBlank { raw }
        descSheet?.takeIf { it.isShowing }?.let { fillDesc(it) }
    }
    private var descSheet: TSheet? = null
    private fun descSheet() { if (streams == null) return; val s = TSheet(c); s.title("Descrição"); descSheet = s; fillDesc(s); s.show() }
    private fun fillDesc(sheet: TSheet) {
        val s = streams ?: return; val b = sheet.body; b.removeAllViews()
        if (tr?.desc != null) b.put(pill(if (original) "Original · ver em português" else "Traduzido automaticamente · ver original") { original = !original; drawTitle(); renderDesc() }, WRAP, 26, l = 22, b = 10)
        else if (ask != null) b.put(pill("Traduzir") { sheet.dismiss(); ask?.invoke() }, WRAP, 26, l = 22, b = 10)
        val raw = words()
        b.put(c.tText("", 15f, 500, T.SOFT, lineHeight = 1.6f).apply {
            text = when { raw.isBlank() -> "Sem descrição."; raw.contains("<br") || raw.contains("<a ") -> raw.parseAsHtml(tagHandler = HtmlParser(LinkHandler { sheet.dismiss(); host.openLink(it) })); else -> linkify(raw) }
            movementMethod = LinkMovementMethodCompat.getInstance(); isClickable = false }, MATCH, l = 22, r = 22)
        b.put(c.tText(meta().joinToString(" · "), 13f, 600, T.MUT), MATCH, l = 22, t = 14, r = 22, b = 4)
        s.chapters.forEach { k -> b.put(c.row { padDp(22, 0, 22, 0); minimumHeight = dp(54); put(c.tText(TFmt.time(k.start), 15f, 800, T.ACC, 1), 64); put(c.tText(VidTrans.chapter(k.title), 15f, 700, lines = 2), weight = 1f); contentDescription = "Ir para ${k.title}"; tap { sheet.dismiss(); host.seekToSec(k.start) } }, MATCH) }
    }
    private fun pill(t: String, act: () -> Unit) = c.row { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); padDp(10, 0, 10, 0); put(c.tIcon("globe", 12f, T.ACC, 2.2f), 12, 12, r = 5); put(c.tText(t, 11f, 800, lines = 1)); contentDescription = t; tap { act() } }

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
    /** the user's queue first, then the playlist/channel being played, then the related ones, the same channel before the others */
    fun queueAfter(id: String?): List<StreamItem> {
        val cur = item?.url?.toID()
        val all = PlayingQueue.getStreams()
        val i = all.indexOfFirst { it.url?.toID() == cur }
        val following = if (i >= 0) all.drop(i + 1) else emptyList()
        return (TQueue.items() + TSeq.after(cur) + following + related.sortedBy { !isSameChannel(it) }).filter { it.url?.toID() != id && it.url?.toID() != cur }.distinctBy { it.url?.toID() }
    }

    private fun isSameChannel(i: StreamItem): Boolean {
        val cur = item ?: return false
        val a = i.uploaderUrl?.toID(); val b = cur.uploaderUrl?.toID()
        return if (a != null && b != null) a == b else TFmt.channel(i).equals(TFmt.channel(cur), true)
    }

    fun renderNext() {
        nextBox.removeAllViews(); val l = queueAfter(null).take(7)
        if (l.isEmpty()) { nextBox.put(c.tText(if (streams == null) "Carregando…" else "Nada por aqui.", 13f, 600, T.MUT2), MATCH, l = 18, t = 8, b = 8); return }
        nextBox.put(TOver(c).apply { bind(l[0], "PRÓXIMO") { host.openNext(it) } }, MATCH, l = 18, t = 4, r = 18)
        l.drop(1).chunked(2).forEach { two -> nextBox.put(c.row { gravity = Gravity.TOP; two.forEachIndexed { k, i -> put(TSmall(c).apply { bind(i) { host.openNext(it) } }, weight = 1f, l = if (k == 1) 12 else 0) }; if (two.size == 1) put(View(c), h = 1, weight = 1f, l = 12) }, MATCH, l = 18, t = 20, r = 18) }
    }

    // ---------------- comments (read only) ----------------
    private var talks: List<Comment> = emptyList(); private var talkNext: String? = null; private var talkTotal = 0L; private var talkNote: String? = null
    private var talkSheet: TSheet? = null; private var talkBox: LinearLayout? = null; private val inPt = HashMap<String, String?>(); private val asIs = HashSet<String>()
    private fun plain(k: Comment) = k.commentText.orEmpty().parseAsHtml().toString().trim()

    private fun loadComments(id: String) {
        commentsJob?.cancel(); talks = emptyList(); talkNext = null; talkNote = null
        commentsJob = scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { if (TDemo.on) TDemo.comments() else MediaServiceRepository.instance.getComments(id) } }.getOrNull()
            talkNote = when { p == null -> "Não deu pra carregar os comentários agora."; p.disabled -> "Os comentários estão desativados neste vídeo."; p.comments.isEmpty() -> "Nenhum comentário ainda."; else -> null }
            if (p != null) { talks = p.comments; talkNext = p.nextpage; talkTotal = p.commentCount }
            val first = talks.firstOrNull(); talker.visibility = if (first == null) View.GONE else View.VISIBLE
            if (first == null) talk.text = talkNote else {
                talker.set(first.thumbnail, first.author.removePrefix("@")); talk.text = plain(first)
                suspend fun again() { portuguese(first)?.let { if (talks.firstOrNull() === first) talk.text = it } }
                again(); if (first.commentId in waits) waiting["card"] = { scope.launch { again() } }
            }
            talkSheet?.takeIf { it.isShowing }?.let { fillTalk(it) }
        }
    }
    /** comments that need a language package: which one, and what to do once it can be downloaded */
    private val waits = HashMap<String, String>(); private val waiting = LinkedHashMap<String, () -> Unit>()
    /** the comment in Portuguese, or null when it already is, when it isn't clear, or when the language isn't on the phone */
    private suspend fun portuguese(k: Comment): String? {
        if (!com.github.libretube.music.V.transTalk) return null
        if (k.commentId in inPt) return inPt[k.commentId]
        val T = com.github.libretube.music.VTrans; val t = plain(k)
        val r = runCatching {
            if (t.count { it.isLetter() } < 12) return@runCatching null
            val tag = T.usable(T.detect(t)) ?: return@runCatching null
            // with mobile data the package is only downloaded when the user says so: the comment shows "Traduzir"
            if (tag !in T.okay && !T.has(tag) && metered()) { waits[k.commentId] = tag; return null }
            T.texts(listOf(t), tag)[0].takeIf { it.isNotBlank() && it != t }
        }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; return null }
        waits.remove(k.commentId)
        inPt[k.commentId] = r; return r
    }

    private fun talkSheet() { val s = TSheet(c); s.title(if (talkTotal > 0) "Comentários · ${TFmt.count(talkTotal)}" else "Comentários"); talkSheet = s; fillTalk(s); s.show() }
    private fun fillTalk(s: TSheet) {
        val b = s.body; b.removeAllViews()
        if (talks.isEmpty()) { b.put(c.tText(talkNote ?: "Carregando…", 14.5f, 600, T.MUT), MATCH, l = 22, t = 8, r = 22, b = 20); return }
        val box = c.col(); talkBox = box; b.put(box, MATCH, l = 22, r = 22); talks.forEach { comment(box, it) }
        val more = c.tText("Mostrar mais comentários", 14f, 800).apply { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); visibility = if (talkNext != null) View.VISIBLE else View.GONE }
        more.tap {
            val page = talkNext ?: return@tap; val id = item?.url?.toID() ?: return@tap; talkNext = null; more.text = "Carregando…"
            scope.launch {
                val p = withContext(Dispatchers.IO) { runCatching { MediaServiceRepository.instance.getCommentsNextPage(id, page) }.getOrNull() }
                if (item?.url?.toID() != id || !s.isShowing) return@launch
                p?.let { talks = talks + it.comments; talkNext = it.nextpage; it.comments.forEach { k -> comment(box, k) } } ?: run { talkNext = page }
                more.text = "Mostrar mais comentários"; more.visibility = if (talkNext != null) View.VISIBLE else View.GONE
            }
        }
        b.put(more, MATCH, 48, l = 20, t = 14, r = 20)
    }

    private fun comment(box: LinearLayout, k: Comment) {
        if (box.childCount > 0) box.put(View(c).apply { setBackgroundColor(T.LN) }, MATCH, 1)
        box.put(c.row {
            gravity = Gravity.TOP; padDp(0, 13, 0, 13)
            put(TAvatar(c, 15f).apply { set(k.thumbnail, k.author.removePrefix("@")) }, 36, 36, r = 12)
            put(c.col {
                put(c.tText(SpannableStringBuilder(k.author).append(" · " + k.commentedTime, android.text.style.ForegroundColorSpan(T.MUT), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE), 12.5f, 800, lines = 1), MATCH)
                val text = c.tText(plain(k), 14.5f, 600, lines = 8, lineHeight = 1.45f)
                text.setOnClickListener { text.maxLines = if (text.maxLines == 8) Int.MAX_VALUE else 8 }
                put(text, MATCH, t = 3, b = 7)
                put(TFlow(c, 12).apply {
                    val mark = c.tText("Traduzido · ver original", 11f, 800, lines = 1); val tag = c.row { gravity = Gravity.CENTER; background = shape(T.V2, dp(99).toFloat()); padDp(10, 0, 10, 0); put(c.tIcon("globe", 12f, T.ACC, 2.2f), 12, 12, r = 5); put(mark); visibility = View.GONE }
                    addView(tag, ViewGroup.LayoutParams(WRAP, dp(26)))
                    fun say(pt: String) { val own = k.commentId in asIs; text.text = if (own) plain(k) else pt; mark.text = if (own) "Original · ver traduzido" else "Traduzido · ver original"; tag.visibility = View.VISIBLE }
                    suspend fun go(asked: Boolean) {
                        val pt = portuguese(k)
                        if (pt != null) { say(pt); tag.contentDescription = null; tag.tap { if (!asIs.remove(k.commentId)) asIs += k.commentId; say(pt) }; return }
                        val lang = waits[k.commentId] ?: run { tag.visibility = View.GONE; return }
                        mark.text = if (asked) "Não deu. Tentar de novo" else "Traduzir"; tag.visibility = View.VISIBLE
                        fun all() { val l = waiting.values.toList(); waiting.clear(); l.forEach { it() } }
                        waiting[k.commentId] = { if (waits[k.commentId] in VTransOk) { mark.text = "Baixando o idioma…"; scope.launch { go(true) } } else waiting[k.commentId] = { scope.launch { go(false) } } }
                        tag.tap { if (lang in VTransOk) all() else packages { VTransOk += lang; all() } }
                    }
                    scope.launch { go(false) }
                    addView(c.row {
                        put(c.tIcon("heart", 14f, T.MUT, 2f), 14, 14, r = 4)
                        val n = k.replyCount
                        put(c.tText(TFmt.count(k.likeCount.coerceAtLeast(0)) + if (n > 0) " · $n " + (if (n == 1L) "resposta" else "respostas") else "", 13f, 600, T.MUT, 1))
                        if (n > 0) { isClickable = true; setOnClickListener { talkSheet?.dismiss(); host.openReplies() } }
                    }, ViewGroup.LayoutParams(WRAP, dp(26)))
                }, MATCH)
            }, weight = 1f)
        }, MATCH)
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
