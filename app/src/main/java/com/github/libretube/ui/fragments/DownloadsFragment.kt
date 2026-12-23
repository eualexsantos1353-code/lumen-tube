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
import com.github.libretube.music.clock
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

/** LUMEN — Baixados: one screen for videos and music, with a filter (contract) */
class DownloadsFragment : com.github.libretube.ui.tubio.TScreen() {
    private lateinit var header: View
    private lateinit var chips: TChips
    private lateinit var count: android.widget.TextView
    private var items: List<DownloadWithItems>? = null
    private val kinds = listOf("Todos", "Vídeos", "Músicas")

    override fun build() {
        chips = TChips(ctx, round = true) { i -> filter = kinds[i]; draw() }
        count = subtitle("Salvos neste aparelho")
        header = ctx.col {
            put(ctx.screenHeader("Baixados", 24, 0, tvButton()), MATCH)
            put(count, MATCH); put(chips, MATCH)
        }
        TState.changed.observe(viewLifecycleOwner) { reload() }
        MLib.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        // progress of what is still coming
        viewLifecycleOwner.lifecycleScope.launch {
            while (true) { kotlinx.coroutines.delay(1500); if (items.orEmpty().any { !done(it) }) reload() }
        }
        // downloads started in another run of the app keep being followed
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }
                .filter { !done(it) && DownloadService.IS_DOWNLOAD_RUNNING && it.download.videoId !in MLib.downloads }.forEach { context?.let { c -> TState.watch(c.applicationContext, it.download.videoId) } }
        }
    }

    private fun done(d: DownloadWithItems) = d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished }

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            items = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }.reversed()
            draw()
        }
    }

    private val titles = HashMap<String, View>()
    override fun onDestroyView() { titles.clear(); super.onDestroyView() }

    /** cover, name, a red seal and the X that removes it from the phone */
    private fun row(art: String?, square: Boolean, title: String, meta: String, seal: String, ok: Boolean, open: () -> Unit, remove: () -> Unit): TItem {
        val v = ctx.row {
            background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE); padDp(12, 12, 6, 12)
            if (square) put(MCover(ctx, 16f).apply { set(art) }, 64, 64, r = 14) else put(TThumb(ctx, 9f / 16f, 14f).apply { com.github.libretube.helpers.ImageHelper.loadImage(art, image) }, 112, r = 14)
            put(ctx.col {
                put(ctx.tText(title, 15.5f, 800, lines = 2, lineHeight = 1.3f), MATCH); put(ctx.tText(meta, 13f, 600, T.MUT, 1), MATCH, t = 4)
                put(ctx.tText(seal, 13f, 800, if (ok) 0xFFFF8A80.toInt() else T.MUT, 1).apply { background = shape(if (ok) 0x29FF1F1F else T.PANEL2, dp(99).toFloat()); padDp(10, 5, 10, 5) }, t = 8)
            }, weight = 1f)
            put(ctx.tIcon("close", 20f, T.MUT).apply { background = oval(T.PANEL2, dp(1), T.LINE); contentDescription = "Remover download: $title"; tap { remove() } }, 44, 44, l = 8, r = 6)
            contentDescription = title; tap { open() }
        }
        return TItem.Block(android.widget.FrameLayout(ctx).apply { put(v, com.github.libretube.ui.tubio.MATCH, l = 20, t = 4, r = 20, b = 4) })
    }

    private fun draw() {
        val l = list ?: return
        chips.set(kinds, emptyList(), kinds.indexOf(filter).coerceAtLeast(0))
        val out = mutableListOf<TItem>(TItem.Block(header))
        val videos = items.orEmpty().filter { it.download.videoId !in MLib.downloads }
        val songs = MLib.downloads.values.toList().reversed()
        val n = videos.count { done(it) } + songs.count { MLib.downloaded(it.id) }
        count.text = (if (n == 1) "1 item baixado" else "$n itens baixados") + " · salvos neste aparelho"
        fun title(t: String) { if (filter == "Todos") out += TItem.Block(titles.getOrPut(t) { ctx.sectionTitle(t, top = 22, bottom = 8) }) }
        if (filter != "Músicas" && videos.isNotEmpty()) {
            title("Vídeos")
            videos.forEach { d ->
                val i = d.download.toStreamItem(); val ok = done(d); val id = d.download.videoId
                val got = d.downloadItems.sumOf { runCatching { it.path.fileSize() }.getOrDefault(0L) }
                val total = d.downloadItems.sumOf { it.downloadSize.coerceAtLeast(0) }
                val pct = if (total > 0) (got * 100 / total).coerceIn(0, 99) else 0; val busy = id in TState.downloading
                out += row(i.thumbnail, false, i.title.orEmpty(), TFmt.short(i), if (ok) "Baixado · sem internet" else if (busy) "Baixando… $pct%" else "Parado em $pct% · toca pra continuar", ok,
                    { if (ok) ctx.openVideo(i, offline = true) else if (busy) ctx.tToast("Ainda está baixando") else retry(d) }) { MSheets.ask(ctx, "Remover o download?", i.title.orEmpty(), "Remover") { remove(d) } }
            }
        }
        if (filter != "Vídeos" && songs.isNotEmpty()) {
            title("Músicas")
            val ready = songs.filter { MLib.downloaded(it.id) }
            songs.forEach { s ->
                val ok = MLib.downloaded(s.id)
                out += row(MLib.cover(s), true, s.title, listOf(s.artist, clock(s.sec)).filter { it.isNotEmpty() }.joinToString(" · "), if (ok) "Baixada · sem internet" else if (MLib.progress != null) "Baixando" else "Parada · toca pra continuar", ok,
                    { if (ok) (activity as? com.github.libretube.ui.activities.MainActivity)?.music?.play(ready, ready.indexOf(s), "Baixadas") else MLib.resume(ctx) }) { MLib.remove(ctx, listOf(s.id)) }
            }
        }
        if (items != null && out.size == 1) out += TItem.Block(if (filter == "Músicas") ctx.emptyBlock("Nenhuma música baixada", "Segura uma música e toca em Baixar.", "Buscar música") { (activity as? com.github.libretube.ui.activities.MainActivity)?.music?.let { m -> if (!m.music) m.switchMode(); m.tab(R.id.musicSearchFragment) } }
            else ctx.emptyBlock("Nenhum download ainda", "Baixa um vídeo ou uma música e ele aparece aqui.", "Ver vídeos") { (activity as? com.github.libretube.ui.activities.MainActivity)?.music?.let { m -> if (m.music) m.switchMode() }; goTab(R.id.homeFragment) })
        l.show(out)
    }

    private fun remove(d: DownloadWithItems) {
        val app = ctx.applicationContext
        TState.scope.launch(Dispatchers.IO) { runCatching { DownloadHelper.deleteDownloadIncludingFiles(d) }; TState.reload(); app.tToast("Download removido") }
    }

    private fun retry(d: DownloadWithItems) {
        val app = ctx.applicationContext
        app.startService(Intent(app, DownloadService::class.java).setAction(DownloadService.ACTION_RESUME_ALL))
        TState.watch(app, d.download.videoId)
        ctx.tToast("Baixando…")
    }

    fun bindDownloadService() = TState.refresh()

    companion object { /** kept while the app is open; Biblioteca opens it on "Músicas" */ var filter = "Todos" }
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
