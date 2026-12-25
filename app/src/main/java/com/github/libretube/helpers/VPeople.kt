package com.github.libretube.helpers

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * VIBE for TV: who is watching. The first person uses the plain files of the app; each other one has files with a mark in the
 * name, so nothing of one shows to the other. Changing the person opens the app again. Here only the name and the photo are kept.
 */
object VPeople {
    const val FILE = "vibe_people"
    class Person(val id: String, val name: String, val photo: String, val guest: Boolean)
    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    @Volatile private var kept: String? = null
    fun current(c: Context): String = kept ?: prefs(c).getString("now", "").orEmpty().also { kept = it }
    /** what goes in the name of the files; nothing for the first person */
    fun mark(c: Context) = current(c)
    fun all(c: Context): List<Person> = runCatching { JSONArray(prefs(c).getString("all", "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Person(it.getString("id"), it.optString("name"), it.optString("photo"), it.optBoolean("guest")) } } } }.getOrDefault(emptyList())
    private fun write(c: Context, l: List<Person>) = prefs(c).edit().putString("all", JSONArray(l.map { JSONObject().put("id", it.id).put("name", it.name).put("photo", it.photo).put("guest", it.guest) }).toString()).commit()
    fun save(c: Context, p: Person) { val l = all(c); write(c, if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p) }
    fun drop(c: Context, id: String) { write(c, all(c).filter { it.id != id }) }
    /** a free place for somebody new */
    fun free(c: Context): String { val used = all(c).map { it.id }; if ("" !in used) return ""; var n = 2; while ("p$n" in used) n++; return "p$n" }
    /** only takes effect when the app opens again */
    fun choose(c: Context, id: String) { prefs(c).edit().putString("now", id).commit() }
}
