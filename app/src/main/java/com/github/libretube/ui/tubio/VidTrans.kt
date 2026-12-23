package com.github.libretube.ui.tubio

import com.github.libretube.api.obj.ChapterSegment
import com.github.libretube.music.V
import com.github.libretube.music.VTrans

/** VIBE: title, description and chapters of a video in Portuguese, translated on the phone; the original is always kept */
object VidTrans {
    class R(val from: String, val title: String?, val desc: String?, val chapters: Map<String, String>)
    private val kept = LinkedHashMap<String, R>()
    @Volatile private var now: R? = null
    fun of(id: String) = kept[id]
    fun use(id: String?) { now = id?.let { kept[it] } }
    /** the name of a chapter as it is shown */
    fun chapter(t: String): String = if (V.transVideo) now?.chapters?.get(t) ?: t else t

    /** language of the title and of the text, each on its own: a Portuguese title may have an English description */
    suspend fun languages(title: String, desc: String): Pair<String?, String?> {
        val d = if (desc.count { it.isLetter() } > 20) VTrans.detect(clean(desc).take(1500)) else null
        val t = VTrans.detect(clean(title))
        return (if (t == "und") d else t).let { VTrans.usable(it) } to VTrans.usable(d)
    }
    private val fixed = Regex("<a [^>]*>.*?</a>|<[^>]+>|&#?\\w+;|https?://\\S+|www\\.\\S+|[@#][\\w.\\-]+|(?:\\d{1,2}:)?\\d{1,2}:\\d{2}")
    private fun clean(t: String) = t.replace(fixed, " ")

    /** links, @names, #tags and times stay as they are; only what is between them is translated */
    private suspend fun line(t: String, tag: String): String {
        if (t.count { it.isLetter() } < 3) return t
        val out = StringBuilder(); var at = 0
        suspend fun piece(p: String) { if (p.count { it.isLetter() } < 3) out.append(p) else { val s = p.takeWhile { it.isWhitespace() }; val e = p.takeLastWhile { it.isWhitespace() }; out.append(s).append(VTrans.texts(listOf(p.trim()), tag)[0]).append(e) } }
        for (m in fixed.findAll(t)) { piece(t.substring(at, m.range.first)); out.append(m.value); at = m.range.last + 1 }
        piece(t.substring(at)); return out.toString()
    }

    suspend fun make(id: String, title: String, desc: String, chapters: List<ChapterSegment>, tt: String?, td: String?): R {
        val name = tt?.let { VTrans.texts(listOf(title), it)[0] }
        val body = if (td == null) null else { val html = Regex("<br|<a ").containsMatchIn(desc); desc.split(Regex(if (html) "<br\\s*/?>|\n" else "\n")).mapIndexed { i, l -> if (i < 120) line(l, td) else l }.joinToString(if (html) "<br>" else "\n") }
        val tag = td ?: tt
        val ch = if (tag == null) emptyMap() else chapters.map { it.title }.distinct().let { l -> l.zip(VTrans.texts(l, tt ?: tag)).toMap() }
        return R((tt ?: td).orEmpty(), name, body, ch).also { kept[id] = it; while (kept.size > 30) kept.remove(kept.keys.first()) }
    }
}
