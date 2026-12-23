package com.github.libretube.ui.tubio

import android.content.Context
import android.view.Gravity
import android.widget.HorizontalScrollView
import androidx.core.os.bundleOf
import androidx.media3.common.PlaybackParameters
import androidx.media3.session.MediaController
import com.github.libretube.api.obj.ChapterSegment
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.enums.PlayerCommand
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.services.AbstractPlayerService
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.log
import kotlin.math.pow
import kotlin.math.roundToInt

/** "Capítulos" of the video that is playing */
class TChaptersSheet(c: Context, chapters: List<ChapterSegment>, durationSec: Long, positionSec: Long, seek: (Long) -> Unit) : TSheet(c) {
    companion object {
        /** the picture of a second of the video that is open (null = the video has none) */
        @Volatile var frames: (suspend (Long) -> android.graphics.Bitmap?)? = null
    }
    init {
        title("Capítulos")
        // YouTube often sends the same cover for every chapter: that says nothing, so the real moment is looked for
        val plain = chapters.filter { it.highlightDrawable == null }
        val own = plain.size > 1 && plain.all { it.image.isNotEmpty() } && plain.map { it.image.substringBefore('?') }.distinct().size == plain.size
        val pics = mutableListOf<Pair<ChapterSegment, TThumb>>()
        val now = chapters.indexOfLast { it.highlightDrawable == null && it.start <= positionSec }
        chapters.forEachIndexed { i, ch ->
            val end = chapters.drop(i + 1).firstOrNull { it.highlightDrawable == null }?.start ?: durationSec
            body.put(c.row {
                padDp(20, 9, 20, 9)
                val th = TThumb(c, 9f / 16f, 12f)
                if (ch.highlightDrawable != null) th.image.setImageDrawable(ch.highlightDrawable) else if (own) ImageHelper.loadImage(ch.image, th.image) else if (frames != null) pics += ch to th else th.visibility = android.view.View.GONE
                put(th, 104, r = 14)
                put(c.col {
                    put(c.tText(VidTrans.chapter(ch.title), 15.5f, if (i == now) 800 else 700, if (i == now) T.ACC else T.TXT, 2, 1.3f), MATCH)
                    put(c.tText(if (end > ch.start) "Dura " + TFmt.time(end - ch.start) else "", 13f, 500, T.MUT, 1), MATCH, t = 3)
                }, weight = 1f)
                put(c.tText(TFmt.time(ch.start), 14f, 700, T.MUT, 1), l = 12)
                tap { dismiss(); seek(ch.start * 1000) }
            }, MATCH)
        }
        val get = frames
        if (get != null && pics.isNotEmpty()) {
            val job = TState.scope.launch {
                for ((ch, th) in pics) { val b = runCatching { get(ch.start) }.getOrNull(); if (b != null) th.image.setImageBitmap(b) else th.visibility = android.view.View.GONE }
            }
            setOnDismissListener { job.cancel() }
        }
    }
}

/** "Velocidade", pitch and silence */
class TSpeedSheet(c: Context, private val player: MediaController) : TSheet(c) {
    private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
    init { title("Velocidade"); draw() }

    private fun semitone(pitch: Float) = log(pitch, RATIO)
    private fun set(speed: Float, semitone: Float) {
        val s = ((speed * 20).roundToInt() / 20f).coerceIn(0.25f, 4f)
        player.playbackParameters = PlaybackParameters(s, RATIO.pow(semitone.coerceIn(-12f, 12f)))
        PreferenceHelper.putString(PreferenceKeys.PLAYBACK_SPEED, s.toString())
        draw(s, semitone.coerceIn(-12f, 12f))
    }

    private fun draw(speed: Float = player.playbackParameters.speed, tone: Float = semitone(player.playbackParameters.pitch)) {
        val c = context
        body.removeAllViews()
        body.put(stepper(label(speed), { set(speed - 0.05f, tone) }, { set(speed + 0.05f, tone) }), MATCH, l = 20, t = 2, r = 20)
        val strip = c.row { padDp(20, 0, 11, 0) }
        speeds.forEach { s ->
            val on = kotlin.math.abs(s - speed) < 0.01f
            strip.put(c.tText(label(s), 14f, 700, if (on) T.ONT else T.TXT, 1).apply {
                gravity = Gravity.CENTER; padDp(17, 0, 17, 0); background = shape(if (on) T.ON else T.PANEL2, dp(12).toFloat()); tap { set(s, tone) }
            }, WRAP, 46, r = 9)
        }
        body.put(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; overScrollMode = android.view.View.OVER_SCROLL_NEVER; addView(strip) }, MATCH, t = 14)
        val t = (tone * 10).roundToInt() / 10f
        body.put(c.row {
            put(c.tText("Tom da voz", 18f, 900), weight = 1f)
            if (t != 0f) put(c.tText("Voltar ao normal", 13.5f, 700, T.MUT, 1).apply { gravity = Gravity.CENTER; tap { set(speed, 0f) } }, WRAP, 48)
        }, MATCH, l = 22, t = 18, r = 22)
        body.put(stepper(if (t == 0f) "Normal" else (if (t > 0) "+" else "−") + num(kotlin.math.abs(t)), { set(speed, tone - 1f) }, { set(speed, tone + 1f) }), MATCH, l = 20, t = 6, r = 20)
        val skip = PreferenceHelper.getBoolean(PreferenceKeys.SKIP_SILENCE, false)
        body.put(c.row {
            padDp(22, 18, 22, 12)
            put(c.col {
                put(c.tText("Pular silêncio", 16f, 700), MATCH)
                put(c.tText("Corta as partes sem fala", 13f, 500, T.MUT), MATCH, t = 3)
            }, weight = 1f)
            put(TToggle(c).apply { set(skip, false) }, l = 14)
            tap {
                player.sendCustomCommand(AbstractPlayerService.runPlayerActionCommand, bundleOf(PlayerCommand.SKIP_SILENCE.name to !skip))
                PreferenceHelper.putBoolean(PreferenceKeys.SKIP_SILENCE, !skip); draw()
            }
        }, MATCH)
    }

    private fun stepper(value: String, minus: () -> Unit, plus: () -> Unit) = context.row {
        padDp(8, 8, 8, 8); background = shape(T.PANEL, dp(99).toFloat(), dp(1), T.LINE)
        put(context.tText("−", 24f, 700).apply { gravity = Gravity.CENTER; background = oval(T.PANEL2); contentDescription = "Diminuir"; tap { minus() } }, 48, 48)
        put(context.tText(value, 21f, 900, lines = 1).apply { gravity = Gravity.CENTER }, weight = 1f)
        put(context.tText("+", 24f, 700).apply { gravity = Gravity.CENTER; background = oval(T.PANEL2); contentDescription = "Aumentar"; tap { plus() } }, 48, 48)
    }

    companion object {
        private const val RATIO = 1.059463f
        private fun num(v: Float) = String.format(Locale("pt", "BR"), "%.2f", v).trimEnd('0').trimEnd(',')
        fun label(v: Float) = num(v) + "x"
    }
}
