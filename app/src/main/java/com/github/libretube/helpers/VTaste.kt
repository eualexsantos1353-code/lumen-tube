package com.github.libretube.helpers

import android.content.Context
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.enums.WatchHistoryStatus
import com.github.libretube.extensions.toID
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TFmt
import com.github.libretube.ui.tubio.TState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * VIBE: what puts "Pra você" in order. It learns only from what the user really did on this phone (finished, left at the
 * beginning, downloaded, liked, refused, and at what time of the day) and never leaves it, not even inside the backup.
 */
object VTaste {
    @Serializable data class Ev(val id: String, val who: String, val title: String, val at: Long, val hour: Int, val part: Float, val sec: Int)
    @Serializable data class No(val id: String, val who: String, val title: String, val channel: Boolean, val at: Long)
    @Serializable data class Box(val evs: List<Ev> = emptyList(), val nos: List<No> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val prefs by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_taste", Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var cache: Box? = null
    private val box get() = cache ?: runCatching { json.decodeFromString<Box>(prefs.getString("d", "").orEmpty()) }.getOrDefault(Box()).also { cache = it }
    private suspend fun edit(f: (Box) -> Box) = lock.withLock { val b = f(box); cache = b; prefs.edit().putString("d", json.encodeToString(b)).apply() }

    private fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
    private fun who(i: StreamItem) = norm(TFmt.channel(i))
    private val dull = "para pelo pela como mais menos este esta esse essa isso aqui voce voces quando onde porque sobre muito tudo todo toda todos todas video videos oficial official clipe completo parte episodio 2024 2025 2026 2027 with from that this what your have will live vivo agora novo nova novos novas melhor melhores depois antes ainda entre contra nunca sempre fazer minha meus suas seus dele dela".split(" ").toSet()
    fun words(t: String?) = norm(t.orEmpty()).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 && it !in dull }.toSet()

    /** called when a video is paused, ends or is left; it only counts when the history of this phone is on */
    fun watched(id: String, ms: Long, durationMs: Long) {
        if (TDemo.on || durationMs <= 0 || ms < 3000) return
        val now = System.currentTimeMillis(); val hour = java.time.LocalTime.now().hour
        scope.launch {
            val v = runCatching { UserDataRepositoryHelper.userDataRepository.getFromWatchHistory(id) }.getOrNull()?.video ?: return@launch
            edit { b -> val old = b.evs.firstOrNull { it.id == id }
                b.copy(evs = (listOf(Ev(id, who(v), v.title.orEmpty(), now, hour, maxOf(old?.part ?: 0f, (ms.toFloat() / durationMs).coerceIn(0f, 1f)), maxOf(old?.sec ?: 0, (ms / 1000).toInt()))) + b.evs.filter { it.id != id }).take(500)) }
        }
    }
    fun refused(i: StreamItem, channel: Boolean) { val n = No(i.url?.toID().orEmpty(), who(i), i.title.orEmpty(), channel, System.currentTimeMillis())
        val b = box; cache = b.copy(nos = (listOf(n) + b.nos.filter { it.id != n.id }).take(200)) // right now, before it is written
        scope.launch { edit { it } } }
    fun accepted(id: String) { val b = box; cache = b.copy(nos = b.nos.filter { it.id != id }); scope.launch { edit { it } } }
    fun at(id: String): Long = box.evs.firstOrNull { it.id == id }?.at ?: 0L

    /** 0 dawn/night, 1 morning, 2 afternoon */
    private fun slot(h: Int) = when (h) { in 5..11 -> 1; in 12..17 -> 2; else -> 0 }
    private fun soft(x: Float) = x / (1f + kotlin.math.abs(x))

    /**
     * [l] without what was already watched or is in "Continuar" ([going]), best first and with channels and subjects mixed.
     * [head] is what already stands above on the screen. With nothing learned yet the order of YouTube is kept.
     */
    suspend fun rank(l: List<StreamItem>, going: Set<String>, head: List<StreamItem> = emptyList()): List<StreamItem> = withContext(Dispatchers.IO) {
        val hist = runCatching { UserDataRepositoryHelper.userDataRepository.getWatchHistory(500, null, WatchHistoryStatus.ALL).first }.getOrDefault(emptyList())
        val now = System.currentTimeMillis(); val b = box; val mine = b.evs.associateBy { it.id }
        val seen = HashSet<String>()
        val ch = HashMap<String, Float>(); val w = HashMap<String, Float>(); val hc = HashMap<String, Float>(); val hw = HashMap<String, Float>(); var hours = 0
        fun add(who: String, title: String, v: Float) { if (who.isNotEmpty()) ch[who] = (ch[who] ?: 0f) + v; words(title).forEach { w[it] = (w[it] ?: 0f) + v * .4f } }
        val here = slot(java.time.LocalTime.now().hour)
        fun learn(e: Ev) {
            val days = if (e.at > 0) (now - e.at) / 86_400_000f else 20f; val fresh = 1f / (1f + days / 30f)
            val v = when { e.part >= .85f -> 1f; e.part >= .5f -> .6f; e.part >= .15f || e.sec >= 180 -> .15f; now - e.at > 20 * 60_000L -> -.7f; else -> 0f }
            add(e.who, e.title, v * fresh)
            if (e.hour >= 0 && e.part >= .3f) { if (slot(e.hour) == here) { hours++; hc[e.who] = (hc[e.who] ?: 0f) + 1f; words(e.title).forEach { hw[it] = (hw[it] ?: 0f) + .4f } } }
        }
        b.evs.forEach { if (it.part >= .9f) seen += it.id; learn(it) }
        hist.forEach { h -> val v = h.video; val id = h.metadata.videoId; val part = if ((v.duration ?: 0) > 0) (h.metadata.positionMillis ?: 0L) / 1000f / v.duration!! else 0f
            if (h.metadata.finished || part >= .9f) seen += id
            // from before this was counted: how much was watched is known, the hour isn't
            if (id !in mine && part > 0f) learn(Ev(id, who(v), v.title.orEmpty(), 0L, -1, part, ((h.metadata.positionMillis ?: 0L) / 1000).coerceAtMost(100_000).toInt())) }
        runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()).forEach { add(norm(it.download.uploader), it.download.title, .8f) }
        runCatching { TState.likedVideos() }.getOrDefault(emptyList()).forEach { add(who(it), it.title.orEmpty(), 1.2f) }
        b.nos.forEach { n -> if (!n.channel) { if (n.who.isNotEmpty()) ch[n.who] = (ch[n.who] ?: 0f) - .8f; words(n.title).forEach { w[it] = (w[it] ?: 0f) - .6f } } else words(n.title).forEach { w[it] = (w[it] ?: 0f) - .2f } }

        val left = l.filter { i -> val id = i.url?.toID(); id != null && id !in seen && id !in going && (TubioAccount.progress[id] ?: 0) < 90 && !TubioHidden.isHidden(i) }.distinctBy { it.url?.toID() }
        class C(val i: StreamItem, val who: String, val words: Set<String>, val score: Float)
        val pool = left.mapIndexed { n, i -> val c = who(i); val ws = words(i.title)
            var s = -n * .05f + 1.6f * soft(ch[c] ?: 0f) + 1.1f * soft(ws.map { w[it] ?: 0f }.sortedByDescending { kotlin.math.abs(it) }.take(3).sum())
            if (hours >= 5) s += .8f * soft(hc[c] ?: 0f) + .5f * soft(ws.sumOf { (hw[it] ?: 0f).toDouble() }.toFloat())
            C(i, c, ws, s) }.toMutableList()
        val out = head.map { C(it, who(it), words(it.title), 0f) }.toMutableList(); val from = out.size
        while (pool.isNotEmpty()) {
            val last = out.takeLast(5); val near = out.takeLast(3)
            val best = pool.maxByOrNull { c -> var s = c.score
                if (c.who.isNotEmpty()) { if (last.any { it.who == c.who }) s -= 1.6f; val n = out.takeLast(24).count { it.who == c.who }; s -= .5f * n; if (n >= 3) s -= 3f }
                s - .4f * near.maxOfOrNull { x -> x.words.count { it in c.words } }.let { it ?: 0 } }!!
            pool.remove(best); out += best
        }
        out.drop(from).map { it.i }
    }
}
