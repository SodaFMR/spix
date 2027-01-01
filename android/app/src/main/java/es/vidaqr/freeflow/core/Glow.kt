package es.vidaqr.freeflow.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The light of the bubble and of the strip, as pixels. Everything that stays the same from one picture to the next is
 * worked out once, so a picture is one pass over the pixels with a few sums for each. Drawing the same with a canvas
 * takes about ten times longer, mostly because of the hundreds of dots.
 *
 * Light goes from 0 (the bare keyboard) to 1, and up to [TOP] in the brightest dots. The ramp turns it into colours of
 * the phone's theme.
 */
object Glow {
    const val STEPS = 255
    const val TOP = 1.27f

    /** Halftone, as in a printed photo: circles on a diagonal grid. Neighbours are 3.6 dp apart. */
    internal const val GRID_DP = 5.1f
    /** Radius of the largest dots. */
    internal const val DOT_DP = 1.5f

    /** 0 up to [from], 1 from [to] on, and a soft step in between. */
    fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    internal fun step(light: Float): Int {
        val i = (light * (STEPS / TOP)).toInt()
        return if (i < 0) 0 else if (i > STEPS) STEPS else i
    }
}

/** The dots of a picture, and for each pixel the nearest one and how far it is. */
internal class Dots(width: Int, height: Int, private val pxPerDp: Float, left: Float, top: Float, right: Float, bottom: Float) {
    /** Centres, in pixels. */
    val x: FloatArray
    val y: FloatArray
    /** To be set for each picture: radius in pixels (plus half, see [cover]) and light over what is around. */
    val radius: FloatArray
    val light: FloatArray
    private val nearest = ShortArray(width * height)
    private val gap = ByteArray(width * height)

    init {
        val step = Glow.GRID_DP / 2 * pxPerDp
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        val rowStart = ArrayList<Int>()
        for (row in 0..((bottom - top) / step).toInt() + 1) {
            rowStart.add(xs.size)
            var px = left + if (row % 2 == 0) 0f else step
            while (px < right + step) {
                xs.add(px)
                ys.add(top + row * step)
                px += 2 * step
            }
        }
        rowStart.add(xs.size)
        x = xs.toFloatArray()
        y = ys.toFloatArray()
        radius = FloatArray(x.size)
        light = FloatArray(x.size)
        for (j in 0 until height) for (i in 0 until width) {
            var best = 0
            var least = Float.MAX_VALUE
            val near = ((j + 0.5f - top) / step).toInt()
            for (row in (near - 1).coerceAtLeast(0)..(near + 1).coerceAtMost(rowStart.size - 2)) {
                val from = rowStart[row]
                val k = (from + ((i + 0.5f - x[from]) / (2 * step) + 0.5f).toInt()).coerceIn(from, rowStart[row + 1] - 1)
                val d = hypot(i + 0.5f - x[k], j + 0.5f - y[k])
                if (d < least) {
                    least = d
                    best = k
                }
            }
            nearest[j * width + i] = best.toShort()
            gap[j * width + i] = (least * 8).toInt().coerceAtMost(127).toByte()
        }
    }

    fun set(dot: Int, size: Float, over: Float) {
        val r = size * Glow.DOT_DP * pxPerDp
        radius[dot] = if (r > 0.25f * pxPerDp) r + 0.5f else 0f
        light[dot] = over
    }

    /** Light that the dots add at a pixel. */
    fun at(pixel: Int): Float {
        val dot = nearest[pixel].toInt()
        val inside = radius[dot] - gap[pixel] * 0.125f
        return if (inside <= 0f) 0f else if (inside >= 1f) light[dot] else light[dot] * inside
    }
}

/** A bar of a chart as pixels, lit from its top as the button from its edge, with dots that get smaller on the way down. */
fun barGlow(width: Int, height: Int, radius: Float, density: Float, ramp: IntArray): IntArray {
    val dots = Dots(width, height, density, 0f, 0f, width.toFloat(), height.toFloat())
    for (k in dots.x.indices) dots.set(k, 1 - 0.8f * Glow.smooth(0f, 64f, dots.y[k] / density), 0.25f)
    return IntArray(width * height) { i ->
        val x = i % width + 0.5f
        val y = i / width + 0.5f
        val toSide = radius - minOf(x, width - x)
        val toEnd = radius - minOf(y, height - y)
        val inside = if (toSide > 0 && toEnd > 0) radius - hypot(toSide, toEnd) else radius - maxOf(toSide, toEnd)
        val light = 1f - 0.2f * Glow.smooth(0f, 72f, y / density)
        val alpha = ((inside + 0.5f).coerceIn(0f, 1f) * 255).toInt()
        (ramp[Glow.step(light + dots.at(i))] and 0xFFFFFF) or (alpha shl 24)
    }
}

/** The button: a disc lit from its edge, with dots on one side. [side] is that of the picture, with the disc in the middle. */
class ChipGlow(val side: Int, radius: Float, density: Float, private val ramp: IntArray) {
    val pixels = IntArray(side * side)

    /** The pixels of the disc: where they are, how far from the centre (0..[RINGS]) and in which direction, and how much of each is inside. */
    private val at: IntArray
    private val ring: ByteArray
    private val dx: FloatArray
    private val dy: FloatArray
    private val alpha: IntArray

    private val centre = side / 2f
    private val r = radius
    private val dots = Dots(side, side, density, centre - r, centre - r, centre + r, centre + r)
    private val base = FloatArray(RINGS + 1)

    init {
        val inside = (0 until side * side).filter { hypot(it % side + 0.5f - centre, it / side + 0.5f - centre) < r + 0.5f }
        at = inside.toIntArray()
        ring = ByteArray(at.size)
        dx = FloatArray(at.size)
        dy = FloatArray(at.size)
        alpha = IntArray(at.size)
        for (k in at.indices) {
            dx[k] = (at[k] % side + 0.5f - centre) / r
            dy[k] = (at[k] / side + 0.5f - centre) / r
            val d = hypot(dx[k], dy[k])
            ring[k] = (d * RINGS).toInt().coerceAtMost(RINGS).toByte()
            alpha[k] = ((r + 0.5f - d * r).coerceIn(0f, 1f) * 255).toInt() shl 24
        }
    }

    /** At rest. [phase] 0..1 lights it up while the dots cross it from the left; 1 is how it stays. */
    fun rest(phase: Float) {
        val rim = 0.34f + 0.36f * Glow.smooth(0f, 0.7f, phase)
        for (i in 0..RINGS) {
            val d = i / RINGS.toFloat()
            val half = (0.24f + rim) / 2
            base[i] = when {
                d < 0.45f -> 0.20f + 0.04f * d / 0.45f
                d < 0.78f -> 0.24f + (half - 0.24f) * (d - 0.45f) / 0.33f
                else -> half + (rim - half) * (d - 0.78f) / 0.22f
            }
        }
        val front = -1.9f + 2.5f * phase
        dots(rim) { x, _, _ -> 1 - Glow.smooth(0f, 1.5f, abs(x - front)) }
        paint(0f, 0f)
    }

    /**
     * Listening. In silence it is a dim ring with a few small dots. The voice makes the ring brighter and thicker, and
     * the dots grow and spread. The centre stays dark, for the icon. [turn] is how far light and dots have gone round.
     */
    fun listen(voice: Float, turn: Float) {
        val rim = 0.36f + 0.56f * voice
        val core = 0.15f + 0.10f * voice
        val from = 0.70f - 0.42f * voice
        for (i in 0..RINGS) base[i] = core + (rim - core) * Glow.smooth(from, 1.08f, i / RINGS.toFloat())
        val ux = cos(turn)
        val uy = sin(turn)
        val spread = 1.5f * voice - 0.55f
        dots(0.45f + 0.55f * voice) { x, y, _ -> (0.55f + 0.45f * voice) * Glow.smooth(-0.6f, 0.9f, x * ux + y * uy + spread) }
        val tilt = 0.05f + 0.13f * voice
        paint(-tilt * cos(turn * 0.7f), -tilt * sin(turn * 0.7f))
    }

    /** Working: the dots cross the lit disc again and again. [front] 0..1 is how far they are. */
    fun work(front: Float) {
        for (i in 0..RINGS) base[i] = 0.24f + 0.56f * Glow.smooth(0.15f, 1.1f, i / RINGS.toFloat())
        val x0 = -2.1f + 4.2f * front
        dots(0.85f, 0.75f) { x, y, _ -> 1 - Glow.smooth(0.1f, 1.15f, abs(x * 0.92f + y * 0.38f - x0)) }
        paint(0f, 0f)
    }

    /** [small] is the size left at the centre, under the icon, so it stays readable. */
    private inline fun dots(rim: Float, small: Float = 0.3f, size: (Float, Float, Float) -> Float) {
        for (k in dots.x.indices) {
            val x = (dots.x[k] - centre) / r
            val y = (dots.y[k] - centre) / r
            val d = sqrt(x * x + y * y)
            val light = 0.36f + rim * 0.8f * Glow.smooth(0.2f, 1f, d)
            dots.set(k, size(x, y, d) * (small + (1 - small) * Glow.smooth(0.25f, 1f, d)), (light - base[(d * RINGS).toInt().coerceAtMost(RINGS)]).coerceAtLeast(0.1f))
        }
    }

    private fun paint(tiltX: Float, tiltY: Float) {
        for (k in at.indices) {
            val i = at[k]
            val color = ramp[Glow.step(base[ring[k].toInt()] + tiltX * dx[k] + tiltY * dy[k] + dots.at(i))]
            pixels[i] = (color and 0xFFFFFF) or alpha[k]
        }
    }

    private companion object {
        const val RINGS = 120
    }
}

/**
 * The strip that takes the keyboard's top row while dictating, after Gboard's: light along its lower edge that rises
 * in peaks with the voice, and halftone dots crossing it. The peaks start in the middle and run to both sides.
 */
class StripGlow(val cols: Int, val rows: Int, private val pxPerDp: Float, private val docked: Boolean, private val ramp: IntArray) {
    val pixels = IntArray(cols * rows)

    private val wDp = cols / pxPerDp
    private val hDp = rows / pxPerDp

    /** Distance to the lower edge and the sides, in quarters of a dp, and how much of each pixel is inside the shape. */
    private val edge = ByteArray(cols * rows)
    private val alpha = ByteArray(cols * rows)
    private val rim = FloatArray(RIM_STEPS + 1)
    private val rimLeft = FloatArray(rows)
    private val sideAcross = FloatArray(cols)
    private val sideUp = FloatArray(rows)
    private val up = FloatArray(rows) { hDp - (it + 0.5f) / pxPerDp }
    private val lit = FloatArray(cols)
    private val narrow = FloatArray(cols)
    private val dots = Dots(cols, rows, pxPerDp, 0f, 0f, cols.toFloat(), rows.toFloat())

    /** Voice of the last second, newest first, one every [TRAIL_STEP] seconds. */
    private val trail = FloatArray(28)
    private var sinceStep = 0f
    private var soft = 0f

    init {
        val r = if (docked) CORNER_DP else hDp / 2
        for (row in 0 until rows) {
            val up = up[row]
            rimLeft[row] = 1 - Glow.smooth(0.2f * hDp, 0.85f * hDp, up)
            sideUp[row] = 1 - 0.8f * up / hDp
            for (col in 0 until cols) {
                val x = (col + 0.5f) / pxPerDp
                val side = minOf(x, wDp - x)
                // Docked, only the lower corners are round; the upper ones go on under the app.
                val v = if (docked) up else minOf(up, hDp - up)
                val inside = if (side < r && v < r) r - hypot(r - side, r - v) else minOf(side, v)
                val toRim = if (side < r && up < r) r - hypot(r - side, r - up) else minOf(side, up)
                edge[row * cols + col] = (toRim * 4).toInt().coerceIn(0, RIM_STEPS).toByte()
                alpha[row * cols + col] = ((inside * pxPerDp + 0.5f).coerceIn(0f, 1f) * 127).toInt().toByte()
            }
        }
        for (col in 0 until cols) {
            val x = (col + 0.5f) / pxPerDp
            val s = minOf(x, wDp - x) / 9
            sideAcross[col] = 0.26f * exp(-s * s)
        }
    }

    /** Time goes on: what the voice did before moves outwards. */
    fun pass(seconds: Float, voice: Float) {
        sinceStep += seconds
        while (sinceStep >= TRAIL_STEP) {
            sinceStep -= TRAIL_STEP
            for (i in trail.size - 1 downTo 1) trail[i] = trail[i - 1]
            // Without this, the start of a word would go across as a step.
            soft += (voice - soft) * 0.45f
            trail[0] = soft
        }
    }

    /**
     * @param time seconds, for the slow movement of the peaks.
     * @param open 0..1, how far the light has spread from the middle.
     * @param voice 0..1, now.
     * @param front where the dots are across the strip, 0 (left) to 1 (right). Off the strip there are none.
     */
    fun paint(time: Float, open: Float, voice: Float, front: Float) {
        // It opens as a thin bright line that thickens once the light has reached the sides.
        val thick = 0.8f + 1.4f * Glow.smooth(0.55f, 1f, open) + 0.8f * voice
        for (i in rim.indices) rim[i] = (0.26f + 0.16f * voice) * (1 - Glow.smooth(thick, 3 * thick, i / 4f))
        val strength = 0.52f + 0.22f * voice
        for (col in 0 until cols) {
            val x = (col + 0.5f) / pxPerDp
            val fromMiddle = abs(2 * x / wDp - 1)
            val was = before(fromMiddle * TRAVEL_S)
            val peaks = 0.56f + 0.27f * sin(x / 15f + time * 1.9f) + 0.17f * sin(x / 8.5f - time * 2.6f)
            val reach = 5f + 0.8f * sin(x / 37 + time * 1.3f) + 37f * was * peaks
            narrow[col] = GAUSS_PER_UNIT / reach
            lit[col] = (1 - Glow.smooth(open * 1.4f - 0.4f, open * 1.4f, fromMiddle)) * (1 - 0.3f * sweep(x / wDp - front))
        }
        val dotted = front > -LEAD && front < 1 + BEHIND
        if (dotted) {
            for (k in dots.x.indices) {
                val s = sweep(dots.x[k] / cols - front)
                if (s <= 0f) dots.set(k, 0f, 0f) else {
                    val col = dots.x[k].toInt().coerceIn(0, cols - 1)
                    val row = dots.y[k].toInt().coerceIn(0, rows - 1)
                    val l = light(col, row, strength)
                    // Largest in the middle tones and small again on the bright edge.
                    dots.set(k, s * (0.4f + 0.6f * Glow.smooth(0f, 0.3f, l) - 0.5f * Glow.smooth(0.5f, 0.85f, l)), l * 0.45f + 0.08f * (l * 5).coerceAtMost(1f))
                }
            }
        }
        for (row in 0 until rows) {
            var i = row * cols
            for (col in 0 until cols) {
                var l = light(col, row, strength)
                if (dotted) l += dots.at(i)
                val color = ramp[Glow.step(l)]
                val a = alpha[i].toInt()
                pixels[i] = if (a == 127) color else if (docked) mix(ramp[0], color, a) else (color and 0xFFFFFF) or (a * 255 / 127 shl 24)
                i++
            }
        }
    }

    private fun light(col: Int, row: Int, strength: Float): Float {
        val far = (up[row] * narrow[col]).toInt()
        val body = if (far < GAUSS.size) strength * GAUSS[far] else 0f
        return lit[col] * (body + rim[edge[row * cols + col].toInt()] * rimLeft[row] + sideAcross[col] * sideUp[row])
    }

    /** The voice [ago] seconds before now. */
    private fun before(ago: Float): Float {
        val at = ago / TRAIL_STEP + 1 - sinceStep / TRAIL_STEP
        val i = at.toInt().coerceAtMost(trail.size - 2)
        return trail[i] + (trail[i + 1] - trail[i]) * Glow.smooth(0f, 1f, at - i)
    }

    /** Size of the dots at a distance from the front: a long run of small ones ahead, and a shorter one behind. */
    private fun sweep(d: Float) = if (d < 0) 1 - Glow.smooth(0f, BEHIND, -d) else 1 - Glow.smooth(0f, LEAD, d)

    private fun mix(a: Int, b: Int, t: Int): Int {
        fun part(shift: Int): Int {
            val x = a ushr shift and 255
            return x + ((b ushr shift and 255) - x) * t / 127 shl shift
        }
        return 0xFF shl 24 or part(16) or part(8) or part(0)
    }

    companion object {
        const val LEAD = 0.42f
        const val BEHIND = 0.24f
        private const val CORNER_DP = 23f
        private const val RIM_STEPS = 60
        private const val TRAIL_STEP = 0.04f
        /** From the middle to the sides. */
        private const val TRAVEL_S = 0.6f
        private const val GAUSS_PER_UNIT = 96f
        private val GAUSS = FloatArray(270) { exp(-(it * it) / (GAUSS_PER_UNIT * GAUSS_PER_UNIT)) }
    }
}
