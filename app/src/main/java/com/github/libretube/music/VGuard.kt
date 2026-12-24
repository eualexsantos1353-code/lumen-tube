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
    private val host get() = a.supportFragmentManager.findFragmentById(R.id.fragment) as? NavHostFragment
    private fun name(id: Int?) = id?.let { runCatching { a.resources.getResourceEntryName(it) }.getOrNull() } ?: "nada"

    init {
        nav.addOnDestinationChangedListener { _, d, _ -> note("tela ${name(d.id)}") }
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
        if (v == null || v.width == 0 || shown(v)) { if (empty > 0 && tried > 0) note("voltou na tentativa $tried"); empty = 0; tried = 0; return }
        if (++empty < 3) return
        empty = 0; tried++
        if (tried == 1) write(v)
        runCatching { heal() }.onFailure { note("tentativa $tried: ${it.javaClass.simpleName} ${it.message?.take(80)}") }
    }

    /** only the test build: leaves the screen empty in the ways that could happen */
    fun spoil(how: Int) { val m = host!!.childFragmentManager; val f = m.fragments.last()
        when (how) { 1 -> f.view!!.visibility = View.INVISIBLE; 2 -> m.beginTransaction().remove(f).commitNowAllowingStateLoss(); 3 -> a.supportFragmentManager.beginTransaction().detach(host!!).commitNowAllowingStateLoss() } }

    private fun write(v: View) {
        val h = host; val m = h?.childFragmentManager
        fun tree(x: View, d: Int): String = "\n" + " ".repeat(d) + x.javaClass.simpleName + " v${x.visibility} a${x.alpha} ${x.width}x${x.height} x${x.translationX.toInt()}" + if (x is ViewGroup && d < 3) (0 until x.childCount).joinToString("") { tree(x.getChildAt(it), d + 1) } else ""
        val t = "Vibe ${com.github.libretube.BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.SDK_INT} · tela vazia\ndestino ${name(nav.currentDestination?.id)} · casa ${h?.lifecycle?.currentState} salvo ${m?.isStateSaved} pilha ${m?.backStackEntryCount} mãe salva ${a.supportFragmentManager.isStateSaved}\n" +
            "telas " + m?.fragments?.joinToString { it.javaClass.simpleName + " " + it.lifecycle.currentState + " vista " + (it.view != null) + " posta " + it.isAdded + " saindo " + it.isRemoving + " escondida " + it.isHidden + " presa " + (it.view?.parent != null) } +
            "\nresto " + a.supportFragmentManager.fragments.joinToString { it.javaClass.simpleName + " " + it.lifecycle.currentState } + tree(v, 0) + "\n" + synchronized(VGuard) { steps.joinToString("\n") }
        PreferenceHelper.putString(KEY, t.take(6000)); android.util.Log.e("VibeVazia", t)
    }

    private fun heal() {
        val id = nav.currentDestination?.id ?: R.id.homeFragment; healed++
        when (tried) {
            // the view is there but was left hidden
            1 -> { note("conserto: mostrar"); host?.childFragmentManager?.fragments?.lastOrNull()?.view?.let { it.animate().cancel(); it.visibility = View.VISIBLE; it.alpha = 1f; it.translationX = 0f; it.requestLayout() } }
            // the same screen again
            2 -> { note("conserto: abrir de novo"); if (id == R.id.homeFragment) { nav.navigate(R.id.subscriptionsFragment); nav.popBackStack(R.id.homeFragment, false) } else { nav.popBackStack(R.id.homeFragment, false); nav.navigate(R.id.homeFragment) } }
            // the whole window again, without what was kept of it; music goes on
            3 -> { val now = System.currentTimeMillis(); if (now - healedAt < 120_000) return; healedAt = now; note("conserto: janela nova")
                val i = Intent(a, a.javaClass).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK); a.finish(); a.startActivity(i) }
            else -> if (tried > 40) tried = 2
        }
    }
}
