package com.github.libretube.ui.fragments

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.github.libretube.R
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.db.DatabaseHolder
import com.github.libretube.db.obj.SearchHistoryItem
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.LocaleHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioHidden
import com.github.libretube.ui.activities.MainActivity
import com.github.libretube.ui.tubio.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LUMEN TUBIO — Explorar (prototype 3, section 9), with the real search inside it */
class TrendsFragment : TScreen() {
    override val canRefresh = true
    private lateinit var header: View
    private lateinit var input: EditText
    private lateinit var clear: View
    private lateinit var chips: TChips
    private lateinit var sugg: LinearLayout
    private lateinit var skeleton: TSkeleton
    private var cats = TData.exploreCats()
    private var cat = "Em alta"
    private var items: List<StreamItem>? = null
    private lateinit var found: com.github.libretube.music.VFind
    private val kinds = listOf("Tudo" to "all", "Vídeos" to "clip", "Músicas" to "music", "Podcasts" to "podcasts")
    private var kind = 0
    private var query = ""
    private var job: Job? = null
    private var suggJob: Job? = null
    private var loadingUntil = 0L

    override fun build() {
        input = EditText(ctx).apply {
            background = null
            hint = "Buscar vídeo, música ou podcast"
            setHintTextColor(T.MUT2); setTextColor(T.TXT)
            typeface = T.font(ctx, 500); sizePx(15.5f)
            setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(0, 0, 0, 0)
            setOnEditorActionListener { _, _, _ -> submit(text.toString()); true }
            doAfterTextChanged { onTyping(it?.toString().orEmpty()) }
            setOnFocusChangeListener { _, f -> if (f) suggest() else hideSuggestions() }
        }
        clear = ctx.tIcon("close", 19f, T.MUT).apply {
            background = oval(T.VEIL); contentDescription = "Limpar busca"; isVisible = false
            tap { input.setText(""); showKeyboard() }
        }
        found = com.github.libretube.music.VFind(ctx) { refresh?.isRefreshing = false; draw() }
        chips = TChips(ctx) { i -> if (query.isNotEmpty()) { kind = i; hideKeyboard(); draw() } else pick(cats[i].label) }
        sugg = ctx.col { visibility = View.GONE }
        header = ctx.col {
            put(ctx.screenHeader("Explorar", 24, 4), MATCH)
            put(ctx.row {
                background = shape(T.PANEL, dp(99).toFloat()); padDp(20, 0, 4, 0)
                put(ctx.tIcon("search", 22f, T.MUT), 22, 22, r = 11)
                put(input, h = 52, weight = 1f)
                put(clear, 48, 48, l = 4)
            }, MATCH, 52, l = 18, t = 14, r = 18, b = 2)
            put(sugg, MATCH)
            put(chips, MATCH)
        }
        skeleton = TSkeleton(ctx)
        off = com.github.libretube.music.VOffPage(ctx, viewLifecycleOwner.lifecycleScope, -1) { draw() }; off.on.let { wasOff = it; input.hint = if (it) "Buscar nos seus downloads" else "Buscar vídeo, música ou podcast" }
        com.github.libretube.helpers.VOff.changed.observe(viewLifecycleOwner) { if (off.on != wasOff) { wasOff = off.on; input.hint = if (wasOff) "Buscar nos seus downloads" else "Buscar vídeo, música ou podcast"; if (query.isNotBlank()) search(query, 0) else load(true) } }
        drawChips()
        TubioHidden.changed.observe(viewLifecycleOwner) { draw() }
        load(false)
        if (last.isNotEmpty() && !focusSearch) { input.setText(last); input.setSelection(last.length) }
        if (focusSearch) { focusSearch = false; input.postDelayed({ if (list != null) showKeyboard() }, 350) }
    }

    override fun onRefresh() { if (query.isNotBlank()) search(query, 0) else load(true) }

    private lateinit var off: com.github.libretube.music.VOffPage; private var wasOff = false
    private fun drawChips() = if (query.isNotEmpty()) chips.set(kinds.map { it.first }, kinds.map { it.second }, kind) else chips.set(cats.map { if (it.label == "Em alta") "Tudo" else it.label }, cats.map { it.icon }, cats.indexOfFirst { it.label == cat }.coerceAtLeast(0))

    private fun showKeyboard() {
        input.requestFocus()
        ctx.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }
    private fun hideKeyboard() {
        ctx.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        // the focus rests on the list, not on the first button of the screen
        list?.apply { isFocusableInTouchMode = true; descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS; requestFocus() }
        input.clearFocus()
    }

    private fun pick(label: String) {
        if (cat == label) { draw(); return }
        cat = label
        hideKeyboard()
        // four shimmering blocks for a moment, as in the prototype
        loadingUntil = System.currentTimeMillis() + 420
        load(false)
    }

    private fun load(force: Boolean) {
        job?.cancel()
        if (off.on) { off.load(); refresh?.isRefreshing = false; draw(); return }
        items = null; draw()
        job = viewLifecycleOwner.lifecycleScope.launch {
            val l = tTry { TData.category(cat, force) }.getOrDefault(emptyList())
            delay((loadingUntil - System.currentTimeMillis()).coerceAtLeast(0))
            items = l
            refresh?.isRefreshing = false
            draw()
            if (TData.exploreCats().size != cats.size) { cats = TData.exploreCats(); drawChips() }
            if (TData.cached("Notícias").isEmpty()) tTry { TData.category("Notícias") }
            if (list != null && TData.exploreCats().size != cats.size) { cats = TData.exploreCats(); drawChips() }
        }
    }

    // ---------------- search ----------------
    private fun onTyping(t: String) {
        clear.isVisible = t.isNotEmpty()
        if (t.trim() == query) return
        val was = query.isNotEmpty(); query = t.trim(); last = query
        if (was != query.isNotEmpty()) { kind = 0; drawChips() }
        suggest()
        if (query.isEmpty()) { job?.cancel(); found.clear(); if (items == null) load(false) else draw(); return }
        search(query, 450)
    }

    private fun submit(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        hideKeyboard()
        // a pasted YouTube link opens what it points to
        if (t.startsWith("http")) {
            (activity as? MainActivity)?.music?.let { input.setText(""); it.link(t); return }
        }
        if (PreferenceHelper.getBoolean(PreferenceKeys.SEARCH_HISTORY_TOGGLE, true)) {
            TState.scope.launch(Dispatchers.IO) { runCatching { DatabaseHelper.addToSearchHistory(SearchHistoryItem(t)) } }
        }
        if (input.text.toString().trim() != t) { query = t; input.setText(t); input.setSelection(t.length) }
        search(t, 0)
    }

    private fun search(q: String, wait: Long) {
        job?.cancel()
        if (off.on) { refresh?.isRefreshing = false; draw(); return }
        job = viewLifecycleOwner.lifecycleScope.launch {
            if (wait > 0) delay(wait)
            found.ask(this, q); draw()
        }
    }

    /** last searches when the field is empty, YouTube's suggestions while typing */
    private fun suggest() {
        suggJob?.cancel()
        if (!input.hasFocus() || off.on) { hideSuggestions(); return }
        val q = query
        suggJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(if (q.isEmpty()) 0 else 200)
            val list = withContext(Dispatchers.IO) {
                runCatching {
                    if (q.isEmpty()) DatabaseHolder.Database.searchHistoryDao().getAll().map { it.query }.reversed().take(6)
                    else if (TDemo.on) emptyList() else MediaServiceRepository.instance.getSuggestions(q).take(6)
                }.getOrDefault(emptyList())
            }
            sugg.removeAllViews()
            list.forEach { s ->
                sugg.put(ctx.row {
                    padDp(24, 0, 24, 0)
                    put(ctx.tIcon(if (q.isEmpty()) "history" else "search", 19f, T.MUT2), 20, 20, r = 14)
                    put(ctx.tText(s, 15f, 600, lines = 1), weight = 1f)
                    tap { submit(s) }
                    if (q.isEmpty()) setOnLongClickListener {
                        TState.scope.launch(Dispatchers.IO) { runCatching { DatabaseHolder.Database.searchHistoryDao().delete(SearchHistoryItem(s)) } }
                        sugg.removeView(this); true
                    }
                }, MATCH, 48)
            }
            sugg.isVisible = list.isNotEmpty()
        }
    }
    private fun hideSuggestions() { suggJob?.cancel(); sugg.isVisible = false }

    private fun draw() {
        val l = list ?: return
        chips.isVisible = !off.on; if (off.on) sugg.isVisible = false
        if (off.on) { l.show(listOf<TItem>(TItem.Block(header)) + off.search(query)); return }
        val out = mutableListOf<TItem>(TItem.Block(header))
        val searching = query.isNotEmpty()
        if (searching) { drawFound(out); l.show(out); return }
        val data = items?.let { TubioHidden.filter(it) }
        when {
            data == null -> out += TItem.Block(skeleton)
            data.isEmpty() -> out += TItem.Block(ctx.emptyBlock("Nada encontrado",
                "Nenhum vídeo em $cat por enquanto.", "Limpar e ver em alta") {
                cat = "Em alta"; drawChips()
                if (input.text.isNotEmpty()) input.setText("")
                load(true)
            })
            cat == "Em alta" -> {
                out += TItem.Block(sec("Em alta no Brasil", 20))
                data.take(3).mapTo(out) { TItem.Big(it) }
                out += TItem.Block(sec("Pra você explorar", 12))
                posters(data.drop(3), out)
            }
            else -> posters(data, out)
        }
        l.show(out)
    }

    /** everything the word brought, by kind; the videos come first here */
    private fun drawFound(out: MutableList<TItem>) {
        fun more(k: Int): () -> Unit = { kind = k; drawChips(); draw(); list?.scrollToPosition(0) }
        val f = found; val whole = kind == 0
        if (whole || kind == 1) out += f.liveRows()
        if (whole || kind == 1) out += f.videoRows(!whole, more(1))
        if (whole || kind == 2) out += f.musicRows(!whole, more(2))
        if (whole || kind == 3) out += f.podRows(!whole, more(3))
        if (out.size > 1) { if (f.busy) out += TItem.Block(waiting); return }
        out += TItem.Block(if (f.busy) skeleton else ctx.emptyBlock(if (f.failed == 3) "Não carregou agora" else "Nada encontrado", if (f.failed == 3) "Confere a internet e tenta de novo." else "Nada pra \"$query\"${if (whole) "" else " em " + kinds[kind].first}.", if (f.failed == 3) "Tentar de novo" else null) { search(query, 0) })
    }
    private val waiting by lazy { ctx.tText("Buscando o resto…", 13f, 600, T.MUT2).apply { padDp(20, 18, 20, 18) } }

    private val gap by lazy { View(ctx).apply { minimumHeight = dp(6) } }
    private fun posters(l: List<StreamItem>, out: MutableList<TItem>) {
        out += TItem.Block(gap)
        l.chunked(2).mapTo(out) { TItem.Posters(it[0], it.getOrNull(1)) }
    }
    private val secs = HashMap<String, View>()
    private fun sec(t: String, top: Int) = secs.getOrPut(t) { ctx.sectionTitle(t, top = top) }
    override fun onPause() { hideKeyboard(); super.onPause() }
    override fun onDestroyView() { secs.clear(); super.onDestroyView() }

    companion object {
        /** the magnifier in Inscrições opens this screen already typing */
        var focusSearch = false
        /** the search stays while the app is open: opening a result and coming back doesn't lose it */
        private var last = ""

        fun showChangeRegionDialog(context: Context, onPositiveButtonClick: () -> Unit) {
            val currentRegionPref = PreferenceHelper.getTrendingRegion(context)

            val countries = LocaleHelper.getAvailableCountries()
            var selected = countries.indexOfFirst { it.code == currentRegionPref }
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.region)
                .setSingleChoiceItems(
                    countries.map { it.name }.toTypedArray(),
                    selected
                ) { _, checked ->
                    selected = checked
                }
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.okay) { _, _ ->
                    PreferenceHelper.putString(PreferenceKeys.REGION, countries[selected].code)
                    onPositiveButtonClick()
                }
                .show()
        }
    }
}
