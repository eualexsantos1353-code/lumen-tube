package com.github.libretube.ui.sheets

import android.os.Bundle
import android.util.Log
import androidx.core.os.bundleOf
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.constants.IntentData
import com.github.libretube.enums.ShareObjectType
import com.github.libretube.enums.menuoption.ChannelBottomSheetItem
import com.github.libretube.extensions.TAG
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.BackgroundHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.ShareHelper
import com.github.libretube.obj.ChannelIdentifier
import com.github.libretube.obj.ShareData
import com.github.libretube.parcelable.PlayerData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dialog with different options for a selected video.
 *
 * Needs the [channelId] to load the content from the right video.
 */
class ChannelOptionsBottomSheet : BaseBottomSheet() {
    private lateinit var channelId: String
    private var channelName: String? = null
    private var subscribed: Boolean = false
    private var channelAvatar: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        channelId = arguments?.getString(IntentData.channelId)!!
        channelName = arguments?.getString(IntentData.channelName)
        channelAvatar = arguments?.getString(IntentData.channelAvatar)
        subscribed = arguments?.getBoolean(IntentData.isSubscribed, false) ?: false

        setTitle(channelName)

        // List that stores the different menu options. In the future could be add more options here.
        val optionsList = mutableListOf(
            ChannelBottomSheetItem.Share,
            ChannelBottomSheetItem.PlayLatestVideos,
            ChannelBottomSheetItem.PlayOnBackground
        )
        if (subscribed) optionsList.add(ChannelBottomSheetItem.AddToGroup)
        // LUMEN TUBIO: download this channel's new videos by itself (Wi-Fi)
        optionsList.add(
            if (com.github.libretube.workers.TubioAutoDownloadWorker.isFavorite(channelId)) ChannelBottomSheetItem.AutoDownloadOff
            else ChannelBottomSheetItem.AutoDownloadOn
        )

        setItems(optionsList) { which ->
            when (optionsList[which]) {
                ChannelBottomSheetItem.Share -> {
                    ShareHelper.shareLink(
                        parentFragmentManager, requireContext(), channelId,
                        ShareObjectType.CHANNEL,
                        ShareData(
                            title = channelName,
                            previewImageUrl = channelAvatar
                        )
                    )
                }

                ChannelBottomSheetItem.AutoDownloadOn -> {
                    com.github.libretube.workers.TubioAutoDownloadWorker.setFavorite(requireContext(), channelId, true)
                    android.widget.Toast.makeText(requireContext(), com.github.libretube.R.string.tubio_auto_dl_enabled, android.widget.Toast.LENGTH_LONG).show()
                }

                ChannelBottomSheetItem.AutoDownloadOff -> {
                    com.github.libretube.workers.TubioAutoDownloadWorker.setFavorite(requireContext(), channelId, false)
                }

                ChannelBottomSheetItem.AddToGroup -> {
                    val sheet = AddChannelToGroupSheet().apply {
                        arguments = bundleOf(IntentData.channelId to channelId)
                    }
                    sheet.show(parentFragmentManager, null)
                }

                ChannelBottomSheetItem.PlayLatestVideos -> {
                    try {
                        val channel = withContext(Dispatchers.IO) {
                            MediaServiceRepository.instance.getChannel(
                                ChannelIdentifier.Id(channelId)
                            )
                        }
                        channel.relatedStreams.firstOrNull()?.url?.toID()?.let {
                            NavigationHelper.navigateVideo(
                                requireContext(),
                                PlayerData(
                                    it,
                                    channelId = channelId
                                )
                            )
                        }
                    } catch (e: Exception) {
                        Log.e(TAG(), e.toString())
                    }
                }

                ChannelBottomSheetItem.PlayOnBackground -> {
                    try {
                        val channel = withContext(Dispatchers.IO) {
                            MediaServiceRepository.instance.getChannel(
                                ChannelIdentifier.Id(channelId)
                            )
                        }
                        channel.relatedStreams.firstOrNull()?.url?.toID()?.let {
                            BackgroundHelper.playOnBackground(
                                requireContext(),
                                PlayerData(
                                    videoId = it,
                                    channelId = channelId
                                )
                            )
                        }
                    } catch (e: Exception) {
                        Log.e(TAG(), e.toString())
                    }
                }
            }
        }
    }
}
