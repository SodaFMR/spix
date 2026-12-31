package es.vidaqr.freeflow.core

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/** The colours to choose from. Each is known by the number of its resource folder, which android/palettes.py writes. */
object Palette {
    /** Whatever the phone uses. */
    const val PHONE = 0
    const val GREY = 101
    /** From red to pink, in the order of the folders. */
    private val HUES = intArrayOf(25, 55, 90, 125, 150, 190, 245, 275, 305, 350)
    val ALL = GREY..GREY + HUES.size

    /** The one that looks most like a colour. The hue is that of OKLab, where equal steps look equally far apart. */
    fun nearest(rgb: Int): Int {
        fun linear(shift: Int): Double {
            val c = (rgb shr shift and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = linear(16)
        val g = linear(8)
        val b = linear(0)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val x = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        if (hypot(x, y) < 0.03) return GREY
        val hue = (Math.toDegrees(atan2(y, x)) + 360) % 360
        return GREY + 1 + HUES.indices.minByOrNull { 180 - abs(abs(hue - HUES[it]) - 180) }!!
    }
}
