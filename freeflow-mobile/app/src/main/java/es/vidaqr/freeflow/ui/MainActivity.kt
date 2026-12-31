package es.vidaqr.freeflow.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.provider.Settings as SystemSettings
import android.text.format.DateUtils
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.data.History
import es.vidaqr.freeflow.data.PendingTake
import es.vidaqr.freeflow.data.SecretStore
import es.vidaqr.freeflow.data.Settings
import es.vidaqr.freeflow.data.Stats
import es.vidaqr.freeflow.dictation.DictationPipeline
import es.vidaqr.freeflow.dictation.Work

/**
 * Dashboard: a status card only while something needs attention (setup steps, bubble off), a failed dictation to
 * retry, today's words with the last 7 days, four stat tiles, recent dictations and a test field. Everything is
 * re-read on resume; nothing here updates in the background.
 */
class MainActivity : Activity() {

    private lateinit var secrets: SecretStore
    private lateinit var settings: Settings
    private lateinit var stats: Stats
    private lateinit var history: History
    private val mainHandler by lazy { Handler(mainLooper) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applySystemInsets(findViewById(R.id.root), findViewById(R.id.header))
        secrets = SecretStore(this)
        settings = Settings(this)
        stats = Stats(this)
        history = History(this)

        findViewById<View>(R.id.openSettings).setOnClickListener { openSettings() }
        findViewById<Button>(R.id.clearHistory).setOnClickListener {
            history.clear()
            renderHistory()
        }
        setupStep(R.id.stepGroq, 1, R.string.step_groq, R.string.step_groq_hint, R.string.action_connect) { openSettings() }
        setupStep(R.id.stepMic, 2, R.string.step_mic, R.string.step_mic_hint, R.string.action_allow) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        setupStep(R.id.stepA11y, 3, R.string.step_a11y, R.string.step_a11y_hint, R.string.action_enable) {
            showAccessibilityDisclosure()
        }
        findViewById<Button>(R.id.pendingRetry).setOnClickListener { retryPending() }
        findViewById<Button>(R.id.pendingDiscard).setOnClickListener {
            PendingTake(this).clear()
            renderPending()
        }
        tileLabel(R.id.tileWpm, R.string.stat_wpm)
        tileLabel(R.id.tileSaved, R.string.stat_saved)
        tileLabel(R.id.tileSessions, R.string.stat_sessions)
        tileLabel(R.id.tileStreak, R.string.stat_streak)
    }

    override fun onResume() {
        super.onResume()
        renderSetup()
        renderPending()
        renderStats()
        renderHistory()
    }

    // ---- Status / onboarding -------------------------------------------------------------------------------

    private fun setupStep(id: Int, number: Int, label: Int, hint: Int, action: Int, onClick: () -> Unit) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.stepIcon).tag = number
        row.findViewById<TextView>(R.id.stepLabel).setText(label)
        row.findViewById<TextView>(R.id.stepHint).setText(hint)
        row.findViewById<Button>(R.id.stepAction).apply {
            setText(action)
            contentDescription = "${getString(action)}: ${getString(label)}"
            setOnClickListener { onClick() }
        }
    }

    private fun renderSetup() {
        val groq = secrets.hasApiKey()
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val a11y = isAccessibilityServiceEnabled(this)
        markStep(R.id.stepGroq, groq)
        markStep(R.id.stepMic, mic)
        markStep(R.id.stepA11y, a11y)
        val done = listOf(groq, mic, a11y).count { it }
        val allDone = done == 3

        val title = findViewById<TextView>(R.id.statusTitle)
        val body = findViewById<TextView>(R.id.statusBody)
        val count = findViewById<TextView>(R.id.statusCount)
        val action = findViewById<Button>(R.id.statusAction)
        findViewById<View>(R.id.setupSteps).visibility = if (allDone) View.GONE else View.VISIBLE
        findViewById<View>(R.id.restrictedHint).visibility = if (a11y) View.GONE else View.VISIBLE
        count.visibility = if (allDone) View.GONE else View.VISIBLE
        count.text = getString(R.string.status_setup_count, done)
        action.visibility = View.GONE
        // Ready is the normal state: one quiet line under the title instead of a card.
        val ready = allDone && settings.bubbleEnabled
        findViewById<View>(R.id.headerStatus).visibility = if (ready) View.VISIBLE else View.GONE
        findViewById<View>(R.id.statusCard).visibility = if (ready) View.GONE else View.VISIBLE
        when {
            !allDone -> {
                title.setText(R.string.setup_title)
                body.setText(R.string.status_setup_body)
            }
            !settings.bubbleEnabled -> {
                title.setText(R.string.status_bubble_off)
                body.setText(R.string.status_bubble_off_body)
                action.visibility = View.VISIBLE
                action.setText(R.string.action_enable_bubble)
                action.setOnClickListener {
                    settings.bubbleEnabled = true // the service re-subscribes through its prefs listener
                    renderSetup()
                }
            }
        }
    }

    private fun markStep(id: Int, done: Boolean) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.stepIcon).apply {
            text = if (done) "✓" else tag.toString()
            setTextColor(getColor(if (done) R.color.ok else R.color.text2))
        }
        row.findViewById<TextView>(R.id.stepLabel).setTextColor(getColor(if (done) R.color.text2 else R.color.text))
        row.findViewById<View>(R.id.stepAction).visibility = if (done) View.GONE else View.VISIBLE
        row.stateDescriptionCompat(if (done) "Hecho" else "Pendiente")
    }

    // ---- Pending take --------------------------------------------------------------------------------------

    private fun renderPending() {
        val retrying = Work.retryRunning
        val info = PendingTake(this).get()
        val card = findViewById<View>(R.id.pendingCard)
        card.visibility = if (info == null && !retrying) View.GONE else View.VISIBLE
        val body = findViewById<TextView>(R.id.pendingBody)
        if (retrying) {
            body.text = "Procesando…"
        } else if (info != null) {
            val ago = DateUtils.getRelativeTimeSpanString(info.savedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            body.text = "${info.durationMs / 1000} s de audio · $ago\n${info.reason}"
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
        val take = PendingTake(app).take() ?: return renderPending()
        Work.retryRunning = true
        renderPending()
        val pipeline = DictationPipeline(app)
        Work.executor.execute {
            val outcome = pipeline.process(take.file, take.durationMs)
            val msg = when (outcome) {
                is DictationPipeline.Outcome.Text -> {
                    app.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("FreeFlow", outcome.text))
                    app.getString(R.string.pending_done)
                }
                DictationPipeline.Outcome.NothingHeard -> "No se detectó voz"
                is DictationPipeline.Outcome.Failure -> outcome.message
            }
            Work.retryRunning = false
            mainHandler.post {
                Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
                if (!isDestroyed) {
                    renderPending()
                    renderStats()
                    renderHistory()
                }
            }
        }
    }

    // ---- Stats ---------------------------------------------------------------------------------------------

    private fun tileLabel(id: Int, label: Int) =
        findViewById<View>(id).findViewById<TextView>(R.id.tileLabel).setText(label)

    private fun renderStats() {
        val s = stats.snapshot()
        val today = formatCount(s.todayWords)
        val total = formatCount(s.totalWords)
        findViewById<TextView>(R.id.heroToday).text = today
        findViewById<TextView>(R.id.heroTotal).text = getString(R.string.hero_total, total)
        findViewById<View>(R.id.heroCard).contentDescription =
            "${getString(R.string.stat_today)}: $today. ${getString(R.string.stat_total)}: $total."
        tile(R.id.tileWpm, if (s.wpm > 0) s.wpm.toString() else "–")
        tile(R.id.tileSaved, formatMinutes(s.minutesSaved))
        tile(R.id.tileSessions, formatCount(s.totalSessions))
        tile(R.id.tileStreak, s.streakDays.toString())
        findViewById<TextView>(R.id.weekTotal).text = getString(R.string.week_total, formatCount(s.week.sum()))
        findViewById<WeekChartView>(R.id.weekChart).setValues(s.week)
    }

    private fun tile(id: Int, value: String) {
        val t = findViewById<View>(id)
        t.findViewById<TextView>(R.id.tileValue).text = value
        t.contentDescription = "${t.findViewById<TextView>(R.id.tileLabel).text}: $value"
    }

    // ---- History -------------------------------------------------------------------------------------------

    private fun renderHistory() {
        val list = findViewById<LinearLayout>(R.id.historyList)
        list.removeAllViews()
        val items = history.load().take(VISIBLE_HISTORY)
        findViewById<View>(R.id.historyEmpty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.clearHistory).visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        val inflater = layoutInflater
        val copyAction = AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.action_copy))
        items.forEachIndexed { i, item ->
            val wrapper = inflater.inflate(R.layout.row_history, list, false)
            styleHistoryRow(wrapper, i, items.size)
            wrapper.findViewById<TextView>(R.id.historyText).text = item.text
            val ago = DateUtils.getRelativeTimeSpanString(item.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            val how = if (item.refinedBy == null) " · sin refinar" else ""
            wrapper.findViewById<TextView>(R.id.historyMeta).text = "$ago · ${item.audioMs / 1000} s$how"
            wrapper.findViewById<View>(R.id.historyRow).apply {
                setOnClickListener {
                    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("FreeFlow", item.text))
                    Toast.makeText(this@MainActivity, R.string.copied, Toast.LENGTH_SHORT).show()
                }
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.addAction(copyAction) // TalkBack says "double tap to copy"
                    }
                }
            }
            list.addView(wrapper)
        }
    }

    /** Rows read as one group: big corners at both ends, small ones between neighbours. */
    private fun styleHistoryRow(row: View, i: Int, n: Int) {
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

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val denied = grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED
        if (denied && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            // "Don't ask again": the system settings page is the only way back.
            startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        renderSetup()
    }

    companion object {
        private const val REQ_MIC = 1
        private const val VISIBLE_HISTORY = 20
    }
}
