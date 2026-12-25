package com.github.libretube.ui.fragments

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.trackPipAnimationHintView
import androidx.constraintlayout.motion.widget.MotionLayout
import androidx.constraintlayout.motion.widget.TransitionAdapter
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.os.postDelayed
import androidx.core.view.WindowCompat
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.commit
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.libretube.R
import com.github.libretube.api.JsonHelper
import com.github.libretube.api.obj.ChapterSegment
import com.github.libretube.api.obj.Segment
import com.github.libretube.api.obj.Streams
import com.github.libretube.compat.PictureInPictureCompat
import com.github.libretube.compat.PictureInPictureParamsCompat
import com.github.libretube.constants.CustomPlaybackException
import com.github.libretube.constants.IntentData
import com.github.libretube.databinding.FragmentPlayerBinding
import com.github.libretube.db.DatabaseHolder
import com.github.libretube.enums.FileType
import com.github.libretube.enums.PlayerCommand
import com.github.libretube.enums.PlayerEvent
import com.github.libretube.enums.SbSkipOptions
import com.github.libretube.enums.ShareObjectType
import com.github.libretube.extensions.formatShort
import com.github.libretube.extensions.parcelable
import com.github.libretube.extensions.serializableExtra
import com.github.libretube.extensions.toID
import com.github.libretube.extensions.togglePlayPauseState
import com.github.libretube.extensions.updateIfChanged
import com.github.libretube.helpers.BackgroundHelper
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.PlayerHelper.getCurrentSegment
import com.github.libretube.helpers.ShareHelper
import com.github.libretube.helpers.ThemeHelper
import com.github.libretube.helpers.WindowHelper
import com.github.libretube.obj.ShareData
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.services.AbstractPlayerService
import com.github.libretube.services.OfflinePlayerService
import com.github.libretube.services.OnlinePlayerService
import com.github.libretube.ui.activities.AbstractPlayerHostActivity
import com.github.libretube.ui.activities.NoInternetActivity
import com.github.libretube.ui.adapters.VideoCardsAdapter
import com.github.libretube.ui.base.BaseActivity
import com.github.libretube.ui.dialogs.AddToPlaylistDialog
import com.github.libretube.ui.dialogs.PlayOfflineDialog
import com.github.libretube.ui.extensions.animateDown
import com.github.libretube.ui.extensions.getSystemInsets
import com.github.libretube.ui.extensions.setOnBackPressed
import com.github.libretube.ui.extensions.setupSubscriptionButton
import com.github.libretube.ui.interfaces.CustomPlayerCallback
import com.github.libretube.ui.interfaces.TimeFrameReceiver
import com.github.libretube.ui.listeners.SeekbarPreviewListener
import com.github.libretube.ui.models.ChaptersViewModel
import com.github.libretube.ui.models.CommentsViewModel
import com.github.libretube.ui.models.CommonPlayerViewModel
import com.github.libretube.ui.models.PlayerViewModel
import com.github.libretube.ui.sheets.CommentsSheet
import com.github.libretube.ui.tubio.T
import com.github.libretube.ui.tubio.TIconDrawable
import com.github.libretube.ui.tubio.tToast
import com.github.libretube.util.OfflineTimeFrameReceiver
import com.github.libretube.util.OnlineTimeFrameReceiver
import com.github.libretube.util.PlayingQueue
import com.github.libretube.util.TextUtils
import com.github.libretube.util.TextUtils.toTimeInSeconds
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.io.path.exists
import kotlin.math.absoluteValue


@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerFragment : Fragment(R.layout.fragment_player), CustomPlayerCallback {
    private var _binding: FragmentPlayerBinding? = null
    val binding get() = _binding!!

    private val playerControlsBinding get() = binding.player.binding
    private val playerBackgroundBinding get() = binding.player.backgroundBinding

    private val commonPlayerViewModel: CommonPlayerViewModel by activityViewModels()
    private val viewModel: PlayerViewModel by viewModels()
    private val commentsViewModel: CommentsViewModel by activityViewModels()
    private val chaptersViewModel: ChaptersViewModel by activityViewModels()
    private lateinit var playerController: MediaController

    // Video information passed by the intent
    private lateinit var videoId: String
    private var playlistId: String? = null
    private var channelId: String? = null
    var isOffline: Boolean = false
        private set

    // data and objects stored for the player
    private lateinit var streams: Streams

    private val handler = Handler(Looper.getMainLooper())

    private var seekBarPreviewListener: SeekbarPreviewListener? = null

    // True when the video was closed through the close button on PiP mode
    private var closedVideo = false
    // the headphones of the little window: only the sound, until the app is opened again
    private var soundOnly = false

    private var autoPlayCountdownEnabled = true

    /**
     * The orientation of the `fragment_player.xml` that's currently used
     * This is needed in order to figure out if the current layout is the landscape one or not.
     */
    private var playerLayoutOrientation = Int.MIN_VALUE

    // Activity that's active during PiP, can be used for controlling its lifecycle.
    private var pipActivity: Activity? = null

    // check if pip is entered via the dedicated button
    private var isEnteringPiPMode = false

    private val baseActivity get() = activity as AbstractPlayerHostActivity
    private val windowInsetsControllerCompat
        get() = WindowCompat
            .getInsetsController(requireActivity().window, requireActivity().window.decorView)

    private val fullscreenDialog by lazy {
        object : Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Deprecated("Deprecated in Java", ReplaceWith("onbackpressedispatcher and callback"))
            override fun onBackPressed() {
                if (_binding?.player?.lockHolds() == true) return
                if (shorts != null) leaveShorts() else unsetFullscreen()
            }

            override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
                if (_binding?.player?.onKeyUp(keyCode, event) == true) {
                    return true
                }

                return super.onKeyUp(keyCode, event)
            }
        }
    }

    /**
     * Receiver for all actions in the PiP mode
     */
    private val playerActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!::playerController.isInitialized) return
            val event = intent.serializableExtra<PlayerEvent>(PlayerHelper.CONTROL_TYPE) ?: return

            if (PlayerHelper.handlePlayerAction(playerController, event)) return

            when (event) {
                PlayerEvent.Next -> {
                    PlayingQueue.getNext()?.let { playVideo(it) }
                }

                PlayerEvent.Prev -> {
                    PlayingQueue.getPrev()?.let { playVideo(it) }
                }

                PlayerEvent.Background -> {
                    // VIBE: the same player goes on, only without the picture; opening the app brings the video back at the same point
                    soundOnly = true
                    setAutoPlayCountdownEnabled(false)
                    setVideoTrackTypeDisabled(true)
                    (pipActivity ?: activity)?.moveTaskToBack(true)
                    pipActivity = null
                }

                else -> Unit
            }
        }
    }

    private var bufferingTimeoutTask: Runnable? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            PictureInPictureCompat.setPictureInPictureParams(requireActivity(), pipParams)

            checkForSegments()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            super.onEvents(player, events)

            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED
                ) && _binding != null
            ) {
                updatePlayPauseButton()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // set the playback speed to one if having reached the end of a livestream
            if (playbackState == Player.STATE_BUFFERING && streams.isLive &&
                playerController.duration - playerController.currentPosition < 700
            ) {
                playerController.setPlaybackSpeed(1f)
            }

            // check if video has ended, next video is available and autoplay is enabled/the video is part of a played playlist.
            if (playbackState == Player.STATE_ENDED) {
                playerBackgroundBinding.sbSkipBtn.isGone = true
                // a Short starts over; the next one only comes with the finger
                if (shorts != null) { playerController.seekTo(0); playerController.play(); return }
                // a playlist goes on by itself, without asking
                if (com.github.libretube.ui.tubio.TSeq.next(videoId) != null && PlayerHelper.autoPlayEnabled && !playerController.currentTracks.isEmpty) { goNext(); return }

                // LUMEN TUBIO: "Próximo vídeo" sheet while the page is open; straight to the next one otherwise
                // if the current tracks are empty, the player is transitioning at the moment
                val isTransitioning = playerController.currentTracks.isEmpty
                if (!isTransitioning && askBeforeNext) {
                    val next = page.queueAfter(null).firstOrNull { !it.isLive }
                    if (PlayerHelper.autoPlayEnabled && next != null) openNextSheet(next)
                    else requireContext().tToast("Vídeo terminou")
                    binding.player.showControllerPermanently()
                } else if ((PlayingQueue.hasNext() || PlayerHelper.autoPlayEnabled) && autoPlayCountdownEnabled && !isTransitioning) {
                    if (PlayingQueue.hasNext() && commonPlayerViewModel.isFullscreen.value == true && !binding.player.isLocked) showAutoPlayCountdown() else goNext()
                } else {
                    binding.player.showControllerPermanently()
                }
            }

            // listen for the stop button in the notification
            if (playbackState == PlaybackState.STATE_STOPPED &&
                PictureInPictureCompat.isInPictureInPictureMode(requireActivity())
            ) {
                // finish PiP by finishing the activity
                activity?.finish()
            }

            // Buffering timeout after 10 Minutes
            if (playbackState == Player.STATE_BUFFERING) {
                if (bufferingTimeoutTask == null) {
                    bufferingTimeoutTask = Runnable {
                        playerController.pause()
                    }
                }

                handler.postDelayed(bufferingTimeoutTask!!, PlayerHelper.MAX_BUFFER_DELAY)
            } else {
                bufferingTimeoutTask?.let { handler.removeCallbacks(it) }
            }

            super.onPlaybackStateChanged(playbackState)
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            super.onMediaMetadataChanged(mediaMetadata)

            // JSON-encode as work-around for https://github.com/androidx/media/issues/564
            val maybeStreams: Streams? = mediaMetadata.extras?.getString(IntentData.streams)?.let {
                JsonHelper.json.decodeFromString(it)
            }
            maybeStreams?.let { streams ->
                this@PlayerFragment.streams = streams
                viewModel.segments.postValue(emptyList())
                updatePlayerView()
            }
        }

        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) {
            super.onPlaylistMetadataChanged(mediaMetadata)

            mediaMetadata.extras?.getString(IntentData.videoId)?.let {
                videoId = it
                if (_binding != null) playerBackgroundBinding.autoplayCountdown.cancelAndHideCountdown()

                // fix: if the fragment is recreated, play the current video, and not the initial one
                arguments?.run {
                    val playerData =
                        parcelable<PlayerData>(IntentData.playerData)!!.copy(videoId = videoId)
                    putParcelable(IntentData.playerData, playerData)
                }
            }

            // JSON-encode as work-around for https://github.com/androidx/media/issues/564
            val segments: List<Segment>? =
                mediaMetadata.extras?.getString(IntentData.segments)?.let {
                    JsonHelper.json.decodeFromString(it)
                }
            viewModel.segments.postValue(segments.orEmpty())
        }

        override fun onPlayerError(error: PlaybackException) {
            super.onPlayerError(error)
            if (_binding == null) return
            // a live on its way back: no notice, unless it really gives up
            if (com.github.libretube.services.OnlinePlayerService.liveRetrying) return
            binding.player.poster(null)
            if (onCover) showCover(false) // the reason is written on the player
            disableController()
            with (playerBackgroundBinding.errorNoticeLayout) {
                root.isVisible = true
                val why = generateSequence<Throwable>(error) { c -> c.cause?.takeIf { it !== c } }.take(4).mapNotNull { it.message }.joinToString(" | ")
                Log.e("Vibe", "video: ${why.replace(Regex("https?://\\S+"), "[link]").take(400)}")
                val said = com.github.libretube.helpers.VErr.video(why, page.current?.isLive == true)
                errorNoticeMessageText.text = said
                page.failed()
                // small in the corner there is no room for the notice: it goes in the white pill instead
                if (binding.playerMotionLayout.progress > 0.5f) requireContext().tToast(said)
                errorNoticeRetryButton.isVisible = true; errorNoticeRetryButton.text = "Tentar de novo"
                // held: the reason goes to the clipboard, never to the screen
                errorNoticeRetryButton.setOnLongClickListener { b ->
                    val code = error.errorCodeName
                    (b.context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Vibe", com.github.libretube.helpers.VErr.report("$code | $why", videoId)))
                    b.context.tToast("Motivo copiado. É só colar na conversa"); true
                }
            }
        }
    }

    private val mediaControllerListener = object: MediaController.Listener {
        override fun onCustomCommand(
            controller: MediaController,
            command: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (command.customAction) {
                AbstractPlayerService.ON_NAVIGATE_VIDEO_ACTION_CALLBACK -> {
                    playerBackgroundBinding.errorNoticeLayout.root.isGone = true
                    playerBackgroundBinding.errorNoticeLayout.errorNoticeMessageText.text = ""
                    toggleVideoInfoVisibility(false)
                    disableController()
                }
            }
            return super.onCustomCommand(controller, command, args)
        }
    }

    private val lockedOrientations = listOf(
        ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    )

    private var screenshotBitmap: Bitmap? = null
    private val openScreenshotFile =
        registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            if (uri == null) {
                screenshotBitmap = null
                return@registerForActivityResult
            }

            CoroutineScope(Dispatchers.IO).launch {
                context?.contentResolver?.openOutputStream(uri)?.use { outputStream ->
                    screenshotBitmap?.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                }
                screenshotBitmap = null

                withContext(Dispatchers.Main) {
                    Snackbar.make(
                        requireView(),
                        R.string.screenshot_saved,
                        2500
                    ).apply {
                        setAction(R.string.share) {
                            startActivity(Intent.createChooser(with(Intent()) {
                                setAction(Intent.ACTION_SEND)
                                setType("image/png")
                                putExtra(Intent.EXTRA_STREAM, uri)
                            }, null))
                        }
                        show()
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // broadcast receiver for PiP actions
        ContextCompat.registerReceiver(
            requireContext(),
            playerActionReceiver,
            IntentFilter(PlayerHelper.getIntentActionName(requireContext())),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = FragmentPlayerBinding.bind(view)
        super.onViewCreated(view, savedInstanceState)

        // LUMEN TUBIO: cover + details of the prototype
        listOf(binding.playerScrollView, binding.tubioCoverScroll).forEach { it.foreground = com.github.libretube.music.Veil(it) }
        page = com.github.libretube.ui.tubio.TVideoScreen(requireContext(), viewLifecycleOwner.lifecycleScope, pageHost)

        // manually apply additional padding for edge-to-edge compatibility
        // (when Android rebuilds the app after a while away, the bars are only known a moment later)
        applyInsets()
        if (activity?.getSystemInsets() == null) binding.root.post { if (_binding != null) applyInsets() }
        val playerData = requireArguments().parcelable<PlayerData>(IntentData.playerData)!!
        playerData.videoId?.let { videoId = it }
        isOffline = playerData.isOffline
        playlistId = playerData.playlistId
        channelId = playerData.channelId

        // remember if playback already started once and only restart playback if that's the first run
        val createNewSession = !requireArguments().getBoolean(IntentData.alreadyStarted)
        requireArguments().putBoolean(IntentData.alreadyStarted, true)

        com.github.libretube.ui.tubio.TState.changed.observe(viewLifecycleOwner) { page.sync() }
        com.github.libretube.ui.tubio.TState.refresh()
        page.preview(videoIdOrNull(playerData), com.github.libretube.ui.tubio.TPlay.item)
        showCover(false)
        if (createNewSession && !com.github.libretube.ui.tubio.TShorts.waiting) binding.player.poster(page.current?.thumbnail)
        handler.post(pageTick)
        binding.playerMotionLayout.viewTreeObserver.addOnPreDrawListener(playerLayoutCheck)

        changeOrientationMode()

        playerLayoutOrientation = resources.configuration.orientation

        initializeTransitionLayout()
        initializeOnClickActions()

        if (PlayerHelper.autoFullscreenEnabled && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            setFullscreen()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                requireActivity().trackPipAnimationHintView(binding.player)
            }
        }

        binding.player.onQueue = { page.queueAfter(null).firstOrNull()?.let { openNextSheet(it) } ?: requireContext().tToast("Não tem próximo vídeo na fila") }
        binding.player.onTv = { pageHost.sendToTv() }

        chaptersViewModel.chaptersLiveData.observe(viewLifecycleOwner) {
            binding.player.setCurrentChapterName()
            playerControlsBinding.exoProgress.setChapters(it.orEmpty())
        }

        viewModel.segments.observe(viewLifecycleOwner) { segments ->
            playerControlsBinding.exoProgress.setSegments(segments)
            playerControlsBinding.sbToggle.isGone = true
            getHighlight(segments)?.let {
                lifecycleScope.launch(Dispatchers.IO) { initializeHighlight(it) }
            }
        }

        val localDownloadVersion = if (!isOffline && createNewSession) {
            runBlocking(Dispatchers.IO) {
                DatabaseHolder.Database.downloadDao().findById(videoId)
            }
        } else null
        // LUMEN TUBIO: a finished download plays from the phone, without asking
        if (!com.github.libretube.ui.tubio.TShorts.waiting && localDownloadVersion != null && localDownloadVersion.downloadItems.isNotEmpty() && localDownloadVersion.downloadItems.all { it.isFinished }) {
            isOffline = true
        }
        attachToPlayerService(if (isOffline) playerData.copy(isOffline = true) else playerData, createNewSession)

        val onBackPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (_binding?.player?.lockHolds() == true) return
                if (commonPlayerViewModel.isFullscreen.value == true) unsetFullscreen()
                else goBack()
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (!onCover && _binding?.player?.isLocked != true) binding.playerMotionLayout.progress = backEvent.progress
            }

            override fun handleOnBackCancelled() {
                if (!onCover) binding.playerMotionLayout.transitionToStart()
            }
        }
        setOnBackPressed(onBackPressedCallback)

        commonPlayerViewModel.isMiniPlayerVisible.observe(viewLifecycleOwner) { isMiniPlayerVisible ->
            // re-add the callback on top of the back pressed dispatcher listeners stack,
            // so that it's the first one to become called while the full player is visible
            if (!isMiniPlayerVisible) {
                onBackPressedCallback.remove()
                setOnBackPressed(onBackPressedCallback)
            }

            // if the player is minimized, the fragment behind the player should handle the event
            onBackPressedCallback.isEnabled = isMiniPlayerVisible != true
        }

        toggleVideoInfoVisibility(false)
        if (createNewSession) enterShorts()
    }

    private var insetTop = -1
    private fun applyInsets() {
        activity?.getSystemInsets()?.let { systemBars ->
            page.setInsets(systemBars.top, systemBars.bottom)
            binding.tubioCoverScrim.apply {
                layoutParams = layoutParams.apply { height = systemBars.top + (6 * resources.displayMetrics.density).toInt() }
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(T.bg(0xF5), T.bg(0xE6), T.bg(0xB0), T.bg(0)))
            }
            // the cover itself stays clean: it only shows up once the title is reaching the top
            binding.tubioCoverScroll.setOnScrollChangeListener { _, _, y, _, _ ->
                val from = page.coverHeight * 0.45f
                _binding?.tubioCoverScrim?.alpha = ((y - from) / (page.coverHeight * 0.2f)).coerceIn(0f, 1f)
            }
            with(binding.playerMotionLayout) {
                setPadding(
                    paddingLeft,
                    paddingTop - insetTop.coerceAtLeast(0) + systemBars.top,
                    paddingRight,
                    paddingBottom
                )
            }
            insetTop = systemBars.top
        }
    }

    private fun attachToPlayerService(playerData: PlayerData, startNewSession: Boolean) {
        val (serviceClass, args) = if (isOffline) {
            val isNoInternet = activity is NoInternetActivity

            OfflinePlayerService::class.java to bundleOf(
                IntentData.playerData to playerData
                    .copy(downloadTab = playerData.downloadTab ?: DownloadTab.VIDEO),
                IntentData.noInternet to isNoInternet
            )
        } else {
            OnlinePlayerService::class.java to bundleOf(
                IntentData.playerData to playerData,
                IntentData.audioOnly to false
            )
        }

        BackgroundHelper.startMediaService(
            requireContext(),
            serviceClass,
            if (startNewSession) args else Bundle.EMPTY,
            mediaControllerListener
        ) {
            if (_binding == null) {
                // closed before it was ready: "playerController" doesn't exist yet, only the one that just arrived
                it.sendCustomCommand(
                    AbstractPlayerService.stopServiceCommand,
                    Bundle.EMPTY
                )
                it.release()
                return@startMediaService
            }

            playerController = it
            playerController.addListener(playerListener)
            connectToPlayerView(playerController)
            updatePlayPauseButton()
            playerBackgroundBinding.errorNoticeLayout.errorNoticeRetryButton.setOnClickListener {
                playerController.sendCustomCommand(
                    AbstractPlayerService.reloadVideoActionCommand,
                    Bundle.EMPTY
                )
            }

            if (!startNewSession) {
                // JSON-encode as work-around for https://github.com/androidx/media/issues/564
                val streams: Streams? =
                    playerController.mediaMetadata.extras?.getString(IntentData.streams)
                        ?.let { json ->
                            JsonHelper.json.decodeFromString(json)
                        }

                // reload the streams data and playback, metadata apparently no longer exists
                if (streams == null) {
                    playVideo(videoId)
                    return@startMediaService
                }

                this.streams = streams
                updatePlayerView()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initializeTransitionLayout() {
        baseActivity.setPlayerContainerProgress(0f)

        var transitionStartId = 0
        var transitionEndId = 0

        binding.playerMotionLayout.addTransitionListener(object : TransitionAdapter() {
            override fun onTransitionChange(
                motionLayout: MotionLayout?,
                startId: Int,
                endId: Int,
                progress: Float,
            ) {
                if (_binding == null) return

                baseActivity.setPlayerContainerProgress(progress.absoluteValue)
                disableController()
                styleMini(progress > 0.5f)
                commonPlayerViewModel.setSheetExpand(false)
                transitionEndId = endId
                transitionStartId = startId
            }

            override fun onTransitionCompleted(motionLayout: MotionLayout?, currentId: Int) {
                if (_binding == null) return

                styleMini(currentId == transitionEndId)
                arguments?.putBoolean(KEY_MINI, currentId == transitionEndId)
                if (currentId == transitionStartId) {
                    commonPlayerViewModel.isMiniPlayerVisible.value = false
                    // re-enable captions
                    binding.player.updateCurrentSubtitle(viewModel.currentCaptionId)
                    if (!playerBackgroundBinding.errorNoticeLayout.root.isVisible) {
                        binding.player.useController = shorts == null
                    }
                    playerBackgroundBinding.errorNoticeLayout.errorNoticeMessageText
                        .isVisible = true
                    playerBackgroundBinding.errorNoticeLayout.errorNoticeRetryButton
                        .isVisible = true
                    commonPlayerViewModel.setSheetExpand(true)
                    baseActivity.setPlayerContainerProgress(0f)
                    changeOrientationMode()

                    // clear search bar focus to avoid keyboard popups
                    baseActivity.clearSearchViewFocus()
                } else if (currentId == transitionEndId) {
                    commonPlayerViewModel.isMiniPlayerVisible.value = true
                    // disable captions temporarily
                    binding.player.updateCurrentSubtitle(null)
                    disableController()
                    commonPlayerViewModel.setSheetExpand(null)
                    playerBackgroundBinding.sbSkipBtn.isGone = true
                    playerBackgroundBinding.errorNoticeLayout.errorNoticeMessageText.isGone = true
                    playerBackgroundBinding.errorNoticeLayout.errorNoticeRetryButton.isGone = true

                    baseActivity.setPlayerContainerProgress(1f)
                    baseActivity.requestOrientationChange()
                }

                updateMaxSheetHeight()
                refitVideoSoon()
            }
        })

        binding.playerMotionLayout
            .addSwipeDownListener {
                if (commonPlayerViewModel.isMiniPlayerVisible.value == true) {
                    closeMiniPlayer()
                }
            }

        // the place of the player is kept by us: the layout restoring itself left the small one behind the bar
        binding.playerMotionLayout.isSaveEnabled = false
        binding.playerMotionLayout.progress = 1F
        if (requireArguments().getBoolean(KEY_MINI)) binding.root.post {
            if (_binding == null) return@post
            styleMini(true)
            disableController()
            commonPlayerViewModel.isMiniPlayerVisible.value = true
            commonPlayerViewModel.setSheetExpand(null)
            baseActivity.setPlayerContainerProgress(1f)
        } else binding.playerMotionLayout.transitionToStart()

        val activity = requireActivity()
        PictureInPictureCompat.setPictureInPictureParams(activity, pipParams)
    }

    val isMini get() = arguments?.getBoolean(KEY_MINI) == true
    private var miniStyle: Boolean? = null

    /** the small player is a rounded dark card floating over the bar */
    private fun styleMini(small: Boolean) {
        val b = _binding ?: return
        if (miniStyle == small) return
        miniStyle = small
        b.mainContainer.background = if (small) com.github.libretube.ui.tubio.shape(T.PANEL, 20 * resources.displayMetrics.density, 1.coerceAtLeast(resources.displayMetrics.density.toInt()), T.LINE)
            else android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK)
        b.root.setBackgroundColor(if (small) android.graphics.Color.TRANSPARENT else T.BG)
        b.miniChannel.text = b.miniChannel.text.ifEmpty { com.github.libretube.ui.tubio.TFmt.channel(page.current ?: return) }
        if (b.titleTextView.text.isEmpty()) b.titleTextView.text = page.current?.title
    }

    private fun closeMiniPlayer() {
        binding
            .playerMotionLayout
            .animateDown(
                duration = 300L,
                dy = 500F,
                onEnd = ::killPlayerFragment
            )
    }

    // actions that don't depend on video information
    private fun initializeOnClickActions() {
        binding.closeImageView.setImageDrawable(TIconDrawable(requireContext(), "next", 25f, T.TXT))
        binding.closeImageView.setOnClickListener {
            if (page.queueAfter(null).isNotEmpty() || PlayingQueue.hasNext()) goNext() else requireContext().tToast("Não tem próximo vídeo na fila")
        }
        binding.closeImageView.scaleType = android.widget.ImageView.ScaleType.CENTER
        binding.playImageView.scaleType = android.widget.ImageView.ScaleType.CENTER
        // the arrow leaves the full screen, and on the page it makes the video small (dragging that one down closes it)
        playerControlsBinding.closeImageButton.setOnClickListener {
            if (commonPlayerViewModel.isFullscreen.value == true) unsetFullscreen() else goBack()
        }

        binding.playImageView.setOnClickListener {
            if (::playerController.isInitialized) playerController.togglePlayPauseState()
        }

        activity?.supportFragmentManager
            ?.setFragmentResultListener(
                CommentsSheet.HANDLE_LINK_REQUEST_KEY,
                viewLifecycleOwner
            ) { _, bundle ->
                bundle.getString(IntentData.url)?.let { handleLink(it) }
            }

        playerControlsBinding.skipPrev.setOnClickListener {
            PlayingQueue.getPrev()?.let { prev -> playVideo(prev) }
        }

        playerControlsBinding.skipNext.setOnClickListener {
            PlayingQueue.getNext()?.let { next -> playVideo(next) }
        }

    }

    // ---------------- LUMEN TUBIO: video page ----------------
    private lateinit var page: com.github.libretube.ui.tubio.TVideoScreen
    private var onCover = false
    /** the video whose page and picture have already arrived; another one is still on its way */
    private var loadedId: String? = null
    private val loading get() = !::streams.isInitialized || !::videoId.isInitialized || loadedId != videoId
    private var nextSheet: com.github.libretube.ui.tubio.TNextSheet? = null

    private fun videoIdOrNull(d: PlayerData) = d.videoId ?: ""

    private fun showCover(on: Boolean) {
        val b = _binding ?: return
        onCover = on
        page.showCover(on, b.tubioCoverHost, b.tubioWatchHost)
        b.tubioCoverScroll.isVisible = on
        b.tubioCoverScrim.isVisible = on
        if (on) b.tubioCoverScroll.scrollTo(0, 0) else b.playerScrollView.scrollTo(0, 0)
        // black behind the status bar while the player is open; nothing while it is small
        b.root.setBackgroundColor(if (on || b.playerMotionLayout.progress < 0.5f) T.BG else android.graphics.Color.TRANSPARENT)
    }

    /** back: minimize what is playing; a cover that was never started just closes */
    private fun goBack() { if (onCover) killPlayerFragment() else minimize() }

    /** a video that comes back small (see MainActivity.bringBack) */
    fun comeSmall() { if (_binding != null && binding.playerMotionLayout.progress < 1f) minimize() }
    fun minimize() {
        if (_binding == null) return
        if (onCover) { killPlayerFragment(); return }
        binding.playerMotionLayout.setTransitionDuration(250)
        binding.playerMotionLayout.transitionToEnd()
        baseActivity.minimizePlayerContainerLayout()
        baseActivity.requestOrientationChange()
    }

    private val askBeforeNext: Boolean
        get() = _binding != null && commonPlayerViewModel.isMiniPlayerVisible.value != true &&
            commonPlayerViewModel.isFullscreen.value != true && isResumed &&
            !PictureInPictureCompat.isInPictureInPictureMode(requireActivity())

    private fun openNextSheet(item: com.github.libretube.api.obj.StreamItem) {
        nextSheet?.dismissNow()
        nextSheet = com.github.libretube.ui.tubio.TNextSheet(requireContext(), { page.queueAfter(it.url?.toID()) }) { next ->
            com.github.libretube.ui.tubio.TPlay.item = next
            com.github.libretube.ui.tubio.TPlay.release()
            next.url?.toID()?.let { id -> showCover(false); page.preview(id, next); playOther(id) }
        }.open(item)
    }

    private fun goNext() {
        val next = PlayingQueue.getNext() ?: page.queueAfter(null).firstOrNull { !it.isLive }?.url?.toID()
        if (next != null) {
            com.github.libretube.ui.tubio.TSeq.after(videoId).firstOrNull { it.url?.toID() == next }?.let { page.preview(next, it) }
            playOther(next)
        }
    }

    // ---------------- LUMEN TUBIO: Shorts ----------------
    private var shorts: com.github.libretube.ui.tubio.TShortsView? = null

    /** the tall screen lives in the same full screen window as the video, over it */
    private fun enterShorts() {
        val start = com.github.libretube.ui.tubio.TShorts.take() ?: return
        val view = com.github.libretube.ui.tubio.TShortsView(requireActivity(), start, object : com.github.libretube.ui.tubio.TShortsView.Host {
            override fun play(item: com.github.libretube.api.obj.StreamItem) {
                val id = item.url?.toID() ?: return
                if (id == videoId || !::playerController.isInitialized) return
                com.github.libretube.ui.tubio.TPlay.release()
                playVideo(id)
            }
            override fun pause() { if (::playerController.isInitialized) playerController.pause() }
            override fun toggle() { if (::playerController.isInitialized) playerController.togglePlayPauseState() }
            override fun state(): com.github.libretube.ui.tubio.TShortsView.Now? {
                if (_binding == null || !::playerController.isInitialized || !playerController.isConnected) return null
                val size = playerController.videoSize
                return com.github.libretube.ui.tubio.TShortsView.Now(videoId, playerController.isPlaying, playerController.playWhenReady,
                    playerController.currentPosition, playerController.duration, size.width, size.height,
                    playerController.playerError != null)
            }
            override fun fill(on: Boolean) {
                val mode = if (on) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                if (binding.player.resizeMode != mode) binding.player.resizeMode = mode
            }
            override fun leave() = leaveShorts()
            override fun share(item: com.github.libretube.api.obj.StreamItem) = ShareHelper.shareLink(childFragmentManager, requireContext(), item.url.orEmpty().toID(),
                ShareObjectType.VIDEO, ShareData(title = item.title, previewImageUrl = item.thumbnail))
        })
        shorts = view
        binding.player.keepResizeChoice = false
        showCover(false)
        if (commonPlayerViewModel.isFullscreen.value != true) setFullscreen()
        baseActivity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        disableController()
        fullscreenDialog.addContentView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        view.start()
    }

    private fun leaveShorts() {
        val view = shorts ?: return
        shorts = null
        view.stop()
        (view.parent as? ViewGroup)?.removeView(view)
        if (_binding == null) return
        if (::playerController.isInitialized) playerController.pause()
        // the page under it is not shown on the way out
        binding.root.alpha = 0f
        unsetFullscreen()
        killPlayerFragment()
    }

    /** a downloaded video runs in the offline player, which can't open an online one: start over in that case */
    private fun playOther(id: String) {
        // online after online, or downloaded after downloaded: the same player goes on, also with the screen off or in another app
        if (!isOffline || id in com.github.libretube.ui.tubio.TState.downloaded) { playVideo(id); return }
        val act = baseActivity
        // Android doesn't allow changing the screen while the app is hidden: the next one opens when the user comes back
        act.lifecycleScope.launch {
            act.withStarted { if (isAdded) act.supportFragmentManager.commit { remove(this@PlayerFragment) } }
            kotlinx.coroutines.delay(150)
            act.withStarted { if (!act.isFinishing) { com.github.libretube.ui.tubio.TPlay.startNext(); NavigationHelper.navigateVideo(act, PlayerData(videoId = id)) } }
        }
    }

    /** same reason as TScroll: the player's own buttons need their layout even when the MotionLayout ignores the request */
    private fun layoutPlayerIfNeeded() {
        val p = _binding?.player ?: return
        if (p.isLayoutRequested && p.width > 0 && !p.isInLayout && p.parent === binding.playerMotionLayout) {
            p.measure(View.MeasureSpec.makeMeasureSpec(p.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(p.height, View.MeasureSpec.EXACTLY))
            p.layout(p.left, p.top, p.right, p.bottom)
        }
        // coming back from the mini player the picture could keep the small size: it must always touch two of the edges
        val frame = p.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
        if (p.width > 0 && !p.isInLayout && frame.width < p.width - 3 && frame.height < p.height - 3) {
            frame.forceLayout(); p.forceLayout()
            p.measure(View.MeasureSpec.makeMeasureSpec(p.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(p.height, View.MeasureSpec.EXACTLY))
            p.layout(p.left, p.top, p.right, p.bottom)
        }
    }

    /**
     * The video is drawn by the system on its own layer, which can miss the last step of an animation and stay small
     * in the corner. Moving its edge for one frame makes the system place it again.
     */
    private fun refitVideo() {
        val v = _binding?.player?.videoSurfaceView ?: return
        if (v.width < 8 || !v.isAttachedToWindow) return
        v.layout(v.left, v.top, v.right - 2, v.bottom)
        v.postOnAnimation {
            val box = v.parent as? View ?: return@postOnAnimation
            v.layout(0, 0, box.width, box.height)
        }
    }
    private fun refitVideoSoon() {
        handler.postDelayed({ refitVideo() }, 60)
        handler.postDelayed({ refitVideo() }, 450)
    }
    private val playerLayoutCheck = android.view.ViewTreeObserver.OnPreDrawListener { layoutPlayerIfNeeded(); true }

    private val pageTick = object : Runnable {
        override fun run() {
            if (_binding == null) return
            if (::playerController.isInitialized && playerController.isConnected) {
                val total = playerController.duration.takeIf { it > 0 } ?: 0L
                val pos = playerController.currentPosition.coerceAtLeast(0)
                val loaded = ::streams.isInitialized
                val totalSec = if (total > 0) total / 1000 else if (loaded) streams.duration.coerceAtLeast(0) else 0
                if (playerController.playerError != null) page.progress(0, 0, false, false)
                else if (loading) page.progress(0, 0, !com.github.libretube.ui.tubio.TPlay.holding, true)
                else if (totalSec > 0 || loaded && streams.isLive) page.progress(pos / 1000, totalSec, playerController.playWhenReady && playerController.playbackState != Player.STATE_ENDED && !onCover,
                    playerController.playbackState == Player.STATE_BUFFERING)
                binding.miniProgress.fraction = if (total > 0) pos.toFloat() / total else 0f
            }
            handler.postDelayed(this, 500)
        }
    }

    private val pageHost = object : com.github.libretube.ui.tubio.TVideoScreen.Host {
        override fun back() = goBack()
        override fun play() {
            // still loading: "Pausar" and "Assistir" say how it is going to open
            if (loading && !(::playerController.isInitialized && playerController.playerError != null)) {
                com.github.libretube.ui.tubio.TPlay.flip()
                page.progress(0, 0, !com.github.libretube.ui.tubio.TPlay.holding, true); return
            }
            com.github.libretube.ui.tubio.TPlay.release()
            if (onCover) {
                showCover(false)
                if (::playerController.isInitialized) playerController.play()
            } else if (::playerController.isInitialized) playerController.togglePlayPauseState()
            handler.removeCallbacks(pageTick); handler.post(pageTick)
        }
        override fun seekBy(sec: Int) {
            if (!::playerController.isInitialized || com.github.libretube.player.VLive.move(sec * 1000L, requireContext())) return
            val max = playerController.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
            val to = (playerController.currentPosition + sec * 1000L).coerceIn(0, max)
            playerController.seekTo(to)
            requireContext().tToast((if (sec > 0) "+" else "") + "${sec}s · " + com.github.libretube.ui.tubio.TFmt.time(to / 1000))
        }
        override fun seekTo(fraction: Float) {
            if (::playerController.isInitialized && playerController.duration > 0) playerController.seekTo((playerController.duration * fraction).toLong())
        }
        override fun seekToSec(sec: Long) { if (::playerController.isInitialized) playerController.seekTo(sec * 1000) }
        override fun sendToTv() {
            val pos = if (::playerController.isInitialized) playerController.currentPosition / 1000 else 0
            com.github.libretube.helpers.TubioCast.send(requireActivity(), videoId, pos) { if (_binding != null && ::playerController.isInitialized) playerController.pause() }
        }
        override fun openSettings() {
            val sheet = com.github.libretube.ui.tubio.TSettingsSheet(requireContext()) { page.sync() }
            val tools = mutableListOf<Triple<String, String, () -> Unit>>()
            if (!loading) {
                tools += Triple("Qualidade deste vídeo", "Só pra este vídeo") { binding.player.onQualityClicked() }
                if (com.github.libretube.player.VLive.reload != null) tools += Triple("Voltar no ao vivo", "Ver o que já passou") { com.github.libretube.ui.tubio.VLiveSheet.back(requireContext()) }
                tools += Triple("Velocidade", "Mais devagar ou mais rápido") { binding.player.onPlaybackSpeedClicked() }
                tools += Triple("Legendas", "Idioma e tamanho") { binding.player.onCaptionsClicked() }
                tools += Triple("Só o áudio", "Continua com a tela apagada") { switchToAudioMode() }
                if (isPipAvailable()) tools += Triple("Janela flutuante", "O vídeo por cima dos outros apps") {
                    PictureInPictureCompat.enterPictureInPictureMode(requireActivity(), pipParams)
                    isEnteringPiPMode = true
                }
                if (!streams.isLive) tools += Triple("Baixar em outro formato", "Escolher a qualidade ou só o som") { downloadOptions() }
                tools += Triple("Captura de tela", "Salva a imagem que está passando") { takeScreenshot() }
            }
            if (tools.isNotEmpty()) sheet.withVideoTools(tools)
            sheet.show()
        }
        override fun share() {
            ShareHelper.shareLink(childFragmentManager, requireContext(), videoId, ShareObjectType.VIDEO, ShareData(
                title = page.current?.title, previewImageUrl = page.current?.thumbnail,
                currentPosition = if (::playerController.isInitialized) playerController.currentPosition / 1000 else null
            ))
        }
        override fun openChannel() {
            val url = page.current?.uploaderUrl ?: return
            val act = requireActivity()
            minimize()
            NavigationHelper.navigateChannel(act, url)
        }
        override fun openLink(link: String) = handleLink(link)
        override fun openReplies() {
            if (!::streams.isInitialized) return
            updateMaxSheetHeight()
            commentsViewModel.videoIdLiveData.updateIfChanged(videoId)
            CommentsSheet().apply { arguments = bundleOf(IntentData.channelAvatar to streams.uploaderAvatar) }.show(childFragmentManager)
        }
        override fun downloadOptions() = DownloadHelper.startDownloadDialog(requireContext(), childFragmentManager, videoId)
        override fun openNext(item: com.github.libretube.api.obj.StreamItem) = openNextSheet(item)
        override fun titled(t: String) { val b = _binding ?: return; if (t.isNotBlank()) { b.titleTextView.text = t; playerControlsBinding.exoTitle.text = t } }
        /** before the video arrives there is no player to ask: then it is the setting for the next videos */
        private fun tool(act: () -> Unit) { if (!loading) act() else requireContext().tToast("O vídeo ainda está abrindo") }
        override fun quality() { if (!loading) binding.player.onQualityClicked() else openSettings() }
        override fun speed() = tool { binding.player.onPlaybackSpeedClicked() }
        override fun captions() = tool { binding.player.onCaptionsClicked() }
    }

    private fun takeScreenshot() {
        if (!this::streams.isInitialized) return
        val surfaceView = binding.player.videoSurfaceView as? SurfaceView ?: return
        val bmp = Bitmap.createBitmap(surfaceView.width, surfaceView.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(surfaceView, bmp, { _ ->
            screenshotBitmap = bmp
            val currentPosition = playerController.currentPosition.toFloat() / 1000
            openScreenshotFile.launch("${streams.title}-${currentPosition}.png")
        }, handler)
    }

    private fun updateMaxSheetHeight() {
        val systemBars = baseActivity.getSystemInsets() ?: return
        val maxHeight = binding.root.height - (binding.player.height + systemBars.top)
        commonPlayerViewModel.maxSheetHeightPx = maxHeight
        chaptersViewModel.maxSheetHeightPx = maxHeight
    }

    fun switchToAudioMode() {
        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand,
            bundleOf(PlayerCommand.TOGGLE_AUDIO_ONLY_MODE.name to true)
        )
        // disable autoplay countdown while the audio player is running
        // otherwise playback of the next video wouldn't start automatically because
        // it awaits the start of the autoplay countdown
        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand, bundleOf(
                PlayerCommand.SET_AUTOPLAY_COUNTDOWN_ENABLED.name to false
            )
        )

        binding.player.detachPlayer()

        playerController.release()
        killPlayerFragment()

        NavigationHelper.openAudioPlayerFragment(requireContext(), offlinePlayer = isOffline)
    }

    private fun updateFullscreenOrientation() {
        if (PlayerHelper.autoFullscreenEnabled || !this::streams.isInitialized) return

        if (shorts != null) return
        baseActivity.requestedOrientation = PlayerHelper.getFullscreenOrientation(streams.isShort)
    }

    private fun setFullscreen() {
        // set status bar icon color to white
        windowInsetsControllerCompat.isAppearanceLightStatusBars = false

        commonPlayerViewModel.isFullscreen.value = true
        updateFullscreenOrientation()

        commonPlayerViewModel.setSheetExpand(null)

        openOrCloseFullscreenDialog(true)

        binding.player.updateMarginsByFullscreenMode()
    }

    @SuppressLint("SourceLockedOrientationActivity")
    fun unsetFullscreen() {
        if (activity == null || _binding == null) return

        commonPlayerViewModel.isFullscreen.value = false
        binding.player.unlock()

        if (!PlayerHelper.autoFullscreenEnabled) {
            baseActivity.requestedOrientation = baseActivity.screenOrientationPref
        }

        openOrCloseFullscreenDialog(false)

        binding.player.updateMarginsByFullscreenMode()

        refitVideoSoon()

        // set status bar icon color back to theme color after fullscreen dialog closed!
        windowInsetsControllerCompat.isAppearanceLightStatusBars = false
    }

    /**
     * Enter/exit fullscreen or toggle it depending on the current state
     */
    override fun toggleFullscreen() {
        binding.player.hideController()

        val isFullscreen = commonPlayerViewModel.isFullscreen.value == true
        if (!isFullscreen) {
            // go to fullscreen mode
            setFullscreen()
        } else {
            // exit fullscreen mode
            unsetFullscreen()
        }
    }

    private fun openOrCloseFullscreenDialog(open: Boolean) {
        val playerView = binding.player
        (playerView.parent as ViewGroup).removeView(playerView)

        if (open) {
            fullscreenDialog.addContentView(
                binding.player,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )
            fullscreenDialog.show()
            playerView.currentWindow = fullscreenDialog.window
        } else {
            binding.playerMotionLayout.addView(playerView)
            playerView.currentWindow = null
            fullscreenDialog.dismiss()
        }

        WindowHelper.toggleFullscreen(fullscreenDialog.window!!, open)
    }

    override fun onPause() {
        // check whether the screen is on
        val isInteractive = requireContext().getSystemService<PowerManager>()!!.isInteractive

        // disable video stream since it's not needed when screen off or when PiP is not
        // enabled, except when the user is intentionally entering PiP mode via the dedicated button
        if (!isInteractive && !isEnteringPiPMode) {
            // disable the autoplay countdown while the screen is off or when PiP is not enabled
            setAutoPlayCountdownEnabled(false)

            // disable loading the video track while screen is off or when PiP is not enabled
            setVideoTrackTypeDisabled(true)
        }

        // pause player if screen off or app is put the background, except when
        // the user is intentionally entering PiP mode via the dedicated button
        if (PlayerHelper.pausePlayerOnScreenOffEnabled && !isInteractive && !isEnteringPiPMode) {
            playerController.pause()
        }

        isEnteringPiPMode = false

        super.onPause()
    }

    override fun onResume() {
        super.onResume()

        if (closedVideo) {
            closedVideo = false
        }

        soundOnly = false
        // re-enable the autoplay countdown
        setAutoPlayCountdownEnabled(true)

        // re-enable and load video stream
        setVideoTrackTypeDisabled(false)
    }

    private fun setAutoPlayCountdownEnabled(enabled: Boolean) {
        if (!::playerController.isInitialized) return

        this.autoPlayCountdownEnabled = enabled

        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand, bundleOf(
                PlayerCommand.SET_AUTOPLAY_COUNTDOWN_ENABLED.name to enabled
            )
        )
    }

    private fun setVideoTrackTypeDisabled(disabled: Boolean) {
        if (!::playerController.isInitialized) return

        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand, bundleOf(
                PlayerCommand.SET_VIDEO_TRACK_TYPE_DISABLED.name to disabled
            )
        )
    }

    override fun onDestroy() {
        super.onDestroy()

        handler.removeCallbacksAndMessages(null)

        if (::playerController.isInitialized && playerController.isConnected) {
            playerController.removeListener(playerListener)
            // the screen is only being built again: the video goes on and the new screen takes it from here
            if (activity?.isChangingConfigurations != true) {
                playerController.pause()

                playerController.sendCustomCommand(
                    AbstractPlayerService.stopServiceCommand,
                    Bundle.EMPTY
                )
            }
            playerController.release()
        }

        // disable the auto PiP mode for SDK >= 32
        // wrapped in runCatching since the activity may already be finishing/destroyed
        // at this point, which makes the system throw an IllegalStateException
        runCatching {
            PictureInPictureCompat
                .setPictureInPictureParams(requireActivity(), pipParams)
        }

        runCatching {
            if (fullscreenDialog.isShowing) fullscreenDialog.dismiss()
        }

        runCatching {
            // unregister the receiver for player actions
            context?.unregisterReceiver(playerActionReceiver)
        }

        // restore the orientation that's used by the main activity
        baseActivity.requestOrientationChange()

        _binding = null
    }

    /** music started: only one thing plays at a time */
    /** "Timer pra dormir" */
    fun pauseForSleep() { if (::playerController.isInitialized) playerController.pause() }
    fun closeForMusic() { if (isAdded && !baseActivity.supportFragmentManager.isStateSaved) killPlayerFragment() }

    /**
     * Manually kill the player fragment - call instead of using onDestroy directly
     */
    private fun killPlayerFragment() {
        com.github.libretube.music.VGuard.note("vídeo fechou")
        binding.playerMotionLayout.transitionToEnd()

        commonPlayerViewModel.isMiniPlayerVisible.value = false

        if (commonPlayerViewModel.isFullscreen.value == true) {
            // wait for the mini player transition to finish
            // that guarantees that the navigation bar is shown properly
            // before we kill the player fragment
            binding.playerMotionLayout.addTransitionListener(object : TransitionAdapter() {
                override fun onTransitionCompleted(motionLayout: MotionLayout?, currentId: Int) {
                    super.onTransitionCompleted(motionLayout, currentId)

                    baseActivity.supportFragmentManager.commit(allowStateLoss = true) {
                        remove(this@PlayerFragment)
                    }
                }
            })

            unsetFullscreen()
        } else {
            baseActivity.supportFragmentManager.commit(allowStateLoss = true) {
                remove(this@PlayerFragment)
            }
        }
    }

    private val segmentTick = Runnable { checkForSegments() }
    private val skipBox by lazy { com.github.libretube.ui.tubio.VSkipBox(requireContext()) }
    private val thinLine by lazy { com.github.libretube.ui.tubio.VThinLine(requireContext()) }
    /** "Pulei: patrocínio | Voltar" for 5 seconds, or "Pular abertura" while it lasts */
    private fun checkForSegments() {
        handler.removeCallbacks(segmentTick); val b = _binding ?: return
        if (!::playerController.isInitialized) return
        if (skipBox.parent == null) {
            b.player.addView(skipBox, android.widget.FrameLayout.LayoutParams(-1, -1))
            b.player.addView(thinLine, android.widget.FrameLayout.LayoutParams(-1, (4 * resources.displayMetrics.density).toInt(), android.view.Gravity.BOTTOM))
        }
        handler.postDelayed(segmentTick, if (playerController.isPlaying) 100L else 400L)
        val full = commonPlayerViewModel.isFullscreen.value == true
        val small = commonPlayerViewModel.isMiniPlayerVisible.value == true || PictureInPictureCompat.isInPictureInPictureMode(requireActivity())
        val live = ::streams.isInitialized && streams.isLive; val total = playerController.duration
        // INVISIBLE, never GONE: the player is not laid out again because of it
        thinLine.visibility = if (full || small || live || total <= 0 || onCover) View.INVISIBLE else View.VISIBLE
        if (thinLine.visibility == View.VISIBLE) { thinLine.set(viewModel.segments.value.orEmpty(), total / 1000f); thinLine.fraction = playerController.currentPosition.toFloat() / total }
        val skip = com.github.libretube.util.VSkip; val up = if (b.player.isControllerFullyVisible) (if (full) 122 else 68) else if (full) 26 else 18
        val back = skip.fresh()
        val now = if (small || b.player.isLocked) null else playerController.getCurrentSegment(viewModel.segments.value.orEmpty(), viewModel.sponsorBlockConfig)
        when {
            small || b.player.isLocked || onCover -> skipBox.show(null, false, full, up) {}
            back != null -> skipBox.show(skip.of(back.category)?.name ?: "trecho", true, full, up) {
                skip.hold = back.uuid; skip.forget(); playerController.seekTo((back.segmentStartAndEnd.first * 1000f).toLong()) }
            now != null && now.first.uuid != skip.hold && now.second == SbSkipOptions.MANUAL -> skipBox.show(skip.of(now.first.category)?.name ?: "trecho", false, full, up) {
                playerController.seekTo((now.first.segmentStartAndEnd.second * 1000f).toLong()) }
            else -> skipBox.show(null, false, full, up) {}
        }
    }

    private fun setPlayerDefaults() {
        // reset the player view
        playerControlsBinding.exoProgress.clearSegments()
        playerControlsBinding.sbToggle.isGone = true

        // reset the comments to become reloaded later
        commentsViewModel.reset()

        // hide the button to skip SponsorBlock segments manually
        playerBackgroundBinding.sbSkipBtn.isGone = true

        // use the video's default audio track when starting playback
        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand, bundleOf(
                PlayerCommand.SET_AUDIO_ROLE_FLAGS.name to C.ROLE_FLAG_MAIN
            )
        )

        setAutoPlayCountdownEnabled(true)

        // set the default subtitle if available
        binding.player.updateCurrentSubtitle(viewModel.currentCaptionId)

        // set the default resolution
        binding.player.setToDefaultResolution()

        if (streams.category == Streams.CATEGORY_MUSIC) {
            playerController.setPlaybackSpeed(1f)
        }
    }

    /**
     * Manually skip to another video.
     *
     * You many only call this if the video is of the same type as the type of the currently running
     * video, i.e. either both are online or both are offline.
     */
    fun playVideo(videoId: String) {
        // a Short opened while something else was playing
        if (shorts == null && com.github.libretube.ui.tubio.TShorts.waiting) enterShorts()
        loadedId = null; Log.i("Vibe", "abrir $videoId")
        // opened from a card while another one was playing: what the card knows shows up at once
        com.github.libretube.ui.tubio.TPlay.item?.takeIf { shorts == null && it.url?.toID() == videoId && page.current?.url?.toID() != videoId }?.let {
            page.preview(videoId, it); showCover(false)
        } ?: run { if (shorts == null && page.current?.url?.toID() != videoId) page.preview(videoId, page.next(videoId)) }
        if (shorts == null) binding.player.poster(page.current?.takeIf { it.url?.toID() == videoId }?.thumbnail)
        nextSheet?.dismissNow(); nextSheet = null
        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand,
            bundleOf(PlayerCommand.PLAY_VIDEO_BY_ID.name to videoId)
        )
    }

    /**
     * Play the next video.
     */
    fun playNextVideo() {
        playerController.sendCustomCommand(
            AbstractPlayerService.runPlayerActionCommand,
            bundleOf(PlayerCommand.PLAY_NEXT_VIDEO.name to null)
        )
    }

    private fun dismissCommentsSheet() {
        // close comment bottom sheet if opened for next video
        childFragmentManager.fragments
            .filterIsInstance<CommentsSheet>()
            .firstOrNull()
            ?.dismiss()
    }

    private fun toggleVideoInfoVisibility(show: Boolean) {
        playerBackgroundBinding.videoTransitionProgress.isVisible = !show
    }

    private fun connectToPlayerView(player: Player) {
        // initialize the player view actions
        binding.player.initialize(
            chaptersViewModel,
            commonPlayerViewModel,
            viewModel,
            viewLifecycleOwner,
            this,
            player
        )
    }

    @SuppressLint("SetTextI18n")
    private fun updatePlayerView() {
        loadedId = videoId
        dismissCommentsSheet()

        setPlayerDefaults()

        binding.player.useController = false

        if (binding.playerMotionLayout.progress != 1.0f) {
            // show controllers when not in picture in picture mode
            val inPipMode = PictureInPictureCompat.isInPictureInPictureMode(requireActivity())
            if (!inPipMode) {
                binding.player.useController = shorts == null
            }
        }

        viewModel.isOrientationChangeInProgress = false

        toggleVideoInfoVisibility(true)

        binding.titleTextView.text = streams.title
        binding.miniChannel.text = streams.uploader
        playerControlsBinding.exoTitle.text = streams.title

        // init the chapters recyclerview
        chaptersViewModel.chaptersLiveData.postValue(streams.chapters)

        com.github.libretube.ui.tubio.TChaptersSheet.frames = { sec -> withContext(Dispatchers.IO) { runCatching { getTimeFrameReceiver()?.getFrameAtTime(sec * 1000 + 800) }.getOrNull() } }
        lifecycleScope.launch {
            showRelatedStreams()
        }

        // seekbar preview setup
        playerControlsBinding.seekbarPreview.isGone = true
        seekBarPreviewListener?.let { playerControlsBinding.exoProgress.removeSeekBarListener(it) }

        lifecycleScope.launch {
            val timeFrameReceiver = getTimeFrameReceiver() ?: return@launch
            val listener = SeekbarPreviewListener(
                timeFrameReceiver,
                playerControlsBinding,
                streams.duration * 1000
            )

            seekBarPreviewListener = listener
            playerControlsBinding.exoProgress.addSeekBarListener(listener)
        }

        if (shorts == null && binding.playerMotionLayout.progress == 0f && PlayerHelper.autoFullscreenShortsEnabled && streams.isShort) {
            setFullscreen()
        }

        // it's possible that the highlight segment was loaded before the streams info finished loading
        // in this case, we have to initialize the video highlight chapter once again
        getHighlight(viewModel.segments.value.orEmpty())?.let {
            lifecycleScope.launch(Dispatchers.IO) { initializeHighlight(it) }
        }
    }

    private suspend fun showRelatedStreams() {
        val relatedStreams = if (!PlayerHelper.relatedStreamsEnabled) emptyList() else if (isOffline) {
            withContext(Dispatchers.IO) {
                DatabaseHolder.Database.downloadDao().getAll()
                    .filter { it.download.videoId != videoId }
                    .map { it.download.toStreamItem() }
            }
        } else {
            streams.relatedStreams.filter { !it.title.isNullOrBlank() }
        }

        if (_binding != null) page.setStreams(videoId, streams, com.github.libretube.helpers.TubioHidden.filter(relatedStreams))
    }

    private fun showAutoPlayCountdown() {
        if (!PlayingQueue.hasNext()) return

        disableController()
        playerBackgroundBinding.autoplayCountdown.setHideSelfListener {
            // could fail if the video already got closed before
            runCatching {
                playerBackgroundBinding.autoplayCountdown.isGone = true
                binding.player.useController = shorts == null
            }
        }
        playerBackgroundBinding.autoplayCountdown.startCountdown {
            goNext()
        }
    }

    /**
     * Handle a link clicked in the description
     */
    private fun handleLink(link: String) {
        // get video id if the link is a valid youtube video link
        val uri = link.toUri()
        val videoId = TextUtils.getVideoIdFromUri(uri)

        if (videoId.isNullOrEmpty()) {
            // not a YouTube video link, thus handle normally
            val intent = Intent(Intent.ACTION_VIEW, uri)

            // start PiP mode if enabled
            onUserLeaveHint()
            startActivity(intent)

            return
        }

        // check if the video is the current video and has a valid time
        if (videoId == this.videoId) {
            // try finding the time stamp of the url and seek to it if found
            uri.getQueryParameter("t")?.toTimeInSeconds()?.let {
                playerController.seekTo(it * 1000)
            }
        } else {
            // YouTube video link without time or not the current video, thus load in player
            playVideo(videoId)
        }
    }

    private fun updatePlayPauseButton() {
        val playing = playerController.isPlaying || playerController.playWhenReady && playerController.playbackState == Player.STATE_BUFFERING
        binding.playImageView.setImageDrawable(TIconDrawable(requireContext(), if (playing) "pause" else "play", 25f, T.TXT))
    }

    private suspend fun getTimeFrameReceiver(): TimeFrameReceiver? = withContext(Dispatchers.IO) {
        return@withContext if (isOffline) {
            if (!::videoId.isInitialized) return@withContext null

            val downloadItems =
                DatabaseHolder.Database.downloadDao().getDownloadById(videoId)?.downloadItems
            downloadItems?.firstOrNull { it.path.exists() && it.type == FileType.VIDEO }?.path?.let {
                OfflineTimeFrameReceiver(requireContext(), it)
            }
        } else {
            if (!::streams.isInitialized) return@withContext null

            OnlineTimeFrameReceiver(requireContext(), streams.previewFrames)
        }
    }

    private fun getHighlight(segments: List<Segment>): Segment? {
        return segments.firstOrNull { it.category == PlayerHelper.SPONSOR_HIGHLIGHT_CATEGORY }
    }

    private suspend fun initializeHighlight(highlight: Segment) {
        val frameReceiver = getTimeFrameReceiver() ?: return

        val highlightStart = highlight.segmentStartAndEnd.first.toLong()
        val frame = withContext(Dispatchers.IO) {
            frameReceiver.getFrameAtTime(highlightStart * 1000)
        }
        val highlightChapter = ChapterSegment(
            title = getString(R.string.chapters_videoHighlight),
            start = highlightStart,
            highlightDrawable = frame?.toDrawable(requireContext().resources)
        )
        chaptersViewModel.chaptersLiveData.postValue(
            chaptersViewModel.chapters.plus(highlightChapter).sortedBy { it.start }
        )
    }

    /**
     * Use the sensor mode if auto fullscreen is enabled
     */
    @SuppressLint("SourceLockedOrientationActivity")
    private fun changeOrientationMode() {
        if (PlayerHelper.autoFullscreenEnabled) {
            // enable auto rotation
            baseActivity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            // go to portrait mode
            baseActivity.requestedOrientation =
                (requireActivity() as BaseActivity).screenOrientationPref
        }
    }


    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        refitVideoSoon()
        if (isInPictureInPictureMode) {
            // hide and disable exoPlayer controls
            disableController()

            binding.player.updateCurrentSubtitle(null)
            playerBackgroundBinding.sbSkipBtn.isGone = true

            openOrCloseFullscreenDialog(true)
            shorts?.isVisible = false
            pipActivity = activity
        } else {
            binding.player.useController = shorts == null
            shorts?.let { it.isVisible = true; it.bringToFront() }

            // close button got clicked in PiP mode
            // pause the video and keep the app alive
            if (lifecycle.currentState == Lifecycle.State.CREATED && !soundOnly) {
                playerController.pause()
                closedVideo = true
            }

            binding.player.updateCurrentSubtitle(viewModel.currentCaptionId)

            // unset fullscreen if it's not been enabled before the start of PiP
            if (commonPlayerViewModel.isFullscreen.value != true) {
                openOrCloseFullscreenDialog(false)
            }
        }
    }

    fun onUserLeaveHint() {
        if (shouldStartPiP()) {
            PictureInPictureCompat.enterPictureInPictureMode(requireActivity(), pipParams)
        }
    }

    private val pipParams: PictureInPictureParamsCompat
        get() = run {
            val isPlaying = ::playerController.isInitialized && playerController.isPlaying

            PictureInPictureParamsCompat.Builder()
                .setActions(
                    PlayerHelper.getPiPModeActions(
                        requireActivity(),
                        isPlaying
                    )
                )
                .setAutoEnterEnabled(isPlaying)
                .apply {
                    if (isPlaying) {
                        setAspectRatio(playerController.videoSize)
                    }
                }
                .build()
        }

    /**
     * Detect whether PiP is supported and enabled
     */
    private fun isPipAvailable() =
        PictureInPictureCompat.isPictureInPictureAvailable(requireContext())
                && PictureInPictureCompat.isPictureInPictureEnabled(requireContext())

    private fun shouldStartPiP(): Boolean {
        return isPipAvailable() && ::playerController.isInitialized && playerController.isPlaying
    }

    /**
     * Check if the activity needs to be recreated due to an orientation change
     * If true, the activity will be automatically restarted
     */
    private fun restartActivityIfNeeded() {
        if (baseActivity.screenOrientationPref in lockedOrientations || viewModel.isOrientationChangeInProgress) return

        val orientation = resources.configuration.orientation
        if (commonPlayerViewModel.isFullscreen.value != true && orientation != playerLayoutOrientation) {
            // remember the current position before recreating the activity
            playerLayoutOrientation = orientation

            viewModel.isOrientationChangeInProgress = true

            // detach player view from player to stop surface rendering
            binding.player.detachPlayer()

            if (::playerController.isInitialized) playerController.release()

            activity?.recreate()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        if (_binding == null ||
            // If in PiP mode, orientation is given as landscape.
            PictureInPictureCompat.isInPictureInPictureMode(requireActivity())
        ) {
            return
        }

        if (PlayerHelper.autoFullscreenEnabled) {
            when (newConfig.orientation) {
                // go to fullscreen mode
                Configuration.ORIENTATION_LANDSCAPE -> setFullscreen()
                // exit fullscreen if not landscape
                else -> if (!binding.player.isLocked) unsetFullscreen()
            }
        }

        restartActivityIfNeeded()
    }

    private fun disableController() {
        binding.player.useController = false
        binding.player.hideController()
    }

    fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return _binding?.player?.onKeyUp(keyCode, event) ?: false
    }

    override fun onDestroyView() {
        com.github.libretube.ui.tubio.TChaptersSheet.frames = null
        nextSheet?.dismissNow(); nextSheet = null
        shorts?.stop(); shorts = null
        _binding?.playerMotionLayout?.viewTreeObserver?.let { if (it.isAlive) it.removeOnPreDrawListener(playerLayoutCheck) }
        super.onDestroyView()
        _binding = null
    }

    override fun getVideoId(): String {
        return videoId
    }

    override fun isVideoShort(): Boolean {
        return ::streams.isInitialized && streams.isShort
    }

    override fun isVideoLive(): Boolean {
        return ::streams.isInitialized && streams.isLive
    }
    companion object { const val KEY_MINI = "tubio_mini" }
}
