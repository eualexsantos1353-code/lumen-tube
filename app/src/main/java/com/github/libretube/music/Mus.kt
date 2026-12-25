package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.TextureView
import androidx.core.net.toUri
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.TubioAuthStreams
import com.github.libretube.api.obj.Streams
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.player.SabrMediaSource
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.tToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * LUMEN: the music player. The sound comes from one player at a time (a second one only gets the next song ready, or
 * overlaps it when crossfade is on). The picture of the clip is always a separate, silent player that joins the sound
 * at the same point, so switching Música | Clipe never interrupts what is playing.
 */
@SuppressLint("UnsafeOptInUsageError")
@androidx.annotation.OptIn(UnstableApi::class)
object Mus {
    private val app: Context get() = LibreTubeApp.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    /** something other than the position changed */
    val changed = MutableLiveData(0)
    private fun bump() { changed.value = (changed.value ?: 0) + 1; Now.bump(); if (!Now.pod) service?.refresh() }

    // ---------------- what is playing ----------------
    var queue: List<Song> = emptyList(); private set
    private var plain: List<Song> = emptyList()
    var index = 0; private set
    val song: Song? get() = queue.getOrNull(index)
    /** where the queue came from ("Favoritas", "Mix de…"), shown in the queue */
    var origin = ""; private set
    private var inOrder = false
    var wanted = false; private set
    var loading = false; private set
    var error: String? = null; private set
    var shuffle = false; private set
    /** 0 off, 1 everything, 2 this song */
    var repeat = 0; private set
    var clip: Clip? = null; private set
    var clipMode = false; private set
    var lyrics: Lyrics? = null; private set
    /** the clip lasts differently from the song: once the clip was opened, its own sound plays on both sides */
    var clipSound = false; private set
    var atEnd = false; private set
    val offline: Boolean get() = com.github.libretube.helpers.VOff.none
    val saved: Boolean get() = cur?.saved == true

    private class Deck(val song: Song, val source: String, val p: ExoPlayer, val saved: Boolean, /** real size of the file, when it is one of ours */ val bytes: Long = 0, /** the way it came by, see [way] */ val way: Int = -1)
    private var cur: Deck? = null
    private var ready: Deck? = null
    private var readyFor: String? = null
    private val fading = mutableListOf<Pair<Deck, Long>>()
    private var fadeMs = 0L
    private var job: Job? = null
    private var side: Job? = null
    private var prep: Job? = null
    private var startMs = 0L

    val position: Long get() = cur?.p?.currentPosition ?: startMs
    val duration: Long get() = cur?.p?.duration?.takeIf { it > 0 } ?: ((song?.sec ?: 0) * 1000L)
    val playing get() = cur?.p?.isPlaying == true
    val active get() = song != null && (cur != null || loading)

    @SuppressLint("StaticFieldLeak") internal var service: MusicService? = null
    internal val player: ExoPlayer? get() = if (Now.pod) Pod.p else cur?.p

    /** the video side pauses when music starts, and the other way around */
    var onStart: () -> Unit = {}
    private fun starting() { if (Now.pod) { Now.pod = false; Sound.apply() }; Pod.yieldTo(); onStart() }
    /** the podcast started: only one thing plays at a time */
    fun yieldTo() { onStart(); if (wanted) pause() }
    fun wakeService() { service ?: startService() }

    /** songs that "Fila inteligente" put at the end of the queue by itself */
    var similar: Set<String> = emptySet(); private set
    private var similarJob: Job? = null
    private fun keepGoing(s: Song) {
        if (!V.smart || repeat != 0 || offline || s.local || index < queue.size - 1 || similarJob?.isActive == true) return
        similarJob = scope.launch {
            val more = try { MApi.radio(s) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch }
            if (song?.id != s.id || index < queue.size - 1 || !V.smart) return@launch
            val new = more.filter { m -> queue.none { it.id == m.id } && !VMix.resting(m.id) }.take(25)
            if (new.isEmpty()) return@launch
            similar = similar + new.map { it.id }; queue = queue + new; if (!shuffle) plain = queue; save(); bump()
            if (atEnd) next()
        }
    }
    fun setSmart(on: Boolean) {
        V.smart = on
        if (on) song?.let { keepGoing(it) }
        else { val q = queue.filterIndexed { i, x -> i <= index || x.id !in similar }; if (q.size != queue.size) { queue = q; if (!shuffle) plain = q; drop(ready); ready = null; readyFor = null; save() } }
        bump()
    }

    // ---------------- commands ----------------
    fun play(songs: List<Song>, at: Int = 0, from: String = "", ordered: Boolean = false, ms: Long = 0, shuffled: Boolean = false) {
        if (songs.isEmpty()) return
        if (offline && songs.none { MLib.downloaded(it.id) || it.local }) { app.tToast("Sem internet: essa música não está baixada"); return }
        similar = emptySet(); similarJob?.cancel(); similarJob = null; plain = songs; origin = from; inOrder = ordered && !shuffled; shuffle = shuffled
        queue = if (shuffled) VMix.shuffle(songs) else songs
        go(if (shuffled) 0 else at.coerceIn(songs.indices), ms)
    }

    private fun go(i: Int, ms: Long = 0, auto: Boolean = false, keepClip: Boolean = clipMode) {
        var k = i
        // without internet only what is downloaded plays
        if (offline) { while (k < queue.size && !MLib.downloaded(queue[k].id) && !queue[k].local) k++; if (k >= queue.size) { if (!auto) app.tToast("Sem internet: só o que está baixado toca"); stopAtEnd(); return } }
        val s = queue.getOrNull(k) ?: return
        val same = s.id == song?.id && cur?.song?.id == s.id
        index = k; atEnd = false; error = null; wanted = true
        if (!same) { clip = null; lyrics = null }
        clipSound = false; clipMode = keepClip && clipMode; startMs = ms
        side?.cancel(); prep?.cancel(); job?.cancel(); syncJob?.cancel(); fix?.cancel(); stuckAt = SystemClock.elapsedRealtime()
        if (!same) image.release()
        starting(); service ?: startService()
        val next = ready?.takeIf { readyFor == s.id && ms == 0L && it.p.playerError == null }
        if (next != null) { ready = null; readyFor = null; swap(next, true, if (auto) fadeFor() else 0L); after(s); bump(); save(); return }
        drop(ready); ready = null; readyFor = null
        loading = true; cur?.p?.pause(); bump() // "loading" first: this pause is not the user's
        job = scope.launch {
            val d = try { deck(s, s.id, ms) } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e.message); return@launch }
            loading = false
            swap(d, wanted, 0L); after(s); bump(); save()
        }
    }

    private fun startService() { runCatching { app.startService(Intent(app, MusicService::class.java)) }.onFailure {
        // with the app closed (play of a widget) Android only accepts a service that shows its notification right away
        runCatching { androidx.core.content.ContextCompat.startForegroundService(app, Intent(app, MusicService::class.java).putExtra(MusicService.FAST, true)) }.onSuccess { android.util.Log.i("Vibe", "som aberto pelo widget") }.onFailure { e -> android.util.Log.w("Vibe", "o celular não deixou abrir o som: ${e.javaClass.simpleName}") } } }

    private fun fail(m: String?) {
        loading = false; wanted = false
        error = if (offline) "Sem internet agora" else "Não deu pra tocar essa agora"
        android.util.Log.e("LumenMusic", "play failed: ${m.orEmpty().replace(Regex("https?://\\S+"), "[link]").take(200)}")
        app.tToast(error!!); bump()
    }

    fun toggle() { if (wanted && !atEnd) pause() else resume() }
    fun pause() { wanted = false; cur?.p?.pause(); endFades(); image.pause(); save(); bump() }
    fun resume() {
        val c = cur
        if (song == null) return
        if (c == null || error != null) { val at = startMs; error = null; go(index, at); return }
        if (c.p.playerError != null && !fixing) { wanted = true; starting(); service ?: startService(); service?.attach(); recover("tocou de novo"); tick(); return }
        wanted = true; starting(); service ?: startService(); service?.attach()
        if (atEnd) { atEnd = false; c.p.seekTo(0) }
        c.p.play(); image.follow(); tick(); bump()
    }

    fun seek(ms: Long) { cur?.p?.seekTo(ms.coerceIn(0, duration)); if (cur == null) startMs = ms; atEnd = false; endFades(); drop(ready); ready = null; readyFor = null; image.follow(); save(); bump() }

    fun next(auto: Boolean = false) {
        if (index < queue.size - 1) go(index + 1, auto = auto)
        else if (repeat == 1 && queue.isNotEmpty()) go(0, auto = auto)
        else if (V.smart && song?.local == false && !offline) { if (auto) stopAtEnd() else app.tToast("Buscando parecidas…"); continueWithSimilar(!auto) }
        else if (!auto) { app.tToast("A fila acabou"); openEnd?.invoke() } else stopAtEnd()
    }
    /** shows the end of the queue, where "Continuar com parecidas" is */
    var openEnd: (() -> Unit)? = null
    fun prev() { if (position > 4000 || index == 0) seek(0) else go(index - 1) }

    private fun stopAtEnd() { wanted = false; atEnd = true; cur?.p?.pause(); image.pause(); save(); bump() }

    fun toggleShuffle() {
        shuffle = !shuffle; inOrder = false
        val now = song ?: return
        queue = if (shuffle) listOf(now) + VMix.shuffle(plain.filter { it.id != now.id }, now) else plain
        index = queue.indexOfFirst { it.id == now.id }.coerceAtLeast(0)
        drop(ready); ready = null; readyFor = null; save(); bump()
    }
    fun cycleRepeat() { repeat = (repeat + 1) % 3; drop(ready); ready = null; readyFor = null; bump() }

    // queue: everything after the current song can be moved or taken out
    fun addToQueue(s: Song) {
        if (song == null) { play(listOf(s)); return }
        if (s.id == song?.id) { app.tToast("Essa já está tocando"); return }
        val had = queue.drop(index + 1).any { it.id == s.id }
        val rest = queue.drop(index + 1).filter { it.id != s.id }
        val head = queue.take(index + 1)
        added = if (had) added - s.id else added + s.id
        // songs the user adds come before the rest of the list
        val mine = rest.takeWhile { it.id in added }
        edit(if (had) head + rest else head + mine + s + rest.drop(mine.size))
        app.tToast(if (had) "Saiu da fila: ${s.title}" else "Entrou na fila: ${s.title}")
    }
    private var added: Set<String> = emptySet()
    /** a guest of the party: the song goes after the ones already asked for. false = it was there */
    fun guest(s: Song): Boolean {
        if (song == null) { play(listOf(s), 0, "Modo festa"); return true }
        if (s.id == song?.id || queue.drop(index + 1).any { it.id == s.id && (it.id !in similar || it.id in added) }) return false
        val head = queue.take(index + 1); val rest = queue.drop(index + 1).filter { it.id != s.id }
        added = added + s.id; val mine = rest.takeWhile { it.id in added }
        edit(head + mine + s + rest.drop(mine.size)); return true
    }
    fun inQueue(id: String) = queue.drop(index + 1).any { it.id == id }
    fun removeAt(i: Int) { if (i > index && i < queue.size) edit(queue.filterIndexed { k, _ -> k != i }) }
    fun move(from: Int, to: Int) { if (from > index && to > index && from < queue.size && to < queue.size) edit(queue.toMutableList().apply { add(to, removeAt(from)) }) }
    fun jump(i: Int) { if (i in queue.indices) go(i) }
    private fun edit(q: List<Song>) { queue = q; if (!shuffle) plain = q; inOrder = false; atEnd = false.also { if (atEnd) wanted = false }; drop(ready); ready = null; readyFor = null; save(); bump() }

    /** only when the user asks */
    fun continueWithSimilar(jump: Boolean = false) {
        song ?: return
        val ended = atEnd
        scope.launch {
            val more = try { MApi.radio(queue.last()) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            val new = more.filter { m -> queue.none { it.id == m.id } }
            if (new.isEmpty()) { app.tToast("Não achei parecidas agora"); return@launch }
            similar = similar + new.map { it.id }; edit(queue + new)
            if (ended || jump || atEnd) next()
        }
    }

    // ---------------- sleep timer ----------------
    /** 0 = off, -1 = when this song ends, otherwise when it stops */
    var sleepAt = 0L; private set
    fun sleep(min: Int) {
        sleepAt = when (min) { 0 -> 0L; -1 -> -1L; else -> SystemClock.elapsedRealtime() + min * 60_000L }
        app.tToast(when (min) { 0 -> "Dormir desligado"; -1 -> "Para quando essa música acabar"; else -> "Para em $min min" }); bump()
    }
    fun sleepLabel() = when { sleepAt == 0L -> "Desligado"; sleepAt < 0 -> "Fim da música"; else -> "faltam ${maxOf(1, (sleepAt - SystemClock.elapsedRealtime() + 59_999) / 60_000)} min" }

    // ---------------- decks ----------------
    private val streams = LinkedHashMap<String, Pair<Long, Streams>>()
    /** three ways to the same sound: 0 the account's TV app, 1 plain links that open to the end, 2 the site without the account */
    private fun way(n: Int) = (if (TubioAccount.tvRefused) listOf(1, 2, 0) else listOf(0, 1, 2))[n % 3]
    private suspend fun load(id: String, w: Int = way(0)): Streams {
        streams[id]?.let { (t, s) -> if (SystemClock.elapsedRealtime() - t < 40 * 60_000L) return s }
        val s = withContext(Dispatchers.IO) {
            // the account first: it opens faster than the anonymous way, which YouTube blocks on many networks
            val own = if (TubioAccount.isLoggedIn && w < 2) try { TubioAuthStreams.streams(id, null, links = w == 1) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } else null
            own ?: MediaServiceRepository.instance.getStreams(id)
        }
        if (s.audioStreams.any { it.itag == 774 || it.itag == 141 }) MLib.sawPremium()
        streams[id] = SystemClock.elapsedRealtime() to s
        while (streams.size > 12) streams.remove(streams.keys.first())
        return s
    }

    private fun attrs() = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

    private fun build(video: Boolean): ExoPlayer {
        val sel = DefaultTrackSelector(app)
        sel.setParameters(sel.buildUponParameters().setMaxVideoSize(1920, 1080).clearViewportSizeConstraints().setMaxAudioBitrate(MLib.maxBitrate(MLib.playQuality))
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !video).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, video).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true))
        val load = if (video) DefaultLoadControl.Builder().setBufferDurationsMs(12_000, 16_000, 800, 1200).setBackBuffer(14_000, true).build()
            else DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 90_000, 1000, 2000).setBackBuffer(30_000, true).build()
        return ExoPlayer.Builder(app).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app))).setTrackSelector(sel).setLoadControl(load)
            .setHandleAudioBecomingNoisy(!video).setWakeMode(if (video) C.WAKE_MODE_NONE else C.WAKE_MODE_NETWORK).build().apply { setAudioAttributes(attrs(), false); if (video) volume = 0f else if (Sound.session != 0) setAudioSessionId(Sound.session) }
    }

    internal suspend fun streamsOf(id: String): Streams = load(id)
    /** the picture of a video, without sound, for the loop to be made */
    internal suspend fun silent(id: String): ExoPlayer { val st = if (TDemo.on) null else load(id); val p = build(true); try { p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setMaxVideoSize(2560, 1440).setForceHighestSupportedBitrate(true).build(); p.source(id, st, null, MediaMetadata.EMPTY); p.repeatMode = Player.REPEAT_MODE_OFF } catch (e: Exception) { p.release(); throw e }; return p }

    /** the sound of a video for the podcast player */
    internal suspend fun sourceOf(p: ExoPlayer, id: String, meta: MediaMetadata) { val f = MLib.soundFile(id); p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build(); p.source(id, if (f != null) null else load(id), f, meta) }

    private fun ExoPlayer.source(id: String, s: Streams?, file: String?, meta: MediaMetadata) {
        fun item(uri: android.net.Uri, mime: String?) = MediaItem.Builder().setMediaId(id).setUri(uri).setMimeType(mime).setMediaMetadata(meta).build()
        when {
            TDemo.on && TDemo.site?.startsWith("http") == true -> setMediaItem(item(TDemo.site!!.toUri(), null))
            TDemo.on && s == null -> { setMediaItem(item("asset:///demo/v.mp4".toUri(), null)); repeatMode = Player.REPEAT_MODE_ONE }
            file != null -> setMediaItem(item(file.toUri(), null))
            s == null -> error("sem fonte")
            s.serverAbrStreamingUrl != null && s.videoPlaybackUstreamerConfig != null ->
                setMediaSource(SabrMediaSource.Factory(SabrManifest(id, s)).createMediaSource(item(s.serverAbrStreamingUrl.toUri(), "application/vnd.yt-ump")))
            s.audioStreams.any { it.url?.startsWith("http") == true } -> setMediaItem(item(PlayerHelper.createDashSource(s, app), MimeTypes.APPLICATION_MPD))
            s.hls != null -> setMediaItem(item(s.hls.toUri(), MimeTypes.APPLICATION_M3U8))
            else -> error("sem formato")
        }
    }

    private fun meta(s: Song) = MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album).setArtworkUri(MLib.cover(s)?.toUri()).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()

    private suspend fun deck(s: Song, source: String, ms: Long, w: Int = way(0)): Deck {
        val file = if (TDemo.on) null else if (s.local) VLocal.uri(s.id).toString() else MLib.soundFile(source)
        val st = if (file != null || TDemo.on && TDemo.site?.startsWith("sabr:") != true) null else load(source, w)
        val p = build(false)
        try { p.source(source, st, file, meta(s)) } catch (e: Exception) { p.release(); throw e }
        if (ms > 0) p.seekTo(ms)
        p.prepare()
        val size = if (file != null && !s.local) withContext(Dispatchers.IO) { runCatching { java.io.File(file.toUri().path!!).length() }.getOrDefault(0L) } else 0L
        return Deck(s, source, p, file != null, size, if (file != null) -1 else w)
    }

    /** [d] becomes the sound; the old one fades out over [fade] ms (0 = a very short one, so it never clicks) */
    private fun swap(d: Deck, play: Boolean, fade: Long) {
        val old = cur
        old?.p?.removeListener(listener)
        old?.p?.setAudioAttributes(attrs(), false)
        cur = d
        d.p.addListener(listener)
        d.p.setAudioAttributes(attrs(), true)
        fadeMs = maxOf(fade, 120L)
        if (old != null) {
            if (old.p.isPlaying) { fading += old to SystemClock.elapsedRealtime(); if (fade > 0) d.p.volume = 0f } else drop(old)
        }
        if (play) d.p.play()
        if (d.p.playerError != null) handler.post { if (cur === d) recover("já veio com erro") }
        Sound.apply()
        service?.attach()
        tick()
    }

    private fun drop(d: Deck?) { d?.p?.let { it.removeListener(listener); it.release() } }
    private fun endFades() { fading.forEach { drop(it.first) }; fading.clear(); cur?.p?.volume = 1f }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended(); bump() }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) { tick(); image.follow() } else if (!wanted) image.pause()
            bump()
        }
        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
            // a call or another app took the sound, the headphones came out, or the notification was used
            if (wanted != on && !loading) { if (!on) VTrail.add("pausou em ${position / 1000}s: " + when (reason) { 2 -> "outro app pegou o som"; 3 -> "o fone saiu"; 4 -> "outro aparelho mandou"; 5 -> "fim da faixa"; 6 -> "outro app ficou com o som por muito tempo"; else -> "notificação, fone ou relógio ($reason)" }); wanted = on; if (on) { starting(); image.follow() } else image.pause(); bump() }
        }
        override fun onPlayerError(e: PlaybackException) {
            recover("${e.errorCodeName} ${e.cause?.message.orEmpty()}")
        }
    }

    // ---------------- the sound stopped by itself: put it back at the same point ----------------
    private var fix: Job? = null; private var fixes = 0; private var fixAt = 0L; private var fixOf: String? = null
    /** it is trying to put the sound back */
    val fixing get() = fix?.isActive == true
    /** the server won't give the rest of this sound. There is still some of it here: another way is opened meanwhile and takes its place without a pause */
    fun refused(id: String, why: String): Boolean { if (cur?.source != id && ready?.source != id) return false; handler.post { detour(id, why) }; return true }
    private var early: Job? = null; private var earlyOf: String? = null; private var earlyAt = 0L
    private fun detour(id: String, why: String) {
        streams.remove(id); if (ready?.source == id) { if (ready?.way == 0) TubioAccount.refuseTv(); drop(ready); ready = null; readyFor = null }
        val s = song ?: return; val old = cur ?: return; if (old.source != id || fixing || earlyOf == id && (early?.isActive == true || SystemClock.elapsedRealtime() - earlyAt < 8_000)) return
        early?.cancel(); earlyOf = id
        if (old.way == 0 && !offline) TubioAccount.refuseTv()
        VTrail.add("som recusado ($why) no caminho ${old.way}, trocando em ${position / 1000}s, guardado até ${old.p.bufferedPosition / 1000}s")
        early = scope.launch { var d: Deck? = null; var used = false
            try {
                for (n in listOf(1, 2, 0).filter { it != old.way }) {
                    d = try { deck(s, id, position, n) } catch (e: CancellationException) { throw e } catch (e: Exception) { VTrail.add("caminho $n: ${e.message.orEmpty()}"); streams.remove(id); continue }
                    suspend fun ok(ms: Long) = withTimeoutOrNull(ms) { while (d!!.p.playbackState != Player.STATE_READY) { if (d!!.p.playerError != null) return@withTimeoutOrNull false; delay(30) }; true } == true
                    if (!ok(15_000)) { VTrail.add("caminho $n não abriu"); drop(d); d = null; streams.remove(id); continue }
                    if (cur !== old || fixing) return@launch
                    d!!.p.seekTo(position + if (old.p.isPlaying) 80 else 0); if (!ok(6_000) || cur !== old || fixing) return@launch
                    used = true; earlyAt = SystemClock.elapsedRealtime(); swap(d!!, wanted, 0L); VTrail.add("trocou pelo caminho $n em ${position / 1000}s"); bump(); return@launch
                }
            } finally { if (!used) { drop(d); earlyAt = SystemClock.elapsedRealtime(); if (cur === old && old.p.playerError != null) handler.post { early = null; if (cur === old) recover("nenhum caminho abriu") } } }
        }
    }
    private fun recover(why: String) {
        val s = song ?: return; if (fixing) return
        // another way is already being opened
        if (early?.isActive == true && earlyOf == cur?.source) return
        val old = cur; val at = position; startMs = at
        if (old?.way == 0 && !offline) TubioAccount.refuseTv()
        VTrail.add("música parou em ${at / 1000}s de ${duration / 1000}s: $why" + if (offline) " (sem internet)" else "")
        if (!wanted) return
        // so close to the end that there is nothing left to put back: the next one
        if (duration > 30_000 && at > duration - 3_000 && !clipSound) { if (repeat == 2) go(index) else next(auto = true); return }
        // it went on for a while since the last time: this is a new problem, with all the tries again
        if (fixOf != s.id || at > fixAt + 8_000) fixes = 0
        fixOf = s.id; fixAt = at; loading = true; bump()
        val from = old?.source ?: s.id
        val lock = runCatching { app.getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "vibe:musica").apply { setReferenceCounted(false); acquire(15 * 60_000L) } }.getOrNull()
        fix = scope.launch {
            try {
                while (wanted && song?.id == s.id && cur === old) {
                    var waited = 0
                    if (offline && !com.github.libretube.helpers.VOff.on) { app.tToast("A internet caiu. A música volta sozinha quando ela voltar"); while (offline && waited < 600 && wanted) { delay(1000); waited++ } }
                    if (offline || fixes >= TRIES.size) { VTrail.add("desistiu depois de $fixes tentativas"); drop(old); if (cur === old) cur = null; startMs = at; lost(); return@launch }
                    delay(TRIES[fixes++]); if (!wanted || song?.id != s.id || cur !== old) return@launch
                    streams.remove(from)
                    val d = try { deck(s, from, at, way(fixes - 1)) } catch (e: CancellationException) { throw e } catch (e: Exception) { VTrail.add("tentativa $fixes: ${e.javaClass.simpleName} ${e.message.orEmpty()}"); continue }
                    val ok = try { withTimeoutOrNull(if (fixes <= 3) 14_000 else 25_000) { while (d.p.playbackState != Player.STATE_READY) { if (d.p.playerError != null) return@withTimeoutOrNull false; delay(60) }; true } == true } catch (e: CancellationException) { drop(d); throw e }
                    if (!ok) { VTrail.add("tentativa $fixes: ${d.p.playerError?.errorCodeName ?: "demorou"} ${d.p.playerError?.cause?.message.orEmpty()}"); drop(d); continue }
                    if (song?.id != s.id || cur !== old) { drop(d); return@launch }
                    VTrail.add("voltou em ${at / 1000}s na tentativa $fixes"); loading = false; stuckAt = SystemClock.elapsedRealtime()
                    swap(d, wanted, 0L); image.follow(); bump(); save(); return@launch
                }
            } finally { runCatching { lock?.release() }; if (job?.isActive != true && (cur === old || cur == null)) { loading = false; bump() } }
        }
    }
    private fun lost() { loading = false; wanted = false; error = "Não deu pra continuar essa música. Confere a internet e toca no play"; app.tToast(error!!); save(); bump() }
    private val TRIES = listOf(0L, 1_000L, 2_000L, 4_000L, 8_000L, 12_000L, 20_000L, 30_000L)

    /** playing in name only: the point of the song doesn't move and nothing new comes. Looked at all the time while it plays */
    private var stuckAt = 0L; private var stuckPos = -1L; private var stuckGot = -1L
    private var fedAt = 0L; private var fedTo = -1L; private var fedOf: ExoPlayer? = null
    private fun moving(p: ExoPlayer, now: Long) {
        // the sound still plays, but what is kept is ending and nothing new comes: another way before it ends
        val c = cur; val got = p.bufferedPosition; val left = got - p.currentPosition
        if (p !== fedOf || got != fedTo || !wanted || offline || c == null || c.saved || left > 22_000) { fedOf = p; fedTo = got; fedAt = now }
        else if (now - fedAt > 6_000 && !fixing && early?.isActive != true && p.duration > 0 && got < p.duration - 3_000) { fedAt = now; detour(c.source, "parou de chegar") }
        val still = wanted && !loading && !atEnd && !fixing && p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && p.playbackState != Player.STATE_ENDED && !TDemo.quiet
        if (!still || p.currentPosition != stuckPos || p.playbackState == Player.STATE_BUFFERING && p.bufferedPosition != stuckGot) { stuckAt = now; stuckPos = p.currentPosition; stuckGot = p.bufferedPosition; return }
        if (early?.isActive != true && now - stuckAt > if (p.playbackState == Player.STATE_READY) 10_000 else 20_000) { stuckAt = now; recover(if (p.playerError != null) "erro calado" else if (p.playbackState == Player.STATE_READY) "som travado" else "esperando sem receber") }
    }

    private fun ended() {
        if (cur?.p?.playbackState != Player.STATE_ENDED) return
        // the sound ended long before the song: it was cut, it isn't the end
        cur?.let { c -> if (!TDemo.on && c.p.duration > 20_000 && c.p.currentPosition < c.p.duration - 6_000) { recover("acabou antes da hora"); return } }
        if (sleepAt < 0) { sleepAt = 0; stopAtEnd(); app.tToast("Dormir: música pausada"); return }
        if (repeat == 2) { cur?.p?.seekTo(0); cur?.p?.play(); return }
        next(auto = true)
    }

    /** crossfade stays off inside the clip and in an album played in order, where one song runs into the next */
    private fun fadeFor() = if (clipMode || inOrder || repeat == 2 || sleepAt < 0) 0L else V.crossfade * 1000L

    private fun upcoming(): Song? = when { repeat == 2 -> null; index < queue.size - 1 -> queue[index + 1]; repeat == 1 && queue.size > 1 -> queue[0]; else -> null }

    /** where the sound comes from and what it is, read from the sound itself; what it doesn't tell stays null */
    class Source(val from: String, val format: String?, val rate: String?, val bits: String?, val hertz: String?, val said: String) {
        val short get() = listOfNotNull(from, listOfNotNull(format?.substringBefore(","), rate ?: bits).joinToString(" ").ifEmpty { null }).joinToString(" · ")
    }
    fun source(): Source? {
        val d = cur ?: return null; val f = d.p.audioFormat
        val from = when { d.song.local -> "Arquivo do celular"; d.saved -> "Baixada"; d.source != d.song.id -> "Clipe do YouTube"; else -> "YouTube Music" }
        val none = androidx.media3.common.Format.NO_VALUE; val m = f?.sampleMimeType.orEmpty()
        val name = when { m == "audio/opus" -> "Opus"; m == "audio/mp4a-latm" -> "AAC"; m == "audio/flac" -> "FLAC, sem perda"; m == "audio/alac" -> "ALAC, sem perda"; m.startsWith("audio/mpeg") -> "MP3"; m == "audio/vorbis" -> "Vorbis"; m == "audio/raw" -> "WAV, sem perda"; "ac3" in m || "ac4" in m -> "Dolby"; else -> null }
        val whole = "sem perda" in name.orEmpty(); val dur = d.p.duration
        // a file of ours has nothing but the sound: its size over its length is the real average
        val real = if (d.bytes > 0 && dur > 1000) d.bytes * 8000 / dur else 0L
        val told = f?.let { if (it.averageBitrate != none) it.averageBitrate else it.bitrate }?.takeIf { it > 0 }?.toLong() ?: 0L
        val bps = if (whole) 0L else if (real > 0) real else told
        val bits = if (!whole) null else when (f?.pcmEncoding) { C.ENCODING_PCM_16BIT -> "16 bits"; C.ENCODING_PCM_24BIT -> "24 bits"; C.ENCODING_PCM_32BIT -> "32 bits"; else -> null }
        val hz = f?.sampleRate?.takeIf { it > 0 }?.let { (if (it % 1000 == 0) "${it / 1000}" else "%.1f".format(java.util.Locale.US, it / 1000f).replace(".", ",")) + " kHz" }
        val said = if (name == null) "O áudio não informou o formato nem a taxa. Por isso o Vibe não mostra número." else if (bps == 0L) "Lido do próprio áudio que está tocando." else if (real > 0) "Lido do próprio arquivo. A taxa é a média dele." else if (d.saved) "Lido do próprio arquivo que está tocando." else "Lido do próprio áudio que está tocando. A taxa é a que o YouTube informa."
        return Source(from, name, if (name != null && bps > 0) "${(bps + 500) / 1000} kbps" else null, bits, hz.takeIf { name != null }, said)
    }

    // ---------------- after a song starts ----------------
    private var countedFor: String? = null
    private fun after(s: Song) {
        startMs = 0
        keepGoing(s)
        side = scope.launch {
            if (s.local) { clip = null; clipMode = false; image.follow(); bump(); return@launch }
            launch {
                val c = clips[s.id] ?: try { Box(if (offline) null else MApi.clip(s)).also { clips[s.id] = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { Box(null) }
                clip = c.v
                if (clip != null && clipWanted == s.id) { clipWanted = null; clipMode = true }
                if (clip == null) clipMode = false // no clip: back to the music side without a word
                else if (clipMode) enterClip()
                image.follow(); bump()
            }
            launch { lyrics = MLib.savedLyrics(s.id) ?: if (offline) null else MApi.lyrics(s, if (s.sec > 0) s.sec else (duration / 1000).toInt(), own = true); bump() }
        }
    }
    private class Box(val v: Clip?)
    private val clips = HashMap<String, Box>()

    private fun tick() { handler.removeCallbacks(ticker); handler.post(ticker) }
    private val ticker = object : Runnable {
        private var lastSave = 0L
        override fun run() {
            val c = cur ?: return
            val now = SystemClock.elapsedRealtime()
            // the old song goes down while the new one comes up
            if (fading.isNotEmpty()) {
                fading.toList().forEach { (d, t) ->
                    val f = ((now - t).toFloat() / fadeMs).coerceIn(0f, 1f)
                    d.p.volume = 1f - f; c.p.volume = maxOf(c.p.volume, f)
                    if (f >= 1f) { fading.removeAll { it.first === d }; drop(d); c.p.volume = 1f }
                }
            } else if (c.p.volume < 1f) c.p.volume = 1f
            if (sleepAt > 0 && now >= sleepAt) { sleepAt = 0; pause(); app.tToast("Dormir: música pausada") }
            moving(c.p, now)
            val pos = c.p.currentPosition; val dur = c.p.duration
            if (c.p.isPlaying) {
                VStats.tick()
                if (countedFor != c.song.id && pos > 20_000) { countedFor = c.song.id; MLib.played(c.song); if (!VMix.uncounted(c.song.id)) { VStats.played(c.song); VMix.played(c.song) } }
                if (pos > 30_000 && dur > 0 && !TDemo.on && !c.song.local) TubioAccount.reportWatched(c.song.id, pos / 1000, dur / 1000, MLib.history)
                if (dur > 0 && !TDemo.on) {
                    val left = dur - pos; val fade = fadeFor()
                    val n = upcoming()
                    if (n != null && left < 40_000 + fade && readyFor != n.id && prep?.isActive != true && !(offline && !MLib.downloaded(n.id) && !n.local)) {
                        prep = scope.launch { try { val d = deck(n, n.id, 0); drop(ready); ready = d; readyFor = n.id } catch (e: CancellationException) { throw e } catch (e: Exception) { delay(8000) } }
                    }
                    if (n != null && readyFor == n.id && ready?.p?.playbackState == Player.STATE_READY && sleepAt >= 0 && left <= maxOf(fade, 60L)) next(auto = true)
                }
                if (now - lastSave > 5000) { lastSave = now; save() }
            }
            if (c.p.isPlaying || fading.isNotEmpty() || wanted) handler.postDelayed(this, if (fading.isNotEmpty()) 40 else 120)
        }
    }

    private fun save() { if (song != null && !TDemo.on) MLib.place = MPlace(queue.drop((index - 20).coerceAtLeast(0)).take(220), index.coerceAtMost(20), position, origin, inOrder, System.currentTimeMillis()) }

    /** "Continuar ouvindo": the queue and the point where this phone stopped */
    fun resumePlace() {
        if (song != null) { if (!playing) resume(); return }
        val p = MLib.place
        if (p.queue.isNotEmpty()) play(p.queue, p.index, p.origin, p.inOrder, p.ms)
    }

    // ---------------- Música | Clipe ----------------
    fun setClip(on: Boolean) {
        if (on == clipMode || on && clip == null) return
        clipMode = on
        if (on) enterClip()
        image.follow(); bump()
    }

    /** opened from a list of clips: it goes to the Clipe side as soon as the clip is known */
    fun wantClip() { if (clip != null) setClip(true) else clipWanted = song?.id }
    private var clipWanted: String? = null
    private var syncJob: Job? = null
    /** the clip has scenes the song doesn't: its own sound takes over at the same point and stays on both sides */
    private fun enterClip() {
        val c = clip ?: return; val s = song ?: return; val d = cur ?: return
        val secs = if (s.sec > 0) s.sec else (d.p.duration / 1000).toInt()
        if (clipSound || c.id == d.source || c.sec == 0 || abs(c.sec - secs) <= 2 || TDemo.on) return
        syncJob?.cancel()
        syncJob = scope.launch {
            val n = try { deck(s, c.id, position) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch }
            val ok = withTimeoutOrNull(15_000) { while (n.p.playbackState != Player.STATE_READY) { if (n.p.playerError != null) return@withTimeoutOrNull false; delay(20) }; true } == true
            if (!ok || !clipMode || song?.id != s.id) { drop(n); return@launch }
            n.p.seekTo(position)
            withTimeoutOrNull(3000) { while (n.p.playbackState != Player.STATE_READY) delay(10) }
            clipSound = true
            swap(n, wanted, 0L)
            // the song's lyrics don't fit this sound: only ones made for it are shown
            lyrics = MApi.lyrics(s, c.sec, own = false)
            image.follow(); bump()
        }
    }

    /** the picture: a loop of about 10 s behind the player, or the whole clip at the point of the sound */
    val image = Image()
    class Image {
        private var p: ExoPlayer? = null
        private var id: String? = null
        private var view: TextureView? = null
        private var job: Job? = null
        /** the first frame is on the screen */
        var shown = false; private set
        var size = VideoSize.UNKNOWN; private set

        fun attach(v: TextureView) { view = v; p?.setVideoTextureView(v); follow() }
        fun detach(v: TextureView) { if (view === v) { view = null; release() } }
        fun release() { job?.cancel(); p?.release(); p = null; id = null; if (shown) { shown = false; bump() } }
        fun pause() { p?.pause() }

        /** the loop is short and fills the screen: the best there is. The whole clip is shown small: 1080p, or 720p outside the Wi-Fi */
        private fun quality(v: ExoPlayer) {
            val (w, h) = if (NetworkHelper.isNetworkMetered(app)) 1280 to 720 else 1920 to 1080
            v.trackSelectionParameters = v.trackSelectionParameters.buildUpon().setMaxVideoSize(w, h).clearViewportSizeConstraints().setForceHighestSupportedBitrate(true).build()
        }

        private fun allowed(): Boolean = view != null && if (clipMode) clip != null && !offline else V.back < 2

        /** brings the picture to where it should be; called whenever the song, the side, the point or play/pause change */
        fun follow() {
            job?.cancel()
            val c = clip; val now = song
            if (now == null || !allowed()) { if (p != null) release(); return }
            if (!clipMode) { loop(now, c); return }
            c ?: return
            job = scope.launch {
                if (id != c.id) {
                    release0()
                    val st = if (TDemo.on) null else try { load(c.id) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch }
                    val n = build(true); quality(n)
                    try { n.source(c.id, st, null, MediaMetadata.EMPTY) } catch (e: Exception) { n.release(); return@launch }
                    n.addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() { if (!shown) { shown = true; bump() } }
                        override fun onVideoSizeChanged(s: VideoSize) { size = s; bump() }
                    })
                    view?.let { n.setVideoTextureView(it) }
                    n.seekTo(Mus.position); n.prepare()
                    p = n; id = c.id
                }
                val v = p ?: return@launch; quality(v)
                // same point as the sound: aim a little ahead, wait there and start together
                var ahead = 1200L
                while (clipMode) {
                    if (!wanted || !playing) {
                        v.pause()
                        if (!wanted && abs(v.currentPosition - Mus.position) > 400) v.seekTo(Mus.position)
                        delay(150); continue
                    }
                    if (TDemo.on) { v.play(); delay(500); continue }
                    if (v.isPlaying && abs(v.currentPosition - Mus.position) < 180) { delay(700); continue }
                    val target = Mus.position + ahead
                    v.pause(); v.seekTo(target)
                    val ok = withTimeoutOrNull(12_000) { while (v.playbackState != Player.STATE_READY) { if (v.playerError != null) return@withTimeoutOrNull false; delay(15) }; true } == true
                    if (!ok) { if (v.playerError != null) { release0(); return@launch }; continue }
                    if (Mus.position > target + 40) { ahead = (ahead + 1000).coerceAtMost(6000); continue }
                    while (Mus.position < target - 25 && playing) delay(8)
                    if (playing) v.play()
                    delay(900)
                }
            }
        }
        /** the loop of the song: plays from the phone; one that isn't there yet is made while the cover shows */
        private fun loop(s: Song, c: Clip?) {
            val f = VLoop.file(s.id)
            VLoop.watch = { bump() }
            if (f == null) { if (p != null) release(); if (c != null) VLoop.want(s.id, c) { if (song?.id == s.id && VLoop.file(s.id) != null) { follow(); bump() } }; ahead(c == null && s.id !in clips); return }
            if (id != "l:" + s.id) {
                release0(); val n = build(true)
                n.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { if (!shown) { shown = true; bump() } }
                    override fun onVideoSizeChanged(s: VideoSize) { size = s; bump() }
                    // a broken file is made again the next time
                    override fun onPlayerError(e: PlaybackException) { f.delete(); release() }
                })
                view?.let { n.setVideoTextureView(it) }
                n.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(f))); n.repeatMode = Player.REPEAT_MODE_ONE; n.prepare(); p = n; id = "l:" + s.id
            }
            p?.playWhenReady = wanted; ahead(false)
        }
        /** the loop of the next song is made before it comes */
        private var aheadOf: String? = null
        private fun ahead(wait: Boolean) {
            val n = upcoming() ?: return; if (wait || n.local || aheadOf == n.id || !VLoop.may() || TDemo.on) return
            aheadOf = n.id; val now = song?.id
            scope.launch {
                delay(6_000); if (song?.id != now || view == null) { if (aheadOf == n.id) aheadOf = null; return@launch }
                val c = clips[n.id] ?: try { Box(MApi.clip(n)).also { clips[n.id] = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch }
                c.v?.let { VLoop.want(n.id, it) { if (song?.id == n.id) { follow(); bump() } } }
            }
        }
        private fun release0() { p?.release(); p = null; id = null; if (shown) { shown = false; bump() } }
    }

    /** taken away with the notification or by closing the mini player */
    fun stop() { fix?.cancel();
        save(); wanted = false; loading = false
        job?.cancel(); side?.cancel(); prep?.cancel(); syncJob?.cancel(); image.release(); endFades()
        drop(ready); ready = null; readyFor = null; drop(cur); cur = null
        queue = emptyList(); plain = emptyList(); index = 0; clip = null; lyrics = null; clipMode = false; error = null; atEnd = false
        similar = emptySet()
        service?.let { if (Now.pod) it.attach() else { it.detach(); it.stopSelf() } }
        bump()
    }
}
