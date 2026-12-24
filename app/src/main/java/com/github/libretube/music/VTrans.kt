package com.github.libretube.music

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * VIBE: the lyrics in Portuguese, translated by the phone itself (Google's ML Kit): the words are not sent to anybody.
 * Each language is a package downloaded once; it is an automatic translation and the player says so.
 */
object VTrans {
    private suspend fun <R> Task<R>.get(): R = suspendCancellableCoroutine { k -> addOnSuccessListener { if (k.isActive) k.resume(it) }; addOnFailureListener { if (k.isActive) k.resumeWithException(it) } }
    private val langs = HashMap<String, String?>(); private val done = HashMap<String, List<String>>()
    private fun key(l: Lyrics) = l.lines.size.toString() + "/" + l.lines.take(12).joinToString("|") { it.text }.hashCode()

    /** the language of the lyrics when it can be translated; null = Portuguese, unknown or without a package */
    suspend fun language(l: Lyrics): String? {
        val k = key(l); if (k in langs) return langs[k]
        val r = usable(detect(l.lines.map { it.text }.filter { it.isNotBlank() }.distinct().joinToString("\n").take(3000)))
        langs[k] = r; return r
    }
    /** "und" when it can't tell */
    suspend fun detect(text: String): String { if (text.count { it.isLetter() } < 6) return "und"; val c = LanguageIdentification.getClient(); return try { c.identifyLanguage(text).get() } finally { c.close() } }
    /** "ja-Latn" and the like are written with our letters: the translator doesn't read them */
    fun usable(t: String?): String? = if (t == null || t == "und" || t.startsWith("pt") || t.endsWith("-Latn")) null else TranslateLanguage.fromLanguageTag(t)
    private val said = HashMap<String, String>()
    /** languages the user agreed to download with mobile data (until the app is closed) */
    val okay: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    suspend fun texts(l: List<String>, tag: String): List<String> {
        val t = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(tag).setTargetLanguage(TranslateLanguage.PORTUGUESE).build())
        return try { t.downloadModelIfNeeded(DownloadConditions.Builder().build()).get(); if (said.size > 800) said.clear()
            l.map { x -> if (x.none { c -> c.isLetter() }) x else said["$tag|$x"] ?: try { t.translate(x).get().also { r -> said["$tag|$x"] = r } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { x } } } finally { t.close() }
    }
    fun name(tag: String) = java.util.Locale.forLanguageTag(tag).getDisplayLanguage(java.util.Locale("pt", "BR")).ifEmpty { tag }
    /** everything needed is already on the phone (English is the bridge between any two languages) */
    suspend fun has(tag: String): Boolean { val m = RemoteModelManager.getInstance(); return listOf(tag, "pt").filter { it != "en" }.all { m.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).get() } }

    suspend fun lines(l: Lyrics, tag: String): List<String> {
        val k = key(l); done[k]?.let { return it }
        val t = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(tag).setTargetLanguage(TranslateLanguage.PORTUGUESE).build())
        return try {
            t.downloadModelIfNeeded(DownloadConditions.Builder().build()).get()
            val once = HashMap<String, String>()
            l.lines.map { x -> if (x.text.none { it.isLetter() }) "" else once.getOrPut(x.text) { t.translate(x.text).get() } }.also { if (done.size > 30) done.clear(); done[k] = it }
        } finally { t.close() }
    }
}
