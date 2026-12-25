package com.github.libretube.ui.fragments

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.helpers.VTaste
import com.github.libretube.repo.FeedRefresh
import com.github.libretube.ui.models.SubscriptionsViewModel
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** LUMEN TUBIO — Início (prototype 3, section 5) */
class HomeFragment : TScreen() {
    override val canRefresh = true
    private val subs: SubscriptionsViewModel by activityViewModels()

    private lateinit var bell: FrameLayout
    private lateinit var bellCount: TextView
    private lateinit var header: View
    private lateinit var contSec: View
    private lateinit var contRow: TRow<TWideCard>
    private lateinit var skeleton: TSkeleton

    private var error: String? = null
    private var loading = false
    // what each row is showing: the lists behind them can change while a row is being drawn
    private var contShown: List<TContinue> = emptyList()
    private val feed get() = TubioHidden.filter(subs.videoFeed.value.orEmpty())

    override fun build() {
        bell = FrameLayout(ctx).apply {
            clipChildren = false
            put(ctx.roundIcon("bell", "Avisos") { (activity as? com.github.libretube.ui.activities.MainActivity)?.music?.page("notices") }, 48, 48)
            bellCount = ctx.dText("", 13f, 800, lines = 1).apply {
                gravity = Gravity.CENTER; minWidth = dp(19); padDp(5, 0, 5, 0)
                background = shape(T.RED, dp(99).toFloat(), dp(2), T.BG); isVisible = false
            }
            put(bellCount, WRAP, 21, Gravity.TOP or Gravity.END, t = -3, r = -3)
        }
        header = ctx.col {
            clipChildren = false; clipToPadding = false
            put(ctx.screenHeader("Vibe", 22, 6, ctx.roundIcon("search", "Buscar vídeo, música ou podcast") { TrendsFragment.focusSearch = true; goTab(R.id.trendsFragment) }, tvButton(), bell).apply { clipChildren = false; clipToPadding = false }, MATCH)
        }
        // holding the title also switches to Música (the reserve of the gesture on the pill)
        (activity as? com.github.libretube.ui.activities.MainActivity)?.let { m -> ((header as android.widget.LinearLayout).getChildAt(0) as android.widget.LinearLayout).getChildAt(0).holdForMenu(600) { m.music?.switchMode() } }
        val c = ctx
        contRow = TRow(ctx, 264, make = { TWideCard(c) }) { v, i -> contShown.getOrNull(i)?.let { v.bind(it) } }
        contSec = ctx.col {
            put(ctx.sectionTitle("Continuar assistindo", "Ver tudo") { (activity as? com.github.libretube.ui.activities.MainActivity)?.music?.page("hist") }, MATCH); put(contRow, MATCH)
        }
        skeleton = TSkeleton(ctx, big = true)

        subs.videoFeed.observe(viewLifecycleOwner) { TShorts.feed = if (TubioHidden.hideShorts) emptyList() else feed.filter { it.isShort }.take(60) }
        com.github.libretube.music.TNotices.changed.observe(viewLifecycleOwner) { updateBell() }
        subs.subscriptions.observe(viewLifecycleOwner) { l -> l.orEmpty().forEach { TAvatars.learn(it.url, it.avatar, it.name) }; draw() }
        if (subs.subscriptions.value == null) subs.fetchSubscriptions(ctx)
        if (subs.videoFeed.value == null) subs.fetchFeed(ctx, FeedRefresh.Automatically)
        TubioHidden.changed.observe(viewLifecycleOwner) { relearn() }
        com.github.libretube.music.VUp.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        off = com.github.libretube.music.VOffPage(ctx, viewLifecycleOwner.lifecycleScope, -1) { draw() }
        load(false)
        com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { if (off.on != wasOff) { subs.fetchFeed(ctx, FeedRefresh.Automatically); load(false) } }
    }
    private lateinit var off: com.github.libretube.music.VOffPage; private var wasOff = false

    override fun onResume() { super.onResume(); loadContinue(); if (off.on) off.load() }

    override fun onRefresh() {
        subs.fetchFeed(ctx, FeedRefresh.All)
        load(true)
    }

    private fun updateBell() {
        val n = com.github.libretube.music.TNotices.unread()
        bellCount.text = if (n > 9) "9+" else n.toString()
        bellCount.isVisible = n > 0
    }

    private fun load(force: Boolean) {
        wasOff = off.on
        if (wasOff) { off.load(); refresh?.isRefreshing = false; draw(); return }
        if (loading) return
        loading = true
        viewLifecycleOwner.lifecycleScope.launch {
            draw()
            tTry { TData.recommendations(force) }
                .onSuccess { if (it.isNotEmpty()) { val same = recs.isNotEmpty() && !force; recs = it.filter { v -> !v.isShort }; error = null; order(same) } else error = "O YouTube não mandou nada agora." }
                .onFailure { android.util.Log.e("Vibe", "inicio: ${it.javaClass.simpleName}"); error = com.github.libretube.helpers.VErr.plain() }
            loading = false
            refresh?.isRefreshing = false
            draw()
            if (TubioAccount.isLoggedIn || TDemo.on) {
                // the example takes its time on purpose: leaving Início in the middle of this is one of the tests
                com.github.libretube.music.VGo.account = tTry { if (TDemo.on) { delay(1500); emptyList() } else TubioAccount.continueWatching() }.getOrDefault(com.github.libretube.music.VGo.account)
                loadContinue()
            }
        }
    }

    private fun loadContinue() {
        if (view == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            videos = com.github.libretube.music.VGo.videos()
            // what has just been watched leaves "Pra você", and what was started goes to the row above
            if (recs.isNotEmpty()) order(true)
            if (view != null) mixContinue(true)
        }
    }
    private var shownKey = ""
    private fun mixContinue(force: Boolean = false) {
        if (view == null) return
        val l = videos; val k = l.joinToString { it.item.url + it.positionSec / 60 }
        if (k == shownKey && !force) return
        shownKey = k; continuing = l; draw()
    }

    /** [soft] = the cards on the screen keep their places; only what was watched or refused leaves */
    private suspend fun order(soft: Boolean) {
        val going = videos.mapNotNull { it.item.url?.toID() }.toSet()
        ranked = if (soft && ranked.isNotEmpty()) { val ok = VTaste.rank(ranked, going).mapNotNull { it.url }.toSet(); ranked.filter { it.url in ok } } else VTaste.rank(recs, going)
    }
    /** something was refused: it goes away now and what comes after it is put in order again */
    private fun relearn() {
        val n = TubioHidden.changed.value ?: 0; if (n == hiddenAt) return; hiddenAt = n
        val i = ranked.indexOfFirst { TubioHidden.isHidden(it) }
        val top = if (i < 0) ranked else ranked.take(i).filterNot { TubioHidden.isHidden(it) }
        if (i < 0) { viewLifecycleOwner.lifecycleScope.launch { if (recs.isNotEmpty()) { order(false); draw() } }; return }
        val rest = ranked.drop(i).filterNot { TubioHidden.isHidden(it) }
        ranked = top + rest; mixContinue(true)
        viewLifecycleOwner.lifecycleScope.launch { val going = videos.mapNotNull { it.item.url?.toID() }.toSet(); ranked = top + VTaste.rank(rest, going, top); draw() }
    }

    private fun draw() {
        val l = list ?: return
        if (off.on) { l.show(listOf<TItem>(TItem.Block(header)) + off.home()); return }
        val out = mutableListOf<TItem>(TItem.Block(header))
        com.github.libretube.music.VUp.card(requireActivity())?.let { out += TItem.Block(it) }
        contShown = continuing
        if (continuing.isNotEmpty()) { contRow.show(continuing.size); out += TItem.Block(contSec) }
        out += TItem.Block(title("Pra você"))
        when {
            ranked.isNotEmpty() -> ranked.mapTo(out) { TItem.Big(it) }
            loading || error == null && recs.isEmpty() -> out += TItem.Block(skeleton)
            recs.isNotEmpty() -> out += TItem.Block(ctx.emptyBlock("Você já viu tudo daqui", "O que já foi assistido não aparece de novo. Busca mais pra renovar.", "Buscar mais") { load(true) })
            else -> out += TItem.Block(ctx.emptyBlock("Não carregou agora", error!!, "Tentar de novo") { load(true) })
        }
        l.show(out)
    }

    private val titles = HashMap<String, View>()
    private fun title(t: String): View = titles.getOrPut(t) { ctx.sectionTitle(t) }

    override fun onDestroyView() { titles.clear(); loading = false; super.onDestroyView() }

    companion object {
        // kept while the app is open, so that coming back to Início neither flashes nor asks again
        private var hiddenAt = 0
        private var recs: List<StreamItem> = emptyList()
        private var continuing: List<TContinue> = emptyList()
        private var videos: List<TContinue> = emptyList()
        private var ranked: List<StreamItem> = emptyList()
    }
}
