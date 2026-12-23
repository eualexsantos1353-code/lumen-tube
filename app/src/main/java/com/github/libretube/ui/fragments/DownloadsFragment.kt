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
import com.github.libretube.music.clock
import com.github.libretube.music.vBack
import com.github.libretube.music.vChip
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
    private lateinit var chips: TFlow
    private var items: List<DownloadWithItems>? = null
    private val kinds = listOf("Tudo", "Vídeos", "Músicas", "Podcasts")
    private val tints = listOf(0xFFFF453A.toInt(), 0xFF38BDF8.toInt(), 0xFFA78BFA.toInt())
    private val host get() = (activity as? com.github.libretube.ui.activities.MainActivity)?.music

    override fun build() {
        list?.tall = true
        box = ctx.col { background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(18, 18, 18, 18) }
        chips = TFlow(ctx, 8).apply { padDp(18, 18, 18, 8) }
        header = ctx.col {
            val inVideo = host?.music != true
            if (!inVideo) put(ctx.vBack { host?.pop() }, MATCH)
            put(ctx.row { padDp(18, if (inVideo) 24 else 2, 18, 0); put(ctx.tText("Downloads", 27f, 800, lines = 1, tracking = -.5f), weight = 1f); if (inVideo) put(tvButton(), 48, 48) }, MATCH)
            put(ctx.tText("Vídeo, música e podcast baixados, tudo num lugar só.", 13f, 500, T.MUT), MATCH, l = 18, t = 4, r = 18)
            put(box, MATCH, l = 18, t = 16, r = 18); put(chips, MATCH)
        }
        TState.changed.observe(viewLifecycleOwner) { reload() }
        MLib.changed.observe(viewLifecycleOwner) { reload() }
        PLib.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        // progress of what is still coming
        viewLifecycleOwner.lifecycleScope.launch {
            while (true) { kotlinx.coroutines.delay(1500); if (items.orEmpty().any { !done(it) }) reload() else if (PLib.downloads.keys.any { (PLib.progress(ctx, it) ?: -1) in 0..99 }) draw() }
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
            items = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }.reversed()
            draw()
        }
    }

    /** cover, name, kind, size and the bin that deletes it */
    private fun row(kind: Int, art: String?, title: String, meta: String, state: String, open: () -> Unit, remove: () -> Unit): TItem {
        val v = ctx.row {
            background = shape(T.PANEL, dp(19).toFloat(), dp(1), T.LINE); padDp(12, 11, 9, 11)
            if (kind == 0) put(TThumb(ctx, 9f / 16f, 12f).apply { com.github.libretube.helpers.ImageHelper.loadImage(art, image) }, 90, r = 12) else put(MCover(ctx, 14f).apply { set(art) }, 56, 56, r = 12)
            put(ctx.col {
                put(ctx.tText(title, 14.5f, 700, lines = 2, lineHeight = 1.3f), MATCH); put(ctx.tText(meta, 12.5f, 600, T.MUT, 1), MATCH, t = 2)
                put(ctx.row {
                    put(ctx.row { background = shape(T.PANEL2, dp(99).toFloat(), dp(1), T.LINE); padDp(9, 3, 9, 3); put(View(ctx).apply { background = oval(tints[kind]) }, 7, 7, r = 6); put(ctx.tText(listOf("Vídeo", "Música", "Podcast")[kind], 11f, 800, lines = 1)) })
                    put(ctx.tText(state, 12f, 800, T.MUT2, 1), l = 8)
                }, MATCH, t = 7)
            }, weight = 1f)
            put(ctx.tIcon("trash", 20f, T.SOFT, 1.9f).apply { background = oval(T.PANEL2); contentDescription = "Apagar o download de $title"; tap { remove() } }, 44, 44, l = 6)
            contentDescription = title; tap { open() }
        }
        return TItem.Block(android.widget.FrameLayout(ctx).apply { put(v, com.github.libretube.ui.tubio.MATCH, l = 18, t = 4, r = 18, b = 5) })
    }

    private fun space(video: Long, song: Long, pod: Long) {
        box.removeAllViews(); val all = video + song + pod; val cap = V.limitGb * 1_000_000_000L
        box.put(ctx.tText("ESPAÇO USADO NO CELULAR", 11f, 800, T.MUT2, 1, tracking = .9f))
        box.put(ctx.row { gravity = android.view.Gravity.BOTTOM; put(ctx.tText(V.size(all), 30f, 900, lines = 1, tracking = -.6f)); put(ctx.tText("de ${V.limitGb} GB no limite", 13f, 700, T.MUT, 1), l = 7, b = 4) }, t = 4)
        box.put(ctx.row { background = shape(T.TRACK, dp(99).toFloat()); clipToOutline = true; val left = (cap - all).coerceAtLeast(0)
            listOf(video, song, pod).forEachIndexed { i, b -> if (b > 0) put(View(ctx).apply { setBackgroundColor(tints[i]) }, h = 10, weight = maxOf(b.toFloat(), cap * .012f)) }; put(View(ctx), h = 10, weight = maxOf(left.toFloat(), 1f)) }, MATCH, 10, t = 14)
        box.put(TFlow(ctx, 14).apply { listOf("Vídeos" to video, "Músicas" to song, "Podcasts" to pod).forEachIndexed { i, (n, b) -> addView(ctx.row { put(View(ctx).apply { background = oval(tints[i]) }, 9, 9, r = 6); put(ctx.tText("$n ${V.size(b)}", 12.5f, 700, T.MUT, 1)) }) } }, MATCH, t = 11)
    }

    private fun draw() {
        val l = list ?: return; val c = ctx
        val f = filter.takeIf { it in kinds } ?: "Tudo"
        chips.removeAllViews(); kinds.forEach { k -> chips.addView(c.vChip(k, k == f) { filter = k; draw() }) }
        val out = mutableListOf<TItem>(TItem.Block(header))
        val byId = items.orEmpty().associateBy { it.download.videoId }
        val videos = items.orEmpty().filter { it.download.videoId !in MLib.downloads }
        val songs = MLib.downloads.values.toList().reversed().filter { it.id !in PLib.downloads }
        val eps = PLib.downloads.values.toList().reversed()
        fun size(id: String) = byId[id]?.let { got(it) } ?: 0L
        fun epSize(d: PDown) = if (d.ep.yt) size(d.ep.id) else PLib.bytes(d.ep.id)
        space(videos.sumOf { got(it) }, songs.sumOf { size(it.id) }, eps.sumOf { epSize(it) })
        if (f == "Tudo" || f == "Vídeos") videos.forEach { d ->
            val i = d.download.toStreamItem(); val ok = done(d); val id = d.download.videoId; val g = got(d); val total = d.downloadItems.sumOf { it.downloadSize.coerceAtLeast(0) }
            val pct = if (total > 0) (g * 100 / total).coerceIn(0, 99) else 0; val busy = id in TState.downloading
            out += row(0, i.thumbnail, i.title.orEmpty(), TFmt.short(i), if (ok) V.size(g) else if (busy) "Baixando… $pct%" else "Parado em $pct%",
                { if (ok) c.openVideo(i, offline = true) else if (busy) c.tToast("Ainda está baixando") else retry(d) }) { MSheets.ask(c, "Apagar o download?", i.title.orEmpty(), "Apagar") { remove(d) } }
        }
        if (f == "Tudo" || f == "Músicas") { val ready = songs.filter { MLib.downloaded(it.id) }
            songs.forEach { s -> val ok = MLib.downloaded(s.id)
                out += row(1, MLib.cover(s), s.title, listOf(s.artist, clock(s.sec)).filter { it.isNotEmpty() }.joinToString(" • "), if (ok) V.size(size(s.id)) else if (MLib.progress != null) "Baixando" else "Parada · toca pra continuar",
                    { if (ok) host?.play(ready, ready.indexOf(s), "Downloads") else MLib.resume(c) }) { MLib.remove(c, listOf(s.id)) } } }
        if (f == "Tudo" || f == "Podcasts") eps.forEach { d -> val p = PLib.progress(c, d.ep.id) ?: 0
            out += row(2, d.ep.art ?: d.ep.showArt, d.ep.title, listOf(d.ep.showTitle, if (d.ep.sec > 0) com.github.libretube.music.MApi.long(d.ep.sec) else "").filter { it.isNotEmpty() }.joinToString(" • "), if (p == 100) V.size(epSize(d)) else if (p < 0) "Falhou · toca pra tentar" else if (p == 0) "Esperando" else "Baixando… $p%",
                { if (p == 100) { com.github.libretube.music.Pod.play(d.ep, "Downloads"); host?.openPlayer() } else if (p < 0) PLib.download(c, d.ep) else c.tToast("Ainda está baixando") }) { PLib.remove(c, d.ep.id) } }
        if (items != null && out.size == 1) out += TItem.Block(android.widget.FrameLayout(c).apply { put(c.vEmpty("dlSimple", "Nada baixado ainda", when (f) { "Músicas" -> "No menu de uma música, toca em Baixar."; "Podcasts" -> "Toca na seta de um episódio."; else -> "Baixa um vídeo, uma música ou um episódio e ele aparece aqui." }), com.github.libretube.ui.tubio.MATCH, l = 18, t = 10, r = 18) })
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
