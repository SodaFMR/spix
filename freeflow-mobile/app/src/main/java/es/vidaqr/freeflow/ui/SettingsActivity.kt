package es.vidaqr.freeflow.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.core.ModelOptions
import es.vidaqr.freeflow.data.History
import es.vidaqr.freeflow.data.SecretStore
import es.vidaqr.freeflow.data.Settings
import es.vidaqr.freeflow.groq.GroqClient
import es.vidaqr.freeflow.groq.GroqException
import es.vidaqr.freeflow.service.FlowAccessibilityService
import java.net.UnknownHostException

class SettingsActivity : Activity() {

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
        findViewById<TextView>(R.id.version).text =
            getString(R.string.version, packageManager.getPackageInfo(packageName, 0).versionName)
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
            if (text.isNullOrEmpty()) toast("El portapapeles está vacío") else keyField.setText(text)
        }
        findViewById<Button>(R.id.groqSave).setOnClickListener { saveKey() }
        findViewById<Button>(R.id.groqGetKey).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys")))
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
        if (key.isEmpty()) return say("Pega la clave de Groq. Empieza por gsk_", error = true)
        if (connecting) return
        connecting = true
        say("Comprobando la clave…")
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
                    toast("Clave guardada")
                }.onFailure { e ->
                    val reason = when (e) {
                        is GroqException -> e.message.orEmpty()
                        is UnknownHostException -> "Sin conexión a internet"
                        else -> "No se pudo comprobar la clave. ${e.message ?: e.javaClass.simpleName}"
                    }
                    say(reason, error = true)
                }
            }
        }.start()
    }

    // ---- Dictation -----------------------------------------------------------------------------------------

    private fun bindDictation() {
        val codes = Settings.LANGUAGES.keys.toList()
        spinner(R.id.language, codes, codes.map { LANGUAGE_LABELS[it] ?: it }, settings.language) { settings.language = it }
        findViewById<EditText>(R.id.vocabulary).setText(settings.vocabularyRaw)
        findViewById<EditText>(R.id.extraInstructions).setText(settings.extraInstructions)
        toggle(R.id.refineEnabled, settings.refineEnabled) {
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
        val labels = all.map { if (it == ModelOptions.REFINE_DEFAULT) "$it (recomendado)" else it }
        spinner(R.id.refineModel, all, labels, settings.refineModel) { settings.refineModel = it }
        spinner(R.id.refineFallback, listOf("") + all, listOf("Ninguno") + labels, settings.refineFallbackModel) {
            settings.refineFallbackModel = it
        }
    }

    // ---- Bubble --------------------------------------------------------------------------------------------

    private fun bindBubble() {
        toggle(R.id.bubbleEnabled, settings.bubbleEnabled) { settings.bubbleEnabled = it }
        spinner(R.id.bubbleSize, listOf(36, 44, 56), listOf("Pequeña", "Mediana", "Grande"), settings.bubbleSizeDp) {
            settings.bubbleSizeDp = it
        }
        toggle(R.id.haptics, settings.haptics) { settings.haptics = it }
        findViewById<Button>(R.id.serviceOn).setOnClickListener { showAccessibilityDisclosure() }
    }

    /** Service off: offer to turn it on. On: offer to turn it off completely (under «Más ajustes»). */
    private fun renderService(forceOff: Boolean = false) {
        val on = !forceOff && isAccessibilityServiceEnabled(this)
        findViewById<View>(R.id.serviceOff).visibility = if (on) View.GONE else View.VISIBLE
        findViewById<View>(R.id.turnOff).visibility =
            if (on && FlowAccessibilityService.instance != null) View.VISIBLE else View.GONE
    }

    // ---- History -------------------------------------------------------------------------------------------

    private fun bindHistory() = toggle(R.id.keepHistory, settings.keepHistory) {
        settings.keepHistory = it
        if (!it) History(this).clear()
    }

    // ---- More (collapsed: set once or never) ---------------------------------------------------------------

    private fun bindMore() {
        val header = findViewById<TextView>(R.id.more)
        val rows = findViewById<View>(R.id.moreRows)
        fun open(on: Boolean) {
            rows.visibility = if (on) View.VISIBLE else View.GONE
            header.setBackgroundResource(if (on) R.drawable.cell_top else R.drawable.cell_single)
            header.setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, 0, if (on) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, 0,
            )
            header.stateDescriptionCompat(if (on) "Desplegado" else "Plegado")
        }
        open(false)
        header.setOnClickListener { open(rows.visibility != View.VISIBLE) }

        spinner(R.id.sttModel, ModelOptions.STT_MODELS, ModelOptions.STT_MODELS.map {
            if (it == ModelOptions.STT_DEFAULT) "$it (recomendado)" else "$it (más rápido)"
        }, settings.sttModel) { settings.sttModel = it }
        bindRefinementModels()
        toggle(R.id.refineGuard, settings.instructionGuard) { settings.instructionGuard = it }
        spinner(
            R.id.maxDuration, listOf(30, 60, 120, 300),
            listOf("30 segundos", "1 minuto", "2 minutos", "5 minutos"), settings.maxRecordingSec,
        ) { settings.maxRecordingSec = it }
        toggle(R.id.preferPaste, settings.preferPaste) { settings.preferPaste = it }
        findViewById<View>(R.id.turnOff).setOnClickListener {
            FlowAccessibilityService.instance?.turnOffCompletely()
            toast("Servicio de accesibilidad apagado")
            // disableSelf() unbinds asynchronously: don't wait for the system setting to catch up.
            renderService(forceOff = true)
        }
    }

    // ---- Helpers -------------------------------------------------------------------------------------------

    private fun <T> spinner(id: Int, values: List<T>, labels: List<String>, current: T, onPick: (T) -> Unit) {
        val sp = findViewById<Spinner>(id)
        // TalkBack reads a description instead of the selected row, so the description carries both.
        val name = sp.tag ?: sp.contentDescription.also { sp.tag = it }
        sp.adapter = ArrayAdapter(this, R.layout.spinner_item, labels).apply {
            setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        sp.setSelection(values.indexOf(current).coerceAtLeast(0), false)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                sp.contentDescription = "$name, ${labels[position]}"
                onPick(values[position]) // also fires once on first layout; re-saving is harmless
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun toggle(id: Int, value: Boolean, onChange: (Boolean) -> Unit) {
        findViewById<Switch>(id).apply {
            isChecked = value
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
            // The whole cell toggles, like a row in the phone's settings. The Switch alone is 32dp tall.
            (parent as View).setOnClickListener { if (isEnabled) toggle() }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val PREF_MODELS = "groq_models"
        private val REFINEMENT_ROWS =
            intArrayOf(R.id.extraInstructionsCell, R.id.refineModelCell, R.id.refineFallbackCell, R.id.refineGuardCell)
        private val REFINEMENT_CONTROLS =
            intArrayOf(R.id.extraInstructions, R.id.refineModel, R.id.refineFallback, R.id.refineGuard)
        private val LANGUAGE_LABELS = mapOf(
            "" to "Detectar automáticamente", "es" to "Español", "en" to "Inglés", "ca" to "Catalán",
            "gl" to "Gallego", "eu" to "Euskera", "pt" to "Portugués", "fr" to "Francés", "it" to "Italiano",
            "de" to "Alemán",
        )
    }
}
