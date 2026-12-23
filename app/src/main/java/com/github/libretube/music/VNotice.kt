package com.github.libretube.music

import android.Manifest
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.github.libretube.R
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.helpers.NotificationHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.tubio.*
import com.github.libretube.workers.NotificationWorker

/** VIBE: everything a notice needs to really arrive: the permission, the check in the background and a way to prove it */
object VNotice {
    const val CHANNEL = "vibe_news"
    private const val ASKED = "vibe_notice_asked"; private const val LAST = "vibe_notice_last"; private const val SAID = "vibe_notice_said"

    /** "Vídeo novo": the same switch of Ajustes › Notificações */
    var video get() = PreferenceHelper.getBoolean(PreferenceKeys.NOTIFICATION_ENABLED, true)
        set(v) { PreferenceHelper.putBoolean(PreferenceKeys.NOTIFICATION_ENABLED, v); NotificationHelper.enqueueWork(com.github.libretube.LibreTubeApp.instance, androidx.work.ExistingPeriodicWorkPolicy.UPDATE) }

    fun allowed(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun channel(c: Context) = NotificationManagerCompat.from(c).createNotificationChannel(NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT)
        .setName("Lançamentos e episódios").setDescription("Álbum, single ou episódio novo de quem você segue").build())

    /** the system's question only shows a couple of times; after that the way is the settings of the phone */
    fun allow(a: BaseActivity) {
        val asked = PreferenceHelper.getBoolean(ASKED, false)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(a, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!asked || ActivityCompat.shouldShowRequestPermissionRationale(a, Manifest.permission.POST_NOTIFICATIONS))) {
            PreferenceHelper.putBoolean(ASKED, true); ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 78)
        } else runCatching { a.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)) }
    }

    /** says in simple words why, and only then asks */
    fun explain(a: BaseActivity) {
        if (allowed(a) || a.isFinishing) return
        val s = TSheet(a); s.title("Ligar os avisos?")
        s.body.put(a.tText("O Vibe te avisa quando sai vídeo, música ou episódio novo de quem você segue. Pra isso o celular precisa da sua permissão.\n\nNada além disso é enviado, e dá pra desligar cada tipo em Configurações › Avisos.", 15f, 500, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22)
        s.body.put(MSheets.white(a, "Permitir avisos") { s.dismiss(); allow(a) }, MATCH, 56, l = 20, t = 18, r = 20)
        s.body.put(a.vLine(null, "Agora não") { s.dismiss() }, MATCH, 52, l = 20, t = 10, r = 20)
        s.show()
    }

    private val wanted get() = video || V.noticeMusic && MLib.saved.artists.isNotEmpty() || V.noticePod && PLib.follows.isNotEmpty()
    /** when the app opens: asks at most every four days, and does the check that the phone may have skipped */
    fun opened(a: BaseActivity) {
        val now = System.currentTimeMillis()
        if (!TDemo.on && wanted && !allowed(a) && now - PreferenceHelper.getLong(SAID, 0) > 4 * 86_400_000L && PreferenceHelper.getBoolean("vibe_bar_hint", false)) { PreferenceHelper.putLong(SAID, now); explain(a) }
        if (!TDemo.on && now - last > 2 * 3_600_000L) checkNow(a)
    }
    /** who is being looked at; following somebody only in the account doesn't count for music and podcasts */
    fun watching(): String = "\nDe olho em: " + listOf(TState.subscribed.size to "canais", MLib.saved.artists.size to "artistas seguidos no Vibe", PLib.follows.size to "podcasts").joinToString(", ") { "${it.first} ${it.second}" }
    val last get() = PreferenceHelper.getLong(LAST, 0L)
    fun checked() = PreferenceHelper.putLong(LAST, System.currentTimeMillis())
    fun checkNow(c: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(); val w = WorkManager.getInstance(c)
        w.enqueueUniqueWork("vibe_news_now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<VNews>().setConstraints(net).build())
        if (video) w.enqueueUniqueWork("vibe_feed_now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<NotificationWorker>().setConstraints(net).build())
    }

    /** a real notification, by the same way the others go */
    fun test(a: BaseActivity) {
        if (!allowed(a)) { explain(a); return }
        channel(a)
        val open = PendingIntent.getActivity(a, 91, Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ok = runCatching { NotificationManagerCompat.from(a).notify(91, NotificationCompat.Builder(a, CHANNEL).setSmallIcon(R.drawable.vibe_status).setContentTitle("Teste do Vibe").setContentText("Se você está lendo isso, os avisos chegam neste celular.").setContentIntent(open).setAutoCancel(true).build()) }.isSuccess
        a.tToast(if (ok) "Mandei um aviso de teste. Puxa a barra de cima pra ver" else "O celular não deixou mostrar o aviso")
    }

    val xiaomi get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")
    fun saving(c: Context) = c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) != true
    fun autostart(c: Context) { runCatching { c.startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))) }.onFailure { details(c) } }
    fun battery(c: Context) { runCatching { c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }.onFailure { details(c) } }
    private fun details(c: Context) = runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))) }

    fun background(a: BaseActivity) {
        val s = TSheet(a); s.title("Conferir com o app fechado")
        s.body.put(a.tText((if (xiaomi) "O seu celular (Xiaomi) costuma parar os apps fechados, e aí o aviso só chega quando você abre o Vibe. Dois ajustes resolvem:\n\n1. Início automático: liga o Vibe na lista.\n2. Bateria: escolhe o Vibe e marca \"Não otimizar\" ou \"Sem restrições\"." else "Alguns celulares param os apps fechados pra economizar bateria. Se os avisos demoram demais, tira o Vibe da economia de bateria.") +
            "\n\nMesmo assim o aviso pode atrasar: quem decide a hora da conferência é o Android.", 15f, 500, T.MUT, lineHeight = 1.5f), MATCH, l = 22, r = 22)
        if (xiaomi) s.body.put(MSheets.white(a, "Abrir Início automático") { autostart(a) }, MATCH, 56, l = 20, t = 18, r = 20)
        s.body.put(a.vLine(null, "Abrir ajuste de bateria") { battery(a) }, MATCH, 52, l = 20, t = 12, r = 20)
        s.show()
    }
}
