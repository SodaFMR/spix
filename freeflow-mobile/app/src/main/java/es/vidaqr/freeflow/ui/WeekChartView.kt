package es.vidaqr.freeflow.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import es.vidaqr.freeflow.R
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Seven flat bars, a dot for days without dictations; today's has its own colour (its value is the big number next to the chart). Drawn only on refresh. */
class WeekChartView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var values: List<Long> = List(7) { 0L }
    private val density = resources.displayMetrics.density
    private val radius = resources.getDimension(R.dimen.radius_bar)
    private val today = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.bar_today) }
    private val past = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.bar_past) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.chart_label)
        textSize = resources.getDimension(R.dimen.chart_text)
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.regular)
    }
    private val strongLabel = Paint(label).apply {
        color = context.getColor(R.color.chart_value)
        typeface = resources.getFont(R.font.semibold)
    }

    fun setValues(week: List<Long>) {
        values = week
        val now = LocalDate.now()
        contentDescription = "Palabras por día, últimos 7 días: " + week.mapIndexed { i, v ->
            val day = now.minusDays((week.size - 1 - i).toLong()).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            "$day $v"
        }.joinToString(", ")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val n = values.size
        if (n == 0) return
        val textH = label.textSize
        val bottom = height - textH - 8 * density
        val slot = width / n.toFloat()
        val barW = slot - resources.getDimension(R.dimen.bar_gap)
        val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
        val now = LocalDate.now()
        for (i in 0 until n) {
            val cx = slot * i + slot / 2
            val isToday = i == n - 1
            val v = values[i]
            val h = (v.toFloat() / max * bottom).coerceAtLeast(MIN_BAR * density)
            val r = radius.coerceAtMost(minOf(barW, h) / 2)
            canvas.drawRoundRect(cx - barW / 2, bottom - h, cx + barW / 2, bottom, r, r, if (isToday) today else past)
            val name = now.minusDays((n - 1 - i).toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
            canvas.drawText(name, cx, height - 2 * density, if (isToday) strongLabel else label)
        }
    }

    private companion object {
        const val MIN_BAR = 6f
    }
}
