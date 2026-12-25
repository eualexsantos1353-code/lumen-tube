package com.github.libretube.tv

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.github.libretube.BuildConfig
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.VPeople
import com.github.libretube.music.*
import com.github.libretube.ui.tubio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

/** VIBE for TV: the only screen of Android; the screens of the app are piled here and the keys of the remote control go to the one on top */
class TvActivity : ComponentActivity() {
    lateinit var root: FrameLayout; private set
    private val pile = ArrayList<TvScreen>()
    val top get() = pile.lastOrNull()
    val home get() = pile.filterIsInstance<TvHome>().firstOrNull()
    var front = false; private set

    /** 1 dp = 1 point of the drawing, which was made in 1280 x 720; so every TV shows the same */
    override fun attachBaseContext(c: Context) {
        val m = c.resources.displayMetrics; val w = maxOf(m.widthPixels, m.heightPixels); val f = Configuration(c.resources.configuration)
        f.densityDpi = Math.round(w * 160f / 1280f); f.fontScale = 1f; f.screenWidthDp = 1280; f.screenHeightDp = 720; f.smallestScreenWidthDp = 720
        super.attachBaseContext(c.createConfigurationContext(f))
    }
    override fun onConfigurationChanged(n: Configuration) { super.onConfigurationChanged(n) }

    override fun onCreate(b: Bundle?) {
        if (BuildConfig.DEBUG) intent?.getStringExtra("tubio_demo")?.let { d -> TDemo.enabled = true; kotlinx.coroutines.runBlocking(Dispatchers.IO) { TDemo.seed(applicationContext, d == "cheio") }; VPeople.save(this, VPeople.Person("", "Alexsandro", "file:///android_asset/demo/a0.jpg", false)) }
        super.onCreate(null)
        root = FrameLayout(this).apply { setBackgroundColor(T.K); isFocusable = true; isFocusableInTouchMode = true; clipChildren = false }
        setContentView(root); root.requestFocus(); TToast.push(root)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(T.K))
        // the sound that goes on in the background keeps the app without closing
        Mus.changed.observe(this) { top?.let { (it as? TvLive)?.beat() } }; Pod.changed.observe(this) { (top as? TvLive)?.beat() }
        val people = VPeople.all(this); val add = VPeople.current(this).let { c -> people.none { it.id == c } }
        push(TvHome(this)); if (add) push(if (people.isEmpty()) TvWho(this) else TvLogin(this)) else if (people.size > 1 && !again) push(TvWho(this))
        if (TubioAccount.isLoggedIn) lifecycleScope.launch { runCatching { TubioAccount.refreshProfile(); if (TubioAccount.name.isNotEmpty()) { VPeople.save(applicationContext, VPeople.Person(VPeople.current(applicationContext), TubioAccount.name, TubioAccount.avatar, false)); home?.face() } } }
        lifecycleScope.launch { while (true) { delay(500); if (front) (top as? TvLive)?.tick() } }
    }
    override fun onStart() { super.onStart(); front = true; TvLink.start(this); lifecycleScope.launch { delay(3500); VUp.look(false) }; pile.forEach { if (it === top || !it.over) it.shown() } }
    override fun onStop() { front = false; top?.hidden(); pile.filterIsInstance<TvVideo>().forEach { it.leave(); it.pause() }; TvLink.stop(); super.onStop() }
    override fun onDestroy() { pile.reversed().forEach { it.gone() }; pile.clear(); TToast.pop(root); if (isFinishing && !Now.wanted) { if (Now.pod) Pod.stop() else Mus.stop() }; super.onDestroy() }

    // ---------------- the pile ----------------
    fun push(s: TvScreen) {
        val b = top; b?.hidden(); pile += s; root.addView(s, FrameLayout.LayoutParams(MATCH, MATCH))
        if (!s.over) pile.dropLast(1).forEach { it.visibility = android.view.View.INVISIBLE }
        if (!T.reduceMotion(this)) { s.alpha = 0f; s.animate().alpha(1f).setDuration(170).start() }; s.shown()
    }
    fun pop(s: TvScreen? = top) {
        s ?: return; if (s !in pile || pile.size == 1) return; val was = s === top; pile -= s; s.hidden(); s.gone(); root.removeView(s)
        // the ones that show now: down to the first that covers everything
        for (i in pile.indices.reversed()) { pile[i].visibility = android.view.View.VISIBLE; if (!pile[i].over) break }
        if (was) top?.shown()
    }
    /** only the first screen stays */
    fun clear() { while (pile.size > 1) pop() }
    fun panel(title: String, opts: List<Opt>) = push(TvPanel(this, title, opts))
    fun say(t: String) = tToast(t)

    // ---------------- keys ----------------
    private var down = false; private var held = false
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Key.UP; KeyEvent.KEYCODE_DPAD_DOWN -> Key.DOWN; KeyEvent.KEYCODE_DPAD_LEFT -> Key.LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> Key.RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Key.OK
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Key.BACK; KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> Key.MENU
            KeyEvent.KEYCODE_MEDIA_PLAY -> Key.PLAY; KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> Key.PAUSE; KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE -> Key.TOGGLE
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> Key.NEXT; KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> Key.PREV
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Key.FWD; KeyEvent.KEYCODE_MEDIA_REWIND -> Key.REW; KeyEvent.KEYCODE_SEARCH -> Key.SEARCH
            else -> return super.dispatchKeyEvent(e)
        }
        // OK answers when it is let go, because held it opens the options
        if (k == Key.OK) {
            if (e.action == KeyEvent.ACTION_DOWN) { if (e.repeatCount == 0) { down = true; held = false } else if (down && !held && (e.isLongPress || e.repeatCount >= 8)) { held = true; if (top?.okHeld() != true) held = false.also { down = false; top?.ok() } } }
            else if (down) { down = false; if (!held) top?.ok() }
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN) return true
        if (k == Key.BACK) { if (e.repeatCount == 0) back(); return true }
        if (top?.key(k, e.repeatCount) == true) return true
        when (k) { Key.SEARCH -> if (top !is TvSearch) push(TvSearch(this)); Key.TOGGLE, Key.PLAY, Key.PAUSE -> if (Now.active && (k == Key.TOGGLE || (k == Key.PLAY) != Now.wanted)) Now.toggle()
            Key.NEXT -> if (Now.active) Now.next(); Key.PREV -> if (Now.active) Now.prev(); else -> {} }
        return true
    }
    fun back() { val t = top ?: return; if (t.back()) return; if (pile.size > 1) pop() else moveTaskToBack(true) }

    // ---------------- voice ----------------
    private var heard: ((String) -> Unit)? = null
    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { heard?.invoke(it) } }
    fun listen(then: (String) -> Unit) { heard = then
        runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR").putExtra(RecognizerIntent.EXTRA_PROMPT, "O que você quer ver?")) }.onFailure { say("Essa TV não tem a busca por voz do Google") } }

    /** another person: the files change, so the app opens again from the beginning */
    fun change(id: String) {
        if (Now.pod) Pod.stop() else Mus.stop(); VPeople.choose(this, id)
        startActivity(Intent(this, TvActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("again", true)); finish()
        root.postDelayed({ Runtime.getRuntime().exit(0) }, 250)
    }
    private val again get() = intent?.getBooleanExtra("again", false) == true
    fun awake(on: Boolean) { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    // ---------------- opening things ----------------
    fun video(i: com.github.libretube.api.obj.StreamItem, at: Long = -1, after: List<com.github.libretube.api.obj.StreamItem> = emptyList()) { (top as? TvVideo)?.let { it.open(i, at, after); return }; Mus.yieldTo(); Pod.yieldTo(); push(TvVideo(this, i, at, after)) }
    fun songs(l: List<Song>, at: Int, from: String) { if (l.isEmpty()) return; Mus.play(l, at, from); player() }
    fun episode(e: Episode, from: String) { Pod.play(e, from); player() }
    /** the player of what is playing */
    fun player() { if (top is TvSound) return; push(if (Now.pod) TvPod(this) else TvMusic(this)) }
}
/** a screen that follows the time of what plays */
interface TvLive { fun tick() {}; fun beat() {} }
