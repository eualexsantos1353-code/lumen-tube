package com.github.libretube.ui.tubio

import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.TrendingCategory
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.LibreTubeApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** LUMEN TUBIO: where each category really comes from; kept in memory for a while */
object TData {
    class Cat(val label: String, val icon: String)
    private val cache = ConcurrentHashMap<String, Pair<Long, List<StreamItem>>>()
    private const val KEEP = 30 * 60_000L

    private val trending = mapOf(
        "Música" to TrendingCategory.MUSIC, "Jogos" to TrendingCategory.GAMING,
        "Ao vivo" to TrendingCategory.LIVE, "Podcasts" to TrendingCategory.PODCASTS
    )
    private val base = listOf(Cat("Música", "music"), Cat("Jogos", "gaming"), Cat("Ao vivo", "live"), Cat("Podcasts", "podcasts"))
    private val newsCat = Cat("Notícias", "news")

    /** "Notícias" only shows up when YouTube really answered with news */
    private fun withNews(l: List<Cat>) = if (cached("Notícias").isNotEmpty()) l + newsCat else l
    fun homeCats() = listOf(Cat("Tudo", "all")) + withNews(base) + Cat("Novos pra você", "newForYou")
    fun exploreCats() = listOf(Cat("Em alta", "trending")) + withNews(base)

    fun cached(label: String): List<StreamItem> = cache[label]?.second.orEmpty()
    private fun fresh(label: String) = cache[label]?.let { System.currentTimeMillis() - it.first < KEEP && it.second.isNotEmpty() } == true

    suspend fun category(label: String, force: Boolean = false): List<StreamItem> = withContext(Dispatchers.IO) {
        if (!force && fresh(label)) return@withContext TubioHidden.filter(cached(label))
        val region = PreferenceHelper.getTrendingRegion(LibreTubeApp.instance)
        val l = when {
            TDemo.on -> { if (label == "Jogos") kotlinx.coroutines.delay(2500); TDemo.category(label) } // slow on purpose: shows the skeleton
            label == "Notícias" -> TubioAccount.news()
            label == "Em alta" -> topInCountry(region)
            else -> trending[label]?.let { MediaServiceRepository.instance.getTrending(region, it) }.orEmpty()
        }
        if (l.isNotEmpty()) cache[label] = System.currentTimeMillis() to l
        TubioHidden.filter(l)
    }

    /** YouTube no longer has a single "Em alta" page: its music, games and podcast charts for the country, taking turns */
    private suspend fun topInCountry(region: String): List<StreamItem> = coroutineScope {
        val lists = listOf("Música", "Jogos", "Podcasts").map { c -> async { runCatching { category(c) }.getOrDefault(emptyList()) } }.awaitAll()
        val out = LinkedHashMap<String, StreamItem>()
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let { v -> v.url?.toID()?.let { out.putIfAbsent(it, v) } } }
        out.values.take(43)
    }

    /** recommendations of the account posted in the last days + what the followed channels just posted */
    fun newForYou(recs: List<StreamItem>, feed: List<StreamItem>): List<StreamItem> {
        val recent = Regex("há (\\d+) (minuto|hora|dia)")
        val fromRecs = recs.filter { i ->
            if (i.uploaded > 0) System.currentTimeMillis() - i.uploaded < 3 * 86_400_000L
            else recent.find(i.uploaderName.orEmpty())?.let { it.groupValues[2] != "dia" || it.groupValues[1].toInt() <= 3 } == true
        }
        val fromFeed = feed.filter { !it.isShort && !it.isUpcoming && System.currentTimeMillis() - it.uploaded < 2 * 86_400_000L }
        return TubioHidden.filter((fromFeed + fromRecs).distinctBy { it.url?.toID() })
    }

    suspend fun recommendations(force: Boolean): List<StreamItem> =
        if (TDemo.on) TDemo.recs() else if (TubioAccount.isLoggedIn) TubioAccount.homeRecommendations(force) else category("Em alta", force)
}
