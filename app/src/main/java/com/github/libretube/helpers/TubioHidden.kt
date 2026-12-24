package com.github.libretube.helpers

import androidx.lifecycle.MutableLiveData
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID

/**
 * LUMEN TUBIO: "Não tenho interesse" / "Não recomendar o canal" on this phone. Hidden items disappear right away
 * from the home lists; the same choice is also sent to YouTube (see TubioAccount.sendFeedback).
 */
object TubioHidden {
    private const val KEY_VIDEOS = "tubio_hidden_videos"
    private const val KEY_CHANNELS = "tubio_hidden_channels"

    /** bumps every time something is hidden, so open screens can filter their lists again */
    val changed = MutableLiveData(0)

    private fun set(key: String) = PreferenceHelper.getStringSet(key, emptySet())

    fun hideVideo(videoId: String) {
        PreferenceHelper.putStringSet(KEY_VIDEOS, set(KEY_VIDEOS) + videoId)
        changed.postValue((changed.value ?: 0) + 1)
    }

    /** the same, and the next recommendations learn from it */
    fun hideVideo(item: StreamItem) { VTaste.refused(item, false); item.url?.toID()?.let { hideVideo(it) } }

    /** undo of "Não gostei" */
    fun showVideo(videoId: String) {
        VTaste.accepted(videoId)
        PreferenceHelper.putStringSet(KEY_VIDEOS, set(KEY_VIDEOS) - videoId)
        changed.postValue((changed.value ?: 0) + 1)
    }

    /** channel id when known, otherwise the channel name (account recommendations only carry the name) */
    fun hideChannel(item: StreamItem) {
        VTaste.refused(item, true)
        val keys = listOfNotNull(item.uploaderUrl?.toID()?.takeIf { it.isNotEmpty() }, channelName(item))
        PreferenceHelper.putStringSet(KEY_CHANNELS, set(KEY_CHANNELS) + keys)
        changed.postValue((changed.value ?: 0) + 1)
    }

    private fun channelName(item: StreamItem) = item.uploaderName?.substringBefore(" · ")?.trim()?.takeIf { it.isNotEmpty() }

    /** "Esconder Shorts" (Ajustes) */
    const val KEY_HIDE_SHORTS = "tubio_hide_shorts"
    val hideShorts get() = PreferenceHelper.getBoolean(KEY_HIDE_SHORTS, false)

    fun hideShorts(on: Boolean) { PreferenceHelper.putBoolean(KEY_HIDE_SHORTS, on); changed.postValue((changed.value ?: 0) + 1) }

    fun isHidden(item: StreamItem): Boolean {
        if (item.isShort && hideShorts) return true
        val id = item.url?.toID()
        if (id != null && id in set(KEY_VIDEOS)) return true
        val channels = set(KEY_CHANNELS)
        if (channels.isEmpty()) return false
        val chId = item.uploaderUrl?.toID()
        return (chId != null && chId in channels) || channelName(item)?.let { it in channels } == true
    }

    fun filter(list: List<StreamItem>) = list.filterNot { isHidden(it) }
}
