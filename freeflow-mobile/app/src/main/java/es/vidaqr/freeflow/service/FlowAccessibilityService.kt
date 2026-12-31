package es.vidaqr.freeflow.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import android.widget.Toast
import es.vidaqr.freeflow.audio.Recorder
import es.vidaqr.freeflow.core.BubbleLayout
import es.vidaqr.freeflow.core.Box
import es.vidaqr.freeflow.core.ImeWindows
import es.vidaqr.freeflow.data.PendingTake
import es.vidaqr.freeflow.data.SecretStore
import es.vidaqr.freeflow.data.Settings
import es.vidaqr.freeflow.dictation.DictationPipeline
import es.vidaqr.freeflow.dictation.Work
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.ui.MainActivity
import es.vidaqr.freeflow.ui.PermissionActivity
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shows the dictation bubble only while a keyboard is on screen over an editable, non-password field.
 *
 * Battery rules: we subscribe to window + focus events only, drop the ones that can't change
 * the answer, coalesce the rest into one window scan, never poll while idle, and remove the overlay window
 * entirely when hidden. Recording, network and animation exist only between a tap and the inserted text.
 */
class FlowAccessibilityService : AccessibilityService() {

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
    /** Landscape extract-mode keyboard: no edge to sit on, and dragging must not overwrite the saved lift. */
    private var imeFullscreen = false
    private var dismissedUntilKeyboardCloses = false
    /** Window of the field where the bubble was dismissed: focusing a field in another app/window brings it back. */
    private var dismissedWindowId = -1
    /** One delayed re-check per keyboard appearance when the focused node isn't ready yet (WebView, Compose). */
    private var focusRetried = false
    /** Screen minus system bars/cutout; only changes with the configuration, so it's cached (saves a WM call per scan). */
    private var usableCache: Rect? = null
    private var dragging = false
    private var state = BubbleView.State.IDLE

    private val evaluateRunnable = Runnable { evaluate() }
    private val focusRetryRunnable = Runnable { evaluate() }
    private val levelRunnable = object : Runnable {
        override fun run() {
            if (!recorder.isRecording) return
            val amp = recorder.pollAmplitude()
            bubble?.level = sqrt(amp / 32767f) * 1.4f
            main.postDelayed(this, LEVEL_POLL_MS)
        }
    }

    // Strong reference: SharedPreferences only keeps listeners weakly.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "bubble_enabled" -> applyEventSubscription()
            "bubble_size_dp" -> if (state == BubbleView.State.IDLE) { removeBubble(); scheduleEvaluate() }
        }
    }

    override fun onServiceConnected() {
        instance = this
        settings = Settings(this)
        wm = getSystemService(WindowManager::class.java)
        recorder = Recorder(this)
        Recorder.purgeStale(this)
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
        val type = event.eventType
        // Focus moves only matter while a keyboard is up (password ↔ text field); without one, skip the scan.
        if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED && !imeVisible && bubble == null) return
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (dragging) return // our own updateViewLayout while following the finger
            if (Build.VERSION.SDK_INT >= 28 && event.windowChanges and RELEVANT_WINDOW_CHANGES == 0) return
            // Another app/window took focus with the keyboard still up: allow one more late-focus retry there.
            if (Build.VERSION.SDK_INT < 28 || event.windowChanges and FOCUS_WINDOW_CHANGES != 0) focusRetried = false
        }
        // Never work inline: coalesce bursts (keyboard animations emit several events) into one scan.
        scheduleEvaluate()
    }

    private fun scheduleEvaluate() {
        main.removeCallbacks(evaluateRunnable)
        main.postDelayed(evaluateRunnable, EVALUATE_DEBOUNCE_MS)
    }

    private fun evaluate() {
        if (dragging || destroyed) return
        val busy = state != BubbleView.State.IDLE
        val found = findIme()
        if (found !is ImeWindows.Ime.Visible) {
            imeVisible = false
            // Covered (notification shade, lock screen): the keyboard is still there, so keep "dismissed" as is.
            if (found === ImeWindows.Ime.None) {
                dismissedUntilKeyboardCloses = false
                focusRetried = false
                main.removeCallbacks(focusRetryRunnable)
            }
            if (!busy) removeBubble()
            return
        }
        imeVisible = true
        val b = found.bounds
        ime = Rect(b.left, b.top, b.right, b.bottom)
        imeFullscreen = BubbleLayout.isFullscreenIme(b, usableBox())
        val fieldWindow = if (settings.bubbleEnabled) dictatableFocusWindow() else null
        if (fieldWindow != null && dismissedUntilKeyboardCloses && fieldWindow != dismissedWindowId) {
            dismissedUntilKeyboardCloses = false // the keyboard moved to another app/window
        }
        if (settings.bubbleEnabled && fieldWindow == null && !focusRetried) {
            // Keyboard up but no editable focus yet: some apps expose the focused node a moment later. One retry,
            // not a poll; a later focus event re-evaluates anyway.
            focusRetried = true
            main.postDelayed(focusRetryRunnable, FOCUS_RETRY_MS)
        }
        val showable = fieldWindow != null && !dismissedUntilKeyboardCloses
        if (showable || busy) showBubble() else removeBubble()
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
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && r.height() > 0) sawIme = true
            }
            if (Build.VERSION.SDK_INT < 33) w.recycle()
        }
        return ImeWindows.find(snapshot)
    }

    /**
     * Window id of the input-focused field if it's editable and not a password, else null. Requires a positively
     * identified node (WebView/custom editors without one: no bubble).
     */
    private fun dictatableFocusWindow(): Int? {
        val node = TextInserter.focusedTextField(this) ?: return null
        val id = node.windowId
        node.recycleCompat()
        return id
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation / display size: bounds and insets changed. The keyboard's own bounds event usually follows,
        // but re-check once in case the IME window didn't move (e.g. it was hidden during the rotation).
        usableCache = null
        if (!::settings.isInitialized) return
        // A keyboard rect from the old orientation can lie off the new screen; fall back to the default area.
        ime?.let { k -> val u = usableBox(); if (k.bottom > u.bottom || k.right > u.right) ime = null }
        // evaluate() leaves a busy bubble where it is when the keyboard is gone, so clamp it now: a recording
        // bubble pushed off-screen by rotation could otherwise be neither stopped nor cancelled.
        bubble?.let { position(it) }
        if (bubble != null || imeVisible) scheduleEvaluate()
    }

    // ---- Overlay -------------------------------------------------------------------------------------------

    private fun showBubble() {
        val d = (settings.bubbleSizeDp * resources.displayMetrics.density).roundToInt()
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
        val view = BubbleView(this, d)
        view.state = state
        view.needsSetup = needsSetup()
        setupAccessibility(view)
        val lp = WindowManager.LayoutParams(
            view.sizePx, view.sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        computePosition(view, lp)
        try {
            wm.addView(view, lp)
            bubble = view
            params = lp
            view.appear()
        } catch (e: Exception) {
            // Window token revoked (service being disabled): nothing to show.
        }
    }

    /** Groq key or mic permission missing. Evaluated when the bubble is created and, while true, on re-checks. */
    private fun needsSetup(): Boolean = !SecretStore(this).hasApiKey() ||
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

    private fun position(view: BubbleView) {
        val lp = params ?: return
        val before = intArrayOf(lp.x, lp.y, lp.width, lp.height, lp.flags)
        computePosition(view, lp)
        if (!before.contentEquals(intArrayOf(lp.x, lp.y, lp.width, lp.height, lp.flags))) {
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    /**
     * Anchors the circle's centre to the keyboard's top corner (so floating/one-handed keyboards and landscape
     * nav bars are respected), lifted [Settings.bubbleLiftDp] to clear chat compose bars. The centre stays fixed
     * when the window grows for recording.
     */
    private fun computePosition(view: BubbleView, lp: WindowManager.LayoutParams) {
        val density = resources.displayMetrics.density
        val usable = usableBox()
        val kb = keyboardRect(usable)
        val reach = view.diameterPx / 2 + view.padPx // half-size when expanded
        val margin = (4 * density).roundToInt()
        val right = settings.bubbleRight
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val (cx, cy) = BubbleLayout.center(
            Box(kb.left, kb.top, kb.right, kb.bottom), usable, reach, margin,
            (settings.bubbleLiftDp * density).roundToInt(), right, rtl,
        )
        view.badgeOnLeft = cx > (usable.left + usable.right) / 2
        val size = view.sizePx
        lp.width = size
        lp.height = size
        lp.x = cx - size / 2
        lp.y = cy - size / 2
        // Dictating hands-free for a while must not let the screen time out mid-take.
        lp.flags = if (state == BubbleView.State.RECORDING) {
            lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
    }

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

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val view = v as BubbleView
            val lp = params ?: return false
            val slop = ViewConfiguration.get(v.context).scaledTouchSlop
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX; downRawY = e.rawY
                    startX = lp.x; startY = lp.y
                    longPressed = false
                    dragging = false
                    main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        main.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        lp.x = startX + dx.roundToInt()
                        lp.y = startY + dy.roundToInt()
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (dragging) {
                        endDrag(view, lp)
                    } else if (!longPressed) {
                        if (state == BubbleView.State.RECORDING && view.isOnBadge(e.x, e.y)) cancelRecording()
                        else view.performClick() // → onBubbleTap(), same path as TalkBack's double tap
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    if (dragging) endDrag(view, lp)
                }
            }
            return true
        }

        private fun endDrag(view: BubbleView, lp: WindowManager.LayoutParams) {
            dragging = false
            // A fullscreen (extract) keyboard has no edge to measure against: snap back without saving.
            if (!imeFullscreen) {
                val kb = keyboardRect()
                val centerX = lp.x + lp.width / 2
                val centerY = lp.y + lp.height / 2
                settings.bubbleRight = centerX > kb.centerX()
                val reach = view.diameterPx / 2 + view.padPx
                settings.bubbleLiftDp = BubbleLayout.liftAfterDrag(kb.top, reach, centerY, resources.displayMetrics.density)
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
                    BubbleView.State.IDLE -> "Empezar a dictar"
                    BubbleView.State.RECORDING -> "Enviar dictado"
                    BubbleView.State.BUSY -> null
                }
                tap?.let { info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, it)) }
                if (state == BubbleView.State.IDLE) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, "Ocultar hasta cerrar el teclado"))
                }
                if (state == BubbleView.State.RECORDING) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_cancel_dictation, "Cancelar grabación"))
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
        dismissedWindowId = dictatableFocusWindow() ?: -1
        removeBubble()
        toast("Burbuja oculta hasta que cierres el teclado")
    }

    private fun startRecording() {
        if (!SecretStore(this).hasApiKey()) {
            toast("Conecta tu cuenta de Groq para dictar")
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        try {
            recorder.start(
                maxDurationMs = settings.maxRecordingSec * 1000,
                onMaxDuration = { stopAndProcess() },
                onError = { recorderFailed() },
            )
        } catch (e: Exception) {
            toast("No se pudo usar el micrófono (¿lo está usando otra app?)")
            return
        }
        haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        setState(BubbleView.State.RECORDING)
        main.postDelayed(levelRunnable, LEVEL_POLL_MS)
        registerScreenOff()
    }

    private fun recorderFailed() {
        if (state != BubbleView.State.RECORDING) return
        cancelRecording()
        toast("La grabación se interrumpió")
    }

    private fun cancelRecording() {
        main.removeCallbacks(levelRunnable)
        unregisterScreenOff()
        recorder.cancel()
        haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        setState(BubbleView.State.IDLE)
        scheduleEvaluate()
    }

    /**
     * Locking the phone ends the take without uploading (no network while the CPU may suspend, no field to type
     * into). The audio is kept for one-tap retry in the app. Registered only while recording.
     */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (state != BubbleView.State.RECORDING) return
            main.removeCallbacks(levelRunnable)
            unregisterScreenOff()
            val take = recorder.stop()
            if (take != null && take.durationMs >= MIN_RECORDING_MS) {
                PendingTake(this@FlowAccessibilityService).save(take.file, take.durationMs, "Pantalla apagada durante el dictado")
            } else {
                take?.file?.delete()
            }
            setState(BubbleView.State.IDLE)
            scheduleEvaluate()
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
        main.removeCallbacks(levelRunnable)
        unregisterScreenOff()
        haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        val take = recorder.stop() ?: return finishIdle(null, BubbleView.Feedback.NONE)
        // Amplitude metering isn't reliable on every device: 0 means "unknown", not silence, so it still uploads.
        if (take.durationMs < MIN_RECORDING_MS || take.peakAmplitude in 1 until SILENCE_PEAK) {
            take.file.delete()
            return if (take.durationMs < MIN_RECORDING_MS) finishIdle(null, BubbleView.Feedback.NONE) else finishIdle("No se detectó voz", BubbleView.Feedback.WARN)
        }
        setState(BubbleView.State.BUSY)
        val pipeline = DictationPipeline(this)
        Work.executor.execute {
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
                    finishIdle(if (result == TextInserter.Result.COPIED) "Copiado al portapapeles" else outcome.note, BubbleView.Feedback.DONE)
                }
            DictationPipeline.Outcome.NothingHeard -> finishIdle("No se detectó voz", BubbleView.Feedback.WARN)
            is DictationPipeline.Outcome.Failure ->
                finishIdle(if (outcome.retryable) "${outcome.message}. Puedes reintentarlo desde la app." else outcome.message, BubbleView.Feedback.ERROR)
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
        message?.let { toast(it) }
        scheduleEvaluate()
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

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** Fully disables the service (stops even the passive "accessibility is on" signal to other apps). */
    fun turnOffCompletely() {
        if (state == BubbleView.State.RECORDING) cancelRecording()
        disableSelf()
    }

    override fun onInterrupt() {
        if (state == BubbleView.State.RECORDING) cancelRecording()
    }

    override fun onDestroy() {
        destroyed = true
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        unregisterScreenOff()
        if (::recorder.isInitialized) recorder.cancel()
        if (::settings.isInitialized) settings.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        removeBubble()
        super.onDestroy()
    }

    companion object {
        /** Same-process handle so the settings screen can call [turnOffCompletely]. */
        @Volatile var instance: FlowAccessibilityService? = null
            private set

        private const val EVALUATE_DEBOUNCE_MS = 60L
        private const val LEVEL_POLL_MS = 100L
        private const val FOCUS_RETRY_MS = 350L
        private const val MIN_RECORDING_MS = 500L
        /** A take whose metered peak (1..32767) stays below this is silence: skip the upload. */
        private const val SILENCE_PEAK = 150
        @SuppressLint("InlinedApi") // only read behind an SDK_INT >= 28 check
        private const val RELEVANT_WINDOW_CHANGES = AccessibilityEvent.WINDOWS_CHANGE_ADDED or
            AccessibilityEvent.WINDOWS_CHANGE_REMOVED or AccessibilityEvent.WINDOWS_CHANGE_BOUNDS or
            AccessibilityEvent.WINDOWS_CHANGE_FOCUSED or AccessibilityEvent.WINDOWS_CHANGE_ACTIVE
        private const val FOCUS_WINDOW_CHANGES =
            AccessibilityEvent.WINDOWS_CHANGE_FOCUSED or AccessibilityEvent.WINDOWS_CHANGE_ACTIVE
    }
}
