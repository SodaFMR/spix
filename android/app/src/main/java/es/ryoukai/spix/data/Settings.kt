package es.ryoukai.spix.data

import android.content.Context
import android.content.SharedPreferences
import es.ryoukai.spix.core.ModelOptions
import es.ryoukai.spix.core.Palette
import java.util.Locale

/** Thin typed wrapper over SharedPreferences. Reads are cheap (in-memory map after first load). */
class Settings(context: Context) {
    val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var sttModel: String
        get() = prefs.getString("stt_model", null) ?: ModelOptions.STT_DEFAULT
        set(v) = prefs.edit().putString("stt_model", v).apply()

    /** ISO-639-1 code, or "" for auto-detect. Starts as the phone's language: Whisper is faster and more exact with it. */
    var language: String
        get() = prefs.getString("language", null) ?: Locale.getDefault().language.takeIf { it in LANGUAGES }.orEmpty()
        set(v) = prefs.edit().putString("language", v).apply()

    var refineEnabled: Boolean
        get() = prefs.getBoolean("refine_enabled", true)
        set(v) = prefs.edit().putBoolean("refine_enabled", v).apply()

    var refineModel: String
        get() = prefs.getString("refine_model", null) ?: ModelOptions.REFINE_DEFAULT
        set(v) = prefs.edit().putString("refine_model", v).apply()

    /** "" disables the fallback model. */
    var refineFallbackModel: String
        get() = prefs.getString("refine_fallback_model", null) ?: ModelOptions.REFINE_FALLBACK_DEFAULT
        set(v) = prefs.edit().putString("refine_fallback_model", v).apply()

    var instructionGuard: Boolean
        get() = prefs.getBoolean("instruction_guard", true)
        set(v) = prefs.edit().putBoolean("instruction_guard", v).apply()

    var extraInstructions: String
        get() = prefs.getString("extra_instructions", null) ?: ""
        set(v) = prefs.edit().putString("extra_instructions", v).apply()

    /** Comma/newline separated terms. */
    var vocabularyRaw: String
        get() = prefs.getString("vocabulary", null) ?: ""
        set(v) = prefs.edit().putString("vocabulary", v).apply()

    val vocabulary: List<String>
        get() = vocabularyRaw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    var bubbleEnabled: Boolean
        get() = prefs.getBoolean("bubble_enabled", true)
        set(v) = prefs.edit().putBoolean("bubble_enabled", v).apply()

    /** Bubble diameter in dp. */
    var bubbleSizeDp: Int
        get() = prefs.getInt("bubble_size_dp", 44)
        set(v) = prefs.edit().putInt("bubble_size_dp", v).apply()

    /** false = fixed on top of the keyboard's microphone, true = wherever it was dragged to. */
    var bubbleFree: Boolean
        get() = prefs.getBoolean("bubble_free", false)
        set(v) = prefs.edit().putBoolean("bubble_free", v).apply()

    /** While recording: false = the button itself, true = a strip of light on the keyboard's top row. */
    var bubbleStrip: Boolean
        get() = prefs.getBoolean("bubble_strip", false)
        set(v) = prefs.edit().putBoolean("bubble_strip", v).apply()

    /** Place of the free bubble across the screen, 0 (left) to 1 (right). Up to 0.5.0 only the side was saved. */
    var bubbleX: Float
        get() = prefs.getFloat("bubble_x", if (prefs.getBoolean("bubble_right", true)) 1f else 0f)
        set(v) = prefs.edit().putFloat("bubble_x", v).apply()

    /** Gap between the top of the keyboard and the free bubble's ring, in dp (default clears chat compose bars). */
    var bubbleLiftDp: Int
        get() = prefs.getInt("bubble_lift_dp", 60)
        set(v) = prefs.edit().putInt("bubble_lift_dp", v).apply()

    /** Colours of the app and the bubble, one of [Palette.ALL] or [Palette.PHONE]. */
    var palette: Int
        get() = prefs.getInt("palette", Palette.PHONE)
        set(v) = prefs.edit().putInt("palette", v).apply()

    var haptics: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(v) = prefs.edit().putBoolean("haptics", v).apply()

    /** Use clipboard + paste before typing through the keyboard's connection (for apps where typing misbehaves). */
    var preferPaste: Boolean
        get() = prefs.getBoolean("prefer_paste", false)
        set(v) = prefs.edit().putBoolean("prefer_paste", v).apply()

    /** How far the person got with the accessibility service; one of the A11Y_ values. */
    var a11yStep: Int
        get() = prefs.getInt("a11y_step", A11Y_NONE)
        set(v) = prefs.edit().putInt("a11y_step", v).apply()

    /** The person has seen how to keep the phone from closing Spix. */
    var careSeen: Boolean
        get() = prefs.getBoolean("care_seen", false)
        set(v) = prefs.edit().putBoolean("care_seen", v).apply()

    var maxRecordingSec: Int
        get() = prefs.getInt("max_recording_sec", 120)
        set(v) = prefs.edit().putInt("max_recording_sec", v).apply()

    /** Stop what is playing until the recording ends. */
    var pauseMusic: Boolean
        get() = prefs.getBoolean("pause_music", true)
        set(v) = prefs.edit().putBoolean("pause_music", v).apply()

    /** Record with the microphone of a Bluetooth headset when there is one. */
    var headsetMic: Boolean
        get() = prefs.getBoolean("headset_mic", false)
        set(v) = prefs.edit().putBoolean("headset_mic", v).apply()

    var keepHistory: Boolean
        get() = prefs.getBoolean("keep_history", true)
        set(v) = prefs.edit().putBoolean("keep_history", v).apply()

    /** Words, pace and days in a row, on the main screen. */
    var statistics: Boolean
        get() = prefs.getBoolean("statistics", true)
        set(v) = prefs.edit().putBoolean("statistics", v).apply()

    companion object {
        const val NAME = "settings"

        const val A11Y_NONE = 0
        /** Went to Android's list to turn it on. */
        const val A11Y_TRIED = 1
        /** Went to the app info page, where Android keeps "Allow restricted settings". */
        const val A11Y_INFO = 2
        /** The service has run, so Android no longer restricts it. */
        const val A11Y_DONE = 3
        /** Went back to the first step of the guide. */
        const val A11Y_AGAIN = 4

        /** Languages offered in the UI: code to English name (the name feeds the cleanup prompt). R.array.languages has the labels, in this order. */
        val LANGUAGES = linkedMapOf(
            "" to "Auto",
            "es" to "Spanish",
            "en" to "English",
            "ca" to "Catalan",
            "gl" to "Galician",
            "eu" to "Basque",
            "pt" to "Portuguese",
            "fr" to "French",
            "it" to "Italian",
            "de" to "German",
        )
    }
}
