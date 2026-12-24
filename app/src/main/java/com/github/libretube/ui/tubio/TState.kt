package com.github.libretube.ui.tubio

import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.github.libretube.LibreTubeApp
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.PlaylistsHelper
import com.github.libretube.api.SubscriptionHelper
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.enums.PlaylistType
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.helpers.TubioWatchLater
import com.github.libretube.parcelable.DownloadData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * LUMEN TUBIO: saved / liked / downloaded / subscribed state, the same on every screen. Everything lives on this
 * phone: likes and saves are local playlists, never written to the YouTube account.
 */
object TState {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val changed = MutableLiveData(0)

    @Volatile var saved: Set<String> = emptySet(); private set
    @Volatile var liked: Set<String> = emptySet(); private set
    @Volatile var inPlaylists: Set<String> = emptySet(); private set
    @Volatile var downloaded: Set<String> = emptySet(); private set
    @Volatile var downloading: Set<String> = emptySet(); private set
    @Volatile var subscribed: Set<String> = emptySet(); private set
    val disliked: Set<String> get() = PreferenceHelper.getStringSet(KEY_DISLIKED, emptySet())

    private const val KEY_DISLIKED = "tubio_disliked"
    private const val LIKED_NAME = "Vídeos curtidos"

    private fun bump() = changed.postValue((changed.value ?: 0) + 1)

    private suspend fun videosOf(id: String) = PlaylistsHelper.getPlaylist(id, PlaylistType.PRIVATE).relatedStreams

    fun refresh() { scope.launch { reload() } }

    suspend fun reload() = withContext(Dispatchers.IO) {
        runCatching {
            val laterName = LibreTubeApp.instance.getString(com.github.libretube.R.string.tubio_watch_later)
            val others = mutableSetOf<String>()
            var s = emptySet<String>(); var l = emptySet<String>()
            PlaylistsHelper.getPlaylists().forEach { p ->
                val ids = videosOf(p.id ?: return@forEach).mapNotNull { it.url?.toID() }.toSet()
                when (p.name) { laterName -> s = ids; LIKED_NAME -> l = ids; else -> others += ids }
            }
            saved = s; liked = l; inPlaylists = others
        }
        runCatching {
            downloaded = Database.downloadDao().getAll().filter { d -> d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished } }
                .map { it.download.videoId }.filter { !com.github.libretube.music.VClean.hidden(it) }.toSet()
        }
        runCatching { subscribed = SubscriptionHelper.getSubscriptionChannelIds().map { it.toID() }.toSet() }
        bump()
    }

    suspend fun likedId(create: Boolean): String? {
        PlaylistsHelper.getPlaylists().firstOrNull { it.name == LIKED_NAME }?.id?.let { return it }
        if (!create) return null
        PlaylistsHelper.createPlaylist(LIKED_NAME)
        return PlaylistsHelper.getPlaylists().firstOrNull { it.name == LIKED_NAME }?.id
    }

    suspend fun likedVideos(): List<StreamItem> = withContext(Dispatchers.IO) { likedId(false)?.let { videosOf(it) }.orEmpty().reversed() }
    suspend fun savedVideos(c: Context): List<StreamItem> = withContext(Dispatchers.IO) {
        TubioWatchLater.playlistId(c)?.let { videosOf(it) }.orEmpty().reversed()
    }

    private suspend fun removeFrom(playlistId: String, videoId: String) {
        val i = videosOf(playlistId).indexOfFirst { it.url?.toID() == videoId }
        if (i >= 0) PlaylistsHelper.removeFromPlaylist(playlistId, videoId, i)
    }

    /** keeps the uploader name clean (the account's cards carry the views in it) */
    private fun clean(i: StreamItem) = if (i.uploaderName?.contains(" · ") == true) i.copy(uploaderName = TFmt.channel(i)) else i

    fun toggleSaved(c: Context, item: StreamItem, then: () -> Unit = {}) {
        val id = item.url?.toID() ?: return
        val on = id !in saved
        saved = if (on) saved + id else saved - id
        bump(); then()
        c.tToast(if (on) "Salvo em Assistir mais tarde" else "Removido de Assistir mais tarde")
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                if (on) TubioWatchLater.add(c, clean(item)) else TubioWatchLater.playlistId(c)?.let { removeFrom(it, id) }
            }.isSuccess
            if (!ok) { reload(); withContext(Dispatchers.Main) { c.tToast("Não deu pra salvar agora"); then() } }
        }
    }

    fun toggleLiked(c: Context, item: StreamItem) {
        val id = item.url?.toID() ?: return
        val on = id !in liked
        liked = if (on) liked + id else liked - id
        if (on) setDisliked(id, false)
        bump()
        if (on) c.tToast("Curtido neste celular")
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (on) likedId(true)?.let { PlaylistsHelper.addToPlaylist(it, clean(item)) } else likedId(false)?.let { removeFrom(it, id) }
            }
        }
    }

    private fun setDisliked(id: String, on: Boolean) {
        val now = disliked
        PreferenceHelper.putStringSet(KEY_DISLIKED, if (on) now + id else now - id)
        if (!on && id in now) TubioHidden.showVideo(id)
    }

    /** "Não gostei" stays on this phone: it only changes what Início shows here */
    fun toggleDisliked(c: Context, item: StreamItem) {
        val id = item.url?.toID() ?: return
        val on = id !in disliked
        setDisliked(id, on)
        if (on) {
            if (id in liked) {
                liked = liked - id
                scope.launch(Dispatchers.IO) { runCatching { likedId(false)?.let { removeFrom(it, id) } } }
            }
            TubioHidden.hideVideo(item)
            c.tToast("Marcado só neste celular")
        }
        bump()
    }

    fun removeFromPlaylists(c: Context, item: StreamItem, then: () -> Unit) {
        val id = item.url?.toID() ?: return
        inPlaylists = inPlaylists - id
        then(); c.tToast("Removido da playlist")
        scope.launch(Dispatchers.IO) {
            runCatching {
                val laterName = c.getString(com.github.libretube.R.string.tubio_watch_later)
                PlaylistsHelper.getPlaylists().filter { it.name != laterName && it.name != LIKED_NAME }.forEach { p -> removeFrom(p.id!!, id) }
            }
        }
    }

    // ---------------- subscriptions (local only) ----------------
    fun isSubscribed(url: String?) = url?.toID()?.let { it in subscribed } == true

    fun toggleSubscribed(c: Context, channelUrl: String, name: String, avatar: String?, verified: Boolean, then: () -> Unit = {}) {
        val id = channelUrl.toID()
        val on = id !in subscribed
        subscribed = if (on) subscribed + id else subscribed - id
        bump()
        c.tToast(if (on) "Inscrito em $name" else "Inscrição em $name cancelada")
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (on) SubscriptionHelper.subscribe(id, name, avatar, verified) else SubscriptionHelper.unsubscribe(id)
                }
            }
            then()
        }
    }

    // ---------------- downloads ----------------
    private val watchers = HashMap<String, Job>()

    fun toggleDownload(c: Context, item: StreamItem, then: () -> Unit = {}) {
        val id = item.url?.toID() ?: return
        when (id) {
            in downloaded -> {
                downloaded = downloaded - id; bump(); then()
                c.tToast("Download removido")
                scope.launch(Dispatchers.IO) { runCatching { Database.downloadDao().findById(id)?.let { DownloadHelper.deleteDownloadIncludingFiles(it) } }; reload() }
            }
            in downloading -> c.tToast("Já está baixando")
            else -> {
                if (com.github.libretube.music.VClean.back(id)) { c.tToast("Ainda estava aqui: voltou pros Downloads"); then(); return }
                com.github.libretube.music.V.blocked()?.let { c.tToast(it); return }
                downloading = downloading + id; bump(); then()
                c.tToast("Baixando…")
                val app = c.applicationContext
                scope.launch {
                    val data = withContext(Dispatchers.IO) { runCatching { pickFormats(id) } }
                    val d = data.getOrNull()
                    if (d == null) {
                        downloading = downloading - id; bump(); then()
                        app.tToast(data.exceptionOrNull()?.message?.takeIf { "Ao vivo" in it } ?: if (data.isFailure) com.github.libretube.helpers.VErr.video(data.exceptionOrNull()?.message) else "Este vídeo não pode ser baixado")
                        return@launch
                    }
                    DownloadHelper.startDownloadService(app, d)
                    watch(app, id, then)
                }
            }
        }
    }

    /** follows a running download until it ends, so that the check appears on every screen */
    fun watch(app: Context, id: String, then: () -> Unit = {}) {
        if (watchers[id]?.isActive == true) return
        downloading = downloading + id; bump()
        watchers[id] = scope.launch {
            var last = -1L; var stuck = 0
            while (true) {
                delay(1500)
                val d = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().findById(id) }.getOrNull() }
                val items = d?.downloadItems.orEmpty()
                if (items.isNotEmpty() && items.all { it.isFinished }) {
                    downloading = downloading - id; downloaded = downloaded + id; bump(); then()
                    app.tToast("Download concluído")
                    return@launch
                }
                val size = withContext(Dispatchers.IO) { items.sumOf { runCatching { java.nio.file.Files.size(it.path) }.getOrDefault(0L) } }
                if (size == last) stuck++ else { stuck = 0; last = size }
                if (stuck > 60) { // 90 s without a single byte: paused or failed
                    downloading = downloading - id; bump(); then()
                    app.tToast("O download parou. Toca em baixar pra tentar de novo")
                    withContext(Dispatchers.IO) { runCatching { d?.let { DownloadHelper.deleteDownloadIncludingFiles(it) } } }
                    return@launch
                }
            }
        }
    }

    /** best video up to the chosen quality (mp4 first) + best original audio */
    suspend fun pickFormats(videoId: String): DownloadData? {
        val streams = MediaServiceRepository.instance.getStreams(videoId)
        if (streams.isLive) error("Ao vivo não pode ser baixado")
        val maxH = PreferenceHelper.getString("tubio_auto_dl_quality", "720").filter { it.isDigit() }.toIntOrNull() ?: 720
        fun ok(s: PipedStream) = !s.quality.isNullOrEmpty() && !s.format.isNullOrEmpty()
        val video = streams.videoStreams.filter { minOf(it.height ?: 0, it.width ?: Int.MAX_VALUE) in 1..maxH && ok(it) }
            .sortedWith(compareByDescending<PipedStream> { it.height ?: 0 }
                .thenByDescending { if (it.codec?.startsWith("avc") == true) 1 else 0 }
                .thenByDescending { if (it.mimeType?.contains("mp4") == true) 1 else 0 })
            .firstOrNull() ?: streams.videoStreams.filter(::ok).minByOrNull { it.height ?: Int.MAX_VALUE }
        val audio = streams.audioStreams.filter(::ok)
            .sortedWith(compareByDescending<PipedStream> { if (it.audioTrackType == "ORIGINAL" || it.audioTrackType == null) 1 else 0 }
                .thenByDescending { if (it.isDrc == true) 0 else 1 }
                .thenByDescending { if (it.mimeType?.contains("mp4") == true) 1 else 0 }
                .thenByDescending { it.bitrate ?: 0 })
            .firstOrNull()
        if (video == null && audio == null) return null
        return DownloadData(videoId, video?.format, video?.quality, audio?.format, audio?.quality, audio?.audioTrackLocale, null)
    }
}
