package es.vidaqr.freeflow.ui

import android.app.Activity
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
import es.vidaqr.freeflow.data.Stats
import es.vidaqr.freeflow.groq.GroqClient
import es.vidaqr.freeflow.groq.GroqException
import es.vidaqr.freeflow.service.FlowAccessibilityService
import java.net.UnknownHostException

class SettingsActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var secrets: SecretStore
    private lateinit var keyField: EditText
    private lateinit var status: TextView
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
        bindTranscription()
        bindRefinement()
        bindBubble()
        bindPrivacy()
        findViewById<TextView>(R.id.version).text = "FreeFlow Mobile " +
            packageManager.getPackageInfo(packageName, 0).versionName +
            " · basado en FreeFlow (MIT)"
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

    // ---- Groq ----------------------------------------------------------------------------------------------

    private fun bindGroq() {
        keyField = findViewById(R.id.groqKey)
        status = findViewById(R.id.groqStatus)
        renderGroqStatus()
        findViewById<Button>(R.id.groqPaste).setOnClickListener {
            val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
            if (text.isNullOrEmpty()) toast("El portapapeles está vacío") else keyField.setText(text)
        }
        findViewById<Button>(R.id.groqConnect).setOnClickListener { connect() }
        findViewById<Button>(R.id.groqGetKey).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys")))
        }
        findViewById<Button>(R.id.groqChange).setOnClickListener {
            editingKey = true
            renderGroqStatus()
            keyField.requestFocus()
        }
        findViewById<Button>(R.id.groqDisconnect).setOnClickListener {
            secrets.clear()
            settings.prefs.edit().remove(PREF_MODELS).apply()
            keyField.setText("")
            renderGroqStatus()
        }
    }

    private fun renderGroqStatus() {
        val connected = secrets.hasApiKey()
        status.text = if (connected) "Clave verificada" else "Pega tu clave para empezar"
        status.setTextColor(getColor(R.color.text))
        findViewById<TextView>(R.id.groqPill).apply {
            text = if (connected) "Conectado" else "Sin conectar"
            setTextColor(getColor(if (connected) R.color.ok else R.color.amber))
        }
        // Once connected, the key form only comes back on request.
        findViewById<View>(R.id.groqForm).visibility = if (connected && !editingKey) View.GONE else View.VISIBLE
        findViewById<View>(R.id.groqActions).visibility = if (connected && !editingKey) View.VISIBLE else View.GONE
        keyField.hint = if (connected) "Pega otra para cambiarla" else getString(R.string.groq_key_hint)
    }

    private fun connect() {
        val key = keyField.text.toString().trim()
        if (key.isEmpty()) {
            toast("Pega tu clave de Groq (empieza por gsk_)")
            return
        }
        if (connecting) return
        connecting = true
        status.text = "Comprobando clave…"
        status.setTextColor(getColor(R.color.text2))
        findViewById<View>(R.id.groqConnect).isEnabled = false
        Thread {
            val result = runCatching { GroqClient(key).listModels() }
            runOnUiThread {
                connecting = false
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.groqConnect).isEnabled = true
                result.onSuccess { models ->
                    secrets.setApiKey(key)
                    settings.prefs.edit().putString(PREF_MODELS, models.joinToString("\n")).apply()
                    keyField.setText("")
                    editingKey = false
                    renderGroqStatus()
                    bindRefinementModels()
                    toast("Cuenta de Groq conectada")
                }.onFailure { e ->
                    renderGroqStatus()
                    status.text = when (e) {
                        is GroqException -> e.message
                        is UnknownHostException -> "Sin conexión a internet"
                        else -> "No se pudo comprobar la clave: ${e.message}"
                    }
                    status.setTextColor(getColor(R.color.warn))
                }
            }
        }.start()
    }

    // ---- Transcription -------------------------------------------------------------------------------------

    private fun bindTranscription() {
        spinner(R.id.sttModel, ModelOptions.STT_MODELS, ModelOptions.STT_MODELS.map {
            if (it == ModelOptions.STT_DEFAULT) "$it (recomendado)" else "$it (más rápido)"
        }, settings.sttModel) { settings.sttModel = it }

        val codes = Settings.LANGUAGES.keys.toList()
        val names = codes.map { LANGUAGE_LABELS[it] ?: it }
        spinner(R.id.language, codes, names, settings.language) { settings.language = it }
        findViewById<EditText>(R.id.vocabulary).setText(settings.vocabularyRaw)
    }

    // ---- Refinement ----------------------------------------------------------------------------------------

    private fun bindRefinement() {
        val options = findViewById<View>(R.id.refineOptions)
        toggle(R.id.refineEnabled, settings.refineEnabled) {
            settings.refineEnabled = it
            options.animate().alpha(if (it) 1f else 0.45f).setDuration(180L)
        }
        options.alpha = if (settings.refineEnabled) 1f else 0.45f
        toggle(R.id.refineGuard, settings.instructionGuard) { settings.instructionGuard = it }
        findViewById<EditText>(R.id.extraInstructions).setText(settings.extraInstructions)
        bindRefinementModels()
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
        spinner(
            R.id.maxDuration, listOf(30, 60, 120, 300),
            listOf("30 segundos", "1 minuto", "2 minutos", "5 minutos"), settings.maxRecordingSec,
        ) { settings.maxRecordingSec = it }
        toggle(R.id.haptics, settings.haptics) { settings.haptics = it }
        toggle(R.id.preferPaste, settings.preferPaste) { settings.preferPaste = it }
        findViewById<Button>(R.id.turnOff).setOnClickListener {
            FlowAccessibilityService.instance?.turnOffCompletely()
            toast("Servicio apagado")
            // disableSelf() unbinds asynchronously: don't wait for the system setting to catch up.
            renderService(forceOff = true)
        }
        findViewById<Button>(R.id.serviceOn).setOnClickListener { showAccessibilityDisclosure() }
    }

    /** Service off → offer to turn it on; on → offer to turn it off completely. */
    private fun renderService(forceOff: Boolean = false) {
        val on = !forceOff && isAccessibilityServiceEnabled(this)
        findViewById<View>(R.id.serviceOff).visibility = if (on) View.GONE else View.VISIBLE
        val canTurnOff = on && FlowAccessibilityService.instance != null
        findViewById<View>(R.id.turnOff).visibility = if (canTurnOff) View.VISIBLE else View.GONE
        findViewById<View>(R.id.turnOffBody).visibility = if (canTurnOff) View.VISIBLE else View.GONE
    }

    // ---- Privacy -------------------------------------------------------------------------------------------

    private fun bindPrivacy() {
        toggle(R.id.keepHistory, settings.keepHistory) {
            settings.keepHistory = it
            if (!it) History(this).clear()
        }
        findViewById<Button>(R.id.clearHistory).setOnClickListener {
            History(this).clear()
            toast("Historial borrado")
        }
        findViewById<Button>(R.id.resetStats).setOnClickListener {
            Stats(this).reset()
            toast("Estadísticas reiniciadas")
        }
    }

    // ---- Helpers -------------------------------------------------------------------------------------------

    private fun <T> spinner(id: Int, values: List<T>, labels: List<String>, current: T, onPick: (T) -> Unit) {
        val sp = findViewById<Spinner>(id)
        sp.adapter = ArrayAdapter(this, R.layout.spinner_item, labels).apply {
            setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        sp.setSelection(values.indexOf(current).coerceAtLeast(0), false)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onPick(values[position]) // also fires once on first layout; re-saving is harmless
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun toggle(id: Int, value: Boolean, onChange: (Boolean) -> Unit) {
        findViewById<Switch>(id).apply {
            isChecked = value
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val PREF_MODELS = "groq_models"
        private val LANGUAGE_LABELS = mapOf(
            "" to "Detectar automáticamente", "es" to "Español", "en" to "Inglés", "ca" to "Catalán",
            "gl" to "Gallego", "eu" to "Euskera", "pt" to "Portugués", "fr" to "Francés", "it" to "Italiano",
            "de" to "Alemán",
        )
    }
}
