package es.vidaqr.freeflow.data

import android.content.Context
import es.vidaqr.freeflow.core.StatsMath
import es.vidaqr.freeflow.core.TranscriptText
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Counters of the dictations, kept on the phone only. Each dictation costs one small write. */
class Stats(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("stats", Context.MODE_PRIVATE)

    /** @property week words of each of the last seven days; today is the last one. */
    class Snapshot(val words: Long, val dictations: Long, val wordsPerMinute: Int, val minutesSaved: Double, val streak: Int, val week: List<Long>)

    fun record(words: Int, audioMs: Long, today: LocalDate = LocalDate.now()) = synchronized(LOCK) {
        startFromHistory()
        val days = days()
        days[today] = (days[today] ?: 0) + words
        // What the chart and the days in a row need.
        val oldest = today.minusDays(maxOf(6, StatsMath.streak(days.keys, today)).toLong())
        save(prefs.getLong("words", 0) + words, prefs.getLong("sessions", 0) + 1, timed() + words, prefs.getLong("audio_ms", 0) + audioMs, days.filterKeys { it >= oldest })
    }

    fun snapshot(today: LocalDate = LocalDate.now()): Snapshot = synchronized(LOCK) {
        startFromHistory()
        val days = days()
        val audioMs = prefs.getLong("audio_ms", 0)
        Snapshot(
            words = prefs.getLong("words", 0),
            dictations = prefs.getLong("sessions", 0),
            wordsPerMinute = StatsMath.wordsPerMinute(timed(), audioMs),
            minutesSaved = StatsMath.minutesSaved(timed(), audioMs),
            streak = StatsMath.streak(days.keys, today),
            week = (6L downTo 0).map { days[today.minusDays(it)] ?: 0 },
        )
    }

    fun clear() = prefs.edit().clear().apply()

    /** The history does not say how long its dictations were, so they count for everything but the pace and the time saved. */
    private fun startFromHistory() {
        if (prefs.contains("words")) return
        val items = History(app).load()
        if (items.isEmpty()) return
        val days = items.groupBy({ Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).toLocalDate() }) { TranscriptText.wordCount(it.text).toLong() }
            .mapValues { it.value.sum() }
        save(days.values.sum(), items.size.toLong(), 0, 0, days)
    }

    /** Words of the dictations whose length is known. In version 0.1.0 those were all. */
    private fun timed() = prefs.getLong("timed", prefs.getLong("words", 0))

    private fun days(): MutableMap<LocalDate, Long> {
        val json = runCatching { JSONObject(prefs.getString("days", null) ?: "{}") }.getOrElse { JSONObject() }
        return json.keys().asSequence().associateTo(HashMap()) { LocalDate.parse(it) to json.getLong(it) }
    }

    private fun save(words: Long, dictations: Long, timed: Long, audioMs: Long, days: Map<LocalDate, Long>) = prefs.edit()
        .putLong("words", words)
        .putLong("sessions", dictations)
        .putLong("timed", timed)
        .putLong("audio_ms", audioMs)
        .putString("days", JSONObject(days.mapKeys { it.key.toString() }).toString())
        .apply()

    private companion object {
        val LOCK = Any() // every caller has its own instance
    }
}
