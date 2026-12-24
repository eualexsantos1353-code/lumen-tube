package com.github.libretube.music

import android.content.Context
import android.view.View
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.ContentItem
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * VIBE: one search for everything. Videos, music and podcasts are asked at the same time, each to its own source, and
 * show up as they arrive; a source that fails just isn't there. Each screen puts its own kind first.
 */
class VFind(private val c: Context, private val changed: () -> Unit) {
    var videos: List<ContentItem>? = null; private set
    /** live right now, asked for apart: goes above everything */
    var lives: List<StreamItem> = emptyList(); private set
    var music: MFound? = null; private set
    var shows: List<Show>? = null; private set
    var eps: List<Episode> = emptyList(); private set
    /** sources that answered with an error */
    var failed = 0; private set
    private var left = 0
    val busy get() = left > 0
    val nothing get() = !busy && videos.isNullOrEmpty() && music?.empty != false && lives.isEmpty() && shows.isNullOrEmpty() && eps.isEmpty()
    private var turn = 0

    fun clear() { turn++; videos = null; lives = emptyList(); music = null; shows = null; eps = emptyList(); failed = 0; left = 0 }

    /** [scope] is the search itself: a new word cancels it */
    fun ask(scope: CoroutineScope, q: String, video: Boolean = true, song: Boolean = true, pod: Boolean = true) {
        clear(); val me = turn; left = listOf(video, song, pod).count { it }
        fun part(on: Boolean, f: suspend () -> Unit) { if (on) scope.launch { val r = tTry { f() }; if (me != turn) return@launch; if (r.isFailure) failed++; left--; changed() } }
        if (video) scope.launch { val r = tTry { com.github.libretube.api.VLiveNow.search(q) }.getOrDefault(emptyList()); if (me == turn && r.isNotEmpty()) { lives = r; changed() } }
        part(video) { val l = if (TDemo.on) TDemo.search(q) else withContext(Dispatchers.IO) { MediaServiceRepository.instance.getSearchResults(q, "all").items }; if (me == turn) videos = l }
        part(song) { val r = MApi.search(q, "Tudo"); if (me == turn) music = r }
        part(pod) { val a = scope.async { runCatching { PApi.search(q) } }; val b = scope.async { runCatching { PApi.searchEpisodes(q) } }; val x = a.await(); val y = b.await()
            if (x.isFailure && y.isFailure) error("podcast"); if (me == turn) { shows = x.getOrDefault(emptyList()); eps = y.getOrDefault(emptyList()) } }
    }

    private val heads = HashMap<String, View>()
    private fun head(t: String, more: (() -> Unit)?) = TItem.Block(heads.getOrPut(t + (more != null)) { c.vSection(t, more != null, 22) { more?.invoke() } })
    private val streams get() = lives.map { it.url?.substringAfter("v=") }.let { on -> TubioHidden.filter(videos.orEmpty().filter { it.type == StreamItem.TYPE_STREAM }.map { it.toStreamItem() }).filter { it.url?.substringAfter("v=") !in on } }
    fun liveRows(): List<TItem> = lives.map { TItem.Big(it) }

    /** [all] = the list alone on the screen; otherwise the first ones, with "Ver tudo" */
    fun videoRows(all: Boolean, more: (() -> Unit)?): List<TItem> {
        val out = mutableListOf<TItem>(); val v = streams
        val ch = videos.orEmpty().filter { it.type == StreamItem.TYPE_CHANNEL }.take(if (all) 4 else 1)
        if (v.isEmpty() && ch.isEmpty()) return out
        out += head("Vídeos", if (all) null else more)
        ch.forEach { x -> out += TItem.Lib(x.name.orEmpty(), if (x.subscribers > 0) TFmt.count(x.subscribers) + " inscritos" else "Canal", x.thumbnail, true) { NavigationHelper.navigateChannel(c, x.url) } }
        v.take(if (all) 60 else 3).mapTo(out) { TItem.Big(it) }
        return out
    }
    fun musicRows(all: Boolean, more: (() -> Unit)?): List<TItem> {
        val f = music ?: return emptyList(); if (f.empty) return emptyList(); val h = MHost.of(c)
        val out = mutableListOf<TItem>(head("Músicas", if (all) null else more))
        f.songs.take(if (all) 30 else 4).forEach { s -> out += TItem.Track(s) { h?.play(listOf(s), 0, "Pesquisar") } }
        (f.artists.take(if (all) 5 else 1) + if (all) f.albums + f.lists else emptyList()).forEach { x -> out += TItem.Lib(x.title, x.sub, x.art, x.kind == "artist") { h?.open(x) } }
        return out
    }
    fun podRows(all: Boolean, more: (() -> Unit)?): List<TItem> {
        val s = shows.orEmpty(); if (s.isEmpty() && eps.isEmpty()) return emptyList()
        val out = mutableListOf<TItem>(head("Podcasts", if (all) null else more))
        s.take(if (all) 25 else 2).forEach { x -> out += TItem.Lib(x.title, x.author, x.art) { MHost.of(c)?.openShow(x) } }
        eps.take(if (all) 25 else 2).forEach { out += TItem.Ep(it, "Pesquisar") }
        return out
    }
}
