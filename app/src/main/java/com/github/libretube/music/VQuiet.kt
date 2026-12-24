package com.github.libretube.music

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import com.github.libretube.LibreTubeApp
import kotlin.math.sqrt

/** VIBE: "Cortar silêncios" in three strengths. Only one of the three cutters works at a time; it also says how much it took out. */
@OptIn(UnstableApi::class)
class VQuiet : AudioProcessorChain {
    /** [longer] = only pauses longer than this are cut; [keep] = the part of the pause that stays */
    private fun cutter(longer: Long, keep: Float) = SilenceSkippingAudioProcessor(longer, keep, SilenceSkippingAudioProcessor.DEFAULT_MAX_SILENCE_TO_KEEP_DURATION_US,
        SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE, SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL)
    private val cutters = listOf(cutter(900_000, .5f), cutter(400_000, .25f), cutter(100_000, .1f))
    private val sonic = SonicAudioProcessor()
    /** 0 = none, 1 leve, 2 médio, 3 forte */
    @Volatile var level = 0
    override fun getAudioProcessors(): Array<AudioProcessor> = (cutters + sonic).toTypedArray()
    override fun applyPlaybackParameters(p: PlaybackParameters): PlaybackParameters { sonic.setSpeed(p.speed); sonic.setPitch(p.pitch); return p }
    override fun applySkipSilenceEnabled(on: Boolean): Boolean { cutters.forEachIndexed { i, c -> c.setEnabled(on && i == level - 1) }; return on }
    override fun getMediaDuration(d: Long): Long = if (sonic.isActive) sonic.getMediaDuration(d) else d
    override fun getSkippedOutputFrameCount(): Long = cutters.sumOf { it.skippedFrames }

    private var last = 0L
    /** frames cut since this was last asked */
    fun taken(): Long { val n = skippedOutputFrameCount; val d = if (n >= last) n - last else n; last = n; return d }

    fun renderers(c: Context) = object : DefaultRenderersFactory(c) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessorChain(this@VQuiet).build()
    }
}

/** the phone was really shaken: twice, hard, within less than a second (walking with it isn't enough) */
class VShake(private val shaken: () -> Unit) : SensorEventListener {
    private val m by lazy { LibreTubeApp.instance.getSystemService(SensorManager::class.java) }
    private var on = false; private var first = 0L; private var quiet = 0L
    fun set(v: Boolean) {
        if (v == on) return; on = v; first = 0
        runCatching { if (v) m?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } else m?.unregisterListener(this) }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
        val now = SystemClock.elapsedRealtime()
        if (g < 2.2f || now < quiet) return
        if (now - first in 120..900) { first = 0; quiet = now + 3000; shaken() } else if (now - first > 900) first = now
    }
}
