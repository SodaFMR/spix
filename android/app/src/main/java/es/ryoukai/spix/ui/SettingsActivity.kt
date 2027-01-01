package es.ryoukai.spix.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import es.ryoukai.spix.R
import es.ryoukai.spix.audio.Surroundings
import es.ryoukai.spix.core.Brand
import es.ryoukai.spix.core.ModelOptions
import es.ryoukai.spix.core.Palette
import es.ryoukai.spix.core.Version
import es.ryoukai.spix.data.History
import es.ryoukai.spix.data.Releases
import es.ryoukai.spix.data.SecretStore
import es.ryoukai.spix.data.Settings
import es.ryoukai.spix.data.Stats
import es.ryoukai.spix.groq.GroqClient
import es.ryoukai.spix.groq.GroqException
import es.ryoukai.spix.service.BubbleView
import es.ryoukai.spix.service.SpixAccessibilityService
import java.net.UnknownHostException
import java.util.Locale

class SettingsActivity : PaletteActivity() {

    private lateinit var settings: Settings
    private lateinit var secrets: SecretStore
    private lateinit var keyField: EditText
    private lateinit var message: TextView
    private var connecting = false
    private var editingKey = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        applySystemInsets(findViewById(R.id.root), findViewById(R.id.header))
        settings = Settings(this)
        secrets = SecretStore(this)

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        bindGroq()
        bindDictation()
        bindBubble()
        bindHistory()
        bindMore()
        bindCare()
        bindUpdate()
        bindReport()
        findViewById<TextView>(R.id.version).text =
            getString(R.string.version, versionName())
    }

    override fun onResume() {
        super.onResume()
        // The accessibility service may have been switched on/off in system settings meanwhile.
        renderService()
    }

    override fun onPause() {
        super.onPause()
        // Free-text fields are saved when leaving the screen rather than on every keystroke.
        settings.vocabularyRaw = findViewById<EditText>(R.id.vocabulary).text.toString()
        settings.extraInstructions = findViewById<EditText>(R.id.extraInstructions).text.toString()
    }

    // ---- Groq key ------------------------------------------------------------------------------------------

    private fun bindGroq() {
        keyField = findViewById(R.id.groqKey)
        keyField.typeface = findViewById<EditText>(R.id.extraInstructions).typeface // password fields default to monospace
        message = findViewById(R.id.groqMessage)
        renderGroq()
        findViewById<Button>(R.id.groqPaste).setOnClickListener {
            val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
            if (text.isNullOrEmpty()) toast(R.string.clipboard_empty) else keyField.setText(text)
        }
        findViewById<Button>(R.id.groqSave).setOnClickListener { saveKey() }
        findViewById<Button>(R.id.groqGetKey).setOnClickListener {
            open("https://console.groq.com/keys")
        }
        findViewById<Button>(R.id.groqChange).setOnClickListener {
            editingKey = true
            renderGroq()
            keyField.requestFocus()
        }
        findViewById<Button>(R.id.groqRemove).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.remove_key_title)
                .setMessage(R.string.remove_key_body)
                .setPositiveButton(R.string.action_remove_key) { _, _ ->
                    secrets.clear()
                    settings.prefs.edit().remove(PREF_MODELS).apply()
                    renderGroq()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun renderGroq() {
        val saved = secrets.hasApiKey()
        findViewById<TextView>(R.id.groqState).apply {
            setText(if (saved) R.string.key_saved else R.string.key_missing)
            setTextColor(getColor(if (saved) R.color.accent else R.color.amber))
        }
        say(getString(R.string.groq_body))
        // Once saved, the form only comes back on request.
        findViewById<View>(R.id.groqForm).visibility = if (saved && !editingKey) View.GONE else View.VISIBLE
        findViewById<View>(R.id.groqActions).visibility = if (saved && !editingKey) View.VISIBLE else View.GONE
    }

    private fun say(text: String, error: Boolean = false) {
        message.text = text
        message.setTextColor(getColor(if (error) R.color.warn else R.color.text2))
    }

    private fun saveKey() {
        val key = keyField.text.toString().filterNot { it.isWhitespace() } // a pasted key may bring a line break
        if (key.isEmpty()) return say(getString(R.string.key_empty), error = true)
        if (connecting) return
        connecting = true
        say(getString(R.string.key_checking))
        findViewById<View>(R.id.groqSave).isEnabled = false
        Thread {
            val result = runCatching { GroqClient(key).listModels() }
            runOnUiThread {
                connecting = false
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.groqSave).isEnabled = true
                result.onSuccess { models ->
                    secrets.setApiKey(key)
                    settings.prefs.edit().putString(PREF_MODELS, models.joinToString("\n")).apply()
                    keyField.setText("")
                    editingKey = false
                    renderGroq()
                    bindRefinementModels()
                    toast(R.string.key_stored)
                }.onFailure { e ->
                    val reason = when (e) {
                        is GroqException -> GroqClient.messageFor(e.status).text(this)
                        is UnknownHostException -> getString(R.string.error_offline)
                        else -> getString(R.string.key_unchecked, e.message ?: e.javaClass.simpleName)
                    }
                    say(reason, error = true)
                }
            }
        }.start()
    }

    // ---- Dictation -----------------------------------------------------------------------------------------

    private fun bindDictation() {
        val codes = Settings.LANGUAGES.keys.toList()
        choice(R.id.language, R.id.languageValue, R.string.language, codes, labels(R.array.languages), settings.language) { settings.language = it }
        findViewById<EditText>(R.id.vocabulary).setText(settings.vocabularyRaw)
        findViewById<EditText>(R.id.extraInstructions).setText(settings.extraInstructions)
        toggle(R.id.refineEnabled, hint = R.string.refine_body, value = settings.refineEnabled) {
            settings.refineEnabled = it
            renderRefinement(it)
        }
        renderRefinement(settings.refineEnabled)
    }

    /** Rows that do nothing while refinement is off look and act disabled. */
    private fun renderRefinement(on: Boolean) {
        for (row in REFINEMENT_ROWS) findViewById<View>(row).alpha = if (on) 1f else 0.45f
        for (control in REFINEMENT_CONTROLS) findViewById<View>(control).isEnabled = on
    }

    private fun bindRefinementModels() {
        // Known-good defaults first, then whatever chat models this Groq account can see.
        val fetched = settings.prefs.getString(PREF_MODELS, null).orEmpty()
            .lines().filter { it.isNotBlank() && ModelOptions.isChatModel(it) }
        val all = (ModelOptions.REFINE_MODELS + fetched + settings.refineModel + settings.refineFallbackModel)
            .filter { it.isNotBlank() }.distinct()
        val labels = all.map { if (it == ModelOptions.REFINE_DEFAULT) getString(R.string.recommended, it) else it }
        choice(R.id.refineModel, R.id.refineModelValue, R.string.refine_model, all, labels, settings.refineModel) { settings.refineModel = it }
        choice(R.id.refineFallback, R.id.refineFallbackValue, R.string.refine_fallback, listOf("") + all, listOf(getString(R.string.none)) + labels, settings.refineFallbackModel) {
            settings.refineFallbackModel = it
        }
    }

    // ---- Bubble --------------------------------------------------------------------------------------------

    private fun bindBubble() {
        toggle(R.id.bubbleEnabled, hint = R.string.bubble_enabled_hint, value = settings.bubbleEnabled) { settings.bubbleEnabled = it }
        choice(R.id.bubblePlace, R.id.bubblePlaceValue, R.string.bubble_place, listOf(false, true), labels(R.array.bubble_places), settings.bubbleFree) {
            settings.bubbleFree = it
            renderSize()
        }
        renderSize()
        choice(R.id.bubbleSize, R.id.bubbleSizeValue, R.string.bubble_size, listOf(36, 44, 56), labels(R.array.bubble_sizes), settings.bubbleSizeDp) {
            settings.bubbleSizeDp = it
        }
        choice(R.id.bubbleMode, R.id.bubbleModeValue, R.string.bubble_mode, listOf(false, true), labels(R.array.bubble_modes), settings.bubbleStrip) {
            settings.bubbleStrip = it
        }
        bindColor()
        toggle(R.id.haptics, settings.haptics) { settings.haptics = it }
        findViewById<Button>(R.id.serviceOn).setOnClickListener {
            // The main screen has the steps for when Android blocks it.
            if (unlockStep(this, settings) >= 0) finish() else turnOnAccessibility(settings)
        }
    }

    /** The bubble itself in each colour. The one chosen is seen in the whole app. */
    private fun bindColor() {
        val names = labels(R.array.colors)
        val all = listOf(Palette.PHONE) + Palette.ALL
        fun name(i: Int) = if (all[i] == Palette.PHONE) getString(R.string.color_phone) else names[i]
        val now = all.indexOf(settings.palette).coerceAtLeast(0)
        findViewById<TextView>(R.id.colorValue).text = name(now)
        findViewById<View>(R.id.color).setOnClickListener {
            val view = layoutInflater.inflate(R.layout.dialog_colors, null)
            val dialog = AlertDialog.Builder(this).setTitle(R.string.color).setView(view).setNegativeButton(R.string.cancel, null).create()
            val grid = view.findViewById<ViewGroup>(R.id.colors)
            val size = (44 * resources.displayMetrics.density).toInt()
            all.forEachIndexed { i, palette ->
                val cell = layoutInflater.inflate(R.layout.cell_color, grid, false) as LinearLayout
                val sample = BubbleView(this, BubbleView.Look(applicationContext.inPalette(paletteOf(applicationContext, palette)), size))
                sample.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                cell.addView(sample, 0, LinearLayout.LayoutParams(sample.idleSizePx, sample.idleSizePx))
                cell.findViewById<TextView>(R.id.colorName).text = names[i]
                cell.contentDescription = name(i)
                cell.isSelected = i == now
                cell.setOnClickListener {
                    dialog.dismiss()
                    settings.palette = palette
                    if (i != now) recreate()
                }
                grid.addView(cell)
            }
            dialog.show()
        }
    }

    /** On the keyboard's microphone the bubble always has its size. */
    private fun renderSize() {
        findViewById<View>(R.id.bubbleSize).visibility = if (settings.bubbleFree) View.VISIBLE else View.GONE
    }

    /** Service off: offer to turn it on. On: offer to turn it off completely (under "More settings"). */
    private fun renderService(forceOff: Boolean = false) {
        val on = !forceOff && isAccessibilityServiceEnabled(this)
        findViewById<View>(R.id.serviceOff).visibility = if (on) View.GONE else View.VISIBLE
        findViewById<View>(R.id.turnOff).visibility =
            if (on && SpixAccessibilityService.instance != null) View.VISIBLE else View.GONE
    }

    // ---- History -------------------------------------------------------------------------------------------

    private fun bindHistory() {
        toggle(R.id.keepHistory, hint = R.string.keep_history_hint, value = settings.keepHistory) {
            settings.keepHistory = it
            if (!it) History(this).clear()
        }
        toggle(R.id.statistics, hint = R.string.statistics_hint, value = settings.statistics) {
            settings.statistics = it
            if (!it) Stats(this).clear()
        }
    }

    // ---- More (collapsed: set once or never) ---------------------------------------------------------------

    private fun bindMore() {
        val header = findViewById<TextView>(R.id.more)
        val rows = findViewById<View>(R.id.moreRows)
        fun open(on: Boolean) {
            rows.visibility = if (on) View.VISIBLE else View.GONE
            header.setBackgroundResource(if (on) R.drawable.cell_top else R.drawable.cell_single)
            header.setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, 0, if (on) R.drawable.ic_collapse else R.drawable.ic_expand, 0,
            )
            header.stateDescriptionCompat(getString(if (on) R.string.expanded else R.string.collapsed))
        }
        open(false)
        header.setOnClickListener { open(rows.visibility != View.VISIBLE) }

        choice(R.id.sttModel, R.id.sttModelValue, R.string.stt_model, ModelOptions.STT_MODELS, ModelOptions.STT_MODELS.map {
            getString(if (it == ModelOptions.STT_DEFAULT) R.string.recommended else R.string.faster, it)
        }, settings.sttModel) { settings.sttModel = it }
        bindRefinementModels()
        toggle(R.id.refineGuard, hint = R.string.refine_guard_hint, value = settings.instructionGuard) { settings.instructionGuard = it }
        choice(
            R.id.maxDuration, R.id.maxDurationValue, R.string.max_duration, listOf(30, 60, 120, 300),
            labels(R.array.durations), settings.maxRecordingSec,
        ) { settings.maxRecordingSec = it }
        toggle(R.id.pauseMusic, hint = R.string.pause_music_hint, value = settings.pauseMusic) { settings.pauseMusic = it }
        toggle(R.id.headsetMic, hint = R.string.headset_mic_hint, value = settings.headsetMic) { settings.headsetMic = it }
        findViewById<View>(R.id.headsetMicCell).visibility = if (Build.VERSION.SDK_INT >= Surroundings.HEADSET_SDK) View.VISIBLE else View.GONE
        toggle(R.id.preferPaste, hint = R.string.prefer_paste_hint, value = settings.preferPaste) { settings.preferPaste = it }
        findViewById<View>(R.id.turnOff).setOnClickListener {
            SpixAccessibilityService.instance?.turnOffCompletely()
            toast(R.string.service_turned_off)
            // disableSelf() unbinds asynchronously: don't wait for the system setting to catch up.
            renderService(forceOff = true)
        }
    }

    /** Google's phones don't close the bubble. */
    private fun bindCare() {
        val row = findViewById<View>(R.id.care)
        row.visibility = if (brand == Brand.GOOGLE) View.GONE else View.VISIBLE
        row.setOnClickListener {
            val steps = labels(careSteps()).mapIndexed { i, step -> "%d. %s".format(i + 1, step) }.joinToString("\n")
            AlertDialog.Builder(this)
                .setTitle(R.string.care_title)
                .setMessage(listOf(getString(R.string.care_body), steps, getString(R.string.care_last)).joinToString("\n\n"))
                .setPositiveButton(R.string.action_app_info) { _, _ -> openAppInfo() }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun bindUpdate() {
        val row = findViewById<View>(R.id.update)
        val hint = findViewById<TextView>(R.id.updateHint)
        row.setOnClickListener {
            row.isEnabled = false
            hint.setText(R.string.update_checking)
            Thread {
                val latest = runCatching { Releases.latest() }.getOrNull()
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    row.isEnabled = true
                    hint.setText(R.string.update_hint)
                    showUpdate(latest)
                }
            }.start()
        }
    }

    /** Updating from the browser runs into the same Play Protect block as the first install. */
    private fun showUpdate(latest: Version?) {
        val dialog = AlertDialog.Builder(this).setNegativeButton(R.string.close, null)
        if (latest != null && latest <= (Version.parse(versionName()) ?: latest)) {
            dialog.setTitle(R.string.update_none_title).setMessage(getString(R.string.update_none_body, versionName()))
        } else {
            dialog.setTitle(if (latest == null) getString(R.string.update_title) else getString(R.string.update_new_title, latest))
                .setMessage((if (latest == null) getString(R.string.update_failed) + "\n\n" else "") + getString(R.string.update_body))
                .setPositiveButton(R.string.action_see_latest) { _, _ -> open(Releases.LATEST) }
        }
        dialog.show()
    }

    /** What is needed to look into a fault, shown before anything leaves the phone. */
    private fun bindReport() = findViewById<View>(R.id.report).setOnClickListener {
        val facts = facts()
        AlertDialog.Builder(this)
            .setTitle(R.string.report_title)
            .setMessage(getString(R.string.report_body, facts))
            .setPositiveButton(R.string.action_open_github) { _, _ ->
                open("https://github.com/SodaFMR/spix/issues/new?template=bug_report.yml&phone=${Uri.encode(facts)}")
            }
            .setNeutralButton(R.string.action_copy) { _, _ ->
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Spix", facts))
                if (Build.VERSION.SDK_INT < 33) toast(R.string.copied) // Android 13+ shows its own confirmation
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** In English whatever the language of the app, as the rest of the repository. */
    private fun facts(): String {
        val keyboard = AndroidSettings.Secure.getString(contentResolver, AndroidSettings.Secure.DEFAULT_INPUT_METHOD).orEmpty().substringBefore('/')
        val version = runCatching { packageManager.getPackageInfo(keyboard, 0).versionName }.getOrNull()
        return listOf(
            "Spix" to versionName(),
            "Phone" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android" to "${Build.VERSION.RELEASE} (${Build.DISPLAY})",
            "Language" to Locale.getDefault().toLanguageTag(),
            "Keyboard" to listOfNotNull(keyboard, version).joinToString(" "),
            "Service" to if (isAccessibilityServiceEnabled(this)) "on" else "off",
            "Bubble" to listOf(if (settings.bubbleFree) "free, ${settings.bubbleSizeDp} dp" else "on the microphone", if (settings.bubbleStrip) "strip" else "button").joinToString(", "),
        ).joinToString("\n") { (name, value) -> "$name: $value" }
    }

    private fun versionName() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private fun open(address: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))

    // ---- Helpers -------------------------------------------------------------------------------------------

    /** A row with its value underneath; a tap opens the list of options, as in the phone's settings. */
    private fun <T> choice(row: Int, value: Int, title: Int, values: List<T>, labels: List<String>, current: T, onPick: (T) -> Unit) {
        val shown = findViewById<TextView>(value)
        var at = values.indexOf(current).coerceAtLeast(0)
        shown.text = labels[at]
        findViewById<View>(row).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels.toTypedArray(), at) { dialog, i ->
                    at = i
                    shown.text = labels[i]
                    onPick(values[i])
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun toggle(id: Int, value: Boolean, hint: Int = 0, onChange: (Boolean) -> Unit) {
        findViewById<Switch>(id).apply {
            if (hint != 0) text = SpannableStringBuilder(text).append("\n").append(getString(hint)).apply {
                val start = text.length + 1
                val gap = (4 * resources.displayMetrics.density).toInt()
                setSpan(ForegroundColorSpan(getColor(R.color.text2)), start, length, 0)
                setSpan(RelativeSizeSpan(14 / 16f), start, length, 0)
                // The same gap that the other rows leave between title and summary.
                setSpan(LineHeightSpan { _, from, _, _, _, fm -> if (from == start) { fm.ascent -= gap; fm.top -= gap } }, start, length, 0)
            }
            isChecked = value
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
            // The whole cell toggles, like a row in the phone's settings. TalkBack only stops at the switch, which has the name.
            (parent as View).setOnClickListener { if (isEnabled) toggle() }
            (parent as View).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun labels(array: Int): List<String> = resources.getStringArray(array).asList()

    private fun toast(msg: Int) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val PREF_MODELS = "groq_models"
        private val REFINEMENT_ROWS =
            intArrayOf(R.id.extraInstructionsCell, R.id.refineModel, R.id.refineFallback, R.id.refineGuardCell)
        private val REFINEMENT_CONTROLS =
            intArrayOf(R.id.extraInstructions, R.id.refineModel, R.id.refineFallback, R.id.refineGuard)
    }
}
