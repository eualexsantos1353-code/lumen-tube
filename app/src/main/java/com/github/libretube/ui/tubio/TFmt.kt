package com.github.libretube.ui.tubio

import com.github.libretube.api.obj.StreamItem
import java.util.Locale

/** numbers, dates and lengths written the way the prototype writes them */
object TFmt {
    private val br = Locale("pt", "BR")

    fun count(n: Long): String = when {
        n >= 1_000_000_000 -> dec(n / 1e9) + " bi"
        n >= 1_000_000 -> dec(n / 1e6) + " mi"
        n >= 1_000 -> dec(n / 1e3) + " mil"
        else -> n.toString()
    }

    private fun dec(v: Double): String =
        if (v >= 100) v.toLong().toString() else String.format(br, "%.1f", kotlin.math.floor(v * 10) / 10).removeSuffix(",0")

    fun views(n: Long): String = when {
        n == 1L -> "1 visualização"
        n >= 1_000_000 -> count(n) + " de visualizações"
        else -> count(n) + " visualizações"
    }

    fun ago(ms: Long): String {
        val s = (System.currentTimeMillis() - ms) / 1000
        fun u(n: Long, one: String, many: String) = "há $n " + if (n == 1L) one else many
        return when {
            s < 60 -> "agora"
            s < 3600 -> u(s / 60, "minuto", "minutos")
            s < 86_400 -> u(s / 3600, "hora", "horas")
            s < 7 * 86_400 -> u(s / 86_400, "dia", "dias")
            s < 30 * 86_400L -> u(s / (7 * 86_400), "semana", "semanas")
            s < 365 * 86_400L -> u(s / (30 * 86_400L), "mês", "meses")
            else -> u(s / (365 * 86_400L), "ano", "anos")
        }
    }

    fun time(sec: Long): String {
        val s = sec.coerceAtLeast(0)
        val h = s / 3600
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, s % 3600 / 60, s % 60)
        else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }

    /** "1h 02" / "11 min" */
    fun mins(sec: Long) = if (sec >= 3600) "%dh %02d".format(sec / 3600, sec % 3600 / 60) else "${((sec + 59) / 60).coerceAtLeast(1)} min"

    /** the account's cards already bring "Canal · visualizações · data" in the uploader field */
    fun channel(i: StreamItem) = i.uploaderName?.substringBefore(" · ")?.trim().orEmpty()

    /** "18 mi de visualizações · há 1 semana" */
    fun meta(i: StreamItem): String {
        val extra = i.uploaderName?.substringAfter(" · ", "").orEmpty()
        if (extra.isNotEmpty()) return extra
        val v = i.views ?: -1
        val parts = mutableListOf<String>()
        if (i.isLive && !i.isUpcoming) { if (v > 0) parts += count(v) + " assistindo agora" }
        else {
            if (v >= 0 && !(v == 0L && i.uploaded <= 0)) parts += views(v)
            when {
                i.isUpcoming -> parts += "em breve"
                i.uploaded > 0 -> parts += ago(i.uploaded)
                !i.uploadedDate.isNullOrBlank() -> parts += i.uploadedDate
            }
        }
        return parts.joinToString(" · ")
    }

    fun line(i: StreamItem) = listOf(channel(i), meta(i)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** "Canal · 1,2 mi · há 5 horas": the number says views by itself */
    fun brief(i: StreamItem) = line(i).replace(" de visualizações", "").replace(" visualizações", "")

    /** short second line of the compact rows: "Canal · 18 mi" */
    fun short(i: StreamItem): String {
        val v = i.views ?: -1
        return if (v > 0) channel(i) + " · " + count(v)
        else listOf(channel(i), i.uploaderName?.substringAfter(" · ", "")?.substringBefore(" · ").orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    fun isNew(i: StreamItem) = !i.isLive && i.uploaded > 0 && System.currentTimeMillis() - i.uploaded in 0..24 * 3600_000L
}
