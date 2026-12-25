package com.github.libretube.music

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.FileProvider
import com.github.libretube.ui.tubio.*
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** VIBE: what was heard in a week, a month, a year or always. Everything counted in this phone; what isn't known doesn't show */
object VWeek {
    /** the part of the page that opens: 0 this week, 1 the last one, 2 month, 3 year, 4 all */
    var open = 0
    class Sum(val name: String, val short: String, val minutes: Int, val compared: String, val bars: List<Pair<String, Int>>, val best: String?,
        val artists: List<Triple<String, Int, String?>>, val songs: List<Pair<Song, Int>>, val plays: Int, val different: Int, val part: String?, val warn: String?)
    private val days = listOf("seg", "ter", "qua", "qui", "sex", "sáb", "dom"); private val full = listOf("Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado", "Domingo")
    private val months = listOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez"); private val monthsFull = listOf("Janeiro", "Fevereiro", "Março", "Abril", "Maio", "Junho", "Julho", "Agosto", "Setembro", "Outubro", "Novembro", "Dezembro")
    fun long(m: Int) = if (m < 60) "$m min" else "${"%,d".format(m / 60).replace(",", ".")} h" + if (m % 60 > 0) " ${m % 60} min" else ""
    private fun day(d: LocalDate) = "${d.dayOfMonth} ${months[d.monthValue - 1]}"

    fun last() = runCatching { of(1) }.getOrNull()
    fun of(kind: Int): Sum {
        val today = LocalDate.now(); val mon = today.with(DayOfWeek.MONDAY); val zone = ZoneId.systemDefault(); val since = VStats.since ?: today
        val from = when (kind) { 0 -> mon; 1 -> mon.minusWeeks(1); 2 -> today.withDayOfMonth(1); 3 -> today.withDayOfYear(1); else -> since }
        val to = if (kind == 1) mon.minusDays(1) else today; val min = VStats.between(from, to) / 60
        // the same number of days before it, only when the app was already counting then
        val back = when (kind) { 0, 1 -> from.minusWeeks(1); 2 -> from.minusMonths(1); 3 -> from.minusYears(1); else -> null }
        val backTo = back?.let { b -> val n = java.time.temporal.ChronoUnit.DAYS.between(from, to); minOf(b.plusDays(n), from.minusDays(1)) }
        val old = if (back != null && backTo != null && !since.isAfter(back)) VStats.between(back, backTo) / 60 else null
        val time = when (kind) { 0, 1 -> "na semana anterior"; 2 -> "no mês passado"; else -> "no ano passado" }
        val compared = when { min == 0 -> "Começa a ouvir e o número cresce."; old == null || old == 0 -> if (kind == 4) "Desde ${day(since)} de ${since.year}." else "Música e podcast ouvidos no Vibe."
            min >= old -> "${long(min - old)} a mais que $time, até o mesmo dia."; else -> "${long(old - min)} a menos que $time, até o mesmo dia." }
        val bars = when (kind) { 0, 1 -> (0..6).map { days[it] to VStats.minutesOn(from.plusDays(it.toLong())) }
            2 -> { val n = from.lengthOfMonth(); (0..(n - 1) / 7).map { i -> val a = from.plusDays(i * 7L); val b = minOf(a.plusDays(6), from.withDayOfMonth(n)); "${a.dayOfMonth}-${b.dayOfMonth}" to VStats.between(a, b) / 60 } }
            else -> { val y = today.year; val s = months.indices.map { i -> LocalDate.of(y, i + 1, 1) }; s.map { months[it.monthValue - 1].take(1) to VStats.between(it, it.withDayOfMonth(it.lengthOfMonth())) / 60 } } }.let { b -> if (b.all { it.second == 0 }) emptyList() else b }
        val best = bars.indices.maxByOrNull { bars[it].second }?.let { i -> when (kind) { 0, 1 -> "${full[i]} foi o dia em que você mais ouviu, com ${long(bars[i].second)}."; 2 -> "A parte do mês com mais música foi do dia ${bars[i].first.replace("-", " ao ")}, com ${long(bars[i].second)}."; else -> "${monthsFull[i]} foi o mês com mais música, com ${long(bars[i].second)}." } }

        val a = from.atStartOfDay(zone).toInstant().toEpochMilli(); val z = to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(); val log = VMix.log.filter { it.at in a until z }; val d = VStats.data
        // the songs of "tudo" come from the old count, which began before the one with the hours
        val songs = if (kind == 4) d.songs.map { it.song to it.n } else log.groupBy { it.song.id }.values.map { l -> l[0].song to l.size }.sortedByDescending { it.second }
        fun lead(s: Song) = s.artist.substringBefore(",").trim()
        val who = (if (kind == 4) d.artists.toList() else log.groupingBy { lead(it.song) }.eachCount().toList()).filter { it.first.isNotEmpty() }.sortedByDescending { it.second }.take(10).map { (n, c) -> Triple(n, c, songs.firstOrNull { lead(it.first) == n }?.first?.art) }
        val part = if (log.size < 5) null else log.groupingBy { Instant.ofEpochMilli(it.at).atZone(zone).hour.let { h -> when (h) { in 5..11 -> "De manhã"; in 12..17 -> "De tarde"; in 18..23 -> "De noite"; else -> "De madrugada" } } }.eachCount().maxByOrNull { it.value }?.key
        val start = VMix.log.lastOrNull()?.at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val warn = if (kind != 4 && start != null && start.isAfter(from)) "Artistas e músicas por período começaram a ser contados em ${day(start)}." else null
        val name = when (kind) { 0 -> "Esta semana, desde ${day(from)}"; 1 -> "Semana passada, ${day(from)} a ${day(to)}"; 2 -> "${monthsFull[today.monthValue - 1]} até agora"; 3 -> "${today.year} até agora"; else -> "Tudo que você ouviu" }
        val short = when (kind) { 0 -> "Minha semana"; 1 -> "Minha semana"; 2 -> "Meu mês de ${monthsFull[today.monthValue - 1].lowercase()}"; 3 -> "Meu ${today.year}"; else -> "Minha história" }
        return Sum(name, short, min, compared, bars, best, who, songs.take(20), if (kind == 4) d.plays else log.size, songs.size, part, warn)
    }
}

/** VIBE: the summary told in full screen, one thing at a time, and a picture of it to share */
object VStory {
    private fun bg(i: Int) = grad(*listOf(intArrayOf(0xFFB3170C.toInt(), 0xFF3A0705.toInt(), 0xFF050505.toInt()), intArrayOf(0xFF5B1240.toInt(), 0xFF1C0716.toInt(), 0xFF050505.toInt()), intArrayOf(0xFF7A3208.toInt(), 0xFF230E04.toInt(), 0xFF050505.toInt()), intArrayOf(0xFF17325E.toInt(), 0xFF081120.toInt(), 0xFF050505.toInt()), intArrayOf(0xFFE02A1B.toInt(), 0xFF6B0E07.toInt(), 0xFF120202.toInt()))[i % 5], o = GradientDrawable.Orientation.TOP_BOTTOM)
    fun open(c: Context, w: VWeek.Sum) {
        val d = Dialog(c, android.R.style.Theme_Black_NoTitleBar_Fullscreen); val box = FrameLayout(c)
        fun big(k: String, v: String, s: String, size: Float = 58f, art: String? = null, wide: Boolean = false) = c.col { gravity = Gravity.CENTER_VERTICAL; padDp(28, 70, 28, 60)
            if (art != null) put(MCover(c, if (wide) 28f else 107f).apply { set(art) }, 214, 214, b = 30); put(c.dText(k, 17f, 800, 0xD9FFFFFF.toInt()), MATCH); put(c.dText(v, size, 900, lines = 4, lineHeight = 1.08f, tracking = -1.2f), MATCH, t = 10); put(c.dText(s, 17f, 700, 0xCCFFFFFF.toInt(), lineHeight = 1.45f), MATCH, t = 14) }
        val card = card(c, w)
        val pages = listOfNotNull(big(w.name, VWeek.long(w.minutes), w.compared),
            w.best?.let { b -> c.col { gravity = Gravity.CENTER_VERTICAL; padDp(28, 70, 28, 60); val max = maxOf(1, w.bars.maxOf { it.second }); put(c.dText("Quando você ouviu", 17f, 800, 0xD9FFFFFF.toInt()), MATCH)
                put(c.row { gravity = Gravity.BOTTOM; w.bars.forEach { (n, v) -> put(c.col { gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM; put(View(c).apply { background = shape(if (v == max) T.W else 0x66FFFFFF, dp(8).toFloat()) }, if (w.bars.size > 8) 16 else 30, maxOf(6, v * 200 / max)); put(c.dText(n, 12f, 800, lines = 1), t = 9) }, h = 240, weight = 1f) } }, MATCH, t = 24); put(c.dText(b, 22f, 900, lineHeight = 1.3f), MATCH, t = 28) } },
            w.artists.firstOrNull()?.let { (n, k, a) -> big("Quem mais tocou", n, if (k == 1) "Tocou 1 vez." else "Tocou $k vezes.", 44f, a) },
            w.songs.firstOrNull()?.let { (s, k) -> big("A música da vez", s.title, s.artist + ", " + if (k == 1) "1 vez" else "$k vezes", 34f, s.art, true) },
            if (w.songs.size >= 3) c.col { gravity = Gravity.CENTER_VERTICAL; padDp(28, 70, 28, 60); put(c.dText("Suas mais ouvidas", 26f, 900), MATCH, b = 14); w.songs.take(5).forEachIndexed { i, (s, k) -> put(c.row { padDp(0, 8, 0, 8); put(c.dText("${i + 1}", 20f, 900, lines = 1), 30); put(MCover(c, 12f).apply { set(s.art) }, 56, 56, r = 13); put(c.col { put(c.dText(s.title, 16f, 900, lines = 1), MATCH); put(c.dText(s.artist, 13.5f, 600, 0xBFFFFFFF.toInt(), 1), MATCH, t = 2) }, weight = 1f, r = 8); put(c.dText("${k}x", 14f, 800, lines = 1)) }, MATCH) } } else null,
            c.col { gravity = Gravity.CENTER; padDp(28, 70, 28, 40); put(card, MATCH); put(c.row { gravity = Gravity.CENTER; background = shape(T.W, dp(99).toFloat()); put(c.dIcon("share", 19f, T.K, 2f), 19, 19, r = 9); put(c.dText("Compartilhar", 16f, 900, T.K, 1)); contentDescription = "Compartilhar a imagem"; tap { share(c, card) } }, MATCH, 54, t = 20) })
        val marks = c.row { padDp(14, 0, 14, 0) }; pages.forEach { _ -> marks.put(View(c), h = 3, weight = 1f, l = 3, r = 3) }; var at = -1
        fun go(i: Int) { if (i >= pages.size) { d.dismiss(); return }; at = i.coerceAtLeast(0); box.removeAllViews(); box.background = bg(at); val p = pages[at]; box.addView(p, FrameLayout.LayoutParams(MATCH, MATCH))
            if (!T.reduceMotion(c)) { p.alpha = 0f; p.translationY = c.dp(18).toFloat(); p.animate().alpha(1f).translationY(0f).setDuration(320).start() }; for (k in pages.indices) marks.getChildAt(k).background = shape(if (k <= at) T.W else 0x4DFFFFFF, c.dp(9).toFloat()) }
        var x0 = 0f; val touch = View(c).apply { contentDescription = "Próxima cena"; setOnClickListener { go(at + 1) }; setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_DOWN) x0 = e.x else if (e.action == MotionEvent.ACTION_UP) { val m = e.x - x0; if (at == pages.size - 1 || m > c.dp(50) || (kotlin.math.abs(m) < c.dp(50) && x0 < v.width * .3f)) go(at - 1) else v.performClick() }; true } }
        d.setContentView(FrameLayout(c).apply { addView(box, FrameLayout.LayoutParams(MATCH, MATCH)); addView(touch, FrameLayout.LayoutParams(MATCH, MATCH)); addView(marks, FrameLayout.LayoutParams(MATCH, WRAP).apply { topMargin = c.dp(46) })
            addView(c.dIcon("close", 22f).apply { contentDescription = "Fechar"; setOnClickListener { d.dismiss() } }, FrameLayout.LayoutParams(c.dp(48), c.dp(48), Gravity.END).apply { topMargin = c.dp(56); rightMargin = c.dp(12) }) })
        // the last one has a button: the touch goes to it
        val turn = { touch.layoutParams = (touch.layoutParams as FrameLayout.LayoutParams).apply { bottomMargin = 0; width = if (at == pages.size - 1) c.dp(70) else MATCH } }
        box.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> val want = if (at == pages.size - 1) c.dp(70) else MATCH; if (touch.layoutParams.width != want) touch.post { turn() } }
        go(0); d.window?.apply { setLayout(MATCH, MATCH); if (android.os.Build.VERSION.SDK_INT >= 28) attributes = attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES } }; d.show()
    }
    private fun card(c: Context, w: VWeek.Sum): LinearLayout = c.col { background = grad(0xFFE02A1B.toInt(), 0xFF7A1009.toInt(), 0xFF160303.toInt(), r = dp(28).toFloat(), o = GradientDrawable.Orientation.TL_BR); padDp(22, 22, 22, 20)
        put(c.dText(w.short, 15f, 800, 0xE6FFFFFF.toInt(), 1), MATCH); put(c.dText(VWeek.long(w.minutes), 44f, 900, lines = 1, tracking = -1.2f), MATCH, t = 4)
        put(c.row { gravity = Gravity.TOP
            if (w.artists.isNotEmpty()) put(c.col { put(c.dText("Artistas", 13f, 800, 0xB3FFFFFF.toInt(), 1), MATCH, b = 5); w.artists.take(5).forEachIndexed { i, a -> put(c.dText("${i + 1}  ${a.first}", 14f, 800, lines = 1), MATCH, t = 5) } }, weight = 1f, r = 12)
            if (w.songs.isNotEmpty()) put(c.col { put(c.dText("Músicas", 13f, 800, 0xB3FFFFFF.toInt(), 1), MATCH, b = 5); w.songs.take(5).forEachIndexed { i, s -> put(c.dText("${i + 1}  ${s.first.title}", 14f, 800, lines = 1), MATCH, t = 5) } }, weight = 1f) }, MATCH, t = 18)
        put(c.dText("Vibe", 16f, 900, lines = 1), MATCH, t = 20) }
    private fun share(c: Context, v: View) { runCatching {
        // three pixels for each one of the screen's units, whatever the phone
        val k = 1080f / v.width; val b = Bitmap.createBitmap(1080, (v.height * k).toInt(), Bitmap.Config.ARGB_8888); Canvas(b).apply { scale(k, k); v.draw(this) }
        val f = java.io.File(c.cacheDir, "share_image").apply { mkdirs() }.resolve("minha-semana-no-vibe.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val u = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).also { it.clipData = android.content.ClipData.newRawUri("", u) }, "Compartilhar"))
    }.onFailure { c.tToast("Não deu pra compartilhar agora") } }
}
