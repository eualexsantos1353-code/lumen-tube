package com.github.libretube.ui.tubio

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.github.libretube.R
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.ThemeHelper
import com.github.libretube.ui.views.CustomExoPlayerView
import com.github.libretube.util.PlayingQueue

/**
 * LUMEN TUBIO: the approved controls over the video. Full screen: title with the channel on top, big red play in the
 * middle, time on the left, the floating bar (lock, speed, queue, next) on the right and the red progress below.
 * On the page (16:9) only the middle ones, the arrow, the options and "full screen", because the page has the rest.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class TPlayerSkin(private val v: CustomExoPlayerView) {
    private val b = v.binding
    private val c = v.context
    private val glass = 0xD91D1D20.toInt()
    private val dockColor = 0xEB101013.toInt()

    private val face = TAvatar(c, 12f)
    private val channel = c.dText("", 13.5f, 600, 0xFFE8E8EC.toInt(), 1)
    private val titleBox: LinearLayout
    private val tv = c.dIcon("tv", 22f)
    private val speed = c.dText("1x", 14f, 800, lines = 1)
    private val dock: LinearLayout
    private val top: LinearLayout
    private val row: LinearLayout
    private var full = false
    private var locked = false

    private fun ImageView.icon(name: String, size: Float, color: Int = TD.TXT, text: String? = null) {
        imageTintList = null
        scaleType = ImageView.ScaleType.CENTER
        scaleX = 1f; scaleY = 1f
        setPadding(0, 0, 0, 0)
        setImageDrawable(TIconDrawable(context, name, size, color, text = text))
    }
    private fun <V : View> V.free(): V = apply { (parent as? ViewGroup)?.removeView(this) }
    private fun View.look(bg: Int, stroke: Boolean = false) {
        backgroundTintList = null
        background = if (bg == 0) null else if (stroke) oval(bg, dp(1.5f), 0x57FFFFFF) else oval(bg)
        press()
    }

    init {
        // top
        val oldTop = b.topBar
        titleBox = c.col {
            put(b.exoTitle.free().apply {
                typeface = T.font(c, 900); sizePx(19f); includeFontPadding = false; setPadding(0, 0, 0, 0); isVisible = true
            }, MATCH)
            put(c.row { put(face, 22, 22, r = 8); put(channel, weight = 1f) }, MATCH, t = 4)
        }
        top = c.row {
            put(b.closeImageButton.free().apply { icon("down", 25f); look(glass); contentDescription = "Minimizar" }, 48, 48)
            put(titleBox, weight = 1f, l = 14, r = 12)
            put(Space(c), weight = 0.001f)
            listOf(b.dearrowSubmit, b.sbSubmit, b.sbToggle).forEach {
                put(it.free(), 48, 48, l = 10); it.look(glass); it.scaleType = ImageView.ScaleType.CENTER_INSIDE; it.setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            put(tv.apply { look(glass); contentDescription = "Mandar pra TV"; setOnClickListener { v.onTv?.invoke() } }, 48, 48, l = 10)
            put(b.toggleOptions.free().apply { icon("sliders", 22f); look(glass); contentDescription = "Opções do player" }, 48, 48, l = 10)
        }
        oldTop.removeAllViews()
        oldTop.layoutTransition = null
        oldTop.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        // middle
        val sec = (PlayerHelper.seekIncrement / 1000).toString()
        fun seek(f: ViewGroup, i: ImageView, t: TextView, name: String, label: String) {
            f.free(); f.look(0x4D000000, true)
            t.isGone = true
            i.icon(name, 29f, text = sec)
            i.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            f.contentDescription = label; f.isVisible = true
        }
        seek(b.seekButtonRewind.rewindBTN, b.seekButtonRewind.rewindIV, b.seekButtonRewind.rewindTV, "back10", "Voltar $sec segundos")
        seek(b.seekButtonForward.forwardBTN, b.seekButtonForward.forwardIV, b.seekButtonForward.forwardTV, "fwd10", "Avançar $sec segundos")
        b.playPauseBTN.free().look(TD.RED)
        b.exoCenterControls.apply {
            setPadding(0, 0, 0, 0); removeAllViews()
            put(b.seekButtonRewind.rewindBTN, 62, 62); put(b.playPauseBTN, 84, 84, l = 40, r = 40); put(b.seekButtonForward.forwardBTN, 62, 62)
        }

        // bottom
        row = b.exoTime.parent as LinearLayout
        dock = c.row {
            padDp(5, 0, 5, 0)
            put(b.lockPlayer.free().apply { look(0) }, 46, 46)
            put(speed.apply { gravity = Gravity.CENTER; contentDescription = "Velocidade"; press(); setOnClickListener { v.onPlaybackSpeedClicked() } }, 50, 46)
            put(b.queueToggle.free().apply { icon("queueNext", 22f); look(0); contentDescription = "Fila" }, 46, 46)
            put(b.skipNext.free().apply { icon("next", 20f); look(0); contentDescription = "Próximo vídeo" }, 46, 46)
        }
        b.chapterName.free().apply {
            typeface = T.font(c, 700); sizePx(13.5f); background = shape(glass, dp(99).toFloat()); padDp(14, 0, 8, 0)
            gravity = Gravity.CENTER_VERTICAL; maxWidth = dp(230)
            compoundDrawableTintList = ColorStateList.valueOf(TD.TXT)
        }
        for (i in 0 until b.exoTime.childCount) (b.exoTime.getChildAt(i) as? TextView)?.apply {
            typeface = T.font(c, 700); sizePx(14.5f); includeFontPadding = false
            if (id == View.NO_ID) { text = " / "; setTextColor(TD.MUT) } else if (id == R.id.duration) setTextColor(TD.MUT)
        }
        b.exoTime.apply { free(); gravity = Gravity.CENTER_VERTICAL; background = shape(glass, dp(99).toFloat()); padDp(13, 0, 13, 0) }
        b.fullscreen.free()
        row.apply {
            removeAllViews(); gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false; setPadding(0, 0, 0, 0)
            put(b.exoTime, WRAP, 46, r = 8); put(b.chapterName, WRAP, 40); put(Space(c), weight = 1f)
            put(dock, WRAP, 56, l = 10); put(b.fullscreen, 56, 56, l = 10)
        }
        b.exoProgress.apply {
            setPlayedColor(TD.RED); setScrubberColor(TD.RED)
            setBufferedColor(0x73FFFFFF); setUnplayedColor(0x40FFFFFF)
        }
        speedLabel(v.player)
        screen(v.isFullscreen())
        lock(false)
    }

    /** full screen or on the page */
    fun screen(isFull: Boolean) {
        full = isFull
        titleBox.isVisible = full; tv.isVisible = full; dock.isVisible = full
        b.exoTime.isVisible = full; b.progressBar.isVisible = full
        b.fullscreen.icon(if (full) "shrink" else "expand", 22f)
        b.fullscreen.contentDescription = if (full) "Sair da tela cheia" else "Tela cheia"
        b.fullscreen.background = if (full) oval(dockColor, c.dp(1), 0x24FFFFFF) else oval(glass)
        dock.background = shape(dockColor, c.dp(99).toFloat(), c.dp(1), 0x24FFFFFF)
        fun View.size(s: Int) { layoutParams = layoutParams.apply { width = c.dp(s); height = c.dp(s) } }
        b.fullscreen.size(if (full) 56 else 44)
        listOf(b.closeImageButton, b.toggleOptions).forEach { it.size(if (full) 48 else 44) }
        listOf(b.seekButtonRewind.rewindBTN, b.seekButtonForward.forwardBTN).forEach { it.size(if (full) 62 else 52) }
        b.playPauseBTN.size(if (full) 84 else 66)
        (b.playPauseBTN.layoutParams as LinearLayout.LayoutParams).apply { marginStart = c.dp(if (full) 42 else 28); marginEnd = marginStart }
        v.player?.let { playPause(it) }
        val side = if (full) 24 else 10
        b.topBar.padDp(side, if (full) 14 else 8, side, 0)
        row.padDp(side, 0, side, if (full) 0 else 10)
        (row.layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        (b.progressBar.layoutParams as LinearLayout.LayoutParams).apply { marginStart = c.dp(if (full) 14 else 10); marginEnd = marginStart }
        channelLine()
        shade()
        if (folding == null) { fold = if (locked && full) 1f else 0f; draw() }
        v.requestLayout()
    }

    /** 0 = the whole bar; 1 = only the lock, round, in the corner */
    private var fold = 0f
    private var folding: android.animation.ValueAnimator? = null
    private var hasNext = false

    /** locked: everything goes away but the lock, and its bar shrinks around it and goes to the corner */
    fun lock(on: Boolean, animate: Boolean = false) {
        locked = on
        b.lockPlayer.icon(if (on) "lock" else "unlock", 21f)
        b.lockPlayer.contentDescription = if (on) "Destravar a tela" else "Travar a tela"
        val vis = if (on) View.INVISIBLE else View.VISIBLE
        top.visibility = vis
        // the player shows its middle buttons again by itself every time: while locked they simply aren't there
        val mid = b.exoCenterControls; val three = listOf(b.seekButtonRewind.rewindBTN, b.playPauseBTN, b.seekButtonForward.forwardBTN)
        if (on) mid.removeAllViews() else if (mid.childCount == 0) three.forEach { mid.addView(it, it.layoutParams) }
        if (full) { b.exoTime.visibility = vis; b.progressBar.visibility = vis }
        b.chapterName.alpha = if (on) 0f else 1f; b.chapterName.isEnabled = !on
        shade()
        folding?.cancel(); folding = null
        val to = if (on && full) 1f else 0f
        if (!animate || fold == to) { fold = to; draw(); return }
        folding = android.animation.ValueAnimator.ofFloat(fold, to).apply {
            duration = 320; interpolator = android.view.animation.PathInterpolator(0.3f, 0f, 0.1f, 1f)
            addUpdateListener { fold = it.animatedValue as Float; draw() }; start()
        }
    }

    private fun draw() {
        val left = 1f - fold
        fun View.part(w: Int, gap: Int, shown: Boolean) {
            val here = shown && fold < 1f; visibility = if (here) View.VISIBLE else View.GONE; isEnabled = !locked; alpha = (1f - fold * 1.7f).coerceAtLeast(0f)
            if (here) (layoutParams as LinearLayout.LayoutParams).let { lp -> val nw = (c.dp(w) * left).toInt(); val ng = (c.dp(gap) * left).toInt(); if (lp.width != nw || lp.marginStart != ng) { lp.width = nw; lp.marginStart = ng; layoutParams = lp } }
        }
        speed.part(50, 0, true); b.queueToggle.part(46, 0, true); b.skipNext.part(46, 0, full && hasNext)
        b.fullscreen.part(if (full) 56 else 44, 10, true)
        // the line of the video is hidden: the lock takes the corner that was its place
        row.translationY = fold * (b.progressBar.height - c.dp(14)).coerceAtLeast(0)
    }

    fun next(has: Boolean) { if (has != hasNext) { hasNext = has; draw() } }

    /** "back" while locked: the lock answers, so that it is clear what is holding the video */
    fun nudge() { dock.animate().cancel(); dock.scaleX = 1f; dock.scaleY = 1f; dock.animate().scaleX(1.18f).scaleY(1.18f).setDuration(110).withEndAction { dock.animate().scaleX(1f).scaleY(1f).setDuration(160).start() }.start() }

    private fun shade() {
        v.backgroundBinding.exoControlsBackground.background = if (locked) null else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xC7000000.toInt(), 0x40000000, 0x33000000, 0x4D000000, 0xD9050506.toInt()))
    }

    fun channelLine() {
        val i = PlayingQueue.getCurrent() ?: return
        val views = if ((i.views ?: 0) > 0) "  •  " + TFmt.count(i.views!!) else ""
        channel.text = TFmt.channel(i) + views
        face.set(i.uploaderAvatar, TFmt.channel(i), i.uploaderUrl)
    }

    fun speedLabel(p: Player?) { speed.text = TSpeedSheet.label(p?.playbackParameters?.speed ?: 1f) }

    fun playPause(p: Player) = b.playPauseBTN.icon(when {
        p.isPlaying -> "pause"
        p.playbackState == Player.STATE_ENDED -> "restart"
        else -> "play"
    }, if (full) 38f else 31f)
}

/** what stands over a video keeps the dark look in the two themes */
internal object TD { const val BG = 0xFF000000.toInt(); const val PANEL = 0xFF171717.toInt(); const val PANEL2 = 0xFF232323.toInt(); const val LINE = 0x24FFFFFF; const val TXT = 0xFFFFFFFF.toInt()
    const val MUT = 0xFFB9B9C0.toInt(); const val MUT2 = 0xFF8E8E96.toInt(); const val RED = 0xFFFF453A.toInt(); const val THUMB = 0xFF16161A.toInt() }
