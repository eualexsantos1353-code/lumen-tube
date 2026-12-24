package com.github.libretube.api

import com.github.libretube.helpers.TubioAccount
import com.github.libretube.ui.tubio.TDemo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * VIBE: the title exactly as the channel wrote it (public oEmbed, no login). YouTube itself translates titles in its lists;
 * this is what tells a translated one from an original. null = it couldn't be checked, and then nobody says "translated".
 */
object YtTitle {
    private val kept = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, String>() { override fun removeEldestEntry(e: Map.Entry<String, String>?) = size > 200 })
    suspend fun original(id: String): String? = kept[id] ?: withContext(Dispatchers.IO) {
        (if (TDemo.on) TDemo.original(id) else TubioAccount.oembed(id)?.optString("title"))?.trim()?.takeIf { it.isNotEmpty() }?.also { kept[id] = it }
    }
    fun same(a: String, b: String) = a.filter { !it.isWhitespace() }.equals(b.filter { !it.isWhitespace() }, true)
}
