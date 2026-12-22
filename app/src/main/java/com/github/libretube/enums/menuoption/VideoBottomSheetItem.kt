package com.github.libretube.enums.menuoption

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.libretube.R
import com.github.libretube.obj.bottomsheetitem.BottomSheetItem
import com.github.libretube.obj.bottomsheetitem.BottomSheetItemTitle

sealed class VideoBottomSheetItem(
    @StringRes titleStringRes: Int,
    @DrawableRes drawableRes: Int,
) : BottomSheetItem(
    title = BottomSheetItemTitle.StringResource(titleStringRes),
    drawable = drawableRes,
) {
    data object PlayOnBackground : VideoBottomSheetItem(
        titleStringRes = R.string.playOnBackground,
        drawableRes = R.drawable.ic_headphones,
    )

    data object PlayNext : VideoBottomSheetItem(
        titleStringRes = R.string.play_next,
        drawableRes = R.drawable.ic_playlist,
    )

    data object AddToQueue : VideoBottomSheetItem(
        titleStringRes = R.string.add_to_queue,
        drawableRes = R.drawable.ic_queue,
    )

    data object MarkAsUnwatched : VideoBottomSheetItem(
        titleStringRes = R.string.mark_as_unwatched,
        drawableRes = R.drawable.ic_eye_crossed_out,
    )

    data object MarkAsWatched : VideoBottomSheetItem(
        titleStringRes = R.string.mark_as_watched,
        drawableRes = R.drawable.ic_eye,
    )

    data object AddToPlaylist : VideoBottomSheetItem(
        titleStringRes = R.string.addToPlaylist,
        drawableRes = R.drawable.ic_playlist_add,
    )

    data object Download : VideoBottomSheetItem(
        titleStringRes = R.string.download,
        drawableRes = R.drawable.ic_download,
    )

    data object Share : VideoBottomSheetItem(
        titleStringRes = R.string.share,
        drawableRes = R.drawable.ic_share,
    )

    // LUMEN TUBIO: YouTube-style menu
    data object WatchLater : VideoBottomSheetItem(
        titleStringRes = R.string.tubio_watch_later_save,
        drawableRes = R.drawable.ic_time_outlined,
    )

    data object NotInterested : VideoBottomSheetItem(
        titleStringRes = R.string.tubio_not_interested,
        drawableRes = R.drawable.ic_block,
    )

    data object DontRecommendChannel : VideoBottomSheetItem(
        titleStringRes = R.string.tubio_dont_recommend_channel,
        drawableRes = R.drawable.ic_person_off,
    )

    data object SendToTv : VideoBottomSheetItem(
        titleStringRes = R.string.tubio_send_to_tv,
        drawableRes = R.drawable.ic_cast,
    )
}