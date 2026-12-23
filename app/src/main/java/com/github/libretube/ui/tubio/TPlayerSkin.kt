package com.github.libretube.ui.tubio

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.ui.views.CustomExoPlayerView

/** LUMEN TUBIO: the controls over the video with the app's own look (same font, icons and red as the rest) */
@androidx.annotation.OptIn(UnstableApi::class)
object TPlayerSkin {
    private const val DARK = 0x73000000

    private fun ImageView.icon(name: String, size: Float, color: Int = T.TXT, flip: Boolean = false, text: String? = null) {
        imageTintList = null
        scaleType = ImageView.ScaleType.CENTER
        scaleX = 1f; scaleY = 1f
        setPadding(0, 0, 0, 0)
        setImageDrawable(TIconDrawable(context, name, size, color, text = text).also { it.flip = flip })
    }

    private fun View.box(size: Int, l: Int = 0, r: Int = 0, bg: Int = DARK) {
        backgroundTintList = null
        background = if (bg == 0) null else oval(bg)
        layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
            width = dp(size); height = dp(size); gravity = Gravity.CENTER_VERTICAL
            marginStart = dp(l); marginEnd = dp(r)
        }
    }

    fun apply(v: CustomExoPlayerView) {
        val b = v.binding
        val c = v.context
        // top: back, lock, title … queue, options. "Automática" lives in the page and in Ajustes
        b.closeImageButton.apply { icon("down", 25f); box(44); contentDescription = "Minimizar"; press() }
        lock(v, false)
        b.lockPlayer.apply { box(44, l = 10); press() }
        b.exoTitle.apply { typeface = T.font(c, 800); sizePx(17f); includeFontPadding = false; setPadding(dp(4), 0, dp(4), 0) }
        b.autoPlay.isVisible = false
        b.queueToggle.apply { icon("queueNext", 23f); box(44, r = 10); contentDescription = "Fila"; press() }
        b.toggleOptions.apply { icon("sliders", 23f); box(44); contentDescription = "Opções do player"; press() }
        listOf(b.dearrowSubmit, b.sbSubmit, b.sbToggle).forEach { it.box(44, r = 10); it.scaleType = ImageView.ScaleType.CENTER_INSIDE }

        // middle: previous, −10, play, +10, next
        val sec = (PlayerHelper.seekIncrement / 1000).toString()
        b.exoCenterControls.setPadding(0, 0, 0, 0)
        b.skipPrev.apply { icon("next", 22f, flip = true); box(44, l = 4, r = 4); contentDescription = "Vídeo anterior"; press() }
        b.skipNext.apply { icon("next", 22f); box(44, l = 4, r = 4); contentDescription = "Próximo vídeo"; press() }
        fun seek(f: ViewGroup, i: ImageView, t: TextView, name: String, label: String) {
            t.visibility = View.GONE
            i.icon(name, 28f, text = sec)
            i.layoutParams = i.layoutParams.apply { width = MATCH; height = MATCH }
            f.box(56, l = 12, r = 12)
            f.contentDescription = label; f.isVisible = true; f.press()
        }
        seek(b.seekButtonRewind.rewindBTN, b.seekButtonRewind.rewindIV, b.seekButtonRewind.rewindTV, "back10", "Voltar $sec segundos")
        seek(b.seekButtonForward.forwardBTN, b.seekButtonForward.forwardIV, b.seekButtonForward.forwardTV, "fwd10", "Avançar $sec segundos")
        b.playPauseBTN.apply { box(70, l = 10, r = 10, bg = 0xFFFFFFFF.toInt()); press() }
        // previous and next at the two ends
        b.exoCenterControls.let { row ->
            row.removeView(b.skipPrev); row.addView(b.skipPrev, 0)
            row.removeView(b.skipNext); row.addView(b.skipNext)
        }

        // bottom: time, chapter, full screen and the red bar
        for (i in 0 until b.exoTime.childCount) (b.exoTime.getChildAt(i) as? TextView)?.apply {
            typeface = T.font(c, 700); sizePx(14.5f)
            if (id == View.NO_ID) { text = "  /  "; setTextColor(T.MUT) }
        }
        b.chapterName.apply {
            typeface = T.font(c, 700); sizePx(13.5f)
            background = shape(DARK, dp(99).toFloat()); padDp(12, 6, 8, 6)
            compoundDrawableTintList = ColorStateList.valueOf(T.TXT)
        }
        fullscreen(v, v.isFullscreen())
        b.fullscreen.apply { background = oval(DARK); press() }
        b.exoProgress.apply {
            setPlayedColor(T.RED); setScrubberColor(T.RED)
            setBufferedColor(0x80FFFFFF.toInt()); setUnplayedColor(0x40FFFFFF)
        }
        shade(v, true)
    }

    fun shade(v: CustomExoPlayerView, on: Boolean) {
        v.backgroundBinding.exoControlsBackground.background = if (!on) null else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xB3000000.toInt(), 0x4D000000, 0x40000000, 0x66000000, 0xD9000000.toInt()))
    }

    fun lock(v: CustomExoPlayerView, locked: Boolean) = v.binding.lockPlayer.icon(if (locked) "lock" else "unlock", 21f)
    fun fullscreen(v: CustomExoPlayerView, full: Boolean) = v.binding.fullscreen.icon(if (full) "shrink" else "expand", 22f)
    fun playPause(v: CustomExoPlayerView, p: Player) = v.binding.playPauseBTN.icon(when {
        p.isPlaying -> "pause"
        p.playbackState == Player.STATE_ENDED -> "restart"
        else -> "play"
    }, 34f, 0xFF000000.toInt())
}
