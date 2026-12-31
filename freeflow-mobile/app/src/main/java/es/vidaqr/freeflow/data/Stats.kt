package es.vidaqr.freeflow.data

import android.content.Context
import es.vidaqr.freeflow.core.StatsMath
import org.json.JSONObject
import java.time.LocalDate

/** Aggregated dictation counters for the dashboard. One small prefs write per dictation. */
class Stats(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("stats", Context.MODE_PRIVATE)

    data class Snapshot(
        val totalWords: Long,
        val totalSessions: Long,
        val totalAudioMs: Long,
        val todayWords: Long,
        val streakDays: Int,
        val wpm: Int,
        val minutesSaved: Double,
        /** Words per day for the last 7 days, oldest first. */
        val week: List<Long>,
    )

    fun record(words: Int, audioMs: Long, today: LocalDate = LocalDate.now()) = synchronized(LOCK) {
        val days = loadDays()
        val key = today.toString()
        days.put(key, days.optLong(key, 0) + words)
        // Keep ~2 months of daily buckets; the dashboard only shows a week and the streak.
        val cutoff = today.minusDays(60).toString()
        days.keys().asSequence().toList().filter { it < cutoff }.forEach { days.remove(it) }
        prefs.edit()
            .putLong("words", prefs.getLong("words", 0) + words)
            .putLong("sessions", prefs.getLong("sessions", 0) + 1)
            .putLong("audio_ms", prefs.getLong("audio_ms", 0) + audioMs)
            .putString("days", days.toString())
            .apply()
    }

    fun snapshot(today: LocalDate = LocalDate.now()): Snapshot {
        val days = loadDays()
        val words = prefs.getLong("words", 0)
        val audio = prefs.getLong("audio_ms", 0)
        val active = days.keys().asSequence()
            .filter { days.optLong(it, 0) > 0 }
            .mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
            .toSet()
        return Snapshot(
            totalWords = words,
            totalSessions = prefs.getLong("sessions", 0),
            totalAudioMs = audio,
            todayWords = days.optLong(today.toString(), 0),
            streakDays = StatsMath.streak(active, today),
            wpm = StatsMath.speakingWpm(words, audio),
            minutesSaved = StatsMath.minutesSaved(words, audio),
            week = (6 downTo 0).map { days.optLong(today.minusDays(it.toLong()).toString(), 0) },
        )
    }

    fun reset() = synchronized(LOCK) { prefs.edit().clear().apply() }

    companion object {
        private val LOCK = Any() // process-wide: every caller builds its own Stats instance
    }

    private fun loadDays(): JSONObject =
        runCatching { JSONObject(prefs.getString("days", null) ?: "{}") }.getOrElse { JSONObject() }
}
