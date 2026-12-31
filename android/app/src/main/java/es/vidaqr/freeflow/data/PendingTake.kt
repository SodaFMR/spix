package es.vidaqr.freeflow.data

import android.annotation.SuppressLint
import android.content.Context
import es.vidaqr.freeflow.R
import java.io.File

/**
 * The single most recent dictation that could not be processed (no network, Groq error, screen turned off).
 * Kept so it can be retried from the app instead of being lost. Expires after [MAX_AGE_MS].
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

    /**
     * Called when the service starts. Takes that were already finished when the process died (upload or retry in
     * flight) hold words the user spoke: the newest one becomes the pending take. Unfinished recordings are unusable.
     */
    fun rescueLeftovers() = synchronized(LOCK) {
        val files = app.cacheDir.listFiles()?.filter { it.name.endsWith(".m4a") }.orEmpty()
        val newest = files.filter { durationOf(it) != null }.maxByOrNull { it.lastModified() }
        if (newest != null) save(newest, durationOf(newest)!!, app.getString(R.string.reason_app_closed))
        files.forEach { it.delete() }
    }

    /** Moves the pending audio to a private working copy so a new failure can't clobber it mid-retry. */
    fun take(): Info? = synchronized(LOCK) {
        val info = get() ?: return null
        val work = File(app.cacheDir, finishedName(info.durationMs))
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
        private val LOCK = Any()
        private val FINISHED = Regex("take-(\\d+)-\\d+\\.m4a")

        /** Cache name of a complete recording. The duration travels in the name so it survives a process death. */
        fun finishedName(durationMs: Long) = "take-$durationMs-${System.currentTimeMillis()}.m4a"

        private fun durationOf(f: File): Long? = FINISHED.matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull()
    }
}
