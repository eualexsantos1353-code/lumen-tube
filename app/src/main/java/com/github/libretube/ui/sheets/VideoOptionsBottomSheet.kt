package com.github.libretube.ui.sheets

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.WatchHistoryEntryMetadata
import com.github.libretube.constants.IntentData
import com.github.libretube.enums.ShareObjectType
import com.github.libretube.extensions.parcelable
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.ShareHelper
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioCast
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.obj.ShareData
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.dialogs.AddToPlaylistDialog
import com.github.libretube.ui.tubio.MATCH
import com.github.libretube.ui.tubio.T
import com.github.libretube.ui.tubio.TAvatar
import com.github.libretube.ui.tubio.TFmt
import com.github.libretube.ui.tubio.TQueue
import com.github.libretube.ui.tubio.TSheet
import com.github.libretube.ui.tubio.TState
import com.github.libretube.ui.tubio.TThumb
import com.github.libretube.ui.tubio.col
import com.github.libretube.ui.tubio.dp
import com.github.libretube.ui.tubio.oval
import com.github.libretube.ui.tubio.padDp
import com.github.libretube.ui.tubio.put
import com.github.libretube.ui.tubio.roundIcon
import com.github.libretube.ui.tubio.row
import com.github.libretube.ui.tubio.shape
import com.github.libretube.ui.tubio.tIcon
import com.github.libretube.ui.tubio.tText
import com.github.libretube.ui.tubio.tToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * LUMEN TUBIO: options of a video (hold a card or tap ⋮), exactly as in the approved prototype: header with thumb,
 * title and channel; groups Assistir / Fila e salvar / Compartilhar / Não quer ver isso?. Saving, playlist and
 * download change right there without closing the sheet.
 */
class VideoOptionsBottomSheet : DialogFragment() {
    private lateinit var item: StreamItem
    private var playlistId: String? = null
    private var sheet: Sheet? = null

    fun show(fm: FragmentManager) = show(fm, VideoOptionsBottomSheet::class.java.name)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        item = requireArguments().parcelable(IntentData.streamItem)!!
        playlistId = arguments?.getString(IntentData.playlistId)
        parentFragmentManager.setFragmentResultListener(AddToPlaylistDialog.ADD_TO_PLAYLIST_DIALOG_DISMISSED_KEY, this) { _, _ -> TState.refresh() }
        return Sheet(requireContext()).also { sheet = it }
    }

    override fun onDestroyView() { sheet = null; super.onDestroyView() }

    private inner class Sheet(c: Context) : TSheet(c) {
        private val vid = item.url.orEmpty().toID()
        private var watched: Boolean? = null

        init {
            bodyBottom = 20
            head.put(c.row {
                padDp(20, 2, 14, 16)
                val th = TThumb(c, 9f / 16f, 14f)
                ImageHelper.loadImage(item.thumbnail, th.image)
                if ((item.duration ?: 0) > 0) th.put(c.tText(TFmt.time(item.duration!!), 12f, 700, lines = 1).apply {
                    background = shape(T.BLACK85, dp(6).toFloat()); padDp(6, 2, 6, 2)
                }, g = Gravity.BOTTOM or Gravity.END, r = 6, b = 6)
                put(th, 112, r = 14)
                put(c.col {
                    put(c.tText(item.title.orEmpty(), 16.5f, 800, lines = 3, lineHeight = 1.3f), MATCH)
                    put(c.row {
                        put(TAvatar(c, 10f).apply { set(item.uploaderAvatar, TFmt.channel(item), item.uploaderUrl, item.url) }, 20, 20, r = 7)
                        put(c.tText(listOf(TFmt.channel(item), if (item.isLive) "AO VIVO" else TFmt.time(item.duration ?: 0)).filter { it.isNotEmpty() }.joinToString(" · "), 13.5f, 600, T.MUT, 1), weight = 1f)
                    }, MATCH, t = 7)
                }, weight = 1f, r = 14)
                put(c.roundIcon("close", "Fechar", 20f) { dismiss() }, 48, 48)
            }, MATCH)
            head.put(View(c).apply { setBackgroundColor(T.LINE) }, MATCH, 1)
            body.padDp(16, 8, 16, 20)
            render()
            TState.changed.observe(this@VideoOptionsBottomSheet) { render() }
            lifecycleScope.launch {
                val e = withContext(Dispatchers.IO) { runCatching { UserDataRepositoryHelper.userDataRepository.getFromWatchHistory(vid) }.getOrNull() }
                watched = when { e == null -> null; e.metadata.finished -> true; else -> null }
                render()
            }
        }

        private fun group(label: String, danger: Boolean, rows: LinearLayout.() -> Unit) {
            body.put(context.tText(label, 13f, 700, T.MUT2), l = 6, t = if (body.childCount == 0) 8 else 14, b = 9)
            body.put(context.col {
                background = shape(T.PANEL, dp(22).toFloat(), dp(1), if (danger) 0x38FF5046 else T.LINE)
                rows()
            }, MATCH)
        }

        private fun LinearLayout.opt(icon: String, label: String, sub: String = "", checked: Boolean = false, danger: Boolean = false, act: () -> Unit) {
            if (childCount > 0) put(View(context).apply { setBackgroundColor(T.LINE) }, MATCH, 1, l = 72)
            val fg = if (danger) T.ACC else T.TXT
            put(context.row {
                minimumHeight = dp(62)
                padDp(16, 10, 16, 10)
                put(context.tIcon(icon, 22f, if (danger) fg else T.SOFT).apply { background = oval(if (danger) 0x1FFF3C32 else T.VEIL) }, 42, 42, r = 14)
                put(context.col {
                    put(context.tText(label, 15.5f, 600, fg, lineHeight = 1.3f), MATCH)
                    if (sub.isNotEmpty()) put(context.tText(sub, 13f, 500, T.MUT, lineHeight = 1.3f), MATCH, t = 2)
                }, weight = 1f)
                if (checked) put(context.tIcon("check", 15f, T.ONT, 2.6f).apply { background = oval(T.ON) }, 26, 26, l = 14)
                isClickable = true; isFocusable = true
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x18FFFFFF), null, android.graphics.drawable.ColorDrawable(-1))
                contentDescription = label + if (checked) ", ativado" else ""
                setOnClickListener { act() }
            }, MATCH)
        }

        private fun render() {
            val inQueue = TQueue.has(vid)
            val saved = vid in TState.saved
            val inList = vid in TState.inPlaylists
            val down = vid in TState.downloaded
            val busy = vid in TState.downloading
            body.removeAllViews()
            group("Assistir", false) {
                opt("bg", "Reproduzir em segundo plano", "Só o áudio, mesmo com a tela apagada") {
                    dismiss()
                    NavigationHelper.navigateVideo(requireActivity(), PlayerData(videoId = vid, playlistId = playlistId), audioOnlyPlayerRequested = true)
                }
                opt("eyeOff", "Marcar como não assistido", checked = watched == false) { mark(false) }
                opt("eye", "Marcar como assistido", checked = watched == true) { mark(true) }
            }
            group("Fila e salvar", false) {
                opt("queueNext", "Adicionar como próximo na fila", if (inQueue) "Já está na fila de reprodução" else "") { queue(true) }
                opt("queueLast", "Adicionar como último na fila") { queue(false) }
                opt("clock", if (saved) "Salvo em Assistir mais tarde" else "Salvar em Assistir mais tarde", if (saved) "Toque pra remover da lista" else "", saved) {
                    TState.toggleSaved(requireActivity(), item)
                }
                opt("playlist", if (inList) "Salvo na playlist" else "Salvar na playlist", if (inList) "Toque pra remover da playlist" else "", inList) {
                    if (inList) TState.removeFromPlaylists(requireActivity(), item) { render() }
                    else AddToPlaylistDialog().apply { arguments = bundleOf(IntentData.videoInfo to item) }.show(parentFragmentManager, null)
                }
                if (!item.isLive) opt("download", if (down) "Baixado" else if (busy) "Baixando…" else "Fazer download",
                    if (down) "Salvo neste aparelho · toque pra remover" else "", down) { TState.toggleDownload(requireActivity(), item) }
            }
            group("Compartilhar", false) {
                opt("share", "Compartilhar") {
                    val fm = parentFragmentManager; val a = requireActivity()
                    dismiss()
                    ShareHelper.shareLink(fm, a, vid, ShareObjectType.VIDEO, ShareData(title = item.title, previewImageUrl = item.thumbnail))
                }
                opt("tv", "Continuar na TV", "De onde você parou") { val a = requireActivity(); dismiss(); lifecycleScopeTv(a, vid) }
            }
            group("Não quer ver isso?", true) {
                opt("ban", "Não tenho interesse", danger = true) {
                    val a = requireActivity(); dismiss()
                    TubioHidden.hideVideo(item); TubioAccount.sendFeedback(vid, channel = false)
                    a.tToast("Vamos mostrar menos vídeos assim")
                }
                opt("userX", "Não recomendar o canal", danger = true) {
                    val a = requireActivity(); dismiss()
                    TubioHidden.hideChannel(item); TubioAccount.sendFeedback(vid, channel = true)
                    a.tToast("Não vamos recomendar ${TFmt.channel(item)}")
                }
            }
        }

        private fun lifecycleScopeTv(a: android.app.Activity, id: String) { TState.scope.launch { val ms = com.github.libretube.db.DatabaseHelper.getWatchPosition(id) ?: 0L; val end = (item.duration ?: 0) * 950; TubioCast.send(a, id, if (end in 1..ms) 0 else ms / 1000) } }

        private fun queue(next: Boolean) {
            val a = requireActivity(); dismiss()
            if (next) TQueue.addNext(item) else TQueue.addLast(item)
            TState.refresh()
            a.tToast(if (next) "Adicionado como próximo na fila" else "Adicionado como último na fila")
        }

        private fun mark(on: Boolean) {
            val a = requireActivity()
            runCatching { setFragmentResult(VIDEO_OPTIONS_SHEET_REQUEST_KEY, bundleOf(IS_VIDEO_WATCHED to on)) }
            dismiss()
            a.tToast(if (on) "Marcado como assistido" else "Marcado como não assistido")
            TState.scope.launch(Dispatchers.IO) {
                runCatching {
                    val repo = UserDataRepositoryHelper.userDataRepository
                    if (on) {
                        if (PlayerHelper.watchHistoryEnabled) repo.addToWatchHistory(item.toWatchHistoryEntry(Long.MAX_VALUE))
                        repo.updateWatchHistoryEntry(WatchHistoryEntryMetadata(videoId = vid, addedDate = -1, finished = true, positionMillis = Long.MAX_VALUE))
                    } else repo.removeFromWatchHistory(vid)
                }
                TState.reload()
            }
        }
    }

    companion object {
        const val VIDEO_OPTIONS_SHEET_REQUEST_KEY = "video_options_sheet_request_key"
        const val IS_VIDEO_WATCHED = "isVideoWatched"
        fun of(item: StreamItem) = VideoOptionsBottomSheet().apply { arguments = bundleOf(IntentData.streamItem to item) }
    }
}
