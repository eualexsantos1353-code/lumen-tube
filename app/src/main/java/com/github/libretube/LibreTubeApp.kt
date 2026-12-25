package com.github.libretube

import kotlinx.coroutines.launch
import android.app.Application
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NewPipeExtractorInstance
import com.github.libretube.helpers.NotificationHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.ShortcutHelper
import com.github.libretube.util.ExceptionHandler

class LibreTubeApp : Application() {
    // on the TV each person has everything apart: account, history, queue and settings (see VPeople)
    override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences = super.getSharedPreferences(if (BuildConfig.TV && name != com.github.libretube.helpers.VPeople.FILE) name + com.github.libretube.helpers.VPeople.mark(this) else name, mode)
    override fun getDatabasePath(name: String): java.io.File = super.getDatabasePath(if (BuildConfig.TV && !name.startsWith("/") && !name.startsWith("androidx.")) com.github.libretube.helpers.VPeople.mark(this) + name else name)
    override fun getFilesDir(): java.io.File = super.getFilesDir().let { d -> if (!BuildConfig.TV || com.github.libretube.helpers.VPeople.mark(this).isEmpty()) d else java.io.File(d, com.github.libretube.helpers.VPeople.mark(this)).apply { mkdirs() } }

    override fun onCreate() {
        super.onCreate()
        instance = this

        /**
         * Initialize the needed notification channels for DownloadService and BackgroundMode
         */
        initializeNotificationChannels()

        /**
         * Initialize the [PreferenceHelper]
         */
        PreferenceHelper.initialize(applicationContext)
        com.github.libretube.ui.tubio.T.load()
        com.github.libretube.music.VBlue.start()
        PreferenceHelper.migrate()

        /**
         * Set the api and the auth api url
         */
        com.github.libretube.helpers.VOff.install()
        ImageHelper.initializeImageLoader(this)

        /**
         * Initialize the notification listener in the background
         */
        NotificationHelper.enqueueWork(
            context = this,
            existingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP
        )
        // LUMEN TUBIO: favorite channels' auto download (only scheduled when there is a favorite)
        if (!BuildConfig.TV) { com.github.libretube.workers.TubioAutoDownloadWorker.schedule(this); com.github.libretube.music.VNews.schedule(this) }
        com.github.libretube.ui.tubio.TState.scope.launch { kotlinx.coroutines.delay(6000); runCatching { com.github.libretube.music.VClean.run() } }
        // Início always opens on "Tudo": a category picked days ago must not take the place of the recommendations
        PreferenceHelper.putString("tubio_home_tab", "")
        // get the TV player script ready in the background, so that playing with the account starts quickly
        com.github.libretube.helpers.TubioAccount.warmUpPlayback()

        /**
         * Handler for uncaught exceptions
         */
        val defaultExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        val exceptionHandler = ExceptionHandler(defaultExceptionHandler)
        Thread.setDefaultUncaughtExceptionHandler(exceptionHandler)

        /**
         * Dynamically create App Shortcuts
         */
        if (!BuildConfig.TV) ShortcutHelper.createShortcuts(this)

        NewPipeExtractorInstance.init()
    }

    /**
     * Initializes the required notification channels for the app.
     */
    private fun initializeNotificationChannels() {
        val downloadChannel = NotificationChannelCompat.Builder(
            PLAYLIST_DOWNLOAD_ENQUEUE_CHANNEL_NAME,
            NotificationManagerCompat.IMPORTANCE_LOW
        )
            .setName(getString(R.string.download_playlist))
            .setDescription(getString(R.string.enqueue_playlist_description))
            .build()
        val playlistDownloadEnqueueChannel = NotificationChannelCompat.Builder(
            DOWNLOAD_CHANNEL_NAME,
            NotificationManagerCompat.IMPORTANCE_LOW
        )
            .setName(getString(R.string.download_channel_name))
            .setDescription(getString(R.string.download_channel_description))
            .build()
        val playerChannel = NotificationChannelCompat.Builder(
            PLAYER_CHANNEL_NAME,
            NotificationManagerCompat.IMPORTANCE_LOW
        )
            .setName(getString(R.string.player_channel_name))
            .setDescription(getString(R.string.player_channel_description))
            .build()
        val pushChannel = NotificationChannelCompat.Builder(
            PUSH_CHANNEL_NAME,
            NotificationManagerCompat.IMPORTANCE_DEFAULT
        )
            .setName(getString(R.string.push_channel_name))
            .setDescription(getString(R.string.push_channel_description))
            .build()

        val notificationManager = NotificationManagerCompat.from(this)
        notificationManager.createNotificationChannelsCompat(
            listOf(
                downloadChannel,
                playlistDownloadEnqueueChannel,
                pushChannel,
                playerChannel
            )
        )
    }

    companion object {
        lateinit var instance: LibreTubeApp

        const val DOWNLOAD_CHANNEL_NAME = "download_service"
        const val PLAYLIST_DOWNLOAD_ENQUEUE_CHANNEL_NAME = "playlist_download_enqueue"
        const val PLAYER_CHANNEL_NAME = "player_mode"
        const val PUSH_CHANNEL_NAME = "notification_worker"
    }
}
