package com.github.libretube.ui.tubio

import com.github.libretube.api.JsonHelper
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.PreferenceHelper

/**
 * LUMEN TUBIO: the videos the user put in the queue by hand. They come before anything else in "A seguir", are kept
 * when another video is opened or the app is closed, and leave the list when they start playing.
 */
object TQueue {
    private const val KEY = "tubio_queue"
    private var list: List<StreamItem>? = null

    @Synchronized
    fun items(): List<StreamItem> = list ?: runCatching {
        JsonHelper.json.decodeFromString<List<StreamItem>>(PreferenceHelper.getString(KEY, ""))
    }.getOrDefault(emptyList()).also { list = it }

    @Synchronized
    private fun set(l: List<StreamItem>) {
        list = l.take(100)
        runCatching { PreferenceHelper.putString(KEY, JsonHelper.json.encodeToString(list!!)) }
    }

    private fun StreamItem.vid() = url?.toID()
    fun has(id: String) = items().any { it.vid() == id }
    fun addNext(i: StreamItem) = set(listOf(i) + items().filter { it.vid() != i.vid() })
    fun addLast(i: StreamItem) = set(items().filter { it.vid() != i.vid() } + i)
    fun remove(id: String?) { if (id != null && has(id)) set(items().filter { it.vid() != id }) }
    fun next(currentId: String?): StreamItem? = items().firstOrNull { it.vid() != currentId }
}
