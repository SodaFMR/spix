package es.vidaqr.freeflow.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.SparseArray
import android.view.View
import es.vidaqr.freeflow.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The floating mic: a disc of diffused light, like the HiLight on the back of the Pixel 11 Pro. With Gemini's colours it
 * is ready, recording or transcribing. A plain colour is a result, and grey (light off) can't start a dictation now. The
 * icons are Google's Material Symbols.
 *
 * Each light is painted once into bitmaps ([Light]) and copied from there, turned or grown.
 *
 * Redraw budget: idle = nothing. The light turns at 20 fps while recording and at 30 while a request is in flight, with
 * postDelayed (not every vsync, so 120 Hz panels can idle down). With animations off (battery saver does that too) it
 * doesn't turn, and recording redraws at most once per mic level poll (10 Hz). Results flash for ~1 s. No view property
 * animations (alpha, scale): this view is the root of a window drawn in software, where they change nothing on screen and
 * still redraw every frame.
 *
 * The window only grows (by [padPx] on each side) while recording, for the bloom and the cancel badge, so the
 * transparent margin doesn't swallow taps meant for the app below the rest of the time.
 */
@SuppressLint("ViewConstructor") // created in code only, never inflated
class BubbleView(context: Context, val diameterPx: Int) : View(context) {

    enum class State { IDLE, RECORDING, BUSY }

    /** Short-lived result shown on the idle bubble. */
    enum class Feedback { NONE, DONE, WARN, ERROR }

    private val density = resources.displayMetrics.density

    private val padPx: Int = (22 * density).toInt()
    /** Room for the bloom, and at least a 48 dp touch target for the small size. */
    private val compactPadPx: Int = maxOf((6 * density).toInt(), ((48 * density).toInt() - diameterPx) / 2)

    /** Current window size for [state]. */
    val sizePx: Int get() = diameterPx + 2 * (if (state == State.RECORDING) padPx else compactPadPx)

    var state: State = State.IDLE
        set(value) {
            if (field == value) return
            field = value
            level = 0f
            shownLevel = 0f
            feedback = Feedback.NONE
            removeCallbacks(clearFeedback)
            if (value == State.IDLE) stopTurning() else startTurning()
            describe()
            requestLayout()
            invalidate()
        }

    /** Mic level 0..1 while recording: the bloom grows with it. */
    var level: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            if (turning || state != State.RECORDING) return
            // No frames to ease it: fast attack, slower release, so the bloom breathes instead of flickering.
            val v = if (field >= shownLevel) field else shownLevel * 0.6f + field * 0.4f
            if (abs(v - shownLevel) < 0.02f) return
            shownLevel = v
            invalidate()
        }
    private var shownLevel = 0f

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

    private val radius = diameterPx / 2f
    private val gemini = Light(radius)
    private val plain = Light(radius)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Darkens the light behind a white icon, which otherwise gets lost where the warm colours reach the centre. */
    private val shade = Paint().apply {
        shader = RadialGradient(0f, 0f, radius * SHADE_REACH, intArrayOf(SHADE, fade(SHADE, 0.82f), fade(SHADE, 0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    }
    private val icons = SparseArray<Drawable>()

    private var angle = REST_ANGLE
    private var turning = false
    private var lastFrame = 0L
    private val turn = object : Runnable {
        override fun run() {
            if (!turning) return
            val now = SystemClock.uptimeMillis()
            val seconds = minOf(now - lastFrame, 100L) / 1000f
            lastFrame = now
            shownLevel += (level - shownLevel) * (if (level > shownLevel) 0.6f else 0.25f)
            angle = (angle + seconds * if (state == State.BUSY) BUSY_SPEED else REC_SPEED + shownLevel * VOICE_SPEED) % 360f
            invalidate()
            postDelayed(this, frameMs)
        }
    }
    private val frameMs get() = if (state == State.BUSY) BUSY_FRAME_MS else REC_FRAME_MS

    init {
        isSoundEffectsEnabled = false
        // Content description changes (recording, done…) are announced by TalkBack without extra events.
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        describe()
    }

    /** Taps arrive through the service's touch listener, which calls this so TalkBack and touch share one path. */
    override fun performClick(): Boolean = super.performClick()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(sizePx, sizePx)

    /** Next to the edge of the screen, a drag that starts on the bubble would count as the back gesture. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    private val cx get() = width / 2f
    private val cy get() = height / 2f

    // ---- Cancel badge: outside the disc, so a tap on the disc always stops and never discards -----------------

    private val badgeOffset = minOf((radius + 19 * density) * 0.7071f, radius + 8 * density)
    private val badgeCx get() = if (badgeOnLeft) cx - badgeOffset else cx + badgeOffset
    private val badgeCy get() = cy - badgeOffset

    fun isOnBadge(x: Float, y: Float): Boolean =
        hypot(x - cx, y - cy) > radius + 1.5f * density && hypot(x - badgeCx, y - badgeCy) <= 20 * density

    // ---- Drawing ----------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val rest = radius + compactPadPx
        when {
            state == State.RECORDING -> {
                gemini.draw(canvas, cx, cy, Light.GEMINI, angle, radius + padPx * (0.45f + 0.55f * shownLevel))
                shadedIcon(canvas, R.drawable.ic_stop)
                fill.color = BADGE_EDGE
                canvas.drawCircle(badgeCx, badgeCy, 13 * density, fill)
                fill.color = BADGE
                canvas.drawCircle(badgeCx, badgeCy, 12 * density, fill)
                icon(canvas, R.drawable.ic_close, Color.WHITE, badgeCx, badgeCy, 16 * density)
            }
            state == State.BUSY -> gemini.draw(canvas, cx, cy, Light.GEMINI, angle, rest)
            feedback == Feedback.DONE -> {
                plain.draw(canvas, cx, cy, Light.TEAL, reach = rest)
                icon(canvas, R.drawable.ic_check, INK)
            }
            feedback == Feedback.WARN -> {
                plain.draw(canvas, cx, cy, Light.YELLOW, reach = rest)
                icon(canvas, R.drawable.ic_alert, INK)
            }
            feedback == Feedback.ERROR -> {
                plain.draw(canvas, cx, cy, Light.PINK, reach = rest)
                icon(canvas, R.drawable.ic_alert, Color.WHITE)
            }
            needsSetup -> {
                plain.draw(canvas, cx, cy, Light.OFF)
                icon(canvas, R.drawable.ic_mic, Color.WHITE)
                fill.color = DOT
                canvas.drawCircle(cx + radius * 0.70f, cy - radius * 0.70f, diameterPx * 0.13f, fill)
            }
            else -> {
                gemini.draw(canvas, cx, cy, Light.GEMINI, REST_ANGLE, rest)
                shadedIcon(canvas, R.drawable.ic_mic)
            }
        }
    }

    private fun shadedIcon(canvas: Canvas, id: Int) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.drawCircle(0f, 0f, radius * SHADE_REACH, shade)
        canvas.restore()
        icon(canvas, id, Color.WHITE)
    }

    private fun icon(canvas: Canvas, id: Int, color: Int, x: Float = cx, y: Float = cy, size: Float = diameterPx * 0.56f) {
        val d = icons[id] ?: context.getDrawable(id)!!.mutate().also { icons.put(id, it) }
        d.setTint(color)
        at(d, x, y, size)
        d.draw(canvas)
    }

    private fun at(d: Drawable, x: Float, y: Float, size: Float) =
        d.setBounds((x - size / 2).roundToInt(), (y - size / 2).roundToInt(), (x + size / 2).roundToInt(), (y + size / 2).roundToInt())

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
        contentDescription = context.getString(
            when {
                state == State.RECORDING -> R.string.bubble_recording
                state == State.BUSY -> R.string.bubble_busy
                feedback == Feedback.DONE -> R.string.bubble_done
                feedback == Feedback.WARN -> R.string.nothing_heard
                feedback == Feedback.ERROR -> R.string.bubble_failed
                needsSetup -> R.string.bubble_setup
                else -> R.string.bubble_dictate
            },
        )
    }

    private fun startTurning() {
        if (turning || !ValueAnimator.areAnimatorsEnabled()) return
        turning = true
        lastFrame = SystemClock.uptimeMillis()
        postDelayed(turn, frameMs)
    }

    private fun stopTurning() {
        turning = false
        angle = REST_ANGLE
        removeCallbacks(turn)
    }

    override fun onDetachedFromWindow() {
        stopTurning()
        removeCallbacks(clearFeedback)
        super.onDetachedFromWindow()
    }

    companion object {
        // Each frame costs the system about four times what the drawing does, so the long state gets fewer.
        private const val REC_FRAME_MS = 50L
        private const val BUSY_FRAME_MS = 33L
        private const val FEEDBACK_MS = 1100L

        /** Warm patch at the upper right. */
        private const val REST_ANGLE = -48f
        // Degrees per second. Google's own light takes 1.7 s per turn, about 210.
        private const val REC_SPEED = 110f
        private const val VOICE_SPEED = 160f
        private const val BUSY_SPEED = 400f

        private const val SHADE = 0x991B3FC4.toInt()
        private const val SHADE_REACH = 0.86f
        private const val INK = 0xFF15201E.toInt()
        private const val BADGE = 0xFF1B1C19.toInt()
        private const val BADGE_EDGE = 0xFF5C5D59.toInt()
        private const val DOT = 0xFFFFC233.toInt()
    }
}
