package com.github.libretube.music

import android.net.Uri
import androidx.core.net.toUri
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.helpers.IntentHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.fragments.PlayerFragment
import com.github.libretube.ui.tubio.*
import com.github.libretube.util.PlayingQueue
import com.github.libretube.extensions.toID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** VIBE: a link that came from another app opens here, on the right side: video, music or podcast */
object VLink {
    const val EXTRA = "vibe_link"
    /** the little screen that receives a shared link closes at once: that isn't the user closing the app */
    fun door(i: android.content.Intent?) = i?.component?.className?.endsWith("RouterActivity") == true
    private val music = setOf("music.youtube.com")
    /** the first link of a shared text ("Olha isso: https://…") */
    fun find(t: String?): Uri? = t?.let { Regex("https?://[^\\s<>\"]+").find(it)?.value?.trimEnd('.', ',', ')', ';', '!', '?', '\'')?.toUri() }

    suspend fun open(a: MainActivity, h: MHost, text: String) {
        val u = find(text) ?: run { a.tToast("Esse texto não tem um link que o Vibe abre"); return }
        val host = u.host.orEmpty().removePrefix("www.").removePrefix("m."); val path = u.pathSegments.orEmpty(); val song = host in music
        when {
            host == "podcasts.apple.com" -> { val id = path.lastOrNull { it.startsWith("id") }?.drop(2)?.takeIf { x -> x.isNotEmpty() && x.all { it.isDigit() } }
                val s = id?.let { tTry { PApi.show(it) }.getOrNull() }
                if (s == null) a.tToast("Não achei esse podcast") else { h.toMode(2); h.openShow(s) } }
            !(host == "youtu.be" || host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com")) -> a.tToast("O Vibe abre links do YouTube, YouTube Music e Apple Podcasts")
            song && path.firstOrNull() == "browse" && path.getOrNull(1) != null -> { h.toMode(1); h.open(MCard(path[1], if (path[1].startsWith("MPRE")) "album" else if (path[1].startsWith("UC")) "artist" else "playlist", "")) }
            song && path.firstOrNull() == "channel" && path.getOrNull(1) != null -> { h.toMode(1); h.open(MCard(path[1], "artist", "")) }
            song && path.firstOrNull() == "playlist" -> u.getQueryParameter("list")?.let { l -> h.toMode(1); h.open(MCard("VL$l", if (l.startsWith("OLAK")) "album" else "playlist", "Playlist")) }
            else -> {
                val x = IntentHelper.resolveType(u); val id = x.getStringExtra(com.github.libretube.constants.IntentData.videoId)?.takeIf { it.length == 11 || TDemo.on }
                if (id == null) { h.toMode(0); if (!a.navigateToMediaByIntent(x)) a.tToast("Não consegui abrir esse link") } else video(a, h, id, song, path.firstOrNull() == "shorts", x)
            }
        }
    }

    private suspend fun video(a: MainActivity, h: MHost, id: String, song: Boolean, short: Boolean, x: android.content.Intent) {
        // already playing or waiting in the queue: goes there, never twice
        val q = Mus.queue.indexOfFirst { it.id == id }
        if (q >= 0 && Mus.active) { h.toMode(1); if (q != Mus.index) Mus.jump(q) else if (!Mus.wanted || Now.pod) Mus.resume(); h.openPlayer(); return }
        if (Pod.ep?.id == id) { h.toMode(2); Pod.resume(); h.openPlayer(); return }
        val down = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().findById(id) }.getOrNull() }?.takeIf { d -> d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished } }
        MLib.downloads[id]?.let { h.toMode(1); h.play(listOf(it), 0, "Downloads"); return }
        PLib.downloads[id]?.let { h.toMode(2); Pod.play(it.ep, "Downloads"); h.openPlayer(); return }
        // YouTube Music says what it is; without an answer the address decides
        val w = if (short || down != null) null else withTimeoutOrNull(5000) { tTry { MApi.whatIs(id) }.getOrNull() }
        when {
            w != null && w.first == "podcast" -> { h.toMode(2); Pod.play(Episode(id, "", w.second.artist, w.second.title, id, sec = w.second.sec, art = w.second.art, yt = true), "Link compartilhado"); h.openPlayer() }
            song || w?.first == "song" -> { h.toMode(1); h.play(listOf(w?.second ?: Song(id, "Música", "YouTube Music", art = "https://i.ytimg.com/vi/$id/hqdefault.jpg")), 0, "Link compartilhado") }
            else -> {
                h.toMode(0); h.shutPlayers()
                if (PlayingQueue.getCurrent()?.url?.toID() == id && a.supportFragmentManager.findFragmentById(com.github.libretube.R.id.container) is PlayerFragment) { a.runOnPlayerFragment { binding.playerMotionLayout.transitionToStart(); true }; return }
                if (down != null) a.openVideo(down.download.toStreamItem(), offline = true)
                else if (short) a.openVideo(StreamItem(url = "/watch?v=$id", type = "stream", isShort = true))
                else com.github.libretube.helpers.NavigationHelper.navigateVideo(a, com.github.libretube.parcelable.PlayerData(videoId = id, timestamp = x.getLongExtra(com.github.libretube.constants.IntentData.timeStamp, 0L)))
            }
        }
    }
}
