package es.vidaqr.freeflow.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.DecelerateInterpolator
import es.vidaqr.freeflow.R

/**
 * The floating mic: a flat coloured circle with a white glyph and a hairline rim that keeps it visible on any
 * background. Drawn with a handful of Canvas calls, no bitmaps or layouts.
 *
 * Redraw budget: idle = nothing. Recording = at most one redraw per mic level poll (10 Hz). Busy = spinner at
 * ~12 fps with postDelayed (not every vsync, so 120 Hz panels can idle down), only while a request is in flight.
 * State changes get one short scale "pop" (ViewPropertyAnimator, ends by itself); results flash for ~1 s.
 *
 * While idle the window is just the circle plus a hairline for the shadow (so the transparent margin never
 * swallows taps meant for the app below); while recording/busy it grows by [padPx] on each side for the level
 * halo and the cancel badge.
 */
@SuppressLint("ViewConstructor") // created in code only, never inflated
class BubbleView(context: Context, val diameterPx: Int) : View(context) {

    enum class State { IDLE, RECORDING, BUSY }

    /** Short-lived result shown on the idle bubble. */
    enum class Feedback { NONE, DONE, WARN, ERROR }

    private val density = resources.displayMetrics.density

    /** Padding around the circle for the level halo and the cancel badge (only while expanded). */
    val padPx: Int = (diameterPx * 0.3f).toInt()
    private val compactPadPx: Int = (3 * density).toInt()

    /** Current window size for [state]. */
    val sizePx: Int get() = diameterPx + 2 * (if (state == State.IDLE) compactPadPx else padPx)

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
            pop()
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

    /** Groq key or mic permission missing: a small amber dot invites a tap (which opens the setup). */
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

    // ---- Paints (allocated once; shaders rebuilt only when the window size changes) -------------------------

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = COLOR_REC
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = 0x59FFFFFF
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = diameterPx * 0.075f
    }
    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val spin = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = diameterPx * 0.075f
    }
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB1E1E28.toInt() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_WARN }

    private val idleColor = context.getColor(R.color.bubble)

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
    private val radius get() = diameterPx / 2f

    val badgeRadius: Float get() = diameterPx * 0.22f
    val badgeCx: Float get() = if (badgeOnLeft) cx - radius * 0.8f else cx + radius * 0.8f
    val badgeCy: Float get() = cy - radius * 0.8f

    fun isOnBadge(x: Float, y: Float): Boolean {
        val dx = x - badgeCx
        val dy = y - badgeCy
        val r = badgeRadius + 8 * density // generous touch slop
        return dx * dx + dy * dy <= r * r
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = radius
        val x = w / 2f
        val y = h / 2f
        val sr = r + 2.6f * density
        shadow.shader = RadialGradient(
            x, y + density, sr,
            intArrayOf(0x40000000, 0x40000000, 0x00000000), floatArrayOf(0f, (r - density) / sr, 1f), Shader.TileMode.CLAMP,
        )
        val hr = r + padPx
        halo.shader = RadialGradient(
            x, y, hr,
            intArrayOf(0x00D92D20, 0x66D92D20, 0x00D92D20), floatArrayOf(0f, r / hr, 1f), Shader.TileMode.CLAMP,
        )
        spin.shader = SweepGradient(x, y, intArrayOf(0x00FFFFFF, 0xFFFFFFFF.toInt()), floatArrayOf(0f, 0.8f))
    }

    override fun onDraw(canvas: Canvas) {
        val r = radius
        if (state == State.RECORDING && level > 0f) {
            canvas.drawCircle(cx, cy, r + padPx * level, halo)
            haloRing.alpha = (90 * level).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r + padPx * level * 0.8f, haloRing)
        }
        canvas.drawCircle(cx, cy, r + 2.6f * density, shadow)
        body.color = when {
            state == State.RECORDING -> COLOR_REC
            feedback == Feedback.DONE -> COLOR_DONE
            feedback == Feedback.WARN -> COLOR_WARN
            feedback == Feedback.ERROR -> COLOR_REC
            else -> idleColor
        }
        canvas.drawCircle(cx, cy, r, body)
        canvas.drawCircle(cx, cy, r - rim.strokeWidth / 2, rim)

        when (state) {
            State.IDLE -> when (feedback) {
                Feedback.DONE -> drawCheck(canvas, r)
                Feedback.WARN, Feedback.ERROR -> drawExclamation(canvas, r)
                Feedback.NONE -> {
                    drawMic(canvas, r)
                    if (needsSetup) drawSetupDot(canvas, r)
                }
            }
            State.RECORDING -> {
                val s = r * 0.3f
                rect.set(cx - s, cy - s, cx + s, cy + s)
                canvas.drawRoundRect(rect, s * 0.35f, s * 0.35f, glyphFill)
                drawBadge(canvas)
            }
            State.BUSY -> {
                val s = r * 0.48f
                rect.set(cx - s, cy - s, cx + s, cy + s)
                canvas.save()
                canvas.rotate(spinnerAngle, cx, cy)
                canvas.drawArc(rect, 0f, 288f, false, spin)
                canvas.restore()
            }
        }
    }

    private fun drawMic(canvas: Canvas, r: Float) {
        val w = r * 0.30f
        val h = r * 0.56f
        val top = cy - r * 0.52f
        rect.set(cx - w / 2, top, cx + w / 2, top + h)
        canvas.drawRoundRect(rect, w / 2, w / 2, glyphFill)
        path.reset()
        val cupR = r * 0.34f
        rect.set(cx - cupR, top + h - cupR * 1.25f, cx + cupR, top + h + cupR * 0.75f)
        path.addArc(rect, 0f, 180f)
        canvas.drawPath(path, glyph)
        val stemTop = top + h + cupR * 0.75f
        canvas.drawLine(cx, stemTop, cx, stemTop + r * 0.16f, glyph)
    }

    private fun drawCheck(canvas: Canvas, r: Float) {
        path.reset()
        path.moveTo(cx - r * 0.32f, cy + r * 0.02f)
        path.lineTo(cx - r * 0.08f, cy + r * 0.26f)
        path.lineTo(cx + r * 0.34f, cy - r * 0.2f)
        canvas.drawPath(path, glyph)
    }

    private fun drawExclamation(canvas: Canvas, r: Float) {
        canvas.drawLine(cx, cy - r * 0.34f, cx, cy + r * 0.06f, glyph)
        canvas.drawCircle(cx, cy + r * 0.3f, glyph.strokeWidth * 0.62f, glyphFill)
    }

    private fun drawSetupDot(canvas: Canvas, r: Float) {
        val dx = cx + r * 0.68f
        val dy = cy - r * 0.68f
        val dr = r * 0.2f
        canvas.drawCircle(dx, dy, dr + density * 1.5f, glyphFill)
        canvas.drawCircle(dx, dy, dr, dot)
    }

    private fun drawBadge(canvas: Canvas) {
        val br = badgeRadius
        canvas.drawCircle(badgeCx, badgeCy, br, badgeFill)
        canvas.drawCircle(badgeCx, badgeCy, br - rim.strokeWidth / 2, rim)
        val s = br * 0.4f
        val old = glyph.strokeWidth
        glyph.strokeWidth = br * 0.2f
        canvas.drawLine(badgeCx - s, badgeCy - s, badgeCx + s, badgeCy + s, glyph)
        canvas.drawLine(badgeCx - s, badgeCy + s, badgeCx + s, badgeCy - s, glyph)
        glyph.strokeWidth = old
    }

    // ---- Transitions (all finite) ----------------------------------------------------------------------------

    /** Fades in when the window is added. */
    fun appear() {
        alpha = 0f
        animate().alpha(1f).setDuration(120L)
    }

    /** Shows a result glyph on the idle bubble for about a second. */
    fun flash(kind: Feedback) {
        if (state != State.IDLE || kind == Feedback.NONE) return
        feedback = kind
        describe()
        invalidate()
        pop()
        removeCallbacks(clearFeedback)
        postDelayed(clearFeedback, FEEDBACK_MS)
    }

    private fun pop() {
        if (!isAttachedToWindow) return
        scaleX = 0.88f
        scaleY = 0.88f
        animate().scaleX(1f).scaleY(1f).setDuration(180L).setInterpolator(DecelerateInterpolator())
    }

    private fun describe() {
        contentDescription = when {
            state == State.RECORDING -> "Grabando. Toca para enviar"
            state == State.BUSY -> "Transcribiendo"
            feedback == Feedback.DONE -> "Texto insertado"
            feedback == Feedback.WARN -> "No se detectó voz"
            feedback == Feedback.ERROR -> "No se pudo dictar"
            needsSetup -> "Dictar por voz (falta configurar FreeFlow)"
            else -> "Dictar por voz"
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
        animate().cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val COLOR_REC = 0xFFD92D20.toInt()
        private const val COLOR_DONE = 0xFF1B7F47.toInt()
        private const val COLOR_WARN = 0xFFB45F06.toInt()
        private const val SPINNER_FRAME_MS = 80L
        private const val FEEDBACK_MS = 1100L
    }
}
