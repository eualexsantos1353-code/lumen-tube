package com.github.libretube.music

import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.github.libretube.LibreTubeApp
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.enums.FileType
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.parcelable.DownloadData
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.ui.tubio.TState
import com.github.libretube.ui.tubio.tToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.io.path.fileSize

@Serializable data class MList(val id: String, val name: String, val songs: List<Song> = emptyList())
@Serializable data class MSaved(
    val likes: List<Song> = emptyList(), val lists: List<MList> = listOf(MList("fav", "Favoritas")),
    val artists: List<MCard> = emptyList(), val albums: List<MCard> = emptyList()
)
/** what this phone was playing: kept out of the backup, it only makes sense here */
@Serializable data class MPlace(val queue: List<Song> = emptyList(), val index: Int = 0, val ms: Long = 0, val origin: String = "", val inOrder: Boolean = false)

/**
 * LUMEN: everything the user keeps in Música lives on this phone. Likes, playlists and followed artists are inside the
 * app's settings, so "Backup e restauração" takes them along; nothing is ever written to the YouTube account.
 */
object MLib {
    private val json = Json { ignoreUnknownKeys = true }
    private const val KEY = "lumen_music_library"
    private val local by lazy { LibreTubeApp.instance.getSharedPreferences("lumen_music", Context.MODE_PRIVATE) }
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)

    @Volatile private var cache: Pair<String, MSaved>? = null
    var saved: MSaved
        get() {
            val raw = PreferenceHelper.getString(KEY, "")
            cache?.let { if (it.first == raw) return it.second }
            return (runCatching { json.decodeFromString<MSaved>(raw) }.getOrNull() ?: MSaved()).also { cache = raw to it }
        }
        private set(v) { val raw = json.encodeToString(v); PreferenceHelper.putString(KEY, raw); cache = raw to v; bump() }

    // ---------------- likes ----------------
    fun liked(id: String?) = saved.likes.any { it.id == id }
    fun toggleLike(c: Context, s: Song) {
        val on = !liked(s.id)
        saved = saved.run { copy(likes = if (on) listOf(s) + likes else likes.filter { it.id != s.id }) }
        c.tToast(if (on) "Curtida neste celular" else "Saiu das curtidas deste celular")
    }

    // ---------------- playlists of this phone ----------------
    fun list(id: String) = saved.lists.firstOrNull { it.id == id }
    fun createList(name: String, first: Song? = null): MList {
        val l = MList("l" + System.currentTimeMillis(), name.trim(), listOfNotNull(first))
        saved = saved.run { copy(lists = lists + l) }
        return l
    }
    fun renameList(id: String, name: String) { saved = saved.run { copy(lists = lists.map { if (it.id == id) it.copy(name = name.trim()) else it }) } }
    fun deleteList(id: String) { saved = saved.run { copy(lists = lists.filter { it.id != id }) } }
    fun toggleIn(id: String, s: Song): Boolean {
        val on = list(id)?.songs?.none { it.id == s.id } ?: return false
        saved = saved.run { copy(lists = lists.map { l -> if (l.id != id) l else l.copy(songs = if (on) l.songs + s else l.songs.filter { it.id != s.id }) }) }
        return on
    }

    // ---------------- artists and albums ----------------
    fun follows(id: String?) = saved.artists.any { it.id == id }
    fun toggleFollow(c: Context, a: MCard) {
        val on = !follows(a.id)
        saved = saved.run { copy(artists = if (on) listOf(a) + artists else artists.filter { it.id != a.id }) }
        c.tToast(if (on) "Seguindo ${a.title} neste celular" else "Você deixou de seguir ${a.title} neste celular")
    }
    fun hasAlbum(id: String?) = saved.albums.any { it.id == id }
    fun toggleAlbum(c: Context, a: MCard) {
        val on = !hasAlbum(a.id)
        saved = saved.run { copy(albums = if (on) listOf(a) + albums else albums.filter { it.id != a.id }) }
        c.tToast(if (on) "Salvo na Biblioteca deste celular" else "Saiu da Biblioteca")
    }

    // ---------------- what was played here ----------------
    private inline fun <reified T> readLocal(key: String, empty: T): T = runCatching { json.decodeFromString<T>(local.getString(key, "").orEmpty()) }.getOrDefault(empty)
    private var recentCache: List<Song>? = null
    val recent: List<Song> get() = recentCache ?: readLocal("recent", emptyList<Song>()).also { recentCache = it }
    fun played(s: Song) {
        val l = (listOf(s) + recent.filter { it.id != s.id }).take(120)
        recentCache = l
        local.edit().putString("recent", json.encodeToString(l)).apply()
        bump()
    }
    var place: MPlace
        get() = readLocal("place", MPlace())
        set(v) = local.edit().putString("place", json.encodeToString(v)).apply()

    /** one mix per artist of what was played or liked here, newest first */
    fun mixes(): List<Song> = (recent.take(40) + saved.likes.take(40)).distinctBy { it.artist.substringBefore(",").trim().lowercase() }.filter { it.artist.isNotBlank() }.take(8)

    // ---------------- settings ----------------
    /** 0 Normal, 1 Alta, 2 Muito alta (only offered once an account answer really had it) */
    var qualityWifi get() = PreferenceHelper.getInt("lumen_music_q_wifi", 2).coerceAtMost(topQuality); set(v) = PreferenceHelper.putInt("lumen_music_q_wifi", v)
    var qualityData get() = PreferenceHelper.getInt("lumen_music_q_data", 0).coerceAtMost(topQuality); set(v) = PreferenceHelper.putInt("lumen_music_q_data", v)
    val topQuality get() = if (local.getBoolean("premium", false)) 2 else 1
    fun sawPremium() { if (!local.getBoolean("premium", false)) { local.edit().putBoolean("premium", true).apply(); bump() } }
    val qualityNames = listOf("Normal", "Alta", "Muito alta")
    var crossfade get() = PreferenceHelper.getInt("lumen_music_crossfade", 0); set(v) = PreferenceHelper.putInt("lumen_music_crossfade", v)
    var loopOnData get() = PreferenceHelper.getBoolean("lumen_music_loop_data", false); set(v) = PreferenceHelper.putBoolean("lumen_music_loop_data", v)
    var history get() = PreferenceHelper.getBoolean("lumen_music_history", false); set(v) = PreferenceHelper.putBoolean("lumen_music_history", v)

    // ---------------- downloads (sound, cover and lyrics) ----------------
    private var dlCache: Map<String, Song>? = null
    /** songs the user asked to download; the file itself is in the app's own downloads */
    val downloads: Map<String, Song> get() = dlCache ?: readLocal("downloads", emptyMap<String, Song>()).also { dlCache = it }
    private fun saveDownloads(m: Map<String, Song>) { dlCache = m; local.edit().putString("downloads", json.encodeToString(m)).apply(); bump() }
    fun downloaded(id: String) = id in downloads && id in TState.downloaded
    fun waiting(id: String) = id in downloads && id !in TState.downloaded

    private val dir get() = File(LibreTubeApp.instance.filesDir, "music").apply { mkdirs() }
    fun coverFile(id: String) = File(dir, "$id.jpg").takeIf { it.length() > 0 }
    fun savedLyrics(id: String): Lyrics? = runCatching { json.decodeFromString<Lyrics>(File(dir, "$id.json").readText()) }.getOrNull()
    fun cover(s: Song): String? = if (s.id in downloads) coverFile(s.id)?.let { "file://" + it.path } ?: s.art else s.art

    /** the finished sound file of a downloaded song */
    suspend fun soundFile(id: String): String? = withContext(Dispatchers.IO) {
        if (id !in downloads) return@withContext null
        val i = Database.downloadDao().findById(id)?.downloadItems?.firstOrNull { it.type == FileType.AUDIO && it.isFinished } ?: return@withContext null
        i.path.toUri().toString()
    }

    private var runner: Job? = null
    class Progress(val done: Int, val total: Int)
    @Volatile var progress: Progress? = null; private set
    private var batch: Set<String> = emptySet()

    fun download(c: Context, songs: List<Song>) {
        val todo = songs.filter { it.id !in TState.downloaded || it.id !in downloads }
        if (todo.isEmpty()) { c.tToast("Já está tudo baixado"); return }
        saveDownloads(downloads + todo.associateBy { it.id })
        batch = batch + todo.map { it.id }
        c.tToast(if (todo.size == 1) "Baixando ${todo[0].title}" else "Baixando ${todo.size} músicas")
        resume(c)
    }

    /** goes on with what is missing, one song at a time; also called when the app opens, so a closed app loses nothing */
    fun resume(c: Context) {
        if (runner?.isActive == true) return
        val app = c.applicationContext
        runner = TState.scope.launch {
            TState.reload()
            val failed = mutableSetOf<String>()
            while (true) {
                val s = downloads.values.firstOrNull { it.id !in TState.downloaded && it.id !in failed } ?: break
                if (batch.isEmpty()) batch = downloads.keys.filter { it !in TState.downloaded }.toSet()
                progress = Progress(batch.count { it in TState.downloaded }, batch.size); bump()
                if (!fetch(app, s)) { failed += s.id; if (!com.github.libretube.helpers.NetworkHelper.isNetworkAvailable(app)) break }
            }
            val n = batch.count { it in TState.downloaded }
            if (batch.isNotEmpty() && failed.isEmpty() && n > 0) app.tToast(if (n == 1) "Música baixada" else "$n músicas baixadas")
            if (failed.isNotEmpty()) app.tToast("${failed.size} não baixou agora. Toca em baixar pra tentar de novo")
            progress = null; batch = emptySet(); bump()
        }
    }

    private suspend fun fetch(app: Context, s: Song): Boolean {
        // cover and lyrics first: they are small and make the song whole without internet
        withContext(Dispatchers.IO) {
            if (coverFile(s.id) == null) s.art?.let { runCatching { ImageHelper.downloadImage(app, it, File(dir, "${s.id}.jpg").toPath()) } }
            val f = File(dir, "${s.id}.json")
            if (!f.exists()) runCatching { MApi.lyrics(s, s.sec, own = true)?.let { f.writeText(json.encodeToString(it)) } }
        }
        val old = withContext(Dispatchers.IO) { Database.downloadDao().findById(s.id) }
        if (old == null || old.downloadItems.none { it.type == FileType.AUDIO }) {
            val data = withContext(Dispatchers.IO) { runCatching { pick(s.id) }.getOrNull() } ?: return false
            DownloadHelper.startDownloadService(app, data)
        } else {
            app.startService(android.content.Intent(app, com.github.libretube.services.DownloadService::class.java).setAction(com.github.libretube.services.DownloadService.ACTION_RESUME_ALL))
        }
        var last = -1L; var stuck = 0
        while (stuck < 45) {
            delay(1000)
            if (s.id !in downloads) return true // canceled
            val i = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().findById(s.id) }.getOrNull() }?.downloadItems.orEmpty()
            if (i.isNotEmpty() && i.all { it.isFinished }) { TState.reload(); return true }
            val size = withContext(Dispatchers.IO) { i.sumOf { runCatching { it.path.fileSize() }.getOrDefault(0L) } }
            if (size == last) stuck++ else { stuck = 0; last = size }
        }
        return false
    }

    /** the best sound the chosen Wi-Fi quality allows */
    private suspend fun pick(id: String): DownloadData? {
        val st = MediaServiceRepository.instance.getStreams(id)
        val a = bestAudio(st.audioStreams.filter { !it.quality.isNullOrEmpty() && !it.format.isNullOrEmpty() }, maxBitrate(qualityWifi)) ?: return null
        return DownloadData(id, null, null, a.format, a.quality, a.audioTrackLocale, null)
    }
    fun maxBitrate(q: Int) = when (q) { 0 -> 96_000; 1 -> 175_000; else -> Int.MAX_VALUE }
    fun bestAudio(l: List<PipedStream>, max: Int): PipedStream? {
        val ok = l.filter { it.audioTrackType == "ORIGINAL" || it.audioTrackType == null }.ifEmpty { l }.filter { it.isDrc != true }.ifEmpty { l }
        return ok.filter { (it.bitrate ?: 0) <= max }.maxByOrNull { it.bitrate ?: 0 } ?: ok.minByOrNull { it.bitrate ?: 0 }
    }

    fun remove(c: Context, ids: Collection<String>, quiet: Boolean = false) {
        saveDownloads(downloads - ids.toSet()); batch = batch - ids.toSet()
        if (!quiet) c.tToast(if (ids.size == 1) "Download removido deste celular" else "Downloads removidos deste celular")
        TState.scope.launch {
            withContext(Dispatchers.IO) {
                ids.forEach { id ->
                    runCatching { Database.downloadDao().findById(id)?.let { DownloadHelper.deleteDownloadIncludingFiles(it) } }
                    File(dir, "$id.jpg").delete(); File(dir, "$id.json").delete()
                }
            }
            TState.reload(); bump()
        }
    }

    fun toggleDownload(c: Context, s: Song) = if (s.id in downloads) remove(c, listOf(s.id)) else download(c, listOf(s))
}
