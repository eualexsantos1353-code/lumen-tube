package com.github.libretube.ui.fragments

import android.util.Log
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.db.DatabaseHolder
import com.github.libretube.extensions.TAG
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioStats
import com.github.libretube.ui.models.SubscriptionsViewModel
import com.github.libretube.music.vBadge
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LUMEN TUBIO — Eu (prototype 3, section 10) */
class LibraryFragment : TScreen() {
    private val tubioSubsViewModel: SubscriptionsViewModel by activityViewModels()
    private lateinit var page: LinearLayout
    private var name: TextView? = null
    private var handle: TextView? = null
    private var avatar: TAvatar? = null
    private var stats: LinearLayout? = null
    private var menu: LinearLayout? = null
    private var watched: Int? = null
    private var downs: List<String>? = null

    override fun build() {
        page = ctx.col {
            put(ctx.row { padDp(20, 18, 20, 0); put(View(ctx), 1, 1, weight = 1f); put(tvButton(), 48, 48) }, MATCH)
            put(ctx.row {
                padDp(20, 14, 20, 8); clipToPadding = false; clipChildren = false
                put(android.widget.FrameLayout(ctx).apply {
                    background = oval(0, dp(3), T.RED)
                    avatar = TAvatar(ctx, 36f)
                    put(avatar!!, 88, 88, android.view.Gravity.CENTER)
                }, 94, 94, l = -3, r = 14)
                put(ctx.col {
                    name = put(ctx.tText("", 29f, 900, lines = 2, tracking = -0.4f, lineHeight = 1.05f), MATCH)
                    handle = put(ctx.tText("", 14f, 500, T.MUT, 2), MATCH, t = 5)
                }, weight = 1f)
                put(ctx.tIcon("chev", 24f, T.MUT2), 24, 24, l = 8)
                tap { if (TubioAccount.isLoggedIn) showAccountOptions() else startLogin() }
            }, MATCH)
            stats = put(ctx.row {
                background = shape(T.PANEL, dp(24).toFloat(), dp(1), T.LINE); padDp(6, 20, 6, 20)
            }, MATCH, l = 20, t = 24, r = 20)
            put(ctx.row { gravity = android.view.Gravity.CENTER; put(ctx.vBadge(com.github.libretube.music.FROM_PHONE)); put(ctx.tText("vídeos vistos e tempo de vídeo, música e podcast", 12f, 600, T.MUT2, 2), l = 8) }, MATCH, l = 24, t = 10, r = 24)
            menu = put(card(), MATCH, l = 20, t = 18, r = 20)
            put(card().apply { item(this, "sliders", "Ajustes") { TSettingsSheet(requireActivity()).show() } }, MATCH, l = 20, t = 18, r = 20)
        }
        list?.show(listOf(TItem.Block(page)))
        drawProfile()
        draw()
        TState.changed.observe(viewLifecycleOwner) { draw() }
        TState.refresh()
        viewLifecycleOwner.lifecycleScope.launch {
            watched = withContext(Dispatchers.IO) { runCatching { DatabaseHolder.Database.watchHistoryDao().getSize() }.getOrNull() }
            downs = withContext(Dispatchers.IO) { runCatching { DatabaseHolder.Database.downloadDao().getAll().map { it.download.videoId } }.getOrNull() }
            draw()
            tTry { TLists.count(requireActivity()) }
            draw()
        }
    }

    override fun onDestroyView() { name = null; handle = null; avatar = null; stats = null; menu = null; super.onDestroyView() }

    private fun card() = ctx.col { background = shape(T.PANEL, dp(24).toFloat(), dp(1), T.LINE); padDp(0, 6, 0, 6) }

    private fun item(box: LinearLayout, icon: String, label: String, value: String = "", act: () -> Unit) {
        box.put(ctx.row {
            padDp(18, 0, 18, 0); minimumHeight = dp(56)
            put(ctx.tIcon(icon, 23f), 23, 23, r = 16)
            put(ctx.tText(label, 16f, 600, lines = 1), weight = 1f)
            if (value.isNotEmpty()) put(ctx.tText(value, 13f, 600, T.MUT, 1), l = 10)
            put(ctx.tIcon("chev", 20f, T.MUT2), 20, 20, l = 16)
            tap { act() }
        }, MATCH, 56)
    }

    private fun draw() {
        val s = stats ?: return
        val m = menu ?: return
        s.removeAllViews()
        // a number is either true or not there
        listOfNotNull(watched?.let { it.toString() to if (it == 1) "Vídeo" else "Vídeos" }, TState.subscribed.size.takeIf { it > 0 }?.let { it.toString() to "Inscrições" },
            TubioStats.text(TubioStats.all().values.sum(), true) to "Assistido").forEachIndexed { i, (n, l) ->
            if (i > 0) s.put(View(ctx).apply { setBackgroundColor(T.LINE) }, 1, 46)
            s.put(TLists.statCell(ctx, n, l), weight = 1f)
        }
        m.removeAllViews()
        fun n(k: Int, what: String) = if (k > 0) "$k $what" else ""
        item(m, "history", "Histórico") { TLists.history(requireActivity()) }
        item(m, "download", "Downloads", downs?.let { d -> (d + com.github.libretube.music.MLib.downloads.keys + com.github.libretube.music.PLib.downloads.keys).distinct().size }.let { n(it ?: 0, if (it == 1) "item" else "itens") }) { DownloadsFragment.filter = "Tudo"; goTab(R.id.downloadsFragment) }
        item(m, "playlists", "Suas playlists", n(TLists.countLists ?: 0, if (TLists.countLists == 1) "lista" else "listas")) { TLists.playlists(requireActivity()) }
        item(m, "like", "Vídeos curtidos", TLists.countLiked.orEmpty()) { TLists.liked(requireActivity()) }
        item(m, "car", "Modo carro") { (activity as? com.github.libretube.ui.activities.MainActivity)?.music?.car() }
        item(m, "clock", "Seu tempo de tela", TLists.today() + " hoje") { TLists.screenTime(requireActivity()) }
    }

    private fun drawProfile() {
        val acc = TubioAccount
        val nm = if (TDemo.on) "Alexsandro" else acc.name
        if (TDemo.on || acc.isLoggedIn && nm.isNotEmpty()) {
            name?.text = nm
            handle?.text = if (TDemo.on) "@alexsandro" else acc.handle.ifEmpty { getString(R.string.tubio_signed_in_sub) }
            avatar?.set(acc.avatar, nm)
        } else {
            name?.setText(R.string.tubio_sign_in)
            handle?.setText(R.string.tubio_sign_in_hint)
            avatar?.set(null, "L")
        }
    }

    private fun android.content.Context.str(v: Any): String = if (v is Int) getString(v) else v.toString()

    private fun startLogin() {
        val ctx = requireContext()
        val view = com.github.libretube.databinding.TubioLoginDialogBinding.inflate(layoutInflater)
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.tubio_login_title)
            .setView(view.root)
            .setNegativeButton(R.string.cancel, null)
            .show()
        val job = lifecycleScope.launch {
            try {
                val code = com.github.libretube.helpers.TubioAccount.requestCode()
                view.loginStep.setText(R.string.tubio_login_step)
                view.loginCode.text = code.userCode
                val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)
                clip?.setPrimaryClip(android.content.ClipData.newPlainText("code", code.userCode))
                view.loginOpen.isEnabled = true
                view.loginOpen.setOnClickListener {
                    runCatching {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(code.url)))
                    }
                }
                val ok = com.github.libretube.helpers.TubioAccount.waitForLogin(code)
                dialog.dismiss()
                if (!ok) {
                    ctx.tToast(ctx.str(R.string.tubio_login_expired))
                    return@launch
                }
                syncAccount(showResult = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG(), "login failed: ${e.javaClass.simpleName}")
                dialog.dismiss()
                ctx.tToast(ctx.str(R.string.tubio_login_fail))
            }
        }
        dialog.setOnDismissListener { if (job.isActive) job.cancel() }
    }

    private fun showAccountOptions() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle(com.github.libretube.helpers.TubioAccount.name)
            .setItems(arrayOf(getString(R.string.tubio_sync_subs), getString(R.string.tubio_logout))) { _, which ->
                if (which == 0) {
                    syncAccount(showResult = true)
                } else {
                    com.github.libretube.helpers.TubioAccount.logout()
                    drawProfile()
                }
            }
            .show()
    }

    /** Reads name/photo and adds the account's channels to the app's subscriptions (keeps the ones already there) */
    private fun syncAccount(showResult: Boolean) {
        val appCtx = context?.applicationContext ?: return
        val subsModel = tubioSubsViewModel // taken now: this goes on after the screen is left
        handle?.setText(R.string.tubio_syncing)
        if (showResult) appCtx.tToast(appCtx.str(R.string.tubio_syncing))
        com.github.libretube.helpers.TubioAccount.scope.launch {
            val acc = com.github.libretube.helpers.TubioAccount
            try {
                runCatching { acc.refreshProfile() }
                drawProfile()
                val channels = acc.subscribedChannels()
                val added = acc.saveChannels(channels)
                if (showResult) {
                    val msg = when {
                        channels.isEmpty() -> appCtx.getString(R.string.tubio_subs_none)
                        added == 0 -> appCtx.getString(R.string.tubio_subs_uptodate, channels.size)
                        else -> appCtx.getString(R.string.tubio_subs_imported, added)
                    }
                    appCtx.tToast(appCtx.str(msg))
                }
                // "Assistir mais tarde" + account playlists into the app's playlists
                runCatching { acc.syncPlaylists(appCtx) }
                if (channels.isNotEmpty()) {
                    subsModel.fetchSubscriptions(appCtx)
                    // normal refresh only: forcing every channel at once made YouTube suspicious of the connection
                    subsModel.fetchFeed(appCtx, com.github.libretube.repo.FeedRefresh.Automatically)
                }
                withContext(Dispatchers.Main) { TState.refresh(); draw() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG(), "sync failed: ${e.javaClass.simpleName}")
                if (showResult) {
                    appCtx.tToast(appCtx.str(appCtx.getString(R.string.tubio_login_fail) + " (" + e.javaClass.simpleName + ": " + (e.message ?: "").take(60) + ")"))
                }
            } finally {
                drawProfile()
            }
        }
    }
}
