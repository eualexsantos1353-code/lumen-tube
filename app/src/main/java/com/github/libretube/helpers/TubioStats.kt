package com.github.libretube.helpers

import java.time.LocalDate

/**
 * LUMEN TUBIO: "Seu ano" — seconds watched per day, kept on this phone (counts from this version on).
 * Stored as "2026-12-22:3600,2026-12-23:120" in prefs; only the last ~400 days are kept.
 */
object TubioStats {
    private const val KEY = "tubio_stats_days"
    private var cache: MutableMap<LocalDate, Int>? = null
    private var pending = 0

    @Synchronized
    fun days(): MutableMap<LocalDate, Int> {
        cache?.let { return it }
        val map = mutableMapOf<LocalDate, Int>()
        PreferenceHelper.getString(KEY, "").split(',').forEach { part ->
            val (d, s) = part.split(':').takeIf { it.size == 2 } ?: return@forEach
            runCatching { map[LocalDate.parse(d)] = s.toInt() }
        }
        cache = map
        return map
    }

    @Synchronized
    fun addSeconds(sec: Int) {
        val map = days()
        val today = LocalDate.now()
        map[today] = (map[today] ?: 0) + sec
        pending += sec
        if (pending >= 30) { // write every 30 s of watching
            pending = 0
            val cut = today.minusDays(400)
            map.keys.removeAll { it.isBefore(cut) }
            PreferenceHelper.putString(KEY, map.entries.joinToString(",") { "${it.key}:${it.value}" })
        }
    }

    class Year(val hours: Int, val activeDays: Int, val streak: Int, val bestDay: Int)

    fun year(): Year {
        val map = days()
        val today = LocalDate.now()
        val thisYear = map.filterKeys { it.year == today.year }
        var streak = 0
        var d = today
        if ((map[d] ?: 0) == 0) d = d.minusDays(1)
        while ((map[d] ?: 0) > 0) { streak++; d = d.minusDays(1) }
        return Year(
            hours = thisYear.values.sum() / 3600,
            activeDays = thisYear.count { it.value > 0 },
            streak = streak,
            bestDay = (thisYear.values.maxOrNull() ?: 0) / 60
        )
    }
}
