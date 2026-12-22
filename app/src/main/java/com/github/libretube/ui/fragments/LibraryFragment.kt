package com.github.libretube.ui.fragments

import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.Toast
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.api.PlaylistsHelper
import com.github.libretube.api.obj.Playlists
import com.github.libretube.constants.IntentData
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.databinding.FragmentLibraryBinding
import com.github.libretube.enums.PlaylistType
import com.github.libretube.enums.menuoption.PlayListSortModeBottomSheetItem
import com.github.libretube.extensions.TAG
import com.github.libretube.extensions.ceilHalf
import com.github.libretube.extensions.dpToPx
import com.github.libretube.extensions.toastFromMainDispatcher
import com.github.libretube.helpers.NavBarHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.adapters.PlaylistBookmarkAdapter
import com.github.libretube.ui.adapters.PlaylistsAdapter
import com.github.libretube.ui.base.DynamicLayoutManagerFragment
import com.github.libretube.ui.dialogs.CreatePlaylistDialog
import com.github.libretube.ui.dialogs.CreatePlaylistDialog.Companion.CREATE_PLAYLIST_DIALOG_REQUEST_KEY
import com.github.libretube.ui.models.CommonPlayerViewModel
import com.github.libretube.ui.sheets.BaseBottomSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LibraryFragment : DynamicLayoutManagerFragment(R.layout.fragment_library) {
    private val tubioSubsViewModel: com.github.libretube.ui.models.SubscriptionsViewModel by activityViewModels()
    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = _binding!!

    private val commonPlayerViewModel: CommonPlayerViewModel by activityViewModels()

    private val playlistsAdapter = PlaylistsAdapter(PlaylistType.PRIVATE)
    private val playlistBookmarkAdapter = PlaylistBookmarkAdapter()

    override fun setLayoutManagers(gridItems: Int) {
        _binding?.bookmarksRecView?.layoutManager = GridLayoutManager(context, gridItems.ceilHalf())
        _binding?.playlistRecView?.layoutManager = GridLayoutManager(context, gridItems.ceilHalf())
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = FragmentLibraryBinding.bind(view)
        super.onViewCreated(view, savedInstanceState)

        binding.bookmarksRecView.adapter = playlistBookmarkAdapter
        // listen for playlists to become deleted
        playlistsAdapter.registerAdapterDataObserver(object :
            RecyclerView.AdapterDataObserver() {
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
                _binding?.nothingHere?.isVisible = playlistsAdapter.itemCount == 0
                _binding?.sortTV?.isVisible = playlistsAdapter.itemCount > 0
                super.onItemRangeRemoved(positionStart, itemCount)
            }
        })
        binding.playlistRecView.adapter = playlistsAdapter

        // listen for the mini player state changing
        commonPlayerViewModel.isMiniPlayerVisible.observe(viewLifecycleOwner) {
            updateFABMargin(it)
        }

        // hide watch history button of history disabled
        val watchHistoryEnabled =
            PreferenceHelper.getBoolean(PreferenceKeys.WATCH_HISTORY_TOGGLE, true)
        if (!watchHistoryEnabled) {
            binding.watchHistory.isGone = true
        } else {
            binding.watchHistory.setOnClickListener {
                findNavController().navigate(R.id.action_libraryFragment_to_watchHistoryFragment)
            }
        }

        // LUMEN TUBIO: account (sign in with code)
        updateAccountRow()
        binding.tubioAccountRow.setOnClickListener {
            if (com.github.libretube.helpers.TubioAccount.isLoggedIn) showAccountOptions() else startLogin()
        }

        // LUMEN TUBIO: real counters
        viewLifecycleOwner.lifecycleScope.launch {
            val (watched, subs, downloads) = withContext(Dispatchers.IO) {
                val db = com.github.libretube.db.DatabaseHolder.Database
                Triple(
                    runCatching { db.watchHistoryDao().getSize() }.getOrDefault(0),
                    runCatching { db.localSubscriptionDao().getAll().size }.getOrDefault(0),
                    runCatching { db.downloadDao().getAll().size }.getOrDefault(0)
                )
            }
            _binding?.tubioStatHistory?.text = watched.toString()
            _binding?.tubioStatSubs?.text = subs.toString()
            // protótipo 2: terceiro número = horas assistidas neste celular
            val hours = com.github.libretube.helpers.TubioStats.days().values.sum() / 3600
            _binding?.tubioStatDownloads?.text = getString(R.string.tubio_hours_short, hours)
        }

        // LUMEN TUBIO: "Seu ano" (tempo assistido neste celular) + 52 semanas
        val y = com.github.libretube.helpers.TubioStats.year()
        fun big(n: String, label: Int) = android.text.SpannableStringBuilder().apply {
            append(n, android.text.style.RelativeSizeSpan(1.9f), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, n.length, 0)
            append("\n").append(getString(label))
        }
        binding.tubioYearHours.text = big("${y.hours} h", R.string.tubio_year_hours)
        binding.tubioYearDays.text = big(y.activeDays.toString(), R.string.tubio_year_days)
        binding.tubioYearStreak.text = big(y.streak.toString(), R.string.tubio_year_streak)
        binding.tubioYearGrid.refresh()

        // LUMEN TUBIO: últimos assistidos
        val recentAdapter = com.github.libretube.ui.adapters.VideoCardsAdapter(columnWidthDp = 220f)
        binding.tubioRecentRV.adapter = recentAdapter
        viewLifecycleOwner.lifecycleScope.launch {
            val recent = withContext(Dispatchers.IO) {
                runCatching {
                    com.github.libretube.db.DatabaseHolder.Database.watchHistoryDao()
                        .getPage(12, Long.MAX_VALUE, null, 0f, 1f)
                        .map { it.item.toStreamItem() }
                }.getOrDefault(emptyList())
            }
            val b = _binding ?: return@launch
            if (recent.isNotEmpty()) {
                b.tubioRecentTitle.isVisible = true
                b.tubioRecentRV.isVisible = true
                recentAdapter.submitList(recent)
            }
        }

        binding.tubioWatchLaterRow.setOnClickListener {
            val ctx = requireContext()
            viewLifecycleOwner.lifecycleScope.launch {
                val id = withContext(Dispatchers.IO) {
                    runCatching { com.github.libretube.helpers.TubioWatchLater.playlistId(ctx) }.getOrNull()
                }
                com.github.libretube.helpers.NavigationHelper.navigatePlaylist(ctx, id, com.github.libretube.enums.PlaylistType.PRIVATE)
            }
        }

        // LUMEN TUBIO: "Ajustes" row (replaces the prototype's Premium)
        binding.tubioSettings.setOnClickListener {
            startActivity(android.content.Intent(requireContext(), com.github.libretube.ui.activities.SettingsActivity::class.java))
        }

        binding.downloads.setOnClickListener {
            findNavController().navigate(R.id.action_libraryFragment_to_downloadsFragment)
        }

        val navBarItems = NavBarHelper.getNavBarItemPreference(requireContext())
        if (navBarItems.any { (itemId, isVisible) -> isVisible && itemId == R.id.downloadsFragment }) {
            binding.downloads.isGone = true
        }

        fetchPlaylists()
        initBookmarks()

        binding.playlistRefresh.isEnabled = true
        binding.playlistRefresh.setOnRefreshListener {
            fetchPlaylists()
            initBookmarks()
        }

        childFragmentManager.setFragmentResultListener(
            CREATE_PLAYLIST_DIALOG_REQUEST_KEY,
            this
        ) { _, resultBundle ->
            val isPlaylistCreated = resultBundle.getBoolean(IntentData.playlistTask)
            if (isPlaylistCreated) {
                fetchPlaylists()
            }
        }
        binding.createPlaylist.setOnClickListener {
            CreatePlaylistDialog()
                .show(childFragmentManager, CreatePlaylistDialog::class.java.name)
        }

        val sortOptions = listOf(
            PlayListSortModeBottomSheetItem.MostRecent,
            PlayListSortModeBottomSheetItem.MostRecent,
            PlayListSortModeBottomSheetItem.Alphabetic,
            PlayListSortModeBottomSheetItem.AlphabeticReversed
        )

        val sortOptionValues = resources.getStringArray(R.array.playlistSortingOptionsValues)
        val order = PreferenceHelper.getString(
            PreferenceKeys.PLAYLISTS_ORDER,
            sortOptionValues.first()
        )
        val orderIndex = sortOptionValues.indexOf(order)
        binding.sortTV.text = sortOptions.getOrNull(orderIndex)?.title?.getText(requireContext())

        binding.sortTV.setOnClickListener {
            BaseBottomSheet().apply {
                setItems(sortOptions) { index ->
                    binding.sortTV.text = sortOptions[index].title.getText(requireContext())
                    val value = sortOptionValues[index]
                    PreferenceHelper.putString(PreferenceKeys.PLAYLISTS_ORDER, value)
                    fetchPlaylists()
                }
            }.show(childFragmentManager)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun initBookmarks() {
        lifecycleScope.launch {
            val bookmarks = try {
                withContext(Dispatchers.IO) {
                    UserDataRepositoryHelper.userDataRepository.getPlaylistBookmarks()
                }
            } catch (e: Exception) {
                context?.toastFromMainDispatcher(e.message.orEmpty())
                return@launch
            }

            val binding = _binding ?: return@launch

            binding.bookmarksContainer.isVisible = bookmarks.isNotEmpty()
            if (bookmarks.isNotEmpty()) {
                playlistBookmarkAdapter.submitList(bookmarks)
            }
        }
    }

    private fun updateFABMargin(isMiniPlayerVisible: Boolean) {
        // optimize CreatePlaylistFab bottom margin if miniPlayer active
        binding.createPlaylist.updateLayoutParams<MarginLayoutParams> {
            bottomMargin = (if (isMiniPlayerVisible) 64f else 16f).dpToPx()
        }
    }

    private fun fetchPlaylists() {
        _binding?.playlistRefresh?.isRefreshing = true
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                val playlists = try {
                    withContext(Dispatchers.IO) {
                        PlaylistsHelper.getPlaylists()
                    }
                } catch (e: Exception) {
                    Log.e(TAG(), e.toString())
                    Toast.makeText(context, R.string.unknown_error, Toast.LENGTH_SHORT).show()
                    return@repeatOnLifecycle
                }

                val binding = _binding ?: return@repeatOnLifecycle
                binding.playlistRefresh.isRefreshing = false

                // also update playlists recycler when the playlists are empty in order to remove
                // playlists that were removed by the user
                showPlaylists(playlists)
                if (playlists.isEmpty()) {
                    binding.sortTV.isVisible = false
                    binding.nothingHere.isVisible = true
                }
            }
        }
    }

    private fun showPlaylists(playlists: List<Playlists>) {
        val binding = _binding ?: return

        binding.nothingHere.isGone = true
        binding.sortTV.isVisible = true
        playlistsAdapter.submitList(playlists)
    }

    // ---------------- LUMEN TUBIO: account ----------------
    private fun updateAccountRow() {
        val b = _binding ?: return
        val acc = com.github.libretube.helpers.TubioAccount
        if (acc.isLoggedIn && acc.name.isNotEmpty()) {
            b.tubioAccountName.text = acc.name
            b.tubioAccountSub.text = acc.handle.ifEmpty { getString(R.string.tubio_signed_in_sub) }
            if (acc.avatar.isNotEmpty()) {
                b.tubioAccountAvatar.setPadding(0, 0, 0, 0)
                com.github.libretube.helpers.ImageHelper.loadImage(acc.avatar, b.tubioAccountAvatar)
            }
        } else {
            b.tubioAccountName.setText(R.string.tubio_sign_in)
            b.tubioAccountSub.setText(R.string.tubio_sign_in_hint)
            b.tubioAccountAvatar.setImageResource(R.drawable.ic_person)
        }
    }

    private fun startLogin() {
        val ctx = requireContext()
        val view = com.github.libretube.databinding.TubioLoginDialogBinding.inflate(layoutInflater)
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.tubio_login_title)
            .setView(view.root)
            .setNegativeButton(R.string.cancel, null)
            .show()
        val job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val code = com.github.libretube.helpers.TubioAccount.requestCode()
                view.loginStep.setText(R.string.tubio_login_step)
                view.loginCode.text = code.userCode
                val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)
                clip?.setPrimaryClip(android.content.ClipData.newPlainText("code", code.userCode))
                view.loginOpen.isEnabled = true
                view.loginOpen.setOnClickListener {
                    runCatching {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(code.url)))
                    }
                }
                val ok = com.github.libretube.helpers.TubioAccount.waitForLogin(code)
                dialog.dismiss()
                if (!ok) {
                    Toast.makeText(ctx, R.string.tubio_login_expired, Toast.LENGTH_LONG).show()
                    return@launch
                }
                syncAccount(showResult = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG(), "login failed: ${e.javaClass.simpleName}")
                dialog.dismiss()
                Toast.makeText(ctx, R.string.tubio_login_fail, Toast.LENGTH_LONG).show()
            }
        }
        dialog.setOnDismissListener { if (job.isActive) job.cancel() }
    }

    private fun showAccountOptions() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle(com.github.libretube.helpers.TubioAccount.name)
            .setItems(arrayOf(getString(R.string.tubio_sync_subs), getString(R.string.tubio_logout))) { _, which ->
                if (which == 0) {
                    syncAccount(showResult = true)
                } else {
                    com.github.libretube.helpers.TubioAccount.logout()
                    updateAccountRow()
                }
            }
            .show()
    }

    /** Reads name/photo and adds the account's channels to the app's subscriptions (keeps the ones already there) */
    private fun syncAccount(showResult: Boolean) {
        val appCtx = context?.applicationContext ?: return
        _binding?.tubioAccountSub?.setText(R.string.tubio_syncing)
        if (showResult) Toast.makeText(appCtx, R.string.tubio_syncing, Toast.LENGTH_SHORT).show()
        com.github.libretube.helpers.TubioAccount.scope.launch {
            val acc = com.github.libretube.helpers.TubioAccount
            try {
                runCatching { acc.refreshProfile() }
                updateAccountRow()
                val channels = acc.subscribedChannels()
                val added = acc.saveChannels(channels)
                if (showResult) {
                    val msg = when {
                        channels.isEmpty() -> appCtx.getString(R.string.tubio_subs_none)
                        added == 0 -> appCtx.getString(R.string.tubio_subs_uptodate, channels.size)
                        else -> appCtx.getString(R.string.tubio_subs_imported, added)
                    }
                    Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show()
                }
                // "Assistir mais tarde" + account playlists into the app's playlists
                runCatching { acc.syncPlaylists(appCtx) }
                if (channels.isNotEmpty()) {
                    tubioSubsViewModel.fetchSubscriptions(appCtx)
                    // normal refresh only: forcing every channel at once made YouTube suspicious of the connection
                    tubioSubsViewModel.fetchFeed(appCtx, com.github.libretube.repo.FeedRefresh.Automatically)
                }
                _binding?.tubioStatSubs?.text = withContext(Dispatchers.IO) {
                    runCatching { com.github.libretube.db.DatabaseHolder.Database.localSubscriptionDao().getAll().size }.getOrDefault(0)
                }.toString()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG(), "sync failed: ${e.javaClass.simpleName}")
                if (showResult) {
                    Toast.makeText(appCtx, appCtx.getString(R.string.tubio_login_fail) + " (" + e.javaClass.simpleName + ": " + (e.message ?: "").take(60) + ")", Toast.LENGTH_LONG).show()
                }
            } finally {
                updateAccountRow()
            }
        }
    }
}
