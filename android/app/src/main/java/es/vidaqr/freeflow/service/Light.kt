package es.vidaqr.freeflow.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** One lamp behind the diffuser: degrees clockwise from the right, distance from the centre and reach, both in radii. */
internal class Lamp(val angle: Float, val distance: Float, val reach: Float, val color: Int)

/** What a [Light] shows: a base colour and the lamps painted over it, in order. */
internal class Glow(val base: Int, vararg val lamps: Lamp)

/**
 * A disc of diffused light with a bloom around it, like the HiLight on the back of the Pixel 11 Pro. Disc and bloom are
 * painted into bitmaps when the [Glow] changes; after that, turning the light or growing the bloom only copies them.
 */
internal class Light(private val radius: Float) {
    private var glow: Glow? = null
    private val half = ceil(radius + 1)
    private var disc: Bitmap? = null
    private var bloom: Bitmap? = null
    private val copy = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()

    /** Draws [glow] centred at [x], [y] and turned [angle] degrees. The bloom fades out at [reach] px; 0 draws none. */
    fun draw(canvas: Canvas, x: Float, y: Float, glow: Glow, angle: Float = 0f, reach: Float = 0f) {
        if (glow !== this.glow) {
            this.glow = glow
            val edge = radius / half
            disc = paint(glow, ceil(2 * half).toInt(), 1 / edge, floatArrayOf(0f, edge - 0.5f / half, edge + 0.5f / half), 1f, 1f, 0f)
            // Half the pixels are plenty for something this blurred. The colours of the rim spread outwards.
            bloom = paint(glow, ceil(radius).toInt(), 1.5f, floatArrayOf(0f, 0.5f, 0.62f, 0.75f, 0.88f, 1f), 0.8f, 0.8f, 0.68f, 0.37f, 0.1f, 0f)
        }
        canvas.save()
        canvas.rotate(angle, x, y)
        if (reach > 0) {
            rect.set(x - reach, y - reach, x + reach, y + reach)
            canvas.drawBitmap(bloom!!, null, rect, copy)
        }
        rect.set(x - half, y - half, x + half, y + half)
        canvas.drawBitmap(disc!!, null, rect, copy)
        canvas.restore()
    }

    /** [size] px wide, with the lamps' unit radius at 1/[zoom] of the half width, and an opacity mask from the centre out. */
    private fun paint(glow: Glow, size: Int, zoom: Float, stops: FloatArray, vararg opacity: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val h = size / 2f
        val r = h / zoom
        val p = Paint(Paint.DITHER_FLAG)
        c.translate(h, h)
        c.drawColor(glow.base)
        for (lamp in glow.lamps) {
            val a = Math.toRadians(lamp.angle.toDouble())
            p.shader = RadialGradient(
                (cos(a) * lamp.distance * r).toFloat(), (sin(a) * lamp.distance * r).toFloat(), lamp.reach * r,
                IntArray(FALLOFF.size) { fade(lamp.color, FALLOFF[it]) }, FALLOFF_AT, Shader.TileMode.CLAMP,
            )
            c.drawPaint(p)
        }
        p.shader = RadialGradient(0f, 0f, h, IntArray(opacity.size) { fade(Color.BLACK, opacity[it]) }, stops, Shader.TileMode.CLAMP)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        c.drawPaint(p)
        return bitmap
    }

    companion object {
        private val FALLOFF_AT = floatArrayOf(0f, 0.35f, 0.7f, 1f)
        private val FALLOFF = floatArrayOf(1f, 0.76f, 0.22f, 0f)

        /** The light Gemini uses, fitted to Google's own footage: blue, with a warm patch on one side. */
        val GEMINI = Glow(
            0xFF2762F8.toInt(),
            Lamp(73.9f, 1.04f, 1.02f, 0xC43091ED.toInt()),
            Lamp(18.7f, 0.38f, 1.22f, 0xFF6DC5FF.toInt()),
            Lamp(-102.2f, 0.39f, 1.03f, 0xED4875FF.toInt()),
            Lamp(-37.3f, 0.73f, 1.18f, 0xD6FF8CEF.toInt()),
            Lamp(-23.6f, 1.15f, 0.90f, 0xFFFF5EA4.toInt()),
            Lamp(6.7f, 0.98f, 1.06f, 0xD6FFDE49.toInt()),
            Lamp(50.2f, 1.15f, 0.65f, 0x737FC76B),
        )

        // One plain colour, as HiLight does with each contact.
        val TEAL = plain(0xFF0FDCC2.toInt())
        val YELLOW = plain(0xFFFFC233.toInt())
        val PINK = plain(0xFFEE3A63.toInt())
        /** The diffuser with the light off. */
        val OFF = plain(0xFF74777D.toInt())

        private fun plain(color: Int) = Glow(color, Lamp(-90f, 0.35f, 1.3f, 0x2EFFFFFF))
    }
}

/** [color] with its opacity multiplied by [k]. */
internal fun fade(color: Int, k: Float): Int = (color and 0xFFFFFF) or ((Color.alpha(color) * k).toInt() shl 24)
