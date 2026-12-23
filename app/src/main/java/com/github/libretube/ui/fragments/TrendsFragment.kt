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
import com.github.libretube.helpers.IntentHelper
import com.github.libretube.helpers.LocaleHelper
import com.github.libretube.helpers.NavigationHelper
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
    private var results: List<StreamItem>? = null
    private var channels: List<View> = emptyList()
    private var query = ""
    private var job: Job? = null
    private var suggJob: Job? = null
    private var loadingUntil = 0L

    override fun build() {
        input = EditText(ctx).apply {
            background = null
            hint = "Pesquisar no Lumen…"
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
            background = oval(0x14FFFFFF); contentDescription = "Limpar busca"; isVisible = false
            tap { input.setText(""); showKeyboard() }
        }
        chips = TChips(ctx) { i -> pick(cats[i].label) }
        sugg = ctx.col { visibility = View.GONE }
        header = ctx.col {
            put(ctx.screenHeader("Explorar", 24, 4, tvButton()), MATCH)
            put(ctx.row {
                background = shape(0x12FFFFFF, dp(99).toFloat(), dp(1), T.LINE); padDp(20, 0, 4, 0)
                put(ctx.tIcon("search", 22f, T.MUT), 22, 22, r = 11)
                put(input, h = 56, weight = 1f)
                put(clear, 48, 48, l = 4)
            }, MATCH, 58, l = 20, t = 16, r = 20, b = 6)
            put(sugg, MATCH)
            put(chips, MATCH)
        }
        skeleton = TSkeleton(ctx)
        drawChips()
        TubioHidden.changed.observe(viewLifecycleOwner) { draw() }
        load(false)
        if (focusSearch) { focusSearch = false; input.postDelayed({ if (list != null) showKeyboard() }, 350) }
    }

    override fun onRefresh() { if (query.isNotBlank()) search(query, 0) else load(true) }

    private fun drawChips() = chips.set(cats.map { it.label }, cats.map { it.icon }, cats.indexOfFirst { it.label == cat }.coerceAtLeast(0))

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
        if (cat == label) { if (query.isNotBlank()) search(query, 0) else draw(); return }
        cat = label
        hideKeyboard()
        // four shimmering blocks for a moment, as in the prototype
        loadingUntil = System.currentTimeMillis() + 420
        if (query.isNotBlank()) search(query, 0) else load(false)
    }

    private fun load(force: Boolean) {
        job?.cancel()
        items = null; draw()
        job = viewLifecycleOwner.lifecycleScope.launch {
            val l = runCatching { TData.category(cat, force) }.getOrDefault(emptyList())
            delay((loadingUntil - System.currentTimeMillis()).coerceAtLeast(0))
            items = l
            refresh?.isRefreshing = false
            draw()
            if (TData.cached("Notícias").isEmpty()) runCatching { TData.category("Notícias") }
            if (list != null && TData.exploreCats().size != cats.size) { cats = TData.exploreCats(); drawChips() }
        }
    }

    // ---------------- search ----------------
    private fun onTyping(t: String) {
        clear.isVisible = t.isNotEmpty()
        if (t.trim() == query) return
        query = t.trim()
        suggest()
        if (query.isEmpty()) { results = null; channels = emptyList(); if (items == null) load(false) else draw(); return }
        search(query, 450)
    }

    private fun submit(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        hideKeyboard()
        // a pasted YouTube link opens what it points to
        if (t.startsWith("http")) {
            val a = activity as? MainActivity
            if (a != null && a.navigateToMediaByIntent(IntentHelper.resolveType(android.net.Uri.parse(t)))) return
        }
        if (PreferenceHelper.getBoolean(PreferenceKeys.SEARCH_HISTORY_TOGGLE, true)) {
            TState.scope.launch(Dispatchers.IO) { runCatching { DatabaseHelper.addToSearchHistory(SearchHistoryItem(t)) } }
        }
        if (input.text.toString().trim() != t) { query = t; input.setText(t); input.setSelection(t.length) }
        search(t, 0)
    }

    private fun search(q: String, wait: Long) {
        job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch {
            if (wait > 0) delay(wait)
            results = null; draw()
            // inside a category the word goes along, so that YouTube itself narrows it down
            val term = if (cat == "Em alta" || cat == "Ao vivo") q else "$q ${cat.lowercase()}"
            val r = withContext(Dispatchers.IO) {
                runCatching { if (TDemo.on) TDemo.search(q) else MediaServiceRepository.instance.getSearchResults(term, "all").items }
            }
            val all = r.getOrDefault(emptyList())
            channels = all.filter { it.type == StreamItem.TYPE_CHANNEL }.take(2).map { c ->
                ctx.row {
                    padDp(20, 12, 20, 12)
                    put(TAvatar(ctx, 20f).apply { set(c.thumbnail, c.name) }, 52, 52, r = 14)
                    put(ctx.col {
                        put(ctx.tText(c.name.orEmpty(), 16f, 800, lines = 1), MATCH)
                        if (c.subscribers > 0) put(ctx.tText(TFmt.count(c.subscribers) + " inscritos", 13f, 500, T.MUT), MATCH, t = 2)
                    }, weight = 1f)
                    put(ctx.tIcon("chev", 20f, T.MUT2), 20, 20)
                    tap { NavigationHelper.navigateChannel(requireContext(), c.url) }
                }
            }
            results = TubioHidden.filter(all.filter { it.type == StreamItem.TYPE_STREAM }.map { it.toStreamItem() })
                .filter { cat != "Ao vivo" || it.isLive }
            refresh?.isRefreshing = false
            draw()
        }
    }

    /** last searches when the field is empty, YouTube's suggestions while typing */
    private fun suggest() {
        suggJob?.cancel()
        if (!input.hasFocus()) { hideSuggestions(); return }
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
        val out = mutableListOf<TItem>(TItem.Block(header))
        val searching = query.isNotEmpty()
        val data = if (searching) results else items?.let { TubioHidden.filter(it) }
        when {
            data == null -> out += TItem.Block(skeleton)
            data.isEmpty() && channels.isEmpty() -> out += TItem.Block(ctx.emptyBlock("Nada encontrado",
                if (searching) "Nada pra \"$query\" em $cat." else "Nenhum vídeo em $cat por enquanto.", "Limpar e ver em alta") {
                cat = "Em alta"; drawChips()
                if (input.text.isNotEmpty()) input.setText("")
                load(true)
            })
            searching -> {
                channels.mapTo(out) { TItem.Block(it) }
                data.mapTo(out) { TItem.Next(it, TFmt.line(it)) }
            }
            cat == "Em alta" -> {
                out += TItem.Block(sec("Em alta no Brasil", 24))
                data.take(3).mapTo(out) { TItem.Big(it) }
                out += TItem.Block(sec("Pra você explorar", 6))
                posters(data.drop(3), out)
            }
            else -> posters(data, out)
        }
        l.show(out)
    }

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
