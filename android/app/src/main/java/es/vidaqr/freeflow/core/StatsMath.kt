package es.vidaqr.freeflow.core

import java.time.LocalDate

object StatsMath {
    /** Words per minute of someone who types on a phone, to work out the time that dictating saves. */
    const val TYPING_WPM = 40.0

    /** Days in a row with dictations, up to today. Until the first one of today, up to yesterday. */
    fun streak(active: Set<LocalDate>, today: LocalDate): Int {
        val last = if (today in active) today else today.minusDays(1)
        var days = 0
        while (last.minusDays(days.toLong()) in active) days++
        return days
    }

    /** 0 if there is too little to tell. */
    fun wordsPerMinute(words: Long, audioMs: Long): Int = if (audioMs < 1000) 0 else (words * 60_000.0 / audioMs).toInt()

    fun minutesSaved(words: Long, audioMs: Long): Double = (words / TYPING_WPM - audioMs / 60_000.0).coerceAtLeast(0.0)
}
