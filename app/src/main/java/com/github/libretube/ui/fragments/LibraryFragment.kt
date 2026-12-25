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
import com.github.libretube.music.vH
import com.github.libretube.music.vIt
import com.github.libretube.music.vRb
import android.view.Gravity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LUMEN TUBIO — Eu (prototype 3, section 10) */
class LibraryFragment : TScreen() {
    private val tubioSubsViewModel: SubscriptionsViewModel by activityViewModels()
    private lateinit var page: LinearLayout
    private var name: TextView? = null
    private var avatar: TAvatar? = null
    private var stats: LinearLayout? = null
    private var going: LinearLayout? = null
    private var menu: LinearLayout? = null
    private var bell: TextView? = null
    private var watched: Int? = null
    private val host get() = (activity as? com.github.libretube.ui.activities.MainActivity)?.music

    override fun build() {
        page = ctx.col {
            put(ctx.row { padDp(18, 14, 18, 0); clipChildren = false; put(View(ctx), h = 1, weight = 1f)
                put(android.widget.FrameLayout(ctx).apply { clipChildren = false; put(ctx.vRb("vbell", "Avisos") { host?.page("notices") }, 44, 44)
                    bell = put(ctx.dText("", 10.5f, 900, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.RED, dp(99).toFloat()); minWidth = dp(17); padDp(4, 0, 4, 0) }, WRAP, 17, Gravity.TOP or Gravity.END, t = 1, r = 1) }, 44, 44)
                put(ctx.vRb("gear", "Configurações") { host?.page("config") }, 44, 44, l = 9) }, MATCH)
            put(ctx.col { gravity = Gravity.CENTER_HORIZONTAL; padDp(18, 10, 18, 4); clipToPadding = false; clipChildren = false
                put(android.widget.FrameLayout(ctx).apply {
                    // the red glow around the photo
                    put(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT; gradientRadius = dp(104).toFloat(); colors = intArrayOf(T.red(0x66), T.red(0x2E), T.red(0)) } }, 208, 208, Gravity.CENTER)
                    put(View(ctx).apply { background = oval(T.BG, dp(3), T.RED) }, 142, 142, Gravity.CENTER)
                    avatar = TAvatar(ctx, 48f); put(avatar!!, 128, 128, Gravity.CENTER)
                }, 208, 160)
                name = put(ctx.tText("", 30f, 900, lines = 2, tracking = -.6f, lineHeight = 1.1f).apply { gravity = Gravity.CENTER }, MATCH, t = 6)
                contentDescription = "Sua conta"; tap { account() } }, MATCH)
            stats = put(ctx.row { gravity = Gravity.CENTER }, MATCH, t = 16)
            going = put(ctx.col(), MATCH)
            menu = put(ctx.col { background = shape(T.V1, dp(24).toFloat()); padDp(16, 4, 16, 4) }, MATCH, l = 18, t = 22, r = 18)
        }
        list?.show(listOf(TItem.Block(page)))
        drawProfile()
        draw()
        TState.changed.observe(viewLifecycleOwner) { draw() }
        com.github.libretube.music.TNotices.changed.observe(viewLifecycleOwner) { val n = com.github.libretube.music.TNotices.unread(); bell?.text = if (n > 9) "9+" else "$n"; bell?.visibility = if (n > 0) View.VISIBLE else View.GONE }
        TState.refresh()
        viewLifecycleOwner.lifecycleScope.launch {
            watched = withContext(Dispatchers.IO) { runCatching { DatabaseHolder.Database.watchHistoryDao().getSize() }.getOrNull() }
            draw()
            tTry { TLists.count(requireActivity()) }
            draw()
        }
        if (askAccount) { askAccount = false; page.post { if (list != null) account() } }
    }
    private fun account() { if (TubioAccount.isLoggedIn) showAccountOptions() else startLogin() }
    override fun onResume() { super.onResume(); viewLifecycleOwner.lifecycleScope.launch { drawGoing(com.github.libretube.music.VGo.videos().firstOrNull()) } }

    override fun onDestroyView() { name = null; avatar = null; stats = null; menu = null; going = null; bell = null; super.onDestroyView() }

    /** what stopped in the middle, one of each mode; a mode with nothing isn't there */
    private fun drawGoing(v: TContinue?) {
        val box = going ?: return; box.removeAllViews(); val c = ctx; val tiles = mutableListOf<View>()
        fun tile(icon: String, art: String?, title: String, sub: String, act: () -> Unit) { tiles += android.widget.FrameLayout(c).apply {
            setBackgroundColor(T.THUMB); round(24f); put(android.widget.ImageView(c).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; com.github.libretube.helpers.ImageHelper.loadImage(art, this) }, MATCH, MATCH)
            put(View(c).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x70000000, 0, 0)) }, MATCH, MATCH)
            put(c.dIcon(icon, 18f, stroke = 1.9f).apply { background = oval(0x8C000000.toInt()) }, 34, 34, l = 12, t = 12)
            put(c.col { put(c.dText(title, 13.5f, 800, lines = 2, lineHeight = 1.25f), MATCH); if (sub.isNotEmpty()) put(c.dText(sub, 11.5f, 600, 0xFFDCDCE2.toInt(), 1), MATCH, t = 2) }, MATCH, WRAP, Gravity.BOTTOM, 12, 0, 10, 12)
            contentDescription = "Continuar $title"; tap { act() } } }
        fun left(s: Long) = "faltam " + TFmt.mins(s.coerceAtLeast(60))
        v?.let { tile("play", it.item.thumbnail, it.item.title.orEmpty(), left((it.item.duration ?: 0) - it.positionSec)) { c.openVideo(it.item, autoStart = true) } }
        val p = com.github.libretube.music.MLib.place; val s = p.queue.getOrNull(p.index) ?: com.github.libretube.music.MLib.recent.firstOrNull()
        s?.let { x -> tile("music", com.github.libretube.music.MLib.cover(x), x.title, x.artist) { if (p.queue.isNotEmpty()) { if (!com.github.libretube.music.Mus.active || com.github.libretube.music.Now.pod) com.github.libretube.music.Mus.resumePlace() else if (!com.github.libretube.music.Mus.wanted) com.github.libretube.music.Mus.resume(); host?.openPlayer() } else host?.play(listOf(x), 0, "Continuar") } }
        com.github.libretube.music.PLib.going.firstOrNull()?.let { h -> tile("podcasts", h.ep.art ?: h.ep.showArt, h.ep.title, if (h.ep.sec > 0) left(h.ep.sec - h.ms / 1000) else h.ep.showTitle) { com.github.libretube.music.Pod.play(h.ep, "Continuar ouvindo"); host?.openPlayer() } }
        if (tiles.isEmpty()) return
        box.put(c.vH("Continuar"), MATCH)
        box.put(c.row { padDp(18, 0, 18, 0); for (i in 0..2) put(tiles.getOrNull(i) ?: View(c), h = 176, weight = 1f, l = if (i == 0) 0 else 10) }, MATCH)
    }

    private fun draw() {
        val s = stats ?: return
        val m = menu ?: return
        s.removeAllViews()
        // a number is either true or not there
        listOfNotNull(watched?.let { TFmt.count(it.toLong()) to if (it == 1) "vídeo" else "vídeos" }, TState.subscribed.size.takeIf { it > 0 }?.let { it.toString() to if (it == 1) "inscrição" else "inscrições" },
            TubioStats.text(TubioStats.all().values.sum(), true) to "assistido").forEachIndexed { i, (n, l) ->
            s.put(ctx.col { gravity = Gravity.CENTER_HORIZONTAL; put(ctx.tText(n, 24f, 900, lines = 1)); put(ctx.tText(l, 12f, 700, T.MUT, 1), t = 2) }, l = if (i == 0) 0 else 34)
        }
        m.removeAllViews(); val a = requireActivity()
        m.vIt("history", "Histórico", "O que você viu e ouviu, por modo") { host?.page("hist") }
        m.vIt("bookmark", "Assistir mais tarde") { TLists.later(a) }
        m.vIt("navDown", "Downloads") { DownloadsFragment.filter = "Tudo"; if (host?.music == true) host?.go(R.id.downloadsFragment) else goTab(R.id.downloadsFragment) }
        val n = TLists.countLists ?: 0; m.vIt("playlists", "Suas playlists", if (n > 0) "$n " + (if (n == 1) "lista" else "listas") else "") { TLists.playlists(a) }
        m.vIt("like", "Vídeos curtidos", TLists.countLiked.orEmpty()) { TLists.liked(a) }
        m.vIt("clock", "Seu tempo de tela", TLists.today() + " hoje") { TLists.screenTime(a) }
        m.vIt("alarm", "Despertador", com.github.libretube.music.VAlarm.soon()?.takeIf { it.on }?.let { "Toca às ${it.clock}" } ?: "Acorda com a sua música ou podcast") { host?.page("alarm") }
        m.vIt("newForYou", "Extras", "Equalizador, timer, widgets e mais") { host?.page("extras") }
        m.vIt("gear", "Configurações") { host?.page("config") }
    }

    private fun drawProfile() {
        val acc = TubioAccount
        val nm = if (TDemo.on) "Alexsandro" else acc.name
        val on = TDemo.on || acc.isLoggedIn && nm.isNotEmpty()
        if (on) name?.text = nm else name?.setText(R.string.tubio_sign_in)
        val pic = if (TDemo.on) "file:///android_asset/demo/t9.jpg" else acc.avatar
        avatar?.set(if (on) pic else null, if (on) nm else "V"); list?.light(if (on) pic else null)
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
            .setItems(arrayOf(getString(R.string.tubio_sync_subs), if (com.github.libretube.music.MLib.history) "Parar de gravar músicas no histórico da conta" else "Gravar músicas no histórico da conta", getString(R.string.tubio_logout))) { _, which ->
                if (which == 0) {
                    syncAccount(showResult = true)
                } else if (which == 1) {
                    val m = com.github.libretube.music.MLib; m.history = !m.history
                    requireContext().tToast(if (m.history) "O que você ouvir entra no histórico da conta" else "As músicas não entram mais no histórico da conta")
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
                    appCtx.tToast(appCtx.str(appCtx.getString(R.string.tubio_login_fail)))
                }
            } finally {
                drawProfile()
            }
        }
    }

    companion object { /** "Conta conectada" in Configurações opens the account here */ var askAccount = false }
}
