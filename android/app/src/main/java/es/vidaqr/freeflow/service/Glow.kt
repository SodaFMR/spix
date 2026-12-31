package es.vidaqr.freeflow.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import es.vidaqr.freeflow.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** Colours of what Spix draws over the keyboard. All of them come from the phone's theme. */
internal class Tones(context: Context) {
    val panel = context.getColor(R.color.bg)
    val button = context.getColor(R.color.card)
    val onButton = context.getColor(R.color.text)
    val done = context.getColor(R.color.done)
    val onDone = context.getColor(R.color.on_done)
    val warn = context.getColor(R.color.warn)
    val amber = context.getColor(R.color.amber)

    private val ramp = IntArray(STEPS + 1).also { ramp ->
        val colors = intArrayOf(
            panel, context.getColor(R.color.glow_1), context.getColor(R.color.glow_2), context.getColor(R.color.glow_3),
            context.getColor(R.color.glow_4), context.getColor(R.color.glow_5),
        )
        for (i in ramp.indices) {
            val l = i * TOP / STEPS
            val k = (1 until AT.size - 1).firstOrNull { l < AT[it] } ?: (AT.size - 1)
            ramp[i] = mix(colors[k - 1], colors[k], ((l - AT[k - 1]) / (AT[k] - AT[k - 1])).coerceIn(0f, 1f))
        }
    }

    /** From the bare keyboard (0) to the full light (1). Up to [TOP] for the brightest dots. */
    fun light(l: Float): Int = ramp[(l * (STEPS / TOP)).toInt().coerceIn(0, STEPS)]

    private companion object {
        const val STEPS = 255
        const val TOP = 1.27f
        val AT = floatArrayOf(0f, 0.5f, 0.78f, 0.92f, 1.08f, TOP)
    }
}

/**
 * Halftone dots, as in a printed photo: circles on a diagonal grid. [size] and
 * [light] give the size (0..1) and the brightness at a point, in dp.
 */
private inline fun Canvas.halftone(
    paint: Paint, tones: Tones, density: Float, width: Float, height: Float, size: (Float, Float) -> Float, light: (Float, Float) -> Float,
) {
    val step = GRID_DP / 2
    for (row in 0..(height / step).toInt()) {
        val y = row * step
        var x = if (row % 2 == 0) 0f else step
        while (x < width + step) {
            val r = size(x, y) * DOT_DP
            if (r > 0.25f) {
                paint.color = tones.light(light(x, y))
                drawCircle(x * density, y * density, r * density, paint)
            }
            x += GRID_DP
        }
    }
}

/** The idle button: a disc lit from its edge, with the dots on one side. */
internal class Chip(private val radius: Float, private val density: Float, private val tones: Tones) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG)
    private val disc = Path().apply { addCircle(radius, radius, radius, Path.Direction.CW) }
    private val r = radius / density

    /** [phase] 0..1 lights it up while the dots cross it from the left; 1 is how it stays. */
    fun draw(canvas: Canvas, cx: Float, cy: Float, phase: Float) {
        val on = smooth(0f, 0.7f, phase)
        val rim = 0.34f + 0.36f * on
        fill.shader = RadialGradient(
            radius, radius, radius,
            intArrayOf(tones.light(0.20f), tones.light(0.24f), tones.light((0.24f + rim) / 2), tones.light(rim)),
            floatArrayOf(0f, 0.45f, 0.78f, 1f), Shader.TileMode.CLAMP,
        )
        val front = r * (-0.9f + 2.5f * phase)
        canvas.save()
        canvas.translate(cx - radius, cy - radius)
        canvas.drawCircle(radius, radius, radius, fill)
        canvas.clipPath(disc)
        canvas.halftone(
            dots, tones, density, 2 * r, 2 * r,
            // Small under the icon, so it stays readable.
            size = { x, y -> (1 - smooth(0f, 1.5f * r, abs(x - front))) * (0.3f + 0.7f * smooth(0.25f * r, r, hypot(x - r, y - r))) },
            light = { x, y -> 0.36f + rim * 0.8f * smooth(0.2f * r, r, hypot(x - r, y - r)) },
        )
        canvas.restore()
    }
}

/**
 * The strip that takes the keyboard's top row while dictating, after Gboard's: light rising from its lower edge in
 * waves that grow with the voice, and halftone dots crossing it.
 *
 * The light is worked out at one point per dp and enlarged, which costs a fraction of a millisecond per frame. It is
 * drawn without the GPU, so it looks the same on every Android version and the service needs no graphics memory.
 */
internal class Strip(private val w: Int, private val h: Int, private val docked: Boolean, private val density: Float, private val tones: Tones) {
    private val wDp = w / density
    private val hDp = h / density
    private val cols = ceil(wDp / CELL_DP).toInt() + 1
    private val rows = ceil(hDp).toInt() + 1
    private val light = FloatArray(cols * rows)
    private val pixels = IntArray(cols * rows)
    private val picture = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
    private val pictureAt = RectF(0f, 0f, cols * CELL_DP * density, rows * density)

    /** Distance to the lower edge and the sides, in quarters of a dp, and how much of their light is left there. */
    private val edge = IntArray(cols * rows)
    private val edgeLight = FloatArray(cols * rows)
    private val sideLight = FloatArray(cols * rows)
    private val rim = FloatArray(RIM_STEPS + 1)

    private val shape = Path().apply {
        val r = if (docked) CORNER_DP * density else h / 2f
        val top = if (docked) 0f else r
        addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), floatArrayOf(top, top, top, top, r, r, r, r), Path.Direction.CW)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enlarge = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        val r = if (docked) CORNER_DP else hDp / 2
        for (row in 0 until rows) for (col in 0 until cols) {
            val i = row * cols + col
            val up = (hDp - row - 0.5f).coerceAtLeast(0f)
            val x = (col + 0.5f) * CELL_DP
            val side = minOf(x, wDp - x).coerceAtLeast(0f)
            val d = if (side < r && up < r) r - hypot(r - side, r - up) else minOf(side, up)
            edge[i] = (d * 4).toInt().coerceIn(0, RIM_STEPS)
            edgeLight[i] = 1 - smooth(0.2f * hDp, 0.85f * hDp, up)
            val s = side / 9f
            sideLight[i] = 0.26f * exp(-s * s) * (1 - 0.8f * up / hDp)
        }
    }

    /**
     * @param time seconds since the strip opened.
     * @param open 0..1, how far the light has spread from the middle.
     * @param voice 0..1.
     * @param front where the dots are across the strip, 0 (left) to 1 (right). Off the strip there are none.
     */
    fun draw(canvas: Canvas, time: Float, open: Float, voice: Float, front: Float) {
        fill.color = tones.panel
        fill.alpha = (255 * smooth(0f, 0.25f, open)).toInt()
        if (docked) canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fill) else canvas.drawPath(shape, fill)
        if (open <= 0f) return

        light(time, open, voice, front)
        canvas.save()
        canvas.clipPath(shape)
        picture.setPixels(pixels, 0, cols, 0, 0, cols, rows)
        enlarge.alpha = fill.alpha
        canvas.drawBitmap(picture, null, pictureAt, enlarge)
        if (front > -LEAD && front < 1 + TRAIL) {
            canvas.halftone(
                dots, tones, density, wDp, hDp,
                // Largest in the middle tones and small again on the bright edge.
                size = { x, y -> at(x, y).let { sweep(x / wDp - front) * (0.4f + 0.6f * smooth(0f, 0.3f, it) - 0.5f * smooth(0.5f, 0.85f, it)) } },
                light = { x, y -> at(x, y).let { it * 1.45f + 0.08f * (it * 5).coerceAtMost(1f) } },
            )
        }
        canvas.restore()
    }

    private fun at(x: Float, y: Float) = light[y.toInt().coerceIn(0, rows - 1) * cols + (x / CELL_DP).toInt().coerceIn(0, cols - 1)]

    private fun light(time: Float, open: Float, voice: Float, front: Float) {
        // It opens as a thin bright line that thickens once the light has reached the sides.
        val thick = 0.8f + 2.2f * smooth(0.55f, 1f, open)
        for (i in rim.indices) rim[i] = 0.39f * (1 - smooth(thick, 3 * thick, i / 4f))
        val strength = 0.55f + 0.1f * voice
        for (col in 0 until cols) {
            val x = (col + 0.5f) * CELL_DP
            val fromMiddle = abs(2 * x / wDp - 1)
            val lit = 1 - smooth(open * 1.4f - 0.4f, open * 1.4f, fromMiddle)
            val reach = (14.5f + 7.5f * voice) + (2.2f + 3f * voice) * sin(x / 37 + time * 1.3f) + (1.4f + voice) * sin(x / 19 - time * 2.1f)
            val dark = 1 - 0.3f * sweep(x / wDp - front)
            var i = col
            for (row in 0 until rows) {
                val up = hDp - row - 0.5f
                val body = strength * GAUSS[(up.coerceAtLeast(0f) / reach * GAUSS_PER_UNIT).toInt().coerceAtMost(GAUSS.size - 1)]
                val l = lit * dark * (body + rim[edge[i]] * edgeLight[i] + sideLight[i])
                light[i] = l
                pixels[i] = tones.light(l)
                i += cols
            }
        }
    }

    /** Size of the dots at a distance from the front: a long run of small ones ahead, and a shorter one behind. */
    private fun sweep(d: Float) = if (d < 0) 1 - smooth(0f, TRAIL, -d) else 1 - smooth(0f, LEAD, d)

    companion object {
        private const val CORNER_DP = 23f
        private const val CELL_DP = 2f
        private const val RIM_STEPS = 40
        const val LEAD = 0.42f
        const val TRAIL = 0.24f
        private const val GAUSS_PER_UNIT = 24
        private val GAUSS = FloatArray(3 * GAUSS_PER_UNIT + 1) { exp(-(it * it).toFloat() / (GAUSS_PER_UNIT * GAUSS_PER_UNIT)) }
    }
}

private const val GRID_DP = 5.1f
/** Largest radius. Neighbours are 3.6 dp apart. */
private const val DOT_DP = 1.5f

/** 0 up to [from], 1 from [to] on, and a soft step in between. */
internal fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

private fun mix(a: Int, b: Int, t: Float): Int {
    fun part(x: Int, y: Int) = (x + (y - x) * t + 0.5f).toInt()
    return Color.rgb(part(Color.red(a), Color.red(b)), part(Color.green(a), Color.green(b)), part(Color.blue(a), Color.blue(b)))
}
