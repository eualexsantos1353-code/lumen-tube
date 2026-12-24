package com.github.libretube.ui.fragments

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.Parcelable
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.commit
import androidx.fragment.app.replace
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.github.libretube.R
import com.github.libretube.constants.IntentData
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.databinding.FragmentDownloadContentBinding
import com.github.libretube.databinding.FragmentDownloadsBinding
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.db.obj.Download
import com.github.libretube.db.obj.DownloadPlaylistWithDownload
import com.github.libretube.db.obj.DownloadWithItems
import com.github.libretube.db.obj.filterByTab
import com.github.libretube.extensions.ceilHalf
import com.github.libretube.extensions.dpToPx
import com.github.libretube.extensions.formatAsFileSize
import com.github.libretube.extensions.serializable
import com.github.libretube.extensions.setOnDismissListener
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.obj.DownloadStatus
import com.github.libretube.obj.bottomsheetitem.BottomSheetItem
import com.github.libretube.obj.bottomsheetitem.BottomSheetItemTitle
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.receivers.DownloadReceiver
import com.github.libretube.services.DownloadService
import com.github.libretube.ui.adapters.DownloadPlaylistAdapter
import com.github.libretube.ui.adapters.DownloadsAdapter
import com.github.libretube.ui.base.DynamicLayoutManagerFragment
import com.github.libretube.ui.extensions.setOnBackPressed
import com.github.libretube.ui.models.CommonPlayerViewModel
import com.github.libretube.ui.models.DownloadsViewModel
import com.github.libretube.ui.sheets.BaseBottomSheet
import com.github.libretube.ui.viewholders.DownloadsViewHolder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayoutMediator
import com.github.libretube.ui.tubio.*
import com.github.libretube.music.MCover
import com.github.libretube.music.MLib
import com.github.libretube.music.MSheets
import com.github.libretube.music.PDown
import com.github.libretube.music.PLib
import com.github.libretube.music.V
import com.github.libretube.music.vH
import com.github.libretube.music.vOffSwitch
import com.github.libretube.music.vRb
import com.github.libretube.music.vEmpty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlin.io.path.fileSize

enum class DownloadTab {
    VIDEO,
    AUDIO,
    PLAYLIST
}

@Parcelize
sealed class DownloadSortingOrder(
    @get:StringRes @field:StringRes
    val titleStringRes: Int,
    @get:DrawableRes @field:DrawableRes
    val drawableRes: Int,
    val ordinal: Int,
) : BottomSheetItem(
    title = BottomSheetItemTitle.StringResource(titleStringRes),
    drawable = drawableRes,
), Parcelable {
    companion object {
        val entries = listOf(
            Oldest, Newest, Alphabetic, Duration, Channel, Size
        ).sortedBy(DownloadSortingOrder::ordinal)
    }

    data object Oldest : DownloadSortingOrder(
        titleStringRes = R.string.least_recent,
        drawableRes = R.drawable.ic_sort_by_oldest,
        ordinal = 1,
    )

    data object Newest : DownloadSortingOrder(
        titleStringRes = R.string.most_recent,
        drawableRes = R.drawable.ic_sort_by_newest,
        ordinal = 2,
    )

    data object Alphabetic : DownloadSortingOrder(
        titleStringRes = R.string.alphabetic,
        drawableRes = R.drawable.ic_sort_by_alpha,
        ordinal = 3,
    )

    data object Duration : DownloadSortingOrder(
        titleStringRes = R.string.duration,
        drawableRes = R.drawable.ic_time_outlined,
        ordinal = 4,
    )

    data object Channel : DownloadSortingOrder(
        titleStringRes = R.string.sort_channel,
        drawableRes = R.drawable.ic_person,
        ordinal = 5,
    )

    data object Size : DownloadSortingOrder(
        titleStringRes = R.string.sort_size,
        drawableRes = R.drawable.ic_sort_by_file_size,
        ordinal = 6,
    )
}

/** VIBE — Downloads: video, music and podcast in one place, with the space each one takes */
class DownloadsFragment : com.github.libretube.ui.tubio.TScreen() {
    private lateinit var header: android.widget.LinearLayout
    private lateinit var box: android.widget.LinearLayout
    private val offBox by lazy { android.widget.FrameLayout(ctx) }
    private var items: List<DownloadWithItems>? = null
    private val kinds = listOf("Tudo", "Vídeos", "Músicas", "Podcasts")
    private val tints get() = listOf(T.RED, T.TXT, if (T.light) 0xFF7A8C9C.toInt() else 0xFF77777D.toInt())
    private val host get() = (activity as? com.github.libretube.ui.activities.MainActivity)?.music

    override fun build() {
        list?.tall = true
        box = ctx.row { padDp(18, 8, 18, 4) }
        header = ctx.col {
            val inVideo = host?.music != true
            put(ctx.row { padDp(18, 14, 18, 6); if (!inVideo) put(ctx.vRb("back", "Voltar") { host?.pop() }, 44, 44, r = 12); put(ctx.tText("Downloads", 32f, 900, lines = 1, tracking = -.7f), weight = 1f)
                put(ctx.vRb("search", "Buscar") { if (inVideo) { TrendsFragment.focusSearch = true; goTab(R.id.trendsFragment) } else host?.tab(if (host?.mode == 2) R.id.podSearchFragment else R.id.musicSearchFragment, true) }, 44, 44) }, MATCH)
            put(offBox, MATCH, l = 18, t = 4, r = 18, b = 8)
            put(box, MATCH)
        }
        com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { offBox.removeAllViews(); offBox.put(ctx.vOffSwitch(), com.github.libretube.ui.tubio.MATCH) }
        TState.changed.observe(viewLifecycleOwner) { reload() }
        MLib.changed.observe(viewLifecycleOwner) { reload() }
        PLib.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        // progress of what is still coming
        viewLifecycleOwner.lifecycleScope.launch {
            while (true) { kotlinx.coroutines.delay(1500); if (items.orEmpty().any { !done(it) }) reload() else { val s = eps(); if (s != seen) draw() } }
        }
        // downloads started in another run of the app keep being followed
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }
                .filter { !done(it) && DownloadService.IS_DOWNLOAD_RUNNING && it.download.videoId !in MLib.downloads }.forEach { context?.let { c -> TState.watch(c.applicationContext, it.download.videoId) } }
        }
    }

    private fun done(d: DownloadWithItems) = d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished }
    private fun got(d: DownloadWithItems) = d.downloadItems.sumOf { runCatching { it.path.fileSize() }.getOrDefault(0L) }

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            items = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }.filter { !com.github.libretube.music.VClean.hidden(it.download.videoId) }.reversed()
            draw()
        }
    }

    /** cover, name, whose it is, length and size, and the bin that deletes it */
    private fun row(kind: Int, art: String?, title: String, meta: String, open: () -> Unit, remove: () -> Unit): TItem = TItem.Block(ctx.row {
        padDp(18, 8, 10, 8)
        put(ctx.row {
            put(MCover(ctx, 14f).apply { set(art) }, if (kind == 0) 104 else 58, 58, r = 13)
            put(ctx.col { put(ctx.tText(title, 14.5f, 800, lines = 2, lineHeight = 1.3f), MATCH); put(ctx.tText(meta, 13f, 600, T.MUT, if (kind == 2) 2 else 1), MATCH, t = 2) }, weight = 1f)
            contentDescription = title; tap { open() }
        }, weight = 1f)
        put(ctx.tIcon("trash", 20f, T.MUT, 1.9f).apply { contentDescription = "Apagar o download de $title"; tap { remove() } }, 44, 44, l = 4)
    })

    private val ring by lazy { TRing(ctx) }
    private fun space(by: List<Long>) {
        box.removeAllViews(); val now = kinds.indexOf(filter).coerceAtLeast(0)
        box.put(android.widget.FrameLayout(ctx).apply { (ring.parent as? android.view.ViewGroup)?.removeView(ring); ring.set(by.mapIndexed { i, b -> tints[i] to b.toFloat() }); put(ring, com.github.libretube.ui.tubio.MATCH, com.github.libretube.ui.tubio.MATCH)
            put(ctx.col { gravity = android.view.Gravity.CENTER; put(ctx.tText(V.size(by.sum()), 26f, 900, lines = 1, tracking = -.5f)); put(ctx.tText("neste celular", 11.5f, 700, T.MUT, 1), t = 4) }, com.github.libretube.ui.tubio.WRAP, com.github.libretube.ui.tubio.WRAP, android.view.Gravity.CENTER) }, 148, 148, r = 20)
        box.put(ctx.col { listOf("Vídeo", "Música", "Podcast").forEachIndexed { i, n -> val on = now == i + 1
            put(ctx.row { background = shape(if (on) T.V2 else T.V1, dp(14).toFloat()); padDp(13, 0, 13, 0); put(View(ctx).apply { background = shape(tints[i], dp(4).toFloat()) }, 11, 11, r = 10); put(ctx.tText(n, 14.5f, 800, lines = 1), weight = 1f); put(ctx.tText(V.size(by[i]), 13f, 600, T.MUT, 1), l = 6)
                isSelected = on; contentDescription = "$n, ${V.size(by[i])}"; tap { filter = if (on) "Tudo" else kinds[i + 1]; draw() } }, com.github.libretube.ui.tubio.MATCH, 42, t = if (i == 0) 0 else 6) } }, weight = 1f)
    }

    /** what each episode says now: the screen is only made again when it changes */
    private var seen = ""
    private fun eps() = PLib.downloads.values.joinToString { it.ep.id + if (it.ep.yt) "${PLib.progress(ctx, it.ep.id)}" else "${it.ok}" + com.github.libretube.music.PodDl.say(it) }
    private fun draw() {
        val l = list ?: return; val c = ctx; seen = eps()
        val f = filter.takeIf { it in kinds } ?: "Tudo"
        val out = mutableListOf<TItem>()
        val byId = items.orEmpty().associateBy { it.download.videoId }
        val videos = items.orEmpty().filter { it.download.videoId !in MLib.downloads }
        val songs = MLib.downloads.values.toList().reversed().filter { it.id !in PLib.downloads }
        val eps = PLib.downloads.values.toList().reversed()
        fun size(id: String) = byId[id]?.let { got(it) } ?: 0L
        fun epSize(d: PDown) = if (d.ep.yt) size(d.ep.id) else PLib.bytes(d.ep.id)
        space(listOf(videos.sumOf { got(it) }, songs.sumOf { size(it.id) }, eps.sumOf { epSize(it) }))
        fun meta(vararg s: String) = s.filter { it.isNotEmpty() }.joinToString(" · ")
        l.light(videos.firstOrNull()?.download?.toStreamItem()?.thumbnail ?: songs.firstOrNull()?.let { MLib.cover(it) } ?: eps.firstOrNull()?.let { it.ep.art ?: it.ep.showArt })
        if (f == "Tudo" || f == "Vídeos") videos.forEach { d ->
            val i = d.download.toStreamItem(); val ok = done(d); val id = d.download.videoId; val g = got(d); val total = d.downloadItems.sumOf { it.downloadSize.coerceAtLeast(0) }
            val pct = if (total > 0) (g * 100 / total).coerceIn(0, 99) else 0; val busy = id in TState.downloading
            out += row(0, i.thumbnail, i.title.orEmpty(), meta(TFmt.channel(i), if ((i.duration ?: 0) > 0) TFmt.mins(i.duration!!) else "", if (ok) V.size(g) else if (busy) "baixando $pct%" else "parado em $pct%"),
                { if (ok) c.openVideo(i, offline = true) else if (busy) c.tToast("Ainda está baixando") else retry(d) }) { MSheets.ask(c, "Apagar o download?", i.title.orEmpty(), "Apagar") { remove(d) } }
        }
        if (f == "Tudo" || f == "Músicas") { val ready = songs.filter { MLib.downloaded(it.id) }
            songs.forEach { s -> val ok = MLib.downloaded(s.id)
                out += row(1, MLib.cover(s), s.title, meta(s.artist, if (ok) V.size(size(s.id)) else if (MLib.progress != null) "baixando" else "parada, toca pra continuar"),
                    { if (ok) host?.play(ready, ready.indexOf(s), "Downloads") else MLib.resume(c) }) { MLib.remove(c, listOf(s.id)) } } }
        if (f == "Tudo" || f == "Podcasts") eps.forEach { d -> val p = PLib.progress(c, d.ep.id) ?: 0
            out += row(2, d.ep.art ?: d.ep.showArt, d.ep.title, if (d.err != null) com.github.libretube.music.PodDl.say(d) else meta(d.ep.showTitle, if (d.ep.sec > 0) TFmt.mins(d.ep.sec.toLong()) else "", if (p == 100) V.size(epSize(d)) else if (p < 0) "falhou, toca pra tentar" else if (d.ep.yt) "baixando" else com.github.libretube.music.PodDl.say(d)),
                { if (p == 100) { com.github.libretube.music.Pod.play(d.ep, "Downloads"); host?.openPlayer() } else if (p < 0) PLib.download(c, d.ep) else { com.github.libretube.music.PodDl.wake(c); c.tToast(if (d.ep.yt) "Ainda está baixando" else com.github.libretube.music.PodDl.say(d).replaceFirstChar { it.uppercase() }) } }) { PLib.remove(c, d.ep.id) } }
        val n = out.size; out.add(0, TItem.Block(header))
        com.github.libretube.music.VClean.label()?.let { t -> out.add(1, TItem.Block(android.widget.FrameLayout(c).apply { put(c.row { background = shape(T.V1, dp(18).toFloat()); padDp(16, 0, 8, 0); put(c.tIcon("trash", 19f, T.MUT, 1.9f), 19, 19, r = 12); put(c.tText(t, 14f, 800, lines = 1), weight = 1f)
            put(c.tText("Desfazer", 14f, 900, T.ACC, 1).apply { gravity = android.view.Gravity.CENTER; padDp(12, 0, 12, 0); contentDescription = "Desfazer: $t"; tap { com.github.libretube.music.VClean.undo(); c.tToast("Voltou pros Downloads") } }, com.github.libretube.ui.tubio.WRAP, 52) }, com.github.libretube.ui.tubio.MATCH, 52, l = 18, t = 12, r = 18) })) }
        out.add(if (com.github.libretube.music.VClean.label() == null) 1 else 2, TItem.Block(c.vH(listOf("Pronto sem internet", "Vídeos", "Músicas", "Episódios")[kinds.indexOf(f)], if (n == 1) "1 item" else "$n itens")))
        if (items != null && n == 0) out += TItem.Block(android.widget.FrameLayout(c).apply { put(c.vEmpty("dlSimple", "Nada baixado ainda", when (f) { "Músicas" -> "No menu de uma música, toca em Baixar."; "Podcasts" -> "Toca num episódio e depois em Baixar."; else -> "Baixa um vídeo, uma música ou um episódio e ele aparece aqui." }), com.github.libretube.ui.tubio.MATCH, l = 18, t = 10, r = 18) })
        l.show(out)
    }

    private fun remove(d: DownloadWithItems) {
        val app = ctx.applicationContext
        TState.scope.launch(Dispatchers.IO) { runCatching { DownloadHelper.deleteDownloadIncludingFiles(d) }; TState.reload(); app.tToast("Download apagado") }
    }

    private fun retry(d: DownloadWithItems) {
        val app = ctx.applicationContext
        app.startService(Intent(app, DownloadService::class.java).setAction(DownloadService.ACTION_RESUME_ALL))
        TState.watch(app, d.download.videoId)
        ctx.tToast("Baixando…")
    }

    fun bindDownloadService() = TState.refresh()

    companion object { /** kept while the app is open */ var filter = "Tudo" }
}

/** sorting used by the offline player */
class DownloadsFragmentPage {
    companion object {
        fun sortDownloadWithItemsList(
            items: List<DownloadWithItems>,
            selectedSortType: DownloadSortingOrder
        ): List<DownloadWithItems> {
            return when (selectedSortType) {
                DownloadSortingOrder.Oldest -> items
                DownloadSortingOrder.Newest -> items.reversed()
                DownloadSortingOrder.Alphabetic -> items.sortedBy { it.download.title }
                DownloadSortingOrder.Duration -> items.sortedBy { it.download.duration }
                DownloadSortingOrder.Channel -> items.sortedBy { it.download.uploader }
                DownloadSortingOrder.Size -> items.sortedBy { it.downloadItems.sumOf { o -> o.downloadSize } }
            }
        }

        // ugly HACK: should probably be refactored in the future
        fun sortDownloadList(
            items: List<Download>,
            selectedSortType: DownloadSortingOrder
        ): List<Download> {
            return when (selectedSortType) {
                DownloadSortingOrder.Oldest -> items
                DownloadSortingOrder.Newest -> items.reversed()
                DownloadSortingOrder.Alphabetic -> items.sortedBy { it.title }
                DownloadSortingOrder.Duration -> items.sortedBy { it.duration }
                DownloadSortingOrder.Channel -> items.sortedBy { it.uploader }
                DownloadSortingOrder.Size -> items
            }
        }
    }
}
