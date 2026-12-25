package com.github.libretube.music

import com.github.libretube.LibreTubeApp
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.tubio.TDemo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId

/** one time a song was really heard */
@Serializable data class VPlay(val song: Song, val at: Long)

/** VIBE: the order of the shuffle, the songs put aside, and what is usually heard at this time of the day */
object VMix {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_mix", android.content.Context.MODE_PRIVATE) }
    private fun who(s: Song) = s.artist.substringBefore(",").trim().lowercase()

    /** no artist twice in a row while there is another one, and what played a little while ago goes to the end */
    fun shuffle(l: List<Song>, after: Song? = null): List<Song> {
        if (!V.mixWell || l.size < 3) return l.shuffled()
        val old = MLib.recent.take(25).map { it.id }.toSet(); val out = ArrayList<Song>(); var last = after?.let { who(it) }
        val x = l.filter { !resting(it.id) }.shuffled(); val (heard, new) = x.partition { it.id in old }
        // the ones put aside only at the very end
        for (part in listOf(new, heard, l.filter { resting(it.id) }.shuffled())) {
            val by = part.groupBy { who(it) }.mapValues { ArrayDeque(it.value) }.toMutableMap()
            while (by.isNotEmpty()) {
                val left = by.values.sumOf { it.size }
                // an artist with too many left has to go now, or they would end up together
                val must = by.entries.firstOrNull { it.key != last && it.value.size > (left + 1) / 2 }?.key
                val k = must ?: by.keys.filter { it != last }.ifEmpty { by.keys }.let { ks -> var n = kotlin.random.Random.nextInt(ks.sumOf { by[it]!!.size }); ks.first { n -= by[it]!!.size; n < 0 } }
                val q = by[k]!!; out += q.removeFirst(); if (q.isEmpty()) by.remove(k); last = k
            }
        }
        return out
    }

    // ---------------- put aside for 30 days, and not counted ----------------
    private var restCache: Map<String, Long>? = null
    private val rest: Map<String, Long> get() = restCache ?: runCatching { json.decodeFromString<Map<String, Long>>(PreferenceHelper.getString("vibe_rest", "{}")) }.getOrDefault(emptyMap()).also { restCache = it }
    fun resting(id: String) = (rest[id] ?: 0L) > System.currentTimeMillis()
    fun rest(id: String, on: Boolean) { val now = System.currentTimeMillis(); val m = rest.filterValues { it > now } - id + if (on) mapOf(id to now + 30 * 86_400_000L) else emptyMap(); restCache = m; PreferenceHelper.putString("vibe_rest", json.encodeToString(m)); MLib.touch() }
    private var muteCache: Set<String>? = null
    private val mute: Set<String> get() = muteCache ?: runCatching { json.decodeFromString<Set<String>>(PreferenceHelper.getString("vibe_uncounted", "[]")) }.getOrDefault(emptySet()).also { muteCache = it }
    fun uncounted(id: String) = id in mute
    fun uncount(s: Song, on: Boolean) { val m = if (on) mute + s.id else mute - s.id; muteCache = m; PreferenceHelper.putString("vibe_uncounted", json.encodeToString(m)); if (on) { VStats.forget(s); saveLog(log.filter { it.song.id != s.id }) } }

    // ---------------- this time of the day ----------------
    private var logCache: List<VPlay>? = null
    /** each song is written once, and the times it was heard apart: thousands of them fit */
    @Serializable private class Book(val songs: List<Song> = emptyList(), val of: List<Int> = emptyList(), val at: List<Long> = emptyList())
    private val shelf by lazy { java.io.File(LibreTubeApp.instance.filesDir, "vibe_log.json") }
    private val pen = java.util.concurrent.Executors.newSingleThreadExecutor()
    val log: List<VPlay> get() = logCache ?: (runCatching { json.decodeFromString<Book>(shelf.readText()).let { b -> b.of.indices.mapNotNull { i -> b.songs.getOrNull(b.of[i])?.let { VPlay(it, b.at[i]) } } } }.getOrNull()
        ?: runCatching { json.decodeFromString<List<VPlay>>(prefs.getString("log", "[]")!!) }.getOrDefault(emptyList())).also { logCache = it }
    private fun saveLog(l: List<VPlay>) { logCache = l; pen.execute { runCatching {
        val n = LinkedHashMap<String, Int>(); val songs = ArrayList<Song>(); val of = l.map { p -> n.getOrPut(p.song.id) { songs += p.song; songs.size - 1 } }
        val t = java.io.File(shelf.path + ".tmp"); t.writeText(json.encodeToString(Book(songs, of, l.map { it.at }))); if (t.renameTo(shelf)) prefs.edit().remove("log").apply() } } }
    fun played(s: Song) { if (V.histMusic && !s.local && !uncounted(s.id)) saveLog((listOf(VPlay(s, System.currentTimeMillis())) + log).take(6000)) }
    fun clear() = saveLog(emptyList())

    /** 0 dawn, 1 morning, 2 afternoon, 3 night */
    private fun part(ms: Long) = part(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).hour)
    private fun part(h: Int) = when (h) { in 5..11 -> 1; in 12..17 -> 2; in 18..23 -> 3; else -> 0 }
    val now get() = part(java.time.LocalTime.now().hour)
    val name get() = listOf("Sua madrugada", "Sua manhã", "Sua tarde", "Sua noite")[now]
    private val clima get() = listOf("Músicas para relaxar", "Clima alegre", "Energia", "Músicas para relaxar")[now]

    class Moment(val title: String, val said: String, val songs: List<Song>)
    private var kept: Moment? = null; private var keptOf = ""
    /** first what is heard at this time; while that is little, songs like the ones already heard, and it says so */
    suspend fun moment(force: Boolean = false): Moment? {
        val k = "${java.time.LocalDate.now()}$now"; if (!force && k == keptOf && kept != null) return kept
        val mine = (if (TDemo.on) MDemo.recent.map { VPlay(it, System.currentTimeMillis()) } else log).filter { part(it.at) == now }.groupBy { it.song.id }.values.sortedByDescending { it.size }.map { it.first().song }.filter { !resting(it.id) }
        val seeds = mine.take(6).ifEmpty { MLib.recent.take(6) }
        val like = if (seeds.isEmpty()) emptyList() else runCatching { MApi.similar(seeds.shuffled().take(4)) }.getOrDefault(emptyList())
        val mood = if (mine.size >= 8) emptyList() else runCatching { MApi.mood(clima).firstOrNull()?.let { MApi.playlist(it, 1).songs } }.getOrNull().orEmpty().shuffled().take(12)
        val all = (mine.take(20) + like.take(20) + mood).distinctBy { it.id }.filter { !resting(it.id) }
        if (all.size < 6) return null
        val said = when { mine.size >= 8 -> "O que você costuma ouvir nesse horário"; mine.isNotEmpty() || seeds.isNotEmpty() -> "Parecidas com as suas" + if (mood.isNotEmpty()) " e \"$clima\" do YouTube Music" else ""; else -> "\"$clima\", do YouTube Music" }
        return Moment(name, said, shuffle(all)).also { kept = it; keptOf = k }
    }
}
