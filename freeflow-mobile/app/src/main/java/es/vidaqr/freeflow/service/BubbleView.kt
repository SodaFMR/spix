package es.vidaqr.freeflow.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import es.vidaqr.freeflow.R
import kotlin.math.hypot

/**
 * The floating mic, in the language of the phone's quick settings: a rounded square filled with the theme colour
 * is ready, a dark one with a coloured rim can't start a dictation now, and a red disc is recording. Fill and rim
 * have opposite luminance, so one of the two stands out on any app. Solid paints only, no bitmaps or shaders.
 *
 * Redraw budget: idle = nothing. Recording = at most one redraw per mic level poll (10 Hz). Busy = spinner at
 * ~12 fps with postDelayed (not every vsync, so 120 Hz panels can idle down), only while a request is in flight.
 * A state change is one redraw; results flash for ~1 s. No view property animations (alpha, scale): this view is
 * the root of a window drawn in software, where they change nothing on screen and still redraw every frame.
 *
 * The window only grows (by [padPx] on each side) while recording, for the level halo and the cancel badge, so the
 * transparent margin doesn't swallow taps meant for the app below the rest of the time.
 */
@SuppressLint("ViewConstructor") // created in code only, never inflated
class BubbleView(context: Context, val diameterPx: Int) : View(context) {

    enum class State { IDLE, RECORDING, BUSY }

    /** Short-lived result shown on the idle bubble. */
    enum class Feedback { NONE, DONE, WARN, ERROR }

    private val density = resources.displayMetrics.density

    private val padPx: Int = (22 * density).toInt()
    /** Room for the rim, and at least a 48 dp touch target for the small size. */
    private val compactPadPx: Int = maxOf((3 * density).toInt(), ((48 * density).toInt() - diameterPx) / 2)

    /** Current window size for [state]. */
    val sizePx: Int get() = diameterPx + 2 * (if (state == State.RECORDING) padPx else compactPadPx)

    var state: State = State.IDLE
        set(value) {
            if (field == value) return
            field = value
            smoothedLevel = 0f
            feedback = Feedback.NONE
            removeCallbacks(clearFeedback)
            if (value == State.BUSY) startSpinner() else stopSpinner()
            describe()
            requestLayout()
            invalidate()
        }

    /** Mic level 0..1 while recording. Fast attack, slower release, so the halo breathes instead of flickering. */
    var level: Float
        get() = smoothedLevel
        set(value) {
            val target = value.coerceIn(0f, 1f)
            val v = if (target >= smoothedLevel) target else smoothedLevel * 0.6f + target * 0.4f
            if (kotlin.math.abs(v - smoothedLevel) < 0.02f) return
            smoothedLevel = v
            invalidate()
        }
    private var smoothedLevel = 0f

    /** Which side the cancel badge sits on (towards the screen centre). */
    var badgeOnLeft: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Groq key or mic permission missing: an amber dot invites a tap (which opens the setup). */
    var needsSetup: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            describe()
            invalidate()
        }

    private var feedback = Feedback.NONE
    private val clearFeedback = Runnable {
        feedback = Feedback.NONE
        describe()
        invalidate()
    }

    // ---- Colours and paints (allocated once) ----------------------------------------------------------------

    private val accent = context.getColor(R.color.accent)
    private val onAccent = context.getColor(R.color.on_accent)
    private val surface = context.getColor(R.color.card)
    private val readyRim = context.getColor(R.color.bubble_rim)
    private val amber = context.getColor(R.color.amber)
    private val warn = context.getColor(R.color.warn)
    private val rec = context.getColor(R.color.rec)
    private val onRec = context.getColor(R.color.on_rec)
    private val badge = context.getColor(R.color.badge)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyphWidth = diameterPx * 0.075f
    private val rimWidth = 1.5f * density

    private val rect = RectF()
    private val path = Path()
    private var spinnerAngle = 0f
    private var spinning = false
    private val spinnerTick = object : Runnable {
        override fun run() {
            if (!spinning) return
            spinnerAngle = (spinnerAngle + 30f) % 360f
            invalidate()
            postDelayed(this, SPINNER_FRAME_MS)
        }
    }

    init {
        isSoundEffectsEnabled = false
        // Content description changes (recording, done…) are announced by TalkBack without extra events.
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        describe()
    }

    /** Taps arrive through the service's touch listener, which calls this so TalkBack and touch share one path. */
    override fun performClick(): Boolean = super.performClick()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(sizePx, sizePx)

    private val cx get() = width / 2f
    private val cy get() = height / 2f
    private val radius = diameterPx / 2f

    // ---- Cancel badge: outside the disc, so a tap on the disc always stops and never discards -----------------

    private val badgeRadius = 14 * density
    private val badgeOffset = minOf((radius + 19 * density) * 0.7071f, radius + 8 * density)
    private val badgeCx get() = if (badgeOnLeft) cx - badgeOffset else cx + badgeOffset
    private val badgeCy get() = cy - badgeOffset

    fun isOnBadge(x: Float, y: Float): Boolean =
        hypot(x - cx, y - cy) > radius + rimWidth && hypot(x - badgeCx, y - badgeCy) <= 20 * density

    // ---- Drawing ----------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        when {
            state == State.RECORDING -> drawRecording(canvas)
            state == State.BUSY -> {
                drawBody(canvas, surface, accent)
                val s = radius * 0.46f
                rect.set(cx - s, cy - s, cx + s, cy + s)
                canvas.drawArc(rect, spinnerAngle, 270f, false, stroke(accent, glyphWidth))
            }
            feedback == Feedback.DONE -> {
                drawBody(canvas, accent, readyRim)
                drawCheck(canvas, onAccent)
            }
            feedback != Feedback.NONE -> {
                val c = if (feedback == Feedback.WARN) amber else warn
                drawBody(canvas, surface, c)
                drawExclamation(canvas, c)
            }
            needsSetup -> {
                drawBody(canvas, surface, accent)
                drawMic(canvas, accent)
                val r = radius * 0.22f
                canvas.drawCircle(cx + radius * 0.72f, cy - radius * 0.72f, r + rimWidth, solid(surface))
                canvas.drawCircle(cx + radius * 0.72f, cy - radius * 0.72f, r, solid(amber))
            }
            else -> {
                drawBody(canvas, accent, readyRim)
                drawMic(canvas, onAccent)
            }
        }
    }

    private fun solid(color: Int) = fill.apply { this.color = color }

    private fun stroke(color: Int, width: Float) = line.apply { this.color = color; strokeWidth = width }

    /** Rounded square with the corner proportion of the quick settings tiles. */
    private fun drawBody(canvas: Canvas, color: Int, rim: Int) {
        val corner = diameterPx * 0.30f
        val r = radius + rimWidth
        rect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawRoundRect(rect, corner + rimWidth, corner + rimWidth, solid(rim))
        rect.inset(rimWidth, rimWidth)
        canvas.drawRoundRect(rect, corner, corner, solid(color))
    }

    private fun drawRecording(canvas: Canvas) {
        if (level > 0f) {
            fill.color = rec
            fill.alpha = 0x47
            canvas.drawCircle(cx, cy, radius + 4 * density + level * (padPx - 6 * density), fill)
        }
        canvas.drawCircle(cx, cy, radius + rimWidth, solid(onRec))
        canvas.drawCircle(cx, cy, radius, solid(rec))
        val s = diameterPx * 0.15f
        rect.set(cx - s, cy - s, cx + s, cy + s)
        canvas.drawRoundRect(rect, s * 0.3f, s * 0.3f, solid(onRec))

        canvas.drawCircle(badgeCx, badgeCy, badgeRadius, solid(badge))
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius - density / 2, stroke(0x66FFFFFF, density))
        val a = 4.5f * density
        stroke(onRec, 2 * density)
        canvas.drawLine(badgeCx - a, badgeCy - a, badgeCx + a, badgeCy + a, line)
        canvas.drawLine(badgeCx - a, badgeCy + a, badgeCx + a, badgeCy - a, line)
    }

    private fun drawMic(canvas: Canvas, color: Int) {
        val r = radius
        val w = r * 0.30f
        val h = r * 0.56f
        val top = cy - r * 0.52f
        rect.set(cx - w / 2, top, cx + w / 2, top + h)
        canvas.drawRoundRect(rect, w / 2, w / 2, solid(color))
        val cupR = r * 0.34f
        val stemTop = top + h + cupR * 0.75f
        rect.set(cx - cupR, top + h - cupR * 1.25f, cx + cupR, stemTop)
        stroke(color, glyphWidth)
        canvas.drawArc(rect, 0f, 180f, false, line)
        canvas.drawLine(cx, stemTop, cx, stemTop + r * 0.16f, line)
    }

    private fun drawCheck(canvas: Canvas, color: Int) {
        val r = radius
        path.reset()
        path.moveTo(cx - r * 0.32f, cy + r * 0.02f)
        path.lineTo(cx - r * 0.08f, cy + r * 0.26f)
        path.lineTo(cx + r * 0.34f, cy - r * 0.2f)
        canvas.drawPath(path, stroke(color, glyphWidth))
    }

    private fun drawExclamation(canvas: Canvas, color: Int) {
        val r = radius
        canvas.drawLine(cx, cy - r * 0.34f, cx, cy + r * 0.06f, stroke(color, glyphWidth))
        canvas.drawCircle(cx, cy + r * 0.3f, glyphWidth * 0.62f, solid(color))
    }

    // ---- Transitions (all finite) ----------------------------------------------------------------------------

    /** Shows a result glyph on the idle bubble for about a second. */
    fun flash(kind: Feedback) {
        if (state != State.IDLE || kind == Feedback.NONE) return
        feedback = kind
        describe()
        invalidate()
        removeCallbacks(clearFeedback)
        postDelayed(clearFeedback, FEEDBACK_MS)
    }

    private fun describe() {
        contentDescription = when {
            state == State.RECORDING -> "Grabando. Toca para terminar"
            state == State.BUSY -> "Transcribiendo"
            feedback == Feedback.DONE -> "Texto escrito"
            feedback == Feedback.WARN -> "No se detectó voz"
            feedback == Feedback.ERROR -> "No se pudo dictar"
            needsSetup -> "Dictar. Falta configurar FreeFlow"
            else -> "Dictar"
        }
    }

    private fun startSpinner() {
        if (spinning) return
        spinning = true
        postDelayed(spinnerTick, SPINNER_FRAME_MS)
    }

    private fun stopSpinner() {
        spinning = false
        removeCallbacks(spinnerTick)
    }

    override fun onDetachedFromWindow() {
        stopSpinner()
        removeCallbacks(clearFeedback)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val SPINNER_FRAME_MS = 80L
        private const val FEEDBACK_MS = 1100L
    }
}
