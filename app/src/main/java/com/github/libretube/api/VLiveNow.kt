package com.github.libretube.api

import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Subscription
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.Normalizer

/**
 * VIBE: what is live right now. YouTube keeps live streams apart from the videos (another tab of the channel, another filter of
 * the search), so they are asked for on purpose. Only what YouTube marks as live; the number watching is the one it gives.
 */
object VLiveNow {
    private const val FRESH = 3 * 60_000L
    private class Kept(val at: Long, val list: List<StreamItem>)
    private val kept = java.util.concurrent.ConcurrentHashMap<String, Kept>()
    private suspend fun ask(key: String, force: Boolean = false, f: suspend () -> List<StreamItem>): List<StreamItem> {
        kept[key]?.takeIf { !force && System.currentTimeMillis() - it.at < FRESH }?.let { return it.list }
        return withContext(Dispatchers.IO) { TubioHidden.filter(f()) }.also { kept[key] = Kept(System.currentTimeMillis(), it) }
    }

    private fun words(t: String) = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    /** the live streams of this search whose title or channel really has the words that were written */
    suspend fun search(q: String): List<StreamItem> {
        val want = words(q).filter { it.length > 2 || it.any(Char::isDigit) }.ifEmpty { words(q) } - setOf("vivo", "live", "hoje", "agora")
        val l = ask("q:" + q.trim().lowercase()) { if (TDemo.on) TDemo.lives() else TubioAccount.liveSearch(q) }
        if (want.isEmpty()) return l.take(3)
        return l.filter { i -> val has = words(i.title.orEmpty() + " " + i.uploaderName.orEmpty()); val all = has.joinToString(""); want.all { w -> has.any { it.startsWith(w) } || w.length > 4 && w in all } }.take(3)
    }

    /** of one channel; its cards don't say whose they are */
    suspend fun channel(id: String, name: String, avatar: String?): List<StreamItem> = ask("c:$id") {
        if (TDemo.on) TDemo.lives().filter { it.uploaderUrl?.toID() == id }
        else TubioAccount.liveOf(id).map { i -> i.copy(uploaderName = (listOf(name) + i.uploaderName.orEmpty().split(" · ").filter { it.isNotEmpty() && it != name }).joinToString(" · "), uploaderUrl = "/channel/$id", uploaderAvatar = avatar) }
    }.take(3)

    /**
     * Of the followed channels: the account's in one request; the ones followed only here, one by one, the most active first
     * ([order] = channel ids, most recent video first).
     */
    suspend fun following(subs: List<Subscription>, order: List<String>, few: Boolean, force: Boolean): List<StreamItem> = ask("subs", force) {
        if (TDemo.on) return@ask TDemo.lives()
        val fromAccount = if (TubioAccount.isLoggedIn) runCatching { TubioAccount.liveFollowing() }.getOrDefault(emptyList()) else emptyList()
        val rank = order.withIndex().associate { it.value to it.index }
        val ids = subs.sortedBy { rank[it.url.toID()] ?: Int.MAX_VALUE }.take(if (few) 12 else 30)
        val gate = Semaphore(5)
        val one = coroutineScope { ids.map { s -> async { gate.withPermit { runCatching { channel(s.url.toID(), s.name, s.avatar) }.getOrDefault(emptyList()) } } }.awaitAll() }.flatten()
        (one + fromAccount.map { i -> subs.firstOrNull { s -> s.name.equals(TFmt.channel(i), true) || i.uploaderUrl?.toID() == s.url.toID() }?.let { i.copy(uploaderUrl = it.url, uploaderAvatar = it.avatar) } ?: i }).distinctBy { it.url?.toID() }
    }
}
