package com.github.libretube.music

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import com.github.libretube.R
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.keepLaidOut

/**
 * VIBE: once the place of the tabs was left with nothing in it, in every tab, until the app was closed. This looks from time to
 * time: when it is empty it writes down what had just happened (no names, links or account) and puts the screen back.
 */
class VGuard(private val a: MainActivity, private val nav: NavController) {
    companion object {
        private const val KEY = "vibe_blank"; private val steps = java.util.ArrayDeque<String>()
        private var healedAt = 0L
        /** what the user did last: only the kind of thing and when */
        @Synchronized fun note(what: String) { steps.addLast(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()) + " " + what); while (steps.size > 40) steps.removeFirst() }
        val report: String? get() = PreferenceHelper.getString(KEY, "").ifEmpty { null }
        fun forget() = PreferenceHelper.putString(KEY, "")
        var healed = 0; private set
    }
    private var empty = 0; private var tried = 0
    /** kept from the start: once off the window it can't be found by its place */
    private val kept = a.supportFragmentManager.findFragmentById(R.id.fragment) as? NavHostFragment
    private val host get() = a.supportFragmentManager.findFragmentById(R.id.fragment) as? NavHostFragment ?: kept
    private fun name(id: Int?) = id?.let { runCatching { a.resources.getResourceEntryName(it) }.getOrNull() } ?: "nada"

    init {
        nav.addOnDestinationChangedListener { _, d, _ -> note("tela ${name(d.id)}") }
        // the cause of it: while the video shrinks to the corner Android swallows the request to lay out the screen that comes in,
        // and from then on every screen put in this place stayed without a size. Now the place itself makes sure of it.
        a.findViewById<View>(R.id.fragment)?.let { it.keepLaidOut() }
        a.lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e -> if (e != Lifecycle.Event.ON_CREATE) note(e.name) })
    }

    private fun shown(v: View?): Boolean {
        val g = v as? ViewGroup ?: return false
        for (i in 0 until g.childCount) { val c = g.getChildAt(i)
            if (c is FragmentContainerView) { if (shown(c)) return true }
            else if (c.visibility == View.VISIBLE && c.width > 0 && c.height > 0 && c.alpha > .02f && kotlin.math.abs(c.translationX) < c.width) return true }
        return false
    }

    /** every half second, only with the app on the screen */
    fun look() {
        if (a.isFinishing || a.isInPictureInPictureMode || !a.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) { empty = 0; return }
        val v = a.findViewById<View>(R.id.fragment)
        val all = a.findViewById<View>(android.R.id.content); val nb = a.findViewById<View>(R.id.bottomNav)
        // nothing has a size, or what has is still the size of the little floating window
        val flat = v != null && all != null && all.width > 0 && (v.width < all.width * .9f || v.height < all.height * .5f || nb != null && nb.height == 0)
        if (v == null || !flat && shown(v)) { if (empty > 0 && tried > 0) note("voltou na tentativa $tried"); empty = 0; tried = 0; return }
        if (++empty < 3) return
        empty = 0; tried++
        if (tried == 1) write(v)
        settle()
        runCatching { heal() }.onFailure { note("tentativa $tried: ${it.javaClass.simpleName} ${it.message?.take(80)}") }
    }

    /** only the test build: leaves the screen empty in the ways that could happen */
    fun spoil(how: Int) { val m = host!!.childFragmentManager; val f = m.fragments.last()
        when (how) { 1 -> f.view!!.visibility = View.INVISIBLE; 2 -> m.beginTransaction().remove(f).commitNowAllowingStateLoss(); 3 -> a.supportFragmentManager.beginTransaction().detach(host!!).commitNowAllowingStateLoss()
            4 -> (a.findViewById<ViewGroup>(R.id.fragment)).removeAllViews() } }

    private fun write(v: View) {
        val h = host; val m = h?.childFragmentManager
        fun tree(x: View, d: Int): String = "\n" + " ".repeat(d) + x.javaClass.simpleName + " v${x.visibility} a${x.alpha} ${x.width}x${x.height} x${x.translationX.toInt()}" + if (x is ViewGroup && d < 3) (0 until x.childCount).joinToString("") { tree(x.getChildAt(it), d + 1) } else ""
        val t = "Vibe ${com.github.libretube.BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.SDK_INT} · tela vazia\ndestino ${name(nav.currentDestination?.id)} · casa ${h?.lifecycle?.currentState} salvo ${m?.isStateSaved} pilha ${m?.backStackEntryCount} mãe salva ${a.supportFragmentManager.isStateSaved}\n" +
            "telas " + m?.fragments?.joinToString { it.javaClass.simpleName + " " + it.lifecycle.currentState + " vista " + (it.view != null) + " posta " + it.isAdded + " saindo " + it.isRemoving + " escondida " + it.isHidden + " presa " + (it.view?.parent != null) } +
            "\nresto " + a.supportFragmentManager.fragments.joinToString { it.javaClass.simpleName + " " + it.lifecycle.currentState } + tree(v, 0) + "\n" + synchronized(VGuard) { steps.joinToString("\n") }
        PreferenceHelper.putString(KEY, t.take(6000)); android.util.Log.e("VibeVazia", t)
    }

    /** the layout that holds the tabs, the bar and the video measures everything again, now, and goes to the right end of its movement */
    fun settle(quiet: Boolean = false) = runCatching {
        if (com.github.libretube.BuildConfig.DEBUG && java.io.File(a.filesDir, "jeito_antigo").exists()) return@runCatching
        if (!quiet) note("conserto: medir de novo")
        val m = a.findViewById<androidx.constraintlayout.motion.widget.MotionLayout>(R.id.mainMotionLayout) ?: return@runCatching
        val small = a.supportFragmentManager.findFragmentById(R.id.container).let { it == null || (it as? com.github.libretube.ui.fragments.PlayerFragment)?.isMini == true }
        fun all(x: View) { x.forceLayout(); if (x is ViewGroup) for (i in 0 until x.childCount) all(x.getChildAt(i)) }
        all(m)
        val p = m.parent as? View; val w = p?.width ?: 0; val h = p?.height ?: 0
        if (w > 0 && h > 0) { m.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); m.layout(0, 0, w, h) }
        m.requestLayout(); if (small) { m.progress = .98f; m.progress = 1f }
    }

    private fun heal() {
        val id = nav.currentDestination?.id ?: R.id.homeFragment; healed++
        val h = host; val m = a.supportFragmentManager
        // the frame that holds the tabs came off the window: every tab is empty until it is put back
        val loose = h == null || h.isDetached || h.view?.parent == null
        when (tried) {
            1 -> if (loose) frame(h, m) else { note("conserto: mostrar"); h?.childFragmentManager?.fragments?.lastOrNull()?.view?.let { it.animate().cancel(); it.visibility = View.VISIBLE; it.alpha = 1f; it.translationX = 0f; it.requestLayout() } }
            // the same screen again
            2 -> { note("conserto: abrir de novo"); if (id == R.id.homeFragment) { nav.navigate(R.id.subscriptionsFragment); nav.popBackStack(R.id.homeFragment, false) } else { nav.popBackStack(R.id.homeFragment, false); nav.navigate(R.id.homeFragment) } }
            3 -> frame(h, m)
            // the whole window again, without what was kept of it; music goes on
            4 -> { val now = System.currentTimeMillis(); if (now - healedAt < 60_000) return; healedAt = now; note("conserto: janela nova")
                val app = a.applicationContext; val i = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
                a.finishAndRemoveTask(); android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ app.startActivity(i) }, 250) }
            else -> if (tried > 40) tried = 2
        }
    }
    private fun frame(h: NavHostFragment?, m: androidx.fragment.app.FragmentManager) {
        note("conserto: moldura"); if (h == null) return
        if (!h.isDetached) m.beginTransaction().detach(h).commitNowAllowingStateLoss()
        m.beginTransaction().attach(h).commitNowAllowingStateLoss()
    }
}
