package com.github.libretube.ui.tubio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.github.libretube.helpers.ImageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** the light behind the calm screens: the picture of what is there, melted into colors, fading into the background */
object TLight {
    private val cache = object : LinkedHashMap<String, Bitmap>(8, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>) = size > 8 }

    suspend fun of(c: Context, url: String?): Bitmap? {
        if (url.isNullOrEmpty()) return null
        val k = url + T.light
        cache[k]?.let { return it }
        val src = tTry { ImageHelper.getImage(c.applicationContext, url) }.getOrNull() ?: return null
        return withContext(Dispatchers.Default) { runCatching { melt(src) }.getOrNull() }?.also { cache[k] = it }
    }

    private const val N = 40
    private fun melt(src: Bitmap): Bitmap {
        val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val s = Bitmap.createScaledBitmap(soft, N, N, true); val p = IntArray(N * N); s.getPixels(p, 0, N, 0, 0, N, N)
        val r = FloatArray(N * N); val g = FloatArray(N * N); val b = FloatArray(N * N)
        for (i in p.indices) { r[i] = Color.red(p[i]).toFloat(); g[i] = Color.green(p[i]).toFloat(); b[i] = Color.blue(p[i]).toFloat() }
        repeat(3) { for (a in arrayOf(r, g, b)) { blur(a, 1, N); blur(a, N, 1) } }
        val sat = if (T.light) 1.5f else 1.9f; val dim = if (T.light) 1.3f else .55f
        for (i in p.indices) {
            val l = .2126f * r[i] + .7152f * g[i] + .0722f * b[i]
            fun f(v: Float) = ((l + (v - l) * sat) * dim).toInt().coerceIn(0, 255)
            p[i] = Color.rgb(f(r[i]), f(g[i]), f(b[i]))
        }
        return Bitmap.createBitmap(p, N, N, Bitmap.Config.ARGB_8888)
    }
    private fun blur(a: FloatArray, step: Int, line: Int) {
        val rad = 4; val t = FloatArray(N)
        for (l in 0 until N) { val o = l * line
            for (i in 0 until N) { var s = 0f; for (d in -rad..rad) s += a[o + (i + d).coerceIn(0, N - 1) * step]; t[i] = s / (2 * rad + 1) }
            for (i in 0 until N) a[o + i * step] = t[i] }
    }

    private val pic = Paint(Paint.FILTER_BITMAP_FLAG); private val veil = Paint(); private var veilOf = 0
    fun draw(cv: Canvas, v: View, b: Bitmap, top: Float, alpha: Float) {
        val h = v.dp(640).toFloat(); if (top + h <= 0) return
        val w = v.width.toFloat(); val key = v.dp(640) * 31 + T.BG
        if (veilOf != key) { veilOf = key; veil.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(T.bg(0), T.bg(0), T.BG), floatArrayOf(0f, .25f, 1f), Shader.TileMode.CLAMP) }
        pic.alpha = ((if (T.light) 97 else 255) * alpha).toInt()
        cv.save(); cv.translate(0f, top); cv.clipRect(0f, 0f, w, h)
        cv.drawBitmap(b, null, RectF(-.3f * w, -.1f * h, 1.3f * w, .95f * h + 1), pic); cv.drawRect(0f, 0f, w, h, veil)
        cv.restore()
    }
}

/** the ring of Downloads: how much of the space each kind takes */
class TRing(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var parts: List<Pair<Int, Float>> = emptyList()
    fun set(l: List<Pair<Int, Float>>) { parts = l.filter { it.second > 0 }; invalidate() }
    override fun onDraw(cv: Canvas) {
        val s = dp(12).toFloat(); p.strokeWidth = s; val o = RectF(s / 2 + dp(3), s / 2 + dp(3), width - s / 2 - dp(3), height - s / 2 - dp(3))
        val all = parts.sumOf { it.second.toDouble() }.toFloat()
        if (all <= 0) { p.color = T.TRACK; cv.drawArc(o, 0f, 360f, false, p); return }
        if (parts.size == 1) { p.color = parts[0].first; cv.drawArc(o, 0f, 360f, false, p); return }
        // the smallest piece is still seen
        val gap = 5f; val room = 360f - gap * parts.size; val min = 3f
        val w = parts.map { maxOf(min, room * it.second / all) }; val k = room / w.sum(); var a = -90f + gap / 2
        parts.forEachIndexed { i, (c, _) -> p.color = c; cv.drawArc(o, a, w[i] * k, false, p); a += w[i] * k + gap }
    }
}
