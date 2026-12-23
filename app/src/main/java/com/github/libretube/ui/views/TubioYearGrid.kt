package com.github.libretube.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.github.libretube.helpers.TubioStats
import java.time.DayOfWeek
import java.time.LocalDate

/** LUMEN TUBIO: 52 semanas — one square per day, brighter red = more time watched (like the Lumen app) */
class TubioYearGrid @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val weeks = 52
    private var data: Map<LocalDate, Int> = emptyMap()

    fun refresh() {
        data = HashMap(TubioStats.days())
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val cell = w / weeks.toFloat()
        setMeasuredDimension(w, (cell * 7).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cell = width / weeks.toFloat()
        val gap = cell * 0.18f
        val radius = cell * 0.22f
        val today = LocalDate.now()
        // last column = this week (Mon..Sun)
        val lastMonday = today.with(DayOfWeek.MONDAY)
        for (col in 0 until weeks) {
            val monday = lastMonday.minusWeeks((weeks - 1 - col).toLong())
            for (row in 0 until 7) {
                val day = monday.plusDays(row.toLong())
                if (day.isAfter(today)) continue
                val sec = data[day] ?: 0
                paint.color = when {
                    sec <= 0 -> com.github.libretube.ui.tubio.T.PANEL2
                    sec < 15 * 60 -> 0xFF5A1414.toInt()
                    sec < 45 * 60 -> 0xFF9A1C1C.toInt()
                    sec < 2 * 3600 -> 0xFFD42424.toInt()
                    else -> 0xFFFF3B30.toInt()
                }
                rect.set(col * cell + gap / 2, row * cell + gap / 2, (col + 1) * cell - gap / 2, (row + 1) * cell - gap / 2)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
    }
}
