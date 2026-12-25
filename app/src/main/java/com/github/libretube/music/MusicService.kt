package com.github.libretube.music

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.TState
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.launch

/**
 * VIBE: keeps music and podcast playing with the screen off, draws the notification and is what the car (Android Auto)
 * talks to. Only the car, the phone's own system and this app may connect.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class MusicService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    /** stands in while nothing plays yet: the car opens the service before any music */
    private var idle: ExoPlayer? = null

    /** the notification, headphones and the car talk to this one, so next/previous follow the queues of the app */
    private class Face(p: Player) : androidx.media3.common.ForwardingSimpleBasePlayer(p) {
        override fun getState(): State {
            val s = super.getState()
            return s.buildUpon().setAvailableCommands(s.availableCommands.buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS).build()).build()
        }
        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            when (seekCommand) {
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> later { if (Now.pod) Pod.seekBy(15) else Mus.next() }
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> later { Now.prev() }
                Player.COMMAND_SEEK_BACK -> later { if (Now.pod) Pod.seekBy(-15) else Mus.seek(Mus.position - 15_000) }
                Player.COMMAND_SEEK_FORWARD -> later { if (Now.pod) Pod.seekBy(15) else Mus.seek(Mus.position + 15_000) }
                else -> later { if (Now.pod) Pod.seek(positionMs) else Mus.seek(positionMs) }
            }
            return Futures.immediateVoidFuture()
        }
        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> { later { if (playWhenReady != Now.wanted) Now.toggle() }; return Futures.immediateVoidFuture() }
        override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()
        /** what was chosen in the car */
        override fun handleSetMediaItems(items: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> { items.getOrNull(startIndex.coerceAtLeast(0))?.let { i -> later { Car.play(i) } }; return Futures.immediateVoidFuture() }
        private fun later(f: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post(f) }
    }

    private val screen = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (!V.screenOff && Now.wanted) Now.toggle() } }

    override fun onCreate() { super.onCreate(); Mus.service = this; registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF)); attach() }

    /** opened with the app closed: the notification has to be there in seconds, before the song is ready; the player's own one takes its place */
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.getBooleanExtra(FAST, false) == true) {
            val m = androidx.core.app.NotificationManagerCompat.from(this)
            m.createNotificationChannel(androidx.core.app.NotificationChannelCompat.Builder(androidx.media3.session.DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID, androidx.core.app.NotificationManagerCompat.IMPORTANCE_LOW).setName("Tocando agora").build())
            val n = androidx.core.app.NotificationCompat.Builder(this, androidx.media3.session.DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID).setSmallIcon(com.github.libretube.R.drawable.vibe_status).setContentTitle(Now.title ?: "Vibe").setContentText("Abrindo…").build()
            runCatching { androidx.core.app.ServiceCompat.startForeground(this, androidx.media3.session.DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, n, if (android.os.Build.VERSION.SDK_INT >= 29) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0) }
            // it couldn't play: the notification doesn't stay there alone
            TState.scope.launch { kotlinx.coroutines.delay(45_000); if (Mus.service === this@MusicService && !Now.wanted) runCatching { stopForeground(STOP_FOREGROUND_REMOVE) } }
        }
        return super.onStartCommand(i, flags, id)
    }

    fun attach() {
        val real = Mus.player
        val p = real ?: idle ?: ExoPlayer.Builder(this).build().also { idle = it }
        val f = Face(p); val s = session
        if (s != null) { s.player = f; if (real != null) { if (!isSessionAdded(s)) addSession(s); idle?.release(); idle = null }; return }
        val open = PendingIntent.getActivity(this, 7, (if (com.github.libretube.BuildConfig.TV) packageManager.getLeanbackLaunchIntentForPackage(packageName) ?: Intent() else Intent(this, MainActivity::class.java)).putExtra(OPEN, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, f, Car).setId("vibe").setSessionActivity(open).build()
        if (real != null) session?.let { addSession(it) }
    }

    fun refresh() {}
    fun detach() { session?.run { runCatching { removeSession(this) }; release() }; session = null; idle?.release(); idle = null }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? { if (session == null) attach(); return session }
    override fun onTaskRemoved(rootIntent: Intent?) { if (VLink.door(rootIntent)) return; if (!Now.wanted) { if (Now.pod) Pod.stop(); Mus.stop(); stopSelf() } }
    override fun onDestroy() { runCatching { unregisterReceiver(screen) }; detach(); if (Mus.service === this) Mus.service = null; super.onDestroy() }

    companion object { const val OPEN = "lumen_open_music"; const val FAST = "vibe_fast" }
}

/** what the car shows: the lists of the app, with big buttons; the voice search plays the first song found */
@androidx.annotation.OptIn(UnstableApi::class)
object Car : MediaLibraryService.MediaLibrarySession.Callback {
    private val trusted = setOf("com.google.android.projection.gearhead", "com.google.android.embedded.projection", "com.google.android.carassistant", "com.google.android.googlequicksearchbox", "com.android.bluetooth", "com.google.android.bluetooth", "com.android.systemui", "com.miui.systemui", "com.google.android.wearable.app")
    override fun onConnect(session: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
        if (c.isTrusted || c.packageName in trusted || c.uid == android.os.Process.myUid() || session.isMediaNotificationController(c)) super.onConnect(session, c) else MediaSession.ConnectionResult.reject()

    private fun <T> async(f: suspend () -> T): ListenableFuture<T> { val r = SettableFuture.create<T>(); TState.scope.launch { try { r.set(f()) } catch (e: Exception) { r.setException(e) } }; return r }
    private fun folder(id: String, t: String, art: String? = null) = MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder().setTitle(t).setIsBrowsable(true).setIsPlayable(false).setArtworkUri(web(art)).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()
    /** the car only opens pictures from the internet */
    private fun web(a: String?) = a?.takeIf { it.startsWith("http") }?.toUri()
    private fun leaf(id: String, t: String, s: String, art: String?) = MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder().setTitle(t).setArtist(s).setIsBrowsable(false).setIsPlayable(true).setArtworkUri(web(art)).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()

    override fun onGetLibraryRoot(session: MediaLibraryService.MediaLibrarySession, b: MediaSession.ControllerInfo, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(folder("root", "Vibe"), p))
    override fun onGetItem(session: MediaLibraryService.MediaLibrarySession, b: MediaSession.ControllerInfo, id: String): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(folder(id, "Vibe"), null))

    private val songs = HashMap<String, List<Song>>(); private val eps = HashMap<String, List<Episode>>()
    private fun list(k: String, l: List<Song>) = l.also { songs[k] = it }.mapIndexed { i, s -> leaf("s|$k|$i", s.title, s.artist, s.art) }
    private fun pods(k: String, l: List<Episode>) = l.also { eps[k] = it }.mapIndexed { i, e -> leaf("e|$k|$i", e.title, e.showTitle, e.art) }

    private suspend fun children(id: String): List<MediaItem> = when {
        id == "root" -> listOf(folder("recent", "Recentes"), folder("lib", "Biblioteca"), folder("down", "Downloads"), folder("pod", "Podcast"))
        id == "recent" -> list("recent", MLib.recent.take(50))
        id == "down" -> list("down", MLib.downloads.values.filter { MLib.downloaded(it.id) })
        id == "lib" -> { runCatching { MApi.loadAccount() }; listOf(folder("likes", "Músicas curtidas")) + MLib.saved.lists.map { folder("l|${it.id}", it.name, it.songs.firstOrNull()?.art) } + MApi.account.lists.map { folder("a|${it.id}", it.title, it.art) } }
        id == "likes" -> list("likes", (MLib.saved.likes + MApi.account.likes).distinctBy { it.id })
        id.startsWith("l|") -> list(id, MLib.list(id.drop(2))?.songs.orEmpty())
        id.startsWith("a|") -> list(id, MApi.accountSongs(id.drop(2)))
        id == "pod" -> pods("pod", PLib.going.map { it.ep }) + PLib.follows.map { folder("p|${it.id}", it.title, it.art) }
        id.startsWith("p|") -> pods(id, PLib.follow(id.drop(2))?.let { PApi.page(it).eps.take(40) }.orEmpty())
        else -> emptyList()
    }.take(200)

    override fun onGetChildren(session: MediaLibraryService.MediaLibrarySession, b: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        async { val l = runCatching { children(parentId) }.getOrDefault(emptyList()); LibraryResult.ofItemList(ImmutableList.copyOf(l.drop(page * pageSize.coerceAtMost(500)).take(pageSize)), params) }

    override fun onSearch(session: MediaLibraryService.MediaLibrarySession, b: MediaSession.ControllerInfo, q: String, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<Void>> =
        async { val l = runCatching { list("q", MApi.songs(q)) }.getOrDefault(emptyList()); session.notifySearchResultChanged(b, q, l.size, p); LibraryResult.ofVoid() }
    override fun onGetSearchResult(session: MediaLibraryService.MediaLibrarySession, b: MediaSession.ControllerInfo, q: String, page: Int, pageSize: Int, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        async { val l = runCatching { songs["q"]?.let { list("q", it) } ?: list("q", MApi.songs(q)) }.getOrDefault(emptyList()); LibraryResult.ofItemList(ImmutableList.copyOf(l.drop(page * pageSize.coerceAtMost(500)).take(pageSize)), p) }

    /** the items pass as they are: [play] knows what each one means */
    override fun onAddMediaItems(session: MediaSession, c: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(items)

    fun play(i: MediaItem) {
        val q = i.requestMetadata.searchQuery
        if (q != null) { TState.scope.launch { val l = if (q.isBlank()) MLib.recent else runCatching { MApi.songs(q) }.getOrDefault(emptyList()); if (l.isNotEmpty()) Mus.play(if (q.isBlank()) l else l.take(1), 0, "Busca por voz") }; return }
        val p = i.mediaId.split("|"); if (p.size < 3) return
        val k = p.drop(1).dropLast(1).joinToString("|"); val n = p.last().toIntOrNull() ?: return
        if (p[0] == "s") songs[k]?.let { Mus.play(it, n, "Android Auto") } else eps[k]?.getOrNull(n)?.let { Pod.play(it, "Android Auto") }
    }
}
