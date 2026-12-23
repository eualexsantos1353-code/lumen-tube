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
        avatars = ctx.row { gravity = Gravity.TOP; padDp(20, 14, 20, 20); clipToPadding = false; clipChildren = false }
        progress = ctx.tText("", 13f, 600, T.MUT2).apply { padDp(20, 0, 20, 8); visibility = View.GONE }
        header = ctx.col {
            put(ctx.screenHeader("Inscrições", 24, 4, tvButton(), ctx.roundIcon("search", "Buscar") {
                TrendsFragment.focusSearch = true; goTab(R.id.trendsFragment)
            }), MATCH)
            put(subtitle("O que os canais que você segue postaram, do mais novo pro mais antigo"), MATCH)
            put(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(avatars) }, MATCH)
            put(progress, MATCH)
        }
        skeleton = TSkeleton(ctx, big = true)
        vm.subscriptions.observe(viewLifecycleOwner) { l ->
            if (l != null) {
                l.forEach { TAvatars.learn(it.url, it.avatar, it.name) }
                val ids = l.map { it.url.toID() }.toSet()
                channels = (l + channels.filter { it.url.toID() !in ids }).sortedBy { it.name.lowercase() }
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
        TState.changed.observe(viewLifecycleOwner) { draw() }
        TubioHidden.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        vm.fetchSubscriptions(ctx)
        if (vm.videoFeed.value == null) vm.fetchFeed(ctx, FeedRefresh.Automatically)
    }

    override fun onRefresh() = vm.fetchFeed(ctx, FeedRefresh.All)

    private fun feed() = TubioHidden.filter(vm.videoFeed.value.orEmpty()).filter { !it.isShort && !it.isUpcoming }

    private fun draw() {
        val l = list ?: return
        val feed = feed()
        drawAvatars()
        val out = mutableListOf<TItem>(TItem.Block(header))
        val shown = if (picked == null) feed else feed.filter { it.uploaderUrl?.toID() == picked }
        when {
            vm.videoFeed.value == null -> out += TItem.Block(skeleton)
            shown.isEmpty() -> out += TItem.Block(ctx.emptyBlock("Nada por aqui ainda", "Quando um canal que você segue postar, aparece aqui.", "Ver todos os canais") { picked = null; draw() })
            else -> shown.take(if (picked == null) limit else 200).mapTo(out) { TItem.Big(it) }
        }
        if (picked == null && shown.size > limit) out += TItem.Block(ctx.tText("Mostrar mais vídeos", 14f, 700).apply {
            gravity = Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat()); minHeight = dp(48)
            tap { limit += 40; draw() }
        }.let { b -> FrameLayout(ctx).apply { put(b, MATCH, 48, l = 20, r = 20) } })
        if (channels.isNotEmpty()) {
            out += TItem.Block(ctx.sectionTitle("Canais que você segue", size = 23f))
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
        val key = (channels.hashCode() * 31 + TState.subscribed.hashCode() + feed.size) * 31 + picked.hashCode() + 1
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
                    face.alpha = if (on) 1f else 0.55f
                    put(face, 60, 60, Gravity.CENTER)
                    if (dot) put(View(ctx).apply { background = oval(T.RED, dp(2.5f), T.BG) }, 16, 16, Gravity.BOTTOM or Gravity.END, r = 4, b = 5)
                }, 70, 70)
                put(ctx.tText(name, 13f, 700, if (on) T.TXT else T.MUT2, 1).apply { gravity = Gravity.CENTER }, 70, t = 4)
                contentDescription = "Vídeos de $name"
                tap { picked = pick; draw() }
            }, 70, l = if (first) -5 else 16)
        }
        cell(picked == null, "Todos", ctx.tText("Tudo", 14f, 800).apply { gravity = Gravity.CENTER; background = oval(T.PANEL2) }, false, true, null)
        channels.filter { TState.isSubscribed(it.url) || TState.subscribed.isEmpty() }
            .sortedBy { order[it.url.toID()] ?: Int.MAX_VALUE }.take(60).forEach { s ->
                val id = s.url.toID()
                cell(picked == id, s.name, TAvatar(ctx, 22f).apply { set(s.avatar, s.name, s.url) }, id in fresh, false, id)
            }
    }

    private fun channelList(): View = ctx.col {
        // "Último vídeo há X" only with a list checked in the last 24 h, counting everything the channel posted
        // (Shorts too); without a known date nothing is written
        val last = HashMap<String, Long>()
        val now = System.currentTimeMillis()
        val checked = PreferenceHelper.getLong(com.github.libretube.constants.PreferenceKeys.LAST_LOCAL_FEED_REFRESH_TIMESTAMP_MILLIS, 0L)
        if (TDemo.on || now - checked < 86_400_000L) vm.videoFeed.value.orEmpty().filter { !it.isUpcoming && it.uploaded in 1..now }.forEach { i ->
            i.uploaderUrl?.toID()?.let { id -> last[id] = maxOf(last[id] ?: 0L, i.uploaded) }
        }
        channels.forEach { s ->
            val id = s.url.toID()
            val on = TState.isSubscribed(id)
            put(ctx.row {
                padDp(20, 12, 20, 12)
                put(TAvatar(ctx, 20f).apply { set(s.avatar, s.name, s.url) }, 52, 52, r = 14)
                put(ctx.col {
                    put(ctx.tText(s.name, 16f, 800, lines = 1), MATCH)
                    val sub = TSubs.count(id)?.let { TFmt.count(it) + " inscritos" } ?: last[id]?.let { "Último vídeo " + TFmt.ago(it) } ?: ""
                    if (sub.isNotEmpty()) put(ctx.tText(sub, 13f, 500, T.MUT, 1), MATCH, t = 2)
                }, weight = 1f)
                put(ctx.tText(if (on) "Inscrito" else "Inscrever-se", 13.5f, 800, lines = 1).apply {
                    gravity = Gravity.CENTER; padDp(18, 0, 18, 0)
                    background = shape(if (on) T.PANEL2 else T.RED, dp(99).toFloat())
                    tap {
                        if (picked == id) picked = null
                        TState.toggleSubscribed(requireContext(), s.url, s.name, s.avatar, s.verified) { context?.let { c -> vm.fetchSubscriptions(c) } }
                    }
                }, WRAP, 48, l = 10)
                isClickable = true
                setOnClickListener { NavigationHelper.navigateChannel(requireContext(), s.url) }
            }, MATCH)
        }
    }

    fun removeItem(@Suppress("UNUSED_PARAMETER") videoId: String) = draw()
}
