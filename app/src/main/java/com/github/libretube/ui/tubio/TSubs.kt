package com.github.libretube.ui.tubio

import com.github.libretube.helpers.PreferenceHelper

/** subscriber counts learnt while videos are opened (the subscriptions list itself doesn't bring them) */
object TSubs {
    private const val KEY = "tubio_sub_counts"
    private val map: MutableMap<String, Long> by lazy {
        PreferenceHelper.getString(KEY, "").split(',').mapNotNull { p ->
            val (k, v) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            v.toLongOrNull()?.let { k to it }
        }.toMap().toMutableMap()
    }
    fun count(id: String): Long? = map[id]
    fun learn(id: String?, n: Long) {
        if (id.isNullOrEmpty() || n <= 0 || map[id] == n) return
        map[id] = n
        PreferenceHelper.putString(KEY, map.entries.toList().takeLast(400).joinToString(",") { "${it.key}:${it.value}" })
    }
}
