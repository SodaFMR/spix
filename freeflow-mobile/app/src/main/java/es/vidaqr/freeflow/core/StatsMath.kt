package es.vidaqr.freeflow.core

import java.time.LocalDate

/** Dashboard math. Pure so it can be unit-tested. */
object StatsMath {
    /** Average mobile typing speed used to estimate time saved (words per minute). */
    const val TYPING_WPM = 40.0

    /** Consecutive days with dictation ending today (or yesterday, so the streak survives until you dictate today). */
    fun streak(activeDays: Set<LocalDate>, today: LocalDate): Int {
        var day = if (today in activeDays) today else today.minusDays(1)
        var count = 0
        while (day in activeDays) {
            count++
            day = day.minusDays(1)
        }
        return count
    }

    fun speakingWpm(words: Long, audioMs: Long): Int =
        if (audioMs < 1000) 0 else (words / (audioMs / 60000.0)).toInt()

    /** Minutes saved versus typing the same words, never negative. */
    fun minutesSaved(words: Long, audioMs: Long): Double =
        (words / TYPING_WPM - audioMs / 60000.0).coerceAtLeast(0.0)
}
