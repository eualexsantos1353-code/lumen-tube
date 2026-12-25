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

/** VIBE: joins Música and Podcast to the main screen: the three modes of the pill, mini player, full players and navigation */
class MHost(private val a: MainActivity, private val nav: NavController, private val bar: TNavBar) {
    private val content = a.findViewById<ViewGroup>(android.R.id.content)
    private val full: MPlayerView = MPlayerView(a) { closed() }
    private val pod: PPlayerView = PPlayerView(a) { closed() }
    private val drive: VCar = VCar(a) { closed() }
    private val back: OnBackPressedCallback = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() { if (!drive.back() && !full.back() && !pod.back()) isEnabled = false } }
    private fun closed() { VGuard.note("player fechou"); back.isEnabled = drive.opened || full.opened || pod.opened; mini() }
    /** Modo carro: over everything, the video stops */
    fun car() { shut(); a.runOnPlayerFragment { closeForMusic(); true }; back.remove(); a.onBackPressedDispatcher.addCallback(a, back); drive.open(); back.isEnabled = true; mini() }
    /** "Modo sem internet" was turned on: a video that comes from the internet goes away */
    fun closeOnline() { a.runOnPlayerFragment { if (!isOffline) closeForMusic(); true } }
    fun link(text: String) { TState.scope.launch { if (!a.isDestroyed) VLink.open(a, this@MHost, text) } }

    // mini player: one pill for the last thing that played, music or episode
    private val art = MCover(a, 22f); private val title = a.tText("", 13.5f, 800, lines = 1); private val sub = a.tText("", 11.5f, 600, T.MUT, 1)
    private val play = a.tIcon("play", 21f, T.ACC).apply { background = oval(T.red(0x29), dp(2), T.red(0x73)); contentDescription = "Tocar ou pausar"; tap { Now.toggle() } }
    private val next = a.tIcon("vnext", 23f, T.ACC).apply { contentDescription = "Próxima"; tap { Now.next() } }
    private val line = View(a).apply { setBackgroundColor(T.RED); pivotX = 0f; scaleX = 0f }
    private val mini = FrameLayout(a).apply {
        background = shape(T.PANEL, dp(99).toFloat(), dp(1), T.LINE); clipToOutline = true; elevation = dp(14).toFloat(); isClickable = true; visibility = View.GONE
        put(a.row { padDp(7, 6, 7, 6); put(a.row { put(art, 44, 44, r = 11); put(a.col { put(title, MATCH); put(sub, MATCH, t = 1) }, weight = 1f); contentDescription = "Abrir o player"; tap { openPlayer() } }, weight = 1f); put(play, 42, 42, l = 6); put(next, 42, 42, l = 2) }, MATCH, WRAP)
        put(line, MATCH, 3, Gravity.BOTTOM)
    }
    private val notice = a.row { background = shape(0xF018181C.toInt(), dp(99).toFloat(), dp(1), 0x26FFFFFF); padDp(18, 11, 18, 11); elevation = dp(30).toFloat(); alpha = 0f; visibility = View.GONE }

    /** 0 Vídeo, 1 Música, 2 Podcast */
    var mode: Int = PreferenceHelper.getInt(MODE, if (PreferenceHelper.getBoolean("tubio_mode_music", false)) 1 else 0).coerceIn(0, 2); private set
    val music get() = mode != 0
    private fun homeOf(m: Int) = when (m) { 1 -> R.id.musicHomeFragment; 2 -> R.id.podHomeFragment; else -> R.id.homeFragment }

    init {
        content.addView(mini, FrameLayout.LayoutParams(minOf(a.dp(420), a.resources.displayMetrics.widthPixels - a.dp(24)), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        content.addView(notice, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        content.addView(full, FrameLayout.LayoutParams(MATCH, MATCH)); content.addView(pod, FrameLayout.LayoutParams(MATCH, MATCH)); content.addView(drive, FrameLayout.LayoutParams(MATCH, MATCH))
        // the picture of each followed channel is known from the start, on any screen
        TState.scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.github.libretube.db.DatabaseHolder.Database.localSubscriptionDao().getAll().forEach { TAvatars.learn(it.channelId, it.avatar, it.name) } } } }
        a.onBackPressedDispatcher.addCallback(a, back)
        // Avisos counts the videos in every mode, also before Início do Vídeo is opened
        androidx.lifecycle.ViewModelProvider(a)[com.github.libretube.ui.models.SubscriptionsViewModel::class.java].videoFeed.observe(a) { TNotices.feed = it.orEmpty() }
        Now.changed.observe(a) { mini() }
        Mus.onStart = { VGuard.note("música começou"); if (!a.isDestroyed) a.runOnPlayerFragment { closeForMusic(); true } }
        Mus.openEnd = { if (full.opened) full.openQueue(atEnd = true) }
        nav.addOnDestinationChangedListener { _, d, _ -> agree(d.id); content.post { mini() } }
        a.supportFragmentManager.registerFragmentLifecycleCallbacks(object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment, v: View, s: android.os.Bundle?) { mini() }
            override fun onFragmentDestroyed(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) { content.post { mini() } }
        }, false)
        bar.onMode = { dir -> switchMode(dir) }
        bar.setMode(mode, 0)
        TState.scope.launch { while (!a.isDestroyed) { if (mini.visibility == View.VISIBLE) line.scaleX = Now.fraction.coerceIn(0f, 1f); if (started) guard.look(); delay(500) } }
        PodDl.wake(a); VAlarm.arm(a); VWidget.refresh()
        content.postDelayed({ if (!a.isDestroyed) { MLib.resume(a); hint() } }, 2500)
        content.postDelayed({ if (!a.isDestroyed && a.hasWindowFocus()) VNotice.opened(a) }, 6000)
        // each time the app comes to the front (at most once an hour), not only when it is born: it can stay open for days
        a.lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_START) content.postDelayed({ if (!a.isDestroyed) TState.scope.launch { VUp.look(false) } }, 3500) })
    }

    /** the screen was built again (theme, language): the place where the user was comes back by itself */
    fun start(again: Boolean) { if (music && !again) nav.navigate(homeOf(mode)); a.findViewById<View>(R.id.fragment).foreground = veil; started = true; nav.currentDestination?.id?.let { agree(it) } }
    private var started = false
    val guard = VGuard(a, nav)
    /** the bar always shows the mode of the tab on the screen, whatever way led to it */
    private fun agree(id: Int) {
        if (!started) return
        val m = when (id) { R.id.homeFragment, R.id.subscriptionsFragment, R.id.trendsFragment -> 0; R.id.musicHomeFragment, R.id.musicExploreFragment, R.id.musicSearchFragment, R.id.musicLibraryFragment -> 1
            R.id.podHomeFragment, R.id.podExploreFragment, R.id.podSearchFragment, R.id.podLibraryFragment -> 2; else -> return }
        if (m != mode) { mode = m; PreferenceHelper.putInt(MODE, m); bar.setMode(m, 0) }
        bar.select(id)
    }

    /** what scrolls disappears before reaching the bar and the mini player, so that nothing is ever read behind them */
    private val veil by lazy { Veil(a.findViewById(R.id.fragment), { if (noBar(nav.currentBackStackEntry)) 0 else if (up.value == true) 146 else 78 }) }

    // ---------------- mini ----------------
    private fun mini() {
        val video = a.supportFragmentManager.findFragmentById(R.id.container) != null
        val on = Now.active && !video && !full.opened && !pod.opened && !drive.opened && !a.isInPictureInPictureMode
        mini.visibility = if (on) View.VISIBLE else View.GONE
        if (up.value != (on || video)) up.value = on || video
        veil.invalidateSelf()
        if (!on) return
        (mini.layoutParams as FrameLayout.LayoutParams).let { val b = content.navInset() + a.dp(if (noBar(nav.currentBackStackEntry)) 104 else 88); if (it.bottomMargin != b) { it.bottomMargin = b; mini.requestLayout() } }
        val u = Now.art; if (art.tag != "$u${Now.title}") { art.tag = "$u${Now.title}"; art.set(u) }
        title.text = Now.title; sub.text = Now.sub + if (if (Now.pod) Pod.loading else Mus.loading) " · abrindo" else if (!Now.wanted) " · pausado" else ""
        play.setTIcon(if (Now.wanted) "pause" else "play", 21f, T.ACC); next.contentDescription = if (Now.pod) "Próximo episódio da fila" else "Próxima música"
    }

    // ---------------- opening things ----------------
    fun openPlayer() { if (!Now.active) return; VGuard.note("player abriu"); back.remove(); a.onBackPressedDispatcher.addCallback(a, back); back.isEnabled = true; if (Now.pod) pod.open() else full.open(); mini() }
    fun shutPlayers() = shut()
    private fun shut() { full.close(); pod.close() }
    fun play(l: List<Song>, at: Int, from: String, ordered: Boolean = false, shuffled: Boolean = false, clip: Boolean = false) {
        if (!shuffled && Mus.song?.id == l.getOrNull(at)?.id && Mus.active && !Now.pod) { if (!Mus.wanted) Mus.resume(); openPlayer(); return }
        Mus.play(l, at, from, ordered, shuffled = shuffled); openPlayer(); if (clip) Mus.wantClip()
    }
    fun open(c: MCard) { shut(); nav.navigate(R.id.musicPageFragment, MusicPageFragment.args(c)) }
    fun openShow(s: Show) { shut(); nav.navigate(R.id.podShowFragment, PodShowFragment.args(s)) }
    /** Sua conta, Configurações, Equalizador, Retrospectiva… */
    fun page(kind: String) { shut(); if (nav.currentDestination?.id == R.id.vibePageFragment && nav.currentBackStackEntry?.arguments?.getString("kind") == kind) return; nav.navigate(R.id.vibePageFragment, VibePageFragment.args(kind)) }
    fun all(k: String) { if (k == "top") open(MCard("top", "top", "Top músicas", "As mais tocadas agora no YouTube Music")) else page("all:$k") }
    fun go(id: Int) { shut(); nav.navigate(id) }
    fun pop() { if (!nav.popBackStack()) home() }
    fun home() = tab(homeOf(mode))

    /** a tab of the mode, with its own remembered place */
    fun tab(id: Int, focus: Boolean = false) {
        VGuard.note("aba")
        focusSearch = focus; shut()
        if (nav.currentDestination?.id == id) return
        // from a page opened over the tab, going back to it is enough
        if (nav.popBackStack(id, false)) return
        // Eu belongs to the three modes: going back returns to where it was opened
        if (id == R.id.libraryFragment && music) { nav.navigate(id); return }
        go(id, null)
    }
    /**
     * The tabs always stand right over Início do Vídeo, and no stack is ever saved and given back: the saved one of a mode
     * used to come back inside another mode, with the bar of one and the screen of the other.
     */
    private fun go(id: Int, args: android.os.Bundle?) {
        if (id != R.id.homeFragment) nav.navigate(id, args, navOptions { popUpTo(R.id.homeFragment); launchSingleTop = true })
        else if (!nav.popBackStack(id, false)) nav.navigate(id)
    }

    /** leaving the app during a clip: it goes on in a small window, if the user turned that on */
    fun leaving() {
        if (!full.floats || !com.github.libretube.compat.PictureInPictureCompat.isPictureInPictureAvailable(a)) return
        val s = Mus.image.size; val r = if (s.width > 0) android.util.Rational(s.width, s.height) else android.util.Rational(16, 9)
        runCatching { a.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(if (r.toFloat() in .42f..2.39f) r else android.util.Rational(16, 9)).build()) }
    }
    fun pip(on: Boolean) { if (full.opened) { full.pip(on); mini.visibility = View.GONE; if (!on) mini() } }

    /** what a widget or the alarm asked to open */
    fun goTo(k: String) {
        when (k) {
            "player" -> if (Now.active) openPlayer() else if (MLib.place.queue.isNotEmpty()) { if (mode != 1) toMode(1, 1) } else home()
            "search" -> { shut(); a.runOnPlayerFragment { minimize(); true }
                when (mode) { 0 -> { com.github.libretube.ui.fragments.TrendsFragment.focusSearch = true; tab(R.id.trendsFragment) }; 1 -> tab(R.id.musicSearchFragment, true); else -> tab(R.id.podSearchFragment, true) } }
            "down" -> { com.github.libretube.ui.fragments.DownloadsFragment.filter = "Tudo"; go(R.id.downloadsFragment) }
            "lists" -> page("all:lists"); "alarm" -> page("alarm"); "widgets" -> page("widget"); "timer" -> VSleep.sheet(a) {}
            "home" -> home()
            else -> if (k.startsWith("list:")) k.drop(5).toIntOrNull()?.let { VWidget.chosen(it) }?.let { c -> if (mode != 1) toMode(1, 1); open(c) }
        }
    }

    fun askNotices() { if (!VNotice.allowed(a)) VNotice.explain(a) }

    /** a notification of something new was touched */
    fun openNews(id: String) { val n = PLib.news.firstOrNull { it.id == id } ?: return; if (n.card != null) { if (mode != 1) toMode(1, 1); open(n.card) } else n.ep?.let { e -> if (mode != 2) toMode(2, 1); openShow(PLib.follow(e.showId) ?: Show(e.showId, e.showTitle, "", e.showArt ?: e.art)) } }

    // ---------------- modes ----------------
    @SuppressLint("RestrictedApi")
    private fun here(): Int = nav.currentBackStack.value.filter { it.destination !is NavGraph }.getOrNull(1)?.destination?.id ?: R.id.homeFragment

    fun switchMode(dir: Int = 1) = toMode((mode + dir + 3) % 3, dir)
    fun toMode(m: Int, dir: Int = 1) {
        if (m == mode) return
        VGuard.note("modo ${names[m]}")
        // the video goes to the corner, as when another tab is opened
        a.runOnPlayerFragment { minimize(); true }
        PreferenceHelper.putInt(LAST + mode, here())
        mode = m; PreferenceHelper.putInt(MODE, m); PreferenceHelper.putBoolean(HINT, true); hideHint()
        bar.setMode(m, dir)
        val id = PreferenceHelper.getInt(LAST + m, homeOf(m)).takeIf { it in kept[m] } ?: homeOf(m)
        // each side goes back to where it was, not to its first screen
        val ok = runCatching { go(id, null) }.isSuccess
        if (!ok) runCatching { nav.navigate(homeOf(m)) }
        val host = a.findViewById<View>(R.id.fragment)
        if (!T.reduceMotion(a)) { host.translationX = -dir * a.dp(56).toFloat(); host.alpha = .3f; host.animate().translationX(0f).alpha(1f).setDuration(380).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start() }
        T.vibrate(bar, 12); say()
    }
    private fun say() {
        notice.removeAllViews()
        notice.put(a.dIcon(listOf("clip", "music", "podcasts")[mode], 20f, 0xFFFF6B61.toInt()), 20, 20, r = 9); notice.put(a.dText("Modo " + names[mode], 14.5f, 800))
        (notice.layoutParams as FrameLayout.LayoutParams).bottomMargin = content.navInset() + a.dp(if (mini.visibility == View.VISIBLE) 158 else 96)
        notice.visibility = View.VISIBLE; notice.bringToFront(); notice.requestLayout()
        notice.animate().cancel(); notice.alpha = 0f
        notice.animate().alpha(1f).setDuration(220).withEndAction { notice.animate().alpha(0f).setStartDelay(1300).setDuration(250).withEndAction { notice.visibility = View.GONE; notice.animate().startDelay = 0 }.start() }.start()
    }

    // ---------------- first time ----------------
    private var hintView: View? = null
    private fun hint() {
        if (PreferenceHelper.getBoolean(HINT, false) || hintView != null || Now.active || TDemo.on && !HINT_DEMO) return
        if (a.supportFragmentManager.findFragmentById(R.id.container) != null) return
        val v = a.row {
            background = shape(T.PANEL, dp(20).toFloat(), dp(1), T.LINE); padDp(16, 10, 8, 10); elevation = dp(18).toFloat()
            put(FrameLayout(a).apply { background = oval(T.red(0x29)); put(a.tIcon("swipe", 22f, T.ACC), MATCH, MATCH) }, 42, 42, r = 12)
            put(a.col { put(a.tText("Deslize sobre a barra pra trocar de modo", 14.5f, 800, lineHeight = 1.3f), MATCH); put(a.tText("Vídeo, Música e Podcast · na pílula de baixo", 13f, 500, T.MUT), MATCH, t = 2) }, weight = 1f)
            put(a.tIcon("close", 19f, T.MUT).apply { contentDescription = "Dispensar a dica"; tap { PreferenceHelper.putBoolean(HINT, true); hideHint() } }, 44, 44)
        }
        hintView = v
        content.addView(v, FrameLayout.LayoutParams(minOf(a.dp(336), a.resources.displayMetrics.widthPixels - a.dp(20)), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = content.navInset() + a.dp(94) })
    }
    private fun hideHint() { hintView?.let { content.removeView(it) }; hintView = null }

    companion object {
        private const val MODE = "vibe_mode"; private const val LAST = "vibe_last_"; private const val HINT = "vibe_bar_hint"
        val names = listOf("Vídeo", "Música", "Podcast")
        var HINT_DEMO = false
        var focusSearch = false
        /** some mini player is over the bar */
        val up = androidx.lifecycle.MutableLiveData(false)
        private val kept = listOf(setOf(R.id.homeFragment, R.id.subscriptionsFragment, R.id.downloadsFragment, R.id.trendsFragment, R.id.libraryFragment, R.id.channelFragment, R.id.playlistFragment),
            setOf(R.id.musicHomeFragment, R.id.musicExploreFragment, R.id.musicSearchFragment, R.id.musicLibraryFragment), setOf(R.id.podHomeFragment, R.id.podExploreFragment, R.id.podSearchFragment, R.id.podLibraryFragment))
        /** the pages of a channel and of an artist have their own two buttons at the bottom */
        fun noBar(e: androidx.navigation.NavBackStackEntry?) = e?.destination?.id == R.id.channelFragment || e?.destination?.id == R.id.musicPageFragment && "\"kind\":\"artist\"" in e.arguments?.getString("card").orEmpty()
        fun of(c: Context): MHost? = (c.act as? MainActivity)?.music
    }
}

/** solid from the bar down and fading right above it; over a page that scrolls it stays still on the screen */
class Veil(private val v: View, private val room: () -> Int = { 78 }) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint()
    override fun draw(cv: android.graphics.Canvas) {
        val r = room(); if (r == 0) return
        val end = (v.scrollY + v.height).toFloat(); val y = end - v.navInset() - v.dp(r); val f = v.dp(30)
        p.shader = android.graphics.LinearGradient(0f, y - f, 0f, y, T.bg(0), T.BG, android.graphics.Shader.TileMode.CLAMP)
        cv.drawRect(0f, y - f, v.width.toFloat(), end, p)
    }
    override fun setAlpha(x: Int) {}
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
