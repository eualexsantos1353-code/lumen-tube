package com.github.libretube.music

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.github.libretube.R
import com.github.libretube.ui.activities.MainActivity
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/** VIBE: every few hours looks for new albums, singles and episodes of who the user follows on this phone */
class VNews(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val one = inputData.getString("first")
        if (one != null) first(one) else { check(applicationContext, notify = true); VNotice.checked() }
        return Result.success()
    }

    companion object {
        private const val WORK = "vibe_news"; private const val CHANNEL = VNotice.CHANNEL
        /** [first] = someone just followed: what is already out is learned right now, so the very next release is news */
        fun schedule(c: Context, first: String? = null) {
            if (first != null) WorkManager.getInstance(c).enqueue(androidx.work.OneTimeWorkRequestBuilder<VNews>().setInputData(androidx.work.workDataOf("first" to first))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
            if (MLib.saved.artists.isEmpty() && PLib.follows.isEmpty()) { WorkManager.getInstance(c).cancelUniqueWork(WORK); return }
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<VNews>(2, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }

        private suspend fun releases(a: MCard) = MApi.artist(a.id, a.title).rows.filter { r -> r.second.any { it.kind == "album" } && "destaque" !in r.first.lowercase() }.flatMap { r -> r.second.filter { it.kind == "album" }.map { r.first to it } }
        private suspend fun first(k: String) {
            val ids = if (k[0] == 'm') MLib.saved.artists.firstOrNull { it.id == k.drop(1) }?.let { a -> runCatching { releases(a).map { it.second.id } }.getOrNull() }
                else PLib.follow(k.drop(1))?.let { s -> runCatching { PApi.page(s).eps.take(60).map { it.id } }.getOrNull() }
            if (!ids.isNullOrEmpty() && k !in PLib.known) PLib.known = PLib.known + (k to ids)
        }

        /** the first look at someone only learns what is already out; from then on what appears is news */
        suspend fun check(c: Context, notify: Boolean) {
            val known = PLib.known.toMutableMap(); val found = mutableListOf<News>(); val now = System.currentTimeMillis()
            if (V.noticeMusic) for (a in MLib.saved.artists.take(60)) {
                val out = runCatching { releases(a) }.getOrNull() ?: continue
                if (out.isEmpty()) continue
                val old = known["m" + a.id]; known["m" + a.id] = (out.map { it.second.id } + old.orEmpty()).distinct().take(120)
                if (old != null) out.filter { it.second.id !in old }.take(3).forEach { (row, x) -> val single = "single" in row.lowercase() || "single" in x.sub.lowercase()
                    found += News(x.id, a.title, if (single) "Single novo" else "Álbum novo", x.title, now, x.art, card = x) }
                delay(400)
            }
            for (s in PLib.follows.take(80)) {
                if (!s.notify && !s.auto) continue
                val eps = runCatching { PApi.page(s, force = true) }.getOrNull()?.eps.orEmpty(); if (eps.isEmpty()) continue
                val old = known["p" + s.id]; known["p" + s.id] = eps.take(60).map { it.id }
                if (old != null) eps.take(10).filter { it.id !in old }.take(3).forEach { e ->
                    val e2 = e.copy(desc = e.desc.take(300))
                    if (s.notify && V.noticePod) found += News(e.id, s.title, "Episódio novo", e.title, now, e.art, ep = e2)
                    if (s.auto && e.id !in PLib.downloads && !com.github.libretube.helpers.NetworkHelper.isNetworkMetered(c)) PLib.download(c, e2, quiet = true)
                }
                delay(200)
            }
            PLib.known = known
            if (found.isEmpty()) return
            PLib.news = found + PLib.news.filter { n -> found.none { it.id == n.id } }
            if (notify) found.forEach { say(c, it) }
        }

        private fun say(c: Context, n: News) {
            if (!VNotice.allowed(c)) return
            val m = NotificationManagerCompat.from(c); VNotice.channel(c)
            val open = PendingIntent.getActivity(c, n.id.hashCode(), Intent(c, MainActivity::class.java).putExtra(NEWS, n.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            runCatching { m.notify(n.id.hashCode(), NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.vibe_status).setContentTitle("${n.who}: ${n.kind.lowercase()}").setContentText(n.title).setContentIntent(open).setAutoCancel(true).build()) }
        }
        const val NEWS = "vibe_news_id"
    }
}
