package com.github.libretube.ui.tubio

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import com.github.libretube.helpers.ImageHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * VIBE, "Luz do vídeo": the colors of the video's picture spread behind the page and go down to the color of the theme.
 * The picture is made tiny and soft once; drawing it big costs nothing and works on every Android.
 */
class TLight(private val c: Context, private val scope: CoroutineScope) : Drawable() {
    private var now: Bitmap? = null; private var before: Bitmap? = null; private var mix = 1f
    private var url: String? = null; private var job: Job? = null; private var anim: ValueAnimator? = null
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
        // stronger colors, and dark enough for white text (light enough for dark text in the white theme)
        val m = ColorMatrix().apply { setSaturation(1.8f) }
        m.postConcat(if (T.light) ColorMatrix(floatArrayOf(.35f, 0f, 0f, 0f, 158f, 0f, .35f, 0f, 0f, 160f, 0f, 0f, .35f, 0f, 163f, 0f, 0f, 0f, 1f, 0f))
            else ColorMatrix().apply { setScale(.6f, .6f, .6f, 1f) })
        colorFilter = ColorMatrixColorFilter(m)
    }
    private val fade = Paint(); private var fadeFor = 0f
    private val dst = RectF()
    /** who draws a piece of the light besides the background (the corners of the player) */
    var others: () -> Unit = {}

    fun show(u: String?) {
        if (u == url) return
        url = u; job?.cancel()
        job = scope.launch {
            val b = runCatching { ImageHelper.getImage(c, u) }.getOrNull()?.let { withContext(Dispatchers.Default) { runCatching { soft(it) }.getOrNull() } }
            if (u != url) return@launch
            anim?.cancel(); before = now; now = b
            if (T.reduceMotion(c)) { mix = 1f; before = null; redraw(); return@launch }
            anim = ValueAnimator.ofFloat(0f, 1f).setDuration(600).apply { addUpdateListener { mix = it.animatedValue as Float; if (mix == 1f) before = null; redraw() }; start() }
        }
    }
    private fun redraw() { invalidateSelf(); others() }

    private fun soft(b: Bitmap): Bitmap {
        val w = 48; val h = 48
        val s = Bitmap.createScaledBitmap(if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false), w, h, true)
        val a = IntArray(w * h); s.getPixels(a, 0, w, 0, 0, w, h)
        val o = IntArray(w * h); val r = 5
        fun pass(from: IntArray, to: IntArray, dx: Int, dy: Int) {
            for (y in 0 until h) for (x in 0 until w) {
                var cr = 0; var cg = 0; var cb = 0
                for (k in -r..r) { val v = from[(y + k * dy).coerceIn(0, h - 1) * w + (x + k * dx).coerceIn(0, w - 1)]; cr += v shr 16 and 255; cg += v shr 8 and 255; cb += v and 255 }
                val n = 2 * r + 1; to[y * w + x] = (255 shl 24) or (cr / n shl 16) or (cg / n shl 8) or (cb / n)
            }
        }
        repeat(3) { pass(a, o, 1, 0); pass(o, a, 0, 1) }
        return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    }

    /** the light as seen from the top left corner of a page [w] wide */
    fun paint(cv: Canvas, w: Float) {
        val h = c.dp(720).toFloat()
        dst.set(-w * .25f, -h * .06f, w * 1.25f, h)
        before?.let { p.alpha = 255; cv.drawBitmap(it, null, dst, p) }
        now?.let { p.alpha = (255 * mix).toInt(); cv.drawBitmap(it, null, dst, p) }
        if (fadeFor != h) { fadeFor = h; fade.shader = LinearGradient(0f, h * .3f, 0f, h * .98f, T.bg(0), T.BG, Shader.TileMode.CLAMP) }
        cv.drawRect(dst.left, 0f, dst.right, h, fade)
    }
    override fun draw(cv: Canvas) { cv.drawColor(T.BG); cv.save(); cv.clipRect(bounds); paint(cv, bounds.width().toFloat()); cv.restore() }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE

    /**
     * Round corners for the player: Android draws a video on a layer that can't be cut, so what is behind is painted again
     * over its four corners. Nothing in full screen, in the floating window or small over the bar.
     */
    inner class Corners(private val v: View, private val page: View, private val radius: Float, private val on: () -> Boolean) : Drawable() {
        private val cut = Path(); private val a = IntArray(2); private val b = IntArray(2)
        override fun draw(cv: Canvas) {
            if (page.background !== this@TLight || v.rootView !== page.rootView || !on()) return
            v.getLocationInWindow(a); page.getLocationInWindow(b)
            val w = v.width.toFloat(); val h = v.height.toFloat()
            cut.reset(); cut.fillType = Path.FillType.EVEN_ODD
            // half a pixel more: no line of the video is left on the edge
            cut.addRect(-1f, -1f, w + 1, h + 1, Path.Direction.CW); cut.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW)
            cv.save(); cv.clipPath(cut); cv.translate((b[0] - a[0]).toFloat(), (b[1] - a[1]).toFloat())
            cv.drawColor(T.BG); paint(cv, page.width.toFloat()); cv.restore()
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
