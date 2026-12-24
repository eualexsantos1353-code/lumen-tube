package com.github.libretube.ui.fragments

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.fragment.app.activityViewModels
import com.github.libretube.R
import com.github.libretube.api.obj.Subscription
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.repo.FeedRefresh
import com.github.libretube.ui.models.SubscriptionsViewModel
import com.github.libretube.ui.tubio.*

/** LUMEN TUBIO — Inscrições (prototype 3, section 8): only followed channels, newest first */
class SubscriptionsFragment : TScreen() {
    override val canRefresh = true
    private val vm: SubscriptionsViewModel by activityViewModels()
    private lateinit var header: View
    private lateinit var avatars: LinearLayout
    private lateinit var skeleton: TSkeleton
    private lateinit var progress: android.widget.TextView
    private var picked: String? = null

    /** channels unfollowed here stay in the list (with "Inscrever-se") until the screen is opened again */
    private var channels: List<Subscription> = emptyList()

    override fun build() {
        avatars = ctx.row { gravity = Gravity.TOP; padDp(20, 10, 20, 16); clipToPadding = false; clipChildren = false }
        progress = ctx.tText("", 13f, 600, T.MUT2).apply { padDp(20, 0, 20, 8); visibility = View.GONE }
        header = ctx.col {
            put(ctx.screenHeader("Inscrições", 22, 6, ctx.roundIcon("search", "Buscar") {
                TrendsFragment.focusSearch = true; goTab(R.id.trendsFragment)
            }), MATCH)
            put(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(avatars) }, MATCH)
            put(progress, MATCH)
        }
        skeleton = TSkeleton(ctx, big = true)
        vm.subscriptions.observe(viewLifecycleOwner) { l ->
            if (l != null) {
                l.forEach { TAvatars.learn(it.url, it.avatar, it.name) }
                val ids = l.map { it.url.toID() }.toSet()
                channels = (l + channels.filter { it.url.toID() !in ids }).sortedBy { it.name.lowercase() }
                live(false)
            }
            draw()
        }
        vm.videoFeed.observe(viewLifecycleOwner) { f ->
            f?.firstOrNull { !it.isUpcoming }?.uploaded?.let { PreferenceHelper.updateLastFeedWatchedTime(it, true) }
            refresh?.isRefreshing = false
            draw()
        }
        vm.feedProgress.observe(viewLifecycleOwner) { p ->
            val busy = p != null && p.currentProgress < p.total
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            if (busy) progress.text = "Atualizando canais: ${p!!.currentProgress} de ${p.total}"
        }
        vm.lives.observe(viewLifecycleOwner) { draw() }
        TState.changed.observe(viewLifecycleOwner) { draw() }
        TubioHidden.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        vm.fetchSubscriptions(ctx)
        if (vm.videoFeed.value == null) vm.fetchFeed(ctx, FeedRefresh.Automatically)
    }

    override fun onRefresh() { vm.fetchFeed(ctx, FeedRefresh.All); live(true) }
    override fun onResume() { super.onResume(); live(false) }
    /** on air now in the followed channels; asked every time the screen shows up (at most once every 3 minutes) */
    private fun live(force: Boolean) {
        val subs = channels.filter { TState.isSubscribed(it.url) || TState.subscribed.isEmpty() }; if (subs.isEmpty() && !TDemo.on) return
        vm.fetchLives(subs, vm.videoFeed.value.orEmpty().mapNotNull { it.uploaderUrl?.toID() }.distinct(), com.github.libretube.helpers.NetworkHelper.isNetworkMetered(ctx), force)
    }

    /** what was live when the list was saved may be over: only the ones asked for now count */
    private fun feed() = TubioHidden.filter(vm.lives.value.orEmpty()).let { on -> val ids = on.map { it.url?.toID() }; on + TubioHidden.filter(vm.videoFeed.value.orEmpty()).filter { !it.isShort && !it.isUpcoming && !it.isLive && it.url?.toID() !in ids } }

    private fun draw() {
        val l = list ?: return
        val feed = feed()
        drawAvatars()
        val out = mutableListOf<TItem>(TItem.Block(header))
        val shown = if (picked == null) feed else feed.filter { it.uploaderUrl?.toID() == picked }
        when {
            vm.videoFeed.value == null && feed.isEmpty() -> out += TItem.Block(skeleton)
            shown.isEmpty() -> out += TItem.Block(ctx.emptyBlock("Nada por aqui ainda", "Quando um canal que você segue postar, aparece aqui.", "Ver todos os canais") { picked = null; draw() })
            else -> shown.take(if (picked == null) limit else 200).mapTo(out) { TItem.Big(it) }
        }
        if (picked == null && shown.size > limit) out += TItem.Block(ctx.tText("Mostrar mais vídeos", 14f, 700).apply {
            gravity = Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat()); minHeight = dp(48)
            tap { limit += 40; draw() }
        }.let { b -> FrameLayout(ctx).apply { put(b, MATCH, 48, l = 20, r = 20) } })
        if (channels.isNotEmpty()) {
            out += TItem.Block(ctx.sectionTitle("Canais que você segue", size = 20f, bottom = 10))
            val key = channels.hashCode() * 31 + TState.subscribed.hashCode() + feed.size
            if (rows == null || key != rowsKey) { rows = channelList(); rowsKey = key }
            out += TItem.Block(rows!!)
        }
        l.show(out)
    }

    private var limit = 30
    private var rows: View? = null
    private var rowsKey = 0
    private var facesKey = 0
    override fun onDestroyView() { rows = null; facesKey = 0; super.onDestroyView() }

    private fun drawAvatars() {
        val feed = feed()
        val key = (channels.hashCode() * 31 + TState.subscribed.hashCode() + feed.size + vm.lives.value.hashCode()) * 31 + picked.hashCode() + 1
        if (key == facesKey) return
        facesKey = key
        avatars.removeAllViews()
        val now = System.currentTimeMillis()
        val order = feed.mapNotNull { it.uploaderUrl?.toID() }.distinct().withIndex().associate { it.value to it.index }
        val fresh = feed.filter { it.isLive || now - it.uploaded < 86_400_000L }.mapNotNull { it.uploaderUrl?.toID() }.toSet()
        fun cell(on: Boolean, name: String, face: View, dot: Boolean, first: Boolean, pick: String?) {
            avatars.put(ctx.col {
                gravity = Gravity.CENTER_HORIZONTAL
                put(FrameLayout(ctx).apply {
                    clipChildren = false
                    // 4.5 dp ring with a 2 dp gap
                    if (on) put(View(ctx).apply { background = oval(0, dp(2.5f), T.RED) }, 69, 69, Gravity.CENTER)
                    face.alpha = if (on || picked == null) 1f else 0.55f
                    put(face, 60, 60, Gravity.CENTER)
                    if (dot) put(View(ctx).apply { background = oval(T.RED, dp(2.5f), T.BG) }, 16, 16, Gravity.BOTTOM or Gravity.END, r = 4, b = 5)
                }, 70, 70)
                put(ctx.tText(name, 12f, 700, if (on && picked != null) T.TXT else T.MUT2, 1).apply { gravity = Gravity.CENTER }, 70, t = 4)
                contentDescription = "Vídeos de $name"
                tap { picked = pick; draw() }
            }, 70, l = if (first) -4 else 10)
        }
        cell(picked == null, "Todos", ctx.tText("Tudo", 13f, 800).apply { gravity = Gravity.CENTER; background = oval(T.PANEL2) }, false, true, null)
        channels.filter { TState.isSubscribed(it.url) || TState.subscribed.isEmpty() }
            .sortedBy { order[it.url.toID()] ?: Int.MAX_VALUE }.take(60).forEach { s ->
                val id = s.url.toID()
                cell(picked == id, s.name, TAvatar(ctx, 22f).apply { set(s.avatar, s.name, s.url) }, id in fresh, false, id)
            }
    }

    private fun channelList(): View = ctx.col {
        // one touch opens the channel; following or not is decided there
        channels.filter { TState.isSubscribed(it.url) || TState.subscribed.isEmpty() }.forEach { s ->
            put(ctx.row {
                padDp(20, 8, 20, 8)
                put(TAvatar(ctx, 18f).apply { set(s.avatar, s.name, s.url) }, 44, 44, r = 14)
                put(ctx.tText(s.name, 16f, 800, lines = 1), weight = 1f)
                put(ctx.tIcon("chev", 18f, T.MUT2, 2f), 18, 18, l = 10)
                contentDescription = "Abrir ${s.name}"
                tap { NavigationHelper.navigateChannel(requireContext(), s.url) }
            }, MATCH)
        }
    }

    fun removeItem(@Suppress("UNUSED_PARAMETER") videoId: String) = draw()
}
