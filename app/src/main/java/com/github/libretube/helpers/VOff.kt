package com.github.libretube.helpers

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import com.github.libretube.LibreTubeApp
import com.github.libretube.music.MHost
import com.github.libretube.music.MLib
import com.github.libretube.music.Mus
import com.github.libretube.music.Pod
import com.github.libretube.music.PodDl
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.tToast
import okhttp3.Interceptor
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** VIBE: "Modo sem internet": the app gives up the internet by itself and only plays what is downloaded */
object VOff {
    private const val KEY = "vibe_offline"
    @Volatile private var now: Boolean? = null
    /** the switch */
    val on: Boolean get() = now ?: PreferenceHelper.getBoolean(KEY, false).also { now = it }
    /** nothing can come from the internet: the switch, or the phone really without it */
    val none: Boolean get() = on || !TDemo.on && !NetworkHelper.isNetworkAvailable(LibreTubeApp.instance)
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)

    private fun home(host: String?) = host == "127.0.0.1" || host == "localhost"
    /** in every client of the app: with the switch on, no request leaves */
    val gate = Interceptor { ch -> if (on && !home(ch.request().url.host)) throw IOException("modo sem internet"); ch.proceed(ch.request()) }

    fun install() {
        // what doesn't pass by our clients finds a closed door
        val old = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = if (on && !home(uri?.host)) listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9))) else runCatching { old?.select(uri) }.getOrNull() ?: listOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, e: IOException?) { runCatching { old?.connectFailed(uri, sa, e) } }
        })
        // the internet came back: the screens find out by themselves
        val h = Handler(Looper.getMainLooper()); val tell = Runnable { bump() }
        runCatching { LibreTubeApp.instance.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { h.removeCallbacks(tell); h.postDelayed(tell, 900) } }) }
    }

    fun set(c: Context, v: Boolean) {
        if (on == v) return
        now = v; PreferenceHelper.putBoolean(KEY, v)
        val app = LibreTubeApp.instance
        if (v) {
            if (Mus.wanted && !Mus.saved) Mus.pause()
            if (Pod.wanted && !Pod.saved) Pod.pause()
            MHost.of(c)?.closeOnline()
            runCatching { if (com.github.libretube.services.DownloadService.IS_DOWNLOAD_RUNNING) app.startService(android.content.Intent(app, com.github.libretube.services.DownloadService::class.java).setAction(com.github.libretube.services.DownloadService.ACTION_PAUSE_ALL)) }
        } else { PodDl.wake(app); MLib.resume(app); TubioAccount.warmUpPlayback() }
        bump(); app.tToast(if (v) "Modo sem internet ligado" else "Internet de volta")
    }
}
