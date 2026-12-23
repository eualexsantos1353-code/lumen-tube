package com.github.libretube.music

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.github.libretube.ui.activities.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** LUMEN: keeps the music playing with the screen off and draws its notification (anterior, tocar, próxima) */
@androidx.annotation.OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null
    private var face: Face? = null

    /** the notification and headphones talk to this one, so next/previous follow the queue of [Mus] */
    private class Face(p: Player) : androidx.media3.common.ForwardingSimpleBasePlayer(p) {
        override fun getState(): State {
            val s = super.getState()
            return s.buildUpon().setAvailableCommands(s.availableCommands.buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()).build()
        }
        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            when (seekCommand) {
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> later { Mus.next() }
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> later { Mus.prev() }
                else -> later { Mus.seek(positionMs) }
            }
            return Futures.immediateVoidFuture<Any>()
        }
        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> { later { if (playWhenReady) Mus.resume() else Mus.pause() }; return Futures.immediateVoidFuture<Any>() }
        private fun later(f: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post(f) }
    }

    override fun onCreate() { super.onCreate(); Mus.service = this; attach() }

    fun attach() {
        val p = Mus.player ?: return
        val f = Face(p)
        face = f
        val s = session
        if (s != null) { s.player = f; return }
        val open = PendingIntent.getActivity(this, 7, Intent(this, MainActivity::class.java).putExtra(OPEN, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, f).setId("lumen-music").setSessionActivity(open).build().also { addSession(it) }
    }

    fun refresh() {}
    fun detach() { session?.run { removeSession(this); release() }; session = null; face = null }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) { if (!Mus.playing) Mus.stop() }
    override fun onDestroy() { detach(); if (Mus.service === this) Mus.service = null; super.onDestroy() }

    companion object { const val OPEN = "lumen_open_music" }
}
