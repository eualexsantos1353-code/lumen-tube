package com.github.libretube.tv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.SubtitleConfiguration
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.VCrowd
import com.github.libretube.api.obj.Segment
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Streams
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.*
import com.github.libretube.music.V
import com.github.libretube.player.SabrMediaSource
import com.github.libretube.player.VLive
import com.github.libretube.player.VLiveLoad
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.tubio.*
import com.github.libretube.util.VSkip
import com.github.libretube.util.YoutubeHlsPlaylistParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** the way of the picture and the sound to the player, for whatever YouTube gave */
@androidx.annotation.OptIn(UnstableApi::class)
object TvSource {
    fun put(a: TvActivity, p: ExoPlayer, id: String, s: Streams, top: Int) {
        if (!VLive.can(s)) VLive.end()
        fun item(uri: android.net.Uri, mime: String) = MediaItem.Builder().setMediaId(id).setUri(uri).setMimeType(mime).apply { if (s.isLive && uri.scheme != "vibe-live") setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(22_000).build()) }
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(s.title).setArtist(s.uploader).setArtworkUri(s.thumbnailUrl.toUri()).build()).build()
        val net = DefaultDataSource.Factory(a.applicationContext)
        // the captions only come from the net when they are chosen, as in the phone
        fun words(): List<MediaSource> = s.subtitles.filter { it.url != null }.map { x ->
            val f = Format.Builder().setSampleMimeType(x.mimeType).setLanguage(x.code).setLabel(x.name).setRoleFlags(PlayerHelper.getSubtitleRoleFlags(x)).build(); val parser = androidx.media3.extractor.text.DefaultSubtitleParserFactory()
            val m = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(net, androidx.media3.extractor.ExtractorsFactory { arrayOf(androidx.media3.extractor.text.SubtitleExtractor(parser.create(f), f)) }).setLoadOnlySelectedTracks(true)
            runCatching { m.javaClass.getDeclaredMethod("enableLazyLoadingWithSingleTrack", Int::class.java, Format::class.java).apply { isAccessible = true }.invoke(m, androidx.media3.extractor.text.SubtitleExtractor.TRACK_ID, f.buildUpon().setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setCodecs(f.sampleMimeType).setCueReplacementBehavior(parser.getCueReplacementBehavior(f)).build()) }
            m.createMediaSource(MediaItem.fromUri(x.url!!)) }
        fun with(m: MediaSource) { val w = words(); p.setMediaSource(if (w.isEmpty()) m else MergingMediaSource(m, *w.toTypedArray())) }
        when {
            VLive.can(s) -> { VLive.begin(id, s); VLive.reload = { put(a, p, id, s, top); p.prepare(); p.play() }; VLive.where = { p.currentPosition }; p.setMediaSource(VLive.source(id, s, item("vibe-live://$id".toUri(), "video/mp4"), VLive.lines.takeIf { it > 0 } ?: if (top == 0) 1080 else top)) }
            TDemo.on -> p.setMediaItem(item("asset:///demo/v.mp4".toUri(), "video/mp4"))
            !s.isLive && s.serverAbrStreamingUrl != null && s.videoPlaybackUstreamerConfig != null -> with(SabrMediaSource.Factory(SabrManifest(id, s)).createMediaSource(item(s.serverAbrStreamingUrl.toUri(), "application/vnd.yt-ump")))
            !s.isLive && s.videoStreams.any { it.url?.startsWith("http") == true } -> p.setMediaItem(item(PlayerHelper.createDashSource(s, a), MimeTypes.APPLICATION_MPD).buildUpon().setSubtitleConfigurations(s.subtitles.filter { it.url != null }.map { x -> SubtitleConfiguration.Builder(x.url!!.toUri()).setMimeType(x.mimeType).setLanguage(x.code).setLabel(x.name).setRoleFlags(PlayerHelper.getSubtitleRoleFlags(x)).build() }).build())
            s.isLive && s.hls == null && !s.dash.isNullOrBlank() -> p.setMediaItem(item(s.dash.toUri(), MimeTypes.APPLICATION_MPD))
            s.hls != null -> p.setMediaSource(HlsMediaSource.Factory(net).setPlaylistParserFactory(YoutubeHlsPlaylistParser.Factory()).createMediaSource(item(s.hls.toUri(), MimeTypes.APPLICATION_M3U8)))
            else -> error("sem formato")
        }
    }
}

/** the picture of a card, moving and without sound, behind Início */
@androidx.annotation.OptIn(UnstableApi::class)
@SuppressLint("ViewConstructor")
class TvPeek(private val a: TvActivity, val of: String) : FrameLayout(a) {
    private val v = TextureView(a); private var p: ExoPlayer? = null; private var job: Job? = null
    init { addView(v, LayoutParams(MATCH, MATCH)); alpha = 0f
        addView(View(a).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(T.K, 0)) }, LayoutParams(dp(551), MATCH)); addView(View(a).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(T.K, 0)) }, LayoutParams(MATCH, dp(328), Gravity.BOTTOM)) }
    fun play(id: String) { job = a.lifecycleScope.launch {
        val s = tTry { withContext(Dispatchers.IO) { MediaServiceRepository.instance.getStreams(id) } }.getOrNull() ?: return@launch; if (s.isLive) return@launch
        val sel = DefaultTrackSelector(a).apply { setParameters(buildUponParameters().setMaxVideoSize(1280, 720).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)) }
        val x = ExoPlayer.Builder(a).setTrackSelector(sel).build(); p = x; x.volume = 0f; x.setVideoTextureView(v); runCatching { TvSource.put(a, x, id, s, 720) }.onFailure { end(); return@launch }
        x.addListener(object : Player.Listener { override fun onRenderedFirstFrame() { animate().alpha(.85f).setDuration(500).start() }; override fun onPlayerError(e: PlaybackException) { animate().alpha(0f).start() } })
        x.seekTo(minOf(20_000L, s.duration * 100)); x.prepare(); x.play(); delay(40_000); animate().alpha(0f).setDuration(600).withEndAction { end() }.start() } }
    fun end() { job?.cancel(); p?.release(); p = null }
}

/** the video in the whole TV, with the controls of the drawing */
@androidx.annotation.OptIn(UnstableApi::class)
@SuppressLint("ViewConstructor", "SetTextI18n")
class TvVideo(a: TvActivity, private var item: StreamItem, at: Long, private var after: List<StreamItem>) : TvScreen(a), TvLive {
    private var id = ""; private var s: Streams? = null; private var job: Job? = null; private var p: ExoPlayer? = null; private var session: MediaSession? = null
    private val sel = DefaultTrackSelector(a); private var segs: List<Segment> = emptyList(); private val past = ArrayList<StreamItem>()
    private val view = SurfaceView(a); private val frame = androidx.media3.ui.AspectRatioFrameLayout(a).apply { resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT; addView(view, LayoutParams(MATCH, MATCH)) }
    private val words = SubtitleView(a).apply { setStyle(CaptionStyleCompat(T.W, 0x99000000.toInt(), 0, CaptionStyleCompat.EDGE_TYPE_NONE, 0, T.font(a, 700))); setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(30).toFloat()); setApplyEmbeddedStyles(false) }
    private val still = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }; private val wait = TvWait(a)
    private val shade = View(a).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x99000000.toInt(), 0x22000000, 0, 0x33000000, 0xCC000000.toInt(), 0xF0000000.toInt())) }
    private val title = a.dText("", 44f, 900, lines = 2, lineHeight = 1.12f, tracking = -.9f); private val face = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(19f); setBackgroundColor(0xFF2C2C30.toInt()) }; private val who = a.dText("", 20f, 600, 0xFFDCDCE2.toInt(), 1)
    private val badge = a.row { background = shape(0x26FFFFFF, dp(99).toFloat()); padDp(13, 0, 13, 0); visibility = GONE }; private val tagText = a.dText("Título da comunidade", 16f, 800, lines = 1)
    private val bar = TvBar(a); private val time = a.dText("0:00", 20f, 800, lines = 1); private val total = a.dText("", 20f, 700, 0xFFA9A9B1.toInt(), 1)
    private val big = TvBtn(a, "pause", "Pausar", 64, 202, base = shape(0x2EFFFFFF, dp(99).toFloat())); private val speed = round(null, "1x"); private val sub = round("cc", null); private val qual = round(null, "Auto")
    private val ctl = a.col(); private val ui = FrameLayout(a); private val skip = a.row { background = shape(0xF2141416.toInt(), dp(99).toFloat(), dp(1), 0x2BFFFFFF); padDp(26, 0, 26, 0); visibility = GONE }; private val skipText = a.dText("", 20f, 800, lines = 1); private val skipMore = a.dText("", 20f, 800, 0xFFFF8279.toInt(), 1)
    private val thumb = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(14f); visibility = GONE }; private val thumbTime = a.dText("", 18f, 900, lines = 1).apply { background = shape(0xCC000000.toInt(), dp(9).toFloat()); padDp(9, 3, 9, 3); visibility = GONE }
    private val row = a.row(); private val wrong = a.col { gravity = Gravity.CENTER_HORIZONTAL; visibility = GONE }
    private fun round(i: String?, t: String?) = TvBtn(a, i, t, base = a.ring())

    init {
        setBackgroundColor(T.K); addView(frame, LayoutParams(MATCH, MATCH, Gravity.CENTER)); addView(words, LayoutParams(MATCH, MATCH)); addView(still, LayoutParams(MATCH, MATCH)); put(wait, 72, 72, Gravity.CENTER); ui.addView(shade, LayoutParams(MATCH, MATCH))
        badge.put(a.dIcon("tag", 17f, 0xFFFF6B61.toInt(), 2f), 17, 17, r = 7); badge.put(tagText)
        ctl.put(title, MATCH, r = 120); ctl.put(a.row { put(face, 38, 38, r = 13); put(who); put(badge, WRAP, 32, l = 13) }, MATCH, 38, t = 10); ctl.put(bar, MATCH, 40, l = -14, t = 10, r = -14, b = 6)
        val b10 = TvBtn(a, "back10", null, base = a.ring(), iconSize = 30f).apply { mark("10") }; val f10 = TvBtn(a, "fwd10", null, base = a.ring(), iconSize = 30f).apply { mark("10") }; val nx = round("vnext", null); val up = round("upnext", "A seguir")
        row.apply { put(big, WRAP, 64); listOf(b10, f10, nx).forEach { put(it, WRAP, 64, l = 15) }; put(a.row { put(time); put(total, l = 7) }, weight = 1f, l = 21); listOf(speed, sub, qual, up).forEach { put(it, WRAP, 64, l = 15) } }; ctl.put(row, MATCH)
        ui.put(ctl, MATCH, WRAP, Gravity.BOTTOM, l = 56, r = 56, b = 44); addView(ui, LayoutParams(MATCH, MATCH)); put(thumb, 256, 144, l = 0, t = 0); put(thumbTime)
        skip.put(skipText); skip.put(View(a).apply { setBackgroundColor(0x44FFFFFF) }, 1, 26, l = 15, r = 15); skip.put(skipMore); put(skip, WRAP, 62, Gravity.END, t = 44, r = 56); put(wrong, 700, WRAP, Gravity.CENTER)
        node("bar", bar, { bar.lit(it); if (!it) seekEnd() }) { toggle() }
        node("b", big) { toggle() }; node("b", b10) { by(-10) }; node("b", f10) { by(10) }; node("b", nx) { next(false) }; node("b", speed) { speeds() }; node("b", sub, act = { captions() }); node("b", qual) { quality() }; node("b", up) { upNext() }
        focus("b", 0);
    }

    // ---------------- the player ----------------
    private fun build() {
        limit(); val x = PlayerHelper.createPlayer(a.applicationContext, sel); p = x; x.setVideoSurfaceView(view); x.addListener(events); x.skipSilenceEnabled = false; x.playbackParameters = PlaybackParameters(1f)
        session = MediaSession.Builder(a.applicationContext, x).setId("vibe-tv-video").build()
    }
    /** the screens of a TV say 1080 even when the picture can have 4K: without this it would never come */
    private fun limit() { val l = TvSet.lines; sel.setParameters(sel.buildUponParameters().clearViewportSizeConstraints().setMaxVideoSize(Int.MAX_VALUE, if (l == 0) Int.MAX_VALUE else l).setPreferredAudioLanguages("pt", "pt-BR").setAllowVideoMixedMimeTypeAdaptiveness(true)) }
    private val events = object : Player.Listener {
        override fun onIsPlayingChanged(on: Boolean) { a.awake(on || p?.playWhenReady == true && p?.playbackState == Player.STATE_BUFFERING); paint(); if (on) hideSoon() }
        override fun onPlaybackStateChanged(st: Int) { paint(); if (st == Player.STATE_BUFFERING && s?.isLive == true) VLiveLoad.patience = System.currentTimeMillis() + 15_000; if (st == Player.STATE_ENDED) ended() }
        override fun onRenderedFirstFrame() { still.animate().alpha(0f).setDuration(200).start(); tries = 0 }
        override fun onVideoSizeChanged(v: VideoSize) { if (v.height > 0) frame.setAspectRatio(v.width * v.pixelWidthHeightRatio / v.height); paint() }
        override fun onCues(c: androidx.media3.common.text.CueGroup) { words.setCues(c.cues) }
        override fun onTracksChanged(t: Tracks) { paint() }
        override fun onPlayerError(e: PlaybackException) { again("${e.errorCodeName} ${e.cause?.message.orEmpty()}") }
    }
    private var tries = 0; private var fixing: Job? = null
    /** it stopped by itself: asks YouTube again and goes on from the same point */
    private fun again(why: String) {
        val x = p ?: return; val now = id; val pos = x.currentPosition; com.github.libretube.music.VTrail.add("vídeo da TV parou em ${pos / 1000}s: $why"); if (fixing?.isActive == true) return
        if (++tries > 4) { fail("Esse vídeo não quis tocar agora", "O YouTube não respondeu. Tenta de novo daqui a pouco."); return }
        fixing = a.lifecycleScope.launch { delay(longArrayOf(300, 2000, 5000, 9000)[tries - 1]); if (id != now) return@launch; val r = tTry { withContext(Dispatchers.IO) { MediaServiceRepository.instance.getStreams(now) } }.getOrNull(); if (id != now) return@launch
            if (r == null) { fixing = null; again("sem resposta"); return@launch }; s = r; runCatching { TvSource.put(a, x, now, r, TvSet.lines) }.onFailure { fail("Esse vídeo não quis tocar agora", "O formato dele não abre nesta TV."); return@launch }; if (!r.isLive) x.seekTo(pos); x.prepare(); x.play() }
    }

    fun open(i: StreamItem, at: Long, then: List<StreamItem>) {
        leave(); val x = p ?: return; if (id.isNotEmpty() && i.url != item.url) past += item; item = i; after = then; id = i.url?.toID().orEmpty(); s = null; segs = emptyList(); tries = 0; watched = 0; told = false; VSkip.reset(); fixing?.cancel(); job?.cancel()
        x.stop(); x.clearMediaItems(); wrong.visibility = GONE; ctl.visibility = VISIBLE; still.alpha = 1f; still.setImageDrawable(null); ImageHelper.loadImage(if (id.length == 11 && !TDemo.on) "https://i.ytimg.com/vi/$id/hq720.jpg" else i.thumbnail, still); bar.marks = emptyList(); bar.set(0f); jump = null; skipOff()
        header(i.title.orEmpty(), TFmt.channel(i), null, 0); wait.visibility = VISIBLE; show(); focus("b", 0)
        val me = id; job = a.lifecycleScope.launch {
            val r = tTry { withContext(Dispatchers.IO) { MediaServiceRepository.instance.getStreams(me) } }; val st = r.getOrNull(); if (id != me) return@launch
            if (st == null) { android.util.Log.e("VibeTV", "video: ${r.exceptionOrNull()}"); fail("Esse vídeo não abriu", VErr.plain()); return@launch }
            s = st; header(st.title.ifEmpty { i.title.orEmpty() }, st.uploader, st.uploaderAvatar, st.uploaderSubscriberCount); VLiveLoad.on = st.isLive
            if (runCatching { TvSource.put(a, x, me, st, TvSet.lines) }.isFailure) { fail("Esse vídeo não abriu", "O formato dele não abre nesta TV."); return@launch }
            if (!st.isLive) { val from = if (at >= 0) at * 1000 else withContext(Dispatchers.IO) { runCatching { UserDataRepositoryHelper.userDataRepository.getFromWatchHistory(me)?.metadata?.positionMillis }.getOrNull() }?.takeIf { !com.github.libretube.db.DatabaseHelper.isVideoWatched(it, st.duration) } ?: 0L; if (from > 0) x.seekTo(from) }
            x.playWhenReady = TvSet.auto || at >= 0; x.prepare(); paint()
            launch { segs = if (TDemo.on) TDemo.segments() else tTry { withContext(Dispatchers.IO) { MediaServiceRepository.instance.getSegments(me, VSkip.kinds.map { it.key }).segments } }.getOrDefault(emptyList()); marks() }
            launch { if (V.clearTitle) VCrowd.face(me).title?.let { t -> if (id == me) { title.text = t; badge.visibility = VISIBLE } } }
        }
    }
    private fun header(t: String, c: String, pic: String?, n: Long) { val k = VCrowd.known(id)?.title?.takeIf { V.clearTitle }; title.text = k ?: t; badge.visibility = if (k != null) VISIBLE else GONE; who.text = c + if (n > 0) " · " + TFmt.count(n) + " inscritos" else ""; val f = pic ?: TAvatars.of(item.uploaderUrl, c) ?: item.uploaderAvatar; if (f != null) ImageHelper.loadImage(f, face) else face.setImageDrawable(null) }
    private fun marks() { val d = p?.duration?.takeIf { it > 0 } ?: return; bar.marks = VSkip.marks(segs).map { Triple(it.segmentStartAndEnd.first * 1000 / d, it.segmentStartAndEnd.second * 1000 / d, VSkip.of(it.category)?.color ?: RED) }; bar.invalidate() }
    private fun fail(t: String, m: String) { wait.visibility = GONE; ui.alpha = 0f; wrong.removeAllViews(); wrong.visibility = VISIBLE; lines.remove("w"); val b1 = TvBtn(a, "loop", "Tentar de novo", 60, base = shape(0x2EFFFFFF, dp(99).toFloat()), iconSize = 23f); val b2 = TvBtn(a, "vback", "Voltar", 60, base = shape(0x2EFFFFFF, dp(99).toFloat()), iconSize = 23f)
        wrong.put(a.dText(t, 34f, 900).apply { gravity = Gravity.CENTER }); wrong.put(a.dText(m, 20f, 600, 0xFFCFCFD6.toInt(), lineHeight = 1.4f).apply { gravity = Gravity.CENTER }, t = 10); wrong.put(a.row { put(b1, WRAP, 60); put(b2, WRAP, 60, l = 14) }, t = 26); node("w", b1) { lines.remove("w"); wrong.visibility = GONE; val x = (p?.currentPosition ?: 0) / 1000; open(item, if (x > 5) x else -1, after) }; node("w", b2) { a.pop(this) }; focus("w", 0) }
    private val broken get() = wrong.visibility == VISIBLE

    // ---------------- time ----------------
    private var shown = true; private var hideAt = 0L; private var watched = 0; private var told = false
    private fun show() { shown = true; ui.animate().alpha(1f).setDuration(160).start(); hideSoon() }
    private fun hideSoon() { hideAt = System.currentTimeMillis() + 4500 }
    private fun hide() { shown = false; seekEnd(); ui.animate().alpha(0f).setDuration(260).start() }
    private var half = false
    override fun tick() {
        val x = p ?: return; if (broken) return; val d = x.duration.coerceAtLeast(0); val pos = jump ?: x.currentPosition
        if (shown) { val live = s?.isLive == true; if (d > 0 && !live) { bar.set(pos.toFloat() / d, x.bufferedPosition.toFloat() / d); time.text = TFmt.time(pos / 1000); total.text = "/ " + TFmt.time(d / 1000) } else if (live) { bar.set(1f); time.text = "Ao vivo"; total.text = VLive.late().let { if (it > 5000) VLive.say(it) + " atrás" else "" } }
            if (x.isPlaying && System.currentTimeMillis() > hideAt && jump == null) hide() }
        if (bar.marks.isEmpty() && segs.isNotEmpty() && d > 0) marks()
        wait.visibility = if (s == null && !broken || x.playbackState == Player.STATE_BUFFERING && x.playWhenReady || fixing?.isActive == true) VISIBLE else GONE
        if (x.isPlaying) { parts(x); half = !half; if (half) { watched++; if (watched % 10 == 0 && s?.isLive != true) PlayerHelper.saveWatchPosition(x, id); if (watched >= 30 && !told) { told = true; seen(x) } } }
        if (skip.visibility == VISIBLE && System.currentTimeMillis() > skipUntil) skipOff()
    }
    /** half a minute was watched: now it goes to the history */
    private fun seen(x: ExoPlayer) { val st = s ?: return; val i = st.toStreamItem(id); TubioAccount.reportWatched(id, x.currentPosition / 1000, x.duration / 1000); if (!st.isLive) { val e = i.toWatchHistoryEntry(x.currentPosition); TState.scope.launch(Dispatchers.IO) { runCatching { UserDataRepositoryHelper.userDataRepository.addToWatchHistory(e) } } } }
    fun leave() { val x = p ?: return; if (id.isNotEmpty() && s != null && s?.isLive != true && told) PlayerHelper.saveWatchPosition(x, id) }

    // ---------------- parts marked by the community ----------------
    private var skipUntil = 0L; private var skipAct: (() -> Unit)? = null; private var offered: String? = null
    private fun parts(x: ExoPlayer) {
        val t = x.currentPosition / 1000f; val now = segs.firstOrNull { it.actionType == "skip" && t >= it.segmentStartAndEnd.first && t < it.segmentStartAndEnd.second - .6f }
        if (now == null) { VSkip.hold = null; if (offered != null) { offered = null; skipOff() }; return }; if (VSkip.hold == now.uuid) return; val k = VSkip.of(now.category) ?: return
        when (VSkip.mode(now.category)) { 0 -> { x.seekTo((now.segmentStartAndEnd.second * 1000).toLong()); tell("Pulei: " + k.name.lowercase(), "Voltar", 5000) { VSkip.hold = now.uuid; x.seekTo((now.segmentStartAndEnd.first * 1000).toLong()); skipOff() } }
            1 -> if (offered != now.uuid) { offered = now.uuid; tell(k.name, "Pular", ((now.segmentStartAndEnd.second - t) * 1000).toLong().coerceAtMost(12_000)) { x.seekTo((now.segmentStartAndEnd.second * 1000).toLong()); skipOff() } } }
    }
    private fun tell(t: String, b: String, ms: Long, act: () -> Unit) { skipText.text = t; skipMore.text = b; skipAct = act; skipUntil = System.currentTimeMillis() + ms; skip.visibility = VISIBLE; if ("skip" !in lines) { val rest = LinkedHashMap(lines); lines.clear(); node("skip", skip, { f -> skip.background = if (f) shape(T.W, dp(99).toFloat()) else shape(0xF2141416.toInt(), dp(99).toFloat(), dp(1), 0x2BFFFFFF); skipText.setTextColor(if (f) T.K else T.W); skipMore.setTextColor(if (f) 0xFFC5221A.toInt() else 0xFFFF8279.toInt()) }) { skipAct?.invoke() }; lines.putAll(rest) }; if (!shown) focus("skip", 0) }
    private fun skipOff() { if (skip.visibility != VISIBLE) return; skip.visibility = GONE; skipAct = null; val was = line == "skip"; lines.remove("skip"); if (was) focus("b", 0) }

    // ---------------- what the buttons do ----------------
    private fun paint() { val x = p ?: return; val on = x.playWhenReady && x.playbackState != Player.STATE_ENDED; big.icon(if (on) "pause" else "play"); big.text(if (on) "Pausar" else "Assistir"); val sp = x.playbackParameters.speed; speed.text((if (sp % 1f == 0f) sp.toInt().toString() else sp.toString().replace(".", ",")) + "x"); qual.text(x.videoSize.height.let { h -> val w = x.videoSize.width; val l = lines(w, h); if (l == 0) "Auto" else if (l >= 2160) "4K" else "${l}p" }) }
    /** what YouTube calls the quality, also of the wide pictures */
    private fun lines(w: Int, h: Int): Int { if (h == 0) return 0; val k = maxOf(minOf(w, h), Math.round(maxOf(w, h) * 9f / 16)); return listOf(144, 240, 360, 480, 720, 1080, 1440, 2160, 4320).minByOrNull { kotlin.math.abs(it - k) }!! }
    fun toggle() { val x = p ?: return; if (x.playbackState == Player.STATE_ENDED) { x.seekTo(0); x.play() } else if (x.playWhenReady) x.pause() else x.play(); show(); paint() }
    fun pause() { p?.pause(); paint() }
    fun play() { p?.play(); paint() }
    fun seekTo(sec: Long) { p?.seekTo(sec * 1000); show() }
    private fun by(sec: Int) { val x = p ?: return; show(); if (VLive.move(sec * 1000L, a)) return; x.seekTo((x.currentPosition + sec * 1000L).coerceIn(0, x.duration.coerceAtLeast(0))); tick() }
    fun next(auto: Boolean) { val n = after.firstOrNull() ?: s?.relatedStreams?.firstOrNull { !it.isShort && !it.isLive && it.url?.toID() != id && past.none { x -> x.url?.toID() == it.url?.toID() } }; if (n == null) { if (!auto) a.say("Não tem um próximo"); return }; open(n, -1, after.drop(1)) }
    private fun ended() { if (TvPages.endOfVideo) { TvPages.endOfVideo = false; a.awake(false); show(); return }; p?.let { if (told && s?.isLive != true) PlayerHelper.saveWatchPosition(it, id) }; if (TvSet.auto && (after.isNotEmpty() || s?.relatedStreams?.isNotEmpty() == true) && a.top === this) next(true) else { a.awake(false); show() } }
    private fun speeds() { val x = p ?: return; a.panel("Velocidade", listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { v -> Opt("speed", if (v == 1f) "Normal" else v.toString().removeSuffix(".0").replace(".", ",") + "x", on = x.playbackParameters.speed == v) { x.playbackParameters = PlaybackParameters(v); paint() } }) }
    private fun quality() {
        val x = p ?: return; if (VLive.reload != null) { a.panel("Qualidade do ao vivo", listOf(Opt("screen", "Automática", on = VLive.lines == 0) { VLive.quality(0) }) + VLive.heights.map { h -> Opt("screen", "${h}p", on = VLive.lines == h) { VLive.quality(h) } }); return }
        val has = x.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g.getTrackFormat(it).let { f -> lines(f.width, f.height) } } }.filter { it > 0 }.distinct().sortedDescending()
        a.panel("Qualidade", listOf(Opt("screen", "A melhor que der", "Sobe até o que a TV e a internet aguentam", TvSet.lines == 0) { TvSet.lines = 0; limit() }) + has.map { h -> Opt("screen", if (h >= 2160) "4K" else "${h}p", if (h == lines(x.videoSize.width, x.videoSize.height)) "Tocando agora" else "", TvSet.lines == h) { TvSet.lines = h; limit() } })
    }
    private fun captions() {
        val x = p ?: return; val txt = x.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }; val snd = x.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && (0 until it.length).any { i -> it.isTrackSupported(i) } }; val off = C.TRACK_TYPE_TEXT in sel.parameters.disabledTrackTypes || txt.none { it.isSelected }
        fun name(f: Format) = f.language?.let { l -> java.util.Locale.forLanguageTag(l).getDisplayName(java.util.Locale("pt", "BR")).replaceFirstChar { it.uppercase() } }?.takeIf { it.isNotEmpty() && it != "Und" }
        val o = ArrayList<Opt>(); o += Opt("cc", "Sem legenda", on = off) { sel.setParameters(sel.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)) }
        txt.forEach { g -> val f = g.getTrackFormat(0); o += Opt("cc", f.label ?: name(f) ?: "Legenda", "Legenda", !off && g.isSelected) { sel.setParameters(sel.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0))) } }
        if (snd.size > 1) snd.forEach { g -> val f = g.getTrackFormat(0); o += Opt("globe", f.label ?: name(f) ?: "Áudio", if (f.roleFlags and C.ROLE_FLAG_MAIN != 0) "Áudio original" else "Áudio", g.isSelected) { sel.setParameters(sel.buildUponParameters().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, (0 until g.length).filter { g.isTrackSupported(it) }))) } }
        if (o.size == 1) { a.say("Esse vídeo não tem legenda nem outro idioma"); return }; a.panel("Legenda e idioma", o)
    }
    private fun upNext() { val l = (after + s?.relatedStreams.orEmpty().filter { !it.isShort && !it.isUpcoming }).distinctBy { it.url?.toID() }.filter { it.url?.toID() != id }.take(30); if (l.isEmpty()) { a.say("Ainda não veio nada pra depois"); return }; a.push(TvQueue(a, "A seguir", l.map { i -> TvQueue.Item(i.title.orEmpty(), TFmt.brief(i), i.thumbnail, false, false) { open(i, -1, if (i in after) after.dropWhile { it !== i }.drop(1) else after) } })) }

    // ---------------- the line of time: it moves first and the video follows ----------------
    private var jump: Long? = null; private var going: Job? = null
    private fun slide(k: Key, n: Int) {
        val x = p ?: return; val d = x.duration; if (s?.isLive == true) { by(if (k == Key.LEFT) -10 else 10); return }; if (d <= 0) return; hideSoon()
        val step = when { n < 6 -> 10_000L; n < 18 -> 20_000L; n < 40 -> 40_000L; else -> 80_000L }.coerceAtMost(maxOf(5_000L, d / 25)); jump = ((jump ?: x.currentPosition) + if (k == Key.LEFT) -step else step).coerceIn(0, d); tick(); peek(jump!!, d)
        going?.cancel(); going = a.lifecycleScope.launch { delay(550); seekEnd() }
    }
    private fun seekEnd() { going?.cancel(); thumb.visibility = GONE; thumbTime.visibility = GONE; val j = jump ?: return; jump = null; p?.seekTo(j) }
    private val sheets = HashMap<String, Bitmap?>()
    /** the small picture of that point of the video */
    private fun peek(ms: Long, d: Long) {
        val x = (dp(56) + (width - dp(112)) * (ms.toFloat() / d)); val y = ctl.top + bar.top; thumbTime.text = TFmt.time(ms / 1000); thumbTime.visibility = VISIBLE; thumbTime.measure(0, 0); thumbTime.x = x - thumbTime.measuredWidth / 2; thumbTime.y = (y - dp(26)).toFloat()
        val f = s?.previewFrames?.filter { it.durationPerFrame > 0 && it.urls.isNotEmpty() }?.maxByOrNull { it.frameWidth } ?: return; val i = (ms / f.durationPerFrame).toInt().coerceIn(0, f.totalCount - 1); val per = f.framesPerPageX * f.framesPerPageY; val u = f.urls.getOrNull(i / per) ?: return
        fun cut(b: Bitmap) { val k = i % per; val w = b.width / f.framesPerPageX; val h = minOf(f.frameHeight * b.width / (f.frameWidth * f.framesPerPageX), b.height); val l = k % f.framesPerPageX * w; val t = k / f.framesPerPageX * h; if (l + w > b.width || t + h > b.height || w <= 0 || h <= 0) return; thumb.setImageBitmap(Bitmap.createBitmap(b, l, t, w, h)); thumb.visibility = VISIBLE; thumb.x = (x - dp(128)).coerceIn(dp(56).toFloat(), (width - dp(312)).toFloat()); thumb.y = (y - dp(182)).toFloat() }
        if (u in sheets) { sheets[u]?.let { cut(it) }; return }; sheets[u] = null; a.lifecycleScope.launch { val b = tTry { withContext(Dispatchers.IO) { ImageHelper.getImage(a.applicationContext, u) } }.getOrNull(); if (b == null) sheets.remove(u) else { sheets[u] = b; if (jump == ms) cut(b) } }
    }

    // ---------------- keys ----------------
    override fun key(k: Key, repeat: Int): Boolean {
        if (broken) { super.key(k, repeat); return true }
        when (k) { Key.TOGGLE -> { toggle(); return true }; Key.PLAY -> { play(); return true }; Key.PAUSE -> { pause(); show(); return true }; Key.NEXT -> { next(false); return true }; Key.PREV -> { val l = past.removeLastOrNull(); if (l != null && (p?.currentPosition ?: 0) < 5000) { val n = listOf(item) + after; open(l, -1, n); past.removeLastOrNull() } else { if (l != null) past += l; p?.seekTo(0) }; return true }; Key.FWD -> { by(if (repeat > 8) 30 else 10); return true }; Key.REW -> { by(if (repeat > 8) -30 else -10); return true }; else -> {} }
        if (!shown) { if (k == Key.LEFT || k == Key.RIGHT) { show(); focus("bar", 0); slide(k, repeat) } else { show(); if (line != "skip") focus("b", 0) }; return true }
        hideSoon(); if (line == "bar" && (k == Key.LEFT || k == Key.RIGHT)) { slide(k, repeat); return true }
        super.key(k, repeat); return true
    }
    override fun ok() { if (broken) { super.ok(); return }; if (!shown && line != "skip") { toggle(); focus("b", 0); return }; hideSoon(); if (line == "bar" && jump != null) { seekEnd(); return }; super.ok() }
    override fun okHeld() = false
    override fun back(): Boolean { if (broken) return false; if (jump != null) { jump = null; seekEnd(); return true }; if (shown && p?.isPlaying == true) { hide(); if (line != "skip") focus("b", 0); return true }; return false }
    override fun enter(l: String) = if (l == "b") mem["b"] ?: 0 else 0
    override fun shown() { if (p != null) { paint(); hideSoon(); shown = true; ui.alpha = if (broken) 0f else 1f } }
    override fun hidden() { if (!a.front) p?.pause() }
    override fun gone() { leave(); job?.cancel(); fixing?.cancel(); going?.cancel(); VLive.end(); VLiveLoad.on = false; a.awake(false); session?.release(); session = null; p?.release(); p = null; if (asleep != null) asleep = null }
    val nowId get() = id; val pos get() = (p?.currentPosition ?: 0) / 1000; val length get() = (p?.duration ?: 0).coerceAtLeast(0) / 1000; val playing get() = p?.isPlaying == true
    // only now everything above exists
    init { clipChildren = false; ctl.clipChildren = false; ctl.clipToPadding = false; row.clipChildren = false; ui.clipChildren = false; asleep = { pause() }; build(); open(item, at, after) }
    companion object { /** the timer pauses the video wherever the screen is */ var asleep: (() -> Unit)? = null }
}

/** what comes after, with the pictures, at the right side */
class TvQueue(a: TvActivity, title: String, l: List<Item>, at: Int = 0) : TvScreen(a) {
    class Item(val title: String, val sub: String, val art: String?, val square: Boolean, val now: Boolean, val act: () -> Unit)
    override val over = true; private val list = a.col(); private val box = TvTall(a).apply { addView(list, LayoutParams(MATCH, WRAP)) }; private val pics = ArrayList<Pair<ImageView, String?>>()
    init {
        setBackgroundColor(0x59000000); put(a.col { background = shape(0xFF141416.toInt(), dp(32).toFloat(), dp(1), 0xFF2C2C30.toInt()); padDp(16, 24, 16, 18); put(a.dText(title, 26f, 900, lines = 1), MATCH, l = 14, b = 16); put(box, MATCH, 0, weight = 1f) }, 540, MATCH, Gravity.END, t = 20, r = 20, b = 20)
        l.forEachIndexed { i, x -> val p = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(13f); setBackgroundColor(0xFF1B1B1E.toInt()) }; pics += p to x.art; val t1 = a.dText(x.title, 18f, 800, if (x.now) RED else T.W, 2, 1.22f); val t2 = a.dText(x.sub, 15f, 600, GREY, 1)
            val b = a.row { padDp(12, 9, 14, 9); put(p, if (x.square) 72 else 124, if (x.square) 72 else 70, r = 15); put(a.col { put(t1, MATCH); put(t2, MATCH, t = 4) }, weight = 1f) }; list.put(b, MATCH, 90, b = 4)
            node("q$i", b, { f -> b.background = if (f) shape(T.W, dp(20).toFloat()) else null; t1.setTextColor(if (f) T.K else if (x.now) RED else T.W); t2.setTextColor(if (f) 0xFF555555.toInt() else GREY) }) { a.pop(this); x.act() } }
        post { focus("q${at.coerceIn(0, maxOf(0, l.size - 1))}", 0) }
    }
    override fun moved(n: Node) { val i = line.drop(1).toInt(); pics.forEachIndexed { k, (v, u) -> if (k in i - 6..i + 8 && v.tag == null) { v.tag = 1; ImageHelper.loadImage(u, v) } }; val h = box.height; val y = (n.v.top - h / 2 + n.v.height / 2).coerceIn(0, maxOf(0, list.height - h)); list.animate().translationY(-y.toFloat()).setDuration(180).start() }
    override fun edge(k: Key): Boolean { if (k == Key.LEFT) a.pop(this); return true }
}
