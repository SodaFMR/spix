package es.vidaqr.freeflow.data

import android.annotation.SuppressLint
import android.content.Context
import java.io.File

/**
 * The single most recent dictation that could not be processed (no network, Groq error, screen turned off).
 * Kept so it can be retried from the dashboard instead of being lost. Expires after [MAX_AGE_MS].
 */
class PendingTake(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("pending", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "pending.m4a")

    data class Info(val file: File, val durationMs: Long, val savedAt: Long, val reason: String)

    fun save(audio: File, durationMs: Long, reason: String) = synchronized(LOCK) {
        file.delete()
        if (!audio.renameTo(file)) {
            audio.copyTo(file, overwrite = true)
            audio.delete()
        }
        prefs.edit().putLong("ms", durationMs).putLong("at", System.currentTimeMillis()).putString("why", reason).apply()
    }

    fun get(): Info? = synchronized(LOCK) {
        if (!file.exists()) return null
        val at = prefs.getLong("at", 0)
        if (System.currentTimeMillis() - at > MAX_AGE_MS) {
            clear()
            return null
        }
        Info(file, prefs.getLong("ms", 0), at, prefs.getString("why", null).orEmpty())
    }

    /** Moves the pending audio to a private working copy so a new failure can't clobber it mid-retry. */
    fun take(): Info? = synchronized(LOCK) {
        val info = get() ?: return null
        val work = File(app.cacheDir, "$RETRY_PREFIX${System.currentTimeMillis()}.m4a")
        @SuppressLint("ApplySharedPref") // metadata must be gone before the file moves, or a crash resurrects it
        prefs.edit().clear().commit()
        if (!file.renameTo(work)) return null
        info.copy(file = work)
    }

    fun clear() = synchronized(LOCK) {
        file.delete()
        prefs.edit().clear().apply()
    }

    companion object {
        const val MAX_AGE_MS = 24L * 60 * 60 * 1000
        /** Distinct from the recorder's "dictation-" prefix so a service restart can't purge a retry mid-upload. */
        const val RETRY_PREFIX = "retry-"
        private val LOCK = Any()
    }
}
