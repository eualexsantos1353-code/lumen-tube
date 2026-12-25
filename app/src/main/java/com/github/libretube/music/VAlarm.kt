package com.github.libretube.music

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** an alarm: [days] has one bit for each day, Sunday first; none = only once. It wakes with [songs] or with the newest episode of [show] */
@Serializable data class VWake(val id: Int, val h: Int = 6, val m: Int = 30, val days: Int = 0b0111110, val on: Boolean = true, val title: String = "", val sub: String = "", val art: String? = null,
    val songs: List<Song> = emptyList(), val show: Show? = null, /** another order each day */ val mix: Boolean = false, val grow: Boolean = true, val shake: Boolean = true, val nap: Int = 10) {
    val clock get() = "%02d:%02d".format(h, m)
    fun has(d: Int) = days and (1 shl d) != 0
    fun when_(): String = when (days) { 0 -> "Só uma vez"; 0b0111110 -> "Segunda a sexta"; 0b1111111 -> "Todo dia"; 0b1000001 -> "Fim de semana"; else -> VAlarm.names.filterIndexed { i, _ -> has(i) }.joinToString(", ") }
    fun next(from: LocalDateTime = LocalDateTime.now()): Long { var d = from.toLocalDate()
        repeat(8) { val t = d.atTime(LocalTime.of(h, m)); if (t.isAfter(from) && (days == 0 || has(d.dayOfWeek.value % 7))) return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); d = d.plusDays(1) }
        return Long.MAX_VALUE }
}

/** VIBE: the alarm clock. The hour is kept by the phone's own alarm, so it rings with the app closed (never with the phone off) */
object VAlarm {
    val names = listOf("dom", "seg", "ter", "qua", "qui", "sex", "sáb")
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_alarm", Context.MODE_PRIVATE) }
    val changed = MutableLiveData(0)
    var list: List<VWake>
        get() = runCatching { json.decodeFromString<List<VWake>>(prefs.getString("l", "[]")!!) }.getOrDefault(emptyList())
        private set(v) { prefs.edit().putString("l", json.encodeToString(v.sortedBy { it.h * 60 + it.m })).apply(); changed.postValue((changed.value ?: 0) + 1); VWidget.refresh() }
    /** the one of the widget: what rings first or, with all of them off, the last one touched */
    fun soon(): VWake? = list.let { l -> l.filter { it.on }.minByOrNull { it.next() } ?: l.firstOrNull { it.id == prefs.getInt("touched", -1) } ?: l.firstOrNull() }
    fun fresh() = VWake((list.maxOfOrNull { it.id } ?: 0) + 1)

    fun set(c: Context, w: VWake) { prefs.edit().putInt("touched", w.id).apply(); list = list.filter { it.id != w.id } + w; if (!w.on && napOf == w.id) nap(0, 0); arm(c) }
    fun drop(c: Context, id: Int) { list = list.filter { it.id != id }; if (napOf == id) nap(0, 0); arm(c) }

    // "Mais 10 minutos", and the ten seconds of the test
    private val napAt get() = prefs.getLong("nap_at", 0); private val napOf get() = prefs.getInt("nap_of", 0)
    private fun nap(id: Int, at: Long) = prefs.edit().putInt("nap_of", id).putLong("nap_at", at).apply()
    fun nap(c: Context, id: Int, ms: Long, test: Boolean = false) { prefs.edit().putBoolean("test", test).apply(); nap(id, System.currentTimeMillis() + ms); arm(c) }

    private fun fire(c: Context, a: String, id: Int) = PendingIntent.getBroadcast(c, if (a == RING) 1 else 2, Intent(c, VAlarmRx::class.java).setAction(a).putExtra(ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun page(c: Context): PendingIntent = PendingIntent.getActivity(c, 61, Intent(c, MainActivity::class.java).putExtra(VWidget.GO, "alarm").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    /** the phone needs to let the app ring at the exact minute (only asked on Android 12) */
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** tells the phone which one is the next; false = the phone doesn't allow it */
    fun arm(c: Context): Boolean {
        val m = c.getSystemService(AlarmManager::class.java); val now = System.currentTimeMillis()
        val w = list.filter { it.on }.minByOrNull { it.next() }; var at = w?.next() ?: Long.MAX_VALUE; var id = w?.id ?: 0
        // a phone that was off at the time of the nap doesn't ring hours later
        if (napAt > now && napAt < at) { at = napAt; id = napOf }
        m.cancel(fire(c, RING, 0)); m.cancel(fire(c, READY, 0))
        if (at == Long.MAX_VALUE) return true
        return runCatching {
            m.setAlarmClock(AlarmManager.AlarmClockInfo(at, page(c)), fire(c, RING, id))
            // the episode comes a little before, so that it plays even if the internet fails at that time
            if (w?.show != null && w.next() - now > 90_000) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(now + 30_000, w.next() - 25 * 60_000), fire(c, READY, w.id))
        }.onFailure { android.util.Log.w("Vibe", "despertador: ${it.javaClass.simpleName}") }.isSuccess
    }
    /** it rang: one of a single time turns itself off */
    fun rang(c: Context, id: Int) { nap(0, 0); val test = prefs.getBoolean("test", false); prefs.edit().remove("test").apply(); list.firstOrNull { it.id == id }?.let { if (it.days == 0 && !test) list = list.map { x -> if (x.id == id) x.copy(on = false) else x } }; arm(c) }
    fun left(ms: Long): String { val m = ((ms - System.currentTimeMillis()) / 60_000).coerceAtLeast(0); val d = m / 1440; val h = m % 1440 / 60; val x = m % 60
        return listOfNotNull(if (d > 0) "$d " + (if (d == 1L) "dia" else "dias") else null, if (h > 0) "$h h" else null, if (d == 0L && x > 0) "$x min" else null).joinToString(" e ").ifEmpty { "menos de 1 min" } }

    suspend fun ready(c: Context, id: Int) { val s = list.firstOrNull { it.id == id }?.show ?: return
        tTry { PApi.page(s, force = true).eps.firstOrNull() }.getOrNull()?.let { e -> if (!PLib.downloaded(c, e.id) && e.id !in PLib.downloads) PLib.download(c, e, quiet = true) } }

    const val RING = "app.vibe.RING"; const val READY = "app.vibe.READY"; const val NAP = "app.vibe.NAP"; const val STOP = "app.vibe.STOP"; const val ID = "id"
}

class VAlarmRx : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra(VAlarm.ID, 0)
        when (i.action) {
            VAlarm.RING -> { val ok = runCatching { ContextCompat.startForegroundService(c, Intent(c, VRing::class.java).putExtra(VAlarm.ID, id)) }.isSuccess; VAlarm.rang(c, id); if (!ok) android.util.Log.e("Vibe", "despertador: o celular barrou") }
            VAlarm.READY -> { val r = goAsync(); TState.scope.launch { try { withTimeoutOrNull(9_000) { VAlarm.ready(c, id) } } finally { r.finish() } } }
            else -> { VAlarm.arm(c); VWidget.refresh() }
        }
    }
}

/** the alarm ringing: its own player, in the volume of the alarms; whatever fails, some sound always comes */
@SuppressLint("UnsafeOptInUsageError")
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VRing : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var p: ExoPlayer? = null; private var lock: PowerManager.WakeLock? = null; private var focus: AudioFocusRequest? = null; private var oldVol = -1; private var w: VWake? = null
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, sid: Int): Int {
        when (i?.action) { VAlarm.STOP -> { end(); return START_NOT_STICKY }; VAlarm.NAP -> { nap(); return START_NOT_STICKY } }
        val x = VAlarm.list.firstOrNull { it.id == i?.getIntExtra(VAlarm.ID, 0) } ?: VWake(0, title = "Despertador")
        w = x; now.value = x; title.value = x.title; part.value = 0f
        ServiceCompat.startForeground(this, 62, note(x), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }; p?.release(); p = null
        if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vibe:despertador").apply { acquire(30 * 60_000L) }
        // who was playing stops for good
        if (Mus.wanted) Mus.pause(); Pod.yieldTo()
        val a = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
        if (focus == null) focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(a).setOnAudioFocusChangeListener { }.build().also { audio.requestAudioFocus(it) }
        // an alarm with the volume of the alarms at zero would be silence
        runCatching { val s = AudioManager.STREAM_ALARM; if (oldVol < 0 && audio.getStreamVolume(s) <= audio.getStreamMinVolume(s)) { oldVol = audio.getStreamVolume(s); audio.setStreamVolume(s, audio.getStreamMaxVolume(s) * 6 / 10, 0) } }
        if (x.shake) runCatching { getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 900), 0), a) }
        scope.launch { sing(x) }
        scope.launch { val t = 60; for (s in 0..t) { part.value = if (x.grow) .08f + .92f * s / t else 1f; p?.volume = part.value!!; delay(1000) } }
        scope.launch { delay(20 * 60_000L); end() }
        return START_NOT_STICKY
    }

    private class Item(val title: String, val load: suspend (ExoPlayer) -> Unit)
    private fun simple(u: String) = MediaItem.fromUri(u.toUri())
    private suspend fun items(x: VWake): List<Item> {
        val none = com.github.libretube.helpers.VOff.none
        x.show?.let { s ->
            val page = if (none) emptyList() else withTimeoutOrNull(9_000) { tTry { PApi.page(s).eps }.getOrNull() }.orEmpty()
            val saved = PLib.downloads.values.map { it.ep }.filter { it.showId == s.id }.sortedByDescending { it.date }
            return (page.take(3) + saved).distinctBy { it.id }.mapNotNull { e -> val file = withContext(Dispatchers.IO) { PLib.file(this@VRing, e.id) }
                when { TDemo.on -> Item(e.title) { it.setMediaItem(simple("asset:///demo/v.mp4")) }; file != null -> Item(e.title) { it.setMediaItem(simple(file.toUri().toString())) }; none -> null
                    e.yt -> Item(e.title) { Mus.sourceOf(it, e.id, MediaMetadata.EMPTY) }; else -> Item(e.title) { it.setMediaItem(simple(e.url)) } } }
        }
        val l = x.songs.let { if (x.mix) it.shuffled() else it }.let { if (none) it.filter { s -> s.local || MLib.downloaded(s.id) } else it }
        return l.map { s -> Item(s.title) { q -> if (TDemo.on) q.setMediaItem(simple("asset:///demo/v.mp4")) else if (s.local) q.setMediaItem(simple(VLocal.uri(s.id).toString())) else Mus.sourceOf(q, s.id, MediaMetadata.EMPTY) } }
    }
    private fun player() = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Vibe/1.0")))).setWakeMode(C.WAKE_MODE_NETWORK).build()
        .apply { setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_ALARM).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false); volume = part.value ?: 1f }
    /** true = it played to its end */
    private suspend fun play(i: Item): Boolean {
        val q = player(); p?.release(); p = q
        val ok = tTry { withTimeoutOrNull(14_000) { i.load(q); q.prepare(); q.play(); while (q.playbackState != Player.STATE_READY) { q.playerError?.let { throw it }; delay(80) }; true } == true }.getOrDefault(false)
        if (!ok) { q.release(); if (p === q) p = null; return false }
        title.value = i.title; android.util.Log.i("VibeAlarme", "tocando ${i.title}")
        while (q.playbackState != Player.STATE_ENDED && q.playerError == null) delay(300)
        return q.playerError == null
    }
    private suspend fun sing(x: VWake) {
        var bad = 0
        while (bad < 2) { val l = items(x); if (l.isEmpty()) break; for (i in l) { if (play(i)) bad = 0 else if (++bad >= 2) break } }
        // nothing came: the sound of the phone's alarm, again and again
        title.value = "Som de alarme do celular"; android.util.Log.i("VibeAlarme", "som do celular")
        val u = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val q = player(); p?.release(); p = q; q.repeatMode = Player.REPEAT_MODE_ONE
        val ok = u != null && withTimeoutOrNull(5_000) { q.setMediaItem(MediaItem.fromUri(u)); q.prepare(); q.play(); while (q.playbackState != Player.STATE_READY) { if (q.playerError != null) return@withTimeoutOrNull false; delay(60) }; true } == true
        if (ok) return
        val g = android.media.ToneGenerator(AudioManager.STREAM_ALARM, 90)
        try { while (true) { g.startTone(android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 900); delay(1500) } } finally { g.release() }
    }

    private fun note(x: VWake): android.app.Notification {
        NotificationManagerCompat.from(this).createNotificationChannel(NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH).setName("Despertador").setDescription("Aparece quando o despertador toca").setSound(null, null).setVibrationEnabled(false).build())
        val open = PendingIntent.getActivity(this, 62, Intent(this, VRingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun does(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, VRing::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.vibe_status).setContentTitle(if (x.id == 0) "Despertador" else "São " + LocalTime.now().let { "%02d:%02d".format(it.hour, it.minute) }).setContentText(x.title).setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setOngoing(true).setContentIntent(open).setFullScreenIntent(open, true).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Mais ${x.nap} min", does(VAlarm.NAP)).addAction(0, "Parar", does(VAlarm.STOP)).build()
    }
    private fun nap() { w?.let { VAlarm.nap(this, it.id, it.nap * 60_000L); tToast("Volta a tocar em ${it.nap} minutos") }; end() }
    private fun end() { now.value = null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() {
        scope.cancel(); p?.release(); p = null; now.value = null
        runCatching { getSystemService(Vibrator::class.java)?.cancel() }; focus?.let { audio.abandonAudioFocusRequest(it) }; if (oldVol >= 0) runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0) }
        runCatching { lock?.release() }; super.onDestroy()
    }
    companion object {
        private const val CHANNEL = "vibe_alarm"
        val now = MutableLiveData<VWake?>(null); val title = MutableLiveData(""); val part = MutableLiveData(0f)
        fun say(c: Context, a: String) = runCatching { c.startService(Intent(c, VRing::class.java).setAction(a)) }
    }
}

/** the whole screen of the alarm, also over the locked phone */
class VRingActivity : androidx.activity.ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s); if (VRing.now.value == null) { finish(); return }
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) } else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val w = VRing.now.value!!; val W = 0xFFFFFFFF.toInt()
        val clock = dText("", 88f, 900, W, 1, tracking = -3f).apply { gravity = Gravity.CENTER }; val day = dText("", 16f, 800, 0xE6FFFFFF.toInt(), 1).apply { gravity = Gravity.CENTER }; val name = dText(w.title, 20f, 900, W, 2, lineHeight = 1.25f).apply { gravity = Gravity.CENTER }
        val fill = android.view.View(this).apply { background = shape(W, dp(9).toFloat()); pivotX = 0f }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            put(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = .42f; if (Build.VERSION.SDK_INT >= 31) setRenderEffect(android.graphics.RenderEffect.createBlurEffect(120f, 120f, android.graphics.Shader.TileMode.CLAMP)) else alpha = .2f; ImageHelper.loadImage(w.art, this) }, MATCH, MATCH)
            put(col { padDp(22, 76, 22, 44); gravity = Gravity.CENTER_HORIZONTAL
                put(clock, MATCH); put(day, MATCH, t = 6); put(android.view.View(context), 1, 0, weight = 1f)
                put(FrameLayout(context).apply { setBackgroundColor(0x24FFFFFF); round(28f); put(dIcon("music", 60f), MATCH, MATCH); put(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; ImageHelper.loadImage(w.art, this) }, MATCH, MATCH) }, 190, 190)
                put(name, MATCH, t = 18)
                if (w.grow) put(row { gravity = Gravity.CENTER; put(dIcon("vol", 17f), 17, 17, r = 10); put(FrameLayout(context).apply { background = shape(0x38FFFFFF, dp(9).toFloat()); clipToOutline = true; put(fill, MATCH, MATCH) }, 120, 5, r = 10); put(dText("Subindo aos poucos", 12.5f, 800, W, 1)) }, MATCH, t = 14)
                put(android.view.View(context), 1, 0, weight = 1f)
                put(dText("Mais ${w.nap} minutos", 18f, 900, 0xFF000000.toInt(), 1).apply { gravity = Gravity.CENTER; background = shape(W, dp(99).toFloat()); tap { VRing.say(context, VAlarm.NAP) } }, MATCH, 64)
                put(dText("Parar", 18f, 900, W, 1).apply { gravity = Gravity.CENTER; background = shape(0x26FFFFFF, dp(99).toFloat()); tap { VRing.say(context, VAlarm.STOP) } }, MATCH, 64, t = 11) }, MATCH, MATCH) })
        VRing.now.observe(this) { if (it == null) finish() }; VRing.title.observe(this) { if (it.isNotEmpty()) name.text = it }; VRing.part.observe(this) { fill.scaleX = it }
        TState.scope.launch { while (!isDestroyed) { val n = LocalDateTime.now(); clock.text = "%02d:%02d".format(n.hour, n.minute); day.text = java.time.format.DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", java.util.Locale("pt", "BR")).format(LocalDate.now()).replaceFirstChar { it.uppercase() }; delay(1000) } }
    }
    @Deprecated("Deprecated in Java") @SuppressLint("MissingSuperCall") override fun onBackPressed() { moveTaskToBack(true) }
}

/** chooses what to hear: a playlist, an album, a song or a program */
object VSource {
    fun pick(c: Context, title: String, onlyLists: Boolean = false, gone: () -> Unit = {}, done: (MCard, Show?) -> Unit) {
        val s = TSheet(c); s.title(title); s.setOnDismissListener { gone() }; var chosen = false
        fun draw() {
            val b = s.body; b.removeAllViews()
            fun line(m: MCard, sub: String, show: Show? = null) = b.put(c.row { padDp(20, 7, 20, 7); put(MCover(c, 13f).apply { set(m.art) }, 52, 52, r = 13)
                put(c.col { put(c.tText(m.title, 15f, 800, lines = 1), MATCH); if (sub.isNotEmpty()) put(c.tText(sub, 12.5f, 600, T.MUT, 1), MATCH, t = 2) }, weight = 1f); contentDescription = m.title; tap { if (!chosen) { chosen = true; done(m, show); s.dismiss() } } }, MATCH)
            fun head(t: String) = b.put(c.tText(t, 15.5f, 900), MATCH, l = 20, t = 14, r = 20, b = 4)
            val l = MusicLibraryFragment.playlists().filter { !it.sub.startsWith("0 ") }
            if (l.isNotEmpty()) { if (!onlyLists) head("Playlists"); l.forEach { line(it, it.sub) } }
            if (!onlyLists) {
                PLib.follows.takeIf { it.isNotEmpty() }?.let { f -> head("Podcast: sempre o último episódio"); f.take(60).forEach { x -> line(MCard(x.id, "show", x.title, x.author, x.art), x.author, x) } }
                (MLib.saved.albums + MApi.account.albums).distinctBy { it.id }.takeIf { it.isNotEmpty() }?.let { a -> head("Álbuns"); a.take(40).forEach { line(it, it.sub) } }
                (MLib.recent + MLib.saved.likes).distinctBy { it.id }.take(20).takeIf { it.isNotEmpty() }?.let { r -> head("Músicas"); r.forEach { x -> line(MCard(x.id, "song", x.title, x.artist, MLib.cover(x)), x.artist) } }
            }
            if (b.childCount == 0) b.put(c.vEmpty("playlist", "Nada pra escolher ainda", if (onlyLists) "Cria uma playlist no Vibe ou entra na sua conta." else "Quando você tiver playlist, álbum ou podcast, aparece aqui."), MATCH)
        }
        draw(); s.show()
        TState.scope.launch { tTry { MApi.loadAccount(false, full = true) }; if (s.isShowing) draw() }
    }
    /** what the alarm keeps of the choice; null = it couldn't be read now */
    suspend fun into(w: VWake, m: MCard, show: Show?): VWake? {
        if (show != null) return w.copy(title = "Último episódio de ${show.title}", sub = "Podcast", art = show.art, show = show, songs = emptyList(), mix = false)
        val l = if (m.kind == "song") (MLib.recent + MLib.saved.likes).filter { it.id == m.id }.take(1) else VWidget.songsOf(m).take(80)
        if (l.isEmpty()) return null
        val kind = when (m.kind) { "song" -> "Música · ${m.sub}"; "album" -> "Álbum · " + l[0].artist; else -> "Playlist · " + MSheets.count(l.size) }
        return w.copy(title = m.title, sub = kind, art = m.art ?: l[0].let { MLib.cover(it) }, songs = l, show = null, mix = m.kind != "album" && m.kind != "song")
    }
    /** what the phone still blocks: each line opens where it is allowed */
    fun blocks(a: com.github.libretube.ui.base.BaseActivity): List<Triple<String, String, () -> Unit>> = listOfNotNull(
        if (VAlarm.exact(a)) null else Triple("Falta deixar tocar na hora certa", "O celular pede essa permissão pro despertador") { runCatching { a.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${a.packageName}".toUri())) }; Unit },
        if (VNotice.allowed(a)) null else Triple("Os avisos estão bloqueados", "Sem eles, a tela de parar não aparece") { VNotice.allow(a) },
        if (Build.VERSION.SDK_INT < 34 || a.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) null else Triple("Falta deixar aparecer na tela bloqueada", "Toca pra liberar a tela cheia") { runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:${a.packageName}".toUri())) }; Unit })
}
