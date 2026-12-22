package com.github.libretube.helpers

import android.content.Context
import com.github.libretube.R
import com.github.libretube.api.PlaylistsHelper
import com.github.libretube.api.obj.StreamItem

/** LUMEN TUBIO: "Salvar em Assistir mais tarde" = a playlist with that name, created on first use */
object TubioWatchLater {
    suspend fun playlistId(context: Context): String? {
        val name = context.getString(R.string.tubio_watch_later)
        PlaylistsHelper.getPlaylists().firstOrNull { it.name == name }?.id?.let { return it }
        PlaylistsHelper.createPlaylist(name)
        return PlaylistsHelper.getPlaylists().firstOrNull { it.name == name }?.id
    }

    suspend fun add(context: Context, item: StreamItem) {
        val id = playlistId(context) ?: error("no playlist")
        PlaylistsHelper.addToPlaylist(id, item)
    }
}
