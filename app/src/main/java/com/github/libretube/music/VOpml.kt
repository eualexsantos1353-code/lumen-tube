package com.github.libretube.music

import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/** VIBE: the list of followed programs in the format that almost every podcast app reads */
object VOpml {
    class Line(val title: String, val url: String)
    const val FILE = "vibe-podcasts.opml"

    fun read(i: InputStream, x: XmlPullParser): List<Line> {
        x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); x.setInput(i, null)
        runCatching { x.setProperty("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        val out = LinkedHashMap<String, Line>()
        while (out.size < 500) {
            val e = try { x.next() } catch (e: Exception) { if (out.isEmpty()) throw e else break }
            if (e == XmlPullParser.END_DOCUMENT) break
            if (e != XmlPullParser.START_TAG || !x.name.equals("outline", true)) continue
            fun a(n: String) = (0 until x.attributeCount).firstOrNull { x.getAttributeName(it).equals(n, true) }?.let { x.getAttributeValue(it) }?.trim().orEmpty()
            val u = a("xmlUrl").ifEmpty { a("url") }; if (!u.startsWith("http", true)) continue
            out.getOrPut(key(u)) { Line(a("title").ifEmpty { a("text") }, u) }
        }
        return out.values.toList()
    }
    /** the same address written in two ways is the same program */
    fun key(u: String) = u.trim().lowercase().substringAfter("://").removePrefix("www.").trimEnd('/')

    private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").filter { it >= ' ' }
    fun write(l: List<Line>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n  <head><title>Podcasts do Vibe</title></head>\n  <body>\n")
        l.forEach { append("    <outline type=\"rss\" text=\"${esc(it.title)}\" title=\"${esc(it.title)}\" xmlUrl=\"${esc(it.url)}\"/>\n") }
        append("  </body>\n</opml>\n")
    }
}
