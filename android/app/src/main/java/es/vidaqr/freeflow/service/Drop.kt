package es.vidaqr.freeflow.service

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.ceil

/** [color] with its opacity multiplied by [k]. */
internal fun fade(color: Int, k: Float): Int = (color and 0xFFFFFF) or ((Color.alpha(color) * k).toInt() shl 24)

private fun mix(a: Int, b: Int, t: Float): Int = Color.argb(
    Color.alpha(a),
    (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
    (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
)

/**
 * A ball of coloured glass of [radius] px, lit from the upper left. Painted into a bitmap when its colour changes and
 * copied after that. [Drop.draw] centres it; the bitmap leaves room for the shadow.
 */
internal class Drop(private val radius: Float, private val density: Float) {
    private var picture: Bitmap? = null
    private var color = 0
    private var outline = 0
    private val half = ceil(radius + 6 * density)

    fun draw(canvas: Canvas, x: Float, y: Float, color: Int, outline: Int) {
        val ready = picture?.takeIf { color == this.color && outline == this.outline } ?: paint(color, outline)
        canvas.drawBitmap(ready, x - half, y - half, null)
    }

    private fun paint(color: Int, outline: Int): Bitmap {
        this.color = color
        this.outline = outline
        val size = (2 * half).toInt()
        val bitmap = picture?.apply { eraseColor(0) } ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { picture = it }
        val c = Canvas(bitmap)
        val r = radius
        // Dark glass shows every reflection more, so it gets less of each.
        val shine = 0.45f + 0.55f * Color.luminance(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        c.translate(half, half)
        fun glow(x: Float, y: Float, reach: Float, vararg stops: Pair<Float, Int>) = RadialGradient(
            x * r, y * r, reach * r, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP,
        )

        // Shadow on what is behind.
        p.maskFilter = BlurMaskFilter(minOf(3.2f * density, r * 0.3f), BlurMaskFilter.Blur.NORMAL)
        p.color = 0x70000000
        c.drawCircle(0f, 1.6f * density, r - 0.5f * density, p)
        p.maskFilter = null

        // Outline of the opposite tone, then the body: light where the lamp hits, dark at the far edge.
        p.color = fade(outline, 0.55f)
        c.drawCircle(0f, 0f, r + 0.8f * density, p)
        p.color = Color.BLACK
        p.shader = glow(-0.34f, -0.46f, 1.75f, 0f to mix(color, Color.WHITE, 0.52f * shine), 0.5f to color, 1f to mix(color, Color.BLACK, 0.40f))
        c.drawCircle(0f, 0f, r, p)

        // The light that crosses the glass and gathers on the other side.
        val gathered = mix(color, Color.WHITE, 0.45f)
        p.shader = glow(0.30f, 0.86f, 0.95f, 0f to fade(gathered, 0.42f), 1f to fade(gathered, 0f))
        c.drawCircle(0f, 0f, r, p)

        // Lit edge: strong above, a reflection below, almost nothing at the sides.
        val w = maxOf(1f, 0.9f * density)
        p.style = Paint.Style.STROKE
        p.strokeWidth = w
        p.shader = LinearGradient(
            -0.5f * r, -r, 0.5f * r, r,
            intArrayOf(fade(Color.WHITE, 0.95f * shine), fade(Color.WHITE, 0.10f), fade(Color.WHITE, 0.03f), fade(Color.WHITE, 0.45f * shine)),
            floatArrayOf(0f, 0.38f, 0.66f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawCircle(0f, 0f, r - w / 2, p)

        // Reflection of the lamp: a soft crescent that follows the edge.
        val moon = Path().apply { addCircle(0f, 0f, r * 0.86f, Path.Direction.CW) }
        moon.op(Path().apply { addCircle(r * 0.09f, r * 0.17f, r * 0.88f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        p.style = Paint.Style.FILL
        p.maskFilter = BlurMaskFilter(maxOf(0.5f, r * 0.07f), BlurMaskFilter.Blur.NORMAL)
        p.shader = LinearGradient(-0.45f * r, -r, 0.1f * r, 0.1f * r, fade(Color.WHITE, 0.75f * shine), fade(Color.WHITE, 0f), Shader.TileMode.CLAMP)
        c.drawPath(moon, p)
        return bitmap
    }
}
