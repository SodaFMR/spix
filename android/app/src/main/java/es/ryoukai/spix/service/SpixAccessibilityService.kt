package es.ryoukai.spix.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.InputMethod
import android.annotation.TargetApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import es.ryoukai.spix.audio.Recorder
import es.ryoukai.spix.core.BubbleLayout
import es.ryoukai.spix.core.Box
import es.ryoukai.spix.core.ImeWindows
import es.ryoukai.spix.core.InputTypes
import es.ryoukai.spix.core.Message
import es.ryoukai.spix.core.VoiceLevel
import es.ryoukai.spix.data.PendingTake
import es.ryoukai.spix.data.SecretStore
import es.ryoukai.spix.data.Settings
import es.ryoukai.spix.dictation.DictationPipeline
import es.ryoukai.spix.dictation.Work
import es.ryoukai.spix.groq.GroqClient
import es.ryoukai.spix.R
import es.ryoukai.spix.ui.MainActivity
import es.ryoukai.spix.ui.PermissionActivity
import es.ryoukai.spix.ui.inPalette
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shows the dictation bubble only while a keyboard is on screen over an editable, non-password field.
 *
 * Battery rules: we subscribe to window + focus events only, drop the ones that can't change
 * the answer, coalesce the rest into one window scan, never poll while idle, and remove the overlay window
 * entirely when hidden. Recording, network and animation exist only between a tap and the inserted text.
 */
class SpixAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var wm: WindowManager
    private lateinit var recorder: Recorder
    @Volatile private var destroyed = false

    private var bubble: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null

    /** Last seen keyboard bounds; kept while busy so the bubble stays put if the keyboard closes. */
    private var ime: Rect? = null
    private var imeVisible = false
    /** The keyboard's window, while it is visible. From Android 14 the bubble is drawn on it. */
    private var imeWindow: AccessibilityWindowInfo? = null
    private var imeInside: Inside? = null
    private var keyboardSurface: KeyboardSurface? = null
    private var look: BubbleView.Look? = null
    /** For the colours chosen in Settings. */
    private var painted: Context? = null
    /** The keyboard was on the move the last time it was looked at. */
    private var imeSliding = false
    /** Landscape extract-mode keyboard: no edge to sit on, and dragging must not overwrite the saved lift. */
    private var imeFullscreen = false
    private var dismissedUntilKeyboardCloses = false
    /** Window of the field where the bubble was dismissed: focusing a field in another app/window brings it back. */
    private var dismissedWindowId = NO_WINDOW
    /**
     * [COVERED] while the notification shade or the lock screen hides everything else; once it goes, the time by
     * which the keyboard should be listed again. 0 the rest of the time.
     */
    private var keyboardDueBy = 0L
    /**
     * What the keyboard's own connection says about the focused field, for the screens where the node tree doesn't
     * name one (web pages, some Compose and Flutter apps). Null until asked; forgotten when the focus moves.
     */
    private var editorIsText: Boolean? = null
    private var editorWindowId = NO_WINDOW
    private var askingEditor = false
    /** Questions since the focus last moved. Capped, so a screen that never answers can't turn this into a poll. */
    private var editorAsks = 0
    /** Screen minus system bars/cutout; only changes with the configuration, so it's cached (saves a WM call per scan). */
    private var usableCache: Rect? = null
    /** Set together with [usableCache]; unknown before Android 11. */
    private var screenBottom = Int.MAX_VALUE
    private var dragging = false
    private var state = BubbleView.State.IDLE

    private val evaluateRunnable = Runnable { evaluate() }
    /** Posted when a take starts, to run once it is long enough to be sent: a slip of the finger costs no network. */
    private val warmUpRunnable = Runnable { GroqClient.warmUp() }
    private val editorRunnable = Runnable { readEditor() }
    /**
     * The keyboard shows the key being pressed at the bubble's place, so the bubble steps aside until the typing stops
     * and nothing is shown there any more.
     */
    private val typingOver = object : Runnable {
        var looks = 0
        override fun run() {
            if (looks-- > 0 && isKeyShown()) main.postDelayed(this, KEY_SHOWN_MS) else bubble?.away = false
        }
    }

    // Strong reference: SharedPreferences only keeps listeners weakly.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "bubble_enabled" -> applyEventSubscription()
            "bubble_free" -> scheduleEvaluate()
            "palette" -> {
                forgetColors()
                if (state == BubbleView.State.IDLE) { removeBubble(); scheduleEvaluate() }
            }
            "bubble_size_dp" -> if (state == BubbleView.State.IDLE) { removeBubble(); scheduleEvaluate() }
        }
    }

    override fun onServiceConnected() {
        instance = this
        settings = Settings(this)
        settings.a11yStep = Settings.A11Y_DONE
        wm = getSystemService(WindowManager::class.java)
        recorder = Recorder(this)
        if (Build.VERSION.SDK_INT >= 33) setCacheEnabled(false) // see TextInserter: the node cache subscribes us to everything
        if (!Work.busy) PendingTake(this).rescueLeftovers()
        settings.prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        applyEventSubscription()
    }

    /**
     * Bubble disabled → no events and no interactive-window tracking at all. (Other apps still see accessibility
     * as "on" while the service is enabled; [turnOffCompletely] removes even that.)
     */
    private fun applyEventSubscription() {
        val info = serviceInfo ?: return
        val enabled = settings.bubbleEnabled
        info.eventTypes = if (enabled) AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_VIEW_FOCUSED else 0
        info.flags = if (enabled) {
            info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        } else {
            info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS.inv()
        }
        serviceInfo = info
        if (enabled) scheduleEvaluate() else if (state == BubbleView.State.IDLE) removeBubble()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            forgetEditor()
            // Focus moves only matter while a keyboard is up (password ↔ text field); without one, skip the scan.
            if (!imeVisible && bubble == null) return
        }
        if (dragging) return // our own updateViewLayout while following the finger
        // Don't filter by event.windowChanges: the system delivers only the last event of each 120 ms burst, so a
        // keyboard appearing can arrive labelled as an unrelated change.
        // Bursts are already coalesced by the system (notificationTimeout), so this adds no delay of its own.
        scheduleEvaluate()
    }

    private fun scheduleEvaluate() {
        main.removeCallbacks(evaluateRunnable)
        main.post(evaluateRunnable)
    }

    private fun evaluate() {
        if (dragging || destroyed) return
        val busy = state != BubbleView.State.IDLE
        val found = findIme()
        if (found !is ImeWindows.Ime.Visible) {
            imeVisible = false
            imeWindow = null
            imeInside = null
            // Covered (notification shade, lock screen): the keyboard is still there, so keep "dismissed" as is.
            if (found === ImeWindows.Ime.Covered) {
                keyboardDueBy = COVERED
            } else {
                // When the shade goes, the keyboard is listed a moment after the app: until then it only looks closed.
                val now = SystemClock.uptimeMillis()
                if (keyboardDueBy == COVERED) keyboardDueBy = now + KEYBOARD_BACK_MS
                if (now < keyboardDueBy) {
                    main.removeCallbacks(evaluateRunnable)
                    main.postDelayed(evaluateRunnable, keyboardDueBy - now)
                } else {
                    keyboardDueBy = 0
                    dismissedUntilKeyboardCloses = false
                    forgetEditor()
                }
            }
            // A dictation goes on without the keyboard, in a strip of its own.
            if (busy) bubble?.let { position(it) } else removeBubble()
            return
        }
        keyboardDueBy = 0
        imeVisible = true
        val usable = usableBox()
        // While the keyboard slides in or out, its window hangs below the screen: use the place where it rests, so the
        // bubble shows up there at once instead of following the animation.
        val b = BubbleLayout.atRest(found.bounds, screenBottom)
        ime = Rect(b.left, b.top, b.right, b.bottom)
        val sliding = b != found.bounds
        // It may have closed and opened again between two looks, and then what the bubble hung from is gone.
        if (imeSliding && !sliding) keyboardSurface?.run { windowId?.let { attach(it) } }
        imeSliding = sliding
        imeFullscreen = BubbleLayout.isFullscreenIme(b, usable)
        val focus = if (settings.bubbleEnabled) focusedField() else null
        if (focus != null && focus.isText == null && !busy) {
            // Not known yet: a bubble that is already there stays until the answer comes.
            if (askingEditor) return
            if (editorAsks < EDITOR_ASKS) return askEditor()
        }
        val isText = focus?.isText == true
        if (isText && focus?.windowId != dismissedWindowId) {
            dismissedUntilKeyboardCloses = false // the keyboard moved to another app/window
        }
        if ((isText && !dismissedUntilKeyboardCloses) || busy) showBubble() else removeBubble()
    }

    /** One pass over the interactive windows (topmost first); recycles them on Android 8–12. */
    @Suppress("DEPRECATION")
    private fun findIme(): ImeWindows.Ime {
        val list = try { windows } catch (e: Exception) { return ImeWindows.Ime.None }
        val snapshot = ArrayList<ImeWindows.Window>(list.size)
        val r = Rect()
        var sawIme = false
        for (w in list) {
            // Nothing below the keyboard matters; stop copying once it's found (still recycle everything).
            if (!sawIme) {
                w.getBoundsInScreen(r)
                snapshot.add(ImeWindows.Window(w.type, Box(r.left, r.top, r.right, r.bottom), w.isFocused, w.isActive))
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && r.height() > 0) {
                    sawIme = true
                    imeWindow = w
                }
            }
            if (Build.VERSION.SDK_INT < 33 && w !== imeWindow) w.recycle()
        }
        return ImeWindows.find(snapshot)
    }

    /** [isText]: it takes dictation (editable, not a password); null when nothing has said so yet. */
    private class Field(val windowId: Int, val isText: Boolean?)

    private fun focusedField(): Field {
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val id = node?.windowId ?: NO_WINDOW
        if (node != null && node.isEditable) {
            val text = !TextInserter.isPassword(node)
            node.recycleCompat()
            return Field(id, text)
        }
        node?.recycleCompat()
        if (id != editorWindowId) {
            forgetEditor()
            editorWindowId = id
        }
        return Field(id, editorIsText)
    }

    /**
     * Connects as an input method for a moment to learn what the keyboard is writing to. The keyboard always knows,
     * whatever the app tells accessibility. Before Android 13 this is just a second look a moment later.
     */
    private fun askEditor() {
        editorAsks++
        askingEditor = true
        setTyping(true)
        main.postDelayed(editorRunnable, EDITOR_WAIT_MS)
    }

    /** The answer arrived ([onCreateInputMethod]) or the wait is over. */
    private fun readEditor() {
        if (!askingEditor) return
        if (Build.VERSION.SDK_INT >= 33) {
            inputMethod?.takeIf { it.currentInputStarted }?.currentInputEditorInfo?.let {
                editorIsText = it.inputType != InputType.TYPE_NULL && !InputTypes.isPassword(it.inputType)
            }
        }
        stopAsking()
        evaluate()
    }

    private fun stopAsking() {
        if (!askingEditor) return
        askingEditor = false
        main.removeCallbacks(editorRunnable)
        if (state == BubbleView.State.IDLE) setTyping(false)
    }

    private fun forgetEditor() {
        stopAsking()
        editorIsText = null
        editorAsks = 0
    }

    @TargetApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            if (askingEditor) main.post(editorRunnable)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation / display size: bounds and insets changed. The keyboard's own bounds event usually follows,
        // but re-check once in case the IME window didn't move (e.g. it was hidden during the rotation).
        usableCache = null
        imeInside = null
        forgetColors() // or the density
        if (!::settings.isInitialized) return
        // A keyboard rect from the old orientation can lie off the new screen; fall back to the default area.
        ime?.let { k -> val u = usableBox(); if (k.bottom > u.bottom || k.right > u.right) ime = null }
        // An idle bubble is rebuilt with the new colours (dark mode, wallpaper).
        if (state == BubbleView.State.IDLE) removeBubble()
        // evaluate() leaves a busy bubble where it is when the keyboard is gone, so clamp it now: a recording
        // bubble pushed off-screen by rotation could otherwise be neither stopped nor cancelled.
        bubble?.let { position(it) }
        removeNotice() // it was placed for the old orientation
        scheduleEvaluate()
    }

    private fun forgetColors() {
        look = null
        painted = null
    }

    private fun painted(): Context = painted ?: inPalette().also { painted = it }

    // ---- Overlay -------------------------------------------------------------------------------------------

    private fun showBubble() {
        // On the keyboard's microphone, just enough to cover it.
        val d = ((if (settings.bubbleFree) settings.bubbleSizeDp else MIC_SIZE_DP) * resources.displayMetrics.density).roundToInt()
        val onKeyboard = !settings.bubbleFree
        bubble?.let {
            // Size changed in settings while a dictation was running: rebuild now that it's idle.
            if (it.diameterPx == d || state != BubbleView.State.IDLE) {
                // The key or mic may have been granted since the bubble appeared (e.g. via its own setup tap).
                if (state == BubbleView.State.IDLE && it.needsSetup) it.needsSetup = needsSetup()
                position(it)
                return
            }
            removeBubble()
        }
        val view = BubbleView(this, look?.takeIf { it.diameterPx == d } ?: BubbleView.Look(painted(), d).also { look = it })
        view.state = state
        view.needsSetup = needsSetup()
        setupAccessibility(view)
        val lp = WindowManager.LayoutParams(
            view.idleSizePx, view.idleSizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Tells that a touch began somewhere else, and nothing about where. See [typingOver].
            if (onKeyboard) flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            // The window grows into the strip and back. With the system's animation, it would slide each time.
            if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
        }
        val box = place(view, lp)
        try {
            wm.addView(view, lp)
            bubble = view
            params = lp
        } catch (e: Exception) {
            return // Window token revoked (service being disabled): nothing to show.
        }
        hang(view, box)
        view.sweep()
    }

    /** Groq key or mic permission missing. Evaluated when the bubble is created and, while true, on re-checks. */
    private fun needsSetup(): Boolean = !SecretStore(this).hasApiKey() ||
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

    private fun position(view: BubbleView) {
        val lp = params ?: return
        val before = intArrayOf(lp.x, lp.y, lp.width, lp.height, lp.flags)
        val box = place(view, lp)
        if (!before.contentEquals(intArrayOf(lp.x, lp.y, lp.width, lp.height, lp.flags))) {
            runCatching { wm.updateViewLayout(view, lp) }
        }
        hang(view, box)
    }

    /**
     * The idle button goes on the keyboard's microphone or where the person dropped it ([Settings.bubbleFree]),
     * measured from the keyboard's top edge so it follows keyboards of any height. While recording, it gets a cross at
     * its side. If a strip is preferred ([Settings.bubbleStrip]), it fills the keyboard's top row until the text is
     * ready; for a free bubble, or with no keyboard to fill, it floats around the button's place.
     */
    private fun place(view: BubbleView, lp: WindowManager.LayoutParams): Box {
        val density = resources.displayMetrics.density
        val usable = usableBox()
        val kb = keyboardRect(usable).let { Box(it.left, it.top, it.right, it.bottom) }
        val reach = reach(view)
        val radius = view.diameterPx / 2
        val fullscreen = BubbleLayout.isFullscreenIme(kb, usable)
        // Most keyboards say where their microphone is, also when they take up the whole screen in landscape.
        val inside = if (settings.bubbleFree) null else lookInside()
        val mic = inside?.mic
        val (cx, cy) = when {
            mic != null -> (mic.left + mic.right) / 2 to (mic.top + mic.bottom) / 2
            fullscreen -> BubbleLayout.overExtract(
                usable, reach, (4 * density).roundToInt(),
                resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL,
            )
            settings.bubbleFree ->
                BubbleLayout.free(kb, usable, reach, radius, settings.bubbleX, (settings.bubbleLiftDp * density).roundToInt())
            else -> BubbleLayout.onMicrophone(kb, usable, radius, density)
        }
        val side = view.idleSizePx
        val towardsLeft = BubbleLayout.tickOnRight(usable, cx)
        val box: Box
        if (state != BubbleView.State.IDLE && settings.bubbleStrip) {
            val docked = imeVisible && !settings.bubbleFree && (inside?.row != null || !fullscreen)
            box = if (docked) {
                inside?.row ?: BubbleLayout.dockedStrip(kb, density)
            } else {
                val height = maxOf(view.diameterPx + (12 * density).roundToInt(), (48 * density).roundToInt())
                BubbleLayout.floatingStrip(usable, cx, cy, height * 9 / 2, height, (8 * density).roundToInt())
            }
            val end = if (docked) (STRIP_INSET_DP * density).roundToInt() else box.height / 2
            val tick = if (docked || towardsLeft) box.width - end else end
            view.shape(BubbleView.Shape(box.width, box.height, tick, box.width - tick, strip = true, docked))
        } else if (state == BubbleView.State.RECORDING) {
            val apart = view.diameterPx + (8 * density).roundToInt()
            box = BubbleLayout.withCross(usable, cx, cy, side, apart)
            // Only Gboard's row has the colour that the cross fades into.
            val docked = inside?.gboard == true
            view.shape(BubbleView.Shape(box.width, box.height, cx - box.left, cx - box.left + if (towardsLeft) -apart else apart, docked = docked))
        } else {
            box = Box(cx - side / 2, cy - side / 2, cx - side / 2 + side, cy - side / 2 + side)
            view.shape(BubbleView.Shape(side, side, side / 2))
        }
        lp.width = box.width
        lp.height = box.height
        lp.x = box.left
        lp.y = box.top
        // Dictating hands-free for a while must not let the screen time out mid-take.
        lp.flags = if (state == BubbleView.State.RECORDING) {
            lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        return box
    }

    /**
     * Draws the bubble on the keyboard's window, so that it slides in and out with it. Our own window, which stays at
     * the place where the keyboard rests, then only takes the touches. Where that can't be, our window draws it too.
     */
    private fun hang(view: BubbleView, box: Box) {
        val inside = lookInside()
        // The button's transparent margin may stick out of the keyboard's window by a few pixels.
        val margin = (6 * resources.displayMetrics.density).roundToInt()
        if (Build.VERSION.SDK_INT < 34 || inside == null || box !in inside.frame.grow(margin)) {
            view.surface = null
            return
        }
        val surface = keyboardSurface ?: KeyboardSurface(this).also { keyboardSurface = it }
        if (surface.windowId != inside.windowId) surface.attach(inside.windowId)
        val drawn = (0 until BubbleView.PARTS).all { id ->
            val p = view.part(id)
            if (p == null) surface.hide(id)
            p == null || surface.show(id, box.left + p.left - inside.frame.left, box.top + p.top - inside.frame.top, p.width, p.height, p.scale, if (id == BubbleView.LIGHT) 1f else view.buttons) { view.paint(id, it) }
        }
        if (drawn) {
            view.surface = surface
        } else {
            view.surface = null
            surface.detach()
        }
    }

    /**
     * The keyboard's window from the inside, in screen coordinates and as it is at rest.
     * @property frame the whole window, which is larger than the keyboard.
     * @property mic the microphone key.
     * @property row Gboard's top row. Its height changes with the keyboard's, which has a setting of its own.
     */
    private class Inside(val windowId: Int, val keyboard: Rect, val gboard: Boolean, val frame: Box, val mic: Box?, val row: Box?)

    /** Null with no keyboard. Asked once each time the keyboard appears or changes size. */
    private fun lookInside(): Inside? {
        if (!imeVisible) return null
        // Until Android 14 a key only tells its place on the screen, where everything moves while the keyboard slides in.
        if (Build.VERSION.SDK_INT < 34 && imeSliding) return null
        val window = imeWindow ?: return null
        val keyboard = ime ?: return null
        imeInside?.let { if (it.windowId == window.id && it.keyboard == keyboard) return it }
        return ask({ readInside(window, keyboard) }) { late ->
            if (late != null && imeWindow?.id == late.windowId) {
                imeInside = late
                evaluate()
            }
        }?.also { imeInside = it }
    }

    private val questions = ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue())
    private var asked: Question<*>? = null

    private inner class Question<T>(ask: () -> T?, private val late: (T?) -> Unit) : FutureTask<T?>(ask) {
        @Volatile var tooLate = false
        override fun done() {
            if (tooLate) main.post { if (!destroyed) late(runCatching { get() }.getOrNull()) }
        }
    }

    /**
     * What the keyboard's window has in it is for the keyboard to answer. It takes about a millisecond, but one that is
     * starting, closing or stuck may take seconds, and nothing here can wait for that. Then it is null, and [late] gets
     * the answer if it ever comes.
     */
    private fun <T> ask(question: () -> T?, late: (T?) -> Unit = {}): T? {
        if (asked?.isDone == false) return null
        val q = Question(question, late).also { asked = it }
        questions.execute(q)
        return try {
            q.get(ANSWER_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            q.tooLate = true
            if (q.isDone) runCatching { q.get() }.getOrNull() else null
        } catch (e: ExecutionException) {
            null
        }
    }

    private fun readInside(window: AccessibilityWindowInfo, keyboard: Rect): Inside? {
        val root = window.root ?: return null
        val r = Rect()
        root.getBoundsInScreen(r)
        val frame = BubbleLayout.atRest(Box(r.left, r.top, r.right, r.bottom), screenBottom)
        fun box(node: AccessibilityNodeInfo): Box? {
            if (Build.VERSION.SDK_INT >= 34) {
                node.getBoundsInWindow(r)
                r.offset(frame.left, frame.top)
            } else {
                node.getBoundsInScreen(r)
            }
            return if (r.isEmpty) null else Box(r.left, r.top, r.right, r.bottom)
        }
        fun find(id: String) = root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let(::box)
        val gboard = TextUtils.equals(root.packageName, GBOARD)
        val area = Box(keyboard.left, keyboard.top, keyboard.right, keyboard.bottom)
        val mic = (if (gboard) find("$GBOARD:id/$GBOARD_MIC") else null) ?: BubbleLayout.voiceWords(Locale.getDefault().language)
            .firstNotNullOfOrNull { word ->
                // Not a suggestion with that word, which is text and wider than a key.
                root.findAccessibilityNodeInfosByText(word).filter { it.text.isNullOrEmpty() }.mapNotNull(::box)
                    .firstOrNull { BubbleLayout.isKey(it, area, resources.displayMetrics.density) }
            }
        return Inside(window.id, keyboard, gboard, frame, mic, if (gboard) find("$GBOARD:id/$GBOARD_ROW") else null)
    }

    /**
     * The other characters of a key that is held, at the bubble's place. They hang from the root of the keyboard's
     * window, next to the keyboard itself. In others than Gboard the buttons of the top row may hang there too, so only
     * what sticks out of the keyboard counts.
     */
    private fun isKeyShown(): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false // the nodes it gets may be those from before the key was pressed
        val lp = params ?: return false
        val keyboard = ime ?: return false
        val gboard = imeInside?.gboard == true
        val window = imeWindow ?: return false
        val x = lp.x
        val y = lp.y
        val right = x + lp.width
        val bottom = y + lp.height
        val r = Rect()
        return ask({
            val root = window.root
            root != null && (0 until root.childCount.coerceAtMost(8)).any { i ->
                val child = root.getChild(i) ?: return@any false
                child.getBoundsInScreen(r)
                r.width() < keyboard.width() && (gboard || r.top < keyboard.top) && r.intersects(x, y, right, bottom)
            }
        }) == true
    }

    /** Room kept around the centre of the button, a little more than its radius. */
    private fun reach(view: BubbleView) = (view.diameterPx * 0.8f).roundToInt()

    /** Last keyboard bounds, or a typical keyboard area if none has been seen yet. */
    private fun keyboardRect(usable: Box = usableBox()): Rect = ime
        ?: Rect(usable.left, usable.bottom - (280 * resources.displayMetrics.density).roundToInt(), usable.right, usable.bottom)

    private fun usableBox(): Box {
        val r = usableCache ?: usableBounds().also { usableCache = it }
        return Box(r.left, r.top, r.right, r.bottom)
    }

    /** Screen minus status bar / cutout. maximumWindowMetrics avoids StrictMode noise from a non-visual context. */
    private fun usableBounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = wm.maximumWindowMetrics
            val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val b = m.bounds
            screenBottom = b.bottom
            return Rect(b.left + i.left, b.top + i.top, b.right - i.right, b.bottom - i.bottom)
        }
        val dm = resources.displayMetrics
        return Rect(0, (24 * dm.density).roundToInt(), dm.widthPixels, dm.heightPixels)
    }

    private fun removeBubble() {
        val view = bubble ?: return
        bubble = null
        params = null
        dragging = false
        main.removeCallbacks(longPress)
        main.removeCallbacks(typingOver)
        view.surface = null
        runCatching { wm.removeViewImmediate(view) }
    }

    private var longPressed = false
    private val longPress = Runnable {
        // Only an idle bubble can be hidden. While recording, a slow tap must still stop the take.
        if (state == BubbleView.State.IDLE && bubble != null) {
            longPressed = true
            onBubbleLongPress()
        }
    }

    private val touchHandler = object : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var wasAway = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val view = v as BubbleView
            val lp = params ?: return false
            val slop = ViewConfiguration.get(v.context).scaledTouchSlop
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> if (imeVisible) {
                    view.away = true
                    main.removeCallbacks(typingOver)
                    typingOver.looks = KEY_SHOWN_LOOKS
                    main.postDelayed(typingOver, if (imeInside?.gboard == true) TYPING_MS else TYPING_BLIND_MS)
                }
                MotionEvent.ACTION_DOWN -> {
                    wasAway = view.away
                    main.removeCallbacks(typingOver)
                    view.away = false
                    downRawX = e.rawX; downRawY = e.rawY
                    startX = lp.x; startY = lp.y
                    longPressed = false
                    dragging = false
                    main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!dragging && canDrag && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        main.removeCallbacks(longPress)
                    }
                    if (!dragging && !isInside(v, e)) main.removeCallbacks(longPress)
                    if (dragging) {
                        lp.x = startX + dx.roundToInt()
                        lp.y = startY + dy.roundToInt()
                        runCatching { wm.updateViewLayout(view, lp) }
                        hang(view, Box(lp.x, lp.y, lp.x + lp.width, lp.y + lp.height))
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (dragging) {
                        endDrag(view, lp)
                    } else if (!longPressed && isInside(v, e)) {
                        when {
                            state != BubbleView.State.RECORDING || view.isOnTick(e.x) -> view.performClick() // → onBubbleTap(), same path as TalkBack's double tap
                            // Nobody can mean to discard with a cross that couldn't be seen: that tap only brings it back.
                            view.isOnCross(e.x) -> if (!wasAway) cancelRecording()
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    if (dragging) endDrag(view, lp)
                }
            }
            return true
        }

        private val canDrag get() = settings.bubbleFree && state == BubbleView.State.IDLE

        /** Where it doesn't follow the finger, sliding off it calls the tap off, as with any button. */
        private fun isInside(v: View, e: MotionEvent) = dragging || canDrag ||
            (e.x >= 0 && e.y >= 0 && e.x < v.width && e.y < v.height)

        private fun endDrag(view: BubbleView, lp: WindowManager.LayoutParams) {
            dragging = false
            // A fullscreen (extract) keyboard has no edge to measure against: snap back without saving.
            if (!imeFullscreen) {
                settings.bubbleX = BubbleLayout.xAfterDrag(usableBox(), lp.x + lp.width / 2)
                settings.bubbleLiftDp = BubbleLayout.liftAfterDrag(
                    keyboardRect().top, reach(view), lp.y + lp.height / 2, resources.displayMetrics.density,
                )
            }
            position(view)
            scheduleEvaluate() // the keyboard may have closed while dragging
        }
    }

    /** Click, long click and "cancel" as accessibility actions, so the bubble works with TalkBack/Switch Access. */
    private fun setupAccessibility(view: BubbleView) {
        view.setOnTouchListener(touchHandler)
        view.setOnClickListener { onBubbleTap() }
        view.setOnLongClickListener {
            onBubbleLongPress()
            true
        }
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                val tap = when (state) {
                    BubbleView.State.IDLE -> R.string.action_start
                    BubbleView.State.RECORDING -> R.string.action_finish
                    BubbleView.State.BUSY -> null
                }
                tap?.let { info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, getString(it))) }
                if (state == BubbleView.State.IDLE) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, getString(R.string.action_hide)))
                }
                if (state == BubbleView.State.RECORDING) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_cancel_dictation, getString(R.string.action_cancel_recording)))
                }
            }

            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                if (action == R.id.action_cancel_dictation) {
                    if (state == BubbleView.State.RECORDING) cancelRecording()
                    return true
                }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }

    // ---- Dictation -----------------------------------------------------------------------------------------

    private fun onBubbleTap() {
        when (state) {
            BubbleView.State.IDLE -> startRecording()
            BubbleView.State.RECORDING -> stopAndProcess()
            BubbleView.State.BUSY -> Unit
        }
    }

    private fun onBubbleLongPress() {
        if (state != BubbleView.State.IDLE || bubble == null) return
        haptic(HapticFeedbackConstants.LONG_PRESS)
        dismissedUntilKeyboardCloses = true
        dismissedWindowId = focusedField().windowId
        removeBubble()
        showNotice(getString(R.string.notice_hidden))
    }

    private fun startRecording() {
        if (!SecretStore(this).hasApiKey()) {
            // No notice: the screen that opens says which step is missing, and the notice would land on that row.
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        // Better now than after the user has spoken.
        if (!DictationPipeline.isOnline(this)) {
            finishIdle(getString(R.string.error_offline), BubbleView.Feedback.ERROR)
            return
        }
        try {
            recorder.start(
                maxDurationMs = settings.maxRecordingSec * 1000,
                pauseMusic = settings.pauseMusic,
                headset = settings.headsetMic,
                onMaxDuration = { stopAndProcess() },
                onError = { recorderFailed() },
            )
        } catch (e: Exception) {
            showNotice(getString(R.string.notice_mic_busy))
            return
        }
        haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        val voice = VoiceLevel()
        bubble?.listen = { seconds -> voice.next(recorder.pollAmplitude(), seconds) }
        setState(BubbleView.State.RECORDING)
        registerScreenOff()
        setTyping(true)
        main.postDelayed(warmUpRunnable, MIN_RECORDING_MS)
    }

    /**
     * Connects this service to the focused field as an input method, so the text can be typed at the cursor
     * (Android 13+). Only from the first tap until the text is written: while connected, the system reports every
     * cursor move here.
     */
    private fun setTyping(on: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
        val flags = if (on) info.flags or flag else info.flags and flag.inv()
        if (flags == info.flags) return
        info.flags = flags
        serviceInfo = info
    }

    private fun recorderFailed() {
        if (state != BubbleView.State.RECORDING) return
        cancelRecording()
        showNotice(getString(R.string.notice_interrupted))
    }

    private fun cancelRecording() {
        main.removeCallbacks(warmUpRunnable)
        unregisterScreenOff()
        recorder.cancel()
        haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        setState(BubbleView.State.IDLE)
        endSession()
    }

    /** Nothing left to send or write. */
    private fun endSession() {
        setTyping(false)
        GroqClient.closeIdle()
        scheduleEvaluate()
    }

    /**
     * Locking the phone ends the take without uploading (no network while the CPU may suspend, no field to type
     * into). The audio is kept for one-tap retry in the app. Registered only while recording.
     */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (state != BubbleView.State.RECORDING) return
            main.removeCallbacks(warmUpRunnable)
            unregisterScreenOff()
            val take = recorder.stop()
            if (take != null && take.durationMs >= MIN_RECORDING_MS) {
                PendingTake(this@SpixAccessibilityService).save(take.file, take.durationMs, getString(R.string.reason_screen_off))
            } else {
                take?.file?.delete()
            }
            setState(BubbleView.State.IDLE)
            endSession()
        }
    }
    private var screenOffRegistered = false

    private fun registerScreenOff() {
        if (screenOffRegistered) return
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        screenOffRegistered = true
    }

    private fun unregisterScreenOff() {
        if (!screenOffRegistered) return
        runCatching { unregisterReceiver(screenOffReceiver) }
        screenOffRegistered = false
    }

    private fun stopAndProcess() {
        if (state != BubbleView.State.RECORDING) return
        main.removeCallbacks(warmUpRunnable)
        unregisterScreenOff()
        haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        val take = recorder.stop() ?: return finishIdle(null, BubbleView.Feedback.NONE)
        // Amplitude metering isn't reliable on every device: 0 means "unknown", not silence, so it still uploads.
        if (take.durationMs < MIN_RECORDING_MS || take.peakAmplitude in 1 until SILENCE_PEAK) {
            take.file.delete()
            return if (take.durationMs < MIN_RECORDING_MS) finishIdle(null, BubbleView.Feedback.NONE) else finishIdle(getString(R.string.nothing_heard), BubbleView.Feedback.WARN)
        }
        setState(BubbleView.State.BUSY)
        val pipeline = DictationPipeline(this)
        Work.run {
            val outcome = pipeline.process(take.file, take.durationMs)
            if (destroyed) {
                // Service turned off mid-request: don't lose the text.
                if (outcome is DictationPipeline.Outcome.Text) TextInserter.copy(this, outcome.text)
            } else {
                main.post { deliver(outcome) }
            }
        }
    }

    private fun deliver(outcome: DictationPipeline.Outcome) {
        if (destroyed) return
        when (outcome) {
            is DictationPipeline.Outcome.Text ->
                TextInserter.insert(this, main, outcome.text, settings.preferPaste) { result ->
                    // Android 13+ already shows what was copied.
                    val copied = if (Build.VERSION.SDK_INT < 33) getString(R.string.pending_done) else null
                    finishIdle(if (result == TextInserter.Result.COPIED) copied else outcome.note?.text(this), BubbleView.Feedback.DONE)
                }
            DictationPipeline.Outcome.NothingHeard -> finishIdle(getString(R.string.nothing_heard), BubbleView.Feedback.WARN)
            is DictationPipeline.Outcome.Failure ->
                finishIdle(
                    (if (outcome.retryable) Message(R.string.failed_audio_kept, outcome.message) else outcome.message).text(this),
                    BubbleView.Feedback.ERROR,
                )
        }
    }

    private fun finishIdle(message: String?, result: BubbleView.Feedback) {
        if (destroyed) return
        setState(BubbleView.State.IDLE)
        bubble?.flash(result)
        when (result) {
            BubbleView.Feedback.DONE -> if (Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.CONFIRM)
            BubbleView.Feedback.ERROR -> if (Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.REJECT)
            else -> Unit
        }
        message?.let { showNotice(it) }
        endSession()
    }

    private fun setState(s: BubbleView.State) {
        state = s
        bubble?.let {
            it.state = s
            // Window size and keep-screen-on follow the state; mid-drag, endDrag() re-positions instead.
            if (!dragging) position(it)
        }
    }

    private fun haptic(type: Int) {
        if (settings.haptics) bubble?.performHapticFeedback(type)
    }

    // ---- Notice --------------------------------------------------------------------------------------------

    private var notice: View? = null
    private val removeNoticeRunnable = Runnable { removeNotice() }

    /**
     * A short message over the top of the keyboard, in a window of our own. A toast doesn't work here: Android
     * drops the toasts of an app that can't post notifications unless one of its screens is in front, and while
     * dictating another app always is. Touches pass through, and the window exists only while the message shows.
     */
    private fun showNotice(msg: String) {
        if (destroyed) return
        removeNotice()
        val density = resources.displayMetrics.density
        val side = (16 * density).roundToInt()
        val gap = (8 * density).roundToInt()
        val view = TextView(this).apply {
            text = msg
            textSize = 14f
            setTextColor(painted().getColor(R.color.text))
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(side, gap, side, gap)
            // The tone of the keyboard's own function keys and of the app's chips, opaque so the keys don't show through.
            background = GradientDrawable().apply {
                setColor(painted().getColor(R.color.tonal))
                cornerRadius = resources.getDimension(R.dimen.radius_card)
            }
        }
        val usable = usableBox()
        // Centred on the keyboard's top row (about 48 dp), so two lines cover that row and not half of the keys. Next
        // to the bubble if it is on that row, and under it if there is no room at its side.
        val row = (48 * density).roundToInt()
        val kbTop = keyboardRect(usable).top
        var left = usable.left
        var right = usable.right
        var below = 0
        params?.takeIf { it.y < kbTop + row && it.y + it.height > kbTop }?.let {
            val before = it.x - usable.left
            val after = usable.right - (it.x + it.width)
            if (maxOf(before, after) < usable.width * 0.6f) below = it.y + it.height + gap
            else if (before >= after) right = it.x + side - gap
            else left = it.x + it.width - side + gap
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(right - left - 2 * side, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val w = view.measuredWidth
        val h = view.measuredHeight
        val top = maxOf(kbTop + ((row - h) / 2).coerceAtLeast(-gap), below)
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = left + (right - left - w) / 2
            y = top.coerceAtMost(usable.bottom - h - gap).coerceAtLeast(usable.top)
            windowAnimations = android.R.style.Animation_Toast
        }
        try {
            wm.addView(view, lp)
            notice = view
            main.postDelayed(removeNoticeRunnable, NOTICE_MS)
        } catch (e: Exception) {
            // Window token revoked (service being disabled): nothing to show.
        }
    }

    private fun removeNotice() {
        main.removeCallbacks(removeNoticeRunnable)
        val view = notice ?: return
        notice = null
        runCatching { wm.removeViewImmediate(view) }
    }

    /** Fully disables the service (stops even the passive "accessibility is on" signal to other apps). */
    fun turnOffCompletely() {
        if (state == BubbleView.State.RECORDING) cancelRecording()
        disableSelf()
    }

    /** Any app can trigger this to silence screen readers; a dictation in progress must survive it. */
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        destroyed = true
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        questions.shutdown()
        unregisterScreenOff()
        if (::recorder.isInitialized) recorder.cancel()
        if (::settings.isInitialized) settings.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        removeBubble()
        keyboardSurface?.release()
        removeNotice()
        super.onDestroy()
    }

    companion object {
        /** Same-process handle so the settings screen can call [turnOffCompletely]. */
        @Volatile var instance: SpixAccessibilityService? = null
            private set

        private const val GBOARD = "com.google.android.inputmethod.latin"
        private const val GBOARD_MIC = "key_pos_header_power_key"
        private const val GBOARD_ROW = "keyboard_header_view_holder"
        /** Gboard's microphone is a disc of 34 dp. */
        private const val MIC_SIZE_DP = 36
        /** Gboard's own buttons at the ends of its strip. */
        private const val STRIP_INSET_DP = 23
        private const val ANSWER_MS = 100L
        private const val TYPING_MS = 1500L
        /** For the keyboards that may not let see what a held key shows. */
        private const val TYPING_BLIND_MS = 2500L
        private const val KEY_SHOWN_MS = 300L
        /** In case there is always something at the bubble's place. */
        private const val KEY_SHOWN_LOOKS = 15
        private const val NO_WINDOW = -1
        private const val EDITOR_WAIT_MS = 350L
        private const val EDITOR_ASKS = 3
        private const val COVERED = Long.MAX_VALUE
        /** The keyboard takes about 0.6 s to come back when the shade goes. */
        private const val KEYBOARD_BACK_MS = 1500L
        private const val MIN_RECORDING_MS = 500L
        private const val NOTICE_MS = 3500L
        /**
         * A take whose metered peak (1..32767) stays below this is silence: skip the upload. Kept low on purpose, so
         * that whispering gets through; the no-speech filter deals with the rest.
         */
        private const val SILENCE_PEAK = 40
    }
}
