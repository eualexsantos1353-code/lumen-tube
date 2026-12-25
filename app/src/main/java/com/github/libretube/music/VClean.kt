package com.github.libretube.music

import android.content.Context
import com.github.libretube.LibreTubeApp
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.ui.tubio.TState
import com.github.libretube.util.PlayingQueue
import com.github.libretube.extensions.toID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * VIBE: "Apagar depois de ver": what was seen or heard to the end leaves the phone, except the newest ones. It waits one day
 * out of sight, so that it can be brought back; only then the file goes. Music and what is in the middle are never touched.
 */
object VClean {
    @Serializable data class Bin(val id: String, val pod: Boolean, val at: Long, val down: PDown? = null, val song: Song? = null)
    private const val DAY = 86_400_000L
    private val json = Json { ignoreUnknownKeys = true }
    private val local by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_clean", Context.MODE_PRIVATE) }
    private val gate = Mutex()

    private var ends: Set<String>? = null
    private val seen: Set<String> get() = ends ?: local.getStringSet("seen", emptySet())!!.toSet().also { ends = it }
    private fun mark(id: String, on: Boolean) { val s = seen; if (id in s == on) return; val n = if (on) s + id else s - id; ends = n; local.edit().putStringSet("seen", n).apply() }

    private var kept: List<Bin>? = null
    /** out of sight, waiting for their day to end */
    val bin: List<Bin> get() = kept ?: runCatching { json.decodeFromString<List<Bin>>(local.getString("bin", "[]")!!) }.getOrDefault(emptyList()).also { kept = it }
    private fun save(l: List<Bin>) { kept = l; local.edit().putString("bin", json.encodeToString(l)).apply() }
    fun hidden(id: String) = bin.any { it.id == id }
    fun bytes() = bin.filter { it.pod && it.down?.ep?.yt == false }.sumOf { PLib.bytes(it.id) }

    /** each time the place of a video is kept: at the end it is seen, before that it isn't any more */
    fun video(id: String, ms: Long, total: Long) {
        if (id !in TState.downloaded || total <= 0) return
        if (DatabaseHelper.isVideoWatched(ms, total / 1000)) mark(id, true) else if (ms > 15_000) mark(id, false)
    }
    fun episode(id: String, done: Boolean) { if (done && id in PLib.downloads) mark(id, true) else if (!done) mark(id, false) }

    /** what may go now, by the choices of the user */
    suspend fun run() = gate.withLock {
        val now = System.currentTimeMillis()
        val old = bin.filter { now - it.at >= DAY }
        if (old.isNotEmpty()) { save(bin - old.toSet()); old.forEach { wipe(it) }; TState.reload() }
        if (!V.autoDel) return@withLock
        val all = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }
        val s = seen; val playing = PlayingQueue.getCurrent()?.url?.toID()
        val videos = all.filter { d -> val id = d.download.videoId; id !in MLib.downloads && id !in PLib.downloads && !hidden(id) && d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished } }
            .reversed().drop(V.keepVideos).filter { it.download.videoId in s && it.download.videoId != playing }
        val app = LibreTubeApp.instance
        val eps = PLib.downloads.values.filter { PLib.progress(app, it.ep.id) == 100 }.reversed().drop(V.keepEps)
            .filter { it.ep.id in s && it.ep.id != Pod.ep?.id && !VMoments.has(it.ep.id) && !VMarathon.has(it.ep.id) && PLib.at(it.ep.id).let { h -> h == null || h.done || h.ms < 15_000 } }
        if (videos.isEmpty() && eps.isEmpty()) return@withLock
        save(bin + videos.map { Bin(it.download.videoId, false, now) } + eps.map { Bin(it.ep.id, true, now, it, MLib.downloads[it.ep.id]) })
        eps.forEach { PLib.take(it.ep.id); if (it.ep.yt) MLib.take(it.ep.id) }
        TState.reload(); PLib.touch()
    }
    private suspend fun wipe(b: Bin) = withContext(Dispatchers.IO) {
        mark(b.id, false)
        // asked for again meanwhile: then it stays
        if (b.pod && b.id in PLib.downloads) return@withContext
        if (b.pod && b.down?.ep?.yt == false) PodDl.drop(b.id) else runCatching { Database.downloadDao().findById(b.id)?.let { DownloadHelper.deleteDownloadIncludingFiles(it) } }
    }

    /** "Desfazer": they come back and stay until they are seen again */
    fun undo(only: String? = null) {
        val l = bin.filter { only == null || it.id == only }; if (l.isEmpty()) return
        save(bin - l.toSet())
        l.forEach { b -> mark(b.id, false); b.down?.let { PLib.give(it) }; b.song?.let { MLib.give(it) } }
        TState.refresh(); PLib.touch()
    }
    /** asked to download something that is only out of sight: it just comes back. false = it isn't here */
    fun back(id: String): Boolean { if (!hidden(id)) return false; undo(id); return true }
    fun label(): String? { val n = bin.size; if (n == 0) return null; val p = bin.count { it.pod }
        val w = if (p == n) "ouvido" else "visto"; return if (n == 1) "Apaguei 1 já $w" else "Apaguei $n já ${w}s" }
}
