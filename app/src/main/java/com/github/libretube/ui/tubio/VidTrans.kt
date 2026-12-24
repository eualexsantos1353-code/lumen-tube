package com.github.libretube.ui.tubio

import com.github.libretube.api.obj.ChapterSegment
import com.github.libretube.music.V
import com.github.libretube.music.VTrans

/** VIBE: title, description and chapters of a video in Portuguese, translated on the phone; the original is always kept */
object VidTrans {
    /** [src] = the texts it was made from: when they change (the description may come later) it is made again */
    class R(val from: String, val title: String?, val desc: String?, val chapters: Map<String, String>, val src: Int)
    private val kept = LinkedHashMap<String, R>()
    @Volatile private var now: R? = null
    fun of(id: String) = kept[id]
    fun use(id: String?) { now = id?.let { kept[it] } }
    fun source(title: String, desc: String, chapters: List<ChapterSegment>) = (title + "\u0000" + desc + "\u0000" + chapters.joinToString("|") { it.title }).hashCode()
    /** the name of a chapter as it is shown */
    fun chapter(t: String): String = if (V.transTalk) now?.chapters?.get(t) ?: t else t

    /** what has to be translated: language of the title and, line by line, of the description (null = stays as it is) */
    class Plan(val title: String?, val lines: List<String?>, val base: String?, val html: Boolean) {
        val languages get() = (listOf(title, base) + lines).filterNotNull().distinct()
        /** the title is settled already: only the description and the chapters are left */
        fun rest(chapters: Boolean) = Plan(null, lines, base.takeIf { chapters || lines.any { it != null } }, html)
    }
    private val fixed = Regex("<a [^>]*>.*?</a>|<[^>]+>|&#?\\w+;|https?://\\S+|www\\.\\S+|[@#][\\w.\\-]+|(?:\\d{1,2}:)?\\d{1,2}:\\d{2}")
    private fun clean(t: String) = t.replace(fixed, " ")
    private fun letters(t: String) = t.count { it.isLetter() }
    private fun split(desc: String, html: Boolean) = desc.split(Regex(if (html) "<br\\s*/?>|\n" else "\n"))
    private const val MAX = 200
    /** "Music: Satinder Sartaaj": after the colon there are only names, and a translated name is a wrong name */
    private fun credit(l: String): Boolean { val w = l.substringAfter(":", "").split(" ").filter { x -> x.any { it.isLetter() } }; return w.size in 1..6 && letters(l) < 60 && w.all { x -> x.first { it.isLetter() }.isUpperCase() } }

    /**
     * A description is full of names, links and tags and may mix languages: each line is looked at on its own. The language of
     * the title is the one expected when a line isn't clear; short lines that aren't clear (names, credits) stay as they are.
     */
    suspend fun plan(title: String, desc: String): Plan {
        val html = Regex("<br|<a ").containsMatchIn(desc); val lines = split(desc, html).take(MAX).map { clean(it).trim() }
        val seen = lines.map { if (letters(it) < 6) "" else VTrans.detect(it) }
        val t = VTrans.detect(clean(title)); val tt = VTrans.usable(t)
        val whole = VTrans.usable(VTrans.detect(lines.joinToString("\n").take(3000)))
        // the most written language that isn't Portuguese, counting only lines long enough to be sure
        val most = lines.indices.filter { letters(lines[it]) >= 20 }.mapNotNull { i -> VTrans.usable(seen[i])?.let { it to letters(lines[i]) } }.groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
        val base = tt ?: whole ?: most
        val each = lines.mapIndexed { i, l ->
            val n = letters(l); val s = seen[i]; val u = VTrans.usable(s)
            when {
                n < 6 || s.startsWith("pt") || credit(l) -> null
                u == null -> if (n >= 35) base else null
                u == base || u == whole || u == most -> u
                // another language in a short line is almost always a wrong guess
                else -> if (n >= 60) u else if (n >= 35) base else null
            }
        }
        return Plan(tt ?: if (t == "und" && letters(title) >= 15) whole ?: most else null, each, base.takeIf { tt != null || each.any { it != null } }, html)
    }

    /** links, @names, #tags and times stay as they are; only what is between them is translated */
    private suspend fun line(t: String, tag: String): String {
        val out = StringBuilder(); var at = 0
        suspend fun piece(p: String) { if (letters(p) < 3) out.append(p) else { val s = p.takeWhile { it.isWhitespace() }; val e = p.takeLastWhile { it.isWhitespace() }; out.append(s).append(VTrans.texts(listOf(p.trim()), tag)[0]).append(e) } }
        for (m in fixed.findAll(t)) { piece(t.substring(at, m.range.first)); out.append(m.value); at = m.range.last + 1 }
        piece(t.substring(at)); return out.toString()
    }

    /** [yt] = the title in Portuguese that came from YouTube itself, made from the language [from] */
    suspend fun make(id: String, title: String, desc: String, chapters: List<ChapterSegment>, p: Plan, yt: String? = null, from: String? = null): R {
        val name = yt ?: p.title?.let { VTrans.texts(listOf(title), it)[0] }
        val body = if (p.lines.all { it == null }) null else split(desc, p.html).mapIndexed { i, l ->
            val tag = p.lines.getOrNull(i) ?: return@mapIndexed l
            // one line that fails stays in the original, the others go on
            try { line(l, tag) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { l }
        }.joinToString(if (p.html) "<br>" else "\n")
        val tag = (p.title ?: p.base)?.takeIf { chapters.isNotEmpty() && !VTrans.detect(chapters.joinToString(". ") { it.title }).startsWith("pt") }
        val ch = if (tag == null) emptyMap() else chapters.map { it.title }.distinct().let { l -> l.zip(VTrans.texts(l, tag)).toMap() }
        return R((from ?: p.title ?: p.lines.firstOrNull { it != null } ?: p.base).orEmpty(), name, body, ch, source(title, desc, chapters)).also { kept.remove(id); kept[id] = it; while (kept.size > 30) kept.remove(kept.keys.first()) }
    }
}
