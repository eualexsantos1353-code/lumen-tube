package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.text.parseAsHtml
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.Comment
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.music.V
import com.github.libretube.music.VTrans
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** the small grey pill with the globe: what is below or beside it was translated by the phone */
@SuppressLint("ViewConstructor")
class TSeal(c: Context, small: Boolean = false) : LinearLayout(c) {
    private val label = c.tText("", if (small) 11f else 11.5f, 800, T.SOFT, 1)
    var text: CharSequence get() = label.text; set(v) { label.text = v; contentDescription = v }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
        background = shape(T.PANEL2, dp(99).toFloat()); padDp(9, 0, 10, 0); minimumHeight = dp(if (small) 26 else 28)
        put(c.tIcon("globe", 12f, T.ACC, 2.2f), 12, 12, r = 5); put(label)
    }
}

/**
 * VIBE: the comments of a video (read only): one of them on the page, all of them in a sheet over it, with the answers opened
 * in place. The ones in another language come in Portuguese, translated on the phone, and the original is one touch away.
 */
@SuppressLint("SetTextI18n")
class TComments(private val c: Context, private val scope: CoroutineScope, private val onOldReplies: () -> Unit, private val onChange: () -> Unit) {
    private var id = ""; private var home: String? = null
    private val all = mutableListOf<Comment>(); private var next: String? = null
    var total = 0L; private set
    /** why there is no comment to show; null when there is */
    var note: String? = null; private set
    private val pt = HashMap<String, VidTrans.Said>()
    private val draws = HashMap<String, () -> Unit>()
    private var job: Job? = null; private var trans: Job? = null; private var more: Job? = null
    private var sheet: TSheet? = null; private var list: LinearLayout? = null; private var moreButton: TextView? = null

    val first: Comment? get() = all.firstOrNull()
    private fun plain(k: Comment) = k.commentText.orEmpty().parseAsHtml().toString().trim()
    fun textOf(k: Comment): String = pt[k.commentId]?.text ?: plain(k)

    fun clear(wait: String? = null) {
        job?.cancel(); trans?.cancel(); more?.cancel(); trans = null
        id = ""; home = null; all.clear(); next = null; total = 0; note = wait; pt.clear(); close(); onChange()
    }

    fun load(video: String, title: String) {
        clear("Carregando comentários…"); id = video
        job = scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { if (TDemo.on) TDemo.comments() else MediaServiceRepository.instance.getComments(video) } }.getOrNull()
            note = when {
                p == null -> "Não deu pra carregar os comentários agora"
                p.disabled -> "Os comentários estão desativados neste vídeo"
                p.comments.isEmpty() -> "Nenhum comentário ainda"
                else -> null
            }
            if (p != null && note == null) { all += p.comments; next = p.nextpage; total = p.commentCount.coerceAtLeast(0) }
            onChange(); fill()
            if (V.transVideo && all.isNotEmpty()) { home = runCatching { VidTrans.language(title) }.getOrNull(); translate(all.toList()) }
        }
    }

    // ---------------- in Portuguese ----------------
    /** one after the other, in the order they are read; [force] = the user asked for it, so the package may be downloaded */
    private fun translate(l: List<Comment>, force: Boolean = false) {
        if (l.isEmpty() || !force && !V.transVideo) return
        val before = trans
        trans = scope.launch {
            before?.join()
            for (k in l) {
                val had = pt[k.commentId]; if (had != null && (had.text != null || !force)) continue
                val r = runCatching { VidTrans.comment(plain(k), home, NetworkHelper.isNetworkMetered(c) && !TDemo.on, force) }
                ensureActive()
                if (force && r.isFailure) c.tToast("Não deu pra traduzir agora")
                r.getOrNull()?.let { pt[k.commentId] = it }
                draws[k.commentId]?.invoke()
                if (k === first) onChange()
            }
        }
    }

    private fun row(k: Comment, answer: Boolean = false): View {
        var original = false; var asked = false
        val text = c.tText("", if (answer) 13f else 14f, 600, lines = 8, lineHeight = 1.45f)
        text.setOnClickListener { text.maxLines = if (text.maxLines == 8) Int.MAX_VALUE else 8 }
        val seal = TSeal(c, true)
        fun draw() {
            val t = pt[k.commentId]
            text.text = t?.text?.takeIf { !original } ?: k.commentText.orEmpty().parseAsHtml().trim()
            seal.visibility = if (t == null) View.GONE else View.VISIBLE
            seal.text = when {
                t == null -> ""
                t.text == null -> if (asked) "Traduzindo…" else "Traduzir do ${VTrans.name(t.from)}"
                original -> "Original · ver tradução"
                else -> "Traduzido · ver original"
            }
        }
        seal.tap {
            val t = pt[k.commentId] ?: return@tap
            if (t.text != null) { original = !original; draw() } else if (!asked) {
                asked = true; draw()
                // the package comes once: the others in the same language go along
                translate(listOf(k) + all.filter { it !== k && pt[it.commentId]?.let { x -> x.text == null && x.from == t.from } == true }, true)
            }
        }
        draws[k.commentId] = { if (pt[k.commentId]?.text == null) asked = false; draw() }
        draw()
        return c.row {
            gravity = Gravity.TOP; if (answer) padDp(0, 8, 0, 8) else padDp(0, 15, 0, 13)
            val s = if (answer) 24 else 34
            put(TAvatar(c, if (answer) 11f else 14f).apply { set(k.thumbnail, k.author.removePrefix("@")) }, s, s, r = 11)
            put(c.col {
                put(c.tText(SpannableStringBuilder(k.author).append(" · " + k.commentedTime, ForegroundColorSpan(T.MUT), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE), 12.5f, 800, lines = 1), MATCH)
                put(text, MATCH, t = 3); put(seal, t = 7)
                val panel = c.col { background = shape(T.VEIL, dp(12).toFloat()); padDp(12, 4, 12, 4); visibility = View.GONE }
                put(c.row {
                    put(c.tIcon("vheart", 16f, T.MUT, 2f), 16, 16, r = 6)
                    put(c.tText(TFmt.count(k.likeCount.coerceAtLeast(0)), 12.5f, 800, T.MUT, 1))
                    if (k.replyCount > 0 && !answer) {
                        val closed = "${k.replyCount} " + if (k.replyCount == 1L) "resposta" else "respostas"
                        put(c.tText(closed, 12.5f, 800, T.MUT, 1).apply { gravity = Gravity.CENTER; padDp(12, 0, 12, 0); tap { answers(k, panel, this, closed) } }, WRAP, 40, l = 8)
                    }
                }, MATCH, 40, t = 2)
                put(panel, MATCH, t = 2)
            }, weight = 1f)
        }
    }

    private fun answers(k: Comment, panel: LinearLayout, button: TextView, closed: String) {
        if (panel.visibility == View.VISIBLE) { panel.visibility = View.GONE; button.text = closed; return }
        val page = k.repliesPage ?: run { close(); onOldReplies(); return }
        panel.visibility = View.VISIBLE; button.text = "Esconder respostas"
        if (panel.childCount == 0) answersPage(panel, page)
    }

    private fun answersPage(panel: LinearLayout, page: String) {
        val wait = c.tText("Carregando…", 13f, 600, T.MUT); panel.put(wait, MATCH, t = 8, b = 8)
        val video = id
        scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { MediaServiceRepository.instance.getCommentsNextPage(video, page) }.getOrNull() }
            if (video != id) return@launch
            if (p == null) { wait.text = "Não deu pra carregar. Toca pra tentar de novo"; wait.tap { panel.removeView(wait); answersPage(panel, page) }; return@launch }
            panel.removeView(wait)
            p.comments.forEach { panel.put(row(it, true), MATCH) }
            p.nextpage?.let { n -> panel.put(c.tText("Mais respostas", 13f, 800, T.ACC, 1).apply { gravity = Gravity.CENTER_VERTICAL; tap { panel.removeView(this); answersPage(panel, n) } }, MATCH, 40) }
            translate(p.comments)
        }
    }

    // ---------------- the sheet ----------------
    fun open() {
        close()
        sheet = TSheet(c).apply {
            title("Comentários" + if (total > 0) " · " + TFmt.count(total) else "", 17f)
            list = body; body.padDp(20, 0, 20, 0)
            setOnDismissListener { if (sheet === this) { sheet = null; list = null; moreButton = null; draws.clear() } }
        }
        fill(); sheet?.show()
    }
    fun close() { val s = sheet; sheet = null; list = null; moreButton = null; draws.clear(); s?.dismissNow() }

    private fun fill() {
        val l = list ?: return
        l.removeAllViews(); draws.clear()
        note?.let { l.put(c.tText(it, 14.5f, 600, T.MUT), MATCH, t = 12, b = 20) }
        add(all)
    }
    private fun add(new: List<Comment>) {
        val l = list ?: return
        moreButton?.let { l.removeView(it) }
        new.forEach { l.put(row(it), MATCH); l.put(View(c).apply { setBackgroundColor(T.LINE) }, MATCH, 1) }
        if (next != null) moreButton = l.put(c.tText("Mostrar mais comentários", 14f, 800, lines = 1).apply { gravity = Gravity.CENTER; background = shape(T.PANEL2, dp(99).toFloat()); tap { loadMore() } }, MATCH, 48, t = 16)
    }
    private fun loadMore() {
        val page = next ?: return; val video = id
        if (more?.isActive == true) return
        moreButton?.text = "Carregando…"
        more = scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { MediaServiceRepository.instance.getCommentsNextPage(video, page) }.getOrNull() }
            if (video != id) return@launch
            if (p == null) { moreButton?.text = "Mostrar mais comentários"; c.tToast("Não deu pra carregar agora"); return@launch }
            val new = p.comments.filter { k -> all.none { it.commentId == k.commentId } }
            all += new; next = p.nextpage; add(new); translate(new)
        }
    }
}
