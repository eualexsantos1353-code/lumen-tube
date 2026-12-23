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

/** LUMEN TUBIO — Baixados (prototype 3, section 11) */
class DownloadsFragment : com.github.libretube.ui.tubio.TScreen() {
    private lateinit var header: View
    private var items: List<DownloadWithItems>? = null

    override fun build() {
        header = ctx.col {
            put(ctx.screenHeader("Baixados", 24, 4, tvButton()), MATCH)
            put(subtitle("Vídeos salvos neste aparelho, pra assistir sem internet"), MATCH)
            put(View(ctx), MATCH, 8)
        }
        TState.changed.observe(viewLifecycleOwner) { reload() }
        TState.refresh()
        // progress of what is still coming
        viewLifecycleOwner.lifecycleScope.launch {
            while (true) { kotlinx.coroutines.delay(1500); if (items.orEmpty().any { !done(it) }) reload() }
        }
        // downloads started in another run of the app keep being followed
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }
                .filter { !done(it) && DownloadService.IS_DOWNLOAD_RUNNING }.forEach { context?.let { c -> TState.watch(c.applicationContext, it.download.videoId) } }
        }
    }

    private fun done(d: DownloadWithItems) = d.downloadItems.isNotEmpty() && d.downloadItems.all { it.isFinished }

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            items = withContext(Dispatchers.IO) { runCatching { Database.downloadDao().getAll() }.getOrDefault(emptyList()) }.reversed()
            draw()
        }
    }

    private fun draw() {
        val l = list ?: return
        val out = mutableListOf<TItem>(TItem.Block(header))
        val all = items.orEmpty()
        if (items != null && all.isEmpty()) out += TItem.Block(ctx.emptyBlock("Nenhum download ainda", "Abre um vídeo e toca no botão de baixar.", "Ver vídeos") { goTab(R.id.homeFragment) })
        all.forEach { d ->
            val i = d.download.toStreamItem()
            out += if (done(d)) TItem.Next(i) { ctx.openVideo(it, offline = true) } else {
                val got = d.downloadItems.sumOf { runCatching { it.path.fileSize() }.getOrDefault(0L) }
                val total = d.downloadItems.sumOf { it.downloadSize.coerceAtLeast(0) }
                val pct = if (total > 0) (got * 100 / total).coerceIn(0, 99) else 0
                val busy = d.download.videoId in TState.downloading
                TItem.Next(i, if (busy) "Baixando… $pct%" else "Parado em $pct% · toca pra tentar de novo") {
                    if (busy) ctx.tToast("Ainda está baixando") else retry(d)
                }
            }
        }
        l.show(out)
    }

    private fun retry(d: DownloadWithItems) {
        val app = ctx.applicationContext
        app.startService(Intent(app, DownloadService::class.java).setAction(DownloadService.ACTION_RESUME_ALL))
        TState.watch(app, d.download.videoId)
        ctx.tToast("Baixando…")
    }

    fun bindDownloadService() = TState.refresh()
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
