package com.github.libretube.ui.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.navArgs
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.Channel
import com.github.libretube.api.obj.ChannelTab
import com.github.libretube.api.obj.ContentItem
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.constants.IntentData
import com.github.libretube.enums.PlaylistType
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.music.MCardView
import com.github.libretube.music.MProfile
import com.github.libretube.music.mSection
import com.github.libretube.ui.extensions.show
import com.github.libretube.ui.sheets.ChannelOptionsBottomSheet
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LUMEN: channel page, the same profile design as the artist's */
class ChannelFragment : Fragment() {
    private val args by navArgs<ChannelFragmentArgs>()
    private lateinit var p: MProfile
    private var list: TList? = null
    private var ch: Channel? = null
    private var error = false
    private val ctx get() = requireContext()

    /** what a chip shows: a real tab of the channel, or one of its orders ("Populares") */
    private class Part(val label: String, val tab: ChannelTab?, var key: String? = null) { val items = mutableListOf<ContentItem>(); var next: String? = null; var started = false; var ended = false; var failed = false }
    private var parts: List<Part> = emptyList()
    private var at = 0
    private var job: Job? = null
    private val names get() = mapOf("videos" to "Vídeos", "shorts" to "Shorts", "livestreams" to "Ao vivo", "playlists" to "Playlists", "albums" to "Álbuns", "podcasts" to "Podcasts", "courses" to "Cursos")
    private var chips: TChips? = null; private var gallery: View? = null; private var wait: TSkeleton? = null

    override fun onCreateView(i: LayoutInflater, box: ViewGroup?, s: Bundle?): View {
        val l = TList(ctx).apply { bleed = true }
        list = l; p = MProfile(ctx, tall = true, roundPhoto = true)
        chips = TChips(ctx) { k -> at = k; more(); draw() }; wait = TSkeleton(ctx); gallery = null
        l.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) { if (dy > 0 && (r.layoutManager as LinearLayoutManager).findLastVisibleItemPosition() >= (r.adapter?.itemCount ?: 0) - 6) more(next = true) }
        })
        return FrameLayout(ctx).apply { setBackgroundColor(T.BG); addView(l, FrameLayout.LayoutParams(MATCH, MATCH)); p.chrome(this, l, { activity?.onBackPressedDispatcher?.onBackPressed() }) { menu() } }
    }
    override fun onViewCreated(v: View, s: Bundle?) {
        list?.requestApplyInsets()
        TState.changed.observe(viewLifecycleOwner) { buttons() }
        TState.refresh()
        if (ch == null) load() else { chipsShow(); header() }
        draw()
    }
    override fun onDestroyView() { list = null; chips = null; gallery = null; wait = null; super.onDestroyView() }

    private fun load() {
        error = false
        viewLifecycleOwner.lifecycleScope.launch {
            val r = tTry { withContext(Dispatchers.IO) { if (TDemo.on) TDemo.channel(args.channelIdentifier) else MediaServiceRepository.instance.getChannel(args.channelIdentifier) } }
            ch = r.getOrNull(); error = r.isFailure
            val c = ch
            if (c != null) {
                parts = c.tabs.filter { it.data.isNotEmpty() }.map { Part(names[it.name] ?: it.name.replaceFirstChar(Char::titlecase), it) }.ifEmpty { listOf(Part("Vídeos", null)) }
                parts.firstOrNull()?.let { f -> if (f.tab == null || f.tab.name == "videos") { c.relatedStreams.mapTo(f.items) { item(it) }; if (f.tab == null) { f.started = true; f.ended = c.nextpage == null; f.next = c.nextpage } } }
                parts = parts + Part("Sobre", null).apply { started = true; ended = true }
                chipsShow(); header(); more()
            }
            draw()
        }
    }
    private fun item(s: StreamItem) = ContentItem(url = s.url.orEmpty(), type = StreamItem.TYPE_STREAM, thumbnail = s.thumbnail.orEmpty(), title = s.title, uploaderUrl = s.uploaderUrl, uploaderAvatar = s.uploaderAvatar, duration = s.duration ?: -1, views = s.views ?: -1, isShort = s.isShort, uploaderVerified = s.uploaderVerified, uploaderName = s.uploaderName, uploaded = s.uploaded)
    private fun chipsShow() { at = at.coerceIn(parts.indices); chips?.set(parts.map { it.label }, emptyList(), at) }

    /** first page of the open chip, then the following ones while the list is scrolled */
    private fun more(next: Boolean = false) {
        val q = parts.getOrNull(at) ?: return
        if (job?.isActive == true || q.ended || q.started && !next) return
        val c = ch ?: return
        job = viewLifecycleOwner.lifecycleScope.launch {
            val r = tTry {
                withContext(Dispatchers.IO) {
                    val api = MediaServiceRepository.instance
                    if (TDemo.on) Triple(q.items.toList(), null, null)
                    else if (q.tab == null) api.getChannelNextPage(c.id!!, q.next!!).let { x -> Triple(x.relatedStreams.map { item(it) }, x.nextpage, null) }
                    else api.getChannelTab(q.tab.data, if (q.started) q.next else q.key).let { Triple(it.content, it.nextpage, it.sortingOptions) }
                }
            }
            r.onSuccess { (l, n, sort) ->
                if (!q.started) q.items.clear()
                q.started = true; q.failed = false; l.filterTo(q.items) { x -> q.items.none { it.url == x.url } }; q.next = n; q.ended = n == null || l.isEmpty()
                val popular = sort?.get("popular")
                if (popular != null && q.tab?.name == "videos" && q.key == null && parts.none { it.label == "Populares" }) { parts = parts.toMutableList().apply { add(1, Part("Populares", q.tab, popular)) }; chipsShow() }
            }.onFailure { q.failed = true; q.ended = q.started }
            draw()
        }.also { it.invokeOnCompletion { job = null } }
    }

    private fun header() {
        val c = ch ?: return
        val first = c.relatedStreams.firstOrNull()?.thumbnail
        p.text(c.name.orEmpty(), "Canal do YouTube", c.description.orEmpty().trim(), listOfNotNull("Canal", if (c.verified) "Verificado" else null),
            listOfNotNull(if (c.subscriberCount > 0) "person" to TFmt.count(c.subscriberCount) + " inscritos" else null), "A inscrição fica só neste celular, nada muda na sua conta.", c.bannerUrl?.ifEmpty { null } ?: first, c.avatarUrl)
        buttons()
    }
    private fun buttons() {
        val c = ch ?: return; val id = c.id ?: return
        val on = TState.isSubscribed(id)
        p.left(if (on) "check" else "plus", if (on) "Inscrito" else "Inscrever-se", on) { TState.toggleSubscribed(ctx, id, c.name.orEmpty(), c.avatarUrl, c.verified) { if (list != null) buttons() } }
        p.right("play", "Assistir") { parts.firstOrNull()?.items?.firstOrNull { it.type == StreamItem.TYPE_STREAM }?.let { ctx.openVideo(it.toStreamItem(), autoStart = true) } ?: ctx.tToast("Nenhum vídeo por aqui ainda") }
    }

    private fun draw() {
        val l = list ?: return
        val out = mutableListOf<TItem>(TItem.Block(p.head)); val c = ch
        if (c == null) { out += TItem.Block(if (error) ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { load(); draw() } else wait!!); l.show(out); return }
        val recent = (c.relatedStreams.ifEmpty { parts.firstOrNull()?.items.orEmpty().filter { it.type == StreamItem.TYPE_STREAM }.map { it.toStreamItem() } }).filter { !it.isShort }.take(8)
        if (gallery == null && recent.isNotEmpty()) gallery = ctx.col {
            put(ctx.mSection("Vídeos recentes"), MATCH)
            put(TRow(ctx, 240, make = { MCardView(requireContext(), play = false).apply { getChildAt(0).layoutParams.height = dp(135) } }) { v, i -> recent.getOrNull(i)?.let { s -> v.bind(s.title.orEmpty(), TFmt.meta(s), s.thumbnail) { ctx.openVideo(s) } } }.apply { show(recent.size) }, MATCH)
        }
        gallery?.let { out += TItem.Block(it) }
        chips?.let { out += TItem.Block(it) }
        val q = parts.getOrNull(at) ?: return
        if (q.label == "Sobre") out += TItem.Block(ctx.col { padDp(20, 14, 20, 0); put(ctx.tText(c.description.orEmpty().trim().ifEmpty { "Este canal não escreveu nada sobre ele." }, 15f, 500, 0xFFE3E3E8.toInt(), lineHeight = 1.58f), MATCH) })
        else if (q.items.isEmpty()) out += TItem.Block(if (q.failed) ctx.emptyBlock("Não carregou agora", "Confere a internet e tenta de novo.", "Tentar de novo") { q.ended = false; q.started = false; more() } else if (q.ended) ctx.emptyBlock("Nada por aqui", "Este canal não tem nada nessa parte.") else wait!!)
        else {
            val vids = q.items.filter { it.type == StreamItem.TYPE_STREAM }.map { it.toStreamItem() }.let { TubioHidden.filter(it) }
            if (q.tab?.name == "shorts") vids.chunked(2).forEach { out += TItem.Posters(it[0], it.getOrNull(1)) } else vids.forEach { out += TItem.Next(it) }
            q.items.filter { it.type == StreamItem.TYPE_PLAYLIST }.forEach { x -> out += TItem.Lib(x.name.orEmpty(), if (x.videos > 0) "${x.videos} vídeos" else "Playlist", x.thumbnail) { NavigationHelper.navigatePlaylist(ctx, x.url, PlaylistType.PUBLIC) } }
        }
        l.show(out)
    }

    private fun menu() {
        val c = ch ?: return
        ChannelOptionsBottomSheet().apply { arguments = bundleOf(IntentData.channelId to c.id, IntentData.channelName to c.name, IntentData.isSubscribed to TState.isSubscribed(c.id), IntentData.channelAvatar to c.avatarUrl) }.show(childFragmentManager)
    }
}
