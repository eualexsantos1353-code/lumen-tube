package com.github.libretube.music

import android.content.Context
import com.github.libretube.BuildConfig
import com.github.libretube.LibreTubeApp
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.TubioAccount

/** VIBE: why the sound stopped or had to be put back, for the user to copy. Never a name, a link, a token or a cookie. */
object VTrail {
    private val l = java.util.ArrayDeque<String>()
    private val local by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_trail", Context.MODE_PRIVATE) }
    @Synchronized fun add(t: String) {
        if (l.isEmpty()) local.getString("t", "").orEmpty().lines().filter { it.isNotBlank() }.forEach { l.addLast(it) }
        val clean = t.replace(Regex("https?://\\S+"), "[link]").replace(Regex("[A-Za-z0-9_-]{24,}"), "[...]").take(160)
        l.addLast(java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()) + " " + clean); while (l.size > 40) l.removeFirst()
        local.edit().putString("t", l.joinToString("\n")).apply(); android.util.Log.i("VibeSom", clean)
    }
    val any: Boolean @Synchronized get() = l.isNotEmpty() || !local.getString("t", "").isNullOrBlank()
    @Synchronized fun text(): String { val c = LibreTubeApp.instance
        return "Vibe ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.SDK_INT} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · conta ${if (TubioAccount.isLoggedIn) "sim" else "não"} · rede ${if (!NetworkHelper.isNetworkAvailable(c)) "nenhuma" else if (NetworkHelper.isNetworkMetered(c)) "dados" else "Wi-Fi"}\n" + (if (l.isEmpty()) local.getString("t", "") else l.joinToString("\n")) }
}
