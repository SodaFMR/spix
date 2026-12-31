package es.vidaqr.freeflow.service

import android.content.Context
import android.graphics.Color
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.core.Glow

/** Colours of what Spix draws over the keyboard. All of them come from the phone's theme. */
internal class Tones(context: Context) {
    val panel = context.getColor(R.color.bg)
    val button = context.getColor(R.color.card)
    val onButton = context.getColor(R.color.text)
    val done = context.getColor(R.color.done)
    val onDone = context.getColor(R.color.on_done)
    val warn = context.getColor(R.color.warn)
    val amber = context.getColor(R.color.amber)

    /** Light as colours, from the bare keyboard (0) to the brightest dots ([Glow.STEPS]). */
    val ramp = IntArray(Glow.STEPS + 1).also { ramp ->
        val colors = intArrayOf(
            panel, context.getColor(R.color.glow_1), context.getColor(R.color.glow_2), context.getColor(R.color.glow_3),
            context.getColor(R.color.glow_4), context.getColor(R.color.glow_5),
        )
        for (i in ramp.indices) {
            val l = i * Glow.TOP / Glow.STEPS
            val k = (1 until AT.size - 1).firstOrNull { l < AT[it] } ?: (AT.size - 1)
            ramp[i] = mix(colors[k - 1], colors[k], ((l - AT[k - 1]) / (AT[k] - AT[k - 1])).coerceIn(0f, 1f))
        }
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun part(x: Int, y: Int) = (x + (y - x) * t + 0.5f).toInt()
        return Color.rgb(part(Color.red(a), Color.red(b)), part(Color.green(a), Color.green(b)), part(Color.blue(a), Color.blue(b)))
    }

    private companion object {
        val AT = floatArrayOf(0f, 0.5f, 0.78f, 0.92f, 1.08f, Glow.TOP)
    }
}
