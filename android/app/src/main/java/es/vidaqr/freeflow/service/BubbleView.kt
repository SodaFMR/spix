package es.vidaqr.freeflow.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.SparseArray
import android.view.View
import es.vidaqr.freeflow.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What Spix shows over the keyboard: a button with a microphone and, while dictating, a strip of light with a cross to
 * discard the take and a tick to finish it, as in Gboard's own voice typing. The strip loses both buttons while the text
 * is on its way, and the button shows the result for about a second. The icons are Google's Material Symbols.
 *
 * It draws on [surface], which hangs from the keyboard and moves with it, or on itself when there is none (Android 13 and
 * earlier, or no keyboard to hang from). Either way this view is what takes the touches and what TalkBack reads.
 *
 * Redraw budget: idle = nothing, after a sweep of under a second when it appears. The strip opens at 60 fps and goes on
 * at 25, with postDelayed (not every vsync, so 120 Hz panels can idle down). With animations off (battery saver does that
 * too) nothing moves by itself, and the strip redraws at most once per mic level poll (10 Hz).
 */
@SuppressLint("ViewConstructor") // created in code only, never inflated
internal class BubbleView(context: Context, val diameterPx: Int) : View(context) {

    enum class State { IDLE, RECORDING, BUSY }

    /** Short-lived result shown on the idle button. */
    enum class Feedback { NONE, DONE, WARN, ERROR }

    private val density = resources.displayMetrics.density
    private val tones = Tones(context)
    private val radius = diameterPx / 2f
    private val chip = Chip(radius, density, tones)

    /** Side of the idle window: at least a 48 dp touch target. */
    val idleSizePx: Int = maxOf(diameterPx + (4 * density).roundToInt(), (48 * density).roundToInt())

    var state: State = State.IDLE
        set(value) {
            if (field == value) return
            if (field == State.IDLE) openedAt = SystemClock.uptimeMillis()
            field = value
            since = SystemClock.uptimeMillis()
            level = 0f
            if (value == State.RECORDING) shownLevel = 0f
            feedback = Feedback.NONE
            removeCallbacks(clearFeedback)
            if (value == State.IDLE) {
                strip = null
                phase = 1f
            }
            describe()
            animate(value != State.IDLE)
            redraw()
        }

    /** Mic level 0..1 while recording: the light rises with it. */
    var level: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            if (moving || state != State.RECORDING) return
            // No frames to ease it: fast attack, slower release, so the light breathes instead of flickering.
            val v = if (field >= shownLevel) field else shownLevel * 0.6f + field * 0.4f
            if (abs(v - shownLevel) < 0.02f) return
            shownLevel = v
            redraw()
        }
    private var shownLevel = 0f

    /** Groq key or mic permission missing: an amber dot invites a tap (which opens the setup). */
    var needsSetup: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            describe()
            redraw()
        }

    private var feedback = Feedback.NONE
    private val clearFeedback = Runnable {
        feedback = Feedback.NONE
        describe()
        redraw()
    }

    // ---- Where it draws ---------------------------------------------------------------------------------------

    /** It must show the current picture already (see [paint]). The one before is detached. */
    var surface: KeyboardSurface? = null
        set(value) {
            val old = field
            if (old === value) return
            field = value
            if ((old == null) != (value == null)) invalidate() // this view clears itself, or takes over
            old?.detach()
        }

    private var strip: Strip? = null
    private var stripWidth = 0
    private var stripHeight = 0
    private var docked = true
    private var tickOnRight = true

    /** Size of the strip and which end has the tick. [docked]: it fills the keyboard's top row; otherwise it floats. */
    fun shapeStrip(width: Int, height: Int, docked: Boolean, tickOnRight: Boolean) {
        if (strip != null && width == stripWidth && height == stripHeight && docked == this.docked && tickOnRight == this.tickOnRight) return
        stripWidth = width
        stripHeight = height
        this.docked = docked
        this.tickOnRight = tickOnRight
        strip = Strip(width, height, docked, density, tones)
        redraw()
    }

    private val drawNow = Runnable {
        val s = surface
        if (s == null) invalidate() else s.draw(::paint)
    }

    /** Several changes at once end up in one picture. */
    private fun redraw() {
        removeCallbacks(drawNow)
        post(drawNow)
    }

    // ---- Movement ---------------------------------------------------------------------------------------------

    private var moving = false
    private var openedAt = 0L
    private var since = 0L
    /** How far the light has crossed the idle button; 1 is at rest. */
    private var phase = 1f
    private val frame = object : Runnable {
        override fun run() {
            if (!moving) return
            shownLevel += (level - shownLevel) * (if (level > shownLevel) 0.5f else 0.18f)
            if (state == State.IDLE) {
                phase = ((SystemClock.uptimeMillis() - since) / SWEEP_MS).coerceAtMost(1f)
                if (phase >= 1f) moving = false
            }
            drawNow.run()
            if (moving) postDelayed(this, if (SystemClock.uptimeMillis() - openedAt < OPEN_MS) OPEN_FRAME_MS else FRAME_MS)
        }
    }

    private fun animate(on: Boolean) {
        removeCallbacks(frame)
        moving = on && ValueAnimator.areAnimatorsEnabled()
        if (moving) post(frame)
    }

    /** The light crosses the button once, when it shows up with the keyboard. */
    fun sweep() {
        if (state != State.IDLE || needsSetup || !ValueAnimator.areAnimatorsEnabled()) return
        since = SystemClock.uptimeMillis()
        phase = 0f
        animate(true)
    }

    init {
        isSoundEffectsEnabled = false
        // Content description changes (recording, done…) are announced by TalkBack without extra events.
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        describe()
    }

    /** Taps arrive through the service's touch listener, which calls this so TalkBack and touch share one path. */
    override fun performClick(): Boolean = super.performClick()

    /** Next to the edge of the screen, a drag that starts on the button would count as the back gesture. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    /** The strip's ends, as wide as they are high, are its buttons. In between a tap does nothing. */
    fun isOnTick(x: Float): Boolean = if (tickOnRight) x >= width - buttonZone else x < buttonZone
    fun isOnCross(x: Float): Boolean = if (tickOnRight) x < buttonZone else x >= width - buttonZone
    private val buttonZone get() = maxOf(height.toFloat(), 56 * density)

    // ---- Drawing ----------------------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icons = SparseArray<Drawable>()

    override fun onDraw(canvas: Canvas) {
        if (surface == null) paint(canvas)
    }

    /** The whole picture, for a canvas of the window's size. */
    fun paint(canvas: Canvas) {
        val s = strip
        if (state == State.IDLE || s == null) paintIdle(canvas) else paintStrip(canvas, s)
    }

    private fun paintIdle(canvas: Canvas) {
        val c = idleSizePx / 2f
        val size = diameterPx * 0.6f
        when {
            feedback == Feedback.DONE -> {
                chip.draw(canvas, c, c, 1f)
                icon(canvas, R.drawable.ic_check, tones.onButton, c, c, size)
            }
            feedback != Feedback.NONE -> {
                fill.color = if (feedback == Feedback.WARN) tones.amber else tones.warn
                canvas.drawCircle(c, c, radius, fill)
                icon(canvas, R.drawable.ic_alert, tones.panel, c, c, size)
            }
            needsSetup -> {
                fill.color = tones.button
                canvas.drawCircle(c, c, radius, fill)
                icon(canvas, R.drawable.ic_mic, tones.onButton, c, c, size)
                fill.color = tones.panel
                canvas.drawCircle(c + radius * 0.68f, c - radius * 0.68f, 6.5f * density, fill)
                fill.color = tones.amber
                canvas.drawCircle(c + radius * 0.68f, c - radius * 0.68f, 4.5f * density, fill)
            }
            else -> {
                chip.draw(canvas, c, c, phase)
                icon(canvas, R.drawable.ic_mic, tones.onButton, c, c, size)
            }
        }
    }

    private fun paintStrip(canvas: Canvas, strip: Strip) {
        val now = SystemClock.uptimeMillis()
        val time = (now - openedAt) / 1000f
        val here = (now - since) / 1000f
        val busy = state == State.BUSY
        val open = if (moving) (time * 1000 / OPEN_MS).coerceAtMost(1f).let { 1 - (1 - it) * (1 - it) } else 1f
        // The dots cross the strip now and then while it listens, and without a pause while the text is on its way.
        val front = when {
            !moving -> if (busy) 0.5f else -1f
            busy -> run(here, BUSY_SWEEP_S, BUSY_SWEEP_S)
            else -> run(here + 0.45f * SWEEP_S, SWEEP_S, SWEEP_EVERY_S)
        }
        strip.draw(canvas, time, open, shownLevel, front)

        val shown = when {
            !moving -> if (busy) 0f else 1f
            busy -> 1 - here / BUTTONS_OUT_S
            else -> open * 2
        }
        val alpha = (shown.coerceIn(0f, 1f) * 255).toInt()
        if (alpha == 0) return
        val inset = if (docked) INSET_DP * density else stripHeight / 2f
        val y = stripHeight / 2f
        val r = if (docked) BUTTON_DP * density / 2 else stripHeight / 2f - 6 * density
        val tick = if (tickOnRight) stripWidth - inset else inset
        button(canvas, stripWidth - tick, y, r, tones.button, R.drawable.ic_close, tones.onButton, alpha)
        button(canvas, tick, y, r, tones.done, R.drawable.ic_check, tones.onDone, alpha)
    }

    /** Where the dots are [seconds] after they set off, when they take [length] and set off again [every] so many. */
    private fun run(seconds: Float, length: Float, every: Float) =
        -Strip.LEAD + (1 + Strip.LEAD + Strip.TRAIL) * (seconds % every) / length

    private fun button(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, id: Int, ink: Int, alpha: Int) {
        fill.color = color
        fill.alpha = alpha
        canvas.drawCircle(x, y, r, fill)
        icon(canvas, id, ink, x, y, r * 1.42f, alpha)
    }

    private fun icon(canvas: Canvas, id: Int, color: Int, x: Float, y: Float, size: Float, alpha: Int = 255) {
        val d = icons[id] ?: context.getDrawable(id)!!.mutate().also { icons.put(id, it) }
        d.setTint(color)
        d.alpha = alpha
        d.setBounds((x - size / 2).roundToInt(), (y - size / 2).roundToInt(), (x + size / 2).roundToInt(), (y + size / 2).roundToInt())
        d.draw(canvas)
    }

    // ---- Results ----------------------------------------------------------------------------------------------

    /** Shows a result glyph on the idle button for about a second. */
    fun flash(kind: Feedback) {
        if (state != State.IDLE || kind == Feedback.NONE) return
        feedback = kind
        describe()
        redraw()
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

    override fun onDetachedFromWindow() {
        animate(false)
        removeCallbacks(drawNow)
        removeCallbacks(clearFeedback)
        surface = null
        super.onDetachedFromWindow()
    }

    companion object {
        private const val OPEN_FRAME_MS = 16L
        private const val FRAME_MS = 40L
        private const val FEEDBACK_MS = 1100L
        private const val OPEN_MS = 560f
        private const val SWEEP_MS = 640f
        private const val SWEEP_S = 3.4f
        private const val SWEEP_EVERY_S = 5.2f
        private const val BUSY_SWEEP_S = 1.3f
        private const val BUTTONS_OUT_S = 0.15f

        // Gboard's own buttons.
        private const val BUTTON_DP = 34
        private const val INSET_DP = 23
    }
}
