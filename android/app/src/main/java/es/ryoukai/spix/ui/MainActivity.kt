package es.ryoukai.spix.ui

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.ULocale
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.TextAppearanceSpan
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import es.ryoukai.spix.R
import es.ryoukai.spix.core.Brand
import es.ryoukai.spix.data.History
import es.ryoukai.spix.data.PendingTake
import es.ryoukai.spix.data.SecretStore
import es.ryoukai.spix.data.Settings
import es.ryoukai.spix.data.Stats
import es.ryoukai.spix.dictation.DictationPipeline
import es.ryoukai.spix.dictation.Work
import es.ryoukai.spix.groq.GroqClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Status line, then whatever needs attention: the setup steps, a failed dictation or the bubble being off. Then the
 * statistics and the recent dictations, newest first; a tap copies one as it is shown. A fixed dock holds a field to try the bubble.
 * Everything is re-read on resume and after a dictation; nothing here updates in the background.
 */
class MainActivity : PaletteActivity() {

    private lateinit var secrets: SecretStore
    private lateinit var settings: Settings
    private lateinit var history: History
    private val mainHandler by lazy { Handler(mainLooper) }
    private var micAskedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applySystemInsets(findViewById(R.id.root), findViewById(R.id.header))
        secrets = SecretStore(this)
        settings = Settings(this)
        history = History(this)

        findViewById<View>(R.id.openSettings).setOnClickListener { openSettings() }
        findViewById<Button>(R.id.clearHistory).setOnClickListener { confirmClearHistory() }
        setupStep(R.id.stepGroq, 0, R.drawable.ic_key, R.string.step_groq, R.string.step_groq_hint, R.string.action_add_key) { openSettings() }
        setupStep(R.id.stepMic, 1, R.drawable.ic_mic, R.string.step_mic, R.string.step_mic_hint, R.string.action_allow) {
            micAskedAt = SystemClock.elapsedRealtime()
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        setupStep(R.id.stepA11y, 2, R.drawable.ic_accessibility, R.string.step_a11y, R.string.step_a11y_hint, R.string.action_enable) {
            turnOnAccessibility(settings)
        }
        bindCare()
        findViewById<Button>(R.id.pendingRetry).setOnClickListener { retryPending() }
        findViewById<Button>(R.id.pendingDiscard).setOnClickListener {
            PendingTake(this).clear()
            render()
        }
        findViewById<Button>(R.id.bubbleOn).setOnClickListener {
            settings.bubbleEnabled = true // the service re-subscribes through its prefs listener
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        Work.onDone = { mainHandler.post { render() } }
        render()
    }

    override fun onPause() {
        Work.onDone = null
        super.onPause()
    }

    private fun render() {
        val groq = secrets.hasApiKey()
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val a11y = isAccessibilityServiceEnabled(this)
        val stepsLeft = listOf(groq, mic, a11y).count { !it }
        val ready = stepsLeft == 0
        val pending = PendingTake(this).get()
        val bubbleOff = ready && !settings.bubbleEnabled

        val status = findViewById<TextView>(R.id.status)
        status.text = when {
            !ready -> resources.getQuantityString(R.plurals.status_steps_left, stepsLeft, stepsLeft)
            pending != null -> getString(R.string.status_pending)
            bubbleOff -> getString(R.string.status_bubble_off)
            else -> getString(R.string.status_ready)
        }
        val calm = ready && pending == null && !bubbleOff
        status.compoundDrawableTintList = ColorStateList.valueOf(getColor(if (calm) R.color.accent else R.color.amber))

        show(R.id.setup, !ready)
        if (!ready) renderSteps(groq, mic, a11y)
        show(R.id.tryField, ready)
        show(R.id.bubbleOffCard, bubbleOff)
        renderCare(ready, a11y)
        renderPending(pending)
        val stats = renderStats()
        val items = renderHistory(ready, awaiting = !stats && settings.statistics)
        findViewById<View>(R.id.tryField).isActivated = calm && items == 0 && settings.keepHistory
        // With little to show, it sits at the bottom, next to the field, and ends with the step that comes next.
        val little = !stats && items == 0
        show(R.id.top, little)
        val scroll = findViewById<ScrollView>(R.id.scroll)
        scroll.post { scroll.scrollTo(0, if (little) scroll.getChildAt(0).height else 0) }
    }

    private fun show(id: Int, visible: Boolean) {
        findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
    }

    // ---- Setup ---------------------------------------------------------------------------------------------

    private fun setupStep(id: Int, place: Int, icon: Int, label: Int, hint: Int, action: Int, onClick: () -> Unit) {
        val row = findViewById<View>(id)
        styleCell(row, place, 3)
        row.findViewById<View>(R.id.stepIcon).tag = icon
        row.findViewById<TextView>(R.id.stepLabel).setText(label)
        row.findViewById<TextView>(R.id.stepHint).setText(hint)
        row.findViewById<Button>(R.id.stepAction).apply {
            setText(action)
            contentDescription = "${getString(action)}. ${getString(label)}"
            setOnClickListener { onClick() }
        }
    }

    private fun fillGuide(id: Int, steps: Int) {
        val list = findViewById<LinearLayout>(id)
        resources.getStringArray(steps).forEachIndexed { i, text ->
            val row = layoutInflater.inflate(R.layout.row_guide, list, false)
            row.findViewById<TextView>(R.id.guideNumber).apply {
                setText("%d".format(i + 1))
                backgroundTintList = ColorStateList.valueOf(getColor(R.color.tonal))
                setTextColor(getColor(R.color.on_tonal))
            }
            row.findViewById<TextView>(R.id.guideText).text = text
            list.addView(row)
        }
    }

    /** What keeps the makers that close apps from closing this one. */
    private fun bindCare() {
        fillGuide(R.id.careSteps, careSteps())
        findViewById<View>(R.id.careInfo).setOnClickListener { openAppInfo() }
        findViewById<View>(R.id.careDone).setOnClickListener {
            settings.careSeen = true
            render()
        }
    }

    /** Once, when all is set up, and again if the service had been running and is off, which may be the phone's doing. */
    private fun renderCare(ready: Boolean, a11y: Boolean) {
        val again = brand != Brand.GOOGLE && !a11y && settings.a11yStep == Settings.A11Y_DONE
        show(R.id.careCard, again || (ready && brand.closesApps && !settings.careSeen))
        show(R.id.careDone, !again)
        findViewById<Button>(R.id.careInfo).emphasize(!again)
    }

    /** The way round Android's block on apps that don't come from a store, one step at a time. See [unlockStep]. */
    private fun renderUnlock(step: Int, next: Boolean) {
        show(R.id.unlock, step >= 0)
        if (step < 0) return
        val info = step == 1
        findViewById<TextView>(R.id.unlockStep).text = getString(R.string.unlock_step, step + 1)
        findViewById<TextView>(R.id.unlockText).text = resources.getStringArray(R.array.unlock_steps)[step]
        show(R.id.unlockBrand, brand != Brand.GOOGLE)
        findViewById<TextView>(R.id.unlockBrand).text = when {
            info -> getString(R.string.unlock_option)
            else -> serviceGroup()?.let { getString(R.string.unlock_this_brand, getString(it)) } ?: getString(R.string.unlock_other_brands)
        }
        findViewById<View>(R.id.unlockBack).apply {
            visibility = if (step > 0) View.VISIBLE else View.INVISIBLE // it keeps its height
            setOnClickListener {
                settings.a11yStep = if (info) Settings.A11Y_AGAIN else Settings.A11Y_TRIED
                render()
            }
        }
        findViewById<Button>(R.id.unlockGo).apply {
            setText(if (info) R.string.action_app_info else R.string.action_open_a11y)
            emphasize(next)
            setOnClickListener {
                if (info) {
                    settings.a11yStep = Settings.A11Y_INFO
                    openAppInfo()
                } else turnOnAccessibility(settings)
            }
        }
    }

    /** One filled button on screen: the one that comes next. */
    private fun Button.emphasize(on: Boolean) {
        setBackgroundResource(if (on) R.drawable.btn_filled else R.drawable.btn_tonal)
        setTextColor(getColor(if (on) R.color.on_accent else R.color.on_tonal))
    }

    private fun renderSteps(groq: Boolean, mic: Boolean, a11y: Boolean) {
        val steps = listOf(R.id.stepGroq to groq, R.id.stepMic to mic, R.id.stepA11y to a11y)
        val next = steps.first { !it.second }.first
        // Not before its turn, unless the person has already run into the block.
        val unlock = if (!a11y && (next == R.id.stepA11y || settings.a11yStep != Settings.A11Y_NONE)) unlockStep(this, settings) else -1
        renderUnlock(unlock, next == R.id.stepA11y)
        for ((id, done) in steps) {
            val row = findViewById<View>(id)
            row.findViewById<ImageView>(R.id.stepIcon).apply {
                setImageResource(if (done) R.drawable.ic_check else tag as Int)
                backgroundTintList = ColorStateList.valueOf(getColor(if (done) R.color.accent else R.color.tonal))
                imageTintList = ColorStateList.valueOf(getColor(if (done) R.color.on_accent else R.color.on_tonal))
            }
            row.findViewById<TextView>(R.id.stepLabel).setTextColor(getColor(if (done) R.color.text2 else R.color.text))
            row.findViewById<Button>(R.id.stepAction).apply {
                // The guide has its own button for each step.
                visibility = if (done || (id == R.id.stepA11y && unlock >= 0)) View.GONE else View.VISIBLE
                emphasize(id == next)
            }
            row.stateDescriptionCompat(getString(if (done) R.string.step_done else R.string.step_pending))
        }
    }

    // ---- Pending take --------------------------------------------------------------------------------------

    private fun renderPending(info: PendingTake.Info?) {
        val retrying = Work.retryRunning
        show(R.id.pendingCard, info != null || retrying)
        val body = findViewById<TextView>(R.id.pendingBody)
        if (retrying) {
            body.setText(R.string.pending_busy)
        } else if (info != null) {
            body.text = getString(R.string.pending_meta, info.durationMs / 1000, ago(info.savedAt), info.reason)
        }
        findViewById<View>(R.id.pendingRetry).isEnabled = !retrying
        findViewById<View>(R.id.pendingDiscard).isEnabled = !retrying
    }

    /**
     * Re-runs a failed dictation on the shared worker. The result goes to the clipboard (there's no target field
     * here) from the application context, so rotating or leaving the screen can't lose it.
     */
    private fun retryPending() {
        if (Work.retryRunning) return
        val app = applicationContext
        val take = PendingTake(app).take() ?: return render()
        Work.retryRunning = true
        render()
        val pipeline = DictationPipeline(app)
        Work.run {
            val outcome = pipeline.process(take.file, take.durationMs)
            val msg = when (outcome) {
                is DictationPipeline.Outcome.Text -> {
                    app.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Spix", outcome.text))
                    app.getString(R.string.pending_done)
                }
                DictationPipeline.Outcome.NothingHeard -> app.getString(R.string.nothing_heard)
                is DictationPipeline.Outcome.Failure -> outcome.message.text(app)
            }
            Work.retryRunning = false
            mainHandler.post { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() } // the screen follows Work.onDone
            GroqClient.closeIdle()
        }
    }

    // ---- Statistics ----------------------------------------------------------------------------------------

    /** @return whether there is anything to show. */
    private fun renderStats(): Boolean {
        val s = if (settings.statistics) Stats(this).snapshot().takeIf { it.dictations > 0 } else null
        show(R.id.stats, s != null)
        if (s == null) return false
        val today = s.week.last()
        val number = count(today)
        val text = resources.getQuantityString(R.plurals.words_today, plural(today), number)
        findViewById<TextView>(R.id.wordsToday).text = SpannableString(text).apply {
            val at = text.indexOf(number)
            setSpan(TextAppearanceSpan(this@MainActivity, R.style.Type_Title), at, at + number.length, 0)
            setSpan(AbsoluteSizeSpan(resources.getDimensionPixelSize(R.dimen.hero)), at, at + number.length, 0)
        }
        findViewById<WeekChartView>(R.id.week).days = s.week
        findViewById<TextView>(R.id.wordsWeek).text = getString(R.string.words_week, count(s.week.sum()))
        findViewById<TextView>(R.id.wordsTotal).text = getString(R.string.words_total, count(s.words))
        tile(R.id.tilePace, if (s.wordsPerMinute > 0) count(s.wordsPerMinute.toLong()) else "–", getString(R.string.stat_pace))
        val saved = when {
            s.wordsPerMinute == 0 -> "–"
            s.minutesSaved < 1 -> getString(R.string.seconds, count((s.minutesSaved * 60).toLong()))
            s.minutesSaved < 60 -> getString(R.string.minutes, count(s.minutesSaved.toLong()))
            else -> getString(R.string.hours, "%,.1f".format(locale, s.minutesSaved / 60))
        }
        tile(R.id.tileSaved, saved, getString(R.string.stat_saved))
        tile(R.id.tileDictations, count(s.dictations), resources.getQuantityText(R.plurals.stat_dictations, plural(s.dictations)))
        tile(R.id.tileStreak, count(s.streak.toLong()), resources.getQuantityText(R.plurals.stat_streak, plural(s.streak.toLong())))
        findViewById<View>(R.id.tileDictations).setBackgroundResource(R.drawable.cell_bottom_start)
        findViewById<View>(R.id.tileStreak).setBackgroundResource(R.drawable.cell_bottom_end)
        return true
    }

    private fun tile(id: Int, value: String, label: CharSequence) {
        val tile = findViewById<View>(id)
        tile.findViewById<TextView>(R.id.tileValue).text = value
        tile.findViewById<TextView>(R.id.tileLabel).text = label
    }

    private fun count(n: Long) = "%,d".format(locale, n)
    private fun plural(n: Long) = n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    // ---- History -------------------------------------------------------------------------------------------

    /** @param awaiting the statistics are on and have nothing to show yet. @return how many dictations are on screen. */
    private fun renderHistory(ready: Boolean, awaiting: Boolean): Int {
        val list = findViewById<LinearLayout>(R.id.historyList)
        list.removeAllViews()
        val items = if (settings.keepHistory) history.load().take(VISIBLE_HISTORY) else emptyList()
        show(R.id.historyBlock, ready || items.isNotEmpty())
        show(R.id.clearHistory, items.isNotEmpty())
        show(R.id.usage, items.isEmpty())
        show(R.id.historyEmpty, items.isEmpty())
        show(R.id.historyEmptyTitle, settings.keepHistory)
        findViewById<TextView>(R.id.historyEmptyBody).text = listOfNotNull(
            getString(if (settings.keepHistory) R.string.history_empty_body else R.string.history_off),
            if (awaiting) getString(R.string.stats_empty) else null,
        ).joinToString(" ")

        val copyAction = AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.action_copy))
        items.forEachIndexed { i, item ->
            val row = layoutInflater.inflate(R.layout.row_history, list, false)
            styleCell(row, i, items.size)
            val text = row.findViewById<TextView>(R.id.historyText)
            text.text = item.text
            if (item.raw != null) row.findViewById<Button>(R.id.historySwap).apply {
                visibility = View.VISIBLE
                val gap = resources.getDimensionPixelSize(R.dimen.cell_gap)
                row.setPadding(row.paddingLeft, row.paddingTop, row.paddingRight, gap)
                (row.findViewById<View>(R.id.historyLine).layoutParams as LinearLayout.LayoutParams).topMargin = -4 * gap
                setText(R.string.show_raw)
                text.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE // so that TalkBack reads it when it changes
                setOnClickListener {
                    val raw = text.text != item.raw
                    text.text = if (raw) item.raw else item.text
                    setText(if (raw) R.string.show_clean else R.string.show_raw)
                }
            }
            val ago = ago(item.time)
            row.findViewById<TextView>(R.id.historyMeta).text =
                if (item.refinedBy == null) getString(R.string.history_meta_raw, ago) else ago
            row.setOnClickListener {
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Spix", text.text))
                // Android 13+ shows its own confirmation.
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            }
            row.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(copyAction) // TalkBack says "double tap to copy"
                }
            }
            list.addView(row)
        }
        return items.size
    }

    private fun ago(time: Long): String {
        val minutes = (System.currentTimeMillis() - time) / 60_000
        val format = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale))
        fun past(n: Long, unit: RelativeUnit) = format.format(n.toDouble(), Direction.LAST, unit)
        if (minutes < 1) return getString(R.string.just_now)
        if (minutes < 60) return past(minutes, RelativeUnit.MINUTES)
        if (minutes < 24 * 60) return past(minutes / 60, RelativeUnit.HOURS)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate(), LocalDate.now())
        return if (days == 1L) format.format(Direction.LAST, AbsoluteUnit.DAY) else past(days, RelativeUnit.DAYS)
    }

    /** Rows read as one group: big corners at both ends, small ones between neighbours. */
    private fun styleCell(row: View, i: Int, n: Int) {
        row.setBackgroundResource(
            when {
                n == 1 -> R.drawable.cell_single
                i == 0 -> R.drawable.cell_top
                i == n - 1 -> R.drawable.cell_bottom
                else -> R.drawable.cell_mid
            }
        )
        (row.layoutParams as LinearLayout.LayoutParams).topMargin =
            if (i == 0) 0 else resources.getDimensionPixelSize(R.dimen.cell_gap)
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_history_title)
            .setMessage(R.string.clear_history_body)
            .setPositiveButton(R.string.action_clear) { _, _ ->
                history.clear()
                render()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val denied = grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED
        if (denied && SystemClock.elapsedRealtime() - micAskedAt < PermissionActivity.NO_PROMPT_MS) {
            // Android answered without showing its prompt: the system settings page is the only way back.
            openAppInfo()
        }
        render()
    }

    companion object {
        private const val REQ_MIC = 1
        private const val VISIBLE_HISTORY = 20
    }
}
