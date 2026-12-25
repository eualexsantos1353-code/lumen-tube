package com.github.libretube.music

import com.github.libretube.LibreTubeApp
import com.github.libretube.ui.tubio.TDemo
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** VIBE: "Vem aí": asked once a day, about the artists followed and the most heard ones */
object VSoon {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs by lazy { LibreTubeApp.instance.getSharedPreferences("vibe_soon", android.content.Context.MODE_PRIVATE) }
    private fun who() = (MLib.saved.artists.map { it.title } + MApi.account.artists.take(8).map { it.title } + VStats.data.artists.entries.sortedByDescending { it.value }.map { it.key } + if (TDemo.on) listOf("Maria Alves", "Play DMF") else emptyList()).map { it.substringBefore(",").trim() }.filter { it.isNotEmpty() }.distinct().take(25)
    suspend fun load(): List<MApi.Soon> {
        val w = who(); if (w.isEmpty()) return emptyList(); val k = "${LocalDate.now()}|${w.sorted().hashCode()}"
        if (!TDemo.on && prefs.getString("k", "") == k) return runCatching { json.decodeFromString<List<MApi.Soon>>(prefs.getString("l", "[]")!!) }.getOrDefault(emptyList())
        val l = MApi.soon(w); prefs.edit().putString("k", k).putString("l", json.encodeToString(l)).apply(); return l
    }
    fun day(t: String): String = runCatching { val d = LocalDate.parse(t); val n = ChronoUnit.DAYS.between(LocalDate.now(), d)
        val x = d.format(java.time.format.DateTimeFormatter.ofPattern(if (d.year == LocalDate.now().year || n < 200) "d 'de' MMMM" else "d 'de' MMMM 'de' yyyy", java.util.Locale("pt", "BR")))
        when (n) { 1L -> "amanhã"; in 2..13 -> "em $n dias, $x"; else -> x } }.getOrDefault(t)
}
