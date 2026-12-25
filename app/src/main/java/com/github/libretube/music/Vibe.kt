package com.github.libretube.music

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import androidx.lifecycle.MutableLiveData
import com.github.libretube.LibreTubeApp
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TState
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.io.path.fileSize

/** VIBE: everything of "Configurações". The choices are inside the app's settings, so the backup takes them along. */
object V {
    private fun b(k: String, d: Boolean) = PreferenceHelper.getBoolean("vibe_$k", d)
    private fun b(k: String, v: Boolean, x: Unit) = PreferenceHelper.putBoolean("vibe_$k", v)
    private fun i(k: String, d: Int) = PreferenceHelper.getInt("vibe_$k", d)
    private fun set(k: String, v: Int) = PreferenceHelper.putInt("vibe_$k", v)

    /** 0 Alta, 1 Média, 2 Economizar */
    var quality get() = i("quality", 0); set(v) = set("quality", v)
    var level get() = b("level", true); set(v) { b("level", v, Unit); Sound.apply() }
    var screenOff get() = b("screen_off", true); set(v) = b("screen_off", v, Unit)
    var floating get() = b("floating", false); set(v) = b("floating", v, Unit)
    var crossfade get() = PreferenceHelper.getInt("lumen_music_crossfade", 0); set(v) = PreferenceHelper.putInt("lumen_music_crossfade", v)
    var smart get() = b("smart", true); set(v) = b("smart", v, Unit)
    /** what is behind the player: 0 the loop of the clip or the moving cover, 1 only the loop, 2 only the cover, moving, 3 still */
    var back get() = i("back", if (b("loop", true)) 0 else 3); set(v) = set("back", v)
    val backs = listOf("Automático", "Só o clipe", "Só a capa com movimento", "Parado")
    /** the lyrics: 0 whole line, 1 word by word, 2 filling up, 3 still text */
    var words get() = i("words", 0); set(v) = set("words", v)
    val wordKinds = listOf("Linha inteira", "Palavra por palavra", "Preenchendo", "Texto parado")
    var mixWell get() = b("mix_well", true); set(v) = b("mix_well", v, Unit)
    /** "Cortar silêncios": 0 não, 1 leve, 2 médio, 3 forte; some programs may have their own */
    var cut get() = i("cut", if (b("skip_silence", false)) 2 else 0); set(v) { set("cut", v); Pod.applySilence() }
    private var own: Map<String, Int>
        get() = runCatching { Json.decodeFromString<Map<String, Int>>(PreferenceHelper.getString("vibe_cut_shows", "{}")) }.getOrDefault(emptyMap())
        set(v) { PreferenceHelper.putString("vibe_cut_shows", Json.encodeToString(v)); Pod.applySilence() }
    fun cutOnly(show: String?) = show != null && show in own
    fun cutOnly(show: String, on: Boolean) { own = if (on) own + (show to cutOf(show)) else own - show }
    fun cutOf(show: String?) = own[show] ?: cut
    fun cut(v: Int, show: String?) { if (cutOnly(show)) own = own + (show!! to v) else cut = v }
    /** "Realçar a voz" of the podcasts */
    var voice get() = b("voice", false); set(v) { b("voice", v, Unit); Sound.apply() }
    var sleepFade get() = b("sleep_fade", true); set(v) = b("sleep_fade", v, Unit)
    var sleepShake get() = b("sleep_shake", true); set(v) = b("sleep_shake", v, Unit)
    /** what the community says about a video */
    var clearTitle get() = b("clear_title", true); set(v) = b("clear_title", v, Unit)
    var clearCover get() = b("clear_cover", true); set(v) = b("clear_cover", v, Unit)
    var dislikes get() = b("dislikes", true); set(v) = b("dislikes", v, Unit)
    /** "Apagar depois de ver": off until the user turns it on */
    var autoDel get() = b("auto_del", false); set(v) = b("auto_del", v, Unit)
    var keepVideos get() = i("keep_videos", 5); set(v) = set("keep_videos", v.coerceIn(1, 50))
    var keepEps get() = i("keep_eps", 10); set(v) = set("keep_eps", v.coerceIn(1, 50))
    var skipIntro get() = b("skip_intro", false); set(v) = b("skip_intro", v, Unit)
    var skipSponsor get() = b("skip_sponsor", false); set(v) = b("skip_sponsor", v, Unit)
    var skipOutro get() = b("skip_outro", false); set(v) = b("skip_outro", v, Unit)
    var wifiOnly get() = b("wifi_only", true); set(v) = b("wifi_only", v, Unit)
    var dlQuality get() = i("dl_quality", 0); set(v) = set("dl_quality", v)
    var limitGb get() = i("limit_gb", 8); set(v) = set("limit_gb", v)
    /** title, description and chapters of videos in Portuguese */
    var transVideo get() = b("trans_video", true); set(v) = b("trans_video", v, Unit)
    /** comments and chapters in Portuguese */
    var transTalk get() = b("trans_talk", true); set(v) = b("trans_talk", v, Unit)
    /** what was heard stays in the history of this phone */
    var histMusic get() = b("hist_music", true); set(v) = b("hist_music", v, Unit)
    var histPod get() = b("hist_pod", true); set(v) = b("hist_pod", v, Unit)
    /** new episodes of every programme that is followed */
    var autoPod get() = b("auto_pod", false); set(v) = b("auto_pod", v, Unit)
    fun limitText() = if (limitGb >= 1000) "Sem limite" else "$limitGb GB"
    /** the lyrics also in Portuguese */
    var translate get() = b("translate", false); set(v) = b("translate", v, Unit)
    var noticeMusic get() = b("notice_music", true); set(v) = b("notice_music", v, Unit)
    var noticePod get() = b("notice_pod", true); set(v) = b("notice_pod", v, Unit)
    /** the five sliders, 0..100, 50 = as recorded. The three of before are kept as the starting point */
    fun eq(band: Int) = VBlue.eq(band) ?: eqBase(band)
    fun eqBase(band: Int) = i("eq5_$band", (50 + 5 * i("eq_${listOf(0, 0, 1, 2, 2)[band]}", 0)).coerceIn(0, 100))
    fun eq(band: Int, v: Int) { val x = v.coerceIn(0, 100); if (!VBlue.setEq(band, x, List(5) { eqBase(it) })) set("eq5_$band", x); Sound.apply() }
    val preset get() = List(5) { eq(it) }.let { now -> Sound.presets.firstOrNull { it.second == now }?.first ?: "Seu ajuste" }

    /** null = may download now; otherwise why it can't, in plain words. Nothing is ever deleted by itself. */
    fun blocked(): String? = when {
        com.github.libretube.helpers.VOff.on -> "O modo sem internet está ligado"
        TDemo.on -> null
        used() >= limitGb * 1_000_000_000L -> "O limite de $limitGb GB dos downloads encheu. Apaga algo ou aumenta em Configurações"
        wifiOnly && NetworkHelper.isNetworkMetered(LibreTubeApp.instance) -> "Baixar só no Wi-Fi está ligado"
        else -> null
    }
    /** bytes of everything downloaded, as last measured */
    @Volatile var usedNow = 0L
    fun used(): Long = runCatching {
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            com.github.libretube.db.DatabaseHolder.Database.downloadDao().getAll().sumOf { d -> d.downloadItems.sumOf { runCatching { it.path.fileSize() }.getOrDefault(0L) } } + PLib.usedBytes() + VClean.bytes()
        }.also { usedNow = it }
    }.getOrDefault(usedNow)
    fun size(b: Long): String = if (b >= 1_000_000_000L) "%.2f GB".format(b / 1e9).replace(".", ",") else "${(b + 500_000) / 1_000_000} MB"
}

/** equalizer and "volume igualado", over the one audio session that music and podcast share */
object Sound {
    val session: Int by lazy { LibreTubeApp.instance.getSystemService(AudioManager::class.java)?.generateAudioSessionId() ?: 0 }
    private var eq: Equalizer? = null
    private var dyn: DynamicsProcessing? = null
    val presets = listOf("Normal" to listOf(50, 50, 50, 50, 50), "Grave" to listOf(88, 72, 48, 50, 56), "Voz" to listOf(34, 48, 74, 70, 46), "Agudo" to listOf(42, 46, 52, 74, 88))
    val hertz = listOf(60, 230, 910, 3600, 14000)
    /** the gain of any note, between the two nearest sliders */
    private fun gain(hz: Int, v: List<Int>): Double {
        fun db(i: Int) = (v[i] - 50) / 5.0
        if (hz <= hertz.first()) return db(0); if (hz >= hertz.last()) return db(4)
        val i = hertz.indexOfLast { it <= hz }; val f = kotlin.math.ln(hz.toDouble() / hertz[i]) / kotlin.math.ln(hertz[i + 1].toDouble() / hertz[i]); return db(i) + (db(i + 1) - db(i)) * f
    }

    private var kind = 0
    private fun make(eq: Int, f: (DynamicsProcessing) -> Unit) = DynamicsProcessing(9, session, DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, eq > 0, eq, true, 1, false, 0, true).build()).also(f)
    private fun even() = make(0) { d ->
        // quiet parts come up a little and the loud ones are held: songs get closer, never identical
        d.setMbcAllChannelsTo(DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, DynamicsProcessing.MbcBand(true, 20000f, 12f, 240f, 2.2f, -20f, 8f, -90f, 1f, 0f, 4f)) })
        d.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 2f, 80f, 10f, -1f, 0f))
    }
    /** less rumble and boom, more of the range that makes the words clear, and who speaks low comes closer to who speaks loud */
    private fun voice() = make(5) { d ->
        d.setPreEqAllChannelsTo(DynamicsProcessing.Eq(true, true, 5).apply { listOf(90f to -12f, 320f to -3f, 1300f to 1f, 4800f to 4f, 20000f to -1f).forEachIndexed { i, (hz, db) -> setBand(i, DynamicsProcessing.EqBand(true, hz, db)) } })
        d.setMbcAllChannelsTo(DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, DynamicsProcessing.MbcBand(true, 20000f, 6f, 180f, 3f, -28f, 8f, -90f, 1f, 0f, 6f)) })
        d.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 2f, 80f, 10f, -1f, 0f))
    }

    /** some phones refuse sound effects: the music then plays without them */
    fun apply() {
        val v = List(5) { V.eq(it) }
        runCatching {
            if (v.all { it == 50 }) { eq?.enabled = false; return@runCatching }
            val e = eq ?: Equalizer(10, session).also { eq = it }
            val lo = e.bandLevelRange[0].toInt(); val hi = e.bandLevelRange[1].toInt()
            for (n in 0 until e.numberOfBands) {
                val hz = e.getCenterFreq(n.toShort()) / 1000
                e.setBandLevel(n.toShort(), (gain(hz, v) * 100).toInt().coerceIn(lo, hi).toShort())
            }
            e.enabled = true
        }.onFailure { runCatching { eq?.release() }; eq = null }
        if (android.os.Build.VERSION.SDK_INT >= 28) runCatching {
            // the podcast may bring the voice forward; the music only evens the volume
            val want = if (Now.pod && V.voice) 2 else if (V.level) 1 else 0
            if (want == 0) { dyn?.enabled = false; return@runCatching }
            if (dyn == null || kind != want) { runCatching { dyn?.release() }; dyn = null; dyn = if (want == 2) voice() else even(); kind = want }
            dyn?.enabled = true
        }.onFailure { runCatching { dyn?.release() }; dyn = null }
    }
}

@Serializable data class VCount(val song: Song, val n: Int)
@Serializable data class VStatsData(val days: Map<String, Int> = emptyMap(), val songs: List<VCount> = emptyList(), val artists: Map<String, Int> = emptyMap(), val plays: Int = 0)

/** "Sua experiência de escuta": counted only from what plays in Vibe, on this phone, starting at zero */
object VStats {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_stats", Context.MODE_PRIVATE) }
    private var cache: VStatsData? = null
    val changed = MutableLiveData(0)
    val data: VStatsData get() = cache ?: runCatching { json.decodeFromString<VStatsData>(prefs.getString("d", "").orEmpty()) }.getOrDefault(VStatsData()).also { cache = it }
    private fun save(d: VStatsData) { cache = d; prefs.edit().putString("d", json.encodeToString(d)).apply(); changed.postValue((changed.value ?: 0) + 1) }

    private var last = 0L; private var carry = 0L
    /** called while something really plays */
    fun tick() {
        val now = android.os.SystemClock.elapsedRealtime(); val d = now - last; last = now
        if (d in 1..3000) carry += d
        if (carry >= 15_000) { val s = (carry / 1000).toInt(); carry -= s * 1000L; val k = LocalDate.now().toString(); save(data.copy(days = data.days + (k to (data.days[k] ?: 0) + s))) }
    }
    fun played(s: Song) {
        val d = data; val old = d.songs.firstOrNull { it.song.id == s.id }; val a = s.artist.substringBefore(",").trim()
        save(d.copy(plays = d.plays + 1, songs = (d.songs.filter { it.song.id != s.id } + VCount(s, (old?.n ?: 0) + 1)).sortedByDescending { it.n }.take(400),
            artists = if (a.isEmpty()) d.artists else d.artists + (a to (d.artists[a] ?: 0) + 1)))
    }
    fun episode() = save(data.copy(plays = data.plays + 1))
    /** "Não contar essa música": what it had counted goes out too */
    fun forget(s: Song) { val d = data; val o = d.songs.firstOrNull { it.song.id == s.id } ?: return; val a = s.artist.substringBefore(",").trim(); val n = (d.artists[a] ?: 0) - o.n
        save(d.copy(plays = maxOf(0, d.plays - o.n), songs = d.songs.filter { it.song.id != s.id }, artists = if (n > 0) d.artists + (a to n) else d.artists - a)) }

    val minutes get() = data.days.values.sum() / 60
    private fun monday(d: LocalDate) = d.with(DayOfWeek.MONDAY)
    private fun weeks() = data.days.entries.groupBy { monday(LocalDate.parse(it.key)) }.mapValues { e -> e.value.sumOf { it.value } }
    val thisWeek get() = (weeks()[monday(LocalDate.now())] ?: 0) / 60
    val bestWeek get() = (weeks().values.maxOrNull() ?: 0) / 60
    /** this week against the best one */
    val weekPct get() = weeks().let { w -> val b = w.values.maxOrNull() ?: 0; if (b == 0) 0 else (w[monday(LocalDate.now())] ?: 0) * 100 / b }
    fun week(): List<Int> { val m = monday(LocalDate.now()); return List(7) { (data.days[m.plusDays(it.toLong()).toString()] ?: 0) / 60 } }
    /** seconds heard from [from] to [to], both included */
    fun between(from: LocalDate, to: LocalDate): Int { var n = 0; for ((k, v) in data.days) { val d = LocalDate.parse(k); if (d >= from && d <= to) n += v }; return n }
    fun minutesOn(d: LocalDate) = (data.days[d.toString()] ?: 0) / 60
    val since: LocalDate? get() = data.days.keys.minOrNull()?.let { LocalDate.parse(it) }
    val streak: Int get() {
        var d = LocalDate.now(); val on = data.days.filter { it.value >= 60 }.keys
        if (d.toString() !in on) d = d.minusDays(1)
        var n = 0; while (d.toString() in on) { n++; d = d.minusDays(1) }
        return n
    }
}

/** music that is already on the phone, outside the app (asks permission the first time) */
object VLocal {
    val permission = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
    fun allowed(c: Context) = androidx.core.content.ContextCompat.checkSelfPermission(c, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun load(c: Context): List<Song> = if (!allowed(c)) emptyList() else runCatching {
        val m = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI; val out = mutableListOf<Song>()
        c.contentResolver.query(m, arrayOf("_id", "title", "artist", "album", "album_id", "duration"), "is_music != 0 AND duration > 30000", null, "title COLLATE NOCASE")?.use { q ->
            while (q.moveToNext()) out += Song("local:" + q.getLong(0), q.getString(1).orEmpty().ifEmpty { "Sem nome" }, q.getString(2).orEmpty().takeIf { it != "<unknown>" } ?: "Artista desconhecido", null,
                q.getString(3), "localalbum:" + q.getLong(4), (q.getLong(5) / 1000).toInt(), "content://media/external/audio/albumart/" + q.getLong(4))
        }
        out
    }.getOrDefault(emptyList())
    fun albums(l: List<Song>) = l.groupBy { it.albumId }.values.map { g -> MCard(g[0].albumId!!, "device", g[0].album ?: "Sem álbum", g[0].artist + " · " + MSheets.count(g.size), g[0].art) }.sortedBy { it.title.lowercase() }
    fun uri(id: String) = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.removePrefix("local:").toLong())
}
val Song.local get() = id.startsWith("local:")

/** which side the mini player, the notification and the widget talk to: the last one that played */
object Now {
    var pod = false
    val changed = MutableLiveData(0)
    fun bump() { changed.value = (changed.value ?: 0) + 1; VWidget.refresh() }
    val active get() = if (pod) Pod.ep != null else Mus.song != null
    val title get() = if (pod) Pod.ep?.title else Mus.song?.title
    val sub get() = if (pod) Pod.ep?.showTitle else Mus.song?.artist
    val art get() = if (pod) Pod.ep?.art else Mus.song?.let { MLib.cover(it) }
    val wanted get() = if (pod) Pod.wanted else Mus.wanted
    fun toggle() { if (pod) Pod.toggle() else if (Mus.song != null) Mus.toggle() else Mus.resumePlace() }
    fun next() { if (pod) Pod.next() else Mus.next() }
    fun prev() { if (pod) Pod.seekBy(-15) else Mus.prev() }
    val fraction get() = if (pod) (if (Pod.duration > 0) Pod.position.toFloat() / Pod.duration else 0f) else if (Mus.duration > 0) Mus.position.toFloat() / Mus.duration else 0f
}
