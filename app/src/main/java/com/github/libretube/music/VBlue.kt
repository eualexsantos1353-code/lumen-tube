package com.github.libretube.music

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.tubio.TDemo
import com.github.libretube.ui.tubio.TState
import com.github.libretube.ui.tubio.tToast
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** a phone, box or car that already played sound from here. [mode] 0 nothing, 1 asks, 2 goes on, -1 = as in general; [eq] = its own sound */
@Serializable data class VOut(val id: String, val name: String, val blue: Boolean, val mode: Int = -1, val eq: List<Int>? = null, val at: Long = 0)

/** VIBE: what changes when headphones or a box come in: go on by itself, and the sound each one is heard with */
object VBlue {
    private val json = Json { ignoreUnknownKeys = true }
    private val app get() = LibreTubeApp.instance
    private val am by lazy { app.getSystemService(AudioManager::class.java)!! }
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)

    private var cache: List<VOut>? = null
    var known: List<VOut>
        get() = cache ?: runCatching { json.decodeFromString<List<VOut>>(PreferenceHelper.getString("vibe_outs", "[]")) }.getOrDefault(emptyList()).also { cache = it }
        private set(v) { cache = v; PreferenceHelper.putString("vibe_outs", json.encodeToString(v)); bump() }
    fun forget(id: String) { known = known.filter { it.id != id }; Sound.apply() }
    fun mode(id: String, m: Int) { known = known.map { if (it.id == id) it.copy(mode = m) else it } }
    /** what to do when any of them connects */
    var general get() = PreferenceHelper.getInt("vibe_blue", 1); set(v) { PreferenceHelper.putInt("vibe_blue", v); bump() }
    /** each one keeps its own equalizer */
    var each get() = PreferenceHelper.getBoolean("vibe_eq_each", false); set(v) { PreferenceHelper.putBoolean("vibe_eq_each", v); Sound.apply(); bump() }
    var muteStop get() = PreferenceHelper.getBoolean("vibe_mute_stop", false); set(v) { PreferenceHelper.putBoolean("vibe_mute_stop", v); mute() }
    val modes = listOf("Não fazer nada", "Só perguntar", "Continuar sozinho")

    // ---------------- which one is in use ----------------
    private val blues = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* BLE_HEADSET */, 27 /* BLE_SPEAKER */, 30 /* BLE_BROADCAST */)
    private val wires = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
    private fun of(d: AudioDeviceInfo): VOut? = when (d.type) {
        in blues -> d.productName?.toString().orEmpty().ifBlank { "Fone Bluetooth" }.let { VOut("b:$it", it, true) }
        in wires -> VOut("w", "Fone com fio", false)
        else -> null
    }
    @Volatile var now: VOut? = null; private set
    private fun look() {
        val all = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val real = if (Build.VERSION.SDK_INT >= 33) runCatching { am.getAudioDevicesForAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).firstOrNull() }.getOrNull() else null
        val d = real ?: all.firstOrNull { it.type in blues } ?: all.firstOrNull { it.type in wires }
        val o = d?.let { of(it) }
        if (o?.id == now?.id) return
        now = o?.let { n -> val old = known.firstOrNull { it.id == n.id }
            known = listOf((old ?: n).copy(name = n.name, at = System.currentTimeMillis())) + known.filter { it.id != n.id }.take(19); known.first() }
        if (Now.active) Sound.apply(); bump()
    }
    /** its own five sliders, when each one keeps its own; null = the general ones */
    fun eq(band: Int): Int? = if (!each) null else now?.let { n -> known.firstOrNull { it.id == n.id }?.eq?.getOrNull(band) }
    /** true = the change belongs to what is connected now */
    fun setEq(band: Int, v: Int, base: List<Int>): Boolean {
        val n = now?.takeIf { each } ?: return false; val o = known.firstOrNull { it.id == n.id } ?: return false
        known = known.map { if (it.id == o.id) it.copy(eq = (o.eq ?: base).mapIndexed { i, x -> if (i == band) v else x }) else it }; return true
    }
    val eqName get() = if (each) now?.name ?: "Alto-falante do celular" else null

    // ---------------- started with the app ----------------
    private var on = false
    fun start() {
        if (on) return; on = true
        val h = Handler(Looper.getMainLooper())
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(l: Array<out AudioDeviceInfo>) { h.postDelayed({ look() }, 300) }
            override fun onAudioDevicesRemoved(l: Array<out AudioDeviceInfo>) { h.postDelayed({ look() }, 300) }
        }, h)
        look(); mute()
    }

    // ---------------- volume at zero ----------------
    private var watch: ContentObserver? = null; private var hushed = 0L
    private fun mute() {
        if (!muteStop) { watch?.let { app.contentResolver.unregisterContentObserver(it) }; watch = null; hushed = 0; return }
        if (watch != null) return
        watch = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { hush() } }
            .also { app.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, it) }
    }
    private fun hush() {
        val v = am.getStreamVolume(AudioManager.STREAM_MUSIC); val t = SystemClock.elapsedRealtime()
        if (v == 0 && Now.wanted) { hushed = t; Now.toggle(); app.tToast("Volume no zero: pausei. Aumenta e volta sozinho") }
        else if (v > 0 && hushed != 0L) { if (!Now.wanted && t - hushed < 15 * 60_000L) Now.toggle(); hushed = 0 }
    }

    // ---------------- it connected ----------------
    fun allowed(c: Context) = Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    /** there is something to go on with: true = podcast, false = music, null = nothing */
    private fun last(): Boolean? {
        if (Now.active) return Now.pod
        val m = MLib.place.takeIf { it.queue.isNotEmpty() }?.at ?: 0L; val p = PLib.going.firstOrNull()?.at ?: 0L
        return if (m == 0L && p == 0L) null else p > m
    }
    private fun title() = when (last()) { true -> if (Now.active) Now.title else PLib.going.firstOrNull()?.ep?.title; false -> if (Now.active) Now.title else MLib.place.let { it.queue.getOrNull(it.index)?.title }; else -> null }
    fun goOn() {
        NotificationManagerCompat.from(app).cancel(NOTE)
        when { Now.wanted -> Unit; Now.active -> Now.toggle(); last() == true -> Pod.resume(); last() == false -> Mus.resumePlace() }
    }
    private var acted = 0L
    fun connected(c: Context, name: String, done: () -> Unit) {
        if (!act(c, name, done)) done()
    }
    private fun act(c: Context, name: String, done: () -> Unit): Boolean {
        val o = known.firstOrNull { it.id == "b:$name" }; val m = (o?.mode ?: -1).let { if (it < 0) general else it }
        val t = SystemClock.elapsedRealtime(); if (m == 0 || Now.wanted || last() == null || t - acted < 8_000 && acted != 0L) return false
        acted = t
        if (m == 1) { ask(c, name); return false }
        // the sound takes a moment to move to it: starting before would come out of the phone itself
        TState.scope.launch {
            var n = 0; while (n++ < 24 && am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in blues }) delay(250)
            delay(500); try { if (!Now.wanted && !am.isMusicActive) goOn(); delay(800) } finally { done() }
        }
        return true
    }
    private fun ask(c: Context, name: String) {
        if (!VNotice.allowed(c)) return
        VNotice.channel(c)
        val go = PendingIntent.getBroadcast(c, 93, Intent(c, VBlueGo::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { NotificationManagerCompat.from(c).notify(NOTE, NotificationCompat.Builder(c, VNotice.CHANNEL).setSmallIcon(R.drawable.vibe_status).setContentTitle("$name conectou. Continuar?").setContentText(title() ?: "De onde você parou")
            .setContentIntent(go).addAction(0, "Continuar", go).setAutoCancel(true).setTimeoutAfter(10 * 60_000L).build()) }
    }
    private const val NOTE = 93
}

class VBlueRx : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED" || i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) != BluetoothProfile.STATE_CONNECTED) return
        if (!VBlue.allowed(c)) return
        @Suppress("DEPRECATION") val d = i.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
        val name = try { (if (Build.VERSION.SDK_INT >= 30) d?.alias else null) ?: d?.name } catch (e: SecurityException) { null }
        val r = goAsync(); VBlue.connected(c, name ?: "Bluetooth") { runCatching { r.finish() } }
    }
}

/** "Continuar" of the notice; only this app may call it */
class VBlueGo : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = VBlue.goOn() }
