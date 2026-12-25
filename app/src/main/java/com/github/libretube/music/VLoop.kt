package com.github.libretube.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.FaceDetector
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.obj.PreviewFrames
import com.github.libretube.api.obj.Streams
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.tubio.TDemo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * VIBE: the loop behind the music. A calm part of the clip is chosen by looking at the small pictures of its time bar, played once
 * out of sight and kept as a file of about 6 seconds whose end already melts into its beginning. After that it plays from the
 * phone, without internet.
 */
object VLoop {
    private const val TAG = "VibeLoop"
    private const val MAX = 300_000_000L
    private val app: Context get() = LibreTubeApp.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http by lazy { OkHttpClient.Builder().addInterceptor(com.github.libretube.helpers.VOff.gate).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build() }
    private val dir get() = File(app.filesDir, "loops").apply { mkdirs() }
    private val prefs by lazy { app.getSharedPreferences("vibe_loops", Context.MODE_PRIVATE) }
    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun at(id: String) = File(dir, safe(id) + ".mp4")

    fun file(id: String): File? = at(id).takeIf { it.length() > 10_000 }?.also { it.setLastModified(System.currentTimeMillis()) }
    fun bytes() = dir.listFiles().orEmpty().sumOf { it.length() }
    fun wipe() { dir.listFiles().orEmpty().forEach { it.delete() }; prefs.edit().clear().apply() }
    /** looked at and there is nothing calm in it */
    fun none(id: String) = prefs.getBoolean("n:$id", false)
    /** the part the user chose for this song, in ms */
    fun chosen(id: String) = prefs.getLong("c:$id", -1L)
    fun choose(id: String, ms: Long) { prefs.edit().putLong("c:$id", ms).remove("n:$id").apply(); at(id).delete() }
    private fun trim() { val l = dir.listFiles().orEmpty().sortedBy { it.lastModified() }; var n = l.sumOf { it.length() }; for (f in l) { if (n <= MAX) break; n -= f.length(); f.delete() } }

    // ---------------------------------------------------------------------------------------------------------------- choosing
    /** a part that may be used. [x] = where the person is, 0..1; [top]/[end] = black bars of the video */
    class Scene(val ms: Long, val len: Long, val score: Float, val face: Boolean, val x: Float, val thumb: Bitmap?, val top: Float = 0f, val end: Float = 0f)

    private class Look(val pix: IntArray, val hist: FloatArray, val light: Float, val eyes: Float, val x: Float)
    private const val W = 32; private const val H = 18

    private fun look(b: Bitmap): Look {
        val s = Bitmap.createScaledBitmap(b, W, H, true); val p = IntArray(W * H); s.getPixels(p, 0, W, 0, 0, W, H)
        val h = FloatArray(64); var l = 0f
        for (c in p) { val r = c shr 16 and 255; val g = c shr 8 and 255; val u = c and 255; h[(r shr 6) * 16 + (g shr 6) * 4 + (u shr 6)] += 1f / p.size; l += (r * .3f + g * .59f + u * .11f) / p.size }
        var eyes = 0f; var x = .5f
        runCatching {
            val w = 320; val hh = (w * b.height / b.width) and 1.inv(); val f = Bitmap.createScaledBitmap(b, w, hh, true).copy(Bitmap.Config.RGB_565, false)
            val a = arrayOfNulls<FaceDetector.Face>(3); val n = FaceDetector(w, hh, 3).findFaces(f, a)
            a.take(n).filterNotNull().filter { it.confidence() > .45f }.maxByOrNull { it.eyesDistance() }?.let { eyes = it.eyesDistance() / w; val m = android.graphics.PointF(); it.getMidPoint(m); x = m.x / w }
        }
        return Look(p, h, l, eyes, x)
    }
    private fun far(a: Look, b: Look): Float {
        var d = 0f; for (i in a.pix.indices) { val p = a.pix[i]; val q = b.pix[i]; d += abs((p shr 16 and 255) - (q shr 16 and 255)) + abs((p shr 8 and 255) - (q shr 8 and 255)) + abs((p and 255) - (q and 255)) }
        var h = 0f; for (i in a.hist.indices) h += abs(a.hist[i] - b.hist[i])
        return d / (a.pix.size * 3 * 255f) + h * .45f
    }

    /** the best parts, best first; empty = nothing calm. null = there was nothing to look at */
    suspend fun scenes(st: Streams?, sec: Int): List<Scene>? = withContext(Dispatchers.IO) {
        val f: PreviewFrames = st?.previewFrames?.filter { it.totalCount > 6 && it.durationPerFrame in 200..9_000 }?.maxByOrNull { it.frameHeight } ?: return@withContext null
        val per = f.framesPerPageX * f.framesPerPageY; val step = f.durationPerFrame; val total = minOf(f.totalCount, 260)
        val pics = arrayOfNulls<Bitmap>(total); val looks = arrayOfNulls<Look>(total)
        for ((n, u) in f.urls.withIndex()) {
            if (n * per >= total) break
            val page = runCatching { http.newCall(Request.Builder().url(u).build()).execute().use { r -> if (!r.isSuccessful) null else BitmapFactory.decodeStream(r.body!!.byteStream()) } }.getOrNull() ?: continue
            for (k in 0 until per) { val i = n * per + k; if (i >= total) break
                val x = k % f.framesPerPageX * f.frameWidth; val y = k / f.framesPerPageX * f.frameHeight
                if (x + f.frameWidth > page.width || y + f.frameHeight > page.height) continue
                val b = Bitmap.createBitmap(page, x, y, f.frameWidth, f.frameHeight); pics[i] = b; looks[i] = look(b) }
        }
        if (looks.count { it != null } < 7) return@withContext null
        // black bars: rows that are dark in every picture
        val seen = looks.filterNotNull()
        fun dark(row: Int) = seen.count { l -> (0 until W).all { val c = l.pix[row * W + it]; (c shr 16 and 255) + (c shr 8 and 255) + (c and 255) < 60 } } > seen.size * .92f
        val top = (0 until H / 3).takeWhile { dark(it) }.size / H.toFloat(); val end = (0 until H / 3).takeWhile { dark(H - 1 - it) }.size / H.toFloat()
        val n = maxOf(1, (8_000 / step).toInt()); val long = if (sec > 0) sec * 1000L else total * step; val len = minOf(8_000L, maxOf(5_000L, n * step))
        val out = ArrayList<Scene>()
        for (i in 0 until total - n) {
            val ms = i * step; if (ms < maxOf(5_000L, long * 6 / 100) || ms + len > long - maxOf(6_000L, long / 10)) continue
            val w = (i..i + n).mapNotNull { looks[it] }; if (w.size <= n) continue
            var worst = 0f; var all = 0f; for (k in 0 until n) { val d = far(w[k], w[k + 1]); worst = maxOf(worst, d); all += d / n }
            val light = w.map { it.light }.average().toFloat(); val eyes = w.maxOf { it.eyes }
            var s = worst + all * .5f
            if (light < 28 || light > 225) s += .5f
            // a picture that doesn't move at all, and somebody close to the camera, probably singing
            if (all < .008f) s += .25f
            if (eyes > .085f) s += .45f else if (eyes > .045f) s += .15f
            val who = w.filter { it.eyes > .03f }; out += Scene(ms, len, s, eyes > .045f, if (who.isEmpty()) .5f else who.map { it.x }.average().toFloat(), pics[i + n / 2], top, end)
        }
        val best = ArrayList<Scene>()
        for (s in out.sortedBy { it.score }) { if (best.none { abs(it.ms - s.ms) < 12_000 }) best += s; if (best.size >= 6) break }
        best
    }
    /** more than this has cuts or runs too much */
    private const val GOOD = .62f

    // ---------------------------------------------------------------------------------------------------------------- asking for one
    private val gate = Mutex(); @Volatile private var doing: String? = null
    private val failed = HashSet<String>()
    fun busy(id: String) = doing == id
    /** may this phone make one now? Only on Wi-Fi */
    fun may() = V.back < 2 && !com.github.libretube.helpers.VOff.none && (TDemo.on || !NetworkHelper.isNetworkMetered(app))
    fun want(id: String, c: Clip, done: () -> Unit) {
        if (file(id) != null || none(id) || id in failed || doing == id || !may()) return
        scope.launch { gate.withLock { if (file(id) != null) return@withLock; doing = id; try { make(id, c) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed += id; Log.w(TAG, "não deu: ${e.message?.take(120)}") } finally { doing = null } }; done() }
    }
    private suspend fun make(id: String, c: Clip) {
        val st = if (TDemo.on) TDemo.clip() else Mus.streamsOf(c.id); val mine = chosen(id)
        val l = scenes(st, c.sec)
        val s = when {
            mine >= 0 -> l?.minByOrNull { abs(it.ms - mine) }?.takeIf { abs(it.ms - mine) < 3_000 } ?: Scene(mine, 8_000, 0f, false, .5f, null)
            l == null -> Scene(if (TDemo.on) 0 else (c.sec * 500L - 4_000).coerceAtLeast(0), 8_000, 0f, false, .5f, null)
            else -> l.firstOrNull()?.takeIf { it.score < GOOD } ?: run { Log.i(TAG, "sem cena calma (${l.firstOrNull()?.score})"); prefs.edit().putBoolean("n:$id", true).apply(); return }
        }
        Log.i(TAG, "trecho em ${s.ms / 1000}s, nota ${s.score}, pessoa ${s.face} em ${s.x}, faixas ${s.top}/${s.end}")
        val tmp = File(dir, "tmp"); tmp.delete()
        // at the normal pace first; a phone that loses pictures on the way does it again, slower
        val want = s.len / 1000 * 20; var n = withTimeoutOrNull(45_000) { record(c.id, s, tmp, 1f) } ?: 0
        if (n < want) { Log.i(TAG, "só $n quadros, de novo mais devagar"); n = withTimeoutOrNull(75_000) { record(c.id, s, tmp, .35f) } ?: 0 }
        val ok = n >= s.len / 1000 * (if (TDemo.on) 4 else 12)
        if (ok && tmp.length() > 10_000) { val f = at(id); f.delete(); tmp.renameTo(f); trim(); Log.i(TAG, "pronto: ${f.length() / 1000} kB") } else { tmp.delete(); failed += id; Log.w(TAG, "gravação falhou") }
    }

    @OptIn(UnstableApi::class)
    private suspend fun record(id: String, s: Scene, out: File, pace: Float): Int {
        out.delete()
        val p = Mus.silent(id); val end = CompletableDeferred<Boolean>(); var r: Recorder? = null
        try {
            p.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) { Log.w(TAG, "vídeo: ${e.errorCodeName}"); end.complete(false) }
                override fun onPlaybackStateChanged(st: Int) { if (st == Player.STATE_ENDED) r?.finish() }
                // the size is only known once the video opens
                override fun onVideoSizeChanged(v: VideoSize) { if (r == null && v.width > 0) r = Recorder(v.width, v.height, s, out) { end.complete(it) }.also { x -> p.setVideoFrameMetadataListener { us, ns, _, _ -> x.times[ns] = us }; x.open { f -> handler.post { runCatching { p.setVideoSurface(f); p.seekTo(s.ms) } } } } }
            })
            // some decoder must exist for the size to be told: a surface that nobody sees
            val blind = SurfaceTexture(false); val b = Surface(blind)
            p.setVideoSurface(b); p.setPlaybackSpeed(pace); p.seekTo(s.ms); p.prepare(); p.play()
            return end.await().also { b.release(); blind.release() }.let { if (it) r?.frames ?: 0 else 0 }
        } finally { p.release(); r?.close() }
    }
    private val handler = Handler(android.os.Looper.getMainLooper())

    // ---------------------------------------------------------------------------------------------------------------- recording
    /** draws what the video shows, cropped to the shape of the phone, into an encoder; the last [MIX] seconds melt into the first ones */
    private class Recorder(vw: Int, vh: Int, private val s: Scene, private val out: File, private val done: (Boolean) -> Unit) {
        val times = ConcurrentHashMap<Long, Long>()
        private val MIX = 1.5f
        private val thread = HandlerThread("vibe-loop").apply { start() }; private val h = Handler(thread.looper)
        // the crop, in parts of the picture
        private val cy = s.top; private val ch = 1f - s.top - s.end; private val cw: Float; private val cx: Float
        private val w: Int; private val hgt: Int
        init {
            val ph = vh * ch; val pw = minOf(vw.toFloat(), ph * 9 / 16); cw = pw / vw; cx = (s.x - cw / 2).coerceIn(0f, 1f - cw)
            val k = minOf(1f, 1280f / ph); w = maxOf(160, (pw * k / 16).toInt() * 16); hgt = maxOf(288, (ph * k / 16).toInt() * 16)
        }
        private var dsp = EGL14.EGL_NO_DISPLAY; private var ctx = EGL14.EGL_NO_CONTEXT; private var srf = EGL14.EGL_NO_SURFACE
        private var codec: MediaCodec? = null; private var input: Surface? = null; private var mux: MediaMuxer? = null; private var track = -1
        private var st: SurfaceTexture? = null; private var face: Surface? = null; private var oes = 0; private var pOes = 0; private var pMix = 0
        private val m = FloatArray(16); private var base = -1L; private var last = -1f; private var over = false; private var count = 0; @Volatile var frames = 0; private set
        private class Kept(val t: Float, val tex: Int, val fbo: Int)
        private val head = ArrayList<Kept>()
        private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

        fun open(give: (Surface) -> Unit) { h.post { try { setup(); give(face!!) } catch (e: Exception) { Log.w(TAG, "abrir: ${e.message}"); end(false) } } }
        fun finish() { h.post { if (!over) end(last > MIX + 2f) } }
        fun close() { h.post { drop(); thread.quitSafely() } }

        private fun setup() {
            val f = MediaFormat.createVideoFormat("video/avc", w, hgt).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, (w * hgt * 7).coerceIn(1_500_000, 6_000_000)); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2) }
            codec = MediaCodec.createEncoderByType("video/avc").apply { configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); input = createInputSurface(); start() }
            mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            dsp = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); EGL14.eglInitialize(dsp, IntArray(1), 0, IntArray(1), 0)
            val cfg = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            EGL14.eglChooseConfig(dsp, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, cfg, 0, 1, n, 0)
            if (n[0] == 0) error("sem configuração")
            ctx = EGL14.eglCreateContext(dsp, cfg[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            srf = EGL14.eglCreateWindowSurface(dsp, cfg[0], input, intArrayOf(EGL14.EGL_NONE), 0)
            if (!EGL14.eglMakeCurrent(dsp, srf, srf, ctx)) error("sem tela de desenho")
            val vs = "attribute vec2 p;uniform mat4 m;uniform vec4 c;varying vec2 v;varying vec2 q;void main(){gl_Position=vec4(p,0.,1.);q=p*.5+.5;v=(m*vec4(c.x+q.x*c.z,c.y+q.y*c.w,0.,1.)).xy;}"
            pOes = prog(vs, "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES t;void main(){gl_FragColor=vec4(texture2D(t,v).rgb,1.);}")
            pMix = prog(vs, "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;varying vec2 q;uniform samplerExternalOES t;uniform sampler2D h;uniform float a;void main(){gl_FragColor=vec4(mix(texture2D(t,v).rgb,texture2D(h,q).rgb,a),1.);}")
            val x = IntArray(1); GLES20.glGenTextures(1, x, 0); oes = x[0]; GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes); smooth(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            st = SurfaceTexture(oes).apply { setOnFrameAvailableListener({ try { frame() } catch (e: Exception) { Log.w(TAG, "quadro: ${e.message}"); end(false) } }, h) }; face = Surface(st)
        }
        private fun smooth(k: Int) { GLES20.glTexParameteri(k, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(k, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(k, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(k, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE) }
        private fun prog(v: String, f: String): Int {
            fun sh(k: Int, c: String): Int { val i = GLES20.glCreateShader(k); GLES20.glShaderSource(i, c); GLES20.glCompileShader(i); val ok = IntArray(1); GLES20.glGetShaderiv(i, GLES20.GL_COMPILE_STATUS, ok, 0); if (ok[0] == 0) error("desenho: " + GLES20.glGetShaderInfoLog(i)); return i }
            val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, sh(GLES20.GL_VERTEX_SHADER, v)); GLES20.glAttachShader(p, sh(GLES20.GL_FRAGMENT_SHADER, f)); GLES20.glBindAttribLocation(p, 0, "p"); GLES20.glLinkProgram(p); return p
        }
        private fun draw(k: Kept?, a: Float) {
            val p = if (k == null) pOes else pMix; GLES20.glViewport(0, 0, w, hgt); GLES20.glUseProgram(p)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes); GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "t"), 0)
            if (k != null) { GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, k.tex); GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "h"), 1); GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "a"), a) }
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "m"), 1, false, m, 0); GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "c"), cx, 1f - cy - ch, cw, ch)
            GLES20.glEnableVertexAttribArray(0); GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
        private fun keep(t: Float) {
            val x = IntArray(2); GLES20.glGenTextures(1, x, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, x[0]); smooth(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, w, hgt, 0, GLES20.GL_RGB, GLES20.GL_UNSIGNED_SHORT_5_6_5, null)
            GLES20.glGenFramebuffers(1, x, 1); GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, x[1]); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, x[0], 0)
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) error("sem memória de imagem")
            draw(null, 0f); GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); head += Kept(t, x[0], x[1])
        }
        private fun frame() {
            val x = st ?: return; x.updateTexImage(); if (over) return
            x.getTransformMatrix(m)
            val ns = x.timestamp; val us = times[ns] ?: times.keys.minByOrNull { abs(it - ns) }?.takeIf { abs(it - ns) < 60_000_000 }?.let { times[it] } ?: return
            times.keys.filter { it < ns }.forEach { times.remove(it) }
            if (base < 0) base = us
            val t = (us - base) / 1e6f; val len = s.len / 1000f
            if (t < 0 || last >= 0 && t - last < .028f) return
            last = t; frames++
            if (t >= len) { end(true); return }
            if (t < MIX) { keep(t); return }
            val a = ((t - (len - MIX)) / MIX).coerceIn(0f, 1f)
            val k = if (a > 0) head.minByOrNull { abs(it.t - (t - (len - MIX))) } else null
            draw(k, a * a * (3 - 2 * a))
            EGLExt.eglPresentationTimeANDROID(dsp, srf, ((t - MIX) * 1e9).toLong()); EGL14.eglSwapBuffers(dsp, srf); drain(false)
        }
        private fun drain(all: Boolean) {
            val c = codec ?: return; val i = MediaCodec.BufferInfo(); var idle = 0
            while (true) {
                val n = c.dequeueOutputBuffer(i, if (all) 20_000 else 0)
                if (n == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!all || ++idle > 100) return; continue }
                if (n == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux!!.addTrack(c.outputFormat); mux!!.start(); continue }
                if (n < 0) continue
                val b = c.getOutputBuffer(n)!!
                if (i.size > 0 && track >= 0 && i.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { b.position(i.offset); b.limit(i.offset + i.size); mux!!.writeSampleData(track, b, i); count++ }
                c.releaseOutputBuffer(n, false)
                if (i.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
        private fun end(ok: Boolean) {
            if (over) return; over = true
            var good = ok
            if (ok) good = runCatching { codec!!.signalEndOfInputStream(); drain(true); mux!!.stop(); count >= 15 }.onFailure { Log.w(TAG, "fechar: ${it.message}") }.getOrDefault(false)
            Log.i(TAG, "$frames quadros lidos, $count gravados, ${w}x$hgt"); done(good)
        }
        private fun drop() {
            over = true; runCatching { head.forEach { GLES20.glDeleteTextures(1, intArrayOf(it.tex), 0); GLES20.glDeleteFramebuffers(1, intArrayOf(it.fbo), 0) } }; head.clear()
            runCatching { st?.release() }; runCatching { face?.release() }; runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { mux?.release() }; runCatching { input?.release() }
            if (dsp != EGL14.EGL_NO_DISPLAY) { EGL14.eglMakeCurrent(dsp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dsp, srf); EGL14.eglDestroyContext(dsp, ctx); EGL14.eglReleaseThread() }
            dsp = EGL14.EGL_NO_DISPLAY; codec = null; st = null
        }
    }
}
