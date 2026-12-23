package com.github.libretube.workers

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.parcelable.DownloadData
import com.github.libretube.ui.dialogs.ShareDialog.Companion.YOUTUBE_FRONTEND_URL
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.TimeUnit

/**
 * LUMEN TUBIO: "Baixar novos automaticamente". Every few hours, only on Wi-Fi (unmetered) and with battery OK,
 * looks at the favorite channels' feeds (light RSS, one request per channel) and downloads videos newer than the
 * last check that aren't downloaded yet. Shorts and lives are skipped; at most a few videos per run.
 */
class TubioAutoDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val favorites = PreferenceHelper.getStringSet(KEY_CHANNELS, emptySet())
        if (favorites.isEmpty()) return Result.success()
        val since = PreferenceHelper.getLong(KEY_LAST, System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2))
        val now = System.currentTimeMillis()
        var started = 0

        for (channelId in favorites) {
            if (started >= MAX_PER_RUN) break
            val items = runCatching {
                FeedInfo.getInfo("$YOUTUBE_FRONTEND_URL/channel/$channelId").relatedItems
                    .filterIsInstance<StreamInfoItem>()
            }.getOrNull() ?: continue

            for (item in items) {
                if (started >= MAX_PER_RUN) break
                val uploaded = item.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: continue
                if (uploaded <= since || item.isShortFormContent) continue
                val videoId = item.url.toID()
                if (runCatching { Database.downloadDao().exists(videoId) }.getOrDefault(true)) continue
                val data = runCatching { pickFormats(videoId) }.getOrNull() ?: continue
                DownloadHelper.startDownloadService(applicationContext, data)
                notifyNew(videoId, item)
                started++
            }
        }
        PreferenceHelper.putLong(KEY_LAST, now)
        return Result.success()
    }

    /** "baixou, avisou": the general notice of new videos stays silent about these, so there is only one */
    private fun notifyNew(videoId: String, item: StreamInfoItem) {
        val c = applicationContext
        if (!PreferenceHelper.getBoolean(com.github.libretube.constants.PreferenceKeys.NOTIFICATION_ENABLED, true)) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33) return
        val id = videoId.hashCode() // same id as the general notice: one replaces the other
        val open = androidx.core.app.PendingIntentCompat.getActivity(c, id,
            android.content.Intent(c, com.github.libretube.ui.activities.MainActivity::class.java).putExtra(com.github.libretube.constants.IntentData.videoId, videoId),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT, false)
        val n = androidx.core.app.NotificationCompat.Builder(c, com.github.libretube.LibreTubeApp.PUSH_CHANNEL_NAME)
            .setSmallIcon(com.github.libretube.R.drawable.ic_launcher_lockscreen)
            .setContentTitle("${item.uploaderName} postou vídeo novo")
            .setContentText("${item.name} · já está baixando")
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { androidx.core.app.NotificationManagerCompat.from(c).notify(id, n) }
    }

    /** best video up to 720p (mp4 first) + best audio (m4a first), same strings the download dialog uses */
    private suspend fun pickFormats(videoId: String): DownloadData? {
        val streams = com.github.libretube.api.MediaServiceRepository.instance.getStreams(videoId)
        if (streams.isLive) return null
        val maxH = PreferenceHelper.getString(KEY_QUALITY, "720").filter { it.isDigit() }.toIntOrNull() ?: 720
        val video = streams.videoStreams
            .filter { (it.height ?: 0) in 1..maxH && !it.quality.isNullOrEmpty() && !it.format.isNullOrEmpty() }
            .sortedWith(compareByDescending<com.github.libretube.api.obj.PipedStream> { it.height ?: 0 }
                .thenByDescending { if (it.mimeType?.contains("mp4") == true) 1 else 0 })
            .firstOrNull()
        val audio = streams.audioStreams
            .filter { !it.quality.isNullOrEmpty() && !it.format.isNullOrEmpty() }
            .sortedWith(compareByDescending<com.github.libretube.api.obj.PipedStream> { if (it.audioTrackType == "ORIGINAL" || it.audioTrackType == null) 1 else 0 }
                .thenByDescending { if (it.mimeType?.contains("mp4") == true) 1 else 0 }
                .thenByDescending { it.bitrate ?: 0 })
            .firstOrNull()
        if (video == null && audio == null) return null
        return DownloadData(videoId, video?.format, video?.quality, audio?.format, audio?.quality, audio?.audioTrackLocale, null)
    }

    companion object {
        private const val KEY_CHANNELS = "tubio_auto_dl_channels"
        private const val KEY_LAST = "tubio_auto_dl_last"
        const val KEY_QUALITY = "tubio_auto_dl_quality"
        private const val WORK = "tubio_auto_download"
        private const val MAX_PER_RUN = 6

        fun isFavorite(channelId: String) = channelId in PreferenceHelper.getStringSet(KEY_CHANNELS, emptySet())

        fun setFavorite(context: Context, channelId: String, on: Boolean) {
            val set = PreferenceHelper.getStringSet(KEY_CHANNELS, emptySet())
            val next = if (on) set + channelId else set - channelId
            PreferenceHelper.putStringSet(KEY_CHANNELS, next)
            schedule(context, next.isNotEmpty())
        }

        fun schedule(context: Context, enabled: Boolean = PreferenceHelper.getStringSet(KEY_CHANNELS, emptySet()).isNotEmpty()) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK); return
            }
            val req = PeriodicWorkRequestBuilder<TubioAutoDownloadWorker>(4, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                ).build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
