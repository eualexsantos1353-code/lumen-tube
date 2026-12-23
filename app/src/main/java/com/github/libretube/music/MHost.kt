package com.github.libretube.music

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.navigation.NavController
import androidx.navigation.NavGraph
import androidx.navigation.navOptions
import com.github.libretube.R
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** LUMEN: joins Música to the main screen: modes of the pill, mini player, full player and navigation */
class MHost(private val a: MainActivity, private val nav: NavController, private val bar: TNavBar) {
    private val content = a.findViewById<ViewGroup>(android.R.id.content)
    private val full: MPlayerView = MPlayerView(a) { closed() }
    private val back: OnBackPressedCallback = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() { if (!full.back()) isEnabled = false } }
    private fun closed() { back.isEnabled = false; mini() }

    // mini player: cover, name, play/pause, next, thin red line
    private val art = MCover(a, 11f); private val title = a.tText("", 15f, 700, lines = 1); private val sub = a.tText("", 13f, 500, T.MUT, 1)
    private val play = a.tIcon("play", 25f).apply { contentDescription = "Tocar ou pausar"; tap { Mus.toggle() } }
    private val line = TMiniProgress(a)
    private val mini = a.col {
        background = shape(0xF518181C.toInt(), dp(20).toFloat(), dp(1), 0x24FFFFFF); clipToOutline = true; elevation = dp(16).toFloat(); isClickable = true; visibility = View.GONE
        put(a.row {
            padDp(12, 9, 6, 9)
            put(a.row { put(art, 48, 48, r = 12); put(a.col { put(title, MATCH); put(sub, MATCH, t = 2) }, weight = 1f); contentDescription = "Abrir o player"; tap { openPlayer() } }, weight = 1f)
            put(play, 48, 48, l = 4); put(a.tIcon("next", 25f).apply { contentDescription = "Próxima música"; tap { Mus.next() } }, 48, 48)
        }, MATCH)
        put(line, MATCH, 3)
    }
    private val notice = a.row { background = shape(0xEB18181C.toInt(), dp(99).toFloat(), dp(1), 0x26FFFFFF); padDp(18, 11, 18, 11); elevation = dp(30).toFloat(); alpha = 0f; visibility = View.GONE }

    var music: Boolean = PreferenceHelper.getBoolean(MODE, false); private set
    private val homeOf get() = if (music) R.id.musicHomeFragment else R.id.homeFragment

    init {
        content.addView(mini, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { width = minOf(a.dp(392), a.resources.displayMetrics.widthPixels - a.dp(20)) })
        content.addView(notice, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        content.addView(full, FrameLayout.LayoutParams(MATCH, MATCH))
        a.onBackPressedDispatcher.addCallback(a, back)
        Mus.changed.observe(a) { mini() }
        Mus.onStart = { a.runOnPlayerFragment { closeForMusic(); true } }
        Mus.openEnd = { if (full.opened) full.openQueue(atEnd = true) }
        nav.addOnDestinationChangedListener { _, _, _ -> content.post { mini() } }
        a.supportFragmentManager.registerFragmentLifecycleCallbacks(object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment, v: View, s: android.os.Bundle?) { mini() }
            override fun onFragmentDestroyed(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) { content.post { mini() } }
        }, false)
        bar.onMode = { dir -> switchMode(dir) }
        bar.setMode(music, 0)
        TState.scope.launch { while (!a.isDestroyed) { if (mini.visibility == View.VISIBLE) line.fraction = if (Mus.duration > 0) Mus.position.toFloat() / Mus.duration else 0f; delay(500) } }
        content.postDelayed({ if (!a.isDestroyed) { MLib.resume(a); hint() } }, 2500)
    }

    fun start() { if (music) nav.navigate(R.id.musicHomeFragment) }

    // ---------------- mini ----------------
    private fun mini() {
        val s = Mus.song
        val video = a.supportFragmentManager.findFragmentById(R.id.container) != null
        val on = s != null && Mus.active && !video && !full.opened
        mini.visibility = if (on) View.VISIBLE else View.GONE
        if (!on || s == null) return
        val page = noBar(nav.currentDestination?.id)
        (mini.layoutParams as FrameLayout.LayoutParams).let { val b = content.navInset() + a.dp(if (page) 104 else 92); if (it.bottomMargin != b) { it.bottomMargin = b; mini.requestLayout() } }
        if (art.tag != s.id) { art.tag = s.id; art.set(MLib.cover(s)) }
        title.text = s.title; sub.text = s.artist + if (Mus.loading) " · abrindo" else if (!Mus.wanted) " · pausado" else ""
        play.setTIcon(if (Mus.wanted) "pause" else "play", 25f)
    }

    // ---------------- opening things ----------------
    fun openPlayer() { if (Mus.song == null) return; back.remove(); a.onBackPressedDispatcher.addCallback(a, back); back.isEnabled = true; full.open(); mini() }
    fun play(l: List<Song>, at: Int, from: String, ordered: Boolean = false, shuffled: Boolean = false) {
        if (!shuffled && Mus.song?.id == l.getOrNull(at)?.id && Mus.active) { if (!Mus.wanted) Mus.resume(); openPlayer(); return }
        Mus.play(l, at, from, ordered, shuffled = shuffled); openPlayer()
    }
    fun open(c: MCard) { if (full.opened) full.close(); nav.navigate(R.id.musicPageFragment, MusicPageFragment.args(c)) }
    fun go(id: Int) { nav.navigate(id) }

    /** a tab of Música, with its own remembered place */
    fun tab(id: Int, focus: Boolean = false) {
        focusSearch = focus
        if (nav.currentDestination?.id == id) return
        nav.navigate(id, null, navOptions { popUpTo(R.id.homeFragment) { saveState = true }; launchSingleTop = true; restoreState = true })
    }

    // ---------------- modes ----------------
    @SuppressLint("RestrictedApi")
    private fun here(): Int = nav.currentBackStack.value.filter { it.destination !is NavGraph }.getOrNull(1)?.destination?.id ?: R.id.homeFragment

    fun switchMode(dir: Int = 1) {
        // the video goes to the corner, as when another tab is opened
        a.runOnPlayerFragment { minimize(); true }
        PreferenceHelper.putInt(LAST + music, here())
        music = !music; PreferenceHelper.putBoolean(MODE, music); PreferenceHelper.putBoolean(HINT, true); hideHint()
        bar.setMode(music, dir)
        val id = PreferenceHelper.getInt(LAST + music, homeOf).takeIf { it in kept } ?: homeOf
        // each side goes back to where it was, not to its first screen
        val ok = runCatching { if (id == R.id.homeFragment) nav.popBackStack(R.id.homeFragment, false, true) else nav.navigate(id, null, navOptions { popUpTo(R.id.homeFragment) { saveState = true }; launchSingleTop = true; restoreState = true }) }.isSuccess
        if (!ok) tab(homeOf)
        val host = a.findViewById<View>(R.id.fragment)
        if (!T.reduceMotion(a)) { host.translationX = -dir * a.dp(56).toFloat(); host.alpha = .3f; host.animate().translationX(0f).alpha(1f).setDuration(380).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start() }
        T.vibrate(bar, 12); say()
    }
    private fun say() {
        notice.removeAllViews()
        notice.put(a.tIcon(if (music) "music" else "clip", 20f, 0xFFFF5A52.toInt()), 20, 20, r = 9); notice.put(a.tText(if (music) "Modo Música" else "Modo Vídeo", 14.5f, 800))
        (notice.layoutParams as FrameLayout.LayoutParams).bottomMargin = content.navInset() + a.dp(if (mini.visibility == View.VISIBLE) 176 else 100)
        notice.visibility = View.VISIBLE; notice.bringToFront(); notice.requestLayout()
        notice.animate().cancel(); notice.alpha = 0f
        notice.animate().alpha(1f).setDuration(220).withEndAction { notice.animate().alpha(0f).setStartDelay(1300).setDuration(250).withEndAction { notice.visibility = View.GONE; notice.animate().startDelay = 0 }.start() }.start()
    }

    // ---------------- first time ----------------
    private var hintView: View? = null
    private fun hint() {
        if (PreferenceHelper.getBoolean(HINT, false) || hintView != null || Mus.active || TDemo.on && !HINT_DEMO) return
        if (a.supportFragmentManager.findFragmentById(R.id.container) != null) return
        val v = a.row {
            background = shape(0xF5141418.toInt(), dp(20).toFloat(), dp(1), 0x24FFFFFF); padDp(16, 10, 8, 10); elevation = dp(18).toFloat()
            put(FrameLayout(a).apply { background = oval(0x24FF1F1F); put(a.tIcon("swipe", 22f, 0xFFFF5A52.toInt()), MATCH, MATCH) }, 42, 42, r = 12)
            put(a.col { put(a.tText("Deslize sobre a barra pra trocar de modo", 14.5f, 800, lineHeight = 1.3f), MATCH); put(a.tText("Vídeo e Música · na pílula de baixo", 13f, 500, T.MUT), MATCH, t = 2) }, weight = 1f)
            put(a.tIcon("close", 19f, T.MUT).apply { contentDescription = "Dispensar a dica"; tap { PreferenceHelper.putBoolean(HINT, true); hideHint() } }, 44, 44)
        }
        hintView = v
        content.addView(v, FrameLayout.LayoutParams(minOf(a.dp(336), a.resources.displayMetrics.widthPixels - a.dp(20)), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = content.navInset() + a.dp(94) })
    }
    private fun hideHint() { hintView?.let { content.removeView(it) }; hintView = null }

    companion object {
        private const val MODE = "tubio_mode_music"; private const val LAST = "tubio_last_"; private const val HINT = "tubio_bar_hint"
        var HINT_DEMO = false
        var focusSearch = false
        private val kept = setOf(R.id.homeFragment, R.id.subscriptionsFragment, R.id.downloadsFragment, R.id.trendsFragment, R.id.libraryFragment, R.id.musicHomeFragment, R.id.musicSearchFragment, R.id.musicLibraryFragment, R.id.musicPageFragment, R.id.channelFragment, R.id.playlistFragment)
        /** pages with their own two buttons at the bottom */
        fun noBar(id: Int?) = id == R.id.musicPageFragment || id == R.id.channelFragment
        fun of(c: Context): MHost? = (c.act as? MainActivity)?.music
    }
}
