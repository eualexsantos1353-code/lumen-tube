package com.github.libretube.player

import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.api.obj.Streams
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.player.parser.UmpParser
import com.github.libretube.ui.tubio.tToast
import com.google.protobuf.ByteString
import misc.Common.FormatId
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import video_streaming.BufferedRangeOuterClass.BufferedRange
import video_streaming.ClientAbrStateOuterClass.ClientAbrState
import video_streaming.LiveMetadataOuterClass.LiveMetadata
import video_streaming.MediaHeaderOuterClass.MediaHeader
import video_streaming.NextRequestPolicyOuterClass.NextRequestPolicy
import video_streaming.PlaybackCookieOuterClass.PlaybackCookie
import video_streaming.SabrContextSendingPolicyOuterClass.SabrContextSendingPolicy
import video_streaming.SabrContextUpdateOuterClass.SabrContextUpdate
import video_streaming.SabrErrorOuterClass.SabrError
import video_streaming.SabrRedirectOuterClass.SabrRedirect
import video_streaming.SabrSeekOuterClass.SabrSeek
import video_streaming.StreamProtectionStatusOuterClass.StreamProtectionStatus
import video_streaming.StreamerContextOuterClass.StreamerContext
import video_streaming.TimeRangeOuterClass.TimeRange
import video_streaming.UmpPartId.UMPPartId
import video_streaming.VideoPlaybackAbrRequestOuterClass.VideoPlaybackAbrRequest
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * VIBE: live streams. Since 11/2026 YouTube gives the TV app no list (HLS/DASH) of a live stream, only its SABR server: each
 * request says which moment is wanted and brings the next pieces of the picture or of the sound.
 *
 * [Session] asks for both, each in its own thread, from a few seconds behind the live moment; [Source] hands the pieces to the
 * player one after the other and [Pieces] opens them. Only mp4 (H.264 + AAC), which every live stream has, up to 1080p.
 */
@OptIn(UnstableApi::class)
object VLive {
    private const val TAG = "VibeLive"
    private val PROTO = "application/x-protobuf".toMediaType()
    private const val VIDEO = 0
    private const val AUDIO = 1
    /** nothing new for this long: ask YouTube again (new address, or the live is over) */
    private const val QUIET_MS = 14_000L
    /** how far behind the live moment we stay: what is kept in hand for when the connection fails */
    private const val BEHIND_MS = 20_000L

    /** what happened in the last lives, for the reason the user can copy: only words and times */
    private val story = java.util.ArrayDeque<String>()
    fun note(t: String) { Log.i(TAG, t); synchronized(story) { story.add(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()) + " " + t.take(90)); while (story.size > 14) story.poll() } }
    fun told() = synchronized(story) { story.joinToString("; ") }

    fun source(videoId: String, s: Streams, item: MediaItem, maxHeight: Int): MediaSource =
        ProgressiveMediaSource.Factory({ Source { Session(videoId, s, maxHeight) } }, ExtractorsFactory { arrayOf(Pieces()) })
            .setLoadErrorHandlingPolicy(androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1)).createMediaSource(item)

    /** can [s] be played from here? */
    fun can(s: Streams) = s.isLive && s.liveSeconds != null && s.serverAbrStreamingUrl != null && s.videoPlaybackUstreamerConfig != null &&
        s.videoStreams.isNotEmpty() && s.audioStreams.isNotEmpty()

    // ---------------- going back and choosing the picture: the live opens again at another moment ----------------
    /** the live the choices below are about */
    @Volatile var of: String? = null; private set
    /** how far behind the live moment it opens, besides the usual margin */
    @Volatile var behind = 0L; private set
    /** the most lines the user wants; 0 = what the connection allows */
    @Volatile var lines = 0; private set
    @Volatile var heights: List<Int> = emptyList(); private set
    /** the live moment, the oldest one that can still be seen and where it was opened, in the time of the server */
    @Volatile private var headAt = 0L; @Volatile private var headSeen = 0L; @Volatile private var oldest = 0L; @Volatile private var openedAt = 0L
    /** opens again; set by the service that plays */
    var reload: (() -> Unit)? = null; var where: (() -> Long)? = null
    fun begin(id: String, s: Streams) { if (of != id) { of = id; behind = 0; lines = 0; headAt = 0; oldest = 0; openedAt = 0 }; heights = s.videoStreams.mapNotNull { v -> min(v.height ?: 0, v.width ?: Int.MAX_VALUE).takeIf { it > 0 } }.distinct().sortedDescending() }
    fun end() { of = null; reload = null; where = null }
    /** how far behind it is right now, also counting the pauses */
    fun late(): Long { val at = where?.invoke() ?: return behind; if (headAt == 0L || openedAt == 0L) return behind
        return (headAt + (android.os.SystemClock.elapsedRealtime() - headSeen) - (openedAt + (at - 1000).coerceAtLeast(0)) - BEHIND_MS).coerceAtLeast(0) }
    /** the most it can go back; 0 = this channel doesn't let */
    fun reach() = if (headAt == 0L) 0L else (headAt - oldest - BEHIND_MS).coerceAtLeast(0)
    private val hand = android.os.Handler(android.os.Looper.getMainLooper()); private val again = Runnable { reload?.invoke() }
    /** moves [ms] in the live (less than 0 = back); false = nothing live is playing here. Touches in a row count as one */
    fun move(ms: Long, c: android.content.Context): Boolean { if (reload == null || of == null) return false; go((if (hand.hasCallbacks(again)) behind else late()) - ms, c); return true }
    fun go(to: Long, c: android.content.Context) {
        val r = reach(); if (to > 0 && r < 15_000) { c.tToast("Esse ao vivo não deixa voltar"); return }
        behind = to.coerceIn(0, r); if (behind < 5_000) behind = 0
        c.tToast(if (behind == 0L) "Ao vivo" else say(behind) + " atrás do ao vivo"); note("moveu pra ${behind / 1000}s atrás"); hand.removeCallbacks(again); hand.postDelayed(again, 550)
    }
    fun say(ms: Long): String { val s = ms / 1000; return if (s < 60) "$s s" else if (s < 3600) "${s / 60} min" + (if (s < 600 && s % 60 >= 10) " ${s % 60} s" else "") else "${s / 3600} h ${s % 3600 / 60} min" }
    fun quality(h: Int) { behind = late().let { if (it < 5_000) 0 else it }; lines = h; note("qualidade pedida $h"); reload?.invoke() }

    class Piece(val track: Int, val data: ByteArray, val endMs: Long)
    private class Failed(m: String) : IOException("SABR ao vivo: $m")

    // ---------------------------------------------------------------------------------------------------------------- asking
    class Session(private val videoId: String, s: Streams, maxHeight: Int) {
        private val http = OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).connectTimeout(6, TimeUnit.SECONDS).readTimeout(7, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
        private val segMs = (s.liveSeconds ?: 5).coerceIn(1, 15) * 1000L
        @Volatile private var url = s.serverAbrStreamingUrl!!
        @Volatile private var config: ByteString = decode(s.videoPlaybackUstreamerConfig!!)
        @Volatile private var epoch = 0
        private var renewedAt = 0L; private var renews = 0
        /** pieces received so far, to know if the last new address was any good */
        private val came = java.util.concurrent.atomic.AtomicInteger(); private var cameAt = -1
        @Volatile private var closed = false
        /** where to start, told by the server with the first answer */
        private val start = CompletableFuture<Long>()

        /** best first, one per height */
        private val videos = s.videoStreams.filter { min(it.height ?: 0, it.width ?: Int.MAX_VALUE) <= maxHeight }.ifEmpty { listOf(s.videoStreams.minBy { it.height ?: 0 }) }
            .sortedWith(compareByDescending<PipedStream> { it.height ?: 0 }.thenByDescending { it.fps ?: 0 }.thenByDescending { it.bitrate ?: 0 }).distinctBy { it.height }
        private val audio = s.audioStreams.let { l -> l.filter { it.audioTrackType == "ORIGINAL" }.ifEmpty { l } }.maxBy { (it.bitrate ?: 0) - if (it.isDrc == true) 10_000_000 else 0 }
        private val tracks = arrayOf(Track(VIDEO, videos), Track(AUDIO, listOf(audio)))

        init { tracks.forEach { t -> Thread({ t.run() }, "vibe-live-${t.type}").apply { isDaemon = true; t.thread = this }.start() } }

        fun close() { if (closed) return; closed = true; tracks.forEach { it.call?.cancel(); it.thread?.interrupt() } }

        /** the next piece, the oldest of the two; null = the live is over */
        fun next(): Piece? {
            while (true) {
                val v = tracks[VIDEO]; val a = tracks[AUDIO]
                val t = if (a.givenMs <= v.givenMs) a else v
                val p = t.ready.poll(250, TimeUnit.MILLISECONDS)
                if (p != null) { t.room.release(); t.givenMs = p.endMs; return p }
                (tracks[AUDIO].failure ?: tracks[VIDEO].failure)?.let { throw it }
                if (t.over && t.ready.isEmpty()) return null
                if (closed) throw InterruptedIOException()
            }
        }

        private fun decode(c: String) = ByteString.copyFrom(Base64.decode(c, Base64.URL_SAFE))

        /**
         * The address stopped working, asked for a proof, or went quiet: a new one, once for both tracks, and the picture goes on
         * from where it was. As many times as needed in a long live; it only gives up after several in a row that bring nothing.
         */
        @Synchronized private fun renew(seen: Int, why: String) {
            if (epoch != seen) return
            while (true) {
                if (closed) throw InterruptedIOException()
                if (came.get() != cameAt) { cameAt = came.get(); renews = 0 }
                if (renews >= 5) throw Failed("$why, 5 endereços novos sem resposta")
                val wait = longArrayOf(0, 1_000, 2_500, 5_000, 8_000)[renews++]
                Thread.sleep(max(wait, min(3_000L, renewedAt + 3_000 - System.currentTimeMillis()))); renewedAt = System.currentTimeMillis(); note("endereço novo: $why")
                val r = runCatching { fresh() }.getOrElse { if (it is InterruptedException) throw it; note("sem endereço: ${it.message?.take(70)}"); null } ?: continue
                if (!r.live) throw Over()
                if (r.url == null || r.config == null) throw Failed("$why, renovar sem endereço")
                url = r.url; config = decode(r.config); epoch++; return
            }
        }
        private class Fresh(val url: String?, val config: String?, val live: Boolean)
        private fun fresh(): Fresh {
            if (com.github.libretube.ui.tubio.TDemo.on) return com.github.libretube.ui.tubio.TDemo.streams(videoId).let { Fresh(it.serverAbrStreamingUrl, it.videoPlaybackUstreamerConfig, true) }
            val r = TubioAccount.tvPlayer(videoId)
            return Fresh(TubioAccount.sabrUrl(r), TubioAccount.ustreamerConfig(r), r.optBoolean("_tubioLive"))
        }

        private inner class Track(val type: Int, val formats: List<PipedStream>) {
            var thread: Thread? = null
            @Volatile var call: Call? = null
            @Volatile var failure: IOException? = null
            @Volatile var over = false
            @Volatile var givenMs = Long.MIN_VALUE
            val ready = LinkedBlockingQueue<Piece>()
            val room = java.util.concurrent.Semaphore(max(6, (30_000 / segMs).toInt()))

            private var level = 0
            private val now get() = formats[level]
            private var myEpoch = 0; private var myUrl: String? = null; private var rn = 0
            private var cookie: PlaybackCookie? = null
            private val contexts = HashMap<Int, StreamerContext.SabrContext>(); private val active = HashSet<Int>()
            private var backoff = 0L
            /** formats whose opening part already came */
            private val opened = HashSet<Int>()
            private val opening = HashMap<Int, ByteArray>()
            private var openingGiven = -1

            private var lastSeq = -1L; private var lastStart = 0L; private var lastEnd = 0L; private var lastFormat: FormatId? = null
            private var jump: Long? = null
            private var slow = 0; private var fast = 0

            fun run() {
                try { work() } catch (e: Over) { note("${name()}: o ao vivo terminou"); over = true; if (type == AUDIO) start.completeExceptionally(e) } catch (e: Exception) {
                    if (!closed) { note("${name()} parou: ${e.message}"); failure = e as? IOException ?: Failed("${e.javaClass.simpleName} ${e.message?.take(80)}") }
                    if (type == AUDIO) start.completeExceptionally(e)
                }
            }
            private fun name() = if (type == VIDEO) "imagem" else "som"
            private fun nap(ms: Long) { if (closed) throw InterruptedIOException(); Thread.sleep(ms) }

            private fun work() {
                if (type == AUDIO) start.complete(head())
                var want = try { start.get(60, TimeUnit.SECONDS) } catch (e: java.util.concurrent.ExecutionException) { throw Failed("sem posição") }
                var nudge = 0L; var quiet = System.currentTimeMillis(); var errors = 0; var jumps = 0
                while (!closed) {
                    room.acquire()
                    var got = 0L; var news = 0
                    try {
                        val r = ask(want + nudge); errors = 0
                        val j = jump; jump = null
                        if (j != null) { want = j; lastSeq = -1; lastFormat = null; nudge = 0 }
                        for (g in r.sortedBy { it.seq }) {
                            if (g.seq <= lastSeq) continue
                            lastSeq = g.seq; lastStart = g.start; lastEnd = g.start + g.ms; lastFormat = g.format; got += g.ms
                            if (news++ > 0) room.acquire()
                            ready.put(Piece(type, body(g), lastEnd)); came.incrementAndGet()
                        }
                        // sent to another moment with nothing in it: go there; sent around in circles: start over with a new address
                        if (j != null && news == 0 && ++jumps > 4) { jumps = 0; note("${name()}: mandado de um lado pro outro"); throw Gone(myEpoch, "posição recusada") }
                        if (System.currentTimeMillis() - quiet > QUIET_MS && news == 0) { quiet = System.currentTimeMillis(); throw Gone(myEpoch, "sem pedaço novo") }
                    } catch (e: Gone) { room.release(); renew(e.epoch, "${name()}, ${e.message.orEmpty()}"); continue }
                    catch (e: Failed) { throw e }
                    catch (e: IOException) {
                        room.release(); if (closed || e is Over) throw e
                        note("${name()}: ${e.message?.take(50) ?: e.javaClass.simpleName}")
                        // a call that hangs says the address is bad sooner than the clock does
                        errors += if (e is InterruptedIOException) 2 else 1
                        if (errors >= 3) { errors = 0; quiet = System.currentTimeMillis(); if (type == VIDEO) lower(); renew(epoch, "${name()} sem resposta"); continue }
                        nap(400L * errors); continue
                    }
                    if (news > 0) {
                        quiet = System.currentTimeMillis(); nudge = 0; jumps = 0; want = lastEnd
                        if (type == VIDEO) adapt(took, got)
                        if (backoff in 1..200) nap(backoff)
                    } else {
                        room.release()
                        // the next piece doesn't exist yet, or the moment asked for fell in the one we already have
                        if (lastSeq >= 0) nudge = min(nudge + 100, segMs / 2)
                        nap(if (backoff > 0) min(backoff, 5000L) else max(250L, segMs / 4))
                    }
                    backoff = 0
                }
            }

            /** only the time of the bytes: near the live moment the server holds the answer until the piece exists */
            private var took = 0L
            private fun lower() { if (level < formats.size - 1) { level++; slow = 0; fast = 0; note("qualidade ${now.height}") } }
            /** the connection can't keep up (and we are falling behind): one quality less. Long time with plenty to spare: one more */
            private fun adapt(took: Long, got: Long) {
                val behind = (meta?.takeIf { it.hasHeadTimeMs() }?.headTimeMs ?: Long.MAX_VALUE) - lastEnd
                if (took > got * 0.9 && behind > segMs * 5 / 2) { fast = 0; if (++slow >= 2) lower() }
                else if (took < got * 0.3) { slow = 0; if (++fast >= max(12L, 90_000 / segMs) && level > 0) { level--; fast = 0; note("qualidade ${now.height}") } }
                else { slow = 0; fast = 0 }
            }

            /** first answer: how far the live is. We start a bit before, so that there is something to keep playing with */
            private fun head(): Long {
                var tries = 0
                while (true) {
                    try {
                        jump = null; ask(0)
                        val m = meta
                        if (m != null && m.hasHeadTimeMs()) {
                            val first = if (m.hasMinSeekableTimeTicks() && m.minSeekableTimescale > 0) m.minSeekableTimeTicks * 1000 / m.minSeekableTimescale else 0L
                            jump = null; headAt = m.headTimeMs; headSeen = android.os.SystemClock.elapsedRealtime(); oldest = first
                            return max(first, m.headTimeMs - max(BEHIND_MS, segMs * 4) - behind).also { openedAt = it }
                        }
                    } catch (e: Gone) { renew(e.epoch, e.message.orEmpty()) }
                    catch (e: Failed) { throw e }
                    catch (e: IOException) { if (e is Over) throw e; if (closed || tries >= 4) throw Failed("começo: ${e.message?.take(60) ?: e.javaClass.simpleName}") }
                    if (++tries > 5) throw Failed("começo sem posição")
                    nap(if (backoff > 0) min(backoff, 5000L) else 400); backoff = 0
                }
            }
            private var meta: LiveMetadata? = null

            private fun id(p: PipedStream) = FormatId.newBuilder().setItag(p.itag!!).apply {
                // a live stream's formats usually have no date: a made up one is a format the server doesn't know
                p.lastModified?.takeIf { it > 0 }?.let { setLastModified(it) }; p.xtags?.takeIf { it.isNotEmpty() }?.let { setXtags(it) }
            }.build()

            private fun ask(at: Long): List<Got> {
                val e = epoch; if (e != myEpoch) { myEpoch = e; myUrl = null; cookie = null; contexts.clear(); active.clear(); opened.clear() }
                val mine = id(now); val other = id(tracks[1 - type].let { if (it === this) error("") else it.now })
                val state = ClientAbrState.newBuilder().setSabrForceMaxNetworkInterruptionDurationMs(0).setPlaybackRate(1f).setPlayerTimeMs(at).setClientViewportIsFlexible(false)
                    .setBandwidthEstimate((now.bitrate ?: 1_000_000).toLong()).setDrcEnabled(now.isDrc == true).setEnabledTrackTypesBitfield(if (type == VIDEO) 2 else 1)
                if (type == VIDEO) state.setStickyResolution(now.height ?: 720).setLastManualSelectedResolution(now.height ?: 720)
                else now.audioTrackId?.takeIf { it.isNotEmpty() }?.let { state.setAudioTrackId(it) }
                val req = VideoPlaybackAbrRequest.newBuilder().setClientAbrState(state).setVideoPlaybackUstreamerConfig(config)
                    .addPreferredVideoFormatIds(if (type == VIDEO) mine else other).addPreferredAudioFormatIds(if (type == VIDEO) other else mine)
                    // the other track counts as complete, so that only ours comes
                    .addSelectedFormatIds(other).addBufferedRanges(range(other, 0, Int.MAX_VALUE, 0, Int.MAX_VALUE.toLong()))
                if (mine.itag in opened) req.addSelectedFormatIds(mine)
                lastFormat?.let { req.addBufferedRanges(range(it, lastSeq.toInt(), lastSeq.toInt(), lastStart, lastEnd - lastStart)) }
                req.setStreamerContext(StreamerContext.newBuilder()
                    .setClientInfo(StreamerContext.ClientInfo.newBuilder().setClientName(7).setClientVersion(TubioAccount.TV_CLIENT_VERSION))
                    .addAllSabrContexts(active.mapNotNull { contexts[it] }).addAllUnsentSabrContexts(contexts.keys.filter { it !in active })
                    .apply { cookie?.let { setPlaybackCookie(it.toByteString()) } })
                val base = myUrl ?: url
                val c = http.newCall(Request.Builder().url("$base&rn=${rn++}&ump=1&srfvp=1&alr=yes").header("User-Agent", TubioAccount.TV_UA).header("Accept", "application/vnd.yt-ump")
                    .header("Accept-Encoding", "identity").header("Origin", "https://www.youtube.com").header("Referer", "https://www.youtube.com/").post(req.build().toByteArray().toRequestBody(PROTO)).build())
                call = c; if (closed) throw InterruptedIOException()
                val data = c.execute().use { r ->
                    if (r.code == 403 || r.code == 410 || r.code == 404) throw Gone(e, "HTTP ${r.code}")
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val t0 = System.currentTimeMillis(); r.body.bytes().also { took = System.currentTimeMillis() - t0 }
                }
                return read(data, e, mine.itag)
            }
            private fun range(f: FormatId, a: Int, b: Int, startMs: Long, ms: Long) = BufferedRange.newBuilder().setFormatId(f).setStartSegmentIndex(a).setEndSegmentIndex(b).setStartTimeMs(startMs).setDurationMs(ms)
                .setTimeRange(TimeRange.newBuilder().setTimescale(1000).setStartTicks(startMs).setDurationTicks(ms)).build()

            private fun read(data: ByteArray, e: Int, itag: Int): List<Got> {
                val parts = UmpParser(data); val open = HashMap<Int, Got>(); val out = ArrayList<Got>()
                while (true) {
                    val p = parts.readPart() ?: break
                    when (p.type) {
                        UMPPartId.LIVE_METADATA -> { meta = LiveMetadata.parseFrom(p.data); meta?.takeIf { it.hasHeadTimeMs() && it.headTimeMs > headAt && headAt > 0 }?.let { headAt = it.headTimeMs; headSeen = android.os.SystemClock.elapsedRealtime() } }
                        UMPPartId.MEDIA_HEADER -> { val h = MediaHeader.parseFrom(p.data)
                            if (h.hasCompressionAlgorithm() && h.compressionAlgorithm.number != 0) throw Failed("pedaço comprimido")
                            open.remove(h.headerId); val f = if (h.hasFormatId()) h.formatId else FormatId.newBuilder().setItag(h.itag).build()
                            if (f.itag == itag) {
                                val tr = h.timeRange; val ok = h.hasTimeRange() && tr.timescale > 0
                                val st = if (h.hasStartMs()) h.startMs else if (ok && tr.hasStartTicks()) tr.startTicks * 1000 / tr.timescale else lastEnd
                                // the header of a live piece usually has no length: a little less than the promised one
                                val ms = if (h.hasDurationMs() && h.durationMs > 0) h.durationMs else if (ok && tr.durationTicks > 0) tr.durationTicks * 1000 / tr.timescale else segMs - 100
                                open[h.headerId] = Got(h.sequenceNumber, st, ms, f, h.isInitSeg)
                            } }
                        UMPPartId.MEDIA -> { val b = UmpParser(p.data); val i = b.readVarint()?.toInt() ?: continue; open[i]?.data?.write(b.data()) }
                        UMPPartId.MEDIA_END -> { val i = UmpParser(p.data).readVarint()?.toInt() ?: continue
                            open.remove(i)?.let { g -> if (g.data.size() > 0) { opened += itag; if (g.init) { opening[itag] = g.data.toByteArray(); openingGiven = -1 } else out += g } } }
                        UMPPartId.NEXT_REQUEST_POLICY -> { val n = NextRequestPolicy.parseFrom(p.data); backoff = n.backoffTimeMs.toLong(); if (n.hasPlaybackCookie()) cookie = n.playbackCookie }
                        UMPPartId.SABR_REDIRECT -> SabrRedirect.parseFrom(p.data).url.takeIf { it.startsWith("http") }?.let { myUrl = it }
                        UMPPartId.SABR_SEEK -> { val k = SabrSeek.parseFrom(p.data); if (k.hasSeekMediaTime() && k.seekMediaTimescale > 0) jump = k.seekMediaTime * 1000 / k.seekMediaTimescale }
                        UMPPartId.SABR_CONTEXT_UPDATE -> { val u = SabrContextUpdate.parseFrom(p.data)
                            if (!(u.writePolicy == SabrContextUpdate.SabrContextWritePolicy.KEEP_EXISTING && u.type in contexts)) { if (u.sendByDefault) active += u.type; contexts[u.type] = StreamerContext.SabrContext.newBuilder().setType(u.type).setValue(u.value).build() } }
                        UMPPartId.SABR_CONTEXT_SENDING_POLICY -> { val u = SabrContextSendingPolicy.parseFrom(p.data); active += u.startPolicyList; active -= u.stopPolicyList.toSet(); u.discardPolicyList.forEach { contexts.remove(it) } }
                        UMPPartId.RELOAD_PLAYER_RESPONSE -> throw Gone(e, "recarregar")
                        UMPPartId.STREAM_PROTECTION_STATUS -> if (StreamProtectionStatus.parseFrom(p.data).status == 3) throw Gone(e, "prova pedida")
                        UMPPartId.SABR_ERROR -> { val x = SabrError.parseFrom(p.data); throw Gone(e, "erro ${x.type} ${x.code}") }
                        else -> {}
                    }
                }
                return out
            }

            /** what the player gets: the opening part when it changed, then the piece without the boxes that aren't media */
            private fun body(g: Got): ByteArray {
                val out = ByteArrayOutputStream(g.data.size() + 2048); val itag = g.format.itag
                opening[itag]?.takeIf { openingGiven != itag }?.let { boxes(it, out); openingGiven = itag }
                boxes(g.data.toByteArray(), out); return out.toByteArray()
            }
        }
        private class Got(val seq: Long, val start: Long, val ms: Long, val format: FormatId, val init: Boolean) { val data = ByteArrayOutputStream() }
        private class Gone(val epoch: Int, m: String) : IOException(m)
        private class Over : IOException("terminou")
    }

    private val MEDIA_BOXES = setOf("ftyp", "moov", "moof", "mdat")
    /** an index ("sidx") inside a piece would make the player take that piece for the whole stream */
    private fun boxes(b: ByteArray, out: ByteArrayOutputStream) {
        var i = 0
        fun int(o: Int) = (b[o].toInt() and 255 shl 24) or (b[o + 1].toInt() and 255 shl 16) or (b[o + 2].toInt() and 255 shl 8) or (b[o + 3].toInt() and 255)
        while (i + 8 <= b.size) {
            var n = int(i).toLong() and 0xFFFFFFFFL
            if (n == 1L && i + 16 <= b.size) n = (int(i + 8).toLong() shl 32) or (int(i + 12).toLong() and 0xFFFFFFFFL)
            if (n == 0L) n = (b.size - i).toLong()
            if (n < 8 || i + n > b.size) throw IOException("pedaço cortado")
            if (String(b, i + 4, 4, Charsets.ISO_8859_1) in MEDIA_BOXES) out.write(b, i, n.toInt())
            i += n.toInt()
        }
    }

    // ---------------------------------------------------------------------------------------------------------------- handing over
    /** the pieces in a row: 1 byte with the track, 4 with the size, the piece */
    private class Source(private val make: () -> Session) : BaseDataSource(true) {
        private var s: Session? = null; private var spec: DataSpec? = null; private var buf = ByteArray(0); private var at = 0
        override fun open(dataSpec: DataSpec): Long { transferInitializing(dataSpec); spec = dataSpec; buf = ByteArray(0); at = 0; s = make(); transferStarted(dataSpec); return C.LENGTH_UNSET.toLong() }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (at >= buf.size) {
                val p = (try { s!!.next() } catch (e: InterruptedException) { throw InterruptedIOException() }) ?: return C.RESULT_END_OF_INPUT
                val n = p.data.size; buf = ByteArray(n + 5); buf[0] = p.track.toByte(); for (k in 0..3) buf[1 + k] = (n shr (24 - 8 * k)).toByte()
                System.arraycopy(p.data, 0, buf, 5, n); at = 0
            }
            val n = min(length, buf.size - at); System.arraycopy(buf, at, buffer, offset, n); at += n; bytesTransferred(n); return n
        }
        override fun getUri(): Uri? = spec?.uri
        override fun close() { s?.close(); if (s != null) { s = null; transferEnded() } }
    }

    // ---------------------------------------------------------------------------------------------------------------- opening
    /** one mp4 reader for the picture and one for the sound, with the same clock: the first sample of the live becomes second 1 */
    private class Pieces : Extractor {
        private lateinit var out: ExtractorOutput; private var ended = 0; private var mapped = false
        private val clock = TimestampAdjuster(1_000_000); private val pos = LongArray(2); private val head = ByteArray(5); private val hold = PositionHolder()
        private val readers = Array(2) { FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED, 0, clock, null, emptyList(), null) }

        override fun sniff(input: ExtractorInput) = true
        override fun init(output: ExtractorOutput) {
            out = output
            readers.forEachIndexed { i, r -> r.init(object : ExtractorOutput {
                private var done = false
                override fun track(id: Int, type: Int): TrackOutput = out.track(i * 100 + id, type)
                override fun endTracks() { if (!done) { done = true; if (++ended == 2) out.endTracks() } }
                override fun seekMap(seekMap: SeekMap) { map() }
            }) }
        }
        private fun map() { if (!mapped) { mapped = true; out.seekMap(SeekMap.Unseekable(C.TIME_UNSET)) } }
        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
            if (!input.readFully(head, 0, 5, true)) return Extractor.RESULT_END_OF_INPUT
            val i = head[0].toInt(); val n = (head[1].toInt() and 255 shl 24) or (head[2].toInt() and 255 shl 16) or (head[3].toInt() and 255 shl 8) or (head[4].toInt() and 255)
            if (i !in 0..1 || n < 0 || n > 200_000_000) throw ParserException.createForMalformedContainer("pedaço $i $n", null)
            val b = ByteArray(n); input.readFully(b, 0, n)
            var at = 0
            val reader = DataReader { t, o, l -> if (at >= n) C.RESULT_END_OF_INPUT else min(l, n - at).also { k -> System.arraycopy(b, at, t, o, k); at += k } }
            val inp = DefaultExtractorInput(reader, pos[i], pos[i] + n)
            try { while (readers[i].read(inp, hold) == Extractor.RESULT_CONTINUE) Unit } catch (e: EOFException) { throw ParserException.createForMalformedContainer("pedaço incompleto", e) }
            pos[i] += n; map()
            return Extractor.RESULT_CONTINUE
        }
        override fun seek(position: Long, timeUs: Long) { clock.reset(1_000_000); pos.fill(0); readers.forEach { it.seek(0, 0) } }
        override fun release() { readers.forEach { it.release() } }
    }
}
