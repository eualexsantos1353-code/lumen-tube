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
import com.github.libretube.enums.WatchHistoryStatus
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.repo.FeedRefresh
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.models.SubscriptionsViewModel
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LUMEN TUBIO — Início (prototype 3, section 5) */
class HomeFragment : TScreen() {
    override val canRefresh = true
    private val subs: SubscriptionsViewModel by activityViewModels()

    private lateinit var chips: TChips
    private lateinit var bell: FrameLayout
    private lateinit var bellCount: TextView
    private lateinit var header: View
    private lateinit var contSec: View
    private lateinit var contRow: TRow<TWideCard>
    private lateinit var chSec: View
    private lateinit var chRow: TRow<TWideCard>
    private lateinit var shSec: View
    private lateinit var shRow: TRow<TShortCard>
    private lateinit var skeleton: TSkeleton

    private var cat = "Tudo"
    private var cats = TData.homeCats()
    private var catItems: List<StreamItem>? = null
    private var catJob: Job? = null
    private var error: String? = null
    private var loading = false
    // what each row is showing: the lists behind them can change while a row is being drawn
    private var contShown: List<TContinue> = emptyList()
    private var chShown: List<StreamItem> = emptyList()
    private var shShown: List<StreamItem> = emptyList()

    private val feed get() = TubioHidden.filter(subs.videoFeed.value.orEmpty())
    private val chronological get() = feed.filter { !it.isShort && !it.isUpcoming }
    private val shorts get() = if (TubioHidden.hideShorts) emptyList() else feed.filter { it.isShort }.take(15)

    override fun build() {
        bell = FrameLayout(ctx).apply {
            clipChildren = false
            put(ctx.roundIcon("bell", "Notificações") { TNotifs.open(requireActivity(), subs.videoFeed.value.orEmpty()); updateBell() }, 48, 48)
            bellCount = ctx.dText("", 13f, 800, lines = 1).apply {
                gravity = Gravity.CENTER; minWidth = dp(19); padDp(5, 0, 5, 0)
                background = shape(T.RED, dp(99).toFloat(), dp(2), T.BG); isVisible = false
            }
            put(bellCount, WRAP, 21, Gravity.TOP or Gravity.END, t = -3, r = -3)
        }
        chips = TChips(ctx) { i -> pick(cats[i].label) }
        header = ctx.col {
            clipChildren = false; clipToPadding = false
            put(ctx.screenHeader("Vibe", 22, 6, ctx.themeButton(), tvButton(), bell).apply { clipChildren = false; clipToPadding = false }, MATCH)
            put(chips, MATCH)
        }
        // holding the title also switches to Música (the reserve of the gesture on the pill)
        (activity as? com.github.libretube.ui.activities.MainActivity)?.let { m -> ((header as android.widget.LinearLayout).getChildAt(0) as android.widget.LinearLayout).getChildAt(0).holdForMenu(600) { m.music?.switchMode() } }
        drawChips()
        val c = ctx
        contRow = TRow(ctx, 300, make = { TWideCard(c, true) }) { v, i -> contShown.getOrNull(i)?.let { v.bind(it.item, it.sub, it.positionSec) } }
        contSec = ctx.col {
            put(ctx.sectionTitle("Continuar assistindo", "Ver tudo") { TLists.history(requireActivity()) }, MATCH); put(contRow, MATCH)
        }
        chRow = TRow(ctx, 262, make = { TWideCard(c, false) }) { v, i -> chShown.getOrNull(i)?.let { v.bind(it) } }
        chSec = ctx.col {
            put(ctx.sectionTitle("Dos seus canais", "Ver inscrições", top = 6) { goTab(R.id.subscriptionsFragment) }, MATCH); put(chRow, MATCH)
        }
        shRow = TRow(ctx, 152, make = { TShortCard(c) }) { v, i -> shShown.getOrNull(i)?.let { v.bind(it, if ((it.views ?: 0) > 0) TFmt.views(it.views!!) else TFmt.channel(it)) } }
        shSec = ctx.col { put(ctx.sectionTitle("Shorts"), MATCH); put(shRow, MATCH) }
        skeleton = TSkeleton(ctx, big = true)

        subs.videoFeed.observe(viewLifecycleOwner) { draw(); updateBell() }
        subs.subscriptions.observe(viewLifecycleOwner) { l -> l.orEmpty().forEach { TAvatars.learn(it.url, it.avatar) }; draw() }
        if (subs.subscriptions.value == null) subs.fetchSubscriptions(ctx)
        if (subs.videoFeed.value == null) subs.fetchFeed(ctx, FeedRefresh.Automatically)
        TubioHidden.changed.observe(viewLifecycleOwner) { draw() }
        TState.changed.observe(viewLifecycleOwner) { }
        TState.refresh()
        load(false)
    }

    override fun onResume() { super.onResume(); loadContinue() }

    override fun onRefresh() {
        subs.fetchFeed(ctx, FeedRefresh.All)
        if (cat == "Tudo") load(true) else pick(cat, true)
    }

    private fun drawChips() = chips.set(cats.map { it.label }, cats.map { it.icon }, cats.indexOfFirst { it.label == cat }.coerceAtLeast(0))

    private fun updateBell() {
        val n = TNotifs.unread(subs.videoFeed.value.orEmpty())
        bellCount.text = if (n > 9) "9+" else n.toString()
        bellCount.isVisible = n > 0
    }

    private fun load(force: Boolean) {
        if (loading) return
        loading = true
        viewLifecycleOwner.lifecycleScope.launch {
            draw()
            tTry { TData.recommendations(force) }
                .onSuccess { if (it.isNotEmpty()) { recs = it.filter { v -> !v.isShort }; error = null } else error = "O YouTube não mandou nada agora." }
                .onFailure { error = it.message?.take(120) ?: it.javaClass.simpleName }
            loading = false
            refresh?.isRefreshing = false
            draw()
            if (TubioAccount.isLoggedIn || TDemo.on) {
                // the example takes its time on purpose: leaving Início in the middle of this is one of the tests
                accountContinue = tTry { if (TDemo.on) { delay(1500); emptyList() } else TubioAccount.continueWatching() }.getOrDefault(accountContinue)
                loadContinue()
            }
            // the news category appears only if YouTube has something for it
            if (TData.cached("Notícias").isEmpty()) {
                tTry { TData.category("Notícias") }
                if (list != null && TData.homeCats().size != cats.size) { cats = TData.homeCats(); drawChips() }
            }
        }
    }

    private fun loadContinue() {
        if (view == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            val local = withContext(Dispatchers.IO) {
                runCatching { UserDataRepositoryHelper.userDataRepository.getWatchHistory(20, null, WatchHistoryStatus.ALL).first.map { it.video } }.getOrDefault(emptyList())
            }
            continuing = continueList(local, accountContinue).filter { !TubioHidden.isHidden(it.item) }
            draw()
        }
    }

    private fun pick(label: String, force: Boolean = false) {
        cat = label
        catJob?.cancel()
        if (label == "Tudo") { catItems = null; refresh?.isRefreshing = false; draw(); return }
        if (label == "Novos pra você") { catItems = TData.newForYou(recs, feed); refresh?.isRefreshing = false; draw(); return }
        catItems = TData.cached(label).takeIf { it.isNotEmpty() && !force }
        draw()
        catJob = viewLifecycleOwner.lifecycleScope.launch {
            catItems = tTry { TData.category(label, force) }.getOrDefault(emptyList())
            refresh?.isRefreshing = false
            if (cat == label) draw()
        }
    }

    private fun draw() {
        val l = list ?: return
        val out = mutableListOf<TItem>(TItem.Block(header))
        if (cat != "Tudo") {
            out += TItem.Block(title(cat))
            val items = catItems
            when {
                items == null -> out += TItem.Block(skeleton)
                items.isEmpty() -> out += TItem.Block(ctx.emptyBlock("Nada nessa categoria ainda", "Volta pra Tudo pra ver o feed completo.", "Ver tudo") { chips.select(0); pick("Tudo") })
                else -> items.mapTo(out) { TItem.Big(it) }
            }
            l.show(out); return
        }
        contShown = continuing
        if (continuing.isNotEmpty()) { contRow.show(continuing.size); out += TItem.Block(contSec) }
        val visible = TubioHidden.filter(recs)
        out += TItem.Block(title("Pra você"))
        when {
            visible.isNotEmpty() -> visible.take(3).mapTo(out) { TItem.Big(it) }
            loading || error == null -> out += TItem.Block(skeleton)
            else -> out += TItem.Block(ctx.emptyBlock("Não carregou agora", error!!, "Tentar de novo") { load(true) })
        }
        chShown = chronological.take(10)
        chShown.size.let { if (it > 0) { chRow.show(it); out += TItem.Block(chSec) } }
        shShown = shorts
        TShorts.feed = if (TubioHidden.hideShorts) emptyList() else feed.filter { it.isShort }.take(60)
        if (shShown.isNotEmpty()) { shRow.show(shShown.size); out += TItem.Block(shSec) }
        if (visible.size > 3) {
            out += TItem.Block(title("Mais pra você"))
            visible.drop(3).mapTo(out) { TItem.Big(it) }
        }
        l.show(out)
    }

    private val titles = HashMap<String, View>()
    private fun title(t: String): View = titles.getOrPut(t) { ctx.sectionTitle(t) }

    override fun onDestroyView() { titles.clear(); loading = false; super.onDestroyView() }

    companion object {
        // kept while the app is open, so that coming back to Início neither flashes nor asks again
        private var recs: List<StreamItem> = emptyList()
        private var continuing: List<TContinue> = emptyList()
        private var accountContinue: List<StreamItem> = emptyList()
    }
}
