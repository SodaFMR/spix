package es.vidaqr.freeflow.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.core.barGlow
import es.vidaqr.freeflow.service.Tones
import java.time.LocalDate
import java.time.format.TextStyle

/** A bar for each of the last seven days. Today's has the light and the dots of the bubble. */
class WeekChartView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val past = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.bar) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = resources.getDimension(R.dimen.chart_label)
    }
    private val soft = context.getColor(R.color.on_tonal)
    private val strong = context.getColor(R.color.text)
    private val ramp = Tones(context).ramp
    private var lit: Bitmap? = null

    /** Words of each day. Today is the last one. */
    var days: List<Long> = List(7) { 0L }
        set(value) {
            field = value
            lit = null
            contentDescription = value.indices.joinToString(", ") { "${name(it, TextStyle.FULL)} %,d".format(context.locale, value[it]) }
            invalidate()
        }

    private fun name(i: Int, style: TextStyle) =
        LocalDate.now().minusDays((days.size - 1L - i)).dayOfWeek.getDisplayName(style, context.locale)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        lit = null
    }

    override fun onDraw(canvas: Canvas) {
        val floor = height - label.fontSpacing - 6 * density
        val slot = (width + GAP_DP * density) / days.size
        val wide = slot - GAP_DP * density
        val most = days.max().coerceAtLeast(1)
        for ((i, words) in days.withIndex()) {
            val x = i * slot
            val tall = (floor * words / most).coerceAtLeast(LEAST_DP * density)
            val radius = minOf(RADIUS_DP * density, wide / 2, tall / 2)
            val today = i == days.size - 1
            if (today && words > 0) {
                val bar = lit ?: bar(wide.toInt(), tall.toInt(), radius).also { lit = it }
                canvas.drawBitmap(bar, x, floor - bar.height, null)
            } else {
                canvas.drawRoundRect(x, floor - tall, x + wide, floor, radius, radius, past)
            }
            label.color = if (today) strong else soft
            canvas.drawText(name(i, TextStyle.NARROW), x + wide / 2, height - label.descent(), label)
        }
    }

    private fun bar(width: Int, height: Int, radius: Float) =
        Bitmap.createBitmap(barGlow(width, height, radius, density, ramp), width, height, Bitmap.Config.ARGB_8888)
            .apply { density = Bitmap.DENSITY_NONE }

    private companion object {
        const val GAP_DP = 8
        const val RADIUS_DP = 12
        /** A day without dictations. */
        const val LEAST_DP = 4
    }
}
