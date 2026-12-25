package com.github.libretube.services

import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.SubtitleConfiguration
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.SubscriptionHelper
import com.github.libretube.api.obj.Segment
import com.github.libretube.api.obj.Streams
import com.github.libretube.constants.CustomPlaybackException
import com.github.libretube.constants.IntentData
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.extensions.TAG
import com.github.libretube.extensions.parcelable
import com.github.libretube.extensions.setMetadata
import com.github.libretube.extensions.toastFromMainThread
import com.github.libretube.extensions.updateParameters
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.PlayerHelper.getSubtitleRoleFlags
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.player.SabrMediaSource
import com.github.libretube.player.manifest.SabrManifest
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.util.DeArrowUtil
import com.github.libretube.util.PlayingQueue
import com.github.libretube.util.YoutubeHlsPlaylistParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

/**
 * Loads the selected videos audio in background mode with a notification area.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
open class OnlinePlayerService : AbstractPlayerService() {
    override val isOfflinePlayer: Boolean = false

    // PlaylistId/ChannelId for autoplay
    private var playlistId: String? = null
    private var channelId: String? = null
    private var startTimestampSeconds: Long? = null

    /**
     * The response that gets when called the Api.
     */
    private var streams: Streams? = null

    private val scope = CoroutineScope(Dispatchers.Main)

    /*
    Current job that's loading a new video (the value is null if no video is loading at the moment).
     */
    private var fetchVideoInfoJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    if (!isTransitioning) playNextVideo(relatedStreams = streams?.relatedStreams)
                }
                Player.STATE_BUFFERING -> {}
            }
        }
    }

    /** VIBE: videos start by themselves now, so one opened by mistake must not stay in the history */
    override fun onReallyWatched() {
        if (!PlayerHelper.watchHistoryEnabled) return
        val entry = streams?.toStreamItem(videoId)?.toWatchHistoryEntry(exoPlayer?.currentPosition) ?: return
        scope.launch(Dispatchers.IO) { runCatching { UserDataRepositoryHelper.userDataRepository.addToWatchHistory(entry) } }
    }

    // ---------------- a live that stops comes back by itself ----------------
    private var liveTries = 0; private var liveOkSec = 0; private var liveStuck = 0L; private var liveJob: Job? = null
    /** every second of a live: is it moving? */
    private val liveTick = object : Runnable {
        override fun run() {
            val p = exoPlayer ?: return
            if (streams?.isLive != true || com.github.libretube.ui.tubio.TShorts.waiting) return
            handler.postDelayed(this, 1_000)
            val now = System.currentTimeMillis()
            if (!p.playWhenReady || liveJob?.isActive == true) { liveStuck = 0; return }
            if (p.isPlaying) { liveStuck = 0; if (++liveOkSec >= 60) liveTries = 0; return }
            if (p.playbackState == Player.STATE_BUFFERING) {
                if (liveStuck == 0L) { liveStuck = now; liveOkSec = 0; com.github.libretube.player.VLive.note("esperando") }
                else if (now - liveStuck > 24_000) liveAgain("parado ${(now - liveStuck) / 1000} s")
            }
        }
    }
    private val liveErrors = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_BUFFERING && streams?.isLive == true) com.github.libretube.player.VLiveLoad.patience = System.currentTimeMillis() + 15_000
        }
        override fun onPlayerError(error: PlaybackException) {
            if (streams?.isLive != true) return
            liveAgain(generateSequence<Throwable>(error) { c -> c.cause?.takeIf { it !== c } }.take(3).mapNotNull { it.message }.joinToString(" / "))
        }
    }
    /** asks YouTube for the live again and goes on; after three times without luck it says so, with "Tentar de novo" */
    private fun liveAgain(why: String) {
        if (liveJob?.isActive == true) return
        val id = videoId; liveStuck = 0; liveOkSec = 0
        com.github.libretube.player.VLive.note("religando ${liveTries + 1}: ${why.take(70)}")
        if (++liveTries > 3) { liveFailed(id, why); return }
        liveRetrying = true
        liveJob = scope.launch {
            kotlinx.coroutines.delay(longArrayOf(300, 3_000, 7_000)[liveTries - 1])
            // the phone itself has no connection (a tunnel, an elevator): waits for it, up to two minutes, without spending a try
            var gone = 0
            while (gone < 120 && !com.github.libretube.helpers.NetworkHelper.isNetworkAvailable(this@OnlinePlayerService)) { if (gone == 0) com.github.libretube.player.VLive.note("sem internet"); gone += 2; kotlinx.coroutines.delay(2_000) }
            if (gone in 1..119) liveTries = 1
            val r = scope.async(Dispatchers.IO) { runCatching { MediaServiceRepository.instance.getStreams(id) } }
            val s = kotlinx.coroutines.withTimeoutOrNull(30_000) { r.await() }?.getOrElse { com.github.libretube.player.VLive.note("sem resposta: ${it.message?.take(70)}"); null }
            if (videoId != id) return@launch
            if (s == null) { liveJob = null; liveAgain("YouTube não respondeu"); return@launch }
            if (!s.isLive) { liveRetrying = false; liveFailed(id, "terminou"); return@launch }
            streams = s; setStreamSource()
            // what was being played is behind already: always from the live moment
            exoPlayer?.apply { if (currentMediaItem?.liveConfiguration != null) seekToDefaultPosition(); prepare() }
            liveRetrying = false
        }
    }
    private fun liveFailed(id: String, why: String) {
        liveRetrying = false
        if (videoId != id) return
        handler.removeCallbacks(liveTick); exoPlayer?.stop()
        val x = PlaybackException("ao vivo parou: ${why.take(160)} | ${com.github.libretube.player.VLive.told()}", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, Bundle.EMPTY)
        sessions.forEach { it.setPlaybackException(x) }
    }

    override suspend fun onServiceCreated(args: Bundle) {
        val playerData = args.parcelable<PlayerData>(IntentData.playerData)
        if (playerData == null) {
            stopSelf()
            return
        }
        isAudioOnlyPlayer = args.getBoolean(IntentData.audioOnly)

        // get the intent arguments
        videoId = playerData.videoId!!
        playlistId = playerData.playlistId
        channelId = playerData.channelId
        startTimestampSeconds = playerData.timestamp

        if (!playerData.keepQueue) PlayingQueue.clear()

        exoPlayer?.addListener(playerListener)
        exoPlayer?.addListener(liveErrors)
        trackSelector?.updateParameters {
            setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, isAudioOnlyPlayer)
        }
    }

    override suspend fun startPlayback() {
        super.startPlayback()

        val timestampMs = startTimestampSeconds?.times(1000) ?: 0L
        startTimestampSeconds = null

        // stop any previous task for loading video info
        fetchVideoInfoJob?.cancelAndJoin()

        // start loading the video info while keeping a reference to the job
        // so that it can be canceled once a different video is loaded
        fetchVideoInfoJob = scope.launch {
            streams = withContext(Dispatchers.IO) {
                try {
                    MediaServiceRepository.instance.getStreams(videoId).let {
                        DeArrowUtil.deArrowStreams(it, videoId)
                    }
                } catch (e: Exception) {
                    Log.e(TAG(), e.stackTraceToString())

                    val message = e.localizedMessage.orEmpty()
                    val errorCode = when (e) {
                        is ContentNotAvailableException -> CustomPlaybackException.ERROR_CONTENT_NOT_AVAILABLE
                        else -> PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                    }
                    val exception = PlaybackException(
                        message,
                        null,
                        errorCode,
                        Bundle.EMPTY
                    )

                    withContext(Dispatchers.Main) {
                        sessions.forEach { it.setPlaybackException(exception) }
                    }

                    return@withContext null
                }
            } ?: return@launch

            streams?.toStreamItem(videoId)?.let {
                // save the current stream to the queue
                PlayingQueue.updateCurrent(it)

                if (!PlayingQueue.hasNext()) {
                    PlayingQueue.updateQueue(it, playlistId, channelId)
                }

                // update feed item with newer information, e.g. more up-to-date views
                SubscriptionHelper.submitFeedItemChange(it.toFeedItem())
            }

            launch {
                val segments = getSponsorBlockSegments()
                withContext(Dispatchers.Main) { setSponsorBlockSegments(segments) }
            }

            withContext(Dispatchers.Main) {
                setStreamSource()
                configurePlayer(timestampMs)
            }
        }

        fetchVideoInfoJob?.join()
        fetchVideoInfoJob = null
    }

    private fun configurePlayer(seekToPositionMs: Long) {
        // seek to the previous position if available
        // a live always opens at the live moment, never where it was left
        com.github.libretube.player.VLiveLoad.on = streams?.isLive == true
        handler.removeCallbacks(liveTick); if (streams?.isLive == true) handler.postDelayed(liveTick, 1_000)
        if (streams?.isLive == true) Unit
        else if (seekToPositionMs != 0L) {
            exoPlayer?.seekTo(seekToPositionMs)
        } else if (watchPositionsEnabled) {
            scope.launch(Dispatchers.IO) {
                UserDataRepositoryHelper.userDataRepository.getFromWatchHistory(videoId)?.metadata?.positionMillis?.let {
                    if (!DatabaseHelper.isVideoWatched(it, streams?.duration)) {
                        withContext(Dispatchers.Main) { exoPlayer?.seekTo(it) }
                    }
                }
            }
        }

        exoPlayer?.apply {
            // automatically start playback when using the audio player
            val hold = com.github.libretube.ui.tubio.TPlay.consumeHold()
            playWhenReady = isAudioOnlyPlayer || !hold
            prepare()
        }
    }

    private suspend fun getSponsorBlockSegments(): List<Segment> {
        if (com.github.libretube.ui.tubio.TDemo.on) return com.github.libretube.ui.tubio.TDemo.segments()
        return runCatching {
            MediaServiceRepository.instance.getSegments(
                videoId,
                com.github.libretube.util.VSkip.kinds.map { it.key } + "poi_highlight",
                listOf("skip", "mute", "full", "poi", "chapter")
            ).segments
        }.getOrElse { emptyList() }
    }

    override fun navigateVideo(videoId: String) {
        this.streams = null
        liveJob?.cancel(); liveJob = null; liveTries = 0; liveOkSec = 0; liveStuck = 0; liveRetrying = false; handler.removeCallbacks(liveTick)

        super.navigateVideo(videoId)
    }

    /**
     * Sets the [MediaItem] with the [streams] into the [exoPlayer]
     */
    private fun setStreamSource() {
        val streams = streams ?: return
        if (!com.github.libretube.player.VLive.can(streams)) com.github.libretube.player.VLive.end()

        when {
            // a live stream without a list: piece by piece
            com.github.libretube.player.VLive.can(streams) -> {
                com.github.libretube.player.VLive.begin(videoId, streams); com.github.libretube.player.VLive.reload = { setStreamSource(); exoPlayer?.apply { prepare(); play() } }; com.github.libretube.player.VLive.where = { exoPlayer?.currentPosition ?: 0L }
                val limit = com.github.libretube.player.VLive.lines.takeIf { it > 0 } ?: PlayerHelper.getDefaultResolution(this, false) ?: if (com.github.libretube.helpers.NetworkHelper.isNetworkMetered(this)) 720 else 1080
                // it kept stopping: a lighter picture before giving up
                val top = when { liveTries >= 3 -> minOf(limit, 360); liveTries == 2 -> minOf(limit, 480); else -> limit }
                exoPlayer?.setMediaSource(com.github.libretube.player.VLive.source(videoId, streams, createMediaItem("vibe-live://$videoId".toUri(), "video/mp4", streams), top))
                return
            }
            com.github.libretube.ui.tubio.TDemo.on -> {
                exoPlayer?.setMediaItem(createMediaItem("asset:///demo/v.mp4".toUri(), "video/mp4", streams).buildUpon()
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(if (streams.duration > 0) streams.duration * 1000 else androidx.media3.common.C.TIME_END_OF_SOURCE).build()).build())
                return
            }
            // SABR
            // skip SABR for livestreams, as the player impl has no support for it
            !streams.isLive && streams.serverAbrStreamingUrl != null && streams.videoPlaybackUstreamerConfig != null -> {
                val sabrMediaSourceFactory = SabrMediaSource.Factory(
                    SabrManifest(videoId, streams)
                )
                val mediaItem = createMediaItem(
                    streams.serverAbrStreamingUrl.toUri(),
                    "application/vnd.yt-ump",
                    streams
                )
                val mediaSource = sabrMediaSourceFactory.createMediaSource(mediaItem)
                val mediaSources = listOf<MediaSource>(mediaSource) + streams.subtitles.map {
                    val format = Format.Builder()
                        .setSampleMimeType(it.mimeType)
                        .setLanguage(it.code)
                        .setRoleFlags(getSubtitleRoleFlags(it))
                        .build()
                    val subtitleParserFactory = DefaultSubtitleParserFactory()
                    val extractorsFactory = ExtractorsFactory {
                        arrayOf(
                            SubtitleExtractor(
                                subtitleParserFactory.create(format), format
                            )
                        )
                    }
                    val progressiveMediaSourceFactory = ProgressiveMediaSource.Factory(
                        DefaultDataSource.Factory(this), extractorsFactory
                    ).setLoadOnlySelectedTracks(true)
                    try {
                        // `enableLazyLoadingWithSingleTrack` is private
                        val method =
                            ProgressiveMediaSource.Factory::class.java.getDeclaredMethod(
                                "enableLazyLoadingWithSingleTrack",
                                Int::class.java,
                                Format::class.java
                            )
                        method.isAccessible = true
                        method.invoke(
                            progressiveMediaSourceFactory, SubtitleExtractor.TRACK_ID,
                            format
                                .buildUpon()
                                .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES)
                                .setCodecs(format.sampleMimeType)
                                .setCueReplacementBehavior(
                                    subtitleParserFactory.getCueReplacementBehavior(
                                        format
                                    )
                                )
                                .build()
                        )
                    } catch (e: Exception) {
                        Log.w(
                            this::class.simpleName,
                            "failed to set subtitle lazy-loading: ${e.stackTrace}"
                        )
                    }
                    progressiveMediaSourceFactory.createMediaSource(MediaItem.fromUri(it.url!!))
                }.toList()

                exoPlayer?.setMediaSource(MergingMediaSource(*mediaSources.toTypedArray()))
                return
            }
            // DASH
            !streams.isLive && streams.videoStreams.any { it.url?.startsWith("sabr://") != true } -> {
                // only use the dash manifest generated by YT if either it's a livestream or no other source is available
                val dashUri =
                    if (streams.isLive && !streams.dash.isNullOrBlank()) {
                            streams.dash.toUri()
                    } else {
                        PlayerHelper.createDashSource(streams.copy(videoStreams = streams.videoStreams.filter {
                            it.url?.startsWith("sabr://") != true
                        }), this)
                    }

                val mediaItem = createMediaItem(dashUri, MimeTypes.APPLICATION_MPD, streams)
                exoPlayer?.setMediaItem(mediaItem)
            }
            // a live stream that only brought its own list
            streams.isLive && streams.hls == null && !streams.dash.isNullOrBlank() ->
                exoPlayer?.setMediaItem(createMediaItem(streams.dash.toUri(), MimeTypes.APPLICATION_MPD, streams))
            // HLS as last fallback
            streams.hls != null -> {
                val hlsMediaSourceFactory = HlsMediaSource.Factory(DefaultDataSource.Factory(this))
                    .setPlaylistParserFactory(YoutubeHlsPlaylistParser.Factory())

                val mediaItem = createMediaItem(
                    streams.hls.toUri(),
                    MimeTypes.APPLICATION_M3U8,
                    streams
                )
                val mediaSource = hlsMediaSourceFactory.createMediaSource(mediaItem)

                exoPlayer?.setMediaSource(mediaSource)
                return
            }
            // NO STREAM FOUND
            else -> {
                val message = ContextCompat.getString(this, R.string.unknown_error)
                val exception = PlaybackException(
                    message,
                    null,
                    PlaybackException.ERROR_CODE_UNSPECIFIED,
                    Bundle.EMPTY
                )
                sessions.forEach { it.setPlaybackException(exception) }
                return
            }
        }
    }

    private fun getSubtitleConfigs(): List<SubtitleConfiguration> = streams?.subtitles?.map {
        val roleFlags = getSubtitleRoleFlags(it)
        SubtitleConfiguration.Builder(it.url!!.toUri())
            .setRoleFlags(roleFlags)
            .setLanguage(it.code)
            .setMimeType(it.mimeType).build()
    }.orEmpty()

    private fun createMediaItem(uri: Uri, mimeType: String, streams: Streams) =
        MediaItem.Builder()
            .setUri(uri)
            .setMimeType(mimeType)
            .setSubtitleConfigurations(getSubtitleConfigs())
            .setMetadata(streams, videoId)
            // a list (HLS/DASH) also keeps some distance from the live moment
            .apply { if (streams.isLive && uri.scheme != "vibe-live") setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(22_000).build()) }
            .build()

    override fun onDestroy() { com.github.libretube.player.VLive.end(); liveJob?.cancel(); handler.removeCallbacks(liveTick); liveRetrying = false; super.onDestroy() }

    companion object {
        /** the live is being put back on its feet: the screen shows that it is loading, not an error */
        @Volatile var liveRetrying = false
    }
}
