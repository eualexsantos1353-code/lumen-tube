package com.github.libretube.ui.fragments

import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import android.view.View
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.TrendingCategory
import com.github.libretube.api.obj.Playlists
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.constants.PreferenceKeys.HOME_TAB_CONTENT
import com.github.libretube.databinding.FragmentHomeBinding
import com.github.libretube.db.obj.PlaylistBookmark
import com.github.libretube.enums.PlaylistType
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.util.TextUtils
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.helpers.DownloadHelper
import com.github.libretube.helpers.NavigationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.github.libretube.extensions.toID
import com.github.libretube.ui.activities.SettingsActivity
import com.github.libretube.ui.adapters.CarouselPlaylist
import com.github.libretube.ui.adapters.CarouselPlaylistAdapter
import com.github.libretube.ui.adapters.VideoCardsAdapter
import com.github.libretube.ui.models.HomeViewModel
import com.github.libretube.ui.models.SubscriptionsViewModel
import com.github.libretube.ui.models.TrendsViewModel
import com.google.android.material.carousel.CarouselLayoutManager
import com.google.android.material.carousel.CarouselSnapHelper
import com.google.android.material.carousel.UncontainedCarouselStrategy
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar


class HomeFragment : Fragment(R.layout.fragment_home) {
    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val homeViewModel: HomeViewModel by activityViewModels()
    private val subscriptionsViewModel: SubscriptionsViewModel by activityViewModels()
    private val trendsViewModel: TrendsViewModel by activityViewModels()

    private val trendingAdapter = VideoCardsAdapter()
    private val feedAdapter = VideoCardsAdapter() // LUMEN TUBIO: "Pra você" row
    private val heroAdapter = com.github.libretube.ui.adapters.TubioHeroAdapter(
        onPlay = { id -> NavigationHelper.navigateVideo(requireContext(), PlayerData(id)) },
        onDownload = { id -> DownloadHelper.startDownloadDialog(requireContext(), childFragmentManager, id) },
        metaOf = { item -> TextUtils.formatViewsString(requireContext(), item.views ?: -1, item.uploaded, item.uploaderName) }
    )
    private val heroHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var accountRecsShown = false
    private var accountRecs: List<StreamItem> = emptyList()
    private val heroAutoScroll = object : Runnable {
        override fun run() {
            val pager = _binding?.tubioHeroPager ?: return
            val count = heroAdapter.itemCount
            if (count > 1) pager.setCurrentItem((pager.currentItem + 1) % count, true)
            heroHandler.postDelayed(this, HERO_INTERVAL_MS)
        }
    }
    private val channelsAdapter = com.github.libretube.ui.adapters.TubioChannelBubbleAdapter()
    private val watchingAdapter = VideoCardsAdapter(columnWidthDp = 250f)
    private val bookmarkAdapter = CarouselPlaylistAdapter(PlaylistType.PUBLIC)
    private val playlistAdapter = CarouselPlaylistAdapter(PlaylistType.PRIVATE)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = FragmentHomeBinding.bind(view)
        super.onViewCreated(view, savedInstanceState)

        binding.bookmarksRV.layoutManager = CarouselLayoutManager(UncontainedCarouselStrategy())
        binding.playlistsRV.layoutManager = CarouselLayoutManager(UncontainedCarouselStrategy())

        val bookmarksSnapHelper = CarouselSnapHelper()
        bookmarksSnapHelper.attachToRecyclerView(binding.bookmarksRV)

        val playlistsSnapHelper = CarouselSnapHelper()
        playlistsSnapHelper.attachToRecyclerView(binding.playlistsRV)

        binding.trendingRV.adapter = trendingAdapter
        binding.featuredRV.adapter = feedAdapter

        // LUMEN TUBIO: atalhos embaixo do banner
        listOf(binding.tubioQuickSubs, binding.tubioQuickWatchLater, binding.tubioQuickHistory, binding.tubioQuickTv)
            .forEach { it.isCheckable = false }
        binding.tubioQuickSubs.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_subscriptionsFragment)
        }
        binding.tubioQuickHistory.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_watchHistoryFragment)
        }
        binding.tubioQuickWatchLater.setOnClickListener {
            val ctx = requireContext()
            viewLifecycleOwner.lifecycleScope.launch {
                val id = withContext(Dispatchers.IO) {
                    runCatching { com.github.libretube.helpers.TubioWatchLater.playlistId(ctx) }.getOrNull()
                }
                NavigationHelper.navigatePlaylist(ctx, id, PlaylistType.PRIVATE)
            }
        }
        binding.tubioQuickTv.setOnClickListener { com.github.libretube.helpers.TubioCast.openMenu(requireActivity()) }
        binding.tubioHeroPager.adapter = heroAdapter
        binding.tubioHeroPager.offscreenPageLimit = 1
        binding.tubioHeroPager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = updateHeroDots(position)
        })
        binding.bookmarksRV.adapter = bookmarkAdapter
        binding.playlistsRV.adapter = playlistAdapter
        binding.playlistsRV.adapter?.registerAdapterDataObserver(object :
            RecyclerView.AdapterDataObserver() {
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
                super.onItemRangeRemoved(positionStart, itemCount)
                if (itemCount == 0) {
                    binding.playlistsRV.isGone = true
                    binding.playlistsTV.isGone = true
                }
            }
        })
        binding.watchingRV.adapter = watchingAdapter

        // LUMEN TUBIO: channel bubbles (red ring when live) and category chips
        binding.tubioChannelsRV.adapter = channelsAdapter
        subscriptionsViewModel.subscriptions.observe(viewLifecycleOwner) { updateChannelBubbles() }
        if (subscriptionsViewModel.subscriptions.value == null) {
            subscriptionsViewModel.fetchSubscriptions(requireContext())
        }
        setupTubioTabs()
        // LUMEN TUBIO: "Não tenho interesse" removes the card right away
        com.github.libretube.helpers.TubioHidden.changed.observe(viewLifecycleOwner) {
            feedAdapter.submitList(com.github.libretube.helpers.TubioHidden.filter(feedAdapter.currentList))
            trendingAdapter.submitList(com.github.libretube.helpers.TubioHidden.filter(trendingAdapter.currentList))
        }
        loadAccountRecommendations()

        with(homeViewModel) {
            trending.observe(viewLifecycleOwner, ::showTrending)
            feed.observe(viewLifecycleOwner, ::showFeed)
            bookmarks.observe(viewLifecycleOwner, ::showBookmarks)
            playlists.observe(viewLifecycleOwner, ::showPlaylists)
            continueWatching.observe(viewLifecycleOwner, ::showContinueWatching)
            isLoading.observe(viewLifecycleOwner, ::updateLoading)
        }

        binding.featuredTV.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_subscriptionsFragment)
        }

        binding.watchingTV.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_watchHistoryFragment)
        }

        binding.trendingTV.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_trendsFragment)
        }

        binding.playlistsTV.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_libraryFragment)
        }

        binding.bookmarksTV.setOnClickListener {
            findNavController().navigate(R.id.action_homeFragment_to_libraryFragment)
        }

        binding.refresh.setOnRefreshListener {
            binding.refresh.isRefreshing = true
            fetchHomeFeed()
        }

        binding.trendingRegion.setOnClickListener {
            TrendsFragment.showChangeRegionDialog(requireContext()) {
                fetchHomeFeed()
            }
        }

        val trendingCategories = MediaServiceRepository.instance.getTrendingCategories()
        binding.trendingCategory.isVisible = false // LUMEN TUBIO: chips instead
        binding.trendingCategory.setOnClickListener {
            val currentTrendingCategoryPref = PreferenceHelper.getString(
                PreferenceKeys.TRENDING_CATEGORY,
                TrendingCategory.GAMING.name
            ).let { categoryName -> trendingCategories.first { it.name == categoryName } }

            val categories = trendingCategories.map { category ->
                category to getString(category.titleRes)
            }

            var selected = trendingCategories.indexOf(currentTrendingCategoryPref)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.category)
                .setSingleChoiceItems(
                    categories.map { it.second }.toTypedArray(),
                    selected
                ) { _, checked ->
                    selected = checked
                }
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.okay) { _, _ ->
                    PreferenceHelper.putString(
                        PreferenceKeys.TRENDING_CATEGORY,
                        trendingCategories[selected].name
                    )
                    fetchHomeFeed()
                }
                .show()
        }

        binding.refreshButton.setOnClickListener {
            fetchHomeFeed()
        }

        binding.changeInstance.setOnClickListener {
            redirectToIntentSettings()
        }
    }

    override fun onResume() {
        super.onResume()

        // Avoid re-fetching when re-entering the screen if it was loaded successfully, except when
        // the value of trending region has changed
        val isTrendingRegionChanged = homeViewModel.trending.value?.let {
            it.second.region != PreferenceHelper.getTrendingRegion(requireContext())
        } == true

        if (homeViewModel.loadedSuccessfully.value == false || isTrendingRegionChanged) {
            fetchHomeFeed()
        }
        heroHandler.removeCallbacks(heroAutoScroll)
        heroHandler.postDelayed(heroAutoScroll, HERO_INTERVAL_MS)
    }

    override fun onPause() {
        heroHandler.removeCallbacks(heroAutoScroll)
        super.onPause()
    }

    override fun onDestroyView() {
        heroHandler.removeCallbacks(heroAutoScroll)
        super.onDestroyView()
        _binding = null
    }

    private fun fetchHomeFeed() {
        binding.nothingHere.isGone = true
        val defaultItems = resources.getStringArray(R.array.homeTabItemsValues)
        val visibleItems = PreferenceHelper.getStringSet(HOME_TAB_CONTENT, defaultItems.toSet())

        homeViewModel.loadHomeFeed(
            context = requireContext(),
            subscriptionsViewModel = subscriptionsViewModel,
            visibleItems = visibleItems,
            onUnusualLoadTime = ::showChangeInstanceSnackBar
        )
    }

    private fun showTrending(trends: Pair<TrendingCategory, TrendsViewModel.TrendingStreams>?) {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        if (trends == null) return
        val (category, trendingStreams) = trends

        // cache the loaded trends in the [TrendsViewModel] so that the trends don't need to be
        // reloaded there
        val region = PreferenceHelper.getTrendingRegion(requireContext())
        trendsViewModel.setStreamsForCategory(
            category,
            TrendsViewModel.TrendingStreams(region, trendingStreams.streams)
        )

        makeVisible(binding.trendingRV, binding.trendingTV)
        // LUMEN TUBIO: signed in + "Tudo" -> the account's recommendations stay here; a category tab shows its trending
        val tab = PreferenceHelper.getString("tubio_home_tab", "")
        if (accountRecsShown && tab.isEmpty()) {
            showAccountRecommendedRow()
            return
        }
        binding.tubioTrendingTitle.text = if (tab.isEmpty()) getString(R.string.tubio_recommended)
            else getString(R.string.tubio_trending_in, getString(category.titleRes))
        trendingAdapter.submitList(com.github.libretube.helpers.TubioHidden.filter(trendingStreams.streams).take(20))
        if (heroAdapter.itemCount == 0) showHero(trendingStreams.streams)
    }

    private fun showFeed(streamItems: List<StreamItem>?) {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        if (streamItems == null) return
        updateChannelBubbles()

        makeVisible(binding.featuredRV, binding.featuredTV)
        val feedVideos = streamItems.take(FOR_YOU_COUNT)

        if (accountRecsShown) return // "Pra você" already shows the account's own recommendations
        feedAdapter.submitList(com.github.libretube.helpers.TubioHidden.filter(feedVideos))
        showHero(streamItems)
    }

    /** "Recomendados" = the rest of the account's recommendations (after the 12 in "Pra você") */
    private fun showAccountRecommendedRow() {
        val b = _binding ?: return
        val rest = accountRecs.drop(FOR_YOU_COUNT).ifEmpty { accountRecs }
        if (rest.isEmpty()) return
        makeVisible(b.trendingRV, b.trendingTV)
        b.tubioTrendingTitle.setText(R.string.tubio_recommended)
        trendingAdapter.submitList(com.github.libretube.helpers.TubioHidden.filter(rest))
    }

    /** LUMEN TUBIO: when signed in, "Pra você" and the banner come from the account's YouTube home */
    private fun loadAccountRecommendations() {
        if (!com.github.libretube.helpers.TubioAccount.isLoggedIn) return
        viewLifecycleOwner.lifecycleScope.launch {
            var reason = ""
            val recs = runCatching { com.github.libretube.helpers.TubioAccount.homeRecommendations() }
                .onFailure { reason = it.javaClass.simpleName + ": " + (it.message ?: "").take(50) }
                .getOrNull().orEmpty()
                .filter { !it.isShort }
            val b = _binding ?: return@launch
            if (recs.isEmpty()) {
                // tell the user why "Pra você" is still the generic list, so it can be fixed
                android.widget.Toast.makeText(requireContext(),
                    getString(R.string.tubio_recs_failed, reason.ifEmpty { "0" }), android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            accountRecsShown = true
            accountRecs = recs
            makeVisible(b.featuredRV, b.featuredTV)
            feedAdapter.submitList(com.github.libretube.helpers.TubioHidden.filter(recs).take(FOR_YOU_COUNT))
            if (PreferenceHelper.getString("tubio_home_tab", "").isEmpty()) showAccountRecommendedRow()
            accountContinue = runCatching { com.github.libretube.helpers.TubioAccount.continueWatching() }.getOrDefault(emptyList())
            _binding?.let { bb ->
                if (accountContinue.isNotEmpty()) {
                    makeVisible(bb.watchingRV, bb.watchingTV)
                    watchingAdapter.submitList(mergeContinue())
                }
            }
            heroAdapter.submit(emptyList())
            showHero(recs)
        }
    }

    private fun showBookmarks(bookmarks: List<PlaylistBookmark>?) {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        if (bookmarks == null) return

        makeVisible(binding.bookmarksTV, binding.bookmarksRV)
        bookmarkAdapter.submitList(bookmarks.map { bookmark ->
            CarouselPlaylist(
                id = bookmark.playlistId,
                title = bookmark.playlistName,
                thumbnail = bookmark.thumbnailUrl
            )
        })
    }

    private fun showPlaylists(playlists: List<Playlists>?) {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        if (playlists == null) return

        makeVisible(binding.playlistsRV, binding.playlistsTV)
        playlistAdapter.submitList(playlists.map { playlist ->
            CarouselPlaylist(
                id = playlist.id!!,
                thumbnail = playlist.thumbnail,
                title = playlist.name
            )
        })
    }

    private fun showContinueWatching(unwatchedVideos: List<StreamItem>?) {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        if (unwatchedVideos == null) return

        makeVisible(binding.watchingRV, binding.watchingTV)
        localContinue = unwatchedVideos
        watchingAdapter.submitList(mergeContinue())
    }

    // LUMEN TUBIO: "Continue assistindo" also shows what you started on other devices (account history)
    private var localContinue: List<StreamItem> = emptyList()
    private var accountContinue: List<StreamItem> = emptyList()
    private fun mergeContinue(): List<StreamItem> {
        val ids = localContinue.mapNotNull { it.url }.toSet()
        return localContinue + accountContinue.filter { it.url !in ids }
    }

    private fun updateLoading(isLoading: Boolean) {
        if (isLoading) {
            showLoading()
        } else {
            hideLoading()
        }
    }

    private fun showLoading() {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        binding.progress.isVisible = !binding.refresh.isRefreshing
        binding.nothingHere.isVisible = false
        binding.scroll.alpha = 0.3f
    }

    private fun hideLoading() {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        binding.progress.isVisible = false
        binding.refresh.isRefreshing = false

        val hasContent = homeViewModel.loadedSuccessfully.value == true
        if (hasContent) {
            showContent()
        } else {
            showNothingHere()
        }
        binding.scroll.alpha = 1.0f
    }

    private fun showNothingHere() {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        binding.nothingHere.isVisible = true
        binding.scroll.isVisible = false
    }

    private fun showContent() {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        binding.nothingHere.isVisible = false
        binding.scroll.isVisible = true
    }

    private fun showChangeInstanceSnackBar() {
        val root = _binding?.root ?: return
        Snackbar
            .make(root, R.string.suggest_change_instance, Snackbar.LENGTH_LONG)
            .apply {
                setAction(R.string.change) {
                    redirectToIntentSettings()
                }
                show()
            }
    }

    private fun redirectToIntentSettings() {
        val settingsIntent = Intent(context, SettingsActivity::class.java).apply {
            putExtra(SettingsActivity.REDIRECT_KEY, SettingsActivity.REDIRECT_TO_INTENT_SETTINGS)
        }
        startActivity(settingsIntent)
    }

    private fun updateChannelBubbles() {
        val subs = subscriptionsViewModel.subscriptions.value.orEmpty()
        val live = homeViewModel.feed.value.orEmpty()
            .filter { it.isLive && !it.isUpcoming }
            .mapNotNull { it.uploaderUrl?.toID() }
            .toSet()
        _binding?.tubioChannelsRV?.isVisible = subs.isNotEmpty()
        _binding?.tubioChannelsTitle?.isVisible = subs.isNotEmpty()
        channelsAdapter.submit(subs, live)
    }

    /** LUMEN TUBIO: categories as underlined tabs (Tudo + trending categories) */
    private fun setupTubioTabs() {
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        val tabs = binding.tubioTabs
        tabs.removeAllTabs()
        val categories = MediaServiceRepository.instance.getTrendingCategories()
        val current = PreferenceHelper.getString("tubio_home_tab", "")
        tabs.addTab(tabs.newTab().setText(R.string.tubio_all).setTag(null), current.isEmpty())
        categories.forEach { category ->
            tabs.addTab(tabs.newTab().setText(category.titleRes).setTag(category.name), category.name == current)
        }
        tabs.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                val name = tab.tag as? String
                PreferenceHelper.putString("tubio_home_tab", name.orEmpty())
                PreferenceHelper.putString(PreferenceKeys.TRENDING_CATEGORY, name ?: categories.first().name)
                heroAdapter.submit(emptyList())
                fetchHomeFeed()
            }
            override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) = Unit
            override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                binding.scroll.smoothScrollTo(0, 0)
            }
        })
        binding.trendingCategory.isVisible = false
    }

    private fun showHero(items: List<StreamItem>) {
        if (!HERO_ENABLED) return // protótipo 2: sem banner, o Início começa nas categorias
        val binding = _binding ?: return // tela já fechada (saiu do Início antes de carregar)
        val picks = items.filter { !it.isShort && !it.isLive && !it.isUpcoming && it.url != null }.take(5)
        if (picks.isEmpty()) return
        val ctx = context ?: return
        heroAdapter.submit(picks)
        binding.tubioHeroPager.isVisible = true
        binding.tubioHeroDots.isVisible = picks.size > 1
        binding.tubioHeroDots.removeAllViews()
        val density = resources.displayMetrics.density
        repeat(picks.size) {
            binding.tubioHeroDots.addView(View(ctx).apply {
                background = androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.tubio_dot)
                layoutParams = android.widget.LinearLayout.LayoutParams((7 * density).toInt(), (7 * density).toInt()).apply {
                    marginStart = (4 * density).toInt(); marginEnd = (4 * density).toInt()
                }
            })
        }
        updateHeroDots(binding.tubioHeroPager.currentItem)
    }

    private fun updateHeroDots(position: Int) {
        val dots = _binding?.tubioHeroDots ?: return
        val density = resources.displayMetrics.density
        for (i in 0 until dots.childCount) {
            val dot = dots.getChildAt(i)
            dot.alpha = if (i == position) 1f else 0.35f
            dot.layoutParams = dot.layoutParams.apply { width = ((if (i == position) 22 else 7) * density).toInt() }
        }
    }

    private fun makeVisible(vararg views: View) {
        views.forEach { it.isVisible = true }
    }
    companion object {
        private const val HERO_INTERVAL_MS = 6000L
        private const val HERO_ENABLED = false
        private const val FOR_YOU_COUNT = 6
    }
}
