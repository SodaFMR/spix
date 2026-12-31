package es.vidaqr.freeflow.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.SparseArray
import android.view.View
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.core.ChipGlow
import es.vidaqr.freeflow.core.StripGlow
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * What Spix shows over the keyboard: a button lit from its edge. While dictating, the same button follows the voice and
 * finishes the take, with a cross next to it to discard it, or a strip of light takes its place, with a cross and a tick
 * at its ends ([Shape.strip]). Then the button shows the result for about a second. The icons are Google's Material Symbols.
 *
 * It draws on [surface], which hangs from the keyboard and moves with it, or on itself when there is none (Android 13 and
 * earlier, or no keyboard to hang from). Either way this view is what takes the touches and what TalkBack reads.
 *
 * Redraw budget: idle = nothing, after a sweep of under a second when it appears. While recording, up to 20 pictures a
 * second with voice and none in silence, when only the microphone's level is read ten times a second. It uses postDelayed
 * (not every vsync, so 120 Hz panels can idle down). With animations off (battery saver does that too) nothing moves by
 * itself, and it only redraws when the voice changes.
 */
@SuppressLint("ViewConstructor") // created in code only, never inflated
internal class BubbleView(context: Context, private val look: Look) : View(context) {

    enum class State { IDLE, RECORDING, BUSY }

    /** Short-lived result shown on the idle button. */
    enum class Feedback { NONE, DONE, WARN, ERROR }

    /** Colours and light of the button, which cost more to work out than to draw. Kept from one keyboard to the next. */
    class Look(context: Context, val diameterPx: Int) {
        val density = context.resources.displayMetrics.density
        val tones = Tones(context)
        val chip = ChipGlow(diameterPx + 2 * ceil(density).toInt(), diameterPx / 2f, density, tones.ramp)
        val icons = SparseArray<Drawable>()
    }

    private val density = look.density
    private val tones = look.tones
    private val chip = look.chip
    val diameterPx = look.diameterPx
    private val radius = diameterPx / 2f

    /** Side of the idle window: at least a 48 dp touch target. */
    val idleSizePx: Int = maxOf(diameterPx + (4 * density).roundToInt(), (48 * density).roundToInt())

    var state: State = State.IDLE
        set(value) {
            if (field == value) return
            if (field == State.IDLE) {
                time = 0f
                front = -StripGlow.LEAD + 0.45f * RUN
                rested = 0f
                silence = 0f
            }
            field = value
            since = SystemClock.uptimeMillis()
            feedback = Feedback.NONE
            removeCallbacks(clearFeedback)
            if (value == State.RECORDING) {
                shown = 0f
                buttons = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f
            }
            if (value == State.IDLE) phase = 1f
            describe()
            move(value != State.IDLE)
        }

    /** Loudness of the voice, 0..1, given the seconds since the last time. */
    var listen: (Float) -> Float = { 0f }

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

    /**
     * What the window holds, in its own pixels, along its middle line.
     * @property main centre of the button, or of the tick of a [strip].
     * @property cross centre of the cross, if there is one.
     * @property docked on the keyboard's top row, which the strip fills; otherwise it floats.
     */
    data class Shape(val width: Int, val height: Int, val main: Int, val cross: Int? = null, val strip: Boolean = false, val docked: Boolean = false)

    private var shape = Shape(idleSizePx, idleSizePx, idleSizePx / 2)
    private var strip: StripGlow? = null
    private var bitmap: Bitmap? = null

    fun shape(value: Shape) {
        if (value == shape) return
        val old = shape
        shape = value
        if (!value.strip) strip = null
        else if (strip == null || value.width != old.width || value.height != old.height || value.docked != old.docked) {
            strip = StripGlow(ceil(value.width / cell.toFloat()).toInt(), ceil(value.height / cell.toFloat()).toInt(), density / cell, value.docked, tones.ramp)
        }
        redraw()
    }

    /** The light of the strip has no detail that needs every pixel: one and a half per dp are enough. */
    private val cell = (density / 1.5f).roundToInt().coerceAtLeast(1)

    /** A picture of its own within the window: its corner, its size in pixels and how much it is enlarged. */
    class Part(val left: Int, val top: Int, val width: Int, val height: Int, val scale: Int)

    /** [LIGHT] is what moves. The buttons are painted once. */
    fun part(id: Int): Part? {
        val s = strip
        return when {
            id == LIGHT && s != null -> Part(0, 0, s.cols, s.rows, cell)
            id == LIGHT -> Part(shape.main - chip.side / 2, (shape.height - chip.side) / 2, chip.side, chip.side, 1)
            id == CROSS -> shape.cross?.let { button(it) }?.let {
                if (veil == 0) it else Part(if (shape.main > it.left) it.left - veil else it.left, it.top, it.width + veil, it.height, 1)
            }
            else -> if (s != null) button(shape.main) else null
        }
    }

    private val buttonSide = 2 * ceil(if (diameterPx > 36 * density) 23 * density else 20 * density).toInt()
    /** Next to the button the cross covers part of the keyboard's own row, which fades out before it instead of being cut. */
    private val veil get() = if (shape.docked && !shape.strip) (28 * density).roundToInt() else 0
    private fun button(x: Int) = Part(x - buttonSide / 2, (shape.height - buttonSide) / 2, buttonSide, buttonSide, 1)

    fun paint(id: Int, canvas: Canvas) = when (id) {
        LIGHT -> if (strip == null) paintChip(canvas) else paintStrip(canvas)
        CROSS -> {
            if (veil > 0) paintVeil(canvas)
            paintButton(canvas, tones.button, R.drawable.ic_close, tones.onButton)
        }
        else -> paintButton(canvas, tones.done, R.drawable.ic_check, tones.onDone)
    }

    /** It must show the current pictures already. The one before is detached. */
    var surface: KeyboardSurface? = null
        set(value) {
            val old = field
            if (old === value) return
            field = value
            if ((old == null) != (value == null)) invalidate() // this view clears itself, or takes over
            old?.detach()
            value?.alpha(if (away) 0f else 1f)
        }

    private val drawNow = Runnable {
        val s = surface
        if (away) Unit else if (s == null) invalidate() else s.draw(LIGHT) { paint(LIGHT, it) }
    }

    /** Several changes at once end up in one picture. */
    private fun redraw() {
        removeCallbacks(drawNow)
        post(drawNow)
    }

    // ---- Out of the way ---------------------------------------------------------------------------------------

    /**
     * Out of sight while the person types, because the keyboard shows the key being pressed, and the other characters of
     * a key that is held, at the same place and in its own window, where nothing of ours can go under. It still takes taps.
     */
    var away = false
        set(value) {
            if (field == value) return
            field = value
            removeCallbacks(comeBack)
            if (!value) redraw() // what changed meanwhile
            if (surface == null) invalidate()
            else if (value || !ValueAnimator.areAnimatorsEnabled()) surface?.alpha(if (value) 0f else 1f)
            else {
                backing = 0f
                comeBack.run()
            }
        }
    private var backing = 1f
    private val comeBack = object : Runnable {
        override fun run() {
            backing += 0.25f
            surface?.alpha(backing.coerceAtMost(1f))
            if (backing < 1f) postDelayed(this, QUICK_MS)
        }
    }

    // ---- Movement ---------------------------------------------------------------------------------------------

    private var still = false
    private var since = 0L
    private var last = 0L
    /** Seconds since it left the idle state. */
    private var time = 0f
    private var shown = 0f
    /** Seconds since the voice died away. */
    private var silence = 0f
    /** How far the light has crossed the idle button; 1 is at rest. */
    private var phase = 1f
    /** How far the light and the dots of the button have gone round. */
    private var turn = 0f
    /** Where the dots are across the strip, and for how long there have been none. */
    private var front = 0f
    private var rested = 0f

    private val frame = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val seconds = ((now - last) / 1000f).coerceIn(0f, 0.25f)
            last = now
            val wait = when (state) {
                State.IDLE -> {
                    phase = ((now - since) / SWEEP_MS).coerceAtMost(1f)
                    if (phase < 1f) SWEEP_STEP_MS else 0
                }
                State.RECORDING -> hear(seconds) ?: return postLater(SILENCE_MS)
                State.BUSY -> if (still) 0 else {
                    time += seconds
                    front = -StripGlow.LEAD + RUN * ((now - since) / 1000f % WORK_S) / WORK_S
                    strip?.pass(seconds, 0.35f)
                    VOICE_MS
                }
            }
            fadeButtons(now)
            drawNow.run()
            if (wait > 0) postLater(wait)
        }

        private fun postLater(ms: Long) {
            postDelayed(this, ms)
        }
    }

    /** Null if nothing has to be drawn. */
    private fun hear(seconds: Float): Long? {
        val level = listen(seconds)
        if (still) {
            if (abs(level - shown) < 0.08f) return null
            shown = level
            strip?.pass(1f, level)
            return SILENCE_MS
        }
        // Up almost at once and down more slowly, so the light breathes instead of flickering.
        shown += (level - shown) * (1 - exp(-seconds / if (level > shown) 0.04f else 0.14f))
        if (shown < 0.01f) shown = 0f
        // Until the last word has faded, and in the strip has reached the sides.
        silence = if (shown > 0f) 0f else silence + seconds
        if (silence > SETTLE_S && time > OPEN_S) return null
        time += seconds
        turn += seconds * (0.4f + 1.9f * shown)
        val s = strip ?: return VOICE_MS
        s.pass(seconds, shown)
        // The dots cross the strip now and then, while there is a voice.
        if (front < 1 + StripGlow.BEHIND) {
            front += RUN * seconds / SWEEP_S
            rested = 0f
        } else {
            rested += seconds
            if (rested > SWEEP_REST_S && shown > 0.2f) front = -StripGlow.LEAD
        }
        return if (time < OPEN_S) QUICK_MS else VOICE_MS
    }

    private fun move(on: Boolean) {
        removeCallbacks(frame)
        still = !ValueAnimator.areAnimatorsEnabled()
        last = SystemClock.uptimeMillis()
        if (on) post(frame)
        if (!on || still) redraw()
    }

    /** The light crosses the button once, when it shows up with the keyboard. */
    fun sweep() {
        if (state != State.IDLE || needsSetup || !ValueAnimator.areAnimatorsEnabled()) return
        since = SystemClock.uptimeMillis()
        phase = 0f
        move(true)
    }

    /** How much of the cross and the tick can be seen, 0..1. */
    var buttons = 1f
        private set

    private fun fadeButtons(now: Long) {
        val passed = (now - since) / 1000f
        buttons = when {
            still -> if (state == State.BUSY) 0f else 1f
            state == State.BUSY -> 1 - passed / FADE_S
            strip != null -> time / OPEN_S * 2
            else -> passed / FADE_S
        }.coerceIn(0f, 1f)
        surface?.run {
            alpha(CROSS, buttons)
            alpha(TICK, buttons)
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

    /** Next to the edge of the screen, a drag that starts on the button would count as the back gesture. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    /** Next to the button, the cross has its own half. At the ends of a strip, both are at least 56 dp wide. */
    fun isOnCross(x: Float): Boolean {
        val cross = shape.cross ?: return false
        return if (shape.strip) abs(x - cross) < reach(cross) else abs(x - cross) < abs(x - shape.main)
    }

    /** In the middle of a strip a tap does nothing. */
    fun isOnTick(x: Float): Boolean = if (shape.strip) abs(x - shape.main) < reach(shape.main) else !isOnCross(x)

    private fun reach(x: Int) = maxOf(shape.height.toFloat(), 56 * density) - minOf(x, shape.width - x)

    // ---- Drawing ----------------------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enlarge = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(canvas: Canvas) {
        if (surface != null || away) return
        for (id in 0 until PARTS) {
            val p = part(id) ?: continue
            val alpha = if (id == LIGHT) 1f else buttons
            if (alpha == 0f) continue
            val saved = if (alpha == 1f) canvas.save() else canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (alpha * 255).toInt())
            canvas.translate(p.left.toFloat(), p.top.toFloat())
            canvas.scale(p.scale.toFloat(), p.scale.toFloat())
            paint(id, canvas)
            canvas.restoreToCount(saved)
        }
    }

    private fun paintChip(canvas: Canvas) {
        val c = chip.side / 2f
        val size = diameterPx * 0.6f
        when {
            state == State.RECORDING -> {
                chip.listen(shown, turn)
                light(canvas, chip.pixels, chip.side, chip.side)
                icon(canvas, R.drawable.ic_stop, tones.onButton, c, size)
            }
            state == State.BUSY -> {
                chip.work(if (still) 0.5f else (front + StripGlow.LEAD) / RUN)
                light(canvas, chip.pixels, chip.side, chip.side)
            }
            feedback == Feedback.WARN || feedback == Feedback.ERROR -> {
                fill.color = if (feedback == Feedback.WARN) tones.amber else tones.warn
                canvas.drawCircle(c, c, radius, fill)
                icon(canvas, R.drawable.ic_alert, tones.panel, c, size)
            }
            needsSetup && feedback == Feedback.NONE -> {
                fill.color = tones.button
                canvas.drawCircle(c, c, radius, fill)
                icon(canvas, R.drawable.ic_mic, tones.onButton, c, size)
                val dot = radius * 0.68f
                fill.color = tones.panel
                canvas.drawCircle(c + dot, c - dot, 6.5f * density, fill)
                fill.color = tones.amber
                canvas.drawCircle(c + dot, c - dot, 4.5f * density, fill)
            }
            else -> {
                chip.rest(phase)
                light(canvas, chip.pixels, chip.side, chip.side)
                icon(canvas, if (feedback == Feedback.DONE) R.drawable.ic_check else R.drawable.ic_mic, tones.onButton, c, size)
            }
        }
    }

    private fun paintStrip(canvas: Canvas) {
        val s = strip ?: return
        val busy = state == State.BUSY
        val open = if (still) 1f else (time / OPEN_S).coerceAtMost(1f).let { 1 - (1 - it) * (1 - it) }
        s.paint(time, open, if (busy) 0.35f else shown, if (!still) front else if (busy) 0.5f else 2f)
        light(canvas, s.pixels, s.cols, s.rows)
    }

    private fun light(canvas: Canvas, pixels: IntArray, width: Int, height: Int) {
        val b = bitmap?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        b.setPixels(pixels, 0, width, 0, 0, width, height)
        canvas.drawBitmap(b, 0f, 0f, enlarge)
    }

    /** Leaves the canvas at the corner of the cross. */
    private fun paintVeil(canvas: Canvas) {
        val left = shape.main > (shape.cross ?: 0)
        val w = veil.toFloat()
        val from = if (left) 0f else buttonSide + w
        val to = if (left) w else buttonSide.toFloat()
        val clear = tones.panel and 0xFFFFFF
        fill.shader = LinearGradient(from, 0f, to, 0f, clear, tones.panel, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, buttonSide + w, buttonSide.toFloat(), fill)
        fill.shader = null
        if (left) canvas.translate(w, 0f)
    }

    private fun paintButton(canvas: Canvas, color: Int, id: Int, ink: Int) {
        val c = buttonSide / 2f
        val r = c - 3 * density
        fill.color = color
        canvas.drawCircle(c, c, r, fill)
        icon(canvas, id, ink, c, r * 1.42f)
    }

    private fun icon(canvas: Canvas, id: Int, color: Int, centre: Float, size: Float) {
        val d = look.icons[id] ?: context.getDrawable(id)!!.mutate().also { look.icons.put(id, it) }
        d.setTint(color)
        val from = (centre - size / 2).roundToInt()
        val to = (centre + size / 2).roundToInt()
        d.setBounds(from, from, to, to)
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
        removeCallbacks(frame)
        removeCallbacks(drawNow)
        removeCallbacks(clearFeedback)
        removeCallbacks(comeBack)
        surface = null
        super.onDetachedFromWindow()
    }

    companion object {
        const val LIGHT = 0
        const val CROSS = 1
        const val TICK = 2
        const val PARTS = 3

        private const val QUICK_MS = 33L
        private const val VOICE_MS = 55L
        private const val SILENCE_MS = 100L
        private const val SWEEP_STEP_MS = 55L
        private const val FEEDBACK_MS = 1100L
        private const val SWEEP_MS = 520f
        private const val OPEN_S = 0.56f
        private const val FADE_S = 0.15f
        private const val SETTLE_S = 0.9f
        private const val SWEEP_S = 3.4f
        private const val SWEEP_REST_S = 1.8f
        private const val WORK_S = 1.2f
        /** What the dots travel, from out of sight at the left to out of sight at the right. */
        private const val RUN = 1 + StripGlow.LEAD + StripGlow.BEHIND
    }
}
