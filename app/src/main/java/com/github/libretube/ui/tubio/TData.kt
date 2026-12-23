package com.github.libretube.ui.tubio

import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.TrendingCategory
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioHidden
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
    /** a chart that came back empty has no button: "Em alta" reads them all, so by then it is known */
    fun exploreCats() = listOf(Cat("Em alta", "trending")) + withNews(base.filter { it.label !in empty })
    private val empty = java.util.Collections.synchronizedSet(HashSet<String>())

    fun cached(label: String): List<StreamItem> = cache[label]?.second.orEmpty()
    private fun fresh(label: String) = cache[label]?.let { System.currentTimeMillis() - it.first < KEEP && it.second.isNotEmpty() } == true

    suspend fun category(label: String, force: Boolean = false): List<StreamItem> = withContext(Dispatchers.IO) {
        if (!force && fresh(label)) return@withContext TubioHidden.filter(cached(label))
        val region = "BR" // the screen says "Em alta no Brasil", so it never follows the phone's country
        val l = when {
            TDemo.on -> { if (label == "Jogos") kotlinx.coroutines.delay(2500); TDemo.category(label) } // slow on purpose: shows the skeleton
            label == "Notícias" -> TubioAccount.news()
            label == "Em alta" -> topInCountry(region)
            else -> trending[label]?.let { MediaServiceRepository.instance.getTrending(region, it) }.orEmpty()
        }
        if (l.isNotEmpty()) { cache[label] = System.currentTimeMillis() to l; empty -= label } else empty += label
        TubioHidden.filter(l)
    }

    /** YouTube no longer has a single "Em alta" page: its music, games and podcast charts for the country, taking turns */
    private suspend fun topInCountry(region: String): List<StreamItem> = coroutineScope {
        val lists = listOf("Música", "Jogos", "Podcasts").map { c -> async { runCatching { category(c) }.getOrDefault(emptyList()) } }.awaitAll()
        val out = LinkedHashMap<String, StreamItem>()
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let { v -> v.url?.toID()?.let { out.putIfAbsent(it, v) } } }
        out.values.take(43)
    }

    suspend fun recommendations(force: Boolean): List<StreamItem> =
        if (TDemo.on) TDemo.recs() else if (TubioAccount.isLoggedIn) TubioAccount.homeRecommendations(force) else category("Em alta", force)
}
