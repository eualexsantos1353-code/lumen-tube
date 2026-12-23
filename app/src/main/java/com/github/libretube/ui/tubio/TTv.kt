package com.github.libretube.ui.tubio

import android.content.Context
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.github.libretube.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** LUMEN TUBIO: "Conectar com a TV" (code of 12 numbers) and what can be done with a connected TV */
object TTv {
    /** @param pair connects with the typed code; throws when the TV doesn't accept it */
    fun code(c: Context, pair: suspend (String) -> Unit, done: () -> Unit) {
        val sheet = TSheet(c)
        var job: Job? = null
        sheet.title("Conectar com a TV")
        val steps = listOf("Abre o Lumen Tubio na TV", "Vai em Ajustes › Controle remoto › Conectar com código de TV", "Digita aqui o código que aparecer lá")
        steps.forEachIndexed { i, s ->
            sheet.body.put(c.row {
                padDp(22, 6, 22, 6)
                put(c.tText("${i + 1}", 14f, 800, lines = 1).apply { gravity = Gravity.CENTER; background = oval(T.PANEL2) }, 30, 30, r = 14)
                put(c.tText(s, 15f, 600, if (i == 2) T.TXT else T.MUT), weight = 1f)
            }, MATCH)
        }

        // four groups of three numbers; the real field is invisible over them
        val cells = List(4) { c.tText("", 26f, 800, lines = 1, tracking = 2.5f).apply { gravity = Gravity.CENTER } }
        val boxes = c.row { cells.forEachIndexed { i, t -> put(t, h = 64, weight = 1f, l = if (i == 0) 0 else 8) } }
        val input = EditText(c).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(24)) // a pasted code can bring spaces or dashes
            background = null; setTextColor(Color.TRANSPARENT); isCursorVisible = false; setTextIsSelectable(false)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789 -")
            contentDescription = "Código da TV, 12 números"
        }
        sheet.body.put(FrameLayout(c).apply { put(boxes, MATCH, 64); put(input, MATCH, 64) }, MATCH, l = 20, t = 20, r = 20)
        val note = c.tText("São 12 números. O código muda de tempos em tempos.", 13.5f, 500, T.MUT)
        sheet.body.put(note, MATCH, l = 22, t = 12, r = 22)
        val button: TextView = c.tText("Conectar", 16f, 800, lines = 1).apply { gravity = Gravity.CENTER }
        sheet.body.put(button, MATCH, 54, l = 20, t = 18, r = 20, b = 4)

        fun digits() = input.text.filter { it.isDigit() }.toString().take(12)
        fun draw(error: Boolean = false) {
            val d = digits()
            cells.forEachIndexed { i, t ->
                val part = d.drop(i * 3).take(3)
                t.text = part.padEnd(3, '0')
                t.setTextColor(if (part.isEmpty()) 0xFF4A4A52.toInt() else T.TXT)
                if (part.length in 1..2) t.text = android.text.SpannableString(part.padEnd(3, '0')).apply {
                    setSpan(android.text.style.ForegroundColorSpan(0xFF4A4A52.toInt()), part.length, 3, 0)
                }
                val now = d.length / 3 == i && d.length < 12
                t.background = shape(T.PANEL2, c.dp(16).toFloat(), c.dp(1.5f), if (error) T.RED else if (now) 0x80FFFFFF.toInt() else T.LINE)
            }
            val ready = d.length == 12 && job?.isActive != true
            button.text = if (job?.isActive == true) "Conectando…" else "Conectar"
            button.background = shape(if (d.length == 12) T.RED else T.PANEL2, c.dp(99).toFloat())
            button.setTextColor(if (d.length == 12) T.TXT else T.MUT2)
            button.isEnabled = ready
        }
        fun connect() {
            val d = digits()
            if (d.length != 12 || job?.isActive == true) return
            note.text = "Procurando a TV…"; note.setTextColor(T.MUT)
            job = TState.scope.launch {
                val r = runCatching { pair(d) }
                job = null
                if (!sheet.isShowing) return@launch
                if (r.isSuccess) { sheet.dismiss(); done() } else {
                    draw(error = true)
                    note.text = c.getString(R.string.tubio_tv_pair_failed); note.setTextColor(0xFFFF8A80.toInt())
                }
            }
            draw()
        }
        button.tap { connect() }
        input.doAfterTextChanged {
            note.text = "São 12 números. O código muda de tempos em tempos."; note.setTextColor(T.MUT)
            input.setSelection(input.text.length)
            draw()
            if (digits().length == 12) connect()
        }
        input.setOnEditorActionListener { _, _, _ -> connect(); true }
        sheet.setOnDismissListener { job?.cancel() }
        draw()
        sheet.show()
        input.postDelayed({
            if (sheet.isShowing) { input.requestFocus(); c.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
        }, 380)
    }

    /** the TV that is already connected */
    fun connected(c: Context, name: String, options: List<Triple<String, String, () -> Unit>>) {
        val sheet = TSheet(c)
        sheet.title("Mandar pra TV")
        sheet.body.put(c.row {
            padDp(18, 16, 18, 16); background = shape(T.PANEL, dp(22).toFloat(), dp(1), T.LINE)
            put(c.tIcon("tv", 24f).apply { background = oval(T.RED) }, 48, 48, r = 14)
            put(c.col {
                put(c.tText(name, 17f, 800, lines = 1), MATCH)
                put(c.tText("Conectada", 13.5f, 600, T.MUT, 1), MATCH, t = 3)
            }, weight = 1f)
        }, MATCH, l = 20, t = 4, r = 20, b = 10)
        options.forEach { (icon, label, act) ->
            sheet.body.put(c.row {
                padDp(22, 0, 22, 0)
                put(c.tIcon(icon, 22f).apply { background = oval(0x12FFFFFF) }, 42, 42, r = 14)
                put(c.tText(label, 16f, 600, lines = 1), weight = 1f)
                put(c.tIcon("chev", 20f, T.MUT2), 20, 20, l = 10)
                tap { sheet.dismiss(); act() }
            }, MATCH, 60)
        }
        sheet.show()
    }
}
