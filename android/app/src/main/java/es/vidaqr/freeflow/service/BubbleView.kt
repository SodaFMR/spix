package es.vidaqr.freeflow.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.SparseArray
import android.view.View
import es.vidaqr.freeflow.R
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The floating mic: a drop with volume, lit from the upper left. In the theme colour it is ready, a dark one can't
 * start a dictation now, and a red one is recording. A thin outline of the opposite tone and the shadow keep it
 * visible on any app. The icons are Google's Material Symbols.
 *
 * The drop is painted once per colour into a bitmap ([Drop]) and copied from there, so the level halo and the spinner
 * don't pay for its gradients.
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
    /** Room for the shadow, and at least a 48 dp touch target for the small size. */
    private val compactPadPx: Int = maxOf((6 * density).toInt(), ((48 * density).toInt() - diameterPx) / 2)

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
    }
    private val glyphWidth = diameterPx * 0.075f

    private val main = Drop(diameterPx / 2f, density)
    private val small = Drop(BADGE_DP * density, density)
    private val dot = Drop(diameterPx * 0.13f, density)
    private val icons = SparseArray<Drawable>()

    private val rect = RectF()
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

    private val badgeOffset = minOf((radius + 19 * density) * 0.7071f, radius + 8 * density)
    private val badgeCx get() = if (badgeOnLeft) cx - badgeOffset else cx + badgeOffset
    private val badgeCy get() = cy - badgeOffset

    fun isOnBadge(x: Float, y: Float): Boolean =
        hypot(x - cx, y - cy) > radius + 1.5f * density && hypot(x - badgeCx, y - badgeCy) <= 20 * density

    // ---- Drawing ----------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        when {
            state == State.RECORDING -> drawRecording(canvas)
            state == State.BUSY -> {
                main.draw(canvas, cx, cy, surface, accent)
                val r = radius * 0.46f
                rect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawCircle(cx, cy, r, stroke(fade(accent, 0.22f)))
                canvas.drawArc(rect, spinnerAngle, 100f, false, stroke(accent))
            }
            feedback == Feedback.DONE -> {
                main.draw(canvas, cx, cy, accent, readyRim)
                icon(canvas, R.drawable.ic_check, onAccent)
            }
            feedback != Feedback.NONE -> {
                val c = if (feedback == Feedback.WARN) amber else warn
                main.draw(canvas, cx, cy, surface, c)
                icon(canvas, R.drawable.ic_alert, c)
            }
            needsSetup -> {
                main.draw(canvas, cx, cy, surface, accent)
                icon(canvas, R.drawable.ic_mic, accent)
                dot.draw(canvas, cx + radius * 0.70f, cy - radius * 0.70f, amber, surface)
            }
            else -> {
                main.draw(canvas, cx, cy, accent, readyRim)
                icon(canvas, R.drawable.ic_mic, onAccent)
            }
        }
    }

    private fun stroke(color: Int) = line.apply { this.color = color; strokeWidth = glyphWidth }

    private fun drawRecording(canvas: Canvas) {
        if (level > 0f) {
            fill.color = fade(rec, 0.28f)
            canvas.drawCircle(cx, cy, radius + 4 * density + level * (padPx - 6 * density), fill)
        }
        main.draw(canvas, cx, cy, rec, onRec)
        icon(canvas, R.drawable.ic_stop, onRec)
        small.draw(canvas, badgeCx, badgeCy, badge, onRec)
        icon(canvas, R.drawable.ic_close, onRec, badgeCx, badgeCy, 16 * density)
    }

    /** An icon that sits in the drop: its edge catches the light, or throws a shadow, half a point below. */
    private fun icon(canvas: Canvas, id: Int, color: Int, x: Float = cx, y: Float = cy, size: Float = diameterPx * 0.56f) {
        val d = icons[id] ?: context.getDrawable(id)!!.mutate().also { icons.put(id, it) }
        val light = Color.luminance(color) > 0.4f
        val drop = 0.7f * density
        d.setTint(if (light) 0x59000000 else 0x73FFFFFF)
        at(d, x, y + drop, size)
        d.draw(canvas)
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
        private const val BADGE_DP = 13f
        private const val FEEDBACK_MS = 1100L
    }
}
